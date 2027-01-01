<script setup lang="ts">
import { computed } from 'vue';
const props=defineProps<{label:string; page:number; size:number; total:number; busy?:boolean}>();
defineEmits<{go:[page:number];resize:[size:number]}>();
const pages=computed(()=>Math.max(1,Math.ceil(props.total/props.size)));
</script>

<template>
  <nav v-if="total" class="md-pages" :aria-label="label+'分页'">
    <span aria-live="polite">共 {{total}} 条 · {{page}} / {{pages}} 页</span>
    <label>每页 <select class="select" :value="size" :aria-label="label+'每页条数'" :disabled="busy"
        @change="$emit('resize',Number(($event.target as HTMLSelectElement).value))">
      <option v-for="count in [10,20,50,100]" :key="count" :value="count">{{count}}</option>
    </select></label>
    <button class="btn" :disabled="busy || page<=1" @click="$emit('go',page-1)">上一页</button>
    <button class="btn" :disabled="busy || page>=pages" @click="$emit('go',page+1)">下一页</button>
  </nav>
</template>
