<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { X, ChevronDown, ChevronRight, Eye, Save as SaveIcon, ShieldCheck, Rocket } from 'lucide-vue-next';
import { AdminApiError, type createAdminApi } from '../admin-api';
import { copy, modeName, relayImage, taskVideo, durationSummary, unitNames, videoAxes, adjustmentFor, presetSummary, exclusions, labels, describePreset, referenceLimit, newNode, operationId, publishablePreset, selectionFor, referenceMode, type Assessment, type Draft, type Publication, type PublicationChange, type PublicationReceipt, type Readiness, type Rights, type Saved, type Selection } from '../model-drafts';
import { axesFor, pricingFor, specsFor, specTitle, syncGrid, type Grid } from '../draft-pricing';
import {imageBase, imageAddressHelp} from '../model-configuration';
import DraftBatch from './DraftBatch.vue';
import DraftParameters from './DraftParameters.vue';
import DraftPrices from './DraftPrices.vue';
import DraftPreview from './DraftPreview.vue';

const props=defineProps<{api:ReturnType<typeof createAdminApi>;draft:Draft;rights:Rights;publication?:Publication;defaultName?:string;startPreview?:boolean;reviewOnOpen?:boolean}>();
const emit=defineEmits<{close:[];saved:[result:Saved];published:[result:PublicationReceipt];draftUpdated:[result:Saved];reload:[id:string]}>();
const {preset}=props.draft;
const id=ref(props.draft.id);
const version=ref(props.draft.version);
const keys=reactive(copy(props.draft.keys));
const initialPrices=ref(copy(props.draft.pricing?.rows||[]));
const canPublish=props.rights.edit && publishablePreset(preset);
const cap=preset.capability;
const videoCap=preset.videoCapability;
const referenceCount=computed(()=>referenceLimit(cfg.modes.find(m=>m.id==='reference')));
const canAdapt=computed(()=>canPublish && !locked.value && referenceCount.value>0 && referenceCount.value<(cap?.maxReferences??0));
const readiness=ref<Readiness>();
const confirmPublish=ref(false);
const makeDefault=ref(false);
const savedInline=ref(false);
let publishAttempt:PublicationChange|undefined;
const d=preset.definition;
const cfg=reactive(copy(props.draft.config));
const connectionBaseline=ref(copy(props.draft.config));
const prices=props.draft.pricing ? reactive(copy(props.draft.pricing)) : null;
const canPrice=props.rights.priceEdit && (props.rights.edit||!!id.value);
const canSave=props.rights.edit||canPrice;
const locked=computed(()=>!props.rights.edit || (!!id.value && !canPrice && (!prices || prices.rows.length>0)));
const dialog=ref<HTMLDialogElement>();
const scroll=ref<HTMLElement>();
const alertBox=ref<HTMLElement>();
const primaryKey=ref('');
const backupKey=ref('');
const advanced=ref(false);
const video=preset.media==='video';
const tabs=[['setup','基本配置'],['fields','参数与素材'],...(prices?[['price','价格表']]:[]),['preview','用户预览']];
const tab=ref('setup');
const target=ref('');
const saving=ref(false);
const checking=ref(false);
const error=ref('');
const conflict=ref(false);
const result=ref<Assessment>();
const selection=ref<Selection>(selectionFor(cfg));
const grid=reactive<Grid>({});
const axes=computed(()=>axesFor(cfg,video));
const specs=computed(()=>prices ? specsFor(cfg,prices.dimensions) : []);
const excluded=exclusions(preset);
const adjusted=ref(false);
// Only saved, incompatible drafts need the migration step. Never freeze an in-progress numeric edit.
const original=ref(props.draft.id ? adjustmentFor(cfg,preset) : null);
const adjustments=computed(()=>adjusted.value?null:original.value);
const replacements=reactive<Record<string,string>>({});
const readyToAdjust=computed(()=>Object.entries(adjustments.value?.choose??{})
  .every(([key,values])=>values.includes(replacements[key])));
