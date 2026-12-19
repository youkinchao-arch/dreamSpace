<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
import { Activity, AlertTriangle, Clock3, Gauge, Image, RefreshCw, Server, ShieldCheck, Zap, MessagesSquare } from 'lucide-vue-next';
import type { AdminApi, AdminMonitorErrors, AdminMonitorTrend, AdminInstanceMetrics, AdminMonitorInstances, AdminMonitorJobs, AdminMonitorLifecycle } from '../admin-api';
import MonitorLineChart from './MonitorLineChart.vue';
import { displaySample, sampleNumber, sampleRate, type MonitorSeries } from '../monitor-chart';

const props = withDefaults(defineProps<{ api: AdminApi; active?: boolean; suspended?: boolean }>(), { active: true, suspended: false });
const emit = defineEmits<{ refreshed: [] }>();
const automatic = ref(false);
const failures = ref(0);
const sectionErrors = ref<string[]>([]);
let refreshTimer: ReturnType<typeof setTimeout> | undefined;
let requestTimer: ReturnType<typeof setTimeout> | undefined;
let requestController: AbortController | undefined;
let loadVersion = 0;
let lastLoadAt = 0;
const windowMinutes = ref(1440);
const granularity = ref<'minute'|'hour'|'day'>('hour');
const qualityMetric = ref<'latency'|'success'>('latency');
const loading = ref(false);
const error = ref('');
const trends = ref<AdminMonitorTrend>();
const errors = ref<AdminMonitorErrors>();
const instanceMetrics = ref<AdminInstanceMetrics>();
const serviceInstances = ref<AdminMonitorInstances>();
const jobs = ref<AdminMonitorJobs>();
const lifecycle = ref<AdminMonitorLifecycle>();
const points = computed(() => trends.value?.points || []);
const buckets = computed(() => points.value.map(point => String(point.bucket)));
const summary = computed(() => trends.value?.summary);
const taskCount = computed(() => summary.value?.generationTasks);
const requestCount = computed(() => summary.value?.requests);
const errorCount = computed(() => summary.value?.errors);
const successRate = computed(() => displaySample(sampleRate(summary.value?.successes,summary.value?.completed),'percent'));
const p95 = computed(() => displaySample(sampleNumber(summary.value?.p95_ms),'ms'));
const p50 = computed(() => displaySample(sampleNumber(summary.value?.p50_ms),'ms'));
const unknownResults = computed(() => summary.value ? summary.value.completed-summary.value.successes-summary.value.errors : null);
const windowLabel = computed(() => {
  const minutes = trends.value?.windowMinutes ?? windowMinutes.value;
  return minutes < 60 ? `最近 ${minutes} 分钟` : minutes < 1440 ? `最近 ${minutes/60} 小时` : `最近 ${minutes/1440} 天`;
});
function series(key:string,label:string,color:string):MonitorSeries {
  return {key,label,color,values:points.value.map(point=>sampleNumber(point[key]))};
}
const volumeSeries = computed(() => [series('requests','调用量','#5282d3'),series('errors','失败量','#cf735c')]);
const messageSeries = computed(() => [series('outbox_messages','产生消息','#8873c3'),series('inbox_messages','接收消息','#23a18c')]);
const qualitySeries = computed(() => qualityMetric.value === 'latency'
  ? [series('p50_ms','P50','#6699cd'),series('p95_ms','P95','#23a18c')]
  : [{key:'success_rate',label:'已完成调用成功率',color:'#23a18c',values:points.value.map(point=>sampleRate(point.successes,point.completed))}]);
