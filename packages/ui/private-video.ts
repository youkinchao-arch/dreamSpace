/** Read small, authenticated ranges; the player sees a local, seekable Blob, never a credential. */
export async function privateClip(read:(range:string,signal:AbortSignal)=>Promise<Response>,
  signal:AbortSignal, expected?:number|null, progress?:(received:number,total:number)=>void) {
  const parts:Blob[]=[];
  let offset=0, size=expected??0;
  const max=100_000_000;
  do {
    let accepted=false;
    const end=Math.min(offset+4*1024*1024,size||max)-1;
    for(let attempt=0;attempt<2;attempt++) {
      signal.throwIfAborted();
      const stop=new AbortController();
      const abort=()=>stop.abort();
      const timeout=setTimeout(abort,30000);
      signal.addEventListener('abort',abort,{once:true});
      try {
        const r=await read('bytes='+offset+'-'+end,stop.signal);
        const match=/^bytes (\d+)-(\d+)\/(\d+)$/.exec(r.headers.get('Content-Range')||'');
        if(r.status!==206||!match||r.headers.get('Content-Type')?.split(';')[0]!=='video/mp4' ||
           +match[1]!==offset || +match[3]<1 || +match[3]>max || (size && size!==+match[3]) ||
           +match[2]!==Math.min(end,+match[3]-1)){
          await r.body?.cancel();
          if(r.status>=500 && !attempt)continue;
          break;
        }
        size=+match[3];
        const part=await r.blob();
        if(part.size!==+match[2]+1-offset) continue;
        parts.push(part);
        offset+=part.size;
        progress?.(offset,size);
        accepted=true;
        break;
      } catch {
        signal.throwIfAborted();
      } finally {
        clearTimeout(timeout);
        signal.removeEventListener('abort',abort);
      }
    }
    if(!accepted) throw Error('Video segment unavailable');
  } while(offset<size);
  signal.throwIfAborted();
  return new Blob(parts,{type:'video/mp4'});
}
