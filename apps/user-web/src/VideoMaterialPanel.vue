<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, triggerRef } from 'vue';
import { useI18n } from 'vue-i18n';
import { Film, Image as Picture, Link2, Paperclip, Plus, Upload, X } from 'lucide';
import { ToolIcon } from './workspace';
import { apiError, errorText } from './i18n.js';
import { materialIssue, materialTag, publicMaterial, withoutMaterial } from './video-selection.js';

type Kind = 'image' | 'video';
type Item = {kind:Kind; uploadId?:string; url?:string; expiresAt?:string; name?:string};
type Draft = {prompt:string; mediaType:string; materials:Item[]; materialPending?:boolean; materialFailed?:boolean; previousMaterials?:boolean};
type Context = {
  draft:Draft; limits?:{maxImages:number;maxVideos:number}; upload:boolean; disabled:boolean;
  model?:{id:string;version:string}; token:string; changed:(focus?:number)=>void; quoteError:string;
};
const { t }=useI18n({useScope:'global'});
const dialog=ref<HTMLDialogElement>();
const trigger=ref<HTMLButtonElement>();
const input=ref<HTMLInputElement>();
const filePicker=ref<HTMLInputElement>();
const ctx=shallowRef<Context>();
const kind=ref<Kind>('image');
const link=ref('');
const feedback=ref('');
const pending=ref('');
const now=ref(Date.now());
let expiryTimer:number|undefined;
let transfer:AbortController|undefined;
const all=computed(()=>ctx.value?.draft.materials || []);
function of(type:Kind) {return all.value.filter(item=>item.kind===type);}
const items=computed(()=>of(kind.value));
function limit(type:Kind) {
  const limits=ctx.value?.limits;
  return (type==='image'?limits?.maxImages:limits?.maxVideos) || 0;
}
const locked=computed(()=>ctx.value?.disabled || !!pending.value);
const full=computed(()=>locked.value || items.value.length>=limit(kind.value));
const issue=computed(()=>ctx.value?materialIssue(ctx.value.draft,
  {materials:ctx.value.limits,uploadEnabled:ctx.value.upload},now.value):'');
