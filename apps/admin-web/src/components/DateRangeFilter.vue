<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue';
import { mountDateRangePicker } from '../../../../packages/ui/date-range-picker.js';

const props = withDefaults(defineProps<{
  from?: string;
  to?: string;
  preset?: string;
  mode?: 'date-range' | 'datetime-range' | 'single-date';
  presets?: string[];
  disabled?: boolean;
  defaultToday?: boolean;
}>(), { from: '', to: '', mode: 'date-range', presets: () => ['today', '7d', 'week', '30d', 'month'], disabled: false, defaultToday: false });
const emit = defineEmits<{ apply: [range: { from: string; to: string; preset: string }] }>();
const host = ref<HTMLElement>();
let picker: ReturnType<typeof mountDateRangePicker> | undefined;

onMounted(() => {
  if (!host.value) return;
  picker = mountDateRangePicker(host.value, {
    mode: props.mode,
    from: props.from,
    to: props.to,
    presets: props.presets,
    disabled: props.disabled,
    defaultToday: props.defaultToday,
    onApply: range => emit('apply', range)
  });
  if (props.preset) picker.setRange({ from: props.from, to: props.to, preset: props.preset });
});
watch(() => [props.from, props.to, props.preset, props.disabled, props.defaultToday], () => {
  picker?.setRange({ from: props.from, to: props.to, preset: props.preset });
  picker?.setDisabled(props.disabled);
});
onUnmounted(() => picker?.destroy());
</script>

<template><span ref="host" class="date-range-filter"></span></template>

<style scoped>
.date-range-filter { display: block; min-width: 0; }
</style>
