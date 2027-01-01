import { t } from './i18n.js';
import { totalBytes } from './reference-batch.js';

const label=(name,data)=>t(`generation.references${name}`,data);
const node=(tag,cls,text)=>{
  const el=document.createElement(tag);
  if(cls) el.className=cls;
  if(text) el.textContent=text;
  return el;
};
const button=(text,action,cls='action-btn')=>{
  const el=node('button',cls,text);
  el.type='button'; el.onclick=action;
  return el;
};
const mb=n=>n>0 && n<10000?'<0.01':Number((n/1_000_000).toFixed(2));
const capacity=n=>n<100000?Math.ceil(n/1000)+' KB':mb(n)+' MB';
const name=(row,index)=>row.name || label('Image',{p0:index+1});
function thumb(row,index,preview) {
  const holder=node('span','reference-picture');
  const image=node('img','ref-thumb');
  image.alt=label('Image',{p0:index+1});
  image.draggable=false;
  holder.append(image,node('span','reference-number',String(index+1)));
  const fail=()=>{
    image.hidden=true;
    holder.classList.add('missing');
    holder.title=t('generation.refPreviewUnavailable');
  };
  image.onerror=fail;
  const src=row.flow?.preview;
  if (src) image.src=src;
  else if (row.key) preview(row.key).then(url=>{ if (url && image.isConnected) image.src=url; }).catch(fail);
  else fail();
  return holder;
}

export function renderReferenceStrip(strip,rows,options) {
  const {max,preview,organize,remove}=options;
  strip.replaceChildren();
  strip.classList.toggle('hidden',!rows.length);
  strip.classList.toggle('multi-ref',rows.length>1);
  if(!rows.length) return;
  const region=button('',organize,'reference-organize');
  region.setAttribute('aria-label',label('Manage')+' · '+rows.length+'/'+max);
  region.title=region.getAttribute('aria-label');
  for (const [i,row] of rows.slice(0,3).entries()) {
    const el=thumb(row,i,preview);
    if (i===2 && rows.length>3) el.append(node('span','reference-more','+'+(rows.length-3)));
    region.append(el);
  }
  if(rows.length>1) region.append(node('span','reference-tally',rows.length+'/'+max));
  if (rows.length>1) region.append(node('span','reference-open-label',label('Open')));
  strip.append(region);
  if(rows.length===1) {
    const clear=button('×',remove,'ref-remove');
    clear.setAttribute('aria-label',t('generation.removeReference'));
    strip.append(clear);
  }
}

