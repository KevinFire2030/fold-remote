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
