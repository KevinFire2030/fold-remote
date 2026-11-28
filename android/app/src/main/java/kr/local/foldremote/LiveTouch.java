package kr.local.foldremote;

import android.accessibilityservice.AccessibilityService.GestureResultCallback;
import android.accessibilityservice.GestureDescription;
import android.accessibilityservice.GestureDescription.StrokeDescription;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayDeque;

/** Keeps one Android pointer down while the viewer sends positions for the same finger. */
final class LiveTouch {
  private static final int MAX_CONTACTS = 8;
  private final RemoteAccess service;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ArrayDeque<Contact> contacts = new ArrayDeque<>();
  private Contact finger;
  private boolean scheduled, dispatching;

  private static final class Contact {
    float sentX, sentY, x, y;
    long sentAt;
    boolean released;
    StrokeDescription stroke;

    Contact(float x, float y) {
      this.x = sentX = x;
      this.y = sentY = y;
    }

    void releaseInPlace() {
      x = sentX;
      y = sentY;
      released = true;
    }
  }

  LiveTouch(RemoteAccess service) {
    this.service = service;
  }

  synchronized void offer(String action, float x, float y) {
    switch (action) {
      case "down":
        if (finger != null || contacts.size() >= MAX_CONTACTS) return;
        finger = new Contact(x, y);
        contacts.addLast(finger);
        break;
      case "move":
      case "up":
        if (finger == null) return;
        finger.x = x;
        finger.y = y;
        if ("up".equals(action)) {
          finger.released = true;
          finger = null;
        }
        break;
      case "cancel":
        if (finger == null) return;
        if (finger.stroke == null) contacts.remove(finger);
        else finger.releaseInPlace();
        finger = null;
        break;
      default:
        return;
    }
    schedule();
  }

  synchronized void reset() {
    dropPending();
    schedule();
  }

  private void dropPending() {
    Contact active = contacts.peekFirst();
    contacts.clear();
    finger = null;
    // Finish only the pointer Android has already seen, at its last dispatched position.
    if (active != null && active.stroke != null) {
      active.releaseInPlace();
      contacts.add(active);
    }
  }

  private void schedule() {
    if (!scheduled && !dispatching && !contacts.isEmpty()) {
      scheduled = true;
      main.post(this::dispatch);
    }
  }

  private synchronized void dispatch() {
    scheduled = false;
    if (!service.inputAllowed()) dropPending();
    Contact contact = contacts.peekFirst();
    if (contact == null) return;
    boolean first = contact.stroke == null;
    float endX = first ? contact.sentX : contact.x;
    float endY = first ? contact.sentY : contact.y;
    boolean finish = !first && contact.released;
    boolean moved = endX != contact.sentX || endY != contact.sentY;
    if (!first && !moved && !finish) return;

    Path path = new Path();
    path.moveTo(contact.sentX, contact.sentY);
    if (moved) path.lineTo(endX, endY);
    long now = SystemClock.uptimeMillis();
    // The received position is already sampled. Apply it without another full display interval.
    long duration = moved ? Math.max(1, Math.min(4, now - contact.sentAt)) : 1;
    contact.stroke = first
        ? new StrokeDescription(path, 0, duration, true)
        : contact.stroke.continueStroke(path, 0, duration, !finish);
    contact.sentX = endX;
    contact.sentY = endY;
    contact.sentAt = now;
    dispatching = true;
    GestureDescription segment = new GestureDescription.Builder().addStroke(contact.stroke).build();
    boolean accepted = service.dispatchGesture(segment, new GestureResultCallback() {
      @Override
      public void onCompleted(GestureDescription gesture) {
        complete(contact, finish);
      }

      @Override
      public void onCancelled(GestureDescription gesture) {
        complete(contact, true);
      }
    }, main);
    if (!accepted) complete(contact, true);
  }

  private synchronized void complete(Contact contact, boolean finished) {
    dispatching = false;
    if (finished) {
      contacts.remove(contact);
      if (finger == contact) finger = null;
    }
    schedule();
  }
}
