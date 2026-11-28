'use strict';

// The Android viewer can run both the socket and raster work on a dedicated worker.
// Browsers without transferable canvases use the same connection with full JPEG frames.
function createDirectStream(surface, notify, threaded) {
  let socket, session, currentEpoch, heartbeat, fullscreen = false;
  let decodingFrame, pendingFrame, announcedWidth = 0, announcedHeight = 0;
  const bitmapRenderer = !threaded && typeof createImageBitmap === 'function' && surface.getContext('bitmaprenderer');
  const painter = bitmapRenderer ? null : surface.getContext('2d', {alpha:false});
  if (!painter && !bitmapRenderer) throw Error('Canvas unavailable');
  const backup = threaded ? new OffscreenCanvas(1,1) : null;
  const backupPainter = backup?.getContext('2d', {alpha:false});
  let allowTiles = !!backupPainter, tileBase, tileFailures = 0;
  const emit = (event, transfer) => notify({session,...event}, transfer);
  const send = message => {
    if (socket?.readyState === WebSocket.OPEN) socket.send(JSON.stringify(message));
  };
  function frameReady(ws, recovery) {
    if (ws === socket && ws.readyState === WebSocket.OPEN)
      ws.send(JSON.stringify({type:'frame-ready', ...recovery}));
  }
  function releaseDecode(job, recovery) {
    clearTimeout(job.timer);
    for (const part of job.decoded) part.picture.close();
    if (job.image) {
      job.image.onload = job.image.onerror = null;
      job.image.removeAttribute('src');
      URL.revokeObjectURL(job.url);
    }
    frameReady(job.ws, recovery);
  }
  function resizeSurface(width, height) {
    if (surface.width !== width) surface.width = width;
    if (surface.height !== height) surface.height = height;
  }
  async function decodeTiles(job, bytes) {
    const data = new DataView(bytes);
    const key = data.getUint8(1) === 1, epoch = data.getInt32(2);
    const w = data.getUint16(6), h = data.getUint16(8);
    const tw = data.getUint16(10), th = data.getUint16(12);
    const cols = Math.ceil(w / tw), count = cols * Math.ceil(h / th);
    const id = data.getInt32(14), previous = data.getInt32(18), shift = data.getInt16(22);
    const layout = [epoch,w,h,tw,th].join('/') + '/';
    if (epoch !== currentEpoch || !w || !h || !tw || !th || w*h > 4608000 ||
        count > 256 || !id || key !== (previous === 0) || (!key && tileBase !== layout+previous))
      throw Error('Missing tile base');
    const ends = new Uint16Array(count), parts = [], copies = [], fills = [];
    for (let offset = 24; offset < bytes.byteLength;) {
      const index = data.getUint16(offset), col = data.getUint16(offset+2), row = data.getUint16(offset+4);
      const width = data.getUint16(offset+6), rows = data.getUint16(offset+8), length = data.getUint32(offset+10);
      offset += 14;
      const left = (index % cols)*tw, top = Math.floor(index/cols)*th, x = left+col, y = top+row;
      const tileW = Math.min(tw,w-left), tileH = Math.min(th,h-top);
      if (index >= count || !width || !rows || row < ends[index] || row+rows > tileH || col+width > tileW ||
          length > bytes.byteLength-offset ||
          (key && (!length || col !== 0 || row !== 0 || width !== tileW || rows !== tileH)))
        throw Error('Invalid image tile');
      ends[index] = row+rows;
      if (!length) {
        if (y+shift < 0 || y+shift+rows > h) throw Error('Invalid scroll copy');
        copies.push({x,y,w:width,h:rows});
        continue;
      }
      if (length === 4) {
        if (data.getUint8(offset+3) !== 255) throw Error('Invalid fill');
        const rgb = [0,1,2].map(i => data.getUint8(offset+i)).join(',');
        fills.push({x,y,w:width,h:rows,color:'rgb('+rgb+')'});
        offset += 4;
        continue;
      }
      const type = data.getUint8(offset) === 0x89 ? 'image/png' : 'image/jpeg';
      parts.push({x,y,w:width,h:rows,blob:new Blob([new Uint8Array(bytes,offset,length)], {type})});
      offset += length;
    }
    if (key && parts.length + fills.length !== count) throw Error('Incomplete keyframe');
    await Promise.all(parts.map(async part => {
      const picture = await createImageBitmap(part.blob);
      if (decodingFrame !== job) { picture.close(); return; }
      if (picture.width !== part.w || picture.height !== part.h) {
        picture.close(); throw Error('Invalid tile dimensions');
      }
      job.decoded.push({x:part.x,y:part.y,picture});
    }));
    if (decodingFrame !== job) return;
    if (copies.length) {
      if (backup.width !== w) backup.width = w;
      if (backup.height !== h) backup.height = h;
      backupPainter.drawImage(surface,0,0);
    }
    resizeSurface(w,h);
    for (const r of copies) painter.drawImage(backup,r.x,r.y+shift,r.w,r.h,r.x,r.y,r.w,r.h);
    for (const r of fills) {
      painter.fillStyle = r.color;
      painter.fillRect(r.x,r.y,r.w,r.h);
    }
    for (const part of job.decoded) painter.drawImage(part.picture,part.x,part.y);
    tileBase = layout+id;
  }
  function drawFrame(ws, bytes) {
    if (decodingFrame) {
      if (pendingFrame) frameReady(pendingFrame.ws, {keyframe:true});
      pendingFrame = {ws, bytes};
      return;
    }
    const tiled = new Uint8Array(bytes, 0, 1)[0] === 2;
    const job = {ws, decoded:[]};
    decodingFrame = job;
    function finish(picture, ok) {
      if (decodingFrame !== job) { picture?.close?.(); return; }
      decodingFrame = null;
      let recovery;
      try {
        if (ok && ws === socket) {
          if (picture) {
            resizeSurface(picture.naturalWidth || picture.width, picture.naturalHeight || picture.height);
            if (bitmapRenderer) bitmapRenderer.transferFromImageBitmap(picture);
            else painter.drawImage(picture, 0, 0);
            tileBase = null;
          }
          if (tiled) tileFailures = 0;
          if (announcedWidth !== surface.width || announcedHeight !== surface.height) {
            announcedWidth = surface.width;
            announcedHeight = surface.height;
            emit({type:'frame',width:surface.width,height:surface.height});
          }
        } else if (tiled) {
          tileBase = null;
          if (++tileFailures >= 2) allowTiles = false;
          recovery = {keyframe:true, disableTiles:!allowTiles};
        }
      } finally {
        picture?.close?.();
        releaseDecode(job, recovery);
        const next = pendingFrame;
        pendingFrame = null;
        if (next) drawFrame(next.ws, next.bytes);
      }
    }
    // Rotation can suspend an outstanding decode. Always return its frame credit.
    job.timer = setTimeout(() => finish(null,false), 1500);
    if (tiled) {
      decodeTiles(job,bytes).then(() => finish(null,true), () => finish(null,false));
      return;
    }
    const blob = new Blob([bytes], {type:'image/jpeg'});
    if (typeof createImageBitmap === 'function') {
      createImageBitmap(blob).then(picture => finish(picture,true), () => finish(null,false));
    } else {
      job.image = new Image();
      job.image.onload = () => finish(job.image,true);
      job.image.onerror = () => finish(null,false);
      job.url = URL.createObjectURL(blob);
      job.image.src = job.url;
    }
  }
  function clearFrame() {
    announcedWidth = announcedHeight = 0;
    tileBase = null;
    if (decodingFrame) {
      const job = decodingFrame;
      decodingFrame = null;
      releaseDecode(job, {keyframe:true});
    }
    if (pendingFrame) { frameReady(pendingFrame.ws, {keyframe:true}); pendingFrame = null; }
    surface.width = surface.height = 1;
    if (backup) backup.width = backup.height = 1;
  }

  function stop() {
    clearInterval(heartbeat);
    const old = socket;
    socket = null;
    old?.close();
    clearFrame();
    currentEpoch = null;
  }
  function open(request) {
    stop();
    session = request.session;
    fullscreen = request.fullscreen;
    const ws = new WebSocket('ws://' + location.host + '/live?frameAck=1&tiles=' + Number(allowTiles)
      + '&fullscreen=' + Number(fullscreen));
    socket = ws;
    ws.binaryType = 'arraybuffer';
    ws.onopen = () => {
      if (ws !== socket) return;
      send({type:'fullscreen', active:fullscreen});
      heartbeat = setInterval(() => send({type:'ping'}), 4000);
      emit({type:'open'});
    };
    ws.onmessage = ({data}) => {
      if (ws !== socket) return;
      if (typeof data === 'string') {
        const meta = JSON.parse(data);
        if (meta.type === 'display' && meta.width && meta.height) {
          if (currentEpoch !== meta.epoch) clearFrame();
          currentEpoch = meta.epoch;
          emit({type:'display', meta});
        }
      } else if (data.byteLength) {
        if (new Uint8Array(data,0,1)[0] === 1) emit({type:'audio', packet:data}, [data]);
        else drawFrame(ws,data);
      }
    };
    ws.onclose = event => {
      if (ws !== socket) return;
      stop();
      emit({type:'closed', code:event.code});
    };
    ws.onerror = () => ws.close();
  }
  return request => {
    if (request.op === 'open') open(request);
    else if (request.op === 'close') stop();
    else if (request.op === 'send' && request.session === session) {
      if (request.message.type === 'fullscreen') fullscreen = request.message.active;
      send(request.message);
    }
  };
}
