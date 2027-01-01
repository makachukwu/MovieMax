import { createHash, randomUUID } from 'node:crypto'
const UA='Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/123.0.0.0 Safari/537.36'
const md5=s=>createHash('md5').update(s).digest('hex')
const txt=v=>v==null?'':String(v).trim()
const abs=(b,u)=>{try{return new URL(u,b).href}catch{return ''}}
async function get(url,headers={}){const c=new AbortController(),t=setTimeout(()=>c.abort(),16000);try{return await fetch(url,{headers,signal:c.signal})}finally{clearTimeout(t)}}
async function tmdb(id,type){const r=await get(`https://api.themoviedb.org/3/${type}/${id}`,{Authorization:`Bearer ${process.env.TMDB_READ_ACCESS_TOKEN}`});if(!r.ok)throw Error('TMDB metadata lookup failed');return r.json()}
async function vix(id,type,se,ep){
 const base='https://vixsrc.to',path=type==='tv'?`api/tv/${id}/${se}/${ep}?lang=en`:`api/movie/${id}?lang=en`;
 const h={'User-Agent':UA,Referer:base+'/',Origin:base,Accept:'application/json, text/plain, */*','X-Requested-With':'XMLHttpRequest'};
 const ar=await get(base+'/'+path,h);if(!ar.ok)throw Error('VixSrc API unavailable');const a=await ar.json();if(!a.src)throw Error('VixSrc has no embed for this title');
 const embed=abs(base+'/',a.src),er=await get(embed,{...h,Accept:'text/html,application/xhtml+xml'});if(!er.ok)throw Error('VixSrc embed unavailable');const html=await er.text();
 const block=html.slice(Math.max(0,html.indexOf('window.masterPlaylist')),html.indexOf('window.',html.indexOf('window.masterPlaylist')+20)>0?html.indexOf('window.',html.indexOf('window.masterPlaylist')+20):undefined);
 const pick=(s,k)=>s.match(new RegExp('(?:[\\\'"]'+k+'[\\\'"]|\\\\b'+k+')\\\\s*:\\\\s*[\\\'"]([^\\\'"]+)[\\\'"]'))?.[1]||'';
 const vid=pick(html.slice(Math.max(0,html.indexOf('window.video'))),'id')||html.match(/id:\\s*['"]([0-9]+)['"]/)?.[1],token=pick(block,'token'),expires=pick(block,'expires');
 if(!vid||!token||!expires)throw Error('VixSrc player metadata not found');
 let playlist=pick(block,'url')||`${base}/playlist/${vid}`;const u=new URL(playlist);u.searchParams.set('token',token);u.searchParams.set('expires',expires);u.searchParams.set('lang','en');
 const pr=await get(u.href,{...h,Referer:embed,Accept:'*/*'});if(!pr.ok)throw Error('VixSrc playlist unavailable');const body=await pr.text();if(!body.includes('#EXTM3U'))throw Error('VixSrc did not return HLS');
 const variants=[];let pending='';for(const raw of body.split(/\\r?\\n/)){const line=raw.trim();if(line.startsWith('#EXT-X-STREAM-INF:'))pending=line;else if(line&&!line.startsWith('#')&&pending){variants.push({resolution:pending.match(/RESOLUTION=\\d+x(\\d+)/)?.[1]||'Auto',bandwidth:Number(pending.match(/BANDWIDTH=(\\d+)/)?.[1]||0)});pending=''}}
 return [{provider:'VixSrc',format:'HLS',url:u.href,resolution:'Auto'},...variants.map(v=>({provider:'VixSrc',format:'HLS',url:u.href,resolution:v.resolution+'p',bandwidth:v.bandwidth}))];
}
async function lookr(type,se,ep,info){
 const host='https://api.lookr.cloud',device=md5(randomUUID().toLowerCase()),timestamp=()=>String(Date.now());
 const headers=()=>{const ts=timestamp();return {'LR-Client-Token':ts+','+md5([...ts].reverse().join('')),'X-Client-Info':JSON.stringify({package_name:'com.wecloud.lookr',version_name:'3.0.15',version_code:315,os:'android',os_version:'14',device_id:device,install_store:'gp',brand:'Google',model:'Pixel 7',system_language:'en',net:'NETWORK_WIFI',region:'US',timezone:'America/New_York',sp_code:''}),'X-Client-Status':'1','Accept':'application/json','User-Agent':'okhttp/4.12.0'}};
 const req=async(path,method='GET',q={},body)=>{const u=new URL(host+path);Object.entries(q).forEach(([k,v])=>u.searchParams.set(k,String(v)));const r=await get(u.href,{...headers(),...(body?{'Content-Type':'application/json'}:{}) ,...(method==='POST'?{'X-HTTP-Method':'POST'}:{})});let root;if(method==='POST'){const c=new AbortController();const rr=await fetch(u.href,{method:'POST',headers:{...headers(),'Content-Type':'application/json'},body:JSON.stringify(body),signal:c.signal});if(!rr.ok)throw Error('Lookr search unavailable');root=await rr.json()}else{if(!r.ok)throw Error('Lookr request unavailable');root=await r.json()}if(Number(root.code??0)!==0)throw Error(txt(root.message)||'Lookr request failed');return root.data||{}};
 const titles=[txt(info.title||info.name),txt(info.original_title||info.original_name)].filter((x,i,a)=>x&&a.indexOf(x)===i),year=txt((info.release_date||info.first_air_date||'').slice(0,4));let subject='';
 const norm=s=>txt(s).normalize('NFD').replace(/[\\u0300-\\u036f]/g,'').toLowerCase().replace(/&/g,' and ').replace(/[^a-z0-9]+/g,' ').trim();
 for(const title of titles){for(const typed of [true,false]){let d;try{d=await req('/wefeed-gogo-bff/subject/search','POST',{}, {keyword:title,page:1,perPage:12,...(typed?{subjectType:type==='tv'?2:1}:{})})}catch{try{d=await req('/wefeed-gogo-bff/subject/search/v3','POST',{}, {keyword:title,page:1,perPage:12})}catch{continue}}
 const q=norm(title),rows=d.items||d.cards||[],scored=rows.map(row=>{const s=row.subject||row,id=txt(s.subjectId||s.id),name=txt(s.title||s.name),yr=txt((s.releaseDate||row.releaseDate||'').slice(0,4)),st=Number(s.subjectType||row.subjectType||0);if(!id||s.hasResource===false||row.hasResource===false||(st&&((st===2||st===3)!==(type==='tv'))))return null;const n=norm(name);let score=n===q?100:n.includes(q)||q.includes(n)?72:0;if(!score){const a=new Set(q.split(' ')),b=new Set(n.split(' ')),ratio=[...a].filter(x=>b.has(x)).length/Math.max(a.size,1);score=ratio>=.75?60:ratio>=.5?40:0}if(year&&yr)score+=yr===year?30:Math.abs(+yr-(+year))<=1?10:-25;return {id,score}}).filter(Boolean).sort((a,b)=>b.score-a.score);if(scored[0]?.score>=65){subject=scored[0].id;break}}if(subject)break}
 if(!subject)throw Error('MovieBox could not match this title');
 const play=await req('/wefeed-gogo-bff/subject/play-info','GET',{subjectId:subject,se:Math.max(se,0),ep:Math.max(ep,0),onlyRes:'true'}),seen=new Set(),sources=(play.streams||[]).filter(s=>txt(s.url)&&!seen.has(txt(s.url))&&seen.add(txt(s.url))).map(s=>({provider:'MovieBox / Lookr',format:txt(s.format)||(/m3u8/i.test(s.url)?'HLS':'MP4'),url:txt(s.url),downloadUrl:txt(s.url),resolution:txt(s.resolutions||s.resolution)||'Auto',size:s.size||0}));
 if(!sources.length)throw Error('MovieBox returned no sources');return sources;
}
export default async function handler(req,res){
 const send=(status,data)=>{res.statusCode=status;res.setHeader('Content-Type','application/json');res.end(JSON.stringify(data))};
 if(req.method!=='GET'){res.setHeader('Allow','GET');return send(405,{error:'Method not allowed'})}
 const id=Number(req.query.tmdbId),type=req.query.type==='tv'?'tv':'movie',se=Math.max(1,Math.min(99,Number(req.query.season)||1)),ep=Math.max(1,Math.min(999,Number(req.query.episode)||1));
 if(!Number.isInteger(id)||id<1)return send(400,{error:'Valid TMDB ID required'});
 try{const info=await tmdb(id,type),sources=[],errors=[];for(const [name,fn] of [['VixSrc',()=>vix(id,type,se,ep)],['MovieBox / Lookr',()=>lookr(type,se,ep,info)]]){try{sources.push(...await fn())}catch(e){errors.push({provider:name,message:e.message||'Unavailable'})}}return send(200,{tmdbId:id,type,season:se,episode:ep,sources,errors})}catch(e){return send(502,{error:e.message||'Provider lookup failed'})}
}