const visible=computed(()=>!!(ctx.value?.limits || all.value.length || ctx.value?.draft.previousMaterials));
function update(context?:Context) {
  if (ctx.value?.draft!==context?.draft) {
    cancel(false);
    close();
    kind.value='image';
  }
  ctx.value=context;
  now.value=Date.now();
  window.clearTimeout(expiryTimer);
  const next=Math.min(...all.value.map(item=>Date.parse(item.expiresAt || '')).filter(time=>time>now.value));
  if (Number.isFinite(next)) expiryTimer=window.setTimeout(()=>context?.changed(),next-now.value+10);
}
function open() {
  if (!ctx.value || ctx.value.disabled) return;
  if (of('video').length>limit('video') || (!of('image').length && of('video').length)) kind.value='video';
  dialog.value?.showModal();
}
function close() {
  const restore=dialog.value?.open;
  dialog.value?.close();
  link.value='';
  feedback.value='';
  if (restore) trigger.value?.focus({preventScroll:true});
}
function changeKind(type:Kind) {
  if (kind.value===type) return;
  kind.value=type; link.value=feedback.value='';
}
function tabKey(event:KeyboardEvent) {
  if (!['ArrowLeft','ArrowRight','Home','End'].includes(event.key) || pending.value) return;
  event.preventDefault();
  const image=event.key==='Home' || (event.key!=='End' && kind.value==='video');
  changeKind(image?'image':'video');
  nextTick(()=>dialog.value?.querySelector<HTMLElement>('[aria-selected=true]')?.focus());
}
function nameOf(item:Item) {
  return item.url?new URL(item.url).hostname:item.name;
}
function add(item:Item) {
  const context=ctx.value!;
  context.draft.materials??=[];
  context.draft.materials=[...context.draft.materials,item];
  context.draft.previousMaterials=false;
  delete context.draft.materialFailed;
  triggerRef(ctx);
  context.changed();
  nextTick(()=>{
    if (dialog.value?.open) dialog.value.querySelector('li:last-child')?.scrollIntoView({block:'nearest'});
  });
}
function addLink() {
  const url=link.value.trim();
  if (full.value) return;
  if (!publicMaterial(url)) feedback.value=t('errors.videoMaterialUrl');
  else if (all.value.some(item=>item.url===url)) feedback.value=t('refs.duplicate');
  else {
    add({kind:kind.value,url});
    feedback.value=link.value='';
  }
  input.value?.focus();
}
function clearHistory() {
  if (locked.value) return;
  const context=ctx.value!;
  context.draft.previousMaterials=false;
  context.draft.prompt=context.draft.prompt.replace(/@(图片|视频)[0-9]+/g,'');
  triggerRef(ctx);
  context.changed();
}
function remove(item:Item,index:number) {
  if (locked.value) return;
  const context=ctx.value!;
  const draft=context.draft;
  const before=draft.prompt;
  draft.prompt=withoutMaterial(before,item.kind,index+1);
  draft.materials=draft.materials.filter(entry=>entry!==item);
  if (item.uploadId) void fetch('/api/user/generation/video-materials/'+encodeURIComponent(item.uploadId),{
    method:'DELETE',headers:{Authorization:'Bearer '+context.token}
  }).catch(()=>{});
  feedback.value=before===draft.prompt?'':t('refs.renumbered');
  triggerRef(ctx);
  context.changed();
  if (!visible.value) close();
  else nextTick(()=>dialog.value?.querySelector<HTMLElement>('[aria-selected=true]')?.focus());
}
function insert(index:number) {
  if (locked.value) return;
  const context=ctx.value!;
  const field=document.getElementById('generatePrompt') as HTMLTextAreaElement;
  const pos=field.selectionStart;
  const before=field.value.slice(0,pos);
  const after=field.value.slice(field.selectionEnd);
  const token=(before && !/\s$/.test(before)?' ':'')+materialTag(kind.value,index+1)+' ';
  if (before.length+token.length+after.length>field.maxLength) {
    feedback.value=t('refs.promptLimit');
    return;
  }
  context.draft.prompt=before+token+after;
  close();
  context.changed(pos+token.length);
}
function cancel(refresh=true) {
  if (!transfer) return;
  transfer.abort();
  transfer=undefined;
  pending.value='';
  if (ctx.value) {
    delete ctx.value.draft.materialPending;
    triggerRef(ctx);
    if (refresh) ctx.value.changed();
  }
}
function expired(item:Item) {
  return Boolean(item.uploadId) && !(Date.parse(item.expiresAt || '')>now.value);
}
async function uploadFiles(event:Event) {
  const field=event.target as HTMLInputElement;
  const files=Array.from(field.files || []);
  field.value='';
  const context=ctx.value;
  const type=kind.value;
  if (!files.length || !context?.model || !context.upload || full.value) return;
  if (files.length+items.value.length>limit(type)) {
    feedback.value=t('refs.over');
    return;
  }
  if (files.some(file=>file.size<1 || (type==='image' ?
      !['image/png','image/jpeg'].includes(file.type) || file.size>10_000_000 :
      file.type!=='video/mp4' || file.size>100_000_000))) {
    feedback.value=t('errors.videoMaterialFile');
    return;
  }
  const controller=transfer=new AbortController();
  context.draft.materialPending=true;
  feedback.value='';
  context.changed();
  const params=new URLSearchParams({modelId:context.model.id,modelVersion:context.model.version});
  try {
    for (const [index,file] of files.entries()) {
      pending.value=t('refs.progress',{p0:index+1,p1:files.length});
      const response=await fetch('/api/user/generation/video-materials?'+params,{
        method:'POST',body:file,headers:{Authorization:'Bearer '+context.token,'Content-Type':file.type},
        redirect:'error',signal:controller.signal,cache:'no-store'
      });
      const data=await response.json().catch(()=>null);
      if (transfer!==controller || context.draft!==ctx.value?.draft) return;
      if (!response.ok) throw apiError(data,'refs.failed');
      if (!data?.uploadId || data.kind!==type || !(Date.parse(data.expiresAt)>Date.now())) throw new Error();
      add({kind:type,uploadId:data.uploadId,expiresAt:data.expiresAt,name:file.name});
    }
  } catch (error) {
    if (transfer===controller) {
      feedback.value=errorText(error,'refs.failed');
      context.draft.materialFailed=true;
    }
  } finally {
    if (transfer===controller) {
      transfer=undefined;
      pending.value='';
      delete context.draft.materialPending;
      triggerRef(ctx);
      context.changed();
    }
  }
}
function dismissFailure() {
  if (!ctx.value) return;
  delete ctx.value.draft.materialFailed;
  feedback.value='';
  triggerRef(ctx);
  ctx.value.changed();
}
onBeforeUnmount(()=>{window.clearTimeout(expiryTimer);transfer?.abort();});
defineExpose({update});
</script>

