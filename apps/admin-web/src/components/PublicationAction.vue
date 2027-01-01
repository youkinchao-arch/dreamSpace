<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { AlertCircle, X } from 'lucide-vue-next';
import { AdminApiError, type createAdminApi } from '../admin-api';
import { operationId, type Media, type Publication, type PublicationChange, type PublicationDirectory, type PublicationReceipt } from '../model-drafts';

type Action = Exclude<PublicationChange['action'],'publish'>;
const props=defineProps<{api:ReturnType<typeof createAdminApi>;media:Media;directory:PublicationDirectory;entry:Publication;action:Action}>();
const emit=defineEmits<{close:[];saved:[result:PublicationReceipt];stale:[]}>();
const dialog=ref<HTMLDialogElement>();
const errorBox=ref<HTMLElement>();
const replacement=ref('');
const role=ref<'primary'|'backup'>('primary');
const busy=ref(false);
const stale=ref(false);
const unknown=ref(false);
const error=ref('');
const titles:Record<Action,string>={default:'设为默认',enable:'重新启用',disable:'停用模型',revoke:'撤销节点凭据',archive:'删除模型'};
const removes=computed(()=>props.action==='disable'||props.action==='revoke');
const alternatives=computed(()=>removes.value&&props.directory.defaultId===props.entry.id
  ? props.directory.items.filter(e=>e.id!==props.entry.id&&e.enabled) : []);
const last=computed(()=>removes.value&&!props.directory.items.some(e=>e.id!==props.entry.id&&e.enabled));
let attempt:PublicationChange|undefined;
watch([replacement,role],()=>{attempt=undefined;});
function dismiss() { if(!busy.value) { dialog.value?.close(); emit('close'); } }
async function submit() {
  if(busy.value||stale.value||(alternatives.value.length>0&&!replacement.value)) return;
  error.value='';
  const request=attempt??={requestId:operationId(),expectedRevision:props.directory.revision,expectedVersion:props.entry.version,
    action:props.action,replacementId:replacement.value||undefined,role:props.action==='revoke'?role.value:undefined};
  busy.value=true;
  try {
    const data=await props.api.changePublication(props.entry.id,request,props.media);
    if(!data?.id||data.id!==props.entry.id||data.version!==props.entry.version)
      throw new AdminApiError(0,'未收到操作回执。');
    emit('saved',data);
  } catch(e) {
    stale.value=e instanceof AdminApiError&&e.status===409;
    unknown.value=!(e instanceof AdminApiError)||e.status===0||e.status>=500;
    error.value=unknown.value?'未收到操作回执。可沿用本次请求核对结果。':e instanceof Error?e.message:'操作未完成。';
  } finally {
    busy.value=false;
    if(error.value) nextTick(()=>errorBox.value?.focus());
  }
}
onMounted(()=>dialog.value?.showModal());
onBeforeUnmount(()=>dialog.value?.close());
</script>

<template>
  <dialog ref="dialog" class="model-pop md-action-dialog" aria-labelledby="publication-action-title" @cancel.prevent="dismiss">
    <header class="md-head"><div><h2 id="publication-action-title">{{titles[action]}}</h2><p>{{entry.name}} · 版本 V{{entry.version}}</p></div>
      <button type="button" class="md-close" aria-label="关闭操作" :disabled="busy" @click="dismiss"><X/></button>
    </header>
    <form class="md-action-form" @submit.prevent="submit">
      <div class="md-scroll md-stack">
        <p v-if="action==='default'">新会话将优先使用此模型。用户已经选择的模型和已受理任务保持原设置。</p>
        <p v-else-if="action==='enable'">将按已发布的 V{{entry.version}} 接收新任务。未发布的草稿修改不会生效。</p>
        <div v-else-if="action==='archive'" class="md-alert">
          <AlertCircle/><div>从已发布目录中移除模型及关联草稿，用户将不能新建任务。当前 {{entry.inFlight}} 笔未完成任务继续按原版本处理，历史订单、流水和发布记录保留。
          <p v-if="entry.pendingChanges">此模型还有未发布的修改，也将一起移出草稿列表。</p>
          <p>删除后不能在列表直接恢复。若只需暂时关闭，请使用「停用」。</p></div>
        </div>
        <template v-else>
          <p v-if="action==='disable'">停用后用户不能再选此模型，当前 {{entry.inFlight}} 笔未完成任务继续按受理版本处理。</p>
          <template v-else>
            <div class="md-alert"><AlertCircle/>撤销将停用模型，并阻止该角色所有发布版本的节点继续发起请求。部分在途任务可能失败或转入核对。</div>
            <label>撤销节点<select v-model="role" class="select" :disabled="busy||unknown"><option value="primary">主节点</option><option v-if="entry.backup" value="backup">备用节点</option></select></label>
          </template>
          <label v-if="alternatives.length">接替为默认的模型<select v-model="replacement" class="select" required :disabled="busy||unknown">
            <option value="">请选择</option><option v-for="item in alternatives" :key="item.id" :value="item.id">{{item.name}}</option>
          </select></label>
          <p v-if="last" class="md-warning">这是最后一个启用的模型。确认后，{{media==='video'?'视频制作':'图片生成'}}将暂停接新任务。</p>
        </template>
        <div v-if="error" ref="errorBox" tabindex="-1" class="md-alert" role="alert">{{error}}</div>
      </div>
      <footer class="md-foot">
        <button type="button" class="btn" :disabled="busy" @click="dismiss">取消</button>
        <button v-if="stale" type="button" class="btn primary" @click="emit('stale')">刷新列表</button>
        <button v-else type="submit" class="btn primary" :disabled="busy||(alternatives.length>0&&!replacement)">{{busy?'处理中…':unknown?'核对操作':titles[action]}}</button>
      </footer>
    </form>
  </dialog>
</template>
