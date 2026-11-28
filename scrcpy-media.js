const { spawn } = require('node:child_process');

// scrcpy 3.3.4: 8 bytes of PTS/flags and 4 bytes of payload length (big endian).
// Reading packet boundaries also keeps metadata out of the raw stereo PCM.
async function* packets(socket) {
  let pending = Buffer.alloc(0);
  for await (const chunk of socket) {
    pending = pending.length ? Buffer.concat([pending, chunk]) : chunk;
    while (pending.length >= 12) {
      const size = pending.readUInt32BE(8);
      if (size > 16 * 1024 * 1024) throw Error('Invalid scrcpy packet length');
      if (pending.length < 12 + size) break;
      const config = (pending[0] & 0x80) !== 0;
      const payload = pending.subarray(12, 12 + size);
      pending = pending.subarray(12 + size);
      yield { config, payload };
    }
  }
}

const jpegStart = Buffer.from([0xff, 0xd8]);
const jpegEnd = Buffer.from([0xff, 0xd9]);
function readJpegs(output, publish) {
  let pending = Buffer.alloc(0);
  output.on('data', chunk => {
    pending = Buffer.concat([pending, chunk]);
    for (;;) {
      const first = pending.indexOf(jpegStart);
      if (first < 0) {
        pending = pending.subarray(Math.max(0, pending.length - 1));
        return;
      }
      pending = pending.subarray(first);
      const last = pending.indexOf(jpegEnd, 2);
      if (last < 0) return;
      publish(pending.subarray(0, last + 2));
      pending = pending.subarray(last + 2);
    }
  });
}

// FFmpeg's MJPEG encoder keeps its initial dimensions. Start a fresh encoder
// at scrcpy's next H.264 configuration, before sending its first keyframe.
function relayVideo(socket, ffmpeg, reset, publish, failed) {
  let child;
  let closed = false;
  function discardEncoder() {
    const old = child;
    child = null;
    if (old) {
      old.stdin.destroy();
      old.kill();
    }
  }
  function startEncoder() {
    discardEncoder();
    reset();
    const proc = spawn(ffmpeg, [
      '-hide_banner', '-loglevel', 'error', '-probesize', '32', '-analyzeduration', '0',
      '-flags', 'low_delay', '-f', 'h264', '-i', 'pipe:0', '-an', '-q:v', '5',
      '-flush_packets', '1', '-f', 'image2pipe', '-vcodec', 'mjpeg', 'pipe:1'
    ], { windowsHide: true });
    child = proc;
    readJpegs(proc.stdout, image => { if (child === proc) publish(image); });
    proc.stderr.on('data', data => { if (child === proc) console.error('ffmpeg:', data.toString().trim()); });
    const onFailure = () => { if (child === proc) failed(); };
    proc.stdin.on('error', onFailure);
    proc.once('error', onFailure);
    proc.once('exit', onFailure);
  }
  async function run() {
    let lastConfig;
    let headers = [];
    for await (const { config, payload } of packets(socket)) {
      if (closed) return;
      if (config) { headers.push(payload); continue; }
      let data = payload;
      if (headers.length) {
        const next = Buffer.concat(headers);
        headers = [];
        if (!lastConfig || !lastConfig.equals(next)) startEncoder();
        lastConfig = next;
        data = Buffer.concat([next, payload]);
      }
      if (!child) startEncoder();
      await new Promise((resolve, reject) => child.stdin.write(data, err => err ? reject(err) : resolve()));
    }
  }
  run().catch(err => { if (!closed) { console.error('video:', err.message); failed(); } });
  return () => { closed = true; discardEncoder(); };
}

module.exports = { packets, relayVideo };
