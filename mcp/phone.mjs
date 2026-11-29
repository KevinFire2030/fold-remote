import { readFile } from 'node:fs/promises';
import { homedir } from 'node:os';
import { isIP } from 'node:net';
import path from 'node:path';
import { parseArgs } from 'node:util';

export function options(args = process.argv.slice(2)) {
  const { values } = parseArgs({ args, options: {phone: {type:'string'}, 'key-file': {type:'string'}} });
  const phone = values.phone;
  const octets = phone?.split('.').map(Number) ?? [];
  if (isIP(phone ?? '') !== 4 || octets[0] !== 100 || octets[1] < 64 || octets[1] > 127)
    throw new Error('사용법: --phone <폰의 Tailscale IPv4> [--key-file <로컬 키 파일>]');
  return {phone, keyFile: values['key-file'] || path.join(homedir(), '.fold-remote', phone + '.key')};
}

export async function keyFrom(config) {
  let token = process.env.FOLD_REMOTE_TOKEN;
  if (!token) {
    try { token = (await readFile(config.keyFile, 'utf8')).trim(); }
    catch (err) {
      if (err.code === 'ENOENT') throw new Error('이 폰과 PC를 먼저 pair.mjs로 등록하세요.');
      throw err;
    }
  }
  if (!/^[\w-]{43}$/.test(token)) throw new Error('등록 키 형식을 확인하세요.');
  return token;
}

export class PhoneError extends Error {
  constructor(message, status) { super(message); this.status = status; }
}

export async function phoneRequest(config, endpoint, args, token, signal) {
  const cancel = AbortSignal.timeout(7000);
  let response;
  try {
    response = await fetch('http://' + config.phone + ':9425/ai/v1/' + endpoint, {
      method:'POST', redirect:'error', signal: signal ? AbortSignal.any([signal,cancel]) : cancel,
      headers:{'Content-Type':'application/json', ...(token ? {Authorization:'Bearer ' + token} : {})},
      body:JSON.stringify(args)
    });
  } catch {
    throw new PhoneError('폰의 Tailscale 연결, 선택한 PC 및 AI 공유 상태를 확인하세요.', 0);
  }
  const parts = [];
  let bytes = 0;
  for await (const part of response.body) {
    bytes += part.length;
    if (bytes > 9 * 1024 * 1024) throw new PhoneError('폰 응답 크기가 제한을 초과했습니다.', response.status);
    parts.push(part);
  }
  let result;
  try { result = JSON.parse(Buffer.concat(parts).toString('utf8')); } catch { /* HTML from an older APK */ }
  if (!response.ok || !result || typeof result !== 'object')
    throw new PhoneError(result?.error || '폰에서 Fold Remote의 AI PC 공유를 시작하세요. HTTP ' + response.status, response.status);
  return result;
}

export function client(config) {
  return async (action, args = {}, signal) => phoneRequest(config, 'action', {action, arguments:args}, await keyFrom(config), signal);
}