const proposal=computed(()=>{
  const next=adjustments.value;
  if (!next) return null;
  const fields=copy(next.fields);
  for(const [key,values] of Object.entries(next.choose)) {
    if (values.includes(replacements[key])) fields[key].push(replacements[key]);
  }
  const candidate={...cfg,fields,modes:next.modes};
  const dimensions=videoCap ? axesFor(candidate,true).filter(d=>videoAxes.includes(d)||prices?.dimensions.includes(d))
    : prices?.dimensions.filter(d=>axesFor(candidate,video).includes(d))??[];
  const keep=new Set(specsFor(candidate,dimensions));
  const retained=initialPrices.value.filter(row=>keep.has(row.spec)).length;
  return {fields,modes:next.modes,dimensions,retained,gaps:keep.size-retained};
});
function adjust() {
  if(locked.value || !readyToAdjust.value || !proposal.value || !guardBatch()) return;
  const {fields,modes,dimensions}=proposal.value;
  adjusted.value=true;
  cfg.fields=fields;
  cfg.modes=modes;
  if(videoCap) {
    cfg.modelId=videoCap.model; cfg.protocol=videoCap.protocol;
    cfg.primary.maxRetries=0;
    if(cfg.backup) cfg.backup.maxRetries=0;
    selection.value=selectionFor(cfg);
  }
  if(prices) {
    prices.dimensions=dimensions;
    if(!entries.value.some(e=>e.promo!=='')) prices.promoStart=prices.promoEnd=null;
  }
  go('fields');
  nextTick(()=>scroll.value?.querySelector<HTMLElement>('.md-adjusted')?.focus());
}
const overflow=computed(()=>specs.value.length>2048);
const entries=computed(()=>overflow.value?[]:specs.value.map(key=>grid[key]));
const missing=computed(()=>entries.value.filter(e=>e.points==='').length);
const canConfirmPrices=computed(()=>canPrice && readiness.value?.approved===false
  && !missing.value && entries.value.length>0 && !dirty.value);
const removed=computed(()=>{
  const keep=new Set(specs.value);
  return (initialPrices.value).filter(e=>!keep.has(e.spec));
});
const blankUnit=video?'clip':'image';
for (const row of prices?.rows||[]) grid[row.spec]={...row,promo:row.promo??''};
watch(specs,keys=>{if(keys.length<=2048) syncGrid(grid,keys,blankUnit);},{immediate:true,flush:'sync'});
watch(axes,available=>{
  if(prices && canPrice && prices.dimensions.some(k=>!available.includes(k)))
    prices.dimensions=prices.dimensions.filter(k=>available.includes(k));
});
const batchPending=ref(false);
const batchWarning='标准单价尚未应用。请先应用到价格表，或清空输入。';
function batchChanged(value:boolean) {
  batchPending.value=value;
  if(!value && error.value===batchWarning) error.value='';
}
function guardBatch() {
  if(!batchPending.value) return true;
  error.value=batchWarning;
  scroll.value?.querySelector<HTMLInputElement>('.md-batch input[type=number]')?.focus();
  return false;
}
const signature=()=>JSON.stringify([cfg,prices?.dimensions,prices?.promoStart,prices?.promoEnd,entries.value]);
const initial=ref(signature());
const dirty=computed(()=>batchPending.value || !!primaryKey.value || !!backupKey.value || initial.value!==signature());
let requestId=operationId();
watch([signature,primaryKey,backupKey],()=>{requestId=operationId();});
watch([signature,primaryKey,backupKey,makeDefault],()=>{publishAttempt=undefined;});
watch([signature,primaryKey,backupKey],()=>{ if (!saving.value) { confirmPublish.value=false; readiness.value=undefined; } });
const normal=(url:string)=>url.trim().replace(/\/+$/,'');
const destination=(url:string)=>video?normal(url):imageBase(url);
const changedChannel=computed(()=>cfg.provider.trim()!==connectionBaseline.value.provider || cfg.protocol!==connectionBaseline.value.protocol);
const reason=(role:'primary'|'backup')=>keys[role] && (changedChannel.value ||
  destination(cfg[role]?.url||'')!==destination(connectionBaseline.value[role]?.url||''));
function paths(url:string) {
  if(videoCap && url) {
    const query=normal(url)+videoCap.queryPath;
    return ['提交 · '+normal(url)+videoCap.submitPath, '查单 · '+query,
      ...(taskVideo(preset)?['下载 · '+query+'/content']:[])];
  }
  if (!cap || !url || !cfg.protocol) return [];
  const base=imageBase(url);
  if(!base) return ['请填写有效的基础地址，勿包含接口路径、账号或查询参数。'];
  return cfg.modes.flatMap(({id})=>{
    const path=(id==='reference'?cap.paths[1]:null)??cap.paths[0];
    const prefix=cap.protocol==='gemini_images' && base==='https://sapi.nyro.lol/v1' ? base+'beta' : base;
    return [(id==='reference'?'参考图':'文生图')+' · '+prefix+path];
  });
}
watch([()=>cfg.provider,()=>cfg.protocol],()=>{primaryKey.value='';backupKey.value='';});
watch(()=>destination(cfg.primary.url),()=>{primaryKey.value='';});
watch(()=>destination(cfg.backup?.url||''),()=>{backupKey.value='';});

