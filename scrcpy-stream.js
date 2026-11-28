// scrcpy 3.3.4's local protocol is version-specific. Never expose its ADB socket.
const net = require('net');
const crypto = require('crypto');
const {spawn, execFile} = require('child_process');
const {WebSocketServer, WebSocket} = require('ws');
const {packets, relayVideo} = require('./scrcpy-media');
const {adb: ADB, ffmpeg: FFMPEG, serial: SERIAL, scrcpyServer} = require('./relay-config');
const TOKEN = process.env.FOLD_REMOTE_TOKEN;
const adb = args => new Promise((resolve, reject) => execFile(ADB, ['-s', SERIAL, ...args], {windowsHide:true, timeout:12000}, (e, out) => e ? reject(e) : resolve(out.trim())));
const pause = ms => new Promise(resolve => setTimeout(resolve, ms));
function connect(port) { return new Promise((resolve, reject) => { const s=net.connect(port,'127.0.0.1'); s.once('connect',()=>resolve(s)); s.once('error',reject); }); }
function waitDummy(s) { return new Promise((resolve,reject)=>{const timer=setTimeout(()=>{s.destroy();reject(Error('scrcpy startup timeout'))},1000);s.once('data',function onData(data){clearTimeout(timer);if(data[0]!==0){s.destroy();reject(Error('invalid scrcpy handshake'));return}if(data.length>1)s.unshift(data.subarray(1));s.pause();resolve()});s.once('close',()=>{clearTimeout(timer);reject(Error('scrcpy not ready'))});s.once('error',reject)}); }
function jpegSize(frame) { let i=2; while(i+9<frame.length){ if(frame[i++]!==0xff) continue; let marker=frame[i++]; if(marker===0xd8||marker===0xd9)continue; let len=frame.readUInt16BE(i); if(len<2||i+len>frame.length)break; if([0xc0,0xc1,0xc2].includes(marker))return [frame.readUInt16BE(i+5),frame.readUInt16BE(i+3)]; i+=len; } return null; }

