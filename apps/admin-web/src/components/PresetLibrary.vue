<script setup lang="ts">
import {computed, nextTick, onMounted, onBeforeUnmount, ref, watch} from 'vue';
import {X, Search, Plus, Images, Clapperboard, Trash2, RotateCcw} from 'lucide-vue-next';
import {AdminApiError, type createAdminApi} from '../admin-api';
import {saleModes,describePreset,operationId,presetSummary,publishablePreset,
  type Preset,type PresetOperation,type PresetParameters,type Media} from '../model-drafts';
import PresetEditor from './PresetEditor.vue';

const props=defineProps<{api:ReturnType<typeof createAdminApi>;presets:Preset[];media:Media;loading:boolean;failed:boolean;editable:boolean}>();
const emit=defineEmits<{close:[];retry:[];select:[p:Preset]}>();
const dialog=ref<HTMLDialogElement>();
const list=ref<HTMLElement>();
const editor=ref<InstanceType<typeof PresetEditor>>();
const search=ref<HTMLInputElement>();
const templates=ref<Preset[]>([]);
const deleted=ref<Preset[]>([]);
const archived=ref(false);
const query=ref('');
const state=ref('');
const mode=ref('');
const page=ref(1);
const size=5;
const busy=ref(false);
const saving=ref(false);
const error=ref('');
const conflict=ref(false);
const notice=ref('');
const action=ref<''|'create'|'copy'|'version'|'archive'|'restore'>('');
const editing=computed(()=>['create','copy','version'].includes(action.value));
const target=ref<Preset>();
const retryLoad=ref(false);
let returnTo:HTMLElement|null=null;
let attempt:{body:PresetOperation;signature:string}|undefined;
const all=computed(()=>(archived.value?deleted.value:props.presets).filter(p=>p.media===props.media)
  .sort((a,b)=>Number(publishablePreset(b))-Number(publishablePreset(a))));
const modes=computed(()=>[...new Set(all.value.flatMap(p=>saleModes(p).map(m=>m.label)))]);
const stateLabel=(p:Preset)=>publishablePreset(p)?'可配置启用':'仅试算';
const states=computed(()=>[...new Set(all.value.map(stateLabel))]);
const filtered=computed(()=>all.value.filter(p=>{
  const d=p.definition;
  return [p.code,p.sourceName,p.binding?.provider,d.candidate,d.protocolLabel,describePreset(p),presetSummary(p)]
    .join(' ').toLowerCase().includes(query.value.trim().toLowerCase())
    && (!mode.value || saleModes(p).some(m=>m.label===mode.value))
    && (!state.value || (state.value==='configured' ? p.configured>0 : stateLabel(p)===state.value));
}));
const pages=computed(()=>Math.max(1,Math.ceil(filtered.value.length/size)));
const shown=computed(()=>filtered.value.slice((page.value-1)*size,page.value*size));
watch([query,state,mode],()=>{page.value=1;});
function filtersChanged() {notice.value='';}
watch(pages,n=>{page.value=Math.min(n,page.value);});
watch(shown,()=>list.value?.scrollTo(0,0));
function reset() {
  page.value=1;query.value=mode.value=state.value='';
}
function clear() {
  error.value=notice.value=''; conflict.value=false; attempt=undefined;
}
async function refresh() {
  if(!archived.value) { emit('retry'); return; }
  busy.value=true;retryLoad.value=false;
  try { deleted.value=await props.api.archivedPresets(); }
  catch {retryLoad.value=true;}
  finally {busy.value=false;}
}
function switchView(value:boolean) {
  if(busy.value||saving.value) return;
  reset();clear();archived.value=value;
  void refresh();
}
async function start(kind:typeof action.value,p?:Preset) {
  if(!props.editable || busy.value || saving.value) return;
  returnTo=document.activeElement as HTMLElement;
  clear();
  if(!['archive','restore'].includes(kind)&&!templates.value.length){
    busy.value=true;
    try {
      templates.value=(await props.api.presetTemplates()).filter(t=>t.media===props.media);
      if(!templates.value.length) throw Error();
    } catch {error.value='兼容模板加载失败，请重试。';return;}
    finally {busy.value=false;}
  }
  target.value=p; action.value=kind;
  if(!editing.value) nextTick(()=>dialog.value?.querySelector<HTMLElement>('.md-confirm-cancel')?.focus());
}
function back() {
  if(saving.value)return;
  if(conflict.value) void refresh();
  action.value=''; target.value=undefined; clear();
  nextTick(()=>{
    const fallback=returnTo?.id?document.getElementById(returnTo.id):null;
    (fallback??search.value)?.focus();
  });
}
function close() {
  if(saving.value)return;
  if(editing.value) editor.value?.leave();
  else if(action.value) back();
  else emit('close');
}
async function save(parameters?:PresetParameters) {
  if(!props.editable || saving.value || conflict.value || !action.value)return;
  error.value=''; saving.value=true;
  const op=action.value==='copy'?'create':action.value;
  const head=op==='create'?undefined:target.value;
  const payload={action:op,code:head?.code,expectedRevision:head?.revision??0,parameters} as const;
  const signature=JSON.stringify(payload);
  if(attempt?.signature!==signature) attempt={body:{...payload,requestId:operationId()},signature};
  try {
    const result=await props.api.managePreset(attempt.body);
    if(!result?.code) throw Error();
    action.value='';target.value=undefined;clear();reset();
    archived.value=false;
    if(op==='archive') notice.value='预设已移至“已删除”，可以随时恢复。';
    else {
      query.value=result.code;
      notice.value=(op==='restore'?'已恢复':'已保存')+' V'+result.version+'。可使用此预设新建草稿。';
    }
    emit('retry');
    nextTick(()=>search.value?.focus());
  } catch(e) {
    conflict.value=e instanceof AdminApiError&&e.status===409;
    error.value=e instanceof AdminApiError?e.message:'未收到保存结果，请重试或刷新列表核对。';
  } finally {saving.value=false;}
}
onMounted(()=>dialog.value?.showModal());
onBeforeUnmount(()=>dialog.value?.close());
</script>

