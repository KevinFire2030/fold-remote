import assert from 'node:assert/strict';
import { readFile, writeFile, mkdir } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { setTimeout as delay } from 'node:timers/promises';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js';
import { options } from '../phone.mjs';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';

// One invocation per physical phone. Run only on a test device with a locally approved AI session.
const config=options(), here=path.dirname(fileURLToPath(import.meta.url));
const apps=JSON.parse(await readFile(path.join(here,'../../android/app/src/main/assets/play-catalog.json'),'utf8'));
const outDir=process.env.FOLD_TEST_OUTPUT || path.join(here,'../../.release-work/v2-test');
await mkdir(outDir,{recursive:true});
const result={phone:config.phone,started:new Date().toISOString(),model:'',cases:[],features:[],recoveries:[],localPrompts:[]};
const output=path.join(outDir,config.phone+'-results.json');
const requested=process.env.FOLD_TEST_CASES;
const recheck=requested ? new Set(requested==='features'?[]:requested.split(',').map(Number)) : null;
if(recheck){
  if([...recheck].some(i=>!Number.isInteger(i)||i<1||i>100))throw Error('FOLD_TEST_CASES must contain scenario numbers 1–100.');
  Object.assign(result,JSON.parse(await readFile(output,'utf8')));
  if(result.cases.length!==100)throw Error('A completed 100-case run is required for a recheck.');
  result.rechecked=new Date().toISOString();
}
const flush=()=>writeFile(output,JSON.stringify(result,null,2));
const mcp=new Client({name:'fold-remote-usability',version:'2.0'});
await mcp.connect(new StdioClientTransport({command:process.execPath,args:[path.join(here,'../server.mjs'),'--phone',config.phone,'--key-file',config.keyFile]}));
async function raw(name,args={}) {return mcp.callTool({name,arguments:args});}
async function call(name,args={}) {
  const r=await raw(name,args);
  if(r.isError)throw new Error(r.content[0].text);
  return JSON.parse(r.content[0].text);
}
const state=()=>call('phone_device_state');
const play=(rank,mode)=>call('phone_play',{rank,mode});
const passed=evidence=>({status:'pass',evidence:String(evidence)});
const partial=evidence=>({status:'partial',evidence:String(evidence)});
const blocked=evidence=>({status:'blocked',evidence:String(evidence)});
async function localFixture(variable,args=[],timeout=20000) {
  if(!process.env[variable]||!process.env.FOLD_TEST_DEVICE)return '';
  const r=await promisify(execFile)('python',[process.env[variable],process.env.FOLD_TEST_DEVICE,...args],{timeout,encoding:'utf8'});
  return r.stdout.trim().split('\n').at(-1)?.trim()||'';
}
async function prerequisite(id,pkg='') {
  const note=await localFixture('FOLD_TEST_PREREQUISITE',[pkg]);
  if(note&&note!=='해당 없음')result.localPrompts.push({id,note,phase:pkg?'실행 중':'사전 정리'});
  return note;
}
async function retry(read,test,tries=8) {
  let last;
  for(let i=0;i<tries;i++) {last=await read();if(test(last))break;if(i+1<tries)await delay(350);}
  return last;
}
async function record(id,title,expected,fn,category='기본 기능') {
  if(recheck&&!recheck.has(id))return;
  const start=performance.now(),firstPrompt=result.localPrompts.length;let outcome;
  try {outcome=await fn();if(!outcome?.status)throw new Error('측정 결과 없음');}
  catch(e){outcome={status:'fail',evidence:e.message.slice(0,250)};}
  const local=result.localPrompts.slice(firstPrompt).filter(p=>p.id===id&&p.phase==='실행 중'&&!p.note.startsWith('이전 앱')&&!p.note.includes('선택 대기'));
  if(outcome.signIn?.includes('지정한 기존 Google 계정 선택'))local.push({note:'지정한 기존 Google 계정 선택'});
  if(local.length){outcome.local=local.map(p=>p.note);if(outcome.status==='pass'){outcome.status='partial';outcome.evidence+=' · 로컬 승인 후 완료';}}
  const measured={id,category,title,expected,...outcome,ms:Math.round(performance.now()-start)};
  if(recheck){const prior=result.cases[id-1];measured.attempts=[...(prior.attempts||[]),{status:prior.status,evidence:prior.evidence,ms:prior.ms}];result.cases[id-1]=measured;}
  else result.cases.push(measured);
  await flush();console.log(id,outcome.status,title);
  if(process.env.FOLD_TEST_RESTORE_HELPER && process.env.FOLD_TEST_DEVICE && /폰 화면을 켜고|접근성 서비스가 준비|폰의 Tailscale 연결/.test(outcome.evidence)) {
    try {
      const restored=await promisify(execFile)('python',[process.env.FOLD_TEST_RESTORE_HELPER,process.env.FOLD_TEST_DEVICE],{timeout:150000,encoding:'utf8'});
      result.recoveries.push({after:id,action:restored.stdout.trim().split('\n').at(-1)});
    }catch{result.recoveries.push({after:id,action:'로컬 준비 실패'});}
    await flush();
  }
}
async function feature(title,fn) {
  if(recheck&&process.env.FOLD_TEST_FEATURE!=='all'&&process.env.FOLD_TEST_FEATURE!==title)return;
  let measured;try{measured={title,...await fn()};}catch(e){measured={title,status:'fail',evidence:e.message.slice(0,250)};}
  const index=result.features.findIndex(f=>f.title===title);
  if(index>=0){const prior=result.features[index];measured.attempts=[...(prior.attempts||[]),{status:prior.status,evidence:prior.evidence}];result.features[index]=measured;}
  else result.features.push(measured);
  await flush();
}
let baseline;
try {
  const identity=await call('phone_status');result.model=identity.model;
  assert.equal(identity.unlocked,true,'폰 화면 잠금 상태');baseline=await state();
  const initialPatterns=await call('phone_patterns');if(!recheck)result.initialPatterns={enabled:initialPatterns.enabled,count:initialPatterns.items.length};
  const testName='QA '+new Date().toISOString().replace(/\D/g,'').slice(0,14);
  if(!recheck||recheck.has(3))result.clockTestLabel=testName;
  const alarmAt=new Date();alarmAt.setMinutes(alarmAt.getMinutes()+180,0,0);
  const localHour=Number(new Intl.DateTimeFormat('en-GB',{timeZone:baseline.timezone,hour:'2-digit',hourCycle:'h23'}).format(alarmAt));
  const localMinute=Number(new Intl.DateTimeFormat('en-GB',{timeZone:baseline.timezone,minute:'2-digit'}).format(alarmAt));
  const clock=(mode,args={})=>call('phone_clock',{mode,...args});
  async function clockPanel(mode,view) {await clock(mode);await delay(350);await prerequisite(view==='alarms'?1:5,'com.sec.android.app.clockpackage');const r=await retry(()=>call('phone_clock_read',{view}),v=>v.verified);return r.verified?passed('시계에서 '+r.marker+' 확인'):partial('시계 요청 완료, 항목 확인 '+r.verified);}
  await record(1,'시계의 알람 목록 열기','시계 앱에서 알람 표시 확인',()=>clockPanel('show_alarms','alarms'));
  await record(2,'다음 시스템 알람 유무 확인','Android가 다음 알람 시각 또는 0을 반환',async()=>{const n=(await state()).nextAlarmMs;assert.ok(Number.isSafeInteger(n)&&n>=0);return passed(n?'예약된 알람 있음, 개인 시각 생략':'다음 알람 없음');});
  let created=false;
  await record(3,'이름 있는 알람을 3시간 뒤로 설정','시스템의 다음 알람 시각 또는 시계의 지정 레이블 일치',async()=>{
    await clock('set_alarm',{label:testName,hour:localHour,minute:localMinute});created=true;
    const next=await retry(state,s=>Math.abs(s.nextAlarmMs-alarmAt.getTime())<60000);
    if(Math.abs(next.nextAlarmMs-alarmAt.getTime())<60000)return passed('다음 알람이 지정 분과 일치');
    await clock('show_alarms');const seen=await retry(()=>call('phone_clock_read',{view:'label',label:testName}),s=>s.verified);
    return seen.verified?passed('시계에 테스트 알람 레이블 표시'):partial('알람 생성 요청 후 시스템 시각 및 레이블 일치 미확인');
  });
  await record(4,'방금 만든 알람만 해제','지정 알람 해제 후 다음 알람이 원래 값과 일치',async()=>{
    if(!created)return blocked('이번 실행에서 생성한 알람이 없음');
    const previous=(await state()).nextAlarmMs;await clock('dismiss_alarm',{label:testName});
    let after=await retry(state,s=>s.nextAlarmMs===baseline.nextAlarmMs);
    if(after.nextAlarmMs!==baseline.nextAlarmMs) {
      await clock('show_alarms');await delay(450);
      try{await clock('disable_named',{label:testName});after=await retry(state,s=>s.nextAlarmMs===baseline.nextAlarmMs);}catch{ /* The clock may use a separate confirmation UI. */ }
    }
    return previous!==after.nextAlarmMs && after.nextAlarmMs===baseline.nextAlarmMs?passed('원래 다음 알람 복원'):partial('레이블 지정 해제 요청, 시스템 알람 변화 미확인');
  });
  await record(5,'시계의 타이머 목록 열기','타이머 화면 표시',()=>clockPanel('show_timers','timers'));
  await record(6,'3초짜리 이름 있는 타이머 만들기','생성한 타이머 이름이 기기 시계에 표시',async()=>{
    const label='QA TIMER '+testName.slice(3);await clock('set_timer',{label,seconds:3});const s=await retry(()=>call('phone_clock_read',{view:'label',label}),x=>x.verified);
    await delay(3200);const observed=await localFixture('FOLD_TEST_CLOCK_CLEANUP',[label],45000);
    if(observed)result.localPrompts.push({id:6,note:observed,phase:'측정 후 정리'});
    return s.verified?passed('이름 있는 타이머가 MCP 시계 화면에 표시'):/누름 [1-9]/.test(observed)?passed('MCP 생성 후 Android 만료 알림에서 같은 이름을 확인하고 해제'):partial('3초 타이머 요청, 이름 확인 안 됨');
  });
  await record(7,'스톱워치의 시작 버튼 찾기','스톱워치 탭 이동 후 시작 버튼 표시',async()=>{
    await play(38,'start');await delay(450);const tap=await play(38,'advance');await delay(350);const v=await play(38,'inspect');return v.verified?passed('스톱워치 → '+v.marker):partial('시계 실행, 스톱워치 탭 '+(tap.clicked||'미확인'));
  });
  const metric=(id,title,key,valid,unit='')=>record(id,title,'폰이 유효한 값을 반환',async()=>{const v=(await state())[key];assert.ok(valid(v),'값 범위 밖');return passed(String(v)+unit);});
  await metric(8,'현재 시스템의 라이트·다크 테마 확인','theme',x=>['light','dark'].includes(x));
  for(const [id,title,target] of [[9,'다크 테마 적용','dark'],[10,'라이트 테마 적용','light'],[11,'시험 전 시스템 테마 복원',baseline.theme]])await record(id,title,'Android 구성의 theme가 '+target,async()=>{
    const before=(await state()).theme;if(before===target)return passed('기존 설정이 이미 '+target);
    await call('phone_settings',{page:'display'});await delay(500);await call('phone_theme',{mode:target});const after=await retry(state,s=>s.theme===target);
    assert.equal(after.theme,target,'테마 값이 바뀌지 않음');return passed(before+' → '+after.theme);
  });
  await metric(12,'자동 밝기 사용 상태 확인','autoBrightness',x=>x===0||x===1);
  await metric(13,'시스템 밝기값 확인','brightness',x=>Number.isInteger(x)&&x>=0);
  await metric(14,'화면 자동 꺼짐 시간 조회','screenTimeoutMs',x=>Number.isInteger(x)&&x>0,' ms');
  await metric(15,'화면 자동 회전 상태 확인','autoRotate',x=>x===0||x===1);
  await record(16,'현재 화면 방향과 작업 영역 확인','양수인 논리 너비와 높이로 방향 판정',async()=>{const s=await state();assert.ok(s.widthDp>0&&s.heightDp>0);return passed(s.widthDp+' × '+s.heightDp+' dp · '+(s.widthDp>s.heightDp?'가로':'세로'));});
  await metric(17,'시스템 글자 크기 배율 확인','fontScale',x=>Number.isFinite(x)&&x>0,'×');
  await metric(18,'기본 언어 확인','language',x=>typeof x==='string'&&x.length>=2);
  await metric(19,'설정된 시간대 확인','timezone',x=>typeof x==='string'&&x.length>0);
  await metric(20,'12시간/24시간 표시 형식 확인','clock24h',x=>typeof x==='boolean');
  await record(21,'배터리 잔량 확인','유효한 백분율 표시',async()=>{const s=await state();assert.ok(s.batteryScale>0&&s.batteryLevel>=0&&s.batteryLevel<=s.batteryScale);return passed(Math.round(s.batteryLevel*100/s.batteryScale)+'%');});
  await metric(22,'전원 연결 방식 확인','plugged',x=>Number.isInteger(x)&&x>=0);
  const volumes=[['music','미디어 음량 한 단계 변경'],['music','미디어 음소거',0],['music','미디어 음량 복원','restore'],['alarm','알람 음량 한 단계 변경'],['alarm','알람 음량 복원','restore'],['ring','벨소리 음량 한 단계 변경'],['ring','벨소리 음량 복원','restore'],['notification','알림 음량 한 단계 변경'],['notification','알림 음량 복원','restore']];
  for(const [i,[stream,title,mode]] of volumes.entries())await record(23+i,title,'설정 후 별도 조회에서 수치 일치',async()=>{
    const initial=baseline[stream],target=mode==='restore'?initial.level:mode===0?0:initial.level<initial.max?initial.level+1:Math.max(1,initial.level-1);
    const before=(await state())[stream].level;await call('phone_stream_volume',{stream,level:target});let after=(await state())[stream].level;assert.equal(after,target,'독립 재조회 불일치');return passed(before+' → '+after+' / '+initial.max);
  });
  const panels={display:'디스플레이',sound:'소리 및 진동',wifi:'Wi-Fi 네트워크',bluetooth:'블루투스',wireless:'네트워크 연결',date_time:'날짜 및 시간',language:'시스템 언어',keyboard:'기본 키보드',device_info:'휴대전화 정보',storage:'저장공간',battery:'배터리 사용량',battery_saver:'절전 모드',notifications:'앱별 알림',accessibility:'접근성',captions:'자막 환경설정',night_display:'야간 화면 보호',print:'인쇄 서비스',app_notifications:'Fold Remote 알림',app_info:'Fold Remote 앱 정보'};
  for(const [index,[page,title]] of Object.entries(panels).entries())await record(32+index,title+' 설정 열기','설정 화면에서 해당 항목 제목 또는 전용 컨트롤 확인',async()=>{
    await call('phone_settings',{page});const s=await retry(()=>call('phone_settings_read',{page}),x=>x.verified);
    return s.verified?passed('Android 화면에 «'+s.marker+'» 표시'):s.settingsVisible?partial('설정 앱은 표시, 지정 항목 확인 안 됨'):blocked('요청 후 대상 설정 화면을 확인할 수 없음');
  });
  for(const app of apps)await record(50+app.rank,app.name+' · '+app.task,'대상 앱 또는 연결된 시스템 화면에서 작업 완료 표시 확인',async()=>{
    const info=await play(app.rank,'info');if(!info.installed)return {...blocked('대상 패키지 미설치'),installed:false,rank:app.rank};
    const meta={installed:true,version:info.version,rank:app.rank};let signIn='별도 로그인 관찰 없음';
    try {
      await prerequisite(50+app.rank);await call('phone_navigate',{key:'home'});await delay(250);
      await play(app.rank,'start');await delay(650);const prompt=await prerequisite(50+app.rank,app.pkg);
      if(prompt.startsWith('대상 앱 중단'))return {status:'fail',evidence:prompt,...meta,signIn};
      if(prompt.includes('소유자 선택 대기'))return {...blocked(prompt),...meta,signIn};
      let p=await retry(()=>play(app.rank,'inspect'),s=>s.intendedForeground||s.accountChooser,12);
      if(p.loginVisible && p.intendedForeground && !p.googleSignInOffered && !p.verified){
        try{await play(app.rank,'sign_in_options');signIn='로그인 방식 확인';await delay(500);p=await play(app.rank,'inspect');}catch{ /* Some apps offer phone-number or vendor accounts only. */ }
      }
      if((p.googleSignInOffered || p.accountChooser) && !p.verified){
        if(!p.accountChooser)await play(app.rank,'google_sign_in');signIn='Google 로그인 시작';await delay(650);
        if(process.env.FOLD_TEST_GOOGLE_HELPER && process.env.FOLD_TEST_DEVICE) {
          const consent=await promisify(execFile)('python',[process.env.FOLD_TEST_GOOGLE_HELPER,process.env.FOLD_TEST_DEVICE],{timeout:15000,encoding:'utf8'});
          signIn+=' · '+consent.stdout.trim().slice(0,60);await delay(600);
        }
        p=await play(app.rank,'inspect');
      }
      const steps=[];
      if(p.intendedForeground&&!p.verified&&!p.loginVisible&&!p.googleSignInOffered){
        const intro=await play(app.rank,'skip_intro');if(intro.skipped){steps.push(intro.skipped);await delay(450);p=await play(app.rank,'inspect');}
      }
      for(let i=0;p.nextStep&&i<app.steps.length;i++){
        const tap=await retry(()=>play(app.rank,'advance'),s=>Boolean(s.clicked),6);if(!tap.clicked)break;steps.push(tap.clicked);await delay(420);p=await play(app.rank,'inspect');
      }
      if(!p.verified && p.intendedForeground)p=await retry(()=>play(app.rank,'inspect'),s=>s.verified,6);
      const outcome=p.verified?passed([...steps,'표시 «'+p.marker+'»'].join(' → ')):
        p.loginVisible||signIn.startsWith('Google 로그인 시작')?blocked('계정 인증 단계 · '+signIn):
        p.intendedForeground?partial('대상 화면 열림 · '+(steps.join(' → ')||'작업 완료 표시 미확인')):blocked('대상 화면을 확인하지 못함');
      return {...outcome,...meta,signIn};
    } catch(error){return {...blocked(error.message.slice(0,200)),...meta,signIn};}
  },'Google Play');
  assert.equal(result.cases.length,100);assert.equal(new Set(result.cases.map(x=>x.id)).size,100);
  await feature('MCP 도구·프롬프트 검색',async()=>{const t=await mcp.listTools(),p=await mcp.listPrompts();assert.ok(p.prompts.some(p=>p.name==='continue_phone_task'));return passed(t.tools.length+'개 도구 · continue_phone_task');});
  await feature('폰에 저장한 온톨로지 작업 자동완성·재개',async()=>{
    const task=await call('phone_remember',{kind:'github',value:'NVIDIA Auto Ontology',label:'온톨로지 GitHub QA'});
    const completed=await mcp.complete({ref:{type:'ref/prompt',name:'continue_phone_task'},argument:{name:'topic',value:'온톨로지'}});
    assert.ok(completed.completion.values.includes(task.label));const p=await mcp.getPrompt({name:'continue_phone_task',arguments:{topic:'온톨로지'}});assert.ok(p.messages[0].content.text.includes(task.label));await call('phone_resume',{id:task.id});return passed('저장, 표준 completion, 프롬프트, GitHub 작업 열기 요청');
  });
  await feature('유튜브 채널 제안 및 공개 피드 확인',async()=>{
    await call('phone_remember',{kind:'channel',value:'@부자회사원',label:'부자회사원 QA'});const p=await call('phone_suggest',{query:'유튜브',check_updates:true});const item=p.items.find(x=>x.label==='부자회사원 QA');assert.ok(item);
    return item.feed==='verified'?passed('공개 영상 ID와 게시일 검증'):partial('채널 제안 성공 · 공개 피드 '+item.feed);
  });
  async function verifyGestures(open,appName){
    await prerequisite(0);await call('phone_navigate',{key:'home'});const launched=await open();await delay(750);await prerequisite(0);let r=await raw('phone_screen');for(let i=0;r.isError&&i<9;i++){await delay(350);r=await raw('phone_screen');}
    assert.ok(!r.isError,r.content[0].text);const a=JSON.parse(r.content[0].text);assert.ok(r.content.some(x=>x.type==='image'&&x.data.startsWith('/9j/')));
    const first=await call('phone_swipe',{snapshot:a.snapshot,x:.35,y:.36,toX:.68,toY:.36});assert.equal(first.gesture,'completed');const snap=await call('phone_screen');const tap=await call('phone_tap',{snapshot:snap.snapshot,x:.5,y:.3});assert.equal(tap.gesture,'completed');return passed((launched.implementation||appName)+' · '+a.width+'×'+a.height+' JPEG, Android 제스처 완료 콜백 2회');
  }
  await feature('원격 화면·탭·스크롤',()=>verifyGestures(()=>call('phone_open',{app:'calculator'}),'기본 계산기'));
  await feature('Google 계산기 원격 화면·탭·스크롤',()=>verifyGestures(()=>play(49,'open'),'Google 계산기'));
} finally {
  if(baseline){
    for(const stream of ['music','alarm','ring','notification'])try{if((await state())[stream].level!==baseline[stream].level)await call('phone_stream_volume',{stream,level:baseline[stream].level});}catch(e){result.features.push({title:stream+' 음량 복원',status:'fail',evidence:e.message});}
    try{if((await state()).theme!==baseline.theme){await call('phone_settings',{page:'display'});await delay(400);await call('phone_theme',{mode:baseline.theme});}}catch(e){result.features.push({title:'기존 테마 복원',status:'fail',evidence:e.message});}
  }
  result.finished=new Date().toISOString();await flush();await mcp.close();
}
