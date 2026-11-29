import { SaxesParser } from 'saxes';

const idPattern = /^UC[A-Za-z0-9_-]{22}$/;
const videoPattern = /^[A-Za-z0-9_-]{11}$/;
const cache = new Map();

export function latestFromFeed(xml, channel) {
  const parser = new SaxesParser({xmlns:true});
  let entry, field, text = '';
  const videos = [];
  parser.on('doctype', () => { throw new Error('Unexpected feed format'); });
  parser.on('opentag', tag => {
    if (tag.local === 'entry') entry = {};
    field = tag.local; text = '';
  });
  parser.on('text', piece => { if (entry) text += piece; });
  parser.on('cdata', piece => { if (entry) text += piece; });
  parser.on('closetag', tag => {
    if (!entry) return;
    if (tag.local === field && ['title','videoId','channelId','published'].includes(field)) {
      if (!Object.hasOwn(entry,field)) entry[field] = text.trim();
    }
    if (tag.local === 'entry') {
      if (entry.channelId === channel && videoPattern.test(entry.videoId) && entry.title && Number.isFinite(Date.parse(entry.published)))
        videos.push({id:entry.videoId,title:entry.title.slice(0,200),published:entry.published});
      entry = undefined;
    }
    field = undefined;
  });
  parser.write(xml).close();
  return videos.sort((a,b) => Date.parse(b.published)-Date.parse(a.published))[0] ?? null;
}

async function publicText(url, max, signal) {
  const response = await fetch(url,{redirect:'error', signal, headers:{'Accept-Language':'ko,en;q=0.8'}});
  if (!response.ok) { await response.body?.cancel(); throw new Error('YouTube ' + response.status); }
  const chunks = []; let size=0;
  for await (const chunk of response.body) {
    size += chunk.length;
    if (size > max) throw new Error('Public response too large');
    chunks.push(chunk);
  }
  return Buffer.concat(chunks).toString('utf8');
}

export async function channelVideo(value, signal) {
  const cached=cache.get(value);
  if (cached && Date.now()-cached.at < 600000) return cached.video;
  const timeout = AbortSignal.timeout(4500);
  const deadline = signal ? AbortSignal.any([timeout,signal]) : timeout;
  let channel=value;
  if (!idPattern.test(channel)) {
    if (!/^@[\p{L}\p{M}\p{N}_.-]{1,40}$/u.test(value)) throw new Error('Invalid public channel');
    const html=await publicText('https://www.youtube.com/@'+encodeURIComponent(value.slice(1)), 3*1024*1024,deadline);
    channel=html.match(/<link\b[^>]*rel="canonical"[^>]*href="https:\/\/www\.youtube\.com\/channel\/(UC[\w-]{22})"/i)?.[1]
        || html.match(/"channelMetadataRenderer"\s*:\s*\{.{0,12000}?"externalId"\s*:\s*"(UC[\w-]{22})"/su)?.[1];
  }
  if(!channel || !idPattern.test(channel)) throw new Error('Channel ID unavailable');
  const xml=await publicText('https://www.youtube.com/feeds/videos.xml?channel_id='+channel, 384*1024,deadline);
  const video=latestFromFeed(xml,channel);
  if (cache.size>=64) cache.delete(cache.keys().next().value);
  cache.set(value,{at:Date.now(),video});
  return video;
}

export async function proposals(data, checkUpdates, signal, lookup=channelVideo) {
  let checked=false;
  const items=[];
  for (const row of data.items) {
    const next={id:row.id,kind:row.kind,label:row.label,uses:row.uses,updated:row.updated,
      suggestion:row.label+' 작업을 이어서 진행할까요?', arguments:{id:row.id}};
    if (row.kind==='channel' && checkUpdates && !checked) {
      checked=true;
      try {
        const video=await lookup(row.value,signal);
        next.feed=video?'verified':'empty';
        if(video) {
          const isNew=Date.parse(video.published)>(row.lastOpened||row.created) && row.lastVideo!==video.id;
          next.video={...video,newSinceRecordedVisit:isNew};
          next.suggestion=row.label+' 채널의 '+(isNew?'새로 등록된 영상':'최근 공개 영상')+' «'+video.title+'»을 시청할까요?';
          next.arguments.video=video.id;
        }
      } catch { next.feed='unavailable'; next.suggestion=row.label+' 채널을 열까요? 공개 피드를 확인할 수 없습니다.'; }
    }
    items.push(next);
  }
  return {enabled:data.enabled,items};
}
