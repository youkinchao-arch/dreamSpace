<script setup lang="ts">
import {computed,ref,watch} from 'vue';
import {Search} from 'lucide-vue-next';
import {saleModes,videoAxes,beijingTime,labels,localTime,type Preset,type Pricing} from '../model-drafts';
import {specTitle,referenceFill,type Grid,type Entry} from '../draft-pricing';
import DraftBatch from './DraftBatch.vue';

const props=defineProps<{preset:Preset;prices:Pricing;grid:Grid;entries:Entry[];axes:string[];editable:boolean;overflow:boolean;target:string}>();
const emit=defineEmits<{dimensions:[value:string[]];pending:[value:boolean]}>();
const copies=computed(()=>{
  if(!props.preset.capability) return [];
  const axes=['format','references'] as const;
  return axes.flatMap(axis=>{
    if(!props.prices.dimensions.includes(axis)) return [];
    const changes=referenceFill(props.entries,props.grid,axis);
    return changes.length?[{axis,changes}]:[];
  });
});
function applyCopy(axis:'references'|'format') {
  const snapshot=copies.value.find(c=>c.axis===axis)?.changes??[];
  for(const {row,points,promo} of snapshot) { row.points=points; row.promo=promo; }
}
const missing=ref(false);
// Keep the rows being filled in place until the operator refreshes the filter.
const gapRows=ref(new Set<string>());
function refreshGaps() {
  gapRows.value=new Set(props.entries.filter(e=>e.points==='').map(e=>e.spec));
  page.value=1;
}
const search=ref('');
const page=ref(1);
const size=10;
const video=props.preset.media==='video';
const mode=ref('');
const sale=computed(()=>props.preset.videoCapability&&props.entries.some(e=>saleModes(props.preset)
  .some(m=>e.spec.split('|').includes('mode='+m.id))));
const available=computed(()=>sale.value?saleModes(props.preset).filter(m=>props.entries.some(e=>e.spec.split('|').includes('mode='+m.id))):[]);
const filtered=computed(()=>props.entries.filter(e=>!mode.value||e.spec.split('|').includes('mode='+mode.value)).filter(e=>(!missing.value||e.points===''||gapRows.value.has(e.spec))
  && (!search.value || specTitle(e.spec,props.preset).toLowerCase().includes(search.value.trim().toLowerCase()))));
const pages=computed(()=>Math.max(1,Math.ceil(filtered.value.length/size)));
const show=computed(()=>filtered.value.slice((page.value-1)*size,page.value*size));
const gaps=computed(()=>props.entries.filter(e=>e.points==='').length);
const hasPromo=computed(()=>props.entries.some(e=>e.promo!==''));
function dimensions(k:string) {
  const selected=props.prices.dimensions;
  emit('dimensions',props.axes.filter(v=>k===v?!selected.includes(k):selected.includes(v)));
}
function switchUnit(e:Entry, event:Event) {
  const element=event.target as HTMLSelectElement;
  if((e.points!==''||e.promo!=='') && !confirm('改变计价单位会清空此行的标准价和活动价，请按新单位重新填写。')) {
    element.value=e.unit;
    return;
  }
  e.unit=element.value==='clip'?'clip':'second';
  e.points=e.promo='';
}
watch([search,mode,missing,()=>props.entries],()=>{page.value=1;});
watch([missing,()=>props.entries],()=>{if(missing.value)refreshGaps();},{flush:'sync'});
watch(pages,n=>{page.value=Math.min(n,page.value);});
watch(()=>props.target,key=>{
  if(key==='missing') missing.value=true;
  else if(key) search.value=specTitle(key,props.preset);
},{immediate:true});
</script>

