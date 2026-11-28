const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const source = readFileSync(join(__dirname, '../public/direct/frames.js'), 'utf8');
const settle = () => new Promise(resolve => setImmediate(resolve));

function viewer(t) {
  const draws = [], sockets = [];
  class Canvas {
    constructor(width, height) {
      this.width = width;
      this.height = height;
    }
    getContext() {
      return {
        drawImage: (from, ...rect) => draws.push({from, to:this, rect}),
        fillRect: (...rect) => draws.push({to:this, rect}),
      };
    }
  }
  class Socket {
    static OPEN = 1;
    readyState = 1;
    messages = [];
    constructor() { sockets.push(this); }
    send(message) { this.messages.push(JSON.parse(message)); }
    close() { this.readyState = 3; }
  }
  const scope = vm.createContext({
    WebSocket:Socket, OffscreenCanvas:Canvas, location:{host:'viewer.test'}, Blob,
    setTimeout, clearTimeout, setInterval, clearInterval,
  });
  const create = vm.runInContext(source + '\ncreateDirectStream', scope);
  const surface = new Canvas(1, 1);
  const route = create(surface, () => {}, true);
  const open = session => {
    route({op:'open', session, fullscreen:true});
    const socket = sockets.at(-1);
    socket.onmessage({data:JSON.stringify({type:'display', width:2, height:4, epoch:1})});
    return socket;
  };
  t.after(() => route({op:'close'}));
  return {surface, draws, open};
}

// Two 2 × 2 tiles stacked vertically. Each record either fills its tile or copies it.
function frame(id, base, records, shift = 0) {
  const header = Buffer.alloc(24);
  header[0] = 2;
  header[1] = base === 0 ? 1 : 0;
  header.writeInt32BE(1, 2);
  [2, 4, 2, 2].forEach((size, i) => header.writeUInt16BE(size, 6 + 2*i));
  header.writeInt32BE(id, 14);
  header.writeInt32BE(base, 18);
  header.writeInt16BE(shift, 22);
  const parts = [header];
  for (const [tile, fill] of records) {
    const record = Buffer.alloc(14);
    record.writeUInt16BE(tile);
    record.writeUInt16BE(2, 6);
    record.writeUInt16BE(2, 8);
    record.writeUInt32BE(fill ? 4 : 0, 10);
    parts.push(record);
    if (fill) parts.push(Buffer.from([fill, 0, 0, 255]));
  }
  return {data:Uint8Array.from(Buffer.concat(parts)).buffer};
}

test('a small patch queued behind a scroll uses the completed reference frame', async t => {
  const {surface, draws, open} = viewer(t);
  const ws = open(1);
  ws.onmessage(frame(1, 0, [[0, 10], [1, 20]]));
  await settle();
  draws.length = ws.messages.length = 0;
  ws.onmessage(frame(2, 1, [[0, null], [1, 30]], 2));
  ws.onmessage(frame(3, 2, [[0, 40]]));
  await settle();
  assert.deepEqual(ws.messages, [{type:'frame-ready'}, {type:'frame-ready'}]);
  assert.equal(draws.length, 4);
  const [snapshot, copy, lowerFill, upperFill] = draws;
  assert.equal(snapshot.from, surface);
  assert.equal(copy.from, snapshot.to);
  assert.equal(copy.to, surface);
  assert.deepEqual(copy.rect, [0, 2, 2, 2, 0, 0, 2, 2]);
  assert.deepEqual(lowerFill.rect, [0, 2, 2, 2]);
  assert.deepEqual(upperFill.rect, [0, 0, 2, 2]);
});

test('a missing base requests a keyframe and repeated failure requests JPEG', async t => {
  const {draws, open} = viewer(t);
  const old = open(1);
  const ws = open(2);
  old.onmessage(frame(1, 0, [[0, 10], [1, 20]]));
  ws.onmessage(frame(5, 4, [[0, 30]]));
  await settle();
  assert.deepEqual(ws.messages.at(-1), {type:'frame-ready', keyframe:true, disableTiles:false});
  ws.onmessage(frame(1, 0, [[1, 20]])); // Incomplete replacement keyframe.
  await settle();
  assert.deepEqual(ws.messages.at(-1), {type:'frame-ready', keyframe:true, disableTiles:true});
  assert.equal(draws.length, 0);
});
