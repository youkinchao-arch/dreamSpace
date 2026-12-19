<script setup lang="ts">
import { computed } from 'vue';
import { taskSpecs } from '../image-spec';

const props = defineProps<{ row: Parameters<typeof taskSpecs>[0]; detailed?: boolean }>();
const spec = computed(() => taskSpecs(props.row));
</script>

<template>
  <div class="task-spec" :class="{ detailed }">
    <span>{{ spec.ratio }} · {{ spec.resolution }} · {{ spec.count }}</span>
    <span v-if="!detailed && spec.quality === '未记录' && spec.format === '未记录'" class="task-spec-options">质量 / 格式未记录</span>
    <span v-else class="task-spec-options">质量 {{ spec.quality }} · 格式 {{ spec.format }}</span>
  </div>
</template>

<style scoped>
.task-spec { display:grid; gap:2px; font-size:12px; line-height:1.55; text-align:left; white-space:normal; }
.task-spec-options { color:var(--muted); font-size:11px; }
.detailed { gap:4px; }
.detailed .task-spec-options { font-size:12px; }
</style>