<template>
  <dialog ref="dialog" class="model-pop" :class="editing?'md-editor md-wide':'md-library'" aria-labelledby="library-title" @cancel.prevent="close">
    <PresetEditor v-if="editing" ref="editor" :templates="templates" :source="target" :version="action==='version'"
      :saving="saving" :error="error" :conflict="conflict" @back="back" @save="save"/>
    <template v-else-if="action && target">
      <div class="md-head">
        <h2 id="library-title">{{archived?'恢复':'删除'}}预设</h2>
        <button class="md-close" aria-label="返回预设库" :disabled="saving" @click="back"><X/></button>
      </div>
      <div class="md-scroll">
        <div class="md-confirm-presets">
          <strong>{{target.sourceName}} · V{{target.version}}</strong>
          <p>{{target.binding?.provider||target.definition.protocolLabel}} · {{target.code}}</p>
          <p>共 {{target.configured}} 份关联草稿，{{target.onSale}} 个模型在售。</p>
          <p v-if="archived">恢复后，管理员可以使用当前版本创建草稿。不会自动发布模型。</p>
          <p v-else>整项预设会移至“已删除”，可恢复。已有关联、已发布模型和历史订单不受影响。</p>
        </div>
      </div>
      <div v-if="error" role="alert" class="md-failure">{{error}}</div>
      <footer class="md-foot">
        <button class="btn md-confirm-cancel" :disabled="saving" @click="back">{{conflict?'刷新列表':'取消'}}</button>
        <button :class="['btn',archived?'primary':'md-danger']" :disabled="saving||conflict" @click="save()">
          {{saving?'提交中…':archived?'确认恢复':'确认删除'}}
        </button>
      </footer>
    </template>
    <template v-else>
      <div class="md-head">
        <div><h2 id="library-title">{{media==='image'?'图片':'视频'}}模型预设库 <small>{{all.length}}</small></h2>
          <p>{{archived?'恢复后可再次用于创建草稿。':all.filter(publishablePreset).length+' 款可配置启用。使用预设后，填写渠道地址、密钥和单价。'}}</p></div>
        <button class="md-close" aria-label="关闭预设库" @click="close"><X/></button>
      </div>
      <div class="md-split md-preset-actions">
        <div class="md-tabs">
          <button :aria-pressed="!archived" :disabled="busy" @click="switchView(false)">可用</button>
          <button :aria-pressed="archived" :disabled="busy" @click="switchView(true)">已删除</button>
        </div>
        <button id="new-model-preset" v-if="editable&&!archived" class="btn primary" :disabled="busy||loading" @click="start('create')">
          <Plus/>新增预设
        </button>
      </div>
      <div class="md-filters" @input="filtersChanged">
        <label class="md-search"><Search/><input ref="search" v-model="query" type="search" class="input" placeholder="搜索名称、厂商、型号或编号" aria-label="搜索预设" autofocus></label>
        <select v-model="mode" class="select" aria-label="按能力筛选">
          <option value="">全部能力</option><option v-for="item in modes" :key="item">{{item}}</option>
        </select>
        <select v-model="state" class="select" aria-label="按接入状态筛选">
          <option value="">全部状态</option><option value="configured">已配置</option>
          <option v-for="item in states" :key="item" :value="item">{{item}}</option>
        </select>
      </div>
      <div v-if="error" class="md-failure" role="alert">{{error}}</div>
      <div v-if="notice" class="md-preset-success" role="status">{{notice}} <button v-if="query" class="link" @click="reset();notice=''">显示全部</button></div>
      <div ref="list" class="md-presets">
        <div v-if="busy||(!archived&&loading)" class="md-empty" role="status">正在读取预设…</div>
        <div v-else-if="archived?retryLoad:failed" class="md-empty" role="alert">预设库加载失败<button class="btn" @click="refresh">重试</button></div>
        <div v-else-if="!all.length" class="md-empty">{{archived?'没有已删除的预设':'暂无可用预设'}}</div>
        <div v-else-if="!shown.length" class="md-empty">没有匹配的预设<button class="link" @click="reset">清空筛选</button></div>
        <template v-else>
          <article v-for="p in shown" :key="p.code" class="md-preset" :aria-label="p.sourceName">
            <span class="md-icon"><Images v-if="media==='image'"/><Clapperboard v-else/></span>
            <div class="md-source">
              <div class="md-line">
                <strong>{{p.sourceName}}</strong><span class="md-caption">V{{p.version}}</span>
                <span class="md-chip" :class="{'md-supported':publishablePreset(p)}">{{stateLabel(p)}}</span>
              </div>
              <small>{{p.binding?.provider||p.definition.protocolLabel}} · {{p.definition.candidate||'型号待确认'}} · {{p.code}}</small>
              <small>{{describePreset(p)}} · {{presetSummary(p)}}</small>
              <small v-if="p.configured">已配置 {{p.configured}} · 在售 {{p.onSale}}</small>
            </div>
            <div class="md-pres-actions">
              <button v-if="!archived" class="md-link" @click="emit('select',p)">{{!editable?'查看':'使用预设'}}</button>
              <template v-if="editable">
                <template v-if="!archived">
                  <button :id="'copy-'+p.code" @click="start('copy',p)">复制</button>
                  <button :id="'version-'+p.code" @click="start('version',p)">新增版本</button>
                  <button :id="'delete-'+p.code" class="md-danger" @click="start('archive',p)"><Trash2/>删除</button>
                </template>
                <button v-else :id="'restore-'+p.code" class="md-link" @click="start('restore',p)"><RotateCcw/>恢复</button>
              </template>
            </div>
          </article>
        </template>
      </div>
      <footer class="md-pages">
        <span aria-live="polite">共 {{filtered.length}} 项</span>
        <button class="btn" :disabled="busy||page===1" @click="page--">上一页</button>
        <span>{{page}} / {{pages}}</span>
        <button class="btn" :disabled="busy||page===pages" @click="page++">下一页</button>
      </footer>
    </template>
  </dialog>
</template>
