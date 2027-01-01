import { t } from './i18n.js';
import { referenceKeys, setReferences } from './generation-selection.js';
import { referenceFileError } from './reference-image.js';
import { createReferenceUpload } from './reference-upload.js';

export const totalBytes = rows => rows.reduce((sum,row) => sum + (row.bytes || 0),0);
export const moveReference = (rows,from,to) => {
  const next = [...rows];
  if (from>=0 && to>=0 && from<rows.length && to<rows.length) next.splice(to,0,...next.splice(from,1));
  return next;
};

// The current order is independent of completion order. An editing copy shares
// existing rows, but replacement files are provisional until Done.
export function referenceBatch(options) {
  const { draft, session, limits, notify, refresh, remember, release, metadata, canUpload, required } = options;
  let owner, rows=[], editing=null, counter=0, pumping=false;
  const visible = () => editing ?? rows;
  const all = () => [...new Set([...rows,...(editing || [])])];
  const busy = () => all().some(row=>row.flow?.busy || row.phase==='queued');
  const ready = row => row.phase==='ready' && row.key;
  const restored = key => ({id:++counter,key,phase:key?'ready':'expired',bytes:metadata(key)?.byteSize,name:metadata(key)?.name});
  function reset() {
    const old=all();
    owner=null; rows=[]; editing=null;
    for (const row of old) row.flow?.reset();
  }
  function sync() {
    const target=draft(), keys=referenceKeys(target);
    // A retry can complete while the organizer is open. Its last successful
    // slot has no flow, but the draft must not replace the working copy.
    if (owner===target && (editing || rows.some(row=>row.flow || row.phase==='queued') || (rows.length===keys.length && rows.every((r,i)=>r.key===keys[i])))) return;
    reset();
    owner=target;
    rows=keys.map(restored);
  }
  function commit() {
    if (owner===draft() && rows.every(ready)) setReferences(owner,rows.map(row=>row.key),required());
  }
  function changed() {
    if (owner!==draft()) return;
    if (!editing) commit();
    refresh();
    pump();
  }
  function retire(old) {
    for (const row of old) {
      if (all().includes(row)) continue;
      row.flow?.reset();
      if (row.key) release(row.key);
    }
  }
  function pump() {
    if (pumping || owner!==draft()) return;
    pumping=true;
    try {
      for (const row of visible()) {
        if (all().filter(r=>r.flow?.busy).length>=2) break;
        if (row.phase!=='queued') continue;
        const activeOwner=owner, token=session();
        const current = () => activeOwner===owner && draft()===owner && session()===token && all().includes(row);
        const fail = message => { if (current()) { row.phase='failed'; row.message=message; row.action='choose'; refresh(); } };
        if (!canUpload() || !token) { fail(()=>t('generation.referenceCapabilityUnavailable')); continue; }
        if (!row.flow) {
          row.flow=createReferenceUpload({
            ...options, notify:fail, refresh:()=>{if(current()) changed();},
            preparedSize(bytes) {
              row.bytes=bytes;
              return current() && totalBytes(visible())<=(limits()?.maxTotalBytes??Infinity);
            },
            observe(status) {
              if (!current() || status.phase==='idle') return;
              Object.assign(row,{action:null,progress:null},status);
              options.progress?.(row);
            },
            accept(key,url,meta) {
              if (!current()) { URL.revokeObjectURL(url); return; }
              if (all().some(r=>r!==row && r.key===key)) {
                URL.revokeObjectURL(url); fail(()=>t('generation.refSaveFailed')); pump(); return;
              }
              remember(key,url,{...meta,name:row.name});
              Object.assign(row,{key,phase:'ready',bytes:meta.byteSize,flow:null,file:null,progress:null,message:null,action:null});
              changed();
            },
          });
        }
        const transfer=row.flow;
        void (transfer.pending?transfer.retry():transfer.upload(row.file));
      }
    } finally { pumping=false; }
  }
  function upload(input,replaceId) {
    sync();
    const files=Array.isArray(input)?input:[input];
    if (!files.length || !canUpload()) return false;
    const cap=limits(), previous=visible();
    const index=replaceId==null?-1:previous.findIndex(r=>r.id===replaceId);
    if (!cap || (replaceId!=null && index<0)) return false;
    const free=index<0?Math.max(0,cap.max-previous.length):1;
    if (files.length>free) {
      notify(()=>t('generation.referencesFree',{p0:free})); return false;
    }
    const problem=files.map(referenceFileError).find(Boolean);
    if (problem) { notify(()=>t(problem)); return false; }
    if (files.some(file=>file.size>cap.maxBytes)) { notify(()=>options.describeLimits(cap)); return false; }
    const next=[...previous];
    next.splice(index<0?next.length:index,index<0?0:1,...files.map(file=>({
      id:++counter, name:file.name, bytes:file.size, file, key:null, phase:'queued',
      restore:editing && index>=0 ? (previous[index].restore || (rows.includes(previous[index])?previous[index]:null)) : null,
    })));
    if (totalBytes(next)>(cap.maxTotalBytes??Infinity)) { notify(()=>t('errors.referencesTotal')); return false; }
    if (editing) editing=next; else rows=next;
    retire(previous);
    changed();
    return true;
  }
  function remove(id) {
    const previous=visible();
    const next=previous.filter(row=>row.id!==id);
    if (editing) editing=next; else { rows=next; commit(); }
    retire(previous);
    changed();
  }
  function restore(id) {
    const row=editing?.find(r=>r.id===id);
    if (!row?.restore) return;
    editing=editing.map(r=>r===row?row.restore:r);
    retire([row]); changed();
  }
  function retry(id) {
    const row=visible().find(row=>row.id===id);
    if (row?.phase!=='failed' || row.action!=='retry' || !canUpload()) return;
    row.phase='queued';
    changed();
  }
  function finish(save) {
    if (!editing) return;
    const old=save?rows:editing;
    if (save) { rows=editing; for (const row of rows) delete row.restore; }
    editing=null;
    commit();
    retire(old);
    changed();
  }
  return {
    upload, sync, reset, remove, retry, finish, restore,
    begin() { sync(); editing=[...rows]; },
    move(from,to) { if (editing) editing=moveReference(editing,from,to); },
    get busy() { return busy(); },
    get pending() { return rows.some(row=>!ready(row)); },
    get editing() { return editing!==null; },
    get rows() { return visible(); },
    get original() { return rows; },
  };
}
