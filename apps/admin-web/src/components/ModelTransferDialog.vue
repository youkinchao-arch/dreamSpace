<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue';
import { AlertCircle, X } from 'lucide-vue-next';
import { AdminApiError, type createAdminApi, type TransferPreview } from '../admin-api';
import { operationId } from '../model-drafts';

const props=defineProps<{api:ReturnType<typeof createAdminApi>;mode:'import'|'export'}>();
const emit=defineEmits<{close:[];done:[message:string]}>();
const importing=props.mode==='import';
const dialog=ref<HTMLDialogElement>();
const errorBox=ref<HTMLElement>();
const heading=ref<HTMLElement>();
const selected=ref<File>();
const password=ref('');
const repeat=ref('');
const preview=ref<TransferPreview>();
const busy=ref(false);
const uncertain=ref(false);
const error=ref('');
const button=computed(()=>!importing?'加密导出':!preview.value?'检查文件':uncertain.value?'核对导入结果':'确认导入');
const blocked=computed(()=>busy.value || !!preview.value &&
  (!preview.value.previewId || !!preview.value.counts.conflicts || !preview.value.counts.added));
let requestId='';
let file='';
let disposed=false;

function reset() {
  selected.value=undefined; password.value=''; repeat.value=''; file=''; requestId='';
  error.value=''; preview.value=undefined; uncertain.value=false;
}
function dismiss() {
  if(busy.value)return;
  dialog.value?.close();
  emit('close');
}
function selectFile(event:Event) {
  selected.value=(event.target as HTMLInputElement).files?.[0];
  error.value='';
  file='';
}
function readFile(source:File):Promise<string> {
  return new Promise((resolve,reject)=>{
    const reader=new FileReader();
    reader.onerror=reader.onabort=()=>reject(new Error('读取文件失败，请重新选择。'));
    reader.onload=()=>resolve(String(reader.result).split(',')[1]);
    reader.readAsDataURL(source);
  });
}
function download(book:Blob) {
  const link=document.createElement('a');
  const url=URL.createObjectURL(book);
  link.href=url;
  link.download='dreamspace-models-'+new Date().toISOString().slice(0,10)+'.xlsx';
  link.click();
  window.setTimeout(()=>URL.revokeObjectURL(url),30000);
}
async function submit() {
  if(blocked.value)return;
  busy.value=true;
  error.value='';
  try {
    if(!password.value.trim()||password.value.length<12)throw new Error('打开密码须为 12 至 128 个字符。');
    if(!importing) {
      if(password.value!==repeat.value)throw new Error('两次输入的密码不一致。');
      const book=await props.api.exportModels(operationId(),password.value);
      if(disposed)return;
      download(book);
      emit('done','已生成加密工作簿，请妥善保管文件和密码。');
    } else if(!preview.value) {
      const source=selected.value;
      if(!source||!source.size||source.size>4*1024*1024||!/[.]xlsx$/i.test(source.name))
        throw new Error('请选择 4 MB 以内的加密 .xlsx 文件。');
      const data=await readFile(source);
      if(disposed)return;
      file=data;
      const report=await props.api.previewModels({requestId:operationId(),password:password.value,file});
      if(disposed)return;
      preview.value=report;
      requestId=operationId();
      nextTick(()=>heading.value?.focus());
    } else if(preview.value.previewId) {
      const result=await props.api.importModels({requestId,previewId:preview.value.previewId,password:password.value,file});
      if(!result||typeof result.added!=='number')throw new AdminApiError(0,'没有收到导入结果。');
      if(!disposed)emit('done','配置已导入：新增 '+result.added+' 项，跳过 '+result.skipped+' 项。');
    }
  } catch(e) {
    uncertain.value=!!preview.value&&e instanceof AdminApiError&&(e.status===0||e.status>=500);
    error.value=uncertain.value?'未收到回执。可用同一请求核对结果，系统将避免重复导入。':
      e instanceof Error?e.message:'操作未完成，请重试。';
    nextTick(()=>errorBox.value?.focus());
  } finally { busy.value=false; }
}
onMounted(()=>dialog.value?.showModal());
onBeforeUnmount(()=>{ disposed=true; dialog.value?.close(); reset(); });
</script>