function updateBackup(e:Event) {
  const checkbox=e.target as HTMLInputElement;
  if (!checkbox.checked && (keys.backup || backupKey.value) && !confirm('保存后将移除本草稿的备用节点和对应密钥，是否继续？')) {
    checkbox.checked=true; return;
  }
  cfg.backup=checkbox.checked?newNode(preset):null;
  backupKey.value='';
}
function setDimensions(values:string[]) {
  if(!prices || !guardBatch()) return;
  if(entries.value.some(e=>e.points!=='') && !confirm('计价维度改变后需为新组合重新定价。切回原维度可找回本次填写的价格，是否继续？')) return;
  prices.dimensions=values;
}
function beforeLeave(e:BeforeUnloadEvent) {
  if(dirty.value) { e.preventDefault(); e.returnValue=true; }
}
function discard() { return !saving.value && (!dirty.value||confirm('还有未保存的设置，确认放弃修改？')); }
function close() { if(discard()) { dialog.value?.close(); emit('close'); } }
function reload() { if(id.value && discard()) emit('reload',id.value); }

function body() {
  const config=copy(cfg);
  for (const k of ['name','englishName','description','englishDescription','provider','modelId'] as const)
    config[k]=config[k].trim();
  config.primary.url=normal(config.primary.url);
  if(config.backup) config.backup.url=normal(config.backup.url);
  if (!video) {
    for (const node of [config.primary,config.backup]) if (node?.url && !imageBase(node.url))
      throw Error('请填写有效的图片 API 基础地址，勿包含完整接口路径、账号或查询参数。');
    if (config.backup?.url && imageBase(config.primary.url)===imageBase(config.backup.url)) throw Error('主备地址不能相同。');
  }
  if(!config.name) throw Error('请在基本配置中填写公开名称。');
  return {
    presetCode:preset.code,presetVersion:preset.version,expectedVersion:version.value,
    config:props.rights.edit||!id.value ? config:undefined,
    pricing:prices && canPrice ? pricingFor(prices,grid,specs.value):undefined,
  };
}
function fail(e:unknown) {
  error.value=e instanceof Error ? e.message:'请检查当前配置并重试。';
  conflict.value=e instanceof AdminApiError && e.status===409;
  if(tab.value!=='preview') nextTick(()=>alertBox.value?.focus());
}
function applyAvailable() {
  if (!canAdapt.value || !guardBatch()) return;
  cfg.modes=cfg.modes.map(m=>referenceMode(m,preset));
  advanced.value=false;
  error.value='';
}
async function writeDraft() {
  const payload=body();
  const response=await props.api.saveDraft(id.value,{...payload,requestId,
    primaryKey:primaryKey.value.trim()||undefined,backupKey:backupKey.value.trim()||undefined},!props.rights.edit);
  if(!response?.id || (id.value && response.id!==id.value) || response.version!==version.value+1)
    throw Error('未收到完整的保存回执。请保留当前内容，直接重试保存。');
  const primary=Boolean(primaryKey.value.trim()) || Boolean(keys.primary && !reason('primary'));
  const backup=Boolean(cfg.backup && (backupKey.value.trim() || keys.backup && !reason('backup')));
  original.value=adjustmentFor(cfg,preset);
  adjusted.value=false;
  id.value=response.id;
  version.value=response.version;
  Object.assign(keys,{primary,backup});
  if (payload.pricing) initialPrices.value=copy(payload.pricing.rows);
  if (payload.config) connectionBaseline.value=copy(payload.config);
  primaryKey.value=backupKey.value='';
  initial.value=signature();
  return response;
}
function confirmRemoved() {
  return !removed.value.length || confirm('将不再使用 '+removed.value.length+' 个原价格规格。旧版本保留，确认保存？');
}
async function save() {
  if(saving.value || !canSave || !guardBatch() || !confirmRemoved()) return;
  saving.value=true;
  error.value='';
  try {
    const response=await writeDraft();
    dialog.value?.close();
    emit('saved',response);
  } catch(e) { fail(e); }
  finally { saving.value=false; }
}
async function reviewPublication() {
  if(!canPublish || adjustments.value || saving.value || checking.value || !guardBatch() || !confirmRemoved()) return;
  cancelPreview();
  saving.value=true;
  error.value='';
  conflict.value=false;
  try {
    if (!id.value || dirty.value || (canPrice && readiness.value?.approved===false)) {
      const response=await writeDraft();
      savedInline.value=true;
      emit('draftUpdated',response);
      await nextTick();
    }
    const result=await props.api.draftReadiness(id.value!,preset.media);
    if (!result || result.draftVersion!==version.value) throw Error('草稿版本已变化，请重新加载并核对修改。');
    readiness.value=result;
    if(!result.defaultId && video) makeDefault.value=false;
    publishAttempt=undefined;
    confirmPublish.value=true;
    tab.value='preview';
    await nextTick();
    scroll.value?.scrollTo(0,0);
  } catch(e) { fail(e); }
  finally { saving.value=false; nextTick(()=>scroll.value?.querySelector<HTMLElement>('.md-release h3')?.focus()); }
}
async function publish() {
  const ready=readiness.value;
  if (saving.value || !canPublish || !id.value || !ready || video && !ready.defaultId && !makeDefault.value || dirty.value || ready.missing.length || !ready.approved) return;
  const body=publishAttempt??={requestId:operationId(),expectedRevision:ready.revision,expectedVersion:ready.version,
    draftVersion:ready.draftVersion,makeDefault:makeDefault.value,action:'publish'};
  saving.value=true;
  error.value='';
  try {
    const result=await props.api.publishDraft(id.value,body,preset.media);
    if(!result?.id || !result.enabled || result.version!==ready.version+1) throw Error('未收到发布回执，请核对后重试。');
    dialog.value?.close();
    emit('published',result);
  } catch(e) {
    fail(e);
    error.value='草稿已保存。'+(e instanceof AdminApiError && e.status===0
      ? '暂未收到发布回执，可使用原操作重新核对。' : '本次发布未完成。'+error.value);
    if (conflict.value) { confirmPublish.value=false; readiness.value=undefined; publishAttempt=undefined; }
  } finally { saving.value=false; }
}
function locateIssue(issue:string) {
  if (/上限|参考图|不支持|素材|画幅/.test(issue)) go('fields');
  else if (/定价|价格/.test(issue)) { if(!prices) return; go('price','missing'); }
  else { advanced.value=/备用|渠道|协议|型号/.test(issue); go('setup'); }
  nextTick(()=>{
    const selector=issue.includes('密钥')?'input[type=password]':issue.includes('地址')?'input[type=url]':'input:not(:disabled), select:not(:disabled)';
    scroll.value?.querySelector<HTMLElement>(advanced.value?'.md-more '+selector:selector)?.focus();
  });
}
let pending:AbortController|undefined;
let timer:ReturnType<typeof setTimeout>;
function cancelPreview() {
  pending?.abort();
  clearTimeout(timer);
  checking.value=false;
}
async function preview() {
  cancelPreview();
  const request=new AbortController();
  pending=request;
  checking.value=true;
  result.value=undefined;
  error.value='';
  try {
    const choice=copy(selection.value);
    for(const [key,count] of Object.entries(choice.inputs)) if(!count) delete choice.inputs[key];
    const data=await props.api.previewDraft({...body(),id:id.value,newPrimary:!!primaryKey.value.trim(),
      newBackup:!!backupKey.value.trim(),selection:choice},request.signal);
    if(!request.signal.aborted) result.value=data;
  } catch(e) { if(!request.signal.aborted) fail(e); }
  finally { if(!request.signal.aborted) checking.value=false; }
}
watch(selection,()=>{
  if(tab.value!=='preview') return;
  cancelPreview();
  result.value=undefined;
  checking.value=true;
  timer=setTimeout(preview,180);
},{deep:true});
function go(next:string, spec='') {
  if(!guardBatch()) return;
  cancelPreview();
  error.value='';
  target.value=spec;
  if(next!=='preview') confirmPublish.value=false;
  if(next==='preview') {
    if(tab.value!=='preview') selection.value=selectionFor(cfg);
    else preview();
  }
  tab.value=next;
  nextTick(()=>{
    const cell = next==='price' && spec ? scroll.value?.querySelector<HTMLInputElement>('.md-price-line input') : null;
    if(cell) {
      cell.scrollIntoView({block:'center'});
      if(!cell.disabled) cell.focus({preventScroll:true});
    } else scroll.value?.scrollTo(0,0);
  });
}
onMounted(async ()=>{
  dialog.value?.showModal();
  window.addEventListener('beforeunload',beforeLeave);
  if(props.reviewOnOpen && canPublish && !adjustments.value && id.value) { await reviewPublication(); return; }
  if(props.startPreview) go('preview');
  // Existing prices from before publication support need an explicit sign-off.
  if (id.value && canPrice && publishablePreset(preset)) {
    try {
      const result=await props.api.draftReadiness(id.value,preset.media);
      if (!dirty.value && result.draftVersion===version.value) readiness.value=result;
    } catch(e) { if (dialog.value?.open) fail(e); }
  }
});
onBeforeUnmount(()=>{
  cancelPreview();
  window.removeEventListener('beforeunload',beforeLeave);
  dialog.value?.close();
});
</script>

