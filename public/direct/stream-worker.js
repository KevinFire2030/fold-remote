'use strict';
importScripts('/frames.js');
let stream;
self.onmessage = ({data}) => {
  if (data.op === 'init') {
    try {
      stream = createDirectStream(data.canvas,(event,buffers) => self.postMessage(event,buffers || []),true);
      self.postMessage({type:'ready'});
    } catch { self.postMessage({type:'unavailable'}); }
  } else if (stream) stream(data);
};
self.postMessage({type:typeof OffscreenCanvas === 'function' && typeof createImageBitmap === 'function'
  ? 'available' : 'unavailable'});
