<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue';
import { AdminApiError } from '../admin-api';
import type { AdminGenerationTaskRow } from '../../../../packages/api-contract/src/index';

const props = defineProps<{
  task: AdminGenerationTaskRow;
  allowed: boolean;
  canRetry: boolean;
  retry: (taskId:string,revision:number) => Promise<{taskId:string;status:'queued';revision:number}>;
  loading: boolean;
  release: (taskId: string, decision: {userId: string; points: number; reason: string}) =>
    Promise<{taskId: string; releasedPoints: number; status: string}>;
}>();
const emit = defineEmits<{ refresh: [id:string,quiet?:boolean]; released: [taskId: string, points: number, recovered:boolean] }>();
const dialog = ref<HTMLDialogElement>();
const reasonInput = ref<HTMLTextAreaElement>();
const trigger = ref<HTMLButtonElement>();
const reason = ref('');
const saving = ref(false);
const error = ref('');
const pending = computed(() => props.task.status === 'reconciliation_required');
const fetching = ref(false);
const retryError = ref('');
const sentRevision = ref<number>();
const status = computed(() => props.task.download_state);
const retrieving = computed(() => pending.value && !!status.value && !['downloaded','expired'].includes(status.value));
const queued = computed(() => sentRevision.value !== undefined && sentRevision.value === props.task.download_revision);
const retryReady = computed(() => retrieving.value && props.canRetry && props.task.can_retry_download
  && props.task.download_revision != null && !fetching.value && !queued.value && !props.loading && !retryError.value);
const progress = computed(() => {
  if (queued.value || status.value==='queued') return '重取已排队';
  if (status.value==='fetching') return '正在取回原图';
  if (status.value==='downloaded') return '图片已保存，正在核对';
  if (status.value==='expired' || props.task.reconciliation_due) return '取图窗口已结束';
  if (status.value==='received') return '已收到图片链接';
  return props.task.download_next_at ? '等待自动重取' : '自动重取已结束';
});
watch(() => [props.task, props.loading], (_, __, cleanup) => {
  if (!pending.value || !status.value || props.loading || retryError.value || props.task.reconciliation_issue) return;
  const { id, download_next_at, reconciliation_deadline } = props.task;
  const due = Date.parse(download_next_at || reconciliation_deadline || '');
  const delay = status.value==='waiting' && Number.isFinite(due)
    ? Math.max(3000,Math.min(60000,due-Date.now()+1500)) : 3000;
  const timer = window.setTimeout(() => emit('refresh',id,true),delay);
  cleanup(() => window.clearTimeout(timer));
}, {immediate:true});
function refresh() {
  retryError.value='';
  emit('refresh',props.task.id);
}
async function retryDownload() {
  const {id,download_revision: revision}=props.task;
  if (!retryReady.value || revision==null) return;
  fetching.value=true;
  retryError.value='';
  try {
    const result=await props.retry(id,revision);
    if (result.taskId!==id || result.status!=='queued' || result.revision!==revision+1)
      throw new Error('Invalid download receipt');
    sentRevision.value=revision;
    emit('refresh',id,true);
  } catch (failure) {
    const code=failure instanceof AdminApiError ? failure.status : 0;
    retryError.value=code===403 ? '当前账号没有生成管理写权限。'
      : code===409 ? '取图状态已变化或已到期，请刷新状态。' : '重取请求未确认，请刷新状态后核对。';
  } finally { fetching.value=false; }
}
const amount = computed(() => Number(props.task.reserved_points));
const actionable = computed(() => props.allowed && !retrieving.value && status.value!=='downloaded' && !props.loading && pending.value
  && props.task.reconciliation_due === true && (props.task.actual_image_count === 0 || !!props.task.per_image)
  && Number.isSafeInteger(amount.value) && amount.value > 0 && props.task.charged_points === 0);
const overdue = computed(() => Math.max(0, Math.floor((Date.now() - Date.parse(props.task.reconciliation_deadline || '')) / 60000)) || 0);
const issue = computed(() => {
  const code = props.task.reconciliation_issue;
  return code === 'storage' ? '暂时无法读取存储，系统将自动复查。'
    : code === 'ledger' ? '额度流水不一致，请先核对原预占和分摊。'
    : code === 'unit' ? '本张受理或转存状态待确认，预占不会自动释放。请核对渠道记录。'
    : code === 'assets' ? '存在图片或不完整的文件，请先核对存储。' : '';
});
const time = (value?: string | null) => value && Number.isFinite(Date.parse(value))
  ? new Date(value).toLocaleString('zh-CN',{hour12:false}) : '—';
