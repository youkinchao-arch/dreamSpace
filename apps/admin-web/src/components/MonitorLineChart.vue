<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { axisMaximum, displaySample, linePath, type MonitorSeries } from '../monitor-chart';

const props = withDefaults(defineProps<{
  id:string; title:string; buckets:string[]; series:MonitorSeries[];
  unit?:'count'|'ms'|'percent'; granularity?:string; loading?:boolean;
}>(), { unit:'count', granularity:'hour', loading:false });
const selected = ref(0);
const width = 640, height = 222, left = 66, right = 18, top = 20, bottom = 34;
const maximum = computed(() => props.unit === 'percent' ? 100 : axisMaximum(props.series.flatMap(series => series.values)));
const hasSamples = computed(() => props.series.some(series => series.values.some(value => value != null)));
const ticks = computed(() => {
  if (props.unit !== 'count') return [0,1,2,3,4].map(tick => maximum.value*tick/4);
  const step=Math.max(1,Math.ceil(maximum.value/4));
  return [...new Set([...Array.from({length:Math.floor(maximum.value/step)+1},(_,i)=>i*step),maximum.value])];
});
const singleSamples = computed(() => props.series.map(series => series.values.filter(value=>value!=null).length===1));
const x = (index:number) => props.buckets.length===1 ? (left+width-right)/2 : left + index / Math.max(1,props.buckets.length-1) * (width-left-right);
const y = (value:number) => height-bottom - value / maximum.value * (height-top-bottom);
const labels = computed(() => [...new Set([0,Math.floor((props.buckets.length-1)/2),props.buckets.length-1])].filter(index => index>=0));
watch(() => props.buckets, () => { selected.value=Math.max(0,props.buckets.length-1); }, { immediate:true });
function time(value:string, full=false) {
  const date=new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return new Intl.DateTimeFormat('zh-CN', { timeZone:'Asia/Shanghai', hour12:false,
    ...(full ? {month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit'} as const
      : props.granularity==='day' ? {month:'2-digit',day:'2-digit'} as const
        : {hour:'2-digit',minute:'2-digit'} as const) }).format(date);
}
function pointer(event:PointerEvent) {
  const rect=(event.currentTarget as SVGElement).getBoundingClientRect();
  const position=(event.clientX-rect.left)/rect.width*width;
  selected.value=Math.max(0,Math.min(props.buckets.length-1,Math.round((position-left)/(width-left-right)*(props.buckets.length-1))));
}
function keyboard(event:KeyboardEvent) {
  if (!['ArrowLeft','ArrowRight','Home','End'].includes(event.key)) return;
  event.preventDefault();
  selected.value=event.key==='Home'?0:event.key==='End'?props.buckets.length-1
    :Math.max(0,Math.min(props.buckets.length-1,selected.value+(event.key==='ArrowRight'?1:-1)));
}
</script>

<template>
  <div class="metric-chart" :aria-busy="loading">
    <div class="metric-chart-legend"><span v-for="series in series" :key="series.key"><i :style="{background:series.color}"></i>{{ series.label }}</span></div>
    <template v-if="buckets.length && hasSamples">
      <svg :viewBox="`0 0 ${width} ${height}`" class="metric-chart-svg" role="group" tabindex="0" :aria-label="`${title}，使用左右方向键查看时间点`" :aria-describedby="`${id}-selection`" @pointermove="pointer" @keydown="keyboard">
        <title>{{ title }}</title><desc>北京时间。空样本处折线断开；可用方向键、Home 和 End 查看数值。</desc>
        <g v-for="tick in ticks" :key="tick">
          <line :x1="left" :x2="width-right" :y1="y(tick)" :y2="y(tick)" class="metric-chart-grid" />
          <text :x="left-10" :y="y(tick)+4" text-anchor="end" class="metric-chart-axis">{{ displaySample(tick,unit) }}</text>
        </g>
        <path v-for="series in series" :key="series.key" :d="linePath(series.values,x,y)" :stroke="series.color" class="metric-chart-line" />
        <line :x1="x(selected)" :x2="x(selected)" :y1="top" :y2="height-bottom" class="metric-chart-cursor" />
        <template v-for="(series,seriesIndex) in series" :key="`dot-${series.key}`">
          <circle v-for="(value,index) in series.values" v-show="value!=null && (index===selected || singleSamples[seriesIndex])" :key="index" :cx="x(index)" :cy="y(value??0)" r="3.5" :fill="series.color" class="metric-chart-dot" />
        </template>
        <text v-for="index in labels" :key="index" :x="x(index)" :y="height-9" text-anchor="middle" class="metric-chart-axis">{{ time(buckets[index]) }}</text>
      </svg>
      <div :id="`${id}-selection`" class="metric-chart-readout" aria-live="polite"><time>{{ time(buckets[selected],true) }}</time><span v-for="series in series" :key="series.key"><i :style="{background:series.color}"></i>{{ series.label }} <strong>{{ displaySample(series.values[selected]??null,unit) }}</strong></span></div>
      <details class="metric-chart-data"><summary>查看数据明细</summary><div class="table-wrap"><table><thead><tr><th>时间（北京时间）</th><th v-for="series in series" :key="series.key">{{ series.label }}</th></tr></thead><tbody><tr v-for="(bucket,index) in buckets" :key="bucket"><td>{{ time(bucket,true) }}</td><td v-for="series in series" :key="series.key">{{ displaySample(series.values[index]??null,unit) }}</td></tr></tbody></table></div></details>
    </template>
    <div v-else class="metric-chart-empty" role="status"><strong>{{ loading?'正在读取监控数据':'当前窗口没有有效样本' }}</strong><span>{{ loading?'数据返回后展示趋势。':'未采集的时延和成功率不会按 0 展示。' }}</span></div>
  </div>
</template>

<style scoped>
.metric-chart{min-width:0;padding:16px 20px 8px;color:var(--muted);font-size:12px}
.metric-chart-legend{display:flex;flex-wrap:wrap;gap:16px;justify-content:flex-end;min-height:22px}
.metric-chart-legend span,.metric-chart-readout span{display:inline-flex;align-items:center;gap:6px}
.metric-chart i{display:inline-block;width:7px;height:7px;border-radius:50%;flex:none}
.metric-chart-svg{display:block;width:100%;height:auto;min-height:180px;max-height:280px;touch-action:pan-y;border-radius:5px}
.metric-chart-svg:focus-visible{outline:2px solid var(--green);outline-offset:3px}
.metric-chart-grid{stroke:var(--line);stroke-dasharray:3 5;stroke-opacity:.75}
.metric-chart-axis{fill:var(--muted);font:11px system-ui,sans-serif;font-variant-numeric:tabular-nums}
.metric-chart-line{fill:none;stroke-width:2.3;stroke-linecap:round;stroke-linejoin:round;vector-effect:non-scaling-stroke}
.metric-chart-cursor{stroke:var(--muted);stroke-dasharray:3 4;stroke-opacity:.4}
.metric-chart-dot{stroke:var(--surface);stroke-width:1.5}
.metric-chart-readout{display:flex;align-items:center;flex-wrap:wrap;gap:8px 16px;min-height:42px;padding:10px 0;border-top:1px solid var(--line);font-variant-numeric:tabular-nums}
.metric-chart-readout time{margin-right:auto}.metric-chart-readout strong{color:var(--text);font-weight:600}
.metric-chart-data{font-size:12px;padding:7px 0}.metric-chart-data summary{cursor:pointer;width:fit-content;padding:5px 0}.metric-chart-data summary:focus-visible{outline:2px solid var(--green);outline-offset:3px}
.metric-chart-data table{min-width:360px;margin-top:12px}.metric-chart-data th,.metric-chart-data td{font-size:12px;padding:10px}
.metric-chart-empty{min-height:270px;display:grid;place-content:center;gap:10px;text-align:center}.metric-chart-empty strong{color:var(--text);font-size:14px;font-weight:500}
@media(max-width:520px){.metric-chart{padding:12px}.metric-chart-svg{min-height:150px}.metric-chart-readout{gap:8px 10px}.metric-chart-readout time{width:100%}.metric-chart-legend{gap:10px;font-size:11px}}
</style>
