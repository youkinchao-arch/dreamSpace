<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import type { AdminGenerationAssetRow, AdminGenerationTaskRow, VideoEvent, VideoReconciliationInput, VideoStage } from '../../../../packages/api-contract/src/index';
import { AdminApiError, type createAdminApi } from '../admin-api';
import { fileSummary } from '../image-spec';
import { groupVideoEvents } from '../review-workspace';

const props=defineProps<{
  task:AdminGenerationTaskRow; asset?:AdminGenerationAssetRow; reviewer:boolean; resolver:boolean;
  api:Pick<ReturnType<typeof createAdminApi>,'videoEvents'|'resolveVideo'|'previewVideo'|'reviewAsset'>;
}>();
const emit=defineEmits<{refresh:[message:string,id:string]}>();
const stages:Record<VideoStage,string>={queued:'排队',submitting:'提交中',polling:'制作中',saving:'保存中',
  manual:'待核对',reviewing:'待审核',approved:'审核通过',rejected:'已拒绝',failed:'失败'};
const actions:Record<string,string>={reserve:'预占入队',claim:'领取任务',attention:'需核对',release:'释放预占',accepted:'已受理',
  unaccepted:'未受理',located:'定位成片',wait:'等待结果',inspected:'媒体已校验',retry_storage:'等待转存',
  stored:'保存成功',poll:'继续查单',save:'重试转存',confirm_failed:'核实未交付',review:'人工审核',late:'迟到回执',
  auto_approve:'按审核策略自动通过'};
function eventLabel(e:VideoEvent){
  if(e.action==='claim'){
    if(e.stage==='polling')return '查询原单';
    if(e.stage==='saving')return '取片与校验';
    if(e.stage==='submitting')return '开始提交';
  }
  return actions[e.action]||e.action;
}
const events=ref<VideoEvent[]>([]), eventsFailed=ref(false), loading=ref(false), busy=ref(false);
const eventGroups=computed(()=>groupVideoEvents(events.value));
const eventsLoading=ref(false);
let historyVersion=0;
const player=ref(''), error=ref(''), ready=ref(false), reason=ref(''), evidence=ref('');
const controller=new AbortController();
type Choice=VideoReconciliationInput['action']|'approve'|'reject';
const choice=ref<Choice>();
const labels:Record<Choice,string>={approve:'通过审核',reject:'拒绝视频',poll:'继续查单',save:'重试转存',confirm_failed:'核实未交付并释放'};
const modal=ref<HTMLDialogElement>();
const frozen=computed(()=>['queued','running','reviewing','reconciliation_required'].includes(props.task.status) ? props.task.reserved_points : 0);
const time=(v?:string|null)=>v?new Date(v).toLocaleString('zh-CN',{hour12:false}):'—';
async function loadEvents(){
  const version=++historyVersion;
  eventsFailed.value=false;eventsLoading.value=true;events.value=[];
  try {
    const rows=await props.api.videoEvents(props.task.id);
    if(version===historyVersion)events.value=rows;
  } catch { if(version===historyVersion)eventsFailed.value=true; }
  finally { if(version===historyVersion)eventsLoading.value=false; }
}
watch(()=>[props.task.id,props.task.video_updated_at],loadEvents,{immediate:true});
onBeforeUnmount(()=>{historyVersion++;controller.abort();if(player.value)URL.revokeObjectURL(player.value);});
async function preview(){
  if(!props.asset || !props.reviewer || loading.value)return;
  loading.value=true; error.value=''; ready.value=false;
  if(player.value)URL.revokeObjectURL(player.value);
  player.value='';
  try {
    const blob=await props.api.previewVideo(props.asset,controller.signal);
    if(!controller.signal.aborted)player.value=URL.createObjectURL(blob);
  }catch {error.value='加载失败，请检查权限和网络后重试。';}
  finally{loading.value=false;}
}
function choose(value:Choice){
  error.value='';choice.value=value;modal.value?.showModal();
}
async function submit(){
  const {task,asset,api}=props, op=choice.value;
  if(!op||busy.value)return;
  busy.value=true;error.value='';
  try{
    if(op==='approve'||op==='reject'){
      if(!asset||!props.reviewer||!ready.value)return;
      await api.reviewAsset(asset.id,op==='approve',op==='reject'?reason.value.trim():undefined);
    }else{
      if(!props.resolver||!task.video_updated_at||!task.reserved_points)return;
      await api.resolveVideo(task.id,{action:op,userId:task.user_id,points:task.reserved_points,
        expectedUpdate:task.video_updated_at,reason:reason.value.trim(),evidence:evidence.value.trim()||undefined});
    }
    modal.value?.close();
    emit('refresh',op==='poll'||op==='save'?'已安排'+labels[op]+'，请刷新查看结果。':labels[op]+'已完成。',task.id);
  }catch(e){modal.value?.close();error.value=e instanceof AdminApiError?e.message:'操作结果无法确认，请刷新核对。';}
  finally{busy.value=false;}
}
</script>