function count(value:unknown) { const number=sampleNumber(value); return number == null ? '—' : displaySample(number,'count'); }
function observed(value?:string) {
  return value ? new Date(value).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',second:'2-digit',hour12:false}) : '尚未取得数据';
}
function formatBytes(value: unknown) {
  if (value == null || value === '') return '—';
  const bytes = Number(value);
  if (!Number.isFinite(bytes) || bytes < 0) return '—';
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
}
function formatPercent(value: unknown) {
  if (value == null || value === '') return '—';
  const number = Number(value);
  return Number.isFinite(number) && number >= 0 ? `${(number * 100).toFixed(1)}%` : '—';
}
function formatErrorName(value: unknown) {
  return String(value || 'unknown').replaceAll('_', ' ').replaceAll('.', ' / ');
}
function serviceLabel(instanceId: string) {
  const service = ['user-api','admin-api','generation-worker'].find(name => instanceId.startsWith(name + '-')) || instanceId;
  return service === 'user-api' ? '用户服务' : service === 'admin-api' ? '管理服务' : service === 'generation-worker' ? '生成 Worker' : service || '未知服务';
}
function maxErrorCount() {
  return Math.max(1, ...(errors.value?.byErrorType || []).map((item) => Number(item.errors || 0)));
}

function scheduleRefresh() {
  clearTimeout(refreshTimer);
  if (!automatic.value || !props.active || props.suspended || document.hidden) return;
  refreshTimer = setTimeout(() => void load(), Math.min(120000, 30000 * 2 ** Math.min(failures.value, 2)));
}
function cancelLoad() {
  clearTimeout(refreshTimer);
  clearTimeout(requestTimer);
  requestController?.abort();
  loadVersion++;
  loading.value = false;
}
async function load() {
  if (loading.value || !props.active || props.suspended || document.hidden) return;
  clearTimeout(refreshTimer);
  const version = ++loadVersion;
  const controller = new AbortController();
  requestController = controller;
  loading.value = true;
  error.value = '';
  requestTimer = setTimeout(() => controller.abort(),15000);
  const hours = Math.max(1,Math.ceil(windowMinutes.value/60));
  const [snapshot, nextTrends, nextErrors, nextInstances, nextJobs, nextLifecycle] = await Promise.allSettled([
    props.api.monitorSnapshot(controller.signal),
    props.api.monitorTrends(hours, granularity.value, controller.signal, windowMinutes.value),
    props.api.monitorErrors(hours, controller.signal, windowMinutes.value),
    props.api.monitorInstances(controller.signal),
    props.api.monitorJobs(24, controller.signal),
    props.api.monitorLifecycle(24, controller.signal)
  ]);
  if (version !== loadVersion) return;
  clearTimeout(requestTimer);
  sectionErrors.value = [];
  if (snapshot.status === 'fulfilled') instanceMetrics.value = snapshot.value.instanceMetrics;
  else sectionErrors.value.push('实例资源');
  if (nextTrends.status === 'fulfilled') trends.value = nextTrends.value;
  else sectionErrors.value.push('调用指标与趋势');
  if (nextErrors.status === 'fulfilled') errors.value = nextErrors.value;
  else sectionErrors.value.push('失败分布');
  if (nextInstances.status === 'fulfilled') serviceInstances.value = nextInstances.value;
  else sectionErrors.value.push('服务实例列表');
  if (nextJobs.status === 'fulfilled') jobs.value = nextJobs.value;
  else sectionErrors.value.push('后台作业');
  if (nextLifecycle.status === 'fulfilled') lifecycle.value = nextLifecycle.value;
  else sectionErrors.value.push('生命周期');
  if (sectionErrors.value.length) {
    failures.value++;
    error.value = `${sectionErrors.value.join('、')}刷新失败。已有数据保留，窗口及统计时间以区块标注为准；未取得的数据不代表 0。`;
  } else failures.value = 0;
  loading.value = false;
  lastLoadAt = Date.now();
  emit('refreshed');
  scheduleRefresh();
}
function onVisibility() {
  if (document.hidden) cancelLoad();
  else resume();
}
function resume() {
  if (!props.active || props.suspended || document.hidden) return;
  if (!trends.value || Date.now()-lastLoadAt >= 30000) void load();
  else scheduleRefresh();
}
function changeWindow() {
  if (windowMinutes.value <= 60) granularity.value='minute';
  else if (granularity.value === 'minute') granularity.value='hour';
  void load();
}
watch(automatic, scheduleRefresh);
watch([() => props.active, () => props.suspended], () => {
  if (!props.active || props.suspended) cancelLoad();
  else resume();
});
onMounted(() => {
  document.addEventListener('visibilitychange', onVisibility);
  void load();
});
onUnmounted(() => {
  cancelLoad();
  document.removeEventListener('visibilitychange', onVisibility);
});
</script>

