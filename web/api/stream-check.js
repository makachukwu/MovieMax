export default async function handler(req,res){
 const send=(status,data)=>{res.statusCode=status;res.setHeader('Content-Type','application/json');res.setHeader('Cache-Control','no-store');res.end(JSON.stringify(data))};
 if(req.method!=='GET'){res.setHeader('Allow','GET');return send(405,{error:'Method not allowed'})}
 let url;try{url=new URL(String(req.query.url||''))}catch{return send(400,{error:'A valid media URL is required'})}
 if(url.protocol!=='https:'||url.hostname!=='bcdn.hakunaymatata.com'||!url.pathname.startsWith('/resource/')||!url.pathname.endsWith('.mp4'))return send(400,{error:'Only MovieBox MP4 resource URLs are accepted'})}
 try{
  const response=await fetch(url.href,{method:'HEAD',headers:{'Accept':'*/*','User-Agent':'okhttp/4.12.0'},signal:AbortSignal.timeout(12000),redirect:'manual'});
  const result={upstreamStatus:response.status,ok:response.ok,contentType:response.headers.get('content-type'),contentLength:response.headers.get('content-length'),acceptRanges:response.headers.get('accept-ranges'),retryAfter:response.headers.get('retry-after'),server:response.headers.get('server'),date:response.headers.get('date')};
  return send(200,result)
 }catch(error){return send(502,{error:error instanceof Error?error.message:'CDN diagnostic failed'})}
}