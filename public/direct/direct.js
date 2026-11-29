'use strict';
const el = id => document.getElementById(id);
let display, context, audioTime = 0, reconnect, frameWatch;
let active = true, sound = true, connected = false, session = 0, route;
const sources = new Set();
const status = value => { el('status').textContent = value; };
const send = message => route?.({op:'send',session,message});
function soundLabel() {
  const playing = sound && context?.state === 'running';
  el('audio').lastElementChild.textContent = playing ? '소리 끄기' : '소리 켜기';
  el('audio').setAttribute('aria-pressed', String(playing));
}
function unlock() {
  if (!sound || context?.state === 'running') return;
  try {
    if (!context) {
      context = new AudioContext({latencyHint: 'interactive'});
      context.onstatechange = soundLabel;
    }
    if (context.state !== 'running') context.resume().catch(() => {});
    soundLabel();
  } catch { el('info').textContent = '이 브라우저에서 재생음을 열 수 없습니다.'; }
}
function clearSound() {
  for (const source of sources) { try { source.stop(); } catch {} }
  sources.clear();
  audioTime = 0;
}
function audio(packet) {
  if (!sound || context?.state !== 'running') return;
  const samples = Math.floor((packet.byteLength - 1) / 4);
  if (!samples) return;
  const bytes = new DataView(packet, 1);
  const buffer = context.createBuffer(2, samples, 48000);
  for (let channel = 0; channel < 2; channel++) {
    const data = buffer.getChannelData(channel);
    for (let i = 0; i < samples; i++) data[i] = bytes.getInt16(4*i + 2*channel, true)/32768;
  }
  const now = context.currentTime;
  if (audioTime > now + .30) clearSound();
  if (audioTime < now + .004) audioTime = now + .045;
  const source = context.createBufferSource();
  source.buffer = buffer; source.connect(context.destination); sources.add(source);
  source.onended = () => sources.delete(source);
  source.start(audioTime); audioTime += buffer.duration;
}

const controls = createFoldViewer(send, unlock, status);
const fullscreen = () => document.fullscreenElement === el('viewer');
function clearView() {
  clearTimeout(frameWatch);
  const surface = el('screen');
  surface.hidden = true;
  delete surface.dataset.frameWidth;
  delete surface.dataset.frameHeight;
  clearSound();
  controls.update(null);
  display = null;
}
function handleStream(event) {
  if (event.session !== session) return;
  if (event.type === 'audio') { audio(event.packet); return; }
  if (event.type === 'open') { unlock(); return; }
  if (event.type === 'frame') {
    const surface = el('screen');
    if (!surface.dataset.frameWidth) window.FoldDisplay?.setViewerSession?.(true);
    surface.dataset.frameWidth = event.width;
    surface.dataset.frameHeight = event.height;
    surface.hidden = false;
    clearTimeout(frameWatch);
    status('연결됨');
    return;
  }
  if (event.type === 'display') {
    const meta = event.meta;
    if (display?.epoch !== meta.epoch) {
      el('screen').hidden = true;
      controls.update(meta);
      clearTimeout(frameWatch);
      el('loading').textContent = '상대 폰의 화면을 기다리는 중';
      frameWatch = setTimeout(() => {
        el('loading').textContent = '공유 폰의 다른 화면 미러링을 닫고 화면 공유를 다시 시작하세요.';
      }, 7000);
    }
    display = meta;
    el('info').textContent = !meta.control ? '보기 전용입니다. 터치하려면 상대 폰에서 전체 화면 공유를 선택하세요.'
      : meta.hostMuteFailed ? '공유 폰을 음소거할 수 없어 화면만 전송합니다.'
      : meta.audio ? '' : '상대 폰이 화면만 공유하고 있습니다.';
    el('audio').disabled = !meta.audio;
    return;
  }
  if (event.type === 'closed') {
    connected = false;
    if (!document.hidden) window.FoldDisplay?.setViewerSession?.(false);
    clearView();
    if (!active || document.hidden) return;
    status(event.code === 1008 ? '다른 뷰어가 연결 중' : '다시 연결 중');
    reconnect = setTimeout(connect,2500);
  }
}
function connect() {
  clearTimeout(reconnect);
  if (!route || !active || document.hidden || connected) return;
  connected = true;
  status('연결 중');
  route({op:'open',session:++session,fullscreen:fullscreen()});
}
function suspend() {
  clearTimeout(reconnect);
  session++;
  connected = false;
  route?.({op:'close'});
  clearView();
}
function startRenderer() {
  const canvas = el('screen');
  let worker, transferred = false, fellBack = false, startup;
  function fallback() {
    if (fellBack) return;
    fellBack = true;
    route = null;
    clearTimeout(startup);
    if (worker) { worker.terminate(); worker = null; }
    connected = false;
    session++;
    clearView();
    let target = canvas;
    if (transferred) {
      target = canvas.cloneNode(false);
      canvas.replaceWith(target);
    }
    route = createDirectStream(target,handleStream,false);
    connect();
  }
  if (!canvas.transferControlToOffscreen || typeof Worker !== 'function') { fallback(); return; }
  try {
    worker = new Worker('/stream-worker.js');
    startup = setTimeout(fallback,3500);
    worker.onerror = fallback;
    worker.onmessage = ({data}) => {
      if (!worker) return;
      if (data.type === 'available') {
        try {
          const offscreen = canvas.transferControlToOffscreen();
          transferred = true;
          worker.postMessage({op:'init',canvas:offscreen},[offscreen]);
        } catch { fallback(); }
      } else if (data.type === 'ready') {
        clearTimeout(startup);
        route = message => worker.postMessage(message);
        connect();
      } else if (data.type === 'unavailable') fallback();
      else handleStream(data);
    };
  } catch { fallback(); }
}
document.addEventListener('fullscreenchange', () => send({type:'fullscreen',active:fullscreen()}));
document.querySelectorAll('[data-key]').forEach(button => {
  button.onclick = () => send({type:'key', key:button.dataset.key, epoch:display?.epoch});
});
el('audio').onclick = () => {
  if (context?.state !== 'running' && sound) unlock();
  else { sound = !sound; if (sound) unlock(); else clearSound(); }
  soundLabel();
};
el('disconnect').onclick = () => {
  active = !active;
  if (active) connect();
  else {
    window.FoldDisplay?.setViewerSession?.(false);
    suspend();
    status('연결 종료');
  }
  el('disconnect').textContent = active ? '연결 종료' : '다시 연결';
};
document.addEventListener('visibilitychange', () => { if (document.hidden) suspend(); else connect(); });
window.addEventListener('pagehide', suspend);
window.addEventListener('pageshow', event => { if (event.persisted) connect(); });
startRenderer();

