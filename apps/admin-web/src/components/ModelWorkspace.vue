<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue';
import { Images, Clapperboard, Library, History, Sparkles, Plus, Upload, Download, FilePenLine, Search, AlertCircle, ArrowRight } from 'lucide-vue-next';
import type { createAdminApi } from '../admin-api';
import { draftFrom, modeName, timeText, unitNames, type Change, type Draft, type Media, type Preset, type Publication, type PublicationAudit, type PublicationChange, type PublicationDirectory, type PublicationReceipt, type Rights, type Saved, type Summary } from '../model-drafts';
import AiTagModelSettings from './AiTagModelSettings.vue';
import PresetLibrary from './PresetLibrary.vue';
import ModelDraftDrawer from './ModelDraftDrawer.vue';
import ModelTransferDialog from './ModelTransferDialog.vue';
import ModelPager from './ModelPager.vue';
import PublicationAction from './PublicationAction.vue';

const props = defineProps<{api:ReturnType<typeof createAdminApi>;rights:Rights;loading:boolean;startTags:boolean}>();
const emit = defineEmits<{refresh:[];create:[revision:number];message:[text:string];editLegacy:[modelId:string,revision:number,version:number]} >();
const tabs = [
  {id:'image',name:'图片模型',icon:Images},{id:'video',name:'视频模型',icon:Clapperboard},
  {id:'tags',name:'AI 标签分析',icon:Sparkles},{id:'history',name:'变更记录',icon:History},
] as const;
type Tab = typeof tabs[number]['id'];
const tab = ref<Tab>(props.startTags ? 'tags':'image');
const media = computed<Media>(()=>tab.value==='video'?'video':'image');
const presets = ref<Preset[]>([]);
const items = ref<Summary[]>([]);
const entries = ref<Change[]>([]);
const catalogError = ref(false);
const library = ref(false);
const active = ref<Draft>();
const startPreview=ref(false);
const reviewOnOpen=ref(false);
const publicationDirectory=ref<PublicationDirectory>();
const publicationAudits=ref<PublicationAudit[]>([]);
const releaseBusy=ref(false);
const releaseError=ref(false);
const historyError=ref(false);
const transfer=ref<'export'|'import'>();
const liveAction=ref<{entry:Publication;action:Exclude<PublicationChange['action'],'publish'>;directory:PublicationDirectory}>();
const releasedModelIds=computed(()=>publicationDirectory.value?.items.map(e=>e.modelId)||[]);
const activeRelease=computed(()=>publicationDirectory.value?.items.find(e=>e.draftId&&e.draftId===active.value?.id));
const defaultName=computed(()=>publicationDirectory.value?.items.find(e=>e.id===publicationDirectory.value?.defaultId)?.name);
const publicationLabels:Record<string,string>={import_disabled:'导入（停用）',import_enabled:'导入（启用）',publish:'发布',enable:'启用',disable:'停用',default:'设为默认',revoke:'撤销节点',archive:'删除'};
const auditPage=ref(1);
const historyMedia=ref<Media>('image');
function videoModes(entry:Publication) {
  const names:Record<string,string>={text:'文字',single:'单图',first:'首帧'};
  if (entry.materials) return `文字 · 最多 ${entry.materials.maxImages} 图 / ${entry.materials.maxVideos} 视频`;
  return entry.modes.map(m=>names[m]||m).join(' · ');
}
const auditSize=ref(10);
const livePaging=ref({image:{page:1,size:10},video:{page:1,size:10}});
const livePage=computed(()=>livePaging.value[media.value]);
const displayedEntries=computed(()=>{
  const {page,size}=livePage.value;
  return publicationDirectory.value?.items.slice((page-1)*size,page*size) || [];
});
let directoryRequest=0, historyRequest=0;
async function readPublications() {
  const request=++directoryRequest;
  releaseBusy.value=true;
  releaseError.value=false;
  try {
    const next=await props.api.modelPublications(media.value);
    if(!next || !Array.isArray(next.items) || !Number.isSafeInteger(next.revision)) throw Error('目录响应不完整');
    if(request===directoryRequest) {
      publicationDirectory.value=next;
      const pager=livePage.value;
      pager.page=Math.min(pager.page,Math.max(1,Math.ceil(next.items.length/pager.size)));
    }
  } catch { if(request===directoryRequest) releaseError.value=true; }
  finally { if(request===directoryRequest) releaseBusy.value=false; }
}
async function readPublicationHistory() {
  const request=++historyRequest;
  publicationAudits.value=[]; auditPage.value=1;
  historyError.value=false;
  try {
    const history=await props.api.publicationHistory(historyMedia.value);
    if(request===historyRequest) publicationAudits.value=history;
  } catch { if(request===historyRequest) historyError.value=true; }
}
function chooseAction(entry:Publication, action:Exclude<PublicationChange['action'],'publish'>) {
  if(!publicationDirectory.value || releaseBusy.value || releaseError.value) return;
  returnTo=document.activeElement as HTMLElement;
  liveAction.value={entry,action,directory:publicationDirectory.value};
}
function dismissAction() {
  liveAction.value=undefined;
  nextTick(()=>{ if(returnTo?.isConnected) returnTo.focus(); else document.getElementById('model-'+media.value)?.focus(); });
}
function actionSaved(receipt:PublicationReceipt) {
  const action=liveAction.value?.action;
  dismissAction();
  syncAfterChange();
  emit('message',(action?publicationLabels[action]:'操作')+'完成。'+((action==='disable'||action==='archive')&&receipt.inFlight?'已有 '+receipt.inFlight+' 笔任务继续按原版本处理。':''));
}
function syncAfterChange() { emit('refresh'); void readPublications(); void fetchRows(); }
function published(receipt:PublicationReceipt) {
  active.value=undefined;
  library.value=false;
  syncAfterChange();
  void catalog();
  emit('message','V'+receipt.version+' 已发布，用户端可以选择。');
  nextTick(()=>document.getElementById('model-'+media.value)?.focus());
}
const opening = ref('');
const error = ref('');
const busy = ref(false);
const newList=()=>({page:1,size:10,query:'',status:'all'});
const draftLists=ref({image:newList(),video:newList(),history:newList()});
const list=computed(()=>draftLists.value[tab.value==='history'?'history':media.value]);
const total = ref(0);
const pages = computed(()=>Math.max(1,Math.ceil(total.value/list.value.size)));
const catalogBusy=ref(false);
const catalogCount = computed(()=>presets.value.filter(p=>p.media===media.value).length);
const tagKey = ref(0);
const current = computed(()=>tab.value==='image'||tab.value==='video');
const options = computed(()=>[
  {value:'all',label:'全部草稿'},{value:'incomplete',label:'待配置'},
  ...(props.rights.prices?[{value:'unpriced',label:'待定价'},{value:'valid',label:'配置与价格完整'}]:[]),
]);
let cursor = 0;
let timer:ReturnType<typeof setTimeout>;
let catalogVersion = 0;
async function catalog() {
  const index = ++catalogVersion;
  catalogBusy.value=true;
  catalogError.value = false;
  try {
    const result = await props.api.modelPresets();
    if (index===catalogVersion) presets.value=result;
  } catch { if (index===catalogVersion) catalogError.value=true; }
  finally { if (index===catalogVersion) catalogBusy.value=false; }
}
async function fetchRows():Promise<void> {
  clearTimeout(timer);
  const index=++cursor;
  busy.value=true;
  error.value='';
  try {
    if (tab.value==='tags') return;
    if (tab.value==='history') {
      void readPublicationHistory();
      const result=await props.api.draftHistory(list.value.page,list.value.size);
      if (cursor!==index) return;
      entries.value=result.items;
      total.value=result.total;
    } else {
      const result=await props.api.drafts(media.value,list.value.query.trim(),list.value.status,list.value.page,list.value.size);
      if (cursor!==index) return;
      items.value=result.items;
      total.value=result.total;
    }
    if(list.value.page>pages.value) { list.value.page=pages.value; return fetchRows(); }
  } catch { if (index===cursor) error.value='读取失败，请重试。'; }
  finally { if (cursor===index) busy.value=false; }
}
function refresh() {
  emit('refresh');
  tagKey.value++;
  catalog();
  if(current.value) void readPublications();
  fetchRows();
}
function switchTab(id:Tab) {
  if (tab.value===id) return;
  tab.value=id;
  directoryRequest++;
  publicationDirectory.value=undefined;
  if(current.value) void readPublications();
  total.value=0;
  items.value=[];
  fetchRows();
}
function keyboard(e:KeyboardEvent, index:number) {
  const dir = {ArrowLeft:-1,ArrowRight:1,Home:-index,End:tabs.length-index-1}[e.key];
  if (dir===undefined) return;
  e.preventDefault();
  const next=tabs[(index+dir+tabs.length)%tabs.length].id;
  switchTab(next);
  document.getElementById('model-'+next)?.focus();
}
function filter() {
  cursor++;
  clearTimeout(timer);
  list.value.page=1;
  busy.value=true;
  timer=setTimeout(fetchRows,240);
}
function go(n:number) { list.value.page=n; fetchRows(); }
function choose(preset:Preset) {
  returnTo=document.activeElement as HTMLElement;
  startPreview.value=false;
  reviewOnOpen.value=false;
  active.value=draftFrom(preset,props.rights.prices);
}
let returnTo:HTMLElement|null=null;
function dismissDraft() {
  active.value=undefined;
  nextTick(()=>returnTo?.focus());
}
async function edit(id:string, preview=false, review=false) {
  if(!active.value) returnTo=document.activeElement as HTMLElement;
  opening.value=id;
  try { const draft=await props.api.draft(id); startPreview.value=preview; reviewOnOpen.value=review; active.value=draft; }
  catch { emit('message','读取草稿失败，请刷新后重试。'); }
  finally { opening.value=''; }
}
function saved(result:Saved) {
  active.value=undefined;
  library.value=false;
  list.value.query='';
  list.value.status='all';
  list.value.page=1;
  catalog();
  if(current.value) void readPublications();
  fetchRows();
  emit('message','草稿 V'+result.version+' 已保存，用户端暂不可见。');
  nextTick(()=>document.getElementById('browse-presets')?.focus());
}
function release(item:Summary) { return publicationDirectory.value?.items.find(p=>p.draftId===item.id); }
function pending(item:Summary) { return Boolean(release(item)?.pendingChanges); }
function mayReview(item:Summary) {
  return (!release(item)||pending(item)) && item.publishable && props.rights.edit && !item.adjustments?.length && !item.missing.length && !item.missingPrices && item.priceConfirmed!==false;
}
function modeNames(item:Summary) {
  if (item.modeLabels?.length) return item.modeLabels.join('、');
  const preset=presets.value.find(p=>p.code===item.presetCode&&p.version===item.presetVersion);
  return item.modes.map(id=>preset?modeName(preset,id):id).filter(Boolean).join('、') || item.modes.length+' 种模式';
}
onMounted(()=>{ catalog(); fetchRows(); if(current.value) void readPublications(); });
onUnmounted(()=>{ clearTimeout(timer); cursor++; catalogVersion++; directoryRequest++; historyRequest++; });
watch(()=>props.startTags,value=>{ if(value) switchTab('tags'); });
watch(()=>props.loading,(isLoading,was)=>{ if(was && !isLoading && current.value) void readPublications(); });
</script>

