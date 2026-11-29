import { createHash, randomBytes, randomUUID } from 'node:crypto';
import { link, mkdir, rm, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import { keyFrom, options, phoneRequest } from './phone.mjs';

async function pairingKey(config) {
  const folder = path.dirname(path.resolve(config.keyFile));
  await mkdir(folder, {recursive:true, mode:0o700});
  if (process.env.FOLD_REMOTE_TOKEN) return keyFrom(config);
  const temp = path.join(folder, '.pair-' + randomUUID());
  try {
    await writeFile(temp, randomBytes(32).toString('base64url')+'\n', {flag:'wx', mode:0o600});
    try { await link(temp,config.keyFile); } catch (error) { if(error.code!=='EEXIST')throw error; }
  } finally { await rm(temp,{force:true}); }
  return keyFrom(config);
}

async function pair() {
  const config = options();
  const token = await pairingKey(config);
  const digest = createHash('sha256').update(token).digest();
  const fingerprint = digest.toString('base64');
  const code = String(digest.readUInt32BE(0) % 100000000).padStart(8, '0');
  const request = () => phoneRequest(config, 'pair', {fingerprint});
  let {state} = await request();
  if (state === 'busy') throw new Error('폰에 다른 등록 요청이 있습니다. 2분 뒤 다시 실행하세요.');
  if (state !== 'paired') console.log('폰에서 AI 연결 정보를 열고 코드 ' + code + ' 가 일치하면 ‘이 PC 등록’을 누르세요.');
  const deadline = Date.now() + 115000;
  while (state === 'pending' && Date.now() < deadline) {
    await delay(1000);
    try { ({state} = await request()); }
    catch (error) {
      if (error.status !== 400 && error.status !== 409) throw error;
      // A completed local grant authenticates status even while Android is changing windows.
      try { await phoneRequest(config,'action',{action:'status'},token); state='paired'; }
      catch (statusError) { if (statusError.status !== 401) throw statusError; }
    }
  }
  if (state !== 'paired') throw new Error('폰에서 등록하지 않아 연결을 종료했습니다.');
  await phoneRequest(config, 'action', {action:'status'}, token);
  console.log('PC 등록 완료 · ' + config.phone);
}

pair().catch(err => { console.error(err.message); process.exitCode=1; });
