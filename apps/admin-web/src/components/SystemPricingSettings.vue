<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { Images, Video, RefreshCw, Save, ShieldCheck } from 'lucide-vue-next';
import { AdminApiError, type AdminPricing, type PricingInput, type PricingType, type createAdminApi } from '../admin-api';
const props=defineProps<{api:ReturnType<typeof createAdminApi>;canWrite:boolean}>();
const type=ref<PricingType>('image');
const snapshot=ref<AdminPricing>();
const loading=ref(false), saving=ref(false), loaded=ref(false);
const error=ref(''), notice=ref(''), baseline=ref('');
const draft=reactive({standard2k:null as number|null,standard4k:null as number|null,standardPerSecond:null as number|null,promotion:false,
  promo2k:null as number|null,promo4k:null as number|null,promoPerSecond:null as number|null,start:'',end:''});
const dirty=computed(()=>!!baseline.value&&JSON.stringify(draft)!==baseline.value);
const statusLabel=computed(()=>({unconfigured:'待配置',standard:'标准价',scheduled:'活动待生效',promotion:'活动价生效中'}[snapshot.value?.status||'unconfigured']));
function localTime(value:string|null) {
  return value?new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).format(new Date(value)):'';
}
function accept(value:AdminPricing) {
  snapshot.value=value;
  Object.assign(draft,{standard2k:value.standard2k,standard4k:value.standard4k,standardPerSecond:value.standardPerSecond,
    promo2k:value.promo2k,promo4k:value.promo4k,promoPerSecond:value.promoPerSecond,promotion:!!value.promoStartsAt,
    start:localTime(value.promoStartsAt),end:localTime(value.promoEndsAt)});
  baseline.value=JSON.stringify(draft); loaded.value=true;
}
function canLeave() { return !saving.value&&(!dirty.value||window.confirm('资费配置有未保存的修改，确定离开并放弃修改吗？')); }
async function load() {
  loading.value=true; error.value='';
  try { accept(await props.api.pricing(type.value)); }
  catch(e) { error.value=e instanceof AdminApiError?e.message:'资费读取失败，请重试。'; }
  finally { loading.value=false; }
}
async function refresh() { if(!loading.value&&canLeave()) await load(); }
async function select(value:PricingType) { if(type.value!==value&&!loading.value&&canLeave()) { type.value=value; loaded.value=false; baseline.value=''; notice.value=''; await load(); } }
function positive(value:number|null) { return Number.isInteger(value)&&value!==null&&value>=1&&value<=1000000; }
const valid=computed(()=> (type.value==='image'?positive(draft.standard2k)&&positive(draft.standard4k):positive(draft.standardPerSecond))
  &&(!draft.promotion||((type.value==='image'?positive(draft.promo2k)&&positive(draft.promo4k):positive(draft.promoPerSecond))&&!!draft.start&&!!draft.end&&draft.end>=draft.start)));