<template>
  <button ref="trigger" type="button" class="parameter-trigger refs-trigger" :hidden="!visible"
          :disabled="ctx?.disabled" :title="t('refs.title')" aria-haspopup="dialog" aria-controls="material-panel"
          :aria-label="t('refs.title')+' '+all.length" @click="open">
    <ToolIcon :icon="Paperclip" /><strong>{{ t('refs.title') }}</strong><b v-if="all.length">{{ all.length }}</b>
  </button>
  <Teleport to="body">
    <dialog id="material-panel" ref="dialog" aria-labelledby="material-title" @cancel.prevent="close" @click.self="close">
      <section v-if="ctx" class="material-frame">
        <header><h2 id="material-title">{{ t('refs.title') }}</h2>
          <button class="icon-btn" type="button" :aria-label="t('common.close')" @click="close"><ToolIcon :icon="X" /></button>
        </header>
        <div class="material-tabs" role="tablist" :aria-label="t('refs.title')" @keydown="tabKey">
          <button v-for="type in (['image','video'] as const)" :key="type" type="button" role="tab"
                  :id="'material-'+type" :disabled="!!pending" aria-controls="material-items" :aria-selected="kind===type"
                  :tabindex="kind===type?0:-1" @click="changeKind(type)">
            <ToolIcon :icon="type==='image'?Picture:Film"/>{{ t('refs.'+type) }} <b>{{ of(type).length }}/{{ limit(type) }}</b>
          </button>
        </div>
        <div id="material-items" role="tabpanel" :aria-labelledby="'material-'+kind" class="material-content">
          <template v-if="ctx.limits">
            <p>{{ t(kind==='image'?'refs.imageLimit':'refs.videoLimit') }}</p>
            <div class="material-input">
              <label><ToolIcon :icon="Link2" />
                <input ref="input" v-model="link" type="url" inputmode="url" maxlength="4096" autocomplete="off"
                       spellcheck="false" :disabled="full" :placeholder="t('refs.link')" :aria-label="t('refs.link')"
                       @input="feedback=''" @keydown.enter.prevent="addLink">
              </label>
              <button type="button" class="action-btn" :disabled="full||!link.trim()" @click="addLink">
                <ToolIcon :icon="Plus" />{{ t('refs.add') }}
              </button>
            </div>
            <input ref="filePicker" type="file" hidden multiple :accept="kind==='image'?'image/png,image/jpeg':'video/mp4'" @change="uploadFiles">
            <button v-if="ctx.upload" type="button" class="material-upload" :disabled="full" @click="filePicker?.click()">
              <ToolIcon :icon="Upload" />{{ t('refs.local') }}
            </button>
            <small v-else>{{ t('errors.videoMaterialUpload') }}</small>
          </template>
          <div v-if="pending" class="material-progress" role="status">
            <progress/>{{ pending }}<button type="button" class="text-link" @click="cancel()">{{ t('common.cancel') }}</button>
          </div>
          <div v-if="ctx.draft.previousMaterials || ctx.draft.materialFailed || feedback || issue || ctx.quoteError"
               class="material-feedback" role="status">
            {{ feedback || (issue?t(issue):ctx.quoteError) }}
            <button v-if="ctx.draft.previousMaterials" type="button" class="text-link" :disabled="locked" @click="clearHistory">{{ t('refs.useText') }}</button>
            <button v-if="ctx.draft.materialFailed" type="button" class="text-link" :disabled="locked" @click="dismissFailure">{{ t('refs.keep') }}</button>
          </div>
          <ol v-if="items.length">
            <li v-for="(item,i) in items" :key="item.uploadId || item.url">
              <span>{{ materialTag(kind,i+1) }}</span>
              <div><b>{{ nameOf(item) }}</b><small v-if="expired(item)">{{ t('refs.expired') }}</small></div>
              <button class="text-link" type="button" :disabled="locked||expired(item)" @click="insert(i)">{{ t('refs.insert') }}</button>
              <button class="icon-btn" type="button" :disabled="locked" :aria-label="t('refs.remove',{p0:materialTag(kind,i+1)})"
                      @click="remove(item,i)"><ToolIcon :icon="X" /></button>
            </li>
          </ol>
          <div v-else class="material-empty">{{ t(kind==='image'?'refs.emptyImages':'refs.emptyVideos') }}</div>
        </div>
        <footer>
          <small>{{ t('refs.disclosure') }}</small>
          <button class="action-btn primary" type="button" @click="close">{{ t('refs.done') }}</button>
        </footer>
      </section>
    </dialog>
  </Teleport>
