<script setup lang="ts">
import { computed } from 'vue';
import { taskSpecs } from '../image-spec';

const props = defineProps<{ row: Parameters<typeof taskSpecs>[0]; detailed?: boolean; publicArtwork?: boolean }>();
const spec = computed(() => taskSpecs(props.row, !props.publicArtwork));
</script>

<template>
  <div class="task-spec" :class="{ detailed }">
    <strong v-if="spec.model" class="task-spec-name">{{ spec.model }}<template v-if="spec.version"> · V{{ spec.version }}</template></strong>
    <span>{{ spec.ratio }} · {{ spec.resolution }} · {{ spec.count }}</span>
    <span v-if="spec.size || spec.mode" class="task-spec-options">{{ [spec.mode, spec.size].filter(Boolean).join(' · ') }}</span>
    <span v-if="spec.unit != null" class="task-spec-options">{{ spec.unit }} 点/{{row.video_unit==='second'?'秒':row.video_unit==='clip'?'段':'张'}}<template v-if="spec.promotion"> · 活动价</template></span>
    <span v-if="row.media_type==='video'" class="task-spec-options">私密 · MP4</span>
    <span v-else-if="spec.mode && spec.quality === '未记录' && spec.format === '未记录'" class="visually-hidden">无质量与格式选项</span>
    <span v-else-if="!detailed && spec.quality === '未记录' && spec.format === '未记录'" class="task-spec-options">质量 / 格式未记录</span>
    <span v-else class="task-spec-options">质量 {{ spec.quality }} · 格式 {{ spec.format }}</span>
  </div>
</template>

<style scoped>
.task-spec { display:grid; gap:2px; font-size:12px; line-height:1.55; text-align:left; white-space:normal; }
.task-spec-name { overflow-wrap:anywhere; }
.task-spec-options { color:var(--muted); font-size:11px; }
.detailed { gap:4px; }
.detailed .task-spec-options { font-size:12px; }
</style>
