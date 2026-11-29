import test from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js';
import { options } from '../phone.mjs';
import { latestFromFeed, proposals } from '../youtube.mjs';

test('accept only complete Tailnet IPv4 endpoints',()=>{
  assert.equal(options(['--phone','100.64.0.1']).phone,'100.64.0.1');
  for(const ip of ['127.0.0.1','100.128.0.1','192.168.1.2','100.64.1.1:9425','localhost','100.64.0.300'])
    assert.throws(()=>options(['--phone',ip]));
});
const channel='UC'+'a'.repeat(22);
const entry=(c,id,published)=>`<entry><yt:videoId>${id}</yt:videoId><yt:channelId>${c}</yt:channelId><title>${id}</title><published>${published}</published></entry>`;
test('extract the newest published video belonging to the requested channel',()=>{
  const feed='<feed xmlns:yt="http://www.youtube.com/xml/schemas/2015">'+entry(channel,'abcdefghijk','2026-11-20T00:00:00Z')+entry('other','11111111111','2026-11-28T00:00:00Z')+entry(channel,'22222222222','2026-11-25T00:00:00Z')+'</feed>';
  assert.equal(latestFromFeed(feed,channel).id,'22222222222');
  assert.throws(()=>latestFromFeed('<!DOCTYPE feed><feed/>',channel));
});
test('mark new videos only after a recorded reference date and a verified feed',async()=>{
  const row={kind:'channel',id:'test',value:channel,label:'시험 채널',uses:1,created:Date.UTC(2026,10,19)};
  const video={id:'22222222222',title:'시험 영상',published:'2026-11-25T00:00:00Z'};
  const build=async(extra,lookup)=> (await proposals({enabled:true,items:[{...row,...extra}]},true,undefined,lookup)).items[0];
  assert.equal((await build({},async()=>video)).video.newSinceRecordedVisit,true);
  assert.equal((await build({lastVideo:video.id},async()=>video)).video.newSinceRecordedVisit,false);
  assert.equal((await build({lastOpened:Date.UTC(2026,10,28)},async()=>video)).video.newSinceRecordedVisit,false);
  const failed=await build({},async()=>{throw Error('offline');});assert.equal(failed.feed,'unavailable');assert.equal(failed.video,undefined);
});
test('a real stdio client discovers tools and prompt without a live phone',async()=>{
  const c=new Client({name:'discovery-test',version:'1'});
  try {
    await c.connect(new StdioClientTransport({command:process.execPath,args:[fileURLToPath(new URL('../server.mjs',import.meta.url)),'--phone','100.64.0.1']}));
    const tools=await c.listTools();assert.ok(tools.tools.some(x=>x.name==='phone_play'));assert.ok(tools.tools.some(x=>x.name==='phone_screen'));
    const p=await c.listPrompts();assert.equal(p.prompts[0].name,'continue_phone_task');assert.ok(c.getServerCapabilities().completions);
    const invalid=await c.callTool({name:'phone_play',arguments:{rank:51,mode:'info'}});assert.equal(invalid.isError,true);
  } finally {await c.close();}
});

test('approved package launch, independent foreground check and local review use distinct phone actions',async()=>{
  const c=new Client({name:'launcher-contract-test',version:'1'});
  const invoke=async(name,args={})=>{
    const r=await c.callTool({name,arguments:args});
    assert.ok(!r.isError,r.content[0]?.text);
    return JSON.parse(r.content[0].text);
  };
  try {
    await c.connect(new StdioClientTransport({
      command:process.execPath,
      args:['--import',new URL('./fixtures/launcher-phone.mjs',import.meta.url).href,
        fileURLToPath(new URL('../server.mjs',import.meta.url)),'--phone','100.64.0.1'],
      env:{FOLD_REMOTE_TOKEN:'A'.repeat(43)}
    }));
    const opened=await invoke('phone_open',{app:'test.approved'});
    assert.equal(opened.launchRequested,true);
    assert.equal(opened.foregroundVerified,false);
    assert.equal((await invoke('phone_check_app',{package:'test.approved'})).foregroundVerified,true);
    const denied=await invoke('phone_open',{app:'test.denied'});
    assert.equal(denied.launchRequested,false);
    assert.equal(denied.state,'not_allowed');
    assert.equal((await invoke('phone_request_app_access',{packages:['test.denied']})).state,'pending_local_review');
    assert.deepEqual((await invoke('phone_allowed_apps')).apps.map(a=>a.package),['test.approved']);
    assert.deepEqual(await invoke('phone_open',{app:'youtube'}),{launch:'requested'});
    for(const app of ['test.approved/.Activity','intent://target','test..bad']){
      const r=await c.callTool({name:'phone_open',arguments:{app}});
      assert.equal(r.isError,true);assert.match(r.content[0].text,/invalid/i);
    }
    const tooMany=await c.callTool({name:'phone_request_app_access',arguments:{packages:Array(51).fill('test.example')}});
    assert.equal(tooMany.isError,true);
  } finally {await c.close();}
});