</template>

<style scoped>
.refs-trigger { order: 1; }
.refs-trigger::after { display: none; }
.refs-trigger :deep(svg), #material-panel :deep(svg) { width: 16px; height: 16px; flex: none; }
.refs-trigger b { color: var(--accent, var(--primary)); }
#material-panel {
  --accent: color-mix(in srgb,var(--primary) 76%,var(--text));
  width: min(550px, 100% - 32px); max-width: none; max-height: none; padding: 0; margin: auto;
  border:1px solid var(--border); border-radius: 16px; background: var(--surface); color: var(--text);
  box-shadow: 0 24px 84px #0003; overflow: hidden;
}
#material-panel::backdrop { background: #090d1299; }
.material-frame { display: flex; flex-direction: column; max-height: min(760px,90dvh); }
header, footer, .material-input, .material-progress {display: flex; align-items: center; gap: 10px; justify-content: space-between;}
header {padding: 16px 20px 12px;}
h2 {margin:0; font-size:18px;}
.material-tabs { display: grid; grid-template-columns:1fr 1fr; padding:4px; margin:0 20px; background: var(--bg); border-radius:11px;}
.material-tabs button, .material-upload {
  border:0; display:flex; gap:8px; align-items:center; justify-content:center;
  font-weight:550; min-height:40px; background:transparent; border-radius:8px; color:var(--muted); cursor:pointer;
}
.material-tabs button[aria-selected=true] {background:var(--surface);color:var(--accent);box-shadow:0 1px 5px #0001;}
.material-tabs b {font-size:12px;font-weight:500;}
.material-content {padding:16px 20px 20px; overflow:auto; overscroll-behavior:contain;}
.material-content p, small {font-size:13px;margin:0 0 10px;line-height:1.6;color:var(--muted);overflow-wrap:anywhere;}

.material-input label {display:flex;align-items:center;gap:8px;flex:1;min-width:0;padding:0 10px;border:1px solid var(--border);border-radius:9px;color:var(--muted);}
.material-input label:focus-within {outline:2px solid var(--primary);}
.material-input input {font-size:15px;width:100%;min-width:0;min-height:40px;color:var(--text);background:transparent;border:0;outline:0;}
.material-input + input + small {display:block;margin:10px 0 0;}
.material-upload {margin-top:10px;background:var(--primary-soft);color:var(--accent);width:100%;}
.material-feedback,.material-progress {margin-top:10px;color:var(--warning);font-size:13px;line-height:1.6;}
.material-progress {color:var(--muted);}
.material-progress progress {min-width:32px;width:28%;accent-color:var(--primary);}
.material-feedback button {margin-inline-start:6px;}
.material-empty {margin-top:18px;border:1px dashed var(--border);border-radius:10px;color:var(--muted);padding:25px 10px;text-align:center;font-size:13px;}
ol {padding:0;list-style:none;margin:14px 0 0;}
li {display:flex;align-items:center;gap:10px;min-height:48px;border-bottom:1px solid var(--border);font-size:13px;}
li div {min-width:0;flex:1;}
li b {display:block;overflow:hidden;white-space:nowrap;text-overflow:ellipsis;font-weight:500;}
li span {color:var(--accent);font-weight:600;}
li small {margin:0;color:var(--danger);}
li .text-link {font-size:13px;min-height:40px;}
li .icon-btn {flex:none;}
footer {padding:14px 20px;border-top:1px solid var(--border);gap:20px;}
footer small {font-size:12px;margin:0;}
footer button,.material-input button {min-height:42px;flex-shrink:0;}
button:disabled {cursor:not-allowed;opacity:.55;}
@container composer (max-width: 550px) {
  #parameterBar button.refs-trigger:not([hidden]) {display:inline-flex; padding:0 10px;}
  .refs-trigger strong {display:none;}
}
@media(max-width:520px) {
  #material-panel {width:100%;margin:auto auto 0;border-radius:18px 18px 0 0;}
  .material-frame {max-height:94dvh;}
  header,footer,.material-content {padding-inline:16px;}
  .material-tabs {margin:0 16px;}
  .material-tabs button {gap:5px;font-size:13px;min-height:44px;}
  .material-input input {font-size:16px;}
  .material-input button,footer button {padding:6px 12px;}
  li {gap:6px;}
  footer {padding-bottom:calc(12px + env(safe-area-inset-bottom));gap:12px;}
}
</style>