<template>
  <div class="model-area">
    <div class="md-top">
      <div class="md-tabs" role="tablist" aria-label="模型配置分区">
        <button v-for="(t,i) in tabs" :key="t.id" :id="'model-'+t.id" role="tab" :aria-selected="tab===t.id"
                :tabindex="tab===t.id?0:-1" aria-controls="model-body" @click="switchTab(t.id)" @keydown="keyboard($event,i)">
          <component :is="t.icon" aria-hidden="true"/>{{t.name}}
        </button>
      </div>
      <div class="md-line">
        <template v-if="rights.transfer">
          <button class="btn" :disabled="loading" @click="transfer='import'"><Upload/>导入</button>
          <button class="btn" :disabled="loading" @click="transfer='export'"><Download/>导出</button>
        </template>
        <button v-if="current" id="browse-presets" class="btn primary" @click="library=true">
          <Library/>预设库<span v-if="catalogCount" class="md-counter">{{ catalogCount }}</span>
        </button>
      </div>
    </div>
    <div role="tabpanel" id="model-body" :aria-labelledby="'model-'+tab">
      <p v-if="!rights.transfer && rights.revoke && rights.edit && rights.priceEdit" class="md-note md-warning" role="status">
        <AlertCircle :size="16" aria-hidden="true"/>
        <span>当前登录没有模型导入、导出权限。如果你是升级前登录的超级管理员，请退出后重新登录。</span>
      </p>
      <AiTagModelSettings v-if="tab==='tags'" :key="tagKey" :api="api" :can-write="rights.edit"/>
      <template v-else>
        <section v-if="current" class="panel md-live" :aria-busy="releaseBusy">
          <div class="md-head"><div><h2>已发布{{media==='video'?'视频':'图片'}}模型 <small v-if="publicationDirectory">{{publicationDirectory.items.length}}</small></h2>
            <p v-if="media==='video'">首款启用时设为视频默认。每次制作一段。隐私与灵感发布规则同图片，共用人工审核开关，关闭时保存校验成功即扣点。</p>
            <p v-else>启用后用户可选。默认模型用于新会话，已受理任务使用原发布版本。</p></div>
            <button v-if="rights.edit&&media==='image'" class="btn" :disabled="releaseBusy||releaseError||!publicationDirectory" @click="publicationDirectory&&emit('create',publicationDirectory.revision)"><Plus/>新增 GPT 兼容配置</button>
          </div>
          <div v-if="releaseError" class="md-empty" role="alert">发布目录读取失败。<button class="btn" @click="readPublications">重试</button></div>
          <div v-else-if="!publicationDirectory" class="md-empty" role="status">正在读取发布目录…</div>
          <template v-else>
            <p v-if="publicationDirectory.mediaReady===false" class="md-note md-warning" role="status">暂无就绪的视频工作节点。请检查媒体工具和临时空间，恢复后刷新。视频已暂停接单。</p>
            <div v-if="!publicationDirectory.items.length" class="md-empty"><span class="md-icon"><Clapperboard v-if="media==='video'"/><Images v-else/></span><div><strong>暂无已发布模型</strong>
              <p v-if="media==='video'">从预设库选择可配置启用的视频模型，填写兼容地址、密钥和本站价格。</p>
              <p v-else>从预设库选择可配置发布的模型，或沿用 GPT 兼容配置。</p></div></div>
            <article v-for="entry in displayedEntries" :key="entry.id" class="md-release-row">
              <div><div class="md-flags"><strong>{{entry.name}}</strong><span v-if="publicationDirectory.defaultId===entry.id" class="md-chip md-default-chip">默认</span></div>
                <p>版本 V{{entry.version}}<template v-if="entry.draftVersion"> · 草稿 V{{entry.draftVersion}}</template></p></div>
              <div><span v-if="media==='video'">{{videoModes(entry)}}</span><span v-else>{{entry.modes.includes('text')?'文生图':''}}{{entry.modes.includes('text')&&entry.reference?' · ':''}}{{entry.reference?'参考图最多 '+entry.maxReferences+' 张':''}}</span><p>{{entry.resolutions.join(' / ')}} · {{entry.backup?'主＋备':'仅主节点'}}</p></div>
              <div><span>{{entry.priceSource==='system'?'系统资费':'独立定价'}}</span><p v-if="rights.prices&&entry.minimum!=null">{{entry.minimum}} 点/{{media==='video'?'段':'张'}}起</p></div>
              <div class="md-flags"><span class="status" :class="entry.enabled&&entry.available?'ok':'wait'">{{entry.enabled?(entry.available?'已启用':'当前不可接单'):'已停用'}}</span>
                <span v-if="entry.pendingChanges" class="md-chip">待发布修改</span></div>
              <div class="md-row-actions">
                <button v-if="entry.draftId" class="link" :disabled="!!opening" @click="edit(entry.draftId,entry.draftHead!==entry.draftVersion)">{{opening===entry.draftId?'读取中…':entry.draftHead!==entry.draftVersion?'预览修改':rights.edit?'编辑草稿':'查看草稿'}}</button>
                <button v-else-if="rights.edit" class="link" :disabled="releaseBusy||loading" @click="emit('editLegacy',entry.modelId,publicationDirectory.revision,entry.version)">{{entry.pendingChanges?'查看修改':'编辑配置'}}</button>
                <template v-if="rights.edit">
                  <button v-if="entry.enabled&&publicationDirectory.defaultId!==entry.id" class="link" :disabled="releaseBusy" @click="chooseAction(entry,'default')">设为默认</button>
                  <button v-if="entry.enabled" class="link danger-text" :disabled="releaseBusy" @click="chooseAction(entry,'disable')">停用</button>
                  <button v-else class="link" :disabled="releaseBusy" @click="chooseAction(entry,'enable')">重新启用</button>
                  <button v-if="rights.revoke" class="link danger-text" :disabled="releaseBusy" @click="chooseAction(entry,'revoke')">撤销节点</button>
                  <button class="link danger-text" :disabled="releaseBusy" @click="publicationDirectory.defaultId===entry.id ? emit('message','请先切换默认模型。仅剩一款时可先停用。') : chooseAction(entry,'archive')">删除</button>
                </template>
                <span v-else-if="!entry.draftId" class="md-sub">只读</span>
              </div>
            </article>
            <ModelPager label="已发布模型" v-bind="livePage" :total="publicationDirectory.items.length" :busy="releaseBusy"
              @go="livePage.page=$event" @resize="livePage.size=$event;livePage.page=1"/>
            <slot v-if="media==='image'" name="legacy" :released-model-ids="releasedModelIds" :revision="publicationDirectory.revision"/>
          </template>
        </section>

        <section class="panel md-list" :aria-busy="busy">
          <div class="md-head">
            <div v-if="current"><h2>{{media==='image'?'图片':'视频'}}模型草稿 <small>{{total}}</small></h2>
              <p>{{media==='image'?'按张计价。':'可按秒或按段计价。'}}修改后先保存草稿，再预览并发布。用户端使用已启用的发布版本。</p>
              <p v-if="items.some(item=>!item.publishable)">标有“待接入”的草稿仅可保存和试算，用户暂不可选。</p>
            </div>
            <div v-else><h2>草稿变更记录</h2><p>按保存时间排列，时间均为北京时间。</p></div>
            <div v-if="current" class="md-line md-tools">
              <label class="md-search"><Search/><input v-model="list.query" class="input" type="search" aria-label="搜索草稿"
                maxlength="128" placeholder="名称、编号或型号" @input="filter"></label>
              <select v-model="list.status" class="select" aria-label="草稿状态" @change="filter">
                <option v-for="s in options" :key="s.value" :value="s.value">{{s.label}}</option>
              </select>
            </div>
          </div>
          <div v-if="current&&catalogError" class="md-note md-warning" role="alert"><AlertCircle/>预设库暂时无法加载。<button class="link" @click="catalog">重试</button></div>
          <div v-if="busy" class="md-empty" role="status">正在读取…</div>
          <div v-else-if="error" class="md-empty" role="alert">{{error}}<button class="btn" @click="fetchRows">重新加载</button></div>
          <div v-else-if="!total" class="md-empty">
            <template v-if="!current">还没有草稿变更记录</template>
            <template v-else-if="list.query || list.status!=='all'">没有匹配的草稿<button class="link" @click="list.query='';list.status='all';go(1)">清空筛选</button></template>
            <template v-else>
              <span class="md-icon"><FilePenLine/></span>
              <div><strong>暂无{{media==='image'?'图片':'视频'}}草稿</strong>
                <p>{{rights.edit?'从预设中带入参数，填写节点和本站单价。':'可浏览预设和已保存的草稿。'}}</p>
              </div>
              <button class="link" @click="library=true">浏览预设<ArrowRight/></button>
            </template>
          </div>
          <template v-else-if="current">
            <article v-for="item in items" :key="item.id" class="md-saved">
              <div><strong>{{item.name}}</strong><p>{{item.presetCode}} V{{item.presetVersion}} · 草稿 V{{item.version}} · {{modeNames(item)}}</p></div>
              <div><span>{{item.keys.primary?'主节点已配':'主节点待配'}}{{item.backup?(item.keys.backup?' · 备用已配':' · 备用待配'):''}}</span>
                <p>{{item.modelId||'型号待确认'}}</p>
              </div>
              <div v-if="rights.prices">
                <b v-if="item.startingPoints && item.startingUnit">{{item.startingPoints}} 点/{{unitNames[item.startingUnit]}}起</b>
                <span v-else>{{item.startingPoints?'分规格计价':'待定价'}}</span>
                <p>{{item.priceCount}} 个规格{{item.missingPrices?' · 缺 '+item.missingPrices+' 项':''}}</p>
              </div>
              <div v-else class="muted">价格受限</div>
              <div class="md-flags">
                <span v-if="!item.publishable" class="md-chip">待接入 · 仅可试算</span>
                <span v-else-if="item.adjustments?.length" class="status wait" :title="item.adjustments.join('；')">需调整规格</span>
                <template v-else>
                  <span class="md-chip md-supported">{{pending(item)?'待发布修改':release(item)?'已发布':'支持发布'}}</span>
                  <span v-if="item.missing.length" class="status wait" :title="item.missing.join('、')">待配置</span>
                  <span v-else-if="item.missingPrices" class="status wait">待定价</span>
                  <span v-else-if="item.priceConfirmed===false" class="status wait">待确认价格</span>
                  <span v-else-if="item.priceConfirmed" class="md-sub">价格已确认</span>
                </template>
              </div>
              <div class="md-draft-actions">
                <button v-if="mayReview(item)" class="btn primary" :disabled="!!opening || releaseBusy || releaseError" @click="edit(item.id,false,true)">
                  {{pending(item)?'预览并发布':'预览并启用'}}
                </button>
                <button class="link" :disabled="!!opening" @click="edit(item.id)">
                  {{opening===item.id?'读取中…':rights.edit?(item.adjustments?.length?'查看差异':'编辑草稿'):rights.priceEdit?'配置价格':'查看草稿'}}
                </button>
              </div>
            </article>
          </template>
          <template v-else>
            <article v-for="e in entries" :key="e.id+'-'+e.version" class="md-log">
              <div><strong>{{e.name}}</strong><p>{{e.presetCode}} · {{e.version===1?'初次创建':'V'+(e.version-1)+' → V'+e.version}}</p></div>
              <span>{{e.changes.join('、')||'保存配置'}}</span>
              <div>{{e.actor}}<p>{{timeText(e.createdAt)}}</p></div>
            </article>
          </template>
          <ModelPager v-if="!error" :label="tab==='history'?'草稿变更':'模型草稿'" :page="list.page" :size="list.size" :total="total" :busy="busy"
            @go="go" @resize="list.size=$event;go(1)"/>
        </section>
        <section v-if="tab==='history'" class="panel md-list">
          <div class="md-head"><div><h2>发布记录</h2><p>最近 100 项发布和启停操作，时间均为北京时间。</p></div>
            <select v-model="historyMedia" class="select" aria-label="发布记录类型" @change="readPublicationHistory">
              <option value="image">图片模型</option><option value="video">视频模型</option>
            </select></div>
          <div v-if="historyError" class="md-empty" role="alert">发布记录读取失败。<button class="btn" @click="readPublicationHistory">重试</button></div>
          <div v-else-if="!publicationAudits.length" class="md-empty">暂无发布操作</div>
          <article v-for="(item,index) in publicationAudits.slice((auditPage-1)*auditSize,auditPage*auditSize)" :key="item.publication_id+item.created_at+index" class="md-log">
            <div><strong>{{item.display_name}}</strong><p>{{item.previous_version&&item.previous_version!==item.version?'V'+item.previous_version+' → ':''}}V{{item.version}}</p></div>
            <span>{{publicationLabels[item.operation]||item.operation}}{{item.role?' · '+(item.role==='primary'?'主节点':'备用节点'):''}}{{item.before_default!==item.after_default?' · 默认模型已更新':''}}</span>
            <div>{{item.actor}}<p>{{timeText(item.created_at)}}</p></div>
          </article>
          <ModelPager label="最近发布记录" :page="auditPage" :size="auditSize" :total="publicationAudits.length"
            @go="auditPage=$event" @resize="auditSize=$event;auditPage=1"/>
        </section>
        <slot v-if="tab==='history'" name="history"/>
      </template>
    </div>
    <PresetLibrary v-if="library" :api="api" :loading="catalogBusy" :presets="presets" :media="media" :failed="catalogError" :editable="rights.edit"
      @close="library=false" @retry="catalog" @select="choose"/>
    <ModelDraftDrawer v-if="active" :key="(active.id||active.preset.code)+'-'+active.version"
      :draft="active" :api="api" :rights="rights" :publication="activeRelease" :default-name="defaultName" :start-preview="startPreview" :review-on-open="reviewOnOpen"
      @close="dismissDraft" @saved="saved" @published="published" @draft-updated="fetchRows" @reload="edit"/>
    <ModelTransferDialog v-if="transfer&&rights.transfer" :mode="transfer" :api="api"
      @close="transfer=undefined" @done="emit('message',$event);if(transfer==='import')refresh();transfer=undefined"/>
    <PublicationAction v-if="liveAction" :media="media" :api="api" v-bind="liveAction" @close="dismissAction" @saved="actionSaved" @stale="dismissAction();readPublications()"/>
  </div>
</template>
