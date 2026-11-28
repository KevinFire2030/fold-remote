const fs = require('node:fs');
const path = require('node:path');

const file = path.join(__dirname, 'fold-remote.local.json');
const local = fs.existsSync(file)
  ? JSON.parse(fs.readFileSync(file, 'utf8').replace(/^\uFEFF/, ''))
  : {};
const scrcpyDir = process.env.SCRCPY_DIR || local.scrcpyDir || 'C:\\scrcpy';
const serial = process.env.ANDROID_SERIAL || local.targetSerial;
if (!serial || serial === 'YOUR_FOLD7_USB_SERIAL') {
  throw new Error('Set targetSerial in fold-remote.local.json or set ANDROID_SERIAL.');
}

module.exports = {
  serial,
  adb: process.env.ADB_PATH || path.join(scrcpyDir, 'adb.exe'),
  ffmpeg: process.env.FFMPEG_PATH || local.ffmpegPath || 'ffmpeg.exe',
  scrcpyServer: path.join(scrcpyDir, 'scrcpy-server')
};
