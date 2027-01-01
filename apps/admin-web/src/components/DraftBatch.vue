<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import {batchChanges,specTitle,type Entry} from '../draft-pricing';
import {unitNames,type Preset,type Unit} from '../model-drafts';
const props=defineProps<{entries:Entry[];preset:Preset;compact?:boolean}>();
const emit=defineEmits<{pending:[value:boolean]}>();
const video=props.preset.media==='video';
const points=ref<number|''>('');
const unit=ref<Unit>(video?'clip':'image');
const editing=ref(false);
const overwrite=ref(false);
const feedback=ref('');
const changes=computed(()=>{
  if(!Number.isInteger(points.value)||Number(points.value)<1||Number(points.value)>1000000) return [];
  return batchChanges(props.entries,points.value,unit.value,overwrite.value);
});
const filled=computed(()=>props.entries.some(e=>e.points!==''));
function apply() {
  const count=changes.value.length;
  for(const change of changes.value){
    if(change.row.unit!==change.unit) change.row.promo='';
    change.row.unit=change.unit;
    change.row.points=change.points;
  }
  points.value='';
  overwrite.value=editing.value=false;
  feedback.value='已应用到 '+count+' 个规格，保存后仅在草稿中生效。';
}
function confirm() {
  if(overwrite.value && changes.value.some(c=>c.row.points!=='')) editing.value=true;
  else apply();
}
watch(points,v=>emit('pending',v!==''),{flush:'sync'});
watch([points,unit,overwrite,()=>props.entries],()=>{editing.value=false;feedback.value='';},{flush:'sync'});
</script>
<template>
  <div class="md-batch">
    <div class="md-split"><b>{{compact?'标准单价':'批量设置标准价'}}</b>
      <label v-if="filled" class="md-check"><input v-model="overwrite" type="checkbox">覆盖已有价格</label>
    </div>
    <div class="md-line">
      <input v-model.number="points" type="number" min="1" max="1000000" step="1" class="input" aria-label="标准单价" placeholder="整数点数"
        @keydown.enter.prevent="changes.length && !editing && confirm()">
      <select v-if="video" v-model="unit" class="select" aria-label="批量计价单位">
        <option value="clip">点 / 段</option><option value="second">点 / 秒</option>
      </select>
      <span v-else>点 / 张</span>
      <button class="btn" :disabled="!changes.length" @click="confirm">{{!filled?'应用到全部规格':overwrite?'查看覆盖差异':'填充空白'}}{{changes.length?' ('+changes.length+')':''}}</button>
    </div>
    <div v-if="points!==''" class="md-split"><span class="md-warning">单价尚未应用到价格表</span>
      <button class="link" @click="points='';overwrite=false">清空输入</button>
    </div>
    <p v-if="feedback" class="md-good" role="status">{{feedback}}</p>
    <p v-else-if="points!==''&&(!Number.isInteger(points)||points<1||points>1000000)" class="md-error">请输入 1 至 1,000,000 的整数。</p>
    <p v-else-if="filled&&!overwrite&&entries.every(r=>r.points!=='')">已全部定价。修改统一价请勾选覆盖，或按规格调整。</p>
    <p v-else>只修改本草稿的标准价。需要分档时可在价格表中逐项填写。</p>
    <div v-if="editing" class="md-alert" role="group" aria-label="价格差异">
      <strong>将修改 {{changes.length}} 个规格</strong>
      <div class="md-differences" tabindex="0">
        <div v-for="change in changes" :key="change.row.spec">
          {{specTitle(change.row.spec,preset)}}：{{change.before}} → {{change.after}}
          <b v-if="change.row.promo!==''&&change.row.unit!==change.unit"> · 原活动价 {{change.row.promo}} 点/{{unitNames[change.row.unit]}} 将清空</b>
        </div>
      </div>
      <div class="md-line"><button class="btn" @click="editing=false">取消</button><button class="btn primary" @click="apply">确认覆盖</button></div>
    </div>
  </div>
</template>