async function open() {
  if (!actionable.value) return;
  reason.value = error.value = '';
  dialog.value?.showModal();
  await nextTick();
  reasonInput.value?.focus();
}
function close() {
  if (!saving.value) dialog.value?.close();
}
async function confirmRelease() {
  if (!actionable.value || saving.value || error.value || !reason.value.trim()) return;
  const { id, user_id } = props.task;
  const points = amount.value;
  saving.value = true;
  error.value = '';
  try {
    const result = await props.release(id,{userId:user_id,points,reason:reason.value.trim()});
    const recovered=!!props.task.per_image && ['reviewing','succeeded','partially_succeeded','rejected'].includes(result?.status);
    if (result?.taskId !== id || (!recovered && (result.releasedPoints !== points || result.status !== 'failed')))
      throw new Error('Unexpected release receipt');
    dialog.value?.close();
    emit('released',id,result.releasedPoints,recovered);
  } catch (err) {
    const status = err instanceof AdminApiError ? err.status : 0;
    error.value = status === 403 ? '需要生成管理和额度管理的写权限。'
      : status === 409 ? '任务状态、图片或账目已变化。请关闭弹窗并刷新详情。'
      : status === 503 ? '存储暂不可用，无法确认是否有图片。请稍后刷新核对。'
      : '暂时无法确认处理结果，请关闭弹窗并刷新详情，避免重复操作。';
  } finally { saving.value = false; }
}
</script>

<template>
  <section v-if="pending || task.reconciliation_resolution" class="reconcile-card" aria-label="预占核对">
    <template v-if="pending">
      <header><strong>预占中 {{ amount }} 点</strong><button class="link" type="button" :disabled="loading || saving || fetching" @click="refresh">刷新状态</button></header>
      <div v-if="status" class="download-panel">
        <div class="download-info" role="status" aria-live="polite">
          <strong>{{ progress }}</strong>
          <span>自动 {{ task.download_auto_tries ?? 0 }}/3 次 · 手动 {{ task.download_manual_tries ?? 0 }}/2 次</span>
        </div>
        <p v-if="task.download_next_at && !queued && !task.reconciliation_due">下次自动重取：{{ time(task.download_next_at) }}</p>
        <p v-if="retrieving">取图截止：{{ time(task.reconciliation_deadline) }}</p>
        <p>只下载原图，不会重新生成。按审核通过的张数扣点，未交付部分释放预占。</p>
        <template v-if="retrieving && !task.reconciliation_due">
          <p v-if="!canRetry">重新取图需要生成管理写权限。</p>
          <p v-else-if="(task.download_manual_tries ?? 0) >= 2 && status==='waiting'">手动重取次数已用完。</p>
          <button v-else class="btn primary" type="button" :disabled="!retryReady" @click="retryDownload">
            {{ fetching ? '正在提交…' : queued || status==='queued' ? '已排队' : status==='fetching' ? '正在取图…' : '重新取图' }}
          </button>
        </template>
        <p v-if="retryError" role="alert">{{ retryError }}</p>
      </div>
      <template v-else>
        <p v-if="task.reconciliation_deadline">{{ task.reconciliation_due ? '已到核对期限' : task.per_image?'可人工核对时间':'预计核对完成' }}　{{ time(task.reconciliation_deadline) }}</p>
        <p v-else>历史任务，需人工确认是否已交付。</p>
        <p v-if="task.reconciliation_deadline && task.reconciliation_due">{{ overdue ? '已超期 ' + overdue + ' 分钟，' : '' }}系统会继续核对。</p>
        <p v-if="!loading">未保存可用的图片链接，无法重新取图。请核对渠道记录。</p>
      </template>
      <p v-if="issue" role="status">{{ issue }}</p>
      <template v-if="!retrieving && status!=='downloaded'">
      <p v-if="!allowed">释放预占需要生成管理和额度管理的写权限。</p>
      <p v-else-if="task.actual_image_count && !task.per_image">任务已有图片，不能直接释放。</p>
      <button v-else-if="task.reconciliation_due" ref="trigger" class="btn" type="button" :disabled="!actionable || saving" @click="open">{{task.per_image?'核对未交付的图片':'确认无结果并释放'}}</button>
      </template>
    </template>
    <template v-else>
      <strong>{{ task.reconciliation_resolution === 'recovered' ? '已恢复图片并提交审核' : '已释放 ' + task.released_points + ' 点' }}</strong>
      <p>{{ task.reconciliation_operator || '系统自动核对' }} · {{ time(task.reconciliation_resolved_at) }}</p>
      <p>{{ task.reconciliation_reason }}</p>
    </template>
    <dialog ref="dialog" aria-labelledby="releaseTitle" @cancel.prevent="close" @close="trigger?.focus()">
      <form @submit.prevent="confirmRelease">
        <h3 id="releaseTitle">{{task.per_image?'确认已核对未交付的图片？':'确认释放 '+amount+' 点？'}}</h3>
        <p>{{ task.operator_email || task.user_nickname || task.user_id }} · {{ time(task.created_at) }}</p>
        <p v-if="task.per_image">请确认未取得结果的图片确实未交付。系统会复核已保存的图片并提交审核，按通过张数结算。未发部分不再发送；无结果时退回全部 {{ amount }} 点。此操作会记录在审计中。</p>
        <p v-else>请确认用户未收到图片。任务将标记为失败，预占点数恢复可用。此操作会记录在审计中。</p>
        <label for="releaseReason">核对依据</label>
        <textarea id="releaseReason" ref="reasonInput" v-model="reason" class="input" maxlength="300" required rows="3" :disabled="saving" placeholder="简述已核实的结果，请勿输入密钥或私人信息"></textarea>
        <p v-if="error" role="alert">{{ error }}</p>
        <footer>
          <button class="btn" type="button" :disabled="saving" @click="close">取消</button>
          <button class="btn primary" type="submit" :disabled="!actionable || saving || !reason.trim() || !!error">{{ saving ? '核对中…' : task.per_image ? '确认核对结果' : '确认释放 ' + amount + ' 点' }}</button>
        </footer>
      </form>
    </dialog>
  </section>