<template>
  <dialog ref="dialog" class="model-pop md-action-dialog md-transfer" aria-labelledby="transfer-title" @cancel.prevent="dismiss">
    <header class="md-head">
      <div><h2 id="transfer-title" ref="heading" tabindex="-1">{{preview?'确认导入范围':importing?'导入模型配置':'导出模型配置'}}</h2>
        <p>图片、视频、AI 标签及相关预设与资费 · 全部页面</p>
      </div>
      <button type="button" class="md-close" aria-label="关闭" :disabled="busy" @click="dismiss"><X/></button>
    </header>
    <form class="md-action-form" autocomplete="off" :aria-busy="busy" @submit.prevent="submit">
      <div class="md-scroll md-stack">
        <template v-if="!preview">
          <template v-if="importing">
            <p>仅支持本站导出的加密 Excel。检查文件不会修改配置；相同项跳过，有冲突时整批暂停。</p>
            <label>工作簿（.xlsx，最大 4 MB）<input type="file" required accept=".xlsx" :disabled="busy" @change="selectFile"></label>
          </template>
          <template v-else>
            <div class="md-alert"><AlertCircle/>工作簿含主备节点密钥。请单独保管打开密码，遗失后无法恢复。</div>
            <p>包含启用和停用模型、草稿、默认项、参数和价格。不含已删除项、历史任务与账务记录。</p>
          </template>
          <label>打开密码<input class="input" type="password" v-model="password" autocomplete="new-password" minlength="12" maxlength="128"
            required :disabled="busy" placeholder="12 至 128 个字符"></label>
          <label v-if="!importing">确认密码<input class="input" type="password" v-model="repeat" autocomplete="new-password" minlength="12"
            maxlength="128" required :disabled="busy" placeholder="再次输入打开密码"></label>
        </template>
        <template v-else>
          <div class="md-callout">
            <strong>图片 {{preview.counts.images}} · 视频 {{preview.counts.videos}} · 标签 {{preview.counts.tags}} · 新预设 {{preview.counts.presets}}</strong>
            <p>新增启用 {{preview.counts.enabled}}，导入后默认项 {{preview.counts.defaults}}，未发布修改 {{preview.counts.pending}}。</p>
          </div>
          <div class="md-split">
            <strong>新增 {{preview.counts.added}} · 跳过 {{preview.counts.skipped}} · 冲突 {{preview.counts.conflicts}}</strong>
            <small>检查结果 15 分钟内有效</small>
          </div>
          <p v-if="preview.counts.conflicts" class="md-alert">请先解决以下冲突并重新检查。当前未写入任何配置。</p>
          <p v-else-if="!preview.counts.added">全部配置一致，无需重复导入。</p>
          <p v-else>确认后启用项立即生效。已有配置不会被覆盖，未发布的修改仍保留为草稿。</p>
          <ul class="md-transfer-lines">
            <li v-for="(line,index) in preview.lines" :key="index">
              <span :class="{'danger-text':line.result==='冲突'}">{{line.result}}</span>
              <div><b>{{line.category}}{{line.row?' · 第 '+line.row+' 行':''}} · {{line.name}}</b><p>{{line.detail}}</p></div>
            </li>
          </ul>
        </template>
        <div ref="errorBox" v-if="error" class="md-alert" tabindex="-1" role="alert">{{error}}</div>
      </div>
      <footer class="md-foot">
        <button class="btn" type="button" :disabled="busy" @click="dismiss">取消</button>
        <button v-if="preview&&!uncertain" class="btn" type="button" :disabled="busy" @click="reset">重新选择</button>
        <button class="btn primary" type="submit" :disabled="blocked">{{busy?'处理中…':button}}</button>
      </footer>
    </form>
  </dialog>
</template>
<style scoped>
.md-transfer input { min-width:0; width:100%; }
.md-transfer input[type=file] { padding:10px; border:1px dashed var(--md-border); border-radius:8px; background:var(--md-bg); }
.md-transfer-lines { list-style:none; margin:0; padding:0; font-size:13px; }
.md-transfer-lines li { display:grid; grid-template-columns:auto minmax(0,1fr); gap:12px; padding-block:10px; border-top:1px solid var(--md-border); }
.md-transfer-lines b { font-weight:600; }
</style>
