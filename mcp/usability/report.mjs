import { readFile, mkdir, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root=fileURLToPath(new URL('../../',import.meta.url));
const input=process.env.FOLD_TEST_OUTPUT || path.join(root,'.release-work/v2-test');
const dest=path.join(root,'test/results/v2.0');await mkdir(dest,{recursive:true});
const devices=[{key:'fold',title:'Galaxy Z Fold7',ip:'100.64.85.91'},{key:'flip',title:'Galaxy Z Flip3',ip:'100.67.78.112'}];
const apps=JSON.parse(await readFile(path.join(root,'android/app/src/main/assets/play-catalog.json'),'utf8'));
const html=v=>String(v??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const titles={pass:'성공',partial:'부분 성공',blocked:'진행 제한',fail:'실패'};
const score={pass:1,partial:.5,blocked:0,fail:0};
async function readOptional(file) {
  try { return JSON.parse(await readFile(path.join(input,file),'utf8')); }
  catch(error) { if(error.code==='ENOENT')return null;throw error; }
}
for(const d of devices){
  const run=await readOptional(d.ip+'-results.json');
  if(run) {
    Object.assign(d,run);
    d.install=await readOptional(d.key+'-installed.json') || {};
    const env=await readOptional('environment.json');
    Object.assign(d,{android:'버전 미기록',apkSha256:'별도 기록 없음'},env?.[d.key]);
    d.googleAccount=await readOptional(d.key+'-google.json');
    d.accessCheck=await readOptional(d.key+'-access.json');
    const restored=await readOptional(d.key+'-restoration.json');
    d.revokedStatus=restored?.revokedStatus;
  } else {
    if(process.env.FOLD_TEST_OUTPUT)throw new Error(d.title+' 측정 원자료가 없습니다.');
    const previous=await readFile(path.join(dest,d.key==='fold'?'fold7.html':'flip3.html'),'utf8');
    const embedded=previous.match(/<script id="observations" type="application\/json">([^<]*)<\/script>/);
    if(!embedded)throw new Error(d.title+' 원자료가 필요합니다.');
    Object.assign(d,JSON.parse(embedded[1])[0]);
  }
  if(d.cases.length!==100 || d.cases.some((c,i)=>c.id!==i+1 || !(c.status in score)))throw Error(d.title+' 측정 100건이 필요합니다.');
}
function stats(cases){const s={pass:0,partial:0,blocked:0,fail:0,total:0};for(const c of cases){s[c.status]++;s.total+=score[c.status];}return s;}
const pill=s=>`<span class="out ${s}">${titles[s]}</span>`;
function previous(attempts=[]) {
  if(!attempts.length)return '';
  return '<details><summary>재시험 전 결과</summary>'+attempts.map(p=>`<small>${pill(p.status)} ${html(p.evidence)}</small>`).join('')+'</details>';
}
function extraObservations(d) {
  const checks=[...d.features,d.googleAccount,d.accessCheck].filter(Boolean);
  if(d.revokedStatus)checks.push({title:'등록 해제 후 이전 PC 키',status:String(d.revokedStatus)==='401'?'pass':'fail',evidence:'폰에서 등록 해제 후 같은 키로 다시 요청 · HTTP '+d.revokedStatus});
  return checks.map(f=>
    `<div><p>${pill(f.status)} <b>${html(f.title)}</b><small>${html(f.evidence)}</small></p>${previous(f.attempts)}</div>`
  ).join('');
}
function limitation(reason) {
  if(/미설치/.test(reason))return 'Play에서 대상 패키지 미설치';
  if(/런타임 권한|방해 금지 권한/.test(reason))return 'Android 권한 또는 소리 모드';
  if(/계정 인증|Google 로그인/.test(reason))return '앱의 계정 인증';
  if(/외부 실행을 제한|독립 실행 화면|작업을 여는 앱이 없/.test(reason))return '기기가 외부 실행 경로를 제공하지 않음';
  if(/대상 화면을 확인하지 못함/.test(reason))return '요청한 앱 화면을 식별하지 못함';
  if(/중단 창/.test(reason))return '앱 중단';
  return '화면 표시 또는 최종 상태 미확인';
}
function limitBreakdown(d) {
  const counts=new Map();
  for(const c of d.cases.filter(c=>c.status!=='pass')) {
    const label=limitation(c.evidence);
    counts.set(label,(counts.get(label)||0)+1);
  }
  const reasons=[...counts].sort((a,b)=>b[1]-a[1]).map(([label,count])=>`<li>${html(label)} · ${count}건</li>`);
  const groups=[['기본 기능',d.cases.slice(0,50)],['Play 앱',d.cases.slice(50)]].map(([label,cases])=>{
    const s=stats(cases);return `<small>${label} 50건 중 성공 ${s.pass} · 부분 성공 ${s.partial} · 진행 제한 ${s.blocked} · 실패 ${s.fail}</small>`;
  });
  return `<article><h3>${html(d.title)}</h3>${groups.join('')}<ul>${reasons.join('')}</ul></article>`;
}
const date=s=>new Intl.DateTimeFormat('ko-KR',{dateStyle:'long',timeStyle:'short',timeZone:'Asia/Seoul'}).format(new Date(s));
const card=(label,value,note)=>`<section class="kpi"><span>${html(label)}</span><strong>${html(value)}</strong><small>${html(note)}</small></section>`;
const bars=d=>{const s=stats(d.cases);return `<div class="bar" aria-label="${html(d.title)} 판정별 분포">${Object.keys(score).map(k=>`<i class="${k}" style="width:${s[k]}%" title="${titles[k]} ${s[k]}건"></i>`).join('')}</div>`;};
const nav=`<nav aria-label="보고서"><a href="index.html">종합 비교</a><a href="fold7.html">Fold7 상세</a><a href="flip3.html">Flip3 상세</a></nav>`;
const source='<a href="https://appsxray.com/most-downloaded">Google Play 누적 설치 순위</a> · <a href="https://appsxray.com/about">집계 방식</a>';
function install(d,a,c){if(!a)return '';const p=d.install[a.pkg];if(!p)return c.installed?'시험 시 설치 확인':'시험 시 미설치';if(p.before)return '기존 설치';if(p.installed||c.installed)return 'Play 신규 설치';return p.store||'설치 미확인';}
function installCard(d) {
  const cases=d.cases.slice(50);
  const present=cases.filter((c,i)=>d.install[apps[i].pkg]?.installed || c.installed).length;
  const complete=apps.every(app=>typeof d.install[app.pkg]?.before==='boolean');
  const before=apps.filter(app=>d.install[app.pkg]?.before).length;
  const note=complete?`기존 ${before}개 · Play 신규 ${present-before}개`:'설치 시점별 이력 미기록';
  return card(d.title+' 앱 설치',present+' / 50개',note);
}
function applicable(c){const a=apps[c.id-51];return a?`<small><a href="https://play.google.com/store/apps/details?id=${encodeURIComponent(a.pkg)}">Play ${a.rank}위</a> · 누적 ${Number(a.installs).toLocaleString('ko-KR')}회</small>`:'';}
function row(d,c){const a=apps[c.id-51];return `<td>${pill(c.status)}<span class="evidence">${html(c.evidence)}</span><small>${(c.ms/1000).toFixed(2)}초${a?' · '+html(install(d,a,c)):''}${c.signIn?' · '+html(c.signIn):''}${c.local?' · '+html(c.local.join(', ')):''}</small>${previous(c.attempts)}</td>`;}
function section(d) {
  const s=stats(d.cases);
  const last=d.rechecked?`<small>마지막 재시험 ${date(d.rechecked)} 시작${d.finished?' · '+date(d.finished)+' 종료':''}</small>`:'';
  return `<article><h2>${html(d.title)}</h2><p>${html(d.model)} · Android ${html(d.android)}<small>최초 시험 ${date(d.started)} 시작</small>${last}</p>${bars(d)}<div class="legend">${Object.keys(score).map(k=>`${pill(k)} ${s[k]}`).join('　')}</div></article>`;
}
const style=`*{box-sizing:border-box}html{color-scheme:light}body{margin:0;background:#f2f5f7;color:#132a34;font:15px/1.55 'Malgun Gothic',system-ui,sans-serif}header,main{max-width:1180px;margin:auto;padding:24px}header{padding-top:35px}nav{display:flex;gap:18px;border-bottom:1px solid #beced3;padding-bottom:14px}a{color:#07567a;text-underline-offset:3px}h1{font-size:clamp(28px,5vw,48px);line-height:1.2;letter-spacing:-.045em;margin:32px 0 12px}h2{font-size:21px;letter-spacing:-.025em;margin:10px 0}h3{font-size:16px}p{margin:6px 0 14px}main{padding-top:0}section,article{margin:0}article,.kpi,.panel{padding:18px;background:white;border:1px solid #d4e0e2;border-radius:12px}.cards,.duo{display:grid;gap:12px;margin:16px 0;grid-template-columns:repeat(auto-fit,minmax(210px,1fr))}.kpi strong{display:block;font-size:30px;letter-spacing:-.04em}.kpi span,small{color:#455e68}small,.evidence{display:block}.bar{display:flex;height:12px;overflow:hidden;border-radius:5px;margin:14px 0}.bar .pass{background:#087956}.bar .partial{background:#e8af30}.bar .blocked{background:#899ba8}.bar .fail{background:#b84236}.out{font-size:12px;font-weight:700;display:inline-block;padding:2px 8px;border-radius:4px}.out.pass{background:#d4f0e0;color:#105437}.out.partial{background:#fbeecc;color:#6b4700}.out.blocked{background:#e4eaef;color:#3e5160}.out.fail{background:#fae1de;color:#85271c}.legend{font-size:13px}.panel{margin:18px 0}.filters{display:flex;flex-wrap:wrap;gap:8px;margin:12px 0}.filters input,.filters select{padding:8px;border-radius:6px;border:1px solid #9bb0b8;background:white;font:inherit}.tablewrap{overflow:auto}table{border-collapse:collapse;width:100%;font-size:14px}td,th{text-align:left;vertical-align:top;padding:10px 8px;border-bottom:1px solid #d6e1e5}th{background:#eaf1f3}td:first-child{color:#536c75;font-variant-numeric:tabular-nums}td small{font-size:12px}.evidence{margin-top:4px}details{margin:8px 0}summary{cursor:pointer}footer{padding:16px 0;color:#4a626a}@media print{nav,.filters{display:none}.panel,article,.kpi{break-inside:auto}tr{break-inside:avoid}body{background:white}}`;
const filter=`const q=document.querySelector('input'),group=document.querySelector('#group'),out=document.querySelector('#out'),rows=[...document.querySelectorAll('tbody tr[data-group]')];function filter(){let visible=0;for(const r of rows){const ok=(!group.value||r.dataset.group===group.value)&&(!out.value||r.dataset.status.split(',').includes(out.value))&&r.innerText.toLowerCase().includes(q.value.trim().toLowerCase());r.hidden=!ok;if(ok)visible++;}document.querySelector('#count').textContent=visible+' / '+rows.length+'건';}for(const e of [q,group,out])e.addEventListener('input',filter);`;
for(const set of [devices,[devices[0]],[devices[1]]]){
  const compare=set.length===2;const title=compare?'Fold7 · Flip3 실사용 비교':set[0].title+' 실사용 상세';
  const statsCards=set.map(d=>{const s=stats(d.cases);return card(d.title,s.total+' / 100점','기본 기능 '+stats(d.cases.slice(0,50)).total+' / 50 · 앱 '+stats(d.cases.slice(50)).total+' / 50');});
  statsCards.push(...set.map(installCard));
  const table=set[0].cases.map((c,i)=>`<tr data-group="${c.category}" data-status="${set.map(d=>d.cases[i].status).join(',')}"><td>${String(c.id).padStart(2,'0')}</td><td><b>${html(c.title)}</b><small>${html(c.expected)}</small>${applicable(c)}</td>${set.map(d=>row(d,d.cases[i])).join('')}</tr>`).join('');
  const differences=compare?devices[0].cases.filter((c,i)=>c.status!==devices[1].cases[i].status):[];
  const insights=set.map(d=>{const gaps=d.cases.filter(c=>c.status!=='pass'),recovery=d.recoveries||[];return `<p><b>${d.title}</b>에서 ${gaps.length}건은 기대 동작을 끝까지 확인하지 못했습니다. ${gaps.slice(0,3).map(c=>html(c.title+' ('+titles[c.status]+')')).join(' · ')}</p><p>독립 시나리오 사이의 로컬 화면 복구 ${recovery.length}회${recovery.length?' · '+recovery.map(r=>r.after+'번 뒤 '+html(r.action)).join(', '):''}. 복구 전에 실패한 시나리오의 판정은 유지합니다.</p>`;}).join('');
  const features=set.map(d=>`<article><h3>${d.title}</h3>${extraObservations(d)}</article>`).join('');
  const body=`<!doctype html><html lang="ko"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${title} · Fold Remote 2.0</title><style>${style}</style><header>${nav}<h1>${title}</h1><p>Fold Remote v2.0 · Tailscale TCP 9425 · 실제 Android 폰 / PC 표준 MCP 클라이언트</p></header><main><div class="cards">${statsCards.join('')}</div><div class="duo">${set.map(section).join('')}</div><section class="panel"><h2>판정 기준과 결과</h2><p>기본 기능 50건과 Google Play 앱 50건을 기기마다 실행했습니다. 성공은 목표 상태나 화면 표시를 확인한 경우 1점, 부분 성공은 실행 또는 중간 단계만 확인한 경우 0.5점, 실패·진행 제한은 0점입니다. 설치 여부만으로는 점수를 주지 않습니다.</p>${insights}${compare?`<p>기기별 판정이 달랐던 시나리오 ${differences.length}건${differences.length?' · '+differences.map(x=>x.id).join(', '):''}</p>`:''}<p>인기 앱 기준은 2026년 11월 29일 조회한 전 세계 누적 설치 수입니다. 기본 탑재 구성요소도 원래 순위에 포함됩니다. 시험 시간은 각 작업의 요청·재시도·검증을 합친 PC 경과 시간입니다. ${source}</p></section><section class="panel"><h2>시나리오별 측정</h2><div class="filters"><input aria-label="시나리오 검색" placeholder="앱 이름 또는 기능 검색"><select aria-label="기능 종류" id="group"><option value="">기능 전체</option><option>기본 기능</option><option>Google Play</option></select><select aria-label="결과" id="out"><option value="">결과 전체</option>${Object.entries(titles).map(([k,v])=>`<option value="${k}">${v}</option>`).join('')}</select><span id="count">100 / 100건</span></div><div class="tablewrap"><table><thead><tr><th>번호</th><th>시나리오와 기대 동작</th>${set.map(d=>`<th>${d.title}</th>`).join('')}</tr></thead><tbody>${table}</tbody></table></div></section><section class="panel"><h2>MCP 연결과 추천 기능 별도 확인</h2><div class="duo">${features}</div></section><footer>로그인 계정, 기기 화면, 집계 전 사용 기록은 보고서에 저장하지 않습니다.</footer></main><script>${filter}</script></html>`;
  const measurements=set.map(({key,model,phone,android,apkSha256,chargingScreenOriginal,started,finished,rechecked,cases,features,googleAccount,accessCheck,revokedStatus,recoveries,localPrompts,install})=>({key,model,phone,android,apkSha256,chargingScreenOriginal,started,finished,rechecked,cases,features,googleAccount,accessCheck,revokedStatus,recoveries,localPrompts,install}));
  const data=JSON.stringify(measurements).replaceAll('<','\\u003c');
  const conditions=`<section class="panel"><h2>시험 환경과 원자료</h2><p>폰은 잠금 해제 후 USB 충전 상태에서 시험했습니다. 측정 명령은 PC에서 Tailscale TCP 9425로 보냈습니다. APK 설치, 폰의 공유 승인, Google 계정 선택 및 시험 후 정리는 로컬 기기 절차입니다. 완료에 로컬 승인이 필요했던 항목은 최대 0.5점입니다.</p><p>APK SHA-256 <code style="overflow-wrap:anywhere">${html(set[0].apkSha256)}</code></p><details><summary>시험 중 표시된 시스템 안내</summary>${set.map(d=>`<h3>${html(d.title)}</h3><ul>${(d.localPrompts||[]).map(p=>`<li>${p.id||'추가 검사'} · ${html(p.phase)} · ${html(p.note)}</li>`).join('')||'<li>별도 안내 기록 없음</li>'}</ul>`).join('')}</details><p>각 파일의 <code>observations</code> JSON에 시나리오별 결과와 측정 시간이 들어 있습니다.</p></section>`;
  const firstScores=set.map(d=>`${html(d.title)} ${stats(d.cases.map(c=>c.attempts?.[0]||c)).total}점 → ${stats(d.cases).total}점`).join(' · ');
  const scope=`<section class="panel"><h2>첫 실행과 재시험</h2><p>${firstScores}. 표에는 가장 최근 측정값을 표시하며, 다시 실행한 항목은 이전 결과도 펼쳐볼 수 있습니다.</p><p>앱마다 대표 작업 하나를 골랐습니다. 순위는 앱 전체 설치 수를 기준으로 하며, 앱 내부의 기능별 사용 빈도는 공개 자료로 확인되지 않았습니다.</p></section>`;
  const limits=`<section class="panel"><h2>끝까지 완료하지 못한 이유</h2><p>부분 성공·진행 제한·실패 항목마다 마지막으로 관찰한 사유를 한 번씩 집계했습니다.</p><div class="duo">${set.map(limitBreakdown).join('')}</div></section>`;
  const portable=body.replace('<section class="panel"><h2>시나리오별 측정',limits+'<section class="panel"><h2>시나리오별 측정').replace('<footer>',scope+conditions+'<footer>').replace('</html>',`<script id="observations" type="application/json">${data}</script></html>`);
  await writeFile(path.join(dest,compare?'index.html':set[0].key==='fold'?'fold7.html':'flip3.html'),portable);
}