<template>
  <dialog ref="dialog" class="model-pop md-editor" :class="{'md-wide':tab==='price'}" aria-labelledby="draft-title" @cancel.prevent="close">
    <header class="md-head">
      <div><p>{{preset.code}} · 预设 V{{preset.version}}　/　{{version?'草稿 V'+version:canSave?'新建草稿':'查看预设'}}</p>
        <h2 id="draft-title">{{cfg.name||d.displayName}}</h2><p v-if="publication">{{publication.enabled?'线上':'已停用'}} V{{publication.version}} · 来源草稿 V{{publication.draftVersion}}</p>
      </div>
      <button class="md-close" aria-label="关闭草稿" :disabled="saving" @click="close"><X/></button>
    </header>
    <nav class="md-tabs" aria-label="草稿分区">
      <button v-for="[key,title] in tabs" :key="key" :aria-pressed="tab===key" :disabled="saving"
        @click="go(key)">{{title}}<small v-if="key==='price'&&missing">{{missing}}</small></button>
    </nav>
    <div class="md-scroll" ref="scroll" :inert="saving">
      <section v-if="adjustments && (tab==='setup'||tab==='fields')" class="md-section md-brief md-adjust">
        <h3>这份草稿需要调整规格</h3>
        <ul class="md-differences" v-if="adjustments.differences.length">
          <li v-for="line in adjustments.differences" :key="line">{{line}}</li>
        </ul>
        <label v-for="(values,key) in adjustments.choose" :key="key">请重新选择{{labels[key]}}
          <select class="select" v-model="replacements[key]" :disabled="locked">
            <option :value="undefined" disabled>请选择</option>
            <option v-for="v in values" :key="v" :value="v">{{v}}</option>
          </select>
        </label>
        <p v-if="prices && proposal && readyToAdjust">{{proposal.retained}} 行原价可沿用，{{initialPrices.length-proposal.retained}} 行仅保留在原版本。还需填写 {{proposal.gaps}} 行，请重新核价。</p>
        <p v-if="videoCap">将按 {{videoCap.model}} 的兼容协议提交，受理不明时不会重复发送。</p>
        <p v-if="prices?.dimensions.includes('complexity')" class="md-warning">复杂度不再参与计价，各档不会合并，请重新填写单价。</p>
        <p v-if="locked">请由有模型配置和定价权限的管理员处理。</p>
        <template v-else>
          <p>只调整当前编辑内容，保存后产生新版本。原版可追溯，未变更的节点保留原密钥。</p>
          <button type="button" class="btn" @click="adjust" :disabled="!readyToAdjust">按可发布规格调整</button>
        </template>
      </section>
      <p v-if="tab==='fields' && !adjustments && adjusted" role="status" tabindex="-1" class="md-adjusted">已调整，尚未保存。请核对参数和价格。</p>
      <template v-if="tab==='setup'">
        <div class="md-brief">
          <div class="md-split"><strong>{{preset.sourceName}}</strong><span class="md-chip" :class="{'md-supported':cap||videoCap}">{{cap||videoCap?(adjustments?'需调整规格':'可配置启用'):'待接入 · 仅可试算'}}</span></div>
          <p>{{describePreset(preset)}} · {{presetSummary(preset)}}</p>
          <p v-if="relayImage(preset)">文生图按已开放的规格制作，单图编辑由模型决定尺寸。多张依次制作，按审核通过的张数扣点。</p>
          <template v-else-if="taskVideo(preset)"><p>文字生视频，横屏或竖屏，每次 1 段。{{videoCap?.modes[0].note}}</p>
          <p v-if="videoCap?.materials">可选最多 {{videoCap.materials.maxImages}} 张参考图和 {{videoCap.materials.maxVideos}} 段参考视频，沿用所选时长价格。支持公网 HTTPS 直链；站内上传需配置公网 HTTPS 入口，支持 PNG / JPEG（10 MB）和 MP4（100 MB）。不支持独立首尾帧。</p></template>
          <p v-else-if="cap">{{cfg.fields.ratio?.length}} 种画幅 · 可选 {{cfg.fields.count?.join('、')}} 张输出。预览和启用仅校验本站配置，未调用渠道。</p>
          <p v-else-if="videoCap && preset.binding">一次制作 1 段。具体画幅、时长和素材限制见参数设置。</p>
          <p v-else-if="videoCap">一次制作 1 段。素材限 1 张 PNG / JPEG，最多 10 MB，16:9 或 9:16。仅适用于支持异步查单、同源下载及有效期回执的兼容渠道。</p>
          <p v-else class="md-warning">{{video?'此款尚未接入提交、查单和私密转存。':'本预设尚未接入生成服务。'}}可保存地址、密钥和单价并试算。接入完成前，用户端暂不可选。</p>
          <p v-if="cap?.protocol==='gemini_images'" class="md-sub">Gemini 图片 · 单张同步。参考图单张最多 10 MB，合计 14 MB。每张分别发送、按通过张数结算。请确认渠道支持该调用名。</p>
          <details v-if="excluded.length"><summary>与来源预设的差异 · {{excluded.length}} 项</summary>
            <ul class="md-differences"><li v-for="line in excluded" :key="line">{{line}}</li></ul>
          </details>
          <div v-if="!preset.binding && canAdapt && cap && !adjustments" class="md-alert md-adapt"><strong>当前最多 {{referenceCount}} 张参考图，可扩至 {{cap.maxReferences}} 张</strong>
            <p>保留原单张和合计容量限制。按参考数量计价时，新增规格需补价。发布后才生效。</p>
            <button type="button" class="btn" @click="applyAvailable">扩至 {{cap.maxReferences}} 张</button>
          </div>
          <details><summary>接入说明 · {{d.protocolLabel}}</summary>
            <p v-if="videoCap" v-for="m in videoCap.modes" :key="m.id">{{m.label}} · {{videoCap.models[m.id]}}</p>
            <p v-else-if="!cap">{{d.note}}</p><p v-else>{{cap.model}} · 仅适用于匹配该型号及参数的同步渠道。</p><p>{{preset.binding?`绑定模板 ${preset.binding.template} · 预设 V${preset.version}`:"预设依据参考页配置，未做供应商联调"}}。保存和预览不会上架或产生费用。</p>
          </details>
        </div>
        <div class="md-section">
          <div class="md-split"><h3>主节点</h3><span class="md-sub"><ShieldCheck/>密钥仅写入</span></div>
          <fieldset :disabled="!rights.edit" class="md-stack">
            <label>API 地址<input class="input" v-model="cfg.primary.url" type="url" maxlength="2048" placeholder="https://api.example.com" autocomplete="off"><small v-if="!video" class="md-sub">{{imageAddressHelp}}</small></label>
            <label>API Key
              <input class="input" type="password" autocomplete="new-password" maxlength="8192" v-model="primaryKey"
                :placeholder="keys.primary&&!reason('primary')?'已配置，留空保留':'填写主节点密钥'">
            </label>
            <p v-if="reason('primary')" class="md-warning">安全边界已改变，请重新填写主节点密钥。</p>
          </fieldset>
          <p v-if="video && !videoCap" class="md-sub">只填 API 基础地址，无需 /v1 或具体接口路径。</p>
          <p v-if="taskVideo(preset)" class="md-sub">只填 API 基础地址，不含 /v1。系统自动追加 /v1/videos，使用同一节点查单和下载。受理不明时不会重发。</p>
          <p v-else-if="videoCap" class="md-sub">填写基础地址，不含 {{videoCap.protocol==='vidu_video'?'/ent/v2':'/api/v1'}}。仅在主节点明确未受理且可重试时切换备用。</p>
          <p v-for="path in paths(cfg.primary.url)" :key="path" class="mono md-path">{{path}}</p>
          <p v-if="cap && cfg.primary.timeoutMs<cap.timeoutMs" class="md-sub">当前超时 {{cfg.primary.timeoutMs/1000}} 秒，建议 {{cap.timeoutMs/1000}} 秒。可在高级设置中调整。</p>
        </div>
        <div v-if="prices" class="md-section">
          <DraftBatch v-if="canPrice && entries.length" :entries="entries" :preset="preset" compact @pending="batchChanged"/>
          <button class="md-jump" @click="go('price')"><span>按规格定价</span><span>{{overflow?'组合过多':entries.length+' 个规格 · '+missing+' 项缺价'}} <ChevronRight/></span></button>
        </div>
        <p v-else class="md-sub">本站单价由有资费权限的管理员配置。</p>
        <div class="md-section">
          <button class="md-jump" @click="go('fields')"><span>参数与素材</span><span>{{cfg.modes.length}} 种模式 <ChevronRight/></span></button>
          <details :open="advanced||!d.protocol" @toggle="advanced=($event.target as HTMLDetailsElement).open" class="md-more">
            <summary>高级设置 · 名称、协议与备用节点<ChevronDown/></summary>
            <fieldset :disabled="!rights.edit" class="md-stack">
              <div class="md-pair">
                <label>公开名称<input v-model="cfg.name" maxlength="128" class="input" required></label>
                <label>英文名称<input v-model="cfg.englishName" maxlength="128" class="input" placeholder="可选"></label>
                <label>简短说明<input v-model="cfg.description" class="input" maxlength="240" placeholder="可选"></label>
                <label>英文说明<input v-model="cfg.englishDescription" class="input" maxlength="240" placeholder="可选"></label>
                <label>排序号<input v-model.number="cfg.sortOrder" type="number" min="0" max="9999" class="input"></label>
                <label class="md-check"><input v-model="cfg.preferred" type="checkbox">拟设为默认（仅记录意向）</label>
              </div>

              <div class="md-pair">
                <label>渠道名称<input v-model="cfg.provider" class="input" maxlength="128" placeholder="填写实际供应渠道"></label>
                <label>接入协议
                  <select v-model="cfg.protocol" class="select" :disabled="!d.protocol">
                    <option value="" :disabled="!!cap||!!videoCap">待接入</option><option v-if="d.protocol" :value="d.protocol">{{d.protocolLabel}}{{cap||videoCap?'':'（候选）'}}</option>
                  </select>
                </label>
              </div>
              <label>厂商模型名称 / ID<input v-model="cfg.modelId" class="input" :readonly="!!cap && cfg.modelId===cap.model || !!videoCap && cfg.modelId===videoCap.model" maxlength="256" placeholder="需向供应商确认"></label>
              <div class="md-pair">
                <label>主节点超时（毫秒）<input type="number" min="1000" :max="cap?.timeoutMs??300000" v-model.number="cfg.primary.timeoutMs" class="input"></label>
                <label v-if="!videoCap">最大重试次数<input type="number" min="0" max="5" v-model.number="cfg.primary.maxRetries" class="input"></label>
              </div>
              <label class="md-check"><input type="checkbox" :checked="!!cfg.backup" @change="updateBackup">配置同一协议的备用节点</label>
              <template v-if="cfg.backup">
                <label>备用 API 地址<input v-model="cfg.backup.url" type="url" maxlength="2048" class="input" placeholder="https://api.example.com" autocomplete="off"><small v-if="!video" class="md-sub">{{imageAddressHelp}}</small></label>
                <p v-for="path in paths(cfg.backup.url)" :key="path" class="mono md-path">{{path}}</p>
                <label>备用 API Key
                  <input type="password" maxlength="8192" class="input" autocomplete="new-password" v-model="backupKey"
                    :placeholder="keys.backup&&!reason('backup')?'已配置，留空保留':'填写备用节点密钥'">
                </label>
                <p v-if="reason('backup')" class="md-warning">请重新填写备用节点密钥。</p>
                <div class="md-pair">
                  <label>备用超时（毫秒）<input type="number" min="1000" :max="cap?.timeoutMs??300000" v-model.number="cfg.backup.timeoutMs" class="input"></label>
                  <label v-if="!videoCap">备用重试次数<input type="number" min="0" max="5" v-model.number="cfg.backup.maxRetries" class="input"></label>
                </div>
              </template>
            </fieldset>
          </details>
        </div>
      </template>
      <DraftParameters v-else-if="tab==='fields'" :preset="preset" :config="cfg" :original="!!adjustments" :locked="locked||!!adjustments"/>
      <DraftPrices v-else-if="tab==='price'&&prices" :preset="preset" :prices="prices" :grid="grid" :entries="entries"
        :axes="axes" :target="target" :editable="canPrice" :overflow="overflow" @dimensions="setDimensions" @pending="batchChanged"/>
      <section v-if="tab==='preview' && confirmPublish && readiness" class="md-section md-release">
        <div class="md-split"><h3 tabindex="-1">发布确认</h3><span class="md-chip">草稿 V{{readiness.draftVersion}}</span></div>
        <p v-if="videoCap">{{cfg.name}} · {{cfg.modes.map(m=>modeName(preset,m.id)).join(' / ')}}</p>
        <p v-else>{{cfg.name}} · {{cfg.modelId}} · {{referenceCount?'最多 '+referenceCount+' 张参考图':'仅文生图'}}</p>
        <p v-for="path in paths(cfg.primary.url)" :key="path" class="mono md-path">{{path}}</p>
        <template v-if="videoCap">
          <p v-for="m in cfg.modes" :key="m.id">{{modeName(preset,m.id)}} · {{videoCap.models[m.id]}} · {{durationSummary(m.fields.duration)}} · {{m.fields.ratio.join(' / ')}}</p>
          <p v-if="videoCap.materials">可选参考：图片 ≤ {{videoCap.materials.maxImages}} 张 · 视频 ≤ {{videoCap.materials.maxVideos}} 段 · 不另加价</p>
          <p>{{cfg.fields.resolution.join(' / ')}} · 1 段 · 审核通过后扣点</p>
        </template>
        <p v-else>{{cfg.fields.resolution.join(' / ')}} · {{cfg.fields.quality?.join('、')||'固定质量'}} · {{cfg.fields.format?.join('、')||cap?.fixedFormat||d.protocolLabel}}</p>
        <p v-if="rights.prices" class="md-sub">{{entries.length}} 个价格规格 · <template v-if="readiness.minimum!=null && !missing">{{readiness.minimum}} 点/{{video?'段':'张'}}起 · </template>{{readiness.approved?'价格已确认':'价格待确认'}} · 未调用渠道</p>
        <button v-if="rights.prices && missing" class="link" @click="go('price','missing')">还缺 {{missing}} 项：{{specTitle(entries.find(e=>e.points==='')!.spec,preset)}} <ChevronRight/></button>
        <p v-if="savedInline" role="status">最新内容已保存为草稿。</p>
        <p v-if="readiness.version">{{readiness.missing.length?'当前发布':'发布后版本'}} V{{readiness.version+(readiness.missing.length?0:1)}} · 发布只影响新任务。</p>
        <p v-else>启用后，用户可在{{video?'视频制作':'图片创作'}}中选择此模型。</p>
        <template v-if="readiness.missing.length">
          <p class="md-warning">还有 {{readiness.missing.length}} 项需要处理：</p>
          <ul class="md-checklist"><li v-for="issue in readiness.missing" :key="issue"><span v-if="!rights.prices && /定价|价格/.test(issue)">{{issue}}，请联系有价格权限的管理员处理。</span><button v-else class="link" @click="locateIssue(issue)">{{issue}} <ChevronRight/></button></li></ul>
        </template>
        <template v-else>
          <p>{{readiness.changes.join(' · ')||'配置未发生变化'}}</p>
          <p>{{!readiness.defaultId?'这是首个启用的模型，将成为默认。':readiness.defaultId===publication?.id?'当前默认模型保持不变。':'当前默认：'+(defaultName||'已有启用模型')+'。'}}</p>
          <label v-if="video && !readiness.defaultId" class="md-check"><input v-model="makeDefault" type="checkbox">确认设为默认视频模型（不影响图片）</label>
          <label v-if="readiness.defaultId && readiness.defaultId!==publication?.id" class="md-check"><input v-model="makeDefault" type="checkbox">同时设为默认</label>
        </template>
        <details v-if="rights.prices&&readiness.priceDifferences.length" :open="readiness.priceDifferences.length<=8" class="md-role">
          <summary>价格变更 · {{readiness.priceDifferences.length}} 项<ChevronDown/></summary>
          <div class="md-price-diff">
            <div v-for="row in readiness.priceDifferences" :key="row.spec" class="md-split"><span>{{specTitle(row.spec,preset)}}</span>
              <span>{{row.before??'—'}}{{row.beforeUnit?' 点/'+unitNames[row.beforeUnit]:''}} → {{row.after??'—'}}{{row.afterUnit?' 点/'+unitNames[row.afterUnit]:''}}<span v-if="row.beforePromo!=null||row.afterPromo!=null"> · 活动 {{row.beforePromo??'—'}} → {{row.afterPromo??'—'}}</span></span>
            </div>
          </div>
        </details>
        <p class="md-sub">发布只校验本站配置，不请求渠道、不产生生成费用。</p>
      </section>
      <DraftPreview v-if="tab==='preview' && !confirmPublish" :preset="preset" :config="cfg" :selection="selection" :result="result"
        :prices="rights.prices" :loading="checking" @mode="selection=selectionFor(cfg,$event)"
        @locate="go('price',$event)" @configure="advanced=true;go('setup')"/>
      <details v-if="removed.length" class="md-alert">
        <summary>有 {{removed.length}} 个旧规格不再适用，保存前请核对</summary>
        <p v-for="e in removed" :key="e.spec">{{specTitle(e.spec,preset)}} · 原价 {{e.points}} 点</p>
      </details>
    </div>
    <div v-if="error" class="md-failure" role="alert" ref="alertBox" tabindex="-1">
      {{error}} <button v-if="conflict&&id" class="link" @click="reload">重新加载</button>
    </div>
    <footer class="md-foot">
      <span v-if="!canSave" class="md-sub">只读</span>
      <button v-if="canSave" class="btn" :class="{primary:!canPublish}" :disabled="saving||(!dirty&&!!id&&!canConfirmPrices)" @click="save">
        <SaveIcon/>{{canConfirmPrices?'确认价格表':rights.edit?'保存草稿':'保存价格'}}
      </button>
      <button class="btn" :disabled="saving||checking" @click="confirmPublish=false;go('preview')"><Eye/>{{checking?'校验中…':'校验并预览'}}</button>
      <button v-if="canPublish && adjustments" class="btn primary" :disabled="saving || checking" @click="go('setup')">查看差异</button>
      <button v-else-if="canPublish && (!publication || dirty || publication.draftVersion!==version || savedInline)" class="btn primary"
        :disabled="saving||checking || Boolean(video && confirmPublish && readiness && !readiness.defaultId && !readiness.missing.length && !makeDefault) || Boolean(confirmPublish&&readiness?.missing.length && !(canPrice&&!readiness?.approved))" @click="confirmPublish&&!readiness?.missing.length?publish():reviewPublication()">
        <Rocket/>{{saving?'处理中…':confirmPublish&&!readiness?.missing.length?(publication?'确认发布':'确认启用'):canPrice&&confirmPublish&&!readiness?.approved?'保存并校验':publication?'预览并发布':'预览并启用'}}
      </button>
    </footer>
  </dialog>
</template>
