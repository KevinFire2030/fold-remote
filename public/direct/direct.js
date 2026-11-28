'use strict';
const el = id => document.getElementById(id);
let socket, display, frameUrl, context, audioTime = 0, reconnect, heartbeat;
let active = true, sound = true, frameWatch;
let decodingFrame, pendingFrame;
const sources = new Set();
const status = value => { el('status').textContent = value; };
function soundLabel() {
  const playing = sound && context?.state === 'running';
  el('audio').lastElementChild.textContent = playing ? '소리 끄기' : '소리 켜기';
  el('audio').setAttribute('aria-pressed', String(playing));
}
const send = message => {
  if (socket?.readyState === WebSocket.OPEN) socket.send(JSON.stringify(message));
};
function unlock() {
  if (!sound) return;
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
function frameReady(ws) {
  if (ws === socket && ws.readyState === WebSocket.OPEN) ws.send('{"type":"frame-ready"}');
}
function drawFrame(ws, bytes) {
  if (decodingFrame) {
    if (pendingFrame) frameReady(pendingFrame.ws);
    pendingFrame = {ws, bytes};
    return;
  }
  const image = new Image();
  const url = URL.createObjectURL(new Blob([bytes], {type:'image/jpeg'}));
  const job = {ws, image, url};
  decodingFrame = job;
  function finish(ok) {
    if (decodingFrame !== job) return;
    decodingFrame = null;
    clearTimeout(job.timer);
    if (ok && ws === socket) {
      const previous = frameUrl;
      frameUrl = url;
      el('screen').src = url;
      if (previous) URL.revokeObjectURL(previous);
      clearTimeout(frameWatch);
      if (el('status').textContent !== '연결됨') status('연결됨');
    } else { URL.revokeObjectURL(url); }
    frameReady(ws);
    const next = pendingFrame;
    pendingFrame = null;
    if (next) drawFrame(next.ws, next.bytes);
  }
  // Decode offscreen so replacing the visible image cannot abort its own replacement.
  // Some WebViews suspend a decode during window rotation without settling its promise.
  job.timer = setTimeout(() => finish(image.complete && image.naturalWidth > 0), 1500);
  if (!image.decode) {
    image.onload = () => finish(true);
    image.onerror = () => finish(false);
  }
  image.src = url;
  if (image.decode) image.decode().then(() => finish(true), () => finish(false));
}
function clearFrame() {
  clearTimeout(frameWatch);
  if (decodingFrame) {
    const job = decodingFrame;
    decodingFrame = null;
    clearTimeout(job.timer);
    job.image.removeAttribute('src');
    URL.revokeObjectURL(job.url);
    frameReady(job.ws);
  }
  if (pendingFrame) { frameReady(pendingFrame.ws); pendingFrame = null; }
  el('screen').removeAttribute('src');
  if (frameUrl) URL.revokeObjectURL(frameUrl);
  frameUrl = null;
}
function connect() {
  clearTimeout(reconnect); clearInterval(heartbeat);
  const ws = new WebSocket('ws://' + location.host + '/live?frameAck=1');
  socket = ws; ws.binaryType = 'arraybuffer'; status('연결 중');
  ws.onopen = () => {
    heartbeat = setInterval(() => send({type:'ping'}), 4000);
    unlock();
  };
  ws.onmessage = ({data}) => {
    if (ws !== socket) return;
    if (typeof data === 'string') {
      const meta = JSON.parse(data);
      if (meta.type === 'display' && meta.width && meta.height) {
        if (display?.epoch !== meta.epoch) {
          clearFrame();
          controls.update(meta);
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
      }
      return;
    }
    if (!data.byteLength) return;
    if (new Uint8Array(data)[0] === 1) { audio(data); return; }
    drawFrame(ws, data);
  };
  ws.onclose = event => {
    if (ws !== socket) return;
    clearInterval(heartbeat); clearSound(); clearFrame(); controls.update(null); display = null;
    if (!active || document.hidden) return;
    status(event.code === 1008 ? '다른 뷰어가 연결 중' : '다시 연결 중');
    reconnect = setTimeout(connect, 2500);
  };
  ws.onerror = () => ws.close();
}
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
  else {clearTimeout(reconnect); clearInterval(heartbeat); socket?.close(); clearSound(); clearFrame(); status('연결 종료');}
  el('disconnect').textContent = active ? '연결 종료' : '다시 연결';
};
function suspend() {
  clearTimeout(reconnect); clearInterval(heartbeat);
  const previous = socket; socket = null; previous?.close();
  clearSound(); clearFrame(); display = null; controls.update(null);
}
document.addEventListener('visibilitychange', () => {
  if (document.hidden) suspend();
  else if (active && !socket) connect();
});
window.addEventListener('pagehide', suspend);
window.addEventListener('pageshow', event => { if(event.persisted && active && !socket) connect(); });
connect();

