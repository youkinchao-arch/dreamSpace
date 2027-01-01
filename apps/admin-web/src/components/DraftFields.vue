<script setup lang="ts">
import {computed} from 'vue';
import {Check} from 'lucide-vue-next';
import {blocked,fieldOrder,fieldText,labels,type Fields,type Media} from '../model-drafts';

const props=defineProps<{source:Fields;selected:Fields;media:Media}>();
const names=computed(()=>fieldOrder.filter(k=>props.source[k] && props.selected[k]));
function toggle(key:string,value:string) {
  const list=props.selected[key];
  if(!list.includes(value)) list.push(value);
  else if(list.length>1) list.splice(list.indexOf(value),1);
}
function moveFirst(key:string, event:Event) {
  const value=(event.target as HTMLSelectElement).value;
  props.selected[key]=[value,...props.selected[key].filter(v=>v!==value)];
}
</script>

<template>
  <div v-for="key in names" :key="key" class="md-field">
    <div class="md-split">
      <b>{{labels[key]}}</b>
      <label v-if="selected[key].length>1" class="md-default">默认
        <select :value="selected[key][0]" :aria-label="'默认'+labels[key]" @change="moveFirst(key,$event)">
          <option v-for="v in selected[key]" :key="v" :value="v">{{fieldText(key,v,media)}}</option>
        </select>
      </label>
    </div>
    <div class="md-chips" role="group" :aria-label="'可用'+labels[key]">
      <button v-for="v in source[key]" :key="v" type="button" :aria-pressed="selected[key].includes(v)"
              :disabled="blocked(key,v) || (selected[key].length===1 && selected[key][0]===v)" @click="toggle(key,v)">
        <Check v-if="selected[key].includes(v)"/>{{fieldText(key,v,media)}}
      </button>
    </div>
    <p v-if="source[key].some(v=>blocked(key,v))">灰色输出格式暂不支持，不能加入草稿。</p>
  </div>
</template>