<template>
  <section class="operations-monitor">
    <div class="monitor-toolbar">
      <div class="monitor-heading">
        <div class="monitor-heading-icon"><Activity :size="18" aria-hidden="true" /></div>
        <div><h2>生成服务监控</h2><p>{{ windowLabel }} · 北京时间 · 全局业务数据</p></div>
      </div>
      <div class="monitor-controls">
        <label class="sr-only" for="monitor-window">监控时间窗口</label>
        <select id="monitor-window" v-model.number="windowMinutes" class="select" :disabled="loading || suspended" @change="changeWindow"><option :value="5">近 5 分钟</option><option :value="30">近 30 分钟</option><option :value="60">近 1 小时</option><option :value="360">近 6 小时</option><option :value="1440">近 24 小时</option><option :value="4320">近 3 天</option><option :value="10080">近 7 天</option></select>
        <label class="sr-only" for="monitor-granularity">趋势粒度</label>
        <select id="monitor-granularity" v-model="granularity" class="select" :disabled="loading || suspended" @change="load"><option v-if="windowMinutes<=60" value="minute">按分钟</option><option value="hour">按小时</option><option value="day">按天</option></select>
        <label class="monitor-auto"><input v-model="automatic" type="checkbox">每 30 秒刷新</label>
        <button class="btn" :disabled="loading || suspended" aria-label="刷新监控" @click="load"><RefreshCw :size="15" :class="{ 'spin-icon': loading }" aria-hidden="true" /><span>{{ loading ? '刷新中' : '刷新' }}</span></button>
      </div>
    </div>

    <div class="monitor-freshness" role="status"><span :class="['monitor-freshness-dot',{'is-warning':!!error}]"></span><span>{{ suspended?'操作期间已暂停刷新':loading?'正在刷新':error?'部分数据未更新':automatic?'自动刷新已开启':'手动刷新模式' }}</span><time>统计时间 {{ observed(trends?.observedAt) }}</time></div>
    <div v-if="error" class="notice danger-notice monitor-error" role="alert">{{ error }} <button class="link" :disabled="loading || suspended" @click="load">重试</button></div>

    <div class="monitor-kpis" :aria-busy="loading">
      <article class="monitor-kpi">
        <div class="monitor-kpi-label"><span class="monitor-kpi-icon tone-blue"><Image :size="17" aria-hidden="true" /></span><span>生成任务总量</span></div>
        <strong>{{ count(taskCount) }}</strong><small>按任务创建时间 · 不含重试次数</small>
      </article>
      <article class="monitor-kpi">
        <div class="monitor-kpi-label"><span class="monitor-kpi-icon tone-teal"><Zap :size="17" aria-hidden="true" /></span><span>上游调用总量</span></div>
        <strong>{{ count(requestCount) }}</strong><small>主备尝试 · 未结束 {{ summary ? count(summary.requests - summary.completed) : '—' }}</small>
      </article>
      <article class="monitor-kpi">
        <div class="monitor-kpi-label"><span class="monitor-kpi-icon tone-green"><ShieldCheck :size="17" aria-hidden="true" /></span><span>调用成功率</span></div>
        <strong>{{ successRate }}</strong><small>成功 {{ count(summary?.successes) }} / 已完成 {{ count(summary?.completed) }}</small>
      </article>
      <article class="monitor-kpi">
        <div class="monitor-kpi-label"><span class="monitor-kpi-icon tone-amber"><Clock3 :size="17" aria-hidden="true" /></span><span>P95 响应时延</span></div>
        <strong :title="summary?.p95_ms == null?'无有效样本':`${summary.p95_ms} ms`">{{ p95 }}</strong><small>P50 {{ p50 }} · 上游完成样本</small>
      </article>
    </div>

    <div class="message-volume"><MessagesSquare :size="17" aria-hidden="true"/><span>消息总量</span><span>产生 <strong>{{ count(summary?.outboxMessages) }}</strong></span><span>接收 <strong>{{ count(summary?.inboxMessages) }}</strong></span><small>当前窗口累计 · 消息数与任务数分别统计</small></div>

    <div class="monitor-charts-grid">
      <section class="monitor-chart-panel" aria-labelledby="monitor-volume-title">
        <div class="monitor-section-head"><div><h3 id="monitor-volume-title">调用量与失败量</h3><p>上游尝试次数 · {{ windowLabel }}</p></div><span class="monitor-panel-summary">失败 <strong>{{ count(errorCount) }}</strong></span></div>
        <MonitorLineChart id="monitor-volume" title="上游调用量与失败量" :buckets="buckets" :series="volumeSeries" :granularity="trends?.granularity" :loading="loading"/>
        <div class="monitor-chart-note">已完成但结果不明 {{ count(unknownResults) }} · 不计入成功或失败</div>
      </section>
      <section class="monitor-chart-panel" aria-labelledby="monitor-quality-title">
        <div class="monitor-section-head"><div><h3 id="monitor-quality-title">{{ qualityMetric==='latency'?'上游响应时延':'调用成功率趋势' }}</h3><p>{{ qualityMetric==='latency'?'P50 / P95 · 不含排队与审核耗时':'成功尝试 ÷ 已完成尝试 · 无完成样本处断线' }}</p></div><div class="monitor-chart-switch" role="group" aria-label="调用质量指标"><button :aria-pressed="qualityMetric==='latency'" @click="qualityMetric='latency'">时延</button><button :aria-pressed="qualityMetric==='success'" @click="qualityMetric='success'">成功率</button></div></div>
        <MonitorLineChart id="monitor-quality" :title="qualityMetric==='latency'?'P50 与 P95 上游响应时延':'调用成功率趋势'" :buckets="buckets" :series="qualitySeries" :unit="qualityMetric==='latency'?'ms':'percent'" :granularity="trends?.granularity" :loading="loading"/>
        <div class="monitor-chart-note">{{ qualityMetric==='latency'?'按每个时间桶的有效原始样本计算，未采集处断线。':'未结束调用不进入分母；3xx 等未知结果不计为成功。' }}</div>
      </section>
      <section class="monitor-chart-panel" aria-labelledby="monitor-messages-title">
        <div class="monitor-section-head"><div><h3 id="monitor-messages-title">消息流转趋势</h3><p>Outbox 产生 / Inbox 接收 · {{ windowLabel }}</p></div><MessagesSquare :size="18" class="monitor-panel-icon" aria-hidden="true"/></div>
        <MonitorLineChart id="monitor-messages" title="消息产生与接收数量" :buckets="buckets" :series="messageSeries" :granularity="trends?.granularity" :loading="loading"/>
        <div class="monitor-chart-note">消息可能跨时间窗口流转，两条曲线的差值不直接代表积压。</div>
      </section>
      <section class="monitor-errors-panel" aria-labelledby="monitor-errors-title">
        <div class="monitor-section-head"><div><h3 id="monitor-errors-title">失败分布与节点表现</h3><p>统计于 {{ observed(errors?.observedAt) }}{{ sectionErrors.includes('失败分布')?' · 刷新失败，保留旧值':'' }}</p></div><span class="error-total"><AlertTriangle :size="15" aria-hidden="true"/>失败分析</span></div>
        <div v-if="errors?.byErrorType?.length" class="error-breakdown">
          <div v-for="item in errors.byErrorType" :key="String(item.error_type)" class="error-row"><div class="error-row-label"><span :title="String(item.error_type)">{{ formatErrorName(item.error_type) }}</span><strong>{{ count(item.errors) }}</strong></div><div class="error-track"><i :style="{width:`${Number(item.errors||0)/maxErrorCount()*100}%`}"></i></div></div>
        </div>
        <div v-else class="monitor-errors-empty"><ShieldCheck :size="22" aria-hidden="true"/><span>{{ errors?'当前窗口没有失败记录':loading?'正在读取失败分布':'未取得失败分布，请重试' }}</span></div>
        <div v-if="errors?.byNode?.length" class="node-breakdown">
          <div class="node-breakdown-head"><strong>节点</strong><span>调用 / 失败</span><span>成功率</span><span>P95</span></div>
          <div v-for="node in errors.byNode" :key="String(node.node_role)"><span>{{ node.node_role==='primary'?'主节点':node.node_role==='backup'?'备用节点':String(node.node_role||'未知节点') }}</span><span>{{ count(node.requests) }} / {{ count(node.errors) }}</span><span>{{ displaySample(sampleRate(node.successes,node.completed),'percent') }}</span><span>{{ displaySample(sampleNumber(node.p95_ms),'ms') }}</span></div>
        </div>
      </section>
    </div>

    <section class="runtime-overview" aria-labelledby="runtime-overview-title">
      <div class="monitor-section-head"><div><h3 id="runtime-overview-title"><Server :size="16" aria-hidden="true"/>服务运行状态</h3><p>进程指标 · 全局业务统计不按实例重复累加</p></div><span v-if="instanceMetrics?.instance" class="instance-badge">{{ instanceMetrics.instance.instanceId || 'admin-api' }}</span></div>
      <div v-if="instanceMetrics?.instance" class="runtime-metrics">
        <div><span>JVM 堆内存</span><strong>{{ formatBytes(instanceMetrics.instance.heapUsedBytes) }}</strong><small>上限 {{ formatBytes(instanceMetrics.instance.heapMaxBytes) }}</small></div>
        <div><span>JVM 非堆</span><strong>{{ formatBytes(instanceMetrics.instance.nonHeapUsedBytes) }}</strong><small>类元数据与代码缓存</small></div>
        <div><span>线程数</span><strong>{{ instanceMetrics.instance.threadCount ?? '—' }}</strong><small>当前实例</small></div>
        <div><span>进程 CPU</span><strong>{{ formatPercent(instanceMetrics.instance.processCpuLoad) }}</strong><small>{{ instanceMetrics?.status === 'stale' ? '采样已过期' : instanceMetrics?.status === 'disabled' ? '采集已关闭' : '最近一次采样' }}</small></div>
        <div><span>GC 累计耗时</span><strong>{{ instanceMetrics.instance.gcCollectionTimeMs == null ? '—' : `${instanceMetrics.instance.gcCollectionTimeMs} ms` }}</strong><small>累计 {{ instanceMetrics.instance.gcCollectionCount ?? '—' }} 次</small></div>
        <div><span>已加载类</span><strong>{{ instanceMetrics.instance.loadedClassCount ?? '—' }}</strong><small>当前实例</small></div>
        <div><span>实例样本</span><strong>{{ instanceMetrics.sampleCount }}</strong><small>{{ instanceMetrics.persistence === 'available' ? '已持久化' : '仅当前进程' }}</small></div>
      </div>
      <div v-else class="monitor-runtime-empty"><Gauge :size="17" aria-hidden="true"/>{{ instanceMetrics?.status === 'disabled' ? '实例资源采集已关闭' : instanceMetrics?.status === 'empty' ? '等待首次采样' : '实例资源数据暂不可用' }}</div>
      <div v-if="serviceInstances?.status === 'unavailable'" class="instance-storage-note">多实例历史未接入存储；当前只展示本实例采样。</div>
      <div v-else-if="serviceInstances?.instances.length" class="service-instance-grid">
        <article v-for="instance in serviceInstances.instances" :key="String(instance.instance_id)" class="service-instance-card">
          <div><strong>{{ serviceLabel(String(instance.instance_id || '')) }}</strong><span class="instance-badge">{{ instance.instance_id }}</span></div>
          <span>堆 {{ formatBytes(instance.heap_used_bytes) }} / {{ formatBytes(instance.heap_max_bytes) }}</span>
          <span>CPU {{ formatPercent(instance.process_cpu_load) }} · 线程 {{ instance.thread_count ?? '—' }}</span>
          <span class="status" :class="instance.status === 'current' ? 'ok' : 'wait'">{{ instance.status === 'current' ? '采样正常' : instance.status === 'stale' ? '采样过期' : '采样时间未知' }}</span>
          <small>采样 {{ instance.observed_at ? new Date(String(instance.observed_at)).toLocaleTimeString('zh-CN') : '—' }}</small>
        </article>
      </div>
      <div v-else-if="serviceInstances?.status === 'available'" class="instance-storage-note">最近 24 小时没有服务实例采样；无法据此判断服务正常。</div>
    </section>
    <section class="runtime-overview job-runs" aria-labelledby="job-runs-title">
      <div class="monitor-section-head"><div><h3 id="job-runs-title"><Activity :size="16" aria-hidden="true"/>后台作业运行证据</h3><p>最近 24 小时 · 只展示作业记录，不由页面刷新触发作业</p></div><span class="instance-badge">{{ jobs?.status === 'available' ? `${jobs.jobs.length} 条记录` : '未接入' }}</span></div>
      <div v-if="jobs?.status === 'available' && jobs.jobs.length" class="job-run-table table-wrap"><table><thead><tr><th>服务</th><th>作业</th><th>开始时间</th><th>状态</th><th>耗时</th><th>错误摘要</th></tr></thead><tbody><tr v-for="(job,index) in jobs.jobs" :key="`${job.started_at}-${index}`"><td>{{ job.service_name || '—' }}</td><td class="mono">{{ job.job_name || '—' }}</td><td>{{ observed(String(job.started_at || '')) }}</td><td><span class="status" :class="job.status === 'succeeded' ? 'ok' : job.status === 'failed' ? 'fail' : 'wait'">{{ job.status === 'succeeded' ? '成功' : job.status === 'failed' ? '失败' : '运行中' }}</span></td><td>{{ job.duration_ms == null ? '—' : `${job.duration_ms} ms` }}</td><td class="job-error">{{ job.error_summary || '—' }}</td></tr></tbody></table></div>
      <div v-else class="monitor-runtime-empty"><Gauge :size="17" aria-hidden="true"/>{{ jobs?.status === 'unavailable' ? '后台作业记录尚未接入存储' : loading ? '正在读取作业记录' : '暂无作业运行记录' }}</div>
    </section>
    <section class="runtime-overview job-runs" aria-labelledby="lifecycle-title">
      <div class="monitor-section-head"><div><h3 id="lifecycle-title"><Activity :size="16" aria-hidden="true"/>任务生命周期</h3><p>最近 24 小时 · 数据库状态变更事件 · 不修改任务</p></div><span class="instance-badge">{{ lifecycle?.status === 'available' ? `${lifecycle.events.length} 条事件` : '未接入' }}</span></div>
      <div v-if="lifecycle?.status === 'available' && lifecycle.events.length" class="job-run-table table-wrap"><table><thead><tr><th>任务</th><th>原状态</th><th>新状态</th><th>发生时间</th><th>来源</th></tr></thead><tbody><tr v-for="(event,index) in lifecycle.events" :key="`${event.id || event.occurred_at}-${index}`"><td class="mono">{{ event.task_id || '—' }}</td><td>{{ event.from_status || '新建' }}</td><td><span class="status info">{{ event.to_status || '—' }}</span></td><td>{{ observed(String(event.occurred_at || '')) }}</td><td>{{ event.source || '—' }}</td></tr></tbody></table></div>
      <div v-else class="monitor-runtime-empty"><Gauge :size="17" aria-hidden="true"/>{{ lifecycle?.status === 'unavailable' ? '任务生命周期事件尚未接入存储' : loading ? '正在读取生命周期事件' : '暂无状态变更事件' }}</div>
    </section>
  </section>
</template>