module.exports = function attach(server) {
  const wss = new WebSocketServer({noServer:true, maxPayload:2048});
  let session=null, starting=null, idleTimer=null, owner=null, lastPos=null;
  const clients = () => [...wss.clients].filter(ws => ws.authorized && ws.readyState === WebSocket.OPEN);
  function stop() {
    if (!session) return;
    const s = session;
    session = owner = lastPos = null;
    s.stopVideo?.();
    s.video.destroy();
    s.audio.destroy();
    s.control.destroy();
    s.device.kill();
    adb(['forward', '--remove', `tcp:${s.port}`]).catch(() => {});
  }
  function sendFrame(ws, s) {
    if (!s.frame || !s.size || ws.bufferedAmount >= 250000) return;
    if (ws.displayEpoch !== s.epoch) {
      ws.send(JSON.stringify({type:'display', width:s.size[0], height:s.size[1], epoch:s.epoch}));
      ws.displayEpoch = s.epoch;
    }
    ws.send(s.frame, {binary:true});
  }
  async function streamAudio(s) {
    for await (const {config, payload} of packets(s.audio)) {
      if (session !== s) return;
      if (config || !payload.length) continue;
      if (payload.length % 4) throw Error('Invalid stereo PCM frame');
      const packet = Buffer.allocUnsafe(payload.length + 1);
      packet[0] = 1;
      payload.copy(packet, 1);
      for (const ws of clients()) {
        if (ws.audio && ws.bufferedAmount < 250000) ws.send(packet, {binary:true});
      }
    }
  }
  async function start() {
    if(session) return session;
    if(starting) return starting;
    starting=(async()=>{
      await adb(['push',scrcpyServer,'/data/local/tmp/fold-remote-scrcpy.jar']);
      const scid=crypto.randomBytes(4).readUInt32BE() & 0x7fffffff, name='scrcpy_'+scid.toString(16).padStart(8,'0');
      const port=Number(await adb(['forward','tcp:0','localabstract:'+name]));
      const device=spawn(ADB,['-s',SERIAL,'shell','CLASSPATH=/data/local/tmp/fold-remote-scrcpy.jar','app_process','/','com.genymobile.scrcpy.Server','3.3.4',`scid=${scid.toString(16)}`,'tunnel_forward=true','audio=true','audio_codec=raw','control=true','send_dummy_byte=true','send_device_meta=false','send_codec_meta=false','send_frame_meta=true','max_size=1600','max_fps=30','video_bit_rate=4000000','clipboard_autosync=false','cleanup=false'],{windowsHide:true,stdio:['ignore','ignore','pipe']});
      device.stderr.on('data', d=>console.error('scrcpy:',d.toString().trim())); device.on('error',e=>console.error(e.message));
      let video,audio,control;
      try { for(let i=0;i<50;i++){try{video=await connect(port);await waitDummy(video);break}catch{video?.destroy();video=null;await pause(100)}} if(!video)throw Error('scrcpy video connection failed'); audio=await connect(port); control=await connect(port); }
      catch(e){video?.destroy();audio?.destroy();control?.destroy();device.kill();await adb(['forward','--remove',`tcp:${port}`]).catch(()=>{});throw e}
      const s={port,device,video,audio,control,size:null,frame:null,epoch:0,exitPending:false,lastExit:0}; session=s;
      control.on('error',()=>{}); control.on('data',()=>{});
      const ended=()=>{if(session===s){stop();for(const ws of clients())ws.close(1011,'stream ended')}};
      device.once('exit',ended); video.once('close',ended); control.once('close',ended);
      s.stopVideo = relayVideo(video, FFMPEG, () => {
        if (owner && lastPos) touch(owner, {action:'cancel', ...lastPos});
        owner = lastPos = s.frame = s.size = null;
        s.epoch++;
      }, frame => {
        const size = jpegSize(frame);
        if (!size || session !== s) return;
        s.size = size;
        s.frame = frame;
        for (const ws of clients()) sendFrame(ws, s);
      }, ended);
      streamAudio(s).catch(e => { if (session === s) console.error('audio:', e.message); });
      return s;
    })().finally(()=>{starting=null}); return starting;
  }
  function touch(ws, msg) {
    const s=session; if(!s?.size || !['down','move','up','cancel'].includes(msg.action) || !Number.isInteger(msg.x) || !Number.isInteger(msg.y) || msg.x<0 || msg.x>10000 || msg.y<0 || msg.y>10000) return;
    if (msg.epoch !== undefined && msg.epoch !== s.epoch) return;
    if(msg.action==='down'){if(owner)return;owner=ws} else if(owner!==ws)return;
    const [w,h]=s.size, x=Math.min(w-1,Math.round(msg.x*w/10000)), y=Math.min(h-1,Math.round(msg.y*h/10000));
    const action={down:0,up:1,move:2,cancel:3}[msg.action]; const b=Buffer.alloc(32); b[0]=2;b[1]=action;b.writeBigUInt64BE(0n,2);b.writeInt32BE(x,10);b.writeInt32BE(y,14);b.writeUInt16BE(w,18);b.writeUInt16BE(h,20);b.writeUInt16BE(action===1||action===3?0:65535,22);s.control.write(b); lastPos={x:msg.x,y:msg.y}; if(action===1||action===3){owner=null;lastPos=null}
  }
  async function exitYouTube(ws, epoch) {
    const s = session;
    const current = () => s && s === session && ws.readyState === WebSocket.OPEN &&
      ws.displayEpoch === epoch && s.epoch === epoch && s.size && s.size[0] > s.size[1];
    if (!current() || s.exitPending || Date.now() - s.lastExit < 900) return;
    s.exitPending = true;
    try {
      const top = await adb(['shell', 'dumpsys', 'activity', 'top-resumed']);
      if (!/^\s*packageName=com\.google\.android\.youtube\s/m.test(top)) return;
      if (!/^\s*requestedOrientation=SCREEN_ORIENTATION_(?:[A-Z]+_)?LANDSCAPE\b/m.test(top)) {
        // Some versions allow sensor rotation. Verify that the player fills the
        // display before using Back, so swiping a landscape feed stays a scroll.
        const tree = await adb(['exec-out', 'uiautomator', 'dump', '/dev/tty']);
        const display = tree.match(/<node\b[^>]*\bbounds="([^"]+)"/)?.[1];
        const player = tree.match(/<node\b[^>]*resource-id="com\.google\.android\.youtube:id\/watch_player"[^>]*\bbounds="([^"]+)"/)?.[1];
        if (!player || player !== display) return;
      }
      if (!current()) return;
      s.lastExit = Date.now();
      await adb(['shell', 'input', 'keyevent', 'BACK']);
    } catch (e) { console.error('exit YouTube:', e.message); }
    finally { s.exitPending = false; }
  }
  server.on('upgrade',(req,socket,head)=>{ let origin;try{origin=new URL(req.headers.origin).host}catch{socket.destroy();return} if(req.url!=='/api/live'||origin!==req.headers.host){socket.destroy();return} wss.handleUpgrade(req,socket,head,ws=>wss.emit('connection',ws)); });
  wss.on('connection', ws => {
    const timer = setTimeout(() => ws.close(), 5000);
    ws.on('error', () => {});
    ws.on('message', async (data, binary) => {
      if (binary) return;
      let msg;
      try { msg = JSON.parse(data.toString()); } catch { return; }
      if (!msg || typeof msg !== 'object') return;
      if (!ws.authorized) {
        const a = Buffer.from(typeof msg.token === 'string' ? msg.token : '');
        const b = Buffer.from(TOKEN);
        if (a.length !== b.length || !crypto.timingSafeEqual(a,b)) { ws.close(1008); return; }
        clearTimeout(timer);
        clearTimeout(idleTimer);
        ws.authorized = true;
        ws.audio = msg.audio === true;
        try {
          const s = await start();
          if (ws.readyState === WebSocket.OPEN) {
            ws.send(JSON.stringify({status:'ready'}));
            sendFrame(ws, s);
          }
        } catch (e) { console.error(e.message); ws.close(1011,'device unavailable'); }
        return;
      }
      if (msg.type === 'touch') touch(ws, msg);
      if (msg.type === 'exit-youtube') await exitYouTube(ws, msg.epoch);
    });
    ws.on('close', () => {
      clearTimeout(timer);
      if (owner === ws && lastPos) touch(ws, {action:'cancel', ...lastPos});
      if (!clients().length) idleTimer = setTimeout(stop, 5000);
    });
  });
};
