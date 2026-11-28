const $ = s => document.querySelector(s); let token = sessionStorage.getItem('fold-token') || ''; let active = false; let imageUrl; let socket; let retry; let connecting=false; let audioContext; let audioEnabled=true; let audioTime=0; const audioSources=new Set();
const status = t => $('#status').textContent = t;
async function request(url, options={}) { const response = await fetch(url,{...options,headers:{'X-Remote-Token':token,...options.headers},cache:'no-store'}); if (!response.ok) throw Error(response.status === 401 ? '접속 키가 올바르지 않습니다' : '기기 연결을 확인하세요'); return response; }
function unlockAudio(){if(!audioEnabled)return;try{audioContext ||= new (window.AudioContext || window.webkitAudioContext)({latencyHint:'interactive'});if(audioContext.state!=='running')audioContext.resume().catch(()=>{});}catch{status('이 기기에서 소리를 재생할 수 없습니다')}}
function clearAudio(){for(const source of audioSources){try{source.stop()}catch{}}audioSources.clear();audioTime=0}
function playAudio(bytes){if(!audioEnabled||!audioContext||audioContext.state!=='running'||bytes.byteLength<5)return;const view=new DataView(bytes,1);const samples=Math.floor(view.byteLength/4);const buffer=audioContext.createBuffer(2,samples,48000);const left=buffer.getChannelData(0),right=buffer.getChannelData(1);for(let i=0;i<samples;i++){left[i]=view.getInt16(i*4,true)/32768;right[i]=view.getInt16(i*4+2,true)/32768}const now=audioContext.currentTime;if(audioTime>now+.5)clearAudio();if(audioTime<now+.01)audioTime=now+.12;const source=audioContext.createBufferSource();source.buffer=buffer;source.connect(audioContext.destination);audioSources.add(source);source.onended=()=>audioSources.delete(source);source.start(audioTime);audioTime+=buffer.duration}
$('#audio').onclick=()=>{audioEnabled=!audioEnabled;$('#audio').textContent=audioEnabled?'🔊 소리 켜짐':'🔇 소리 꺼짐';$('#audio').setAttribute('aria-pressed',String(audioEnabled));if(audioEnabled)unlockAudio();else clearAudio()};
const viewerControls = createFoldViewer(message => {
  if (socket?.readyState === WebSocket.OPEN) socket.send(JSON.stringify(message));
}, unlockAudio, status);
function connectStream() {
  if (!active) return;
  clearTimeout(retry);
  if (socket) { socket.onclose = null; socket.close(); clearAudio(); }
  viewerControls.update(null);
  status('화면 연결 중');
  const ws = new WebSocket((location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/api/live');
  socket = ws;
  ws.binaryType = 'arraybuffer';
  ws.onopen = () => ws.send(JSON.stringify({token, audio:true}));
  ws.onmessage = e => {
    if (ws !== socket) return;
    if (typeof e.data === 'string') {
      const message = JSON.parse(e.data);
      if (message.type === 'display') viewerControls.update(message);
      return;
    }
    if (!e.data.byteLength) return;
    if (new Uint8Array(e.data, 0, 1)[0] === 1) { playAudio(e.data); return; }
    const next = URL.createObjectURL(new Blob([e.data], {type:'image/jpeg'}));
    $('#screen').src = next;
    if (imageUrl) URL.revokeObjectURL(imageUrl);
    imageUrl = next;
    if ($('#status').textContent !== '연결됨') status('연결됨');
  };
  ws.onclose = () => {
    if (socket !== ws) return;
    viewerControls.update(null);
    clearAudio();
    if (active) { status('다시 연결 중'); retry = setTimeout(connectStream, 1500); }
  };
  ws.onerror = () => ws.close();
}
$('#form').onsubmit=async e=>{e.preventDefault();if(connecting)return;connecting=true;unlockAudio();token=$('#token').value;try{await request('/api/frame');sessionStorage.setItem('fold-token',token);localStorage.setItem('fold-saved-token',token);$('#login').hidden=true;$('#remote').hidden=false;active=true;connectStream()}catch(err){status(err.message)}finally{connecting=false}};
$('#disconnect').onclick=()=>{active=false;clearTimeout(retry);clearAudio();if(socket)socket.close();token='';sessionStorage.removeItem('fold-token');$('#remote').hidden=true;$('#login').hidden=false;$('#token').value=localStorage.getItem('fold-saved-token') || '';status('연결 대기')};
async function input(data){try{await request('/api/input',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(data)})}catch(e){status(e.message)}}
document.querySelectorAll('[data-key]').forEach(b=>b.onclick=()=>input({type:'key',key:b.dataset.key}));
$('#token').value=token || localStorage.getItem('fold-saved-token') || '';
if(token)$('#form').requestSubmit();