<template>
<section class="video-review" aria-label="视频审核">
  <div class="vr-line"><strong>视频 · {{ stages[task.video_stage||'queued'] }}</strong>
    <button class="btn" :disabled="busy" @click="emit('refresh','',task.id)">刷新状态</button></div>
  <div class="vr-meta">
    <span>订单号 {{task.id}}</span><span>渠道号 {{task.channel_ref || '暂无'}}</span>
    <span>提交 {{time(task.submitted_at)}}</span><span>上次查询 {{time(task.last_polled_at)}} · 本轮查单 {{task.poll_count||0}} 次（仅查询进度）</span>
    <span v-if="task.result_expires_at && (task.video_stage==='saving' || task.video_stage==='manual')">转存地址截止 {{time(task.result_expires_at)}}</span><span>当前冻结 {{frozen}} 点</span>
  </div>
  <div v-if="task.video_issue && task.status!=='reconciliation_required' && task.status!=='failed'">{{task.video_issue}}</div>
  <template v-if="asset">
    <p v-if="asset.storage_deleted_at" class="meta">视频及封面已按保留规则清理。</p>
    <p v-else-if="asset.review_status==='rejected'" class="meta">审核未通过，视频不可播放。</p>
    <p v-else-if="!reviewer" class="meta">仅审核人员可查看视频。</p>
    <template v-else>
      <span class="meta">{{fileSummary(asset)}} · {{((asset.duration_ms||0)/1000).toFixed(1)}} 秒</span>
      <video v-if="player" :src="player" controls playsinline preload="metadata" aria-label="审核视频"
        @loadeddata="ready=true" @error="ready=false;error='无法播放，请确认浏览器支持 MP4 并重试。'"></video>
      <div class="vr-line" v-if="!player || (!ready && error)">
        <button class="btn" :disabled="loading" @click="preview">{{loading?'正在加载视频…':'加载视频'}}</button>
      </div>
      <slot v-if="asset.review_status==='approved'" />
      <template v-if="asset.review_status==='pending' && task.status==='reviewing'">
        <label>拒绝原因（拒绝时必填）<textarea class="input" v-model="reason" maxlength="300" rows="2" placeholder="请先查看成片，再作出审核决定"></textarea></label>
        <div class="vr-line">
          <button class="btn primary" :disabled="!ready||busy" @click="choose('approve')">审核通过 · 扣 {{frozen}} 点</button>
          <button class="btn" :disabled="!ready||!reason.trim()||busy" @click="choose('reject')">拒绝并释放</button>
        </div>
      </template>
    </template>
  </template>
  <template v-if="task.video_stage==='manual' && task.status==='reconciliation_required'">
    <p v-if="!resolver" class="meta">需同时具备生成管理和额度管理写权限，方可核定。</p>
    <template v-else>
      <span>请核对账号 {{task.user_id}}、冻结金额和渠道回执。未查明结果前保留冻结。</span>
      <label>处理原因<textarea v-model="reason" maxlength="300" class="input" rows="2" placeholder="仅填写脱敏结论"></textarea></label>
      <label>脱敏凭证编号（核实未交付时必填）<input class="input" v-model="evidence" maxlength="300" placeholder="例如内部工单号"></label>
      <div class="vr-line">
        <button v-if="task.can_poll" class="btn" :disabled="busy||!reason.trim()" @click="choose('poll')">继续查单</button>
        <button v-if="task.can_save" class="btn" :disabled="busy||!reason.trim()" @click="choose('save')">重试转存</button>
        <button class="btn" :disabled="busy||!reason.trim()||!evidence.trim()" @click="choose('confirm_failed')">核实未交付并释放</button>
      </div>
    </template>
  </template>
  <p v-if="error" role="alert" class="notice danger-notice">{{ error }}</p>
  <details><summary>处理记录<span v-if="!eventsLoading && !eventsFailed && events.length"> · 最近 {{events.length}} 条</span></summary>
    <p v-if="eventsLoading" role="status">正在加载处理记录…</p>
    <button v-else-if="eventsFailed" class="btn" @click="loadEvents">加载失败，重试</button>
    <p v-else-if="!events.length" class="meta">暂无处理记录。</p>
    <ol v-else><li v-for="(group,i) in eventGroups" :key="group[0].created_at+'-'+i">
      <span>{{time(group[0].created_at)}} · {{group[0].actor}} · {{group[0].role==='backup'?'备用':'主节点'}} V{{group[0].version}}</span>
      <details v-if="group.length>1">
        <summary>连续查单 · {{group.length}} 条进度记录</summary>
        <div class="vr-history" v-for="(item,n) in group" :key="n">
          {{time(item.created_at)}} · {{eventLabel(item)}} · {{stages[item.stage]}}
        </div>
      </details>
      <div v-else>{{eventLabel(group[0])}} · {{stages[group[0].stage]||group[0].stage}} {{group[0].reason}} {{group[0].evidence}}</div>
    </li></ol>
  </details>
  <dialog ref="modal" aria-labelledby="video-confirm" @cancel="busy && $event.preventDefault()">
    <template v-if="choice">
      <strong id="video-confirm">确认{{labels[choice]}}？</strong>
      <p v-if="choice==='approve'">用户将可播放和下载视频，实扣 {{frozen}} 点。</p>
      <p v-else-if="choice==='reject' || choice==='confirm_failed'">将关闭任务并释放 {{frozen}} 点。{{reason}} {{evidence}}</p>
      <p v-else>只处理原单，不重新发单。保存并校验成功后，若人工审核已关闭，将自动结算原冻结的 {{frozen}} 点；开启时保留冻结，等待人工审核。</p>
      <div class="vr-line"><button autofocus class="btn" :disabled="busy" @click="modal?.close()">取消</button>
        <button class="btn primary" :disabled="busy" @click="submit">{{busy?'提交中…':'确认'+labels[choice]}}</button></div>
    </template>
  </dialog>
