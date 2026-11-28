function createFoldViewer(send, unlockAudio, status) {
  const viewer = document.querySelector('#viewer');
  const screenArea = viewer.querySelector('.screen');
  const button = document.querySelector('#fullscreen');
  const viewport = matchMedia('(orientation: landscape)');
  const handheld = matchMedia('(pointer: coarse)');
  let display = null;
  let gesture = null;
  let swipeTimer;
  let sawLandscapeTilt = false;
  let portraitTiltSince = 0;

  const fullscreen = () => document.fullscreenElement === viewer;
  const landscapeVideo = () => display && display.width > display.height;
  function resetGestures() {
    clearTimeout(swipeTimer);
    if (gesture) touch('cancel', gesture.last);
    gesture = null;
    sawLandscapeTilt = false;
    portraitTiltSince = 0;
  }
  function layout() {
    const active = fullscreen() && display;
    const landscape = !!landscapeVideo();
    const sideways = active && landscape !== viewport.matches;
    viewer.dataset.turn = sideways && handheld.matches ? (landscape ? 'cw' : 'ccw') : '';
    viewer.classList.toggle('fit-aspect', !!sideways && !handheld.matches);
    if (fullscreen()) window.FoldDisplay?.setOrientation(active ? (landscape ? 'landscape' : 'portrait') : 'auto');
  }
  function update(next) {
    resetGestures();
    display = next;
    layout();
  }
  function exitVideo(epoch) {
    if (fullscreen() && landscapeVideo() && display.epoch === epoch && !document.hidden) {
      send({type:'exit-youtube', epoch});
    }
  }
  function point(event) {
    const rect = viewer.querySelector('#screen').getBoundingClientRect();
    const clamp = n => Math.min(1, Math.max(0, n));
    let x = clamp((event.clientX - rect.left) / rect.width);
    let y = clamp((event.clientY - rect.top) / rect.height);
    if (viewer.dataset.turn === 'cw') [x, y] = [y, 1 - x];
    if (viewer.dataset.turn === 'ccw') [x, y] = [1 - y, x];
    return {x:Math.round(x * 10000), y:Math.round(y * 10000)};
  }
  function touch(action, position) {
    send({type:'touch', action, epoch:display?.epoch, ...position});
  }
  screenArea.onpointerdown = event => {
    if (gesture || event.target.id !== 'screen') return;
    event.preventDefault();
    const start = point(event);
    gesture = {id:event.pointerId, start, last:start};
    event.target.setPointerCapture(event.pointerId);
    touch('down', start);
    unlockAudio();
  };
  screenArea.onpointermove = event => {
    if (gesture?.id !== event.pointerId) return;
    gesture.last = point(event);
    touch('move', gesture.last);
  };
  screenArea.onpointercancel = event => {
    if (gesture?.id !== event.pointerId) return;
    touch('cancel', point(event));
    gesture = null;
  };
  screenArea.onpointerup = event => {
    if (gesture?.id !== event.pointerId) return;
    const start = gesture.start;
    const end = point(event);
    touch('up', end);
    gesture = null;
    if (!fullscreen() || !landscapeVideo()) return;
    const dx = Math.abs(end.x - start.x) * display.width;
    const dy = (end.y - start.y) * display.height;
    if (end.y - start.y >= 1600 && dy > 1.3 * dx) {
      // First allow YouTube to handle the real swipe. A display change cancels
      // this fallback so Back cannot also dismiss the portrait watch page.
      const epoch = display.epoch;
      clearTimeout(swipeTimer);
      swipeTimer = setTimeout(() => exitVideo(epoch), 600);
    }
  };
  const displayLandscape = () => screen.orientation?.type ?
    screen.orientation.type.startsWith('landscape') : viewport.matches;
  let wasLandscape = displayLandscape();
  function turned() {
    const nowLandscape = displayLandscape();
    if (wasLandscape && !nowLandscape) exitVideo(display?.epoch);
    wasLandscape = nowLandscape;
    layout();
  }
  if (screen.orientation?.addEventListener) screen.orientation.addEventListener('change', turned);
  else window.addEventListener('orientationchange', turned);
  viewport.addEventListener('change', layout);
  window.addEventListener('fold-display-ready', layout);
  window.addEventListener('fold-physical-portrait', () => exitVideo(display?.epoch));
  // Browser fallback for a phone whose system rotation is locked. Ignore an
  // initial portrait or flat position when the video first goes fullscreen.
  function motion(event) {
    if (!fullscreen() || !landscapeVideo()) return;
    const gravity = event.accelerationIncludingGravity;
    if (!gravity) return;
    const x = Math.abs(gravity.x), y = Math.abs(gravity.y);
    if (x > 6.5 && x > 1.5 * y) sawLandscapeTilt = true;
    if (!sawLandscapeTilt || y < 6.5 || y < 1.5 * x) { portraitTiltSince = 0; return; }
    const now = performance.now();
    if (!portraitTiltSince) portraitTiltSince = now;
    if (now - portraitTiltSince >= 250) {
      sawLandscapeTilt = false;
      exitVideo(display.epoch);
    }
  }
  button.onclick = async () => {
    unlockAudio();
    try {
      if (fullscreen()) await document.exitFullscreen();
      else await viewer.requestFullscreen();
    } catch { status('전체 화면을 지원하지 않습니다'); }
  };
  document.addEventListener('fullscreenchange', () => {
    resetGestures();
    wasLandscape = displayLandscape();
    button.textContent = fullscreen() ? '⤢ 전체 화면 종료' : '⛶ 전체 화면';
    button.setAttribute('aria-pressed', String(fullscreen()));
    if (fullscreen() && handheld.matches && !window.FoldDisplay) window.addEventListener('devicemotion', motion);
    else window.removeEventListener('devicemotion', motion);
    layout();
  });
  return {update};
}