async function save() {
  if(saving.value||!props.canWrite||!valid.value||!snapshot.value) return;
  saving.value=true; error.value=''; notice.value='';
  const image=type.value==='image',promo=draft.promotion;
  const input:PricingInput={version:snapshot.value.version,standard2k:image?draft.standard2k:null,standard4k:image?draft.standard4k:null,
    standardPerSecond:image?null:draft.standardPerSecond,promo2k:image&&promo?draft.promo2k:null,promo4k:image&&promo?draft.promo4k:null,
    promoPerSecond:!image&&promo?draft.promoPerSecond:null,promoStartsAt:promo?`${draft.start}T00:00:00+08:00`:null,promoEndsAt:promo?`${draft.end}T23:59:59+08:00`:null};
  try { accept(await props.api.savePricing(type.value,input)); notice.value=image?'系统资费已保存，使用系统价的图片新单按生效价格计费。':'已保存预留资费。已发布视频模型的价格不变。'; }
  catch(e) { error.value=e instanceof AdminApiError?e.message:'资费保存失败，请重试。'; }
  finally { saving.value=false; }
}
function beforeUnload(e:BeforeUnloadEvent) { if(dirty.value||saving.value) { e.preventDefault();e.returnValue=''; } }
let timer:ReturnType<typeof setInterval>;
onMounted(()=>{load(); window.addEventListener('beforeunload',beforeUnload); timer=setInterval(async()=>{
  if(document.hidden||dirty.value||saving.value||loading.value||!loaded.value) return;
  try { const requestedType=type.value; const value=await props.api.pricing(requestedType); if(type.value===requestedType&&!dirty.value&&!saving.value&&!loading.value) accept(value); } catch { /* Explicit refresh exposes an error; background reads keep the last valid configuration. */ }
},30000);});
onBeforeUnmount(()=>{clearInterval(timer);window.removeEventListener('beforeunload',beforeUnload);});
defineExpose({canLeave});
</script>
<template>
  <section class="settings-card pricing-settings" aria-labelledby="pricing-title">
    <header class="settings-card-head"><div class="settings-heading"><span class="settings-section-icon"><Images aria-hidden="true"/></span><div><h2 id="pricing-title">资费配置</h2><p>管理系统资费。独立定价请在「模型配置」中按模型维护。</p></div></div><button class="btn" :disabled="loading||saving" @click="refresh"><RefreshCw class="ui-icon" :class="{'settings-spin':loading}" aria-hidden="true"/>刷新</button></header>
    <div class="pricing-body">
      <div class="pricing-types" role="group" aria-label="资费类型"><button class="btn" :class="{primary:type==='image'}" :aria-pressed="type==='image'" :disabled="loading||saving" @click="select('image')"><Images class="ui-icon" aria-hidden="true"/>图片</button><button class="btn" :class="{primary:type==='video'}" :aria-pressed="type==='video'" :disabled="loading||saving" @click="select('video')"><Video class="ui-icon" aria-hidden="true"/>视频</button></div>
      <div v-if="loading" class="settings-state" role="status">正在读取资费配置…</div>
      <div v-if="error" class="settings-inline-error" role="alert">{{ error }} <button v-if="!loading" class="link" @click="refresh">重新加载</button></div>
      <p v-if="notice" class="pricing-notice" role="status">{{ notice }}</p>
      <template v-if="loaded&&!loading">
        <p v-if="!canWrite" class="settings-readonly"><ShieldCheck class="ui-icon" aria-hidden="true"/>当前工号仅可查看资费。</p>
        <div class="pricing-effective"><div><span class="meta">{{ type==='video' ? '预留系统价格' : '当前生效价格' }}</span><strong v-if="type==='image'">2K · {{ snapshot?.effectivePoints['2K'] }} 点/张 <span>4K · {{ snapshot?.effectivePoints['4K'] }} 点/张</span></strong><strong v-else>{{ snapshot?.effectivePoints.second ? `${snapshot.effectivePoints.second} 点/秒` : '尚未配置' }}</strong></div><span class="settings-tag" :class="{configured:snapshot?.status==='promotion'}">{{ statusLabel }}</span></div>
        <p v-if="type==='video'" class="pricing-explanation">这里保存的系统视频资费暂未用于任务扣点。请到「模型配置 → 视频模型」按秒或按段定价并启用。</p>
        <form @submit.prevent="save">
          <fieldset class="pricing-fields" :disabled="!canWrite||saving">
            <div class="pricing-section-heading"><h3>标准价格</h3><p>正整数点数，范围 1–1,000,000</p></div>
            <div v-if="type==='image'" class="settings-form-grid"><label class="field">2K 图片（点/张）<input v-model.number="draft.standard2k" class="input" type="number" min="1" max="1000000" step="1" required></label><label class="field">4K 图片（点/张）<input v-model.number="draft.standard4k" class="input" type="number" min="1" max="1000000" step="1" required></label></div>
            <label v-else class="field pricing-video-rate">视频（点/秒）<input v-model.number="draft.standardPerSecond" class="input" type="number" min="1" max="1000000" step="1" required placeholder="请输入每秒消耗点数"></label>
            <div class="pricing-promotion-heading"><div><h3>活动价格</h3><p>活动结束自动恢复标准价</p></div><label class="pricing-checkbox"><input v-model="draft.promotion" type="checkbox">启用活动价</label></div>
            <div v-if="draft.promotion" class="pricing-promotion">
              <div v-if="type==='image'" class="settings-form-grid"><label class="field">活动 2K（点/张）<input v-model.number="draft.promo2k" class="input" type="number" min="1" max="1000000" step="1" required></label><label class="field">活动 4K（点/张）<input v-model.number="draft.promo4k" class="input" type="number" min="1" max="1000000" step="1" required></label></div>
              <label v-else class="field pricing-video-rate">活动视频（点/秒）<input v-model.number="draft.promoPerSecond" class="input" type="number" min="1" max="1000000" step="1" required></label>
              <div class="settings-form-grid"><label class="field">开始日期（北京时间）<input v-model="draft.start" class="input" type="date" required></label><label class="field">结束日期（北京时间）<input v-model="draft.end" class="input" type="date" :min="draft.start" required></label></div>
              <p v-if="draft.start&&draft.end&&draft.end<draft.start" class="settings-inline-error" role="alert">结束日期不能早于开始日期。</p>
            </div>
          </fieldset>
          <footer class="pricing-footer"><p class="meta">{{ snapshot?.updatedAt ? `更新于 ${localTime(snapshot.updatedAt).replace('T',' ')} · ${snapshot.updatedBy||'历史配置'}` : '尚未保存' }}<span v-if="dirty"> · 有未保存修改</span></p><button class="btn primary" type="submit" :disabled="!canWrite||saving||!valid||!dirty"><Save class="ui-icon" aria-hidden="true"/>{{ saving?'保存中…':'保存资费' }}</button></footer>
        </form>
        <p v-if="type==='image'" class="pricing-explanation">此处资费用于标为「系统资费」的 GPT 兼容图片模型。独立定价请在「模型配置 → 图片模型」维护。新任务按受理时单价预占，只有成功且审核通过的图片实扣。</p>
      </template>
    </div>
  </section>
</template>