</section>
</template>

<style scoped>
.video-review{display:grid;gap:12px;padding:16px;line-height:1.6;overflow-wrap:anywhere;min-width:0;grid-template-columns:minmax(0,1fr)}
.video-review strong{font-size:16px}
.vr-line,.vr-meta{display:flex;align-items:center;gap:8px 16px;flex-wrap:wrap}
.vr-meta{font-size:13px}
.video-review video{width:min(720px,100%);max-height:60vh;border-radius:12px;background:#111}
.video-review label{display:grid;gap:6px;max-width:640px;font-size:13px}
.video-review .input{height:auto;min-height:40px;width:100%;resize:vertical}
.video-review summary{cursor:pointer;padding:10px 0}
.video-review summary:focus-visible{outline:2px solid currentColor;outline-offset:-2px;border-radius:6px}
.video-review .vr-history{padding:4px 12px;border-left:2px solid var(--admin-border);font-variant-numeric:tabular-nums}
.video-review label,.video-review .input,.video-review .vr-meta>*{min-width:0}
.video-review ol{margin:0;padding:0;list-style:none;max-height:320px;overflow:auto}
.video-review li{border-top:1px solid var(--admin-border);padding:8px 0;font-size:13px}
.video-review li span{font-size:12px;opacity:.8}
.video-review dialog{border:1px solid var(--admin-border);border-radius:16px;padding:20px;width:min(400px,90vw);color:var(--admin-text);background:var(--admin-panel,#fff)}
:global(.admin-dark) .video-review dialog{background:#192437}
.video-review dialog::backdrop{background:#10182777}
@media(max-width:760px){.video-review .btn,.video-review summary{min-height:44px}}
</style>