// Editing is always user-initiated. A model change cannot discard a reference.
export function referencePanel({batch, preview, choose, changed, required, limits, unavailable, incompatible, signal}) {
  let view;
  function close() { view?.close(false); }
  signal.addEventListener('abort',close,{once:true});
  function open() {
    if (view || signal.aborted) return;
    batch.begin();
    const cap=limits();
    const max=cap?.max||0;
    let dragging=null, changedOrder=false;
    const original=[...batch.rows];
    const originalFocus=document.activeElement;
    const dialog=node('dialog','reference-dialog');
    dialog.setAttribute('aria-labelledby','refPanelTitle');
    const sheet=node('section','reference-sheet');
    const header=node('header');
    const h=node('h2','',label('Manage'));
    h.id='refPanelTitle'; h.tabIndex=-1;
    const intro=node('p','',label('Order'));
    header.append(h,intro);
    const status=node('p','reference-summary');
    const list=node('ol','reference-list');
    const note=node('p','reference-hint');
    note.setAttribute('role','status');
    const footer=node('footer');
    const cancel=button(t('common.cancel'),()=>finish(false));
    const done=button(label('Done'),()=>finish(true),'action-btn reference-done');
    footer.append(cancel,done);
    sheet.append(header,status,list,note,footer);
    dialog.append(sheet);
    document.body.append(dialog);
    const rows=()=>batch.rows;
    function finish(save) {
      if(view?.dialog!==dialog || (save && done.disabled)) return;
      const keys=rows().map(row=>row.key);
      view=null;
      dialog.close();
      dialog.remove();
      batch.finish(save);
      if(save) changed(original,keys,changedOrder);
      const focus=originalFocus?.isConnected?originalFocus:document.querySelector('.reference-organize') || document.getElementById('generatePrompt');
      focus?.focus({preventScroll:true});
    }
    function move(from,to) {
      const current=rows();
      if(from<0 || to<0 || to>=current.length || from===to) return;
      const id=current[from].id;
      batch.move(from,to);
      changedOrder=true;
      draw(id);
      note.textContent=label('Move',{p0:from+1,p1:to+1})+' · '+label('Changed');
    }
    function summary() {
      const entries=rows();
      const bytes=totalBytes(entries);
      status.textContent=label('Count',{p0:entries.length,p1:max})+(cap?.maxTotalBytes?' · '+label('Total',{p0:mb(bytes),p1:mb(cap.maxTotalBytes)}):'');
      const over=bytes>(cap?.maxTotalBytes??Infinity);
      const bad=entries.some(row=>row.phase!=='ready' || !row.key || unavailable(row) || incompatible(row));
      done.disabled=bad || over || entries.length>max;
      const waiting=entries.some(row=>['queued','preparing','uploading','processing'].includes(row.phase));
      note.textContent=over? t('errors.referencesTotal') : waiting ? t('generation.referenceUploadInProgress') : bad ? label('Check') :
        entries.length>max ? label('Check') : changedOrder?label('Changed'):!entries.length ? (required()?t('generation.referenceRequired'):label('ToText')):'';
    }
    function draw(focusId) {
      if(view?.dialog!==dialog) return;
      const focus=document.activeElement;
      const previous=focus?.closest?.('.reference-row');
      const id=focusId??Number(previous?.dataset.item);
      const activeIndex=previous && [...previous.querySelectorAll('button,input')].indexOf(focus);
      const position=previous && [...list.children].indexOf(previous);
      const scroll=list.scrollTop;
      list.replaceChildren();
      rows().forEach((row,index)=>{
        const title=label('Image',{p0:index+1});
        const item=node('li','reference-row');
        item.dataset.item=String(row.id);
        item.tabIndex=-1;
        item.setAttribute('aria-label',title);
        item.draggable=true;
        item.ondragstart=event=>{
          dragging=index; event.dataTransfer.effectAllowed='move';
          event.dataTransfer.setData('text/plain',String(index+1));
        };
        item.ondragover=event=>{ if(dragging!=null) event.preventDefault(); };
        item.ondrop=event=>{ event.preventDefault(); if(dragging!=null) move(dragging,index); dragging=null; };
        item.ondragend=()=>{dragging=null;};
        item.onkeydown=event=>{
          if(!['ArrowDown','ArrowUp'].includes(event.key)) return;
          event.preventDefault();
          list.children[index+(event.key==='ArrowUp'?-1:1)]?.focus();
        };
        const info=node('div','reference-info');
        const filename=node('strong','',name(row,index));
        filename.title=filename.textContent;
        const message=node('small');
        const invalid=unavailable(row) || row.phase==='expired';
        const statusText=invalid?label('Expired'):incompatible(row)?label('Incompatible'):
          row.message?.() || (row.key?t('generation.refUploadSuccess'):label('Wait'));
        message.textContent=(row.bytes?capacity(row.bytes)+' · ':'')+statusText;
        message.classList.toggle('reference-error',invalid || row.phase==='failed' || (incompatible(row)));
        info.append(filename,message);
        item.append(thumb(row,index,preview),info);
        const tools=node('div','reference-tools');
        const add=(key,action,disabled=false)=>{
          const text=key==='Retry'?t('common.retry'):label(key);
          const btn=button(text,action);
          btn.setAttribute('aria-label',title+' · '+text);
          btn.disabled=disabled;
          tools.append(btn);
        };
        if(row.action==='retry') add('Retry',()=>batch.retry(row.id));
        if(row.restore) add('Restore',()=>batch.restore(row.id));
        add('Replace',()=>choose(row.id), !cap);
        add('Remove',()=>{ if(index<rows().length-1) changedOrder=true; batch.remove(row.id); });
        add('Back',()=>move(index,index-1),index===0);
        add('Next',()=>move(index,index+1),index===rows().length-1);
        item.append(tools); list.append(item);
      });
      summary();
      list.scrollTop=scroll;
      if(id) {
        const row=list.querySelector('[data-item="'+id+'"]') || list.children[position] || list.lastElementChild;
        const action=row?.querySelectorAll('button,input')[activeIndex];
        (action && !action.disabled?action:row || cancel).focus({preventScroll:!focusId});
      }
    }
    view={dialog,draw,close:finish};
    dialog.oncancel=event=>{event.preventDefault();finish(false);};
    draw();
    dialog.showModal();
    h.focus();
  }
  function refresh() { view?.draw(); }
  function progress(row) {
    const text=view?.dialog.querySelector('[data-item="'+row.id+'"] small');
    if (text && row.message) text.textContent=row.message();
  }
  return {open,close,refresh,progress,get active(){return Boolean(view);}};
}