<template>
  <div class="md-section">
    <h3>按哪些参数定价</h3>
    <p v-if="sale">模式、清晰度和时长分别定价，可再按画幅区分。每秒单价乘所选秒数，每段只计一次。</p>
    <p v-else>只为勾选的维度区分价格。不选代表统一价，数量只乘一次。</p>
    <div class="md-chips" role="group" aria-label="计价维度">
      <button v-for="k in axes" :key="k" :disabled="!editable || !!sale && videoAxes.includes(k) && prices.dimensions.includes(k)" :aria-pressed="prices.dimensions.includes(k)"
          @click="dimensions(k)">{{labels[k]}}</button>
    </div>
    <p v-if="overflow" class="md-error" role="alert">规格超过 2048 行，请减少维度或开放选项。</p>
    <p v-else-if="!entries.length" class="md-error">没有可用规格，请检查素材数量和参数。</p>
    <template v-else>
      <details v-for="{axis,changes} in (editable?copies:[])" :key="axis" class="md-role">
        <summary>按相同规格补齐 {{changes.length}} 行{{axis==='format'?'格式':'参考图'}}单价</summary>
        <p>只复制同分辨率、同参数的价格，已定价行保持原价。请先核对差异。</p>
        <div class="md-copy-prices">
          <div v-for="change in changes" :key="change.row.spec" class="md-split">
            <span>{{specTitle(change.row.spec,preset)}}</span>
            <b>未定价 → {{change.points}} 点{{change.promo?' · 活动 '+change.promo+' 点':''}}</b>
          </div>
        </div>
        <button type="button" class="btn" @click="applyCopy(axis)">确认填入 {{changes.length}} 行</button>
      </details>
      <div v-if="available.length>1" class="md-chips" role="group" aria-label="按模式筛选价格">
        <button :aria-pressed="!mode" @click="mode=''">全部模式</button>
        <button v-for="m in available" :key="m.id" :aria-pressed="mode===m.id" @click="mode=m.id">{{m.label}}</button>
      </div>
      <p v-if="sale">批量操作只影响当前筛选的 {{filtered.length}} 行。</p>
      <DraftBatch v-if="editable" :entries="sale?filtered:entries" :preset="preset" @pending="emit('pending',$event)"/>
      <div class="md-pair">
        <label>活动开始（北京时间）
          <input type="datetime-local" class="input" :disabled="!editable" :value="localTime(prices.promoStart)"
            @input="prices.promoStart=beijingTime(($event.target as HTMLInputElement).value)">
        </label>
        <label>活动结束（北京时间）
          <input type="datetime-local" class="input" :disabled="!editable" :value="localTime(prices.promoEnd)"
            @input="prices.promoEnd=beijingTime(($event.target as HTMLInputElement).value)">
        </label>
      </div>
      <p>仅已填活动价的行应用该时段。到结束时刻即恢复原价。</p>
      <p v-if="(hasPromo||prices.promoStart||prices.promoEnd)&&(!hasPromo||!prices.promoStart||!prices.promoEnd||Date.parse(prices.promoStart)>=Date.parse(prices.promoEnd))" class="md-error">
        请同时填写活动价和有效的起止时间，或清空活动设置。
      </p>
    </template>
  </div>
  <div v-if="entries.length" class="md-section">
    <div class="md-split">
      <h3>价格表 · {{entries.length}} 个规格</h3>
      <label class="md-check"><input type="checkbox" v-model="missing">仅看缺价（{{gaps}}）</label>
    </div>
    <div v-if="missing" class="md-split"><p>已填写的规格暂留原位，方便继续编辑。</p>
      <button class="link" @click="refreshGaps">刷新缺价列表</button>
    </div>
    <label class="md-search"><Search/><input v-model="search" type="search" class="input" :placeholder="video?'搜索规格，如 720p':'搜索规格，如 2K'" aria-label="查找规格"></label>
    <div class="md-price-line md-headers"><span>规格</span><span>单位</span><span>标准价（点）</span><span>活动价（点）</span></div>
    <div v-for="e in show" :key="e.spec" class="md-price-line" :class="{ 'md-gap':e.points==='' }">
      <b>{{specTitle(e.spec,preset)}} <small v-if="e.points===''">缺价</small></b>
      <select v-if="video" class="select" :disabled="!editable" :value="e.unit" :aria-label="specTitle(e.spec,preset)+'计价单位'" @change="switchUnit(e,$event)">
        <option value="clip">每段</option><option value="second">每秒</option>
      </select>
      <span v-else>每张</span>
      <label><span>标准价</span><input v-model.number="e.points" :disabled="!editable" class="input"
        type="number" min="1" max="1000000" step="1" :aria-label="specTitle(e.spec,preset)+'标准价'" placeholder="待填写"></label>
      <label><span>活动价</span><input v-model.number="e.promo" :disabled="!editable" class="input"
        type="number" min="1" max="1000000" step="1" :aria-label="specTitle(e.spec,preset)+'活动价'" placeholder="可选"></label>
    </div>
    <div v-if="!show.length" class="md-empty">没有符合条件的规格<button class="link" @click="missing=false;search=mode=''">查看全部</button></div>
    <div v-if="pages>1" class="md-pages">
      <button class="btn" :disabled="page<=1" @click="page--">上一页</button>
      <span>{{page}} / {{pages}}</span>
      <button class="btn" :disabled="page>=pages" @click="page++">下一页</button>
    </div>
  </div>
</template>