</template>

<style scoped>
.reconcile-card { flex: none; margin: 12px 16px; padding: 14px; border: 1px solid var(--line, #cad8d5); border-radius: 10px; font-size: 13px; line-height: 1.55; overflow-wrap: anywhere; }
.reconcile-card header, .reconcile-card footer { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; }
.reconcile-card p { margin: 6px 0; color: var(--muted); }
.download-panel { margin-top: 10px; padding-top: 10px; border-top: 1px solid var(--line, #cad8d5); }
.download-info { display: flex; align-items: baseline; justify-content: space-between; gap: 4px 12px; flex-wrap: wrap; }
.download-info span { color: var(--muted); font-variant-numeric: tabular-nums; }
.download-panel .btn { margin-top: 4px; min-width: 96px; }
.download-panel .btn:disabled { opacity: .62; cursor: default; }
.reconcile-card dialog { margin: auto; padding: 0; color: inherit; background: var(--surface, white); width: min(428px, calc(100vw - 28px)); border: 1px solid var(--line, #cad8d5); border-radius: 14px; box-shadow: 0 18px 60px #0003; }
.reconcile-card dialog::backdrop { background: rgb(11 21 31 / 48%); }
.reconcile-card form { display: grid; gap: 8px; padding: clamp(16px, 4vw, 24px); }
.reconcile-card h3 { font-size: 18px; margin: 0; }
.reconcile-card textarea.input { width: 100%; resize: vertical; height: auto; line-height: 1.5; padding: 10px; font: inherit; }
.reconcile-card [role=alert] { color: var(--danger, #bb3434); }
.reconcile-card footer { justify-content: flex-end; margin-top: 8px; }
.reconcile-card :is(button, textarea):focus-visible { outline: 2px solid var(--admin-accent); outline-offset: 2px; }
@media (pointer:coarse) { .reconcile-card button { min-height: 44px; } }
</style>
