import { t, h } from './i18n.js';

export function publicClipUrl(id, url) {
  return /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(id)
    && url === '/api/user/inspirations/'+id+'/video' ? url : null;
}

// A real button above the cover and a separate audio button keep both keyboard accessible.
export function clipTrigger(frame, item, clips) {
  const button=document.createElement('button');
  button.type='button';
  button.className='clip-trigger';
  const duration=document.createElement('span');
  duration.textContent='▶ '+t('video.seconds',{p0:item.durationSeconds});
  button.append(duration);
  frame.append(button);
  clips.attach(frame,item);
  return button;
}

export function mountVideoPlayer(state, lifecycle) {
  let active;
  let preview;
  const stopPreview = () => preview?.stop();
  const close = () => { stopPreview(); active?.close(); };
  window.addEventListener('blur',stopPreview,{signal:lifecycle});
  document.addEventListener('visibilitychange',()=>{ if (document.hidden) stopPreview(); },{signal:lifecycle});

  function attach(frame, item) {
    const sound=document.createElement('button');
    sound.type='button';
    sound.className='clip-sound';
    sound.hidden=true;
    const label=muted=>{
      sound.title=t(muted?'video.unmute':'video.mute');
      sound.setAttribute('aria-label',sound.title);
      sound.innerHTML='<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round" aria-hidden="true"><path d="M3 9h4l5-4v14l-5-4H3z"/>'+
        (muted?'<path d="m16 9 6 6m0-6-6 6"/>':'<path d="M16 8q4 4 0 8m3-11q7 7 0 14"/>')+'</svg>';
    };
    frame.classList.add('clip-hover');
    frame.append(sound);
    frame.onpointerleave=()=>{ if(preview?.frame===frame)stopPreview(); };
    frame.onpointerenter=async event=>{
      if(event.pointerType==='touch'|| !matchMedia('(any-hover: hover)').matches || lifecycle.aborted || active)return;
      stopPreview();
      const token=state.authToken;
      if(item.videoUrl && !publicClipUrl(item.id || item.assetId,item.videoUrl))return;
      if(!item.videoUrl && (!token || item.publicImage || !item.assetId))return;
      const operation=new AbortController();
      const video=document.createElement('video');
      video.muted=true;
      video.loop=video.playsInline=true;
      video.setAttribute('aria-hidden','true');
      video.className='inline-clip';
      let url;
      const observer=new IntersectionObserver(entries=>{
        if(!entries.at(-1)?.isIntersecting)stop();
      });
      const stop=()=>{
        if(operation.signal.aborted)return;
        operation.abort();
        observer.disconnect();
        video.onerror=null;
        video.pause();
        video.removeAttribute('src');
        video.load();
        video.remove();
        if(url)URL.revokeObjectURL(url);
        sound.hidden=true;
        sound.onclick=null;
        frame.classList.remove('clip-playing');
        if(preview?.frame===frame)preview=null;
      };
      preview={frame,stop};
      observer.observe(frame);
      const current=()=>!operation.signal.aborted && frame.isConnected && token===state.authToken;
      try {
        // Avoid fetching an entire private movie as the pointer crosses the gallery.
        await new Promise(resolve=>setTimeout(resolve,160));
        if(!current())return stop();
        if(item.videoUrl)video.src=item.videoUrl;
        else {
          const {privateClip}=await import('../../../packages/ui/private-video.ts');
          const blob=await privateClip((range,signal)=>window.fetch('/api/user/generation/assets/'+encodeURIComponent(item.assetId)+'/play',
            {signal,cache:'no-store',headers:{Range:range,Authorization:'Bearer '+token}}),operation.signal,item.byteSize);
          if(!current())return stop();
          video.src=url=URL.createObjectURL(blob);
        }
        video.onerror=stop;
        frame.append(video);
        await video.play();
        if(!current())return stop();
        frame.classList.add('clip-playing');
        label(true);
        sound.hidden=false;
        sound.onclick=e=>{
          e.stopPropagation();
          video.muted=!video.muted;
          label(video.muted);
        };
      } catch { stop(); }
    };
  }
  lifecycle.addEventListener('abort',close,{once:true});
  window.addEventListener('pagehide',close,{signal:lifecycle});

  function open(id, size, download=false, publicUrl=null) {
    close();
    const token=state.authToken;
    if ((!token && !publicUrl) || lifecycle.aborted) return;
    if (publicUrl && !publicClipUrl(id,publicUrl)) return;
    if (publicUrl && download) {
      const link=document.createElement('a');
      link.href=publicUrl;link.download='dream-'+id+'.mp4';
      link.click();
      return;
    }
    const dialog=document.createElement('dialog');
    active=dialog;
    const operation=new AbortController();
    const {signal}=operation;
    let url;
    dialog.className='clip-player';
    dialog.setAttribute('aria-labelledby','clip-title');
    dialog.innerHTML='<header><strong id="clip-title">'+h(download?'video.download':'video.ready')+
      '</strong><button class="action-btn" type="button" autofocus>'+h('common.close')+
      '</button></header><video playsinline controls preload="metadata" hidden></video>'+
      '<footer><span role="status"></span><button class="action-btn" type="button" hidden>'+h('common.retry')+'</button></footer>';
    const player=dialog.querySelector('video'), retry=dialog.querySelector('footer button');
    const message=dialog.querySelector('[role=status]');
    const current=()=>active===dialog && dialog.open && state.authToken===token && !signal.aborted;
    dialog.querySelector('header button').onclick=()=>dialog.close();
    player.setAttribute('aria-label',t('video.play'));
    player.onerror=()=>{if(current())message.textContent=t('video.decode');};
    dialog.onclose=()=>{
      operation.abort();
      player.pause();
      player.removeAttribute('src');
      player.load();
      if (url) URL.revokeObjectURL(url);
      dialog.remove();
      if(active===dialog)active=null;
    };
    document.body.append(dialog);
    dialog.showModal();
    async function load() {
      retry.hidden=true;
      const progress=(n,total)=>{ if(current())message.textContent=t('video.loading',{p0:Math.floor(n*100/total)}); };
      progress(0,1);
      try {
        const {privateClip}=await import('../../../packages/ui/private-video.ts');
        const blob=await privateClip((range,stop)=>{
          if(!current())throw new Error('Closed');
          return window.fetch('/api/user/generation/assets/'+encodeURIComponent(id)+(download?'/download':'/play'),
            {signal:stop,cache:'no-store',headers:{Range:range,Authorization:'Bearer '+token}});
        },signal,size,progress);
        if(!current())return;
        url=URL.createObjectURL(blob);
        if(download){
          const link=document.createElement('a');
          link.href=url;link.download='dream-'+id+'.mp4';
          dialog.append(link);link.click();link.remove();
          message.textContent=t('video.downloaded');
        } else {
          message.textContent='';
          player.src=url;
          player.hidden=false;
          player.focus();
        }
      } catch {
        if(!current())return;
        message.textContent=t('video.error');
        retry.hidden=false;
      }
    }
    retry.onclick=load;
    if (publicUrl) {
      player.src=publicUrl;
      player.hidden=false;
      void player.play().catch(()=>{});
    } else void load();
  }
  return {open,close,attach,stopPreview};
}
