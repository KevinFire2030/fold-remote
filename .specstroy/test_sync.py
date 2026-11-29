import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time
import unittest
import uuid
from datetime import date

from archive import HERE, checkpoint, markdown, render, snapshot_parts
from versions import DIRECTORY, FILENAME, plan

THREAD = "00000000-1111-4222-8333-444444444444"
PNG = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jLwAAAABJRU5ErkJggg=="


def record(log, category, payload):
    row = {"timestamp":"2026-11-29T01:00:00Z", "type":category, "payload":payload}
    with log.open("ab") as f:
        f.write(json.dumps(row, ensure_ascii=False).encode() + b"\n")


def event(log, turn, kind, **fields):
    record(log, "event_msg", {"turn_id":turn, "type":kind, **fields})


def message(log, turn, who, text, *, phase="final_answer", image=False):
    part_type = "text" if who == "UserMessage" else "Text"
    parts = [{"type":part_type, "text":text}]
    if image:
        parts.append({"type":"local_image", "path":"missing-example.png"})
    item = {"type":who, "id":str(uuid.uuid4()), "content":parts}
    if who == "AgentMessage":
        item["phase"] = phase
    event(log, turn, "item_completed", item=item)


def begin(log, turn, text):
    event(log, turn, "task_started", started_at=1795910646)
    message(log, turn, "UserMessage", text)


def end(log, turn, final):
    message(log, turn, "AgentMessage", final)
    event(log, turn, "task_complete", duration_ms=8080)


def git(repo, *args, check=True):
    p = subprocess.run(["git", "-C", str(repo), *args], capture_output=True, env=dict(os.environ, GIT_TERMINAL_PROMPT="0"))
    if check and p.returncode:
        raise AssertionError(p.stderr.decode(errors="replace"))
    return p.stdout.decode(errors="replace").strip() if check else p


class ArchiveTests(unittest.TestCase):
    def test_visible_transcript_with_original_image_and_escaped_content(self):
        with tempfile.TemporaryDirectory() as wd:
            log = Path(wd) / "chat.jsonl"
            record(log, "session_meta", {"id":THREAD, "base_instructions":"INTERNAL_SENTINEL"})
            event(log, "one", "task_started", started_at=1795910646)
            record(log, "response_item", {"type":"message", "role":"user", "content":[
                {"type":"input_text","text":"사진 <script> & text"},{"type":"input_image","image_url":PNG}]})
            message(log, "one", "UserMessage", "사진 <script> & text", image=True)
            event(log, "one", "item_completed", item={"type":"Reasoning","id":"private","summary":"HIDDEN_SENTINEL"})
            event(log, "one", "item_completed", item={"type":"CommandExecution","id":"cmd","stdout":"TOOL_SENTINEL"})
            message(log, "one", "AgentMessage", "진행 중", phase="commentary")
            end(log, "one", "결과 **완료**")
            begin(log, "two", "다음 요청")
            with log.open("ab") as f:
                f.write(b'{"incomplete":')
            page, last = render(log, THREAD, "테스트", through="one")
            text = page.decode()
            self.assertEqual(last["id"], "one")
            for expected in (PNG, "&lt;script&gt;", "<strong>완료</strong>", "8초 작업함", "진행 중"):
                self.assertIn(expected, text)
            for missing in ("<script>", "INTERNAL_SENTINEL", "HIDDEN_SENTINEL", "TOOL_SENTINEL", "다음 요청"):
                self.assertNotIn(missing, text)
            self.assertIn("다음 요청", render(log, THREAD, "테스트")[0].decode())
            self.assertNotIn('href="javascript:', markdown("[열기](javascript:example)"))
            with self.assertRaises(ValueError):
                render(log, "another-session", "테스트")

    def test_legacy_copy_frozen_and_only_new_material_appended(self):
        day = date(2026, 11, 29)
        with tempfile.TemporaryDirectory() as wd:
            log = Path(wd) / "chat.jsonl"
            record(log, "session_meta", {"id": THREAD})
            begin(log, "one", "첫 요청")
            end(log, "one", "보관할 답변")
            old = render(log, THREAD, "기록")[0].replace(b' data-sealed="1"', b"")
            files = {DIRECTORY: old}
            older = ".specstroy/specstory_20261129v1.8.html"
            newer = ".specstroy/specstory_20261129v1.9.html"
            delta, edition, _ = plan(files, files.__getitem__, "refs/heads/v1.8", requested="v1.9", today=day)
            self.assertEqual(edition.path, newer)
            self.assertEqual(delta[older], old)
            self.assertEqual(delta[newer], old)
            files.update(delta)
            for filename in (older, newer):
                self.assertIn(Path(filename).name.encode(), files[DIRECTORY])
            begin(log, "two", "다음 요청")
            end(log, "two", "새 답변")
            later = date(2026, 12, 4)
            def append(previous):
                return render(log, THREAD, "기록", previous=previous)
            delta, active, _ = plan(files, files.__getitem__, "v1.8", render=append, today=later)
            self.assertEqual(set(delta), {newer})
            self.assertEqual(active.path, newer)
            files.update(delta)
            old_toc, old_turns, old_text = snapshot_parts(old)
            toc, turns, text = snapshot_parts(files[newer])
            self.assertEqual(toc[:1], old_toc)
            self.assertEqual(turns[:1], old_turns)
            self.assertTrue(text.startswith(old_text + "\n\n"))
            self.assertEqual(len(turns), 2)
            self.assertEqual(files[older], old)
            self.assertFalse(plan(files, files.__getitem__, "v1.9", render=append, today=later)[0])
            self.assertFalse(plan(files, files.__getitem__, "v1.8", requested="v1.9", today=later)[0])
            with self.assertRaisesRegex(ValueError, "precedes"):
                plan(files, files.__getitem__, "v1.8", requested="v1.8", today=later)
            # The first message, counts and timestamps alone cannot detect an edited middle entry.
            lines = [json.loads(s) for s in log.read_text(encoding="utf-8").splitlines()]
            for row in lines:
                for part in row["payload"].get("item", {}).get("content", []):
                    if part.get("text") == "보관할 답변":
                        part["text"] = "다른 답변"
            log.write_text("\n".join(json.dumps(row) for row in lines) + "\n", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "replace"):
                append(files[newer])


class PushTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        base = Path(self.tmp.name)
        self.remote = base / "remote.git"
        self.repo = base / "checkout"
        self.log = base / "session.jsonl"
        git(base, "init", "--bare", str(self.remote))
        git(base, "init", "-b", "v1.8", str(self.repo))
        git(self.repo, "config", "user.name", "Test")
        git(self.repo, "config", "user.email", "test@example.invalid")
        git(self.repo, "remote", "add", "origin", str(self.remote))
        target = self.repo / ".specstroy"
        target.mkdir()
        for name in ("archive.py", "sync.py", "versions.py", "template.html.in", ".gitattributes"):
            shutil.copyfile(HERE / name, target / name)
        record(self.log, "session_meta", {"id":THREAD})
        begin(self.log, "first", "첫 요청")
        end(self.log, "first", "첫 응답")
        subprocess.run([sys.executable, "-B", str(target / "sync.py"), "install", "--session", str(self.log),
                        "--thread", THREAD, "--title", "테스트"], cwd=self.repo, check=True, stdout=subprocess.DEVNULL)
        (self.repo / "notes.txt").write_text("initial")
        git(self.repo, "add", ".")
        git(self.repo, "commit", "-m", "initial")
        git(self.repo, "push", "-u", "origin", "v1.8")

    def archive_path(self, version="v1.8", branch="v1.8"):
        names = git(self.remote, "ls-tree", "-r", "--name-only", branch, "--", ".specstroy").splitlines()
        return next(p for p in names if (m := FILENAME.fullmatch(p)) and m["label"] == version)

    def remote_text(self, version="v1.8", branch="v1.8"):
        return git(self.remote, "show", f"{branch}:{self.archive_path(version, branch)}")

    def sync(self, *args, check=True):
        return subprocess.run([sys.executable, "-B", ".specstroy/sync.py", *args], cwd=self.repo,
                              capture_output=True, check=check)

    def test_push_with_staged_work_and_noop_push(self):
        begin(self.log, "next", "두 번째 요청")
        end(self.log, "next", "두 번째 응답")
        (self.repo / "feature.txt").write_text("feature")
        git(self.repo, "add", "feature.txt")
        git(self.repo, "commit", "-m", "feature")
        code = git(self.repo, "rev-parse", "HEAD")
        (self.repo / "staged.txt").write_text("kept staged")
        git(self.repo, "add", "staged.txt")
        (self.repo / "notes.txt").write_text("kept unstaged")
        git(self.repo, "push")
        tip = git(self.remote, "rev-parse", "refs/heads/v1.8")
        self.assertNotEqual(tip, code)
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), tip)
        self.assertEqual(git(self.repo, "diff", "--name-only", code, tip), self.archive_path())
        self.assertEqual(git(self.repo, "diff", "--cached", "--name-only"), "staged.txt")
        self.assertEqual(git(self.repo, "diff", "--name-only"), "notes.txt")
        self.assertIn("두 번째 응답", self.remote_text())
        git(self.repo, "push")
        self.assertEqual(git(self.remote, "rev-parse", "refs/heads/v1.8"), tip)
        begin(self.log, "third", "새 대화만 있음")
        end(self.log, "third", "세 번째 응답")
        git(self.repo, "push", "--dry-run")
        git(self.repo, "fetch", "origin")
        git(self.repo, "tag", "tag-only")
        git(self.repo, "push", "origin", "refs/tags/tag-only")
        self.assertNotIn("세 번째 응답", self.remote_text())
        git(self.repo, "push")
        self.assertIn("세 번째 응답", self.remote_text())

    def test_rejected_push_does_not_publish(self):
        peer = self.repo.parent / "peer"
        git(self.repo.parent, "clone", "-b", "v1.8", str(self.remote), str(peer))
        git(peer, "-c", "user.name=test", "-c", "user.email=test@example.invalid", "commit", "--allow-empty", "-m", "peer")
        git(peer, "push")
        begin(self.log, "again", "아직 공개 전")
        end(self.log, "again", "거부된 푸시")
        git(self.repo, "commit", "--allow-empty", "-m", "local change")
        head = git(self.repo, "rev-parse", "HEAD")
        self.assertNotEqual(git(self.repo, "push", check=False).returncode, 0)
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), head)
        self.assertNotIn("거부된 푸시", self.remote_text())

    def test_rollover_preview_and_newer_version_branch(self):
        frozen = self.remote_text()
        (self.repo / "staged.txt").write_text("unrelated")
        git(self.repo, "add", "staged.txt")
        self.sync("next", "v1.9")
        tip = git(self.repo, "rev-parse", "HEAD")
        self.sync("next", "v1.9")
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), tip)
        self.assertEqual(git(self.repo, "diff", "--cached", "--name-only"), "staged.txt")
        git(self.repo, "push")
        self.assertEqual(self.remote_text("v1.9"), frozen)
        begin(self.log, "next", "지금부터 v1.9")
        self.sync("export")
        path = self.repo / self.archive_path("v1.9")
        preview = path.read_bytes()
        end(self.log, "next", "v1.9의 답변")
        path.write_bytes(preview + b"manual edit")
        git(self.repo, "push")
        self.assertEqual(self.remote_text("v1.9"), frozen)
        self.assertEqual(path.read_bytes(), preview + b"manual edit")
        path.write_bytes(preview)
        git(self.repo, "push")
        self.assertEqual(self.remote_text(), frozen)
        second = self.remote_text("v1.9")
        self.assertIn("v1.9의 답변", second)
        self.assertEqual(git(self.repo, "diff", "--cached", "--name-only"), "staged.txt")
        self.assertEqual(git(self.repo, "diff", "--name-only", tip, "HEAD"), self.archive_path("v1.9"))
        self.assertNotEqual(self.sync("next", "v1.8", check=False).returncode, 0)
        git(self.repo, "switch", "-c", "v1.10")
        begin(self.log, "third", "세 번째 버전")
        end(self.log, "third", "새 브랜치 답변")
        git(self.repo, "push", "-u", "origin", "v1.10")
        self.assertEqual(self.remote_text("v1.9", "v1.10"), second)
        self.assertIn("새 브랜치 답변", self.remote_text("v1.10", "v1.10"))
        self.assertNotIn("새 브랜치 답변", self.remote_text("v1.9"))

    def test_version_switch_during_open_turn(self):
        begin(self.log, "open", "버전 경계의 요청")
        git(self.repo, "push")
        frozen = self.remote_text()
        self.sync("next", "v1.9")
        git(self.repo, "push")
        self.assertEqual(self.remote_text("v1.9"), frozen)
        end(self.log, "open", "경계 이후의 최종 답변")
        for _ in range(60):
            current = self.remote_text("v1.9")
            if "경계 이후의 최종 답변" in current:
                break
            time.sleep(0.3)
        self.assertEqual(self.remote_text(), frozen)
        self.assertIn("경계 이후의 최종 답변", current)
        self.assertEqual(checkpoint(current.encode())[1:], (2, 4, 2))
        self.wait_for_finisher()

    def wait_for_finisher(self):
        state = self.repo / ".git" / "specstroy-state"
        for _ in range(50):
            if not list(state.glob("finish-*")):
                return
            time.sleep(0.1)
        self.fail("The background export did not finish")

    def test_reply_saved_after_push_is_included_without_later_turn(self):
        begin(self.log, "active", "진행 중인 요청")
        git(self.repo, "push")
        self.assertIn("진행 중인 요청", self.remote_text())
        end(self.log, "active", "푸시가 끝난 후의 실제 최종 답변")
        begin(self.log, "later", "아직 푸시하지 않은 새 요청")
        end(self.log, "later", "새 요청 응답")
        for _ in range(60):
            text = self.remote_text()
            if "푸시가 끝난 후의 실제 최종 답변" in text:
                break
            time.sleep(0.3)
        self.assertIn("푸시가 끝난 후의 실제 최종 답변", text)
        self.assertNotIn("아직 푸시하지 않은 새 요청", text)
        self.wait_for_finisher()
        self.assertEqual(git(self.repo, "rev-parse", "HEAD"), git(self.remote, "rev-parse", "refs/heads/v1.8"))


if __name__ == "__main__":
    unittest.main()
