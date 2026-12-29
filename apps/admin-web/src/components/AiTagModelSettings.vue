<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { RefreshCw, Save, ShieldCheck, Sparkles } from 'lucide-vue-next';
import { AdminApiError, type AiTagModelSettings, type createAdminApi } from '../admin-api';
const props=defineProps<{api:ReturnType<typeof createAdminApi>;canWrite:boolean}>();
const snapshot=ref<AiTagModelSettings>(),loading=ref(false),saving=ref(false),error=ref(''),notice=ref('');
const draft=reactive({providerCode:'',providerName:'',providerModelId:'',protocol:'openai_chat' as 'openai_chat'|'custom',baseUrl:'',apiKey:'',timeoutMs:30000,maxRetries:1});
const baseline=ref('');
const clean=()=>JSON.stringify({...draft,apiKey:''});
const dirty=computed(()=>!!baseline.value&&clean()!==baseline.value||Boolean(draft.apiKey));
const valid=computed(()=>/^[a-z0-9][a-z0-9._-]{0,63}$/.test(draft.providerCode.trim().toLowerCase())&&!!draft.providerName.trim()&&!!draft.providerModelId.trim()&&/^https?:\/\/[^\s/?#]+(?:\/[^\s?#]*)?$/.test(draft.baseUrl.trim())&&draft.timeoutMs>=1000&&draft.timeoutMs<=300000&&draft.maxRetries>=0&&draft.maxRetries<=5&&(Boolean(draft.apiKey.trim())||Boolean(snapshot.value?.keyConfigured)));
function accept(value:AiTagModelSettings){snapshot.value=value;Object.assign(draft,{providerCode:value.providerCode,providerName:value.providerName,providerModelId:value.providerModelId,protocol:value.protocol,baseUrl:value.baseUrl,apiKey:'',timeoutMs:value.timeoutMs,maxRetries:value.maxRetries});baseline.value=clean();}
async function load(){loading.value=true;error.value='';try{accept(await props.api.aiTagModelSettings());}catch(e){error.value=e instanceof AdminApiError?e.message:'标签模型配置读取失败，请重试。';}finally{loading.value=false;}}
async function save(){if(saving.value||!props.canWrite||!snapshot.value||!valid.value||!dirty.value)return;saving.value=true;error.value='';notice.value='';try{accept(await props.api.saveAiTagModelSettings({...draft,providerCode:draft.providerCode.trim().toLowerCase(),providerName:draft.providerName.trim(),providerModelId:draft.providerModelId.trim(),baseUrl:draft.baseUrl.trim().replace(/\/+$/,''),apiKey:draft.apiKey,expectedVersion:snapshot.value.version}));notice.value='AI 标签模型配置已加密保存。当前没有外部连通性测试，也不会用于图片生成。';}catch(e){error.value=e instanceof AdminApiError?e.message:'标签模型配置保存失败，请重试。';}finally{saving.value=false;}}
onMounted(load);
</script>
<template>
<section class="panel ai-tag-model-settings" aria-labelledby="ai-tag-model-title">
  <div class="panel-head"><div><strong id="ai-tag-model-title">AI 标签分析模型</strong><p class="meta">独立于图片生成模型，不参与生图主备路由。密钥加密保存，读取时不回显。</p></div><button class="btn" type="button" :disabled="loading||saving" @click="load"><RefreshCw class="ui-icon" aria-hidden="true"/>刷新</button></div>
  <div v-if="loading&&!snapshot" class="empty" role="status">正在读取标签模型配置…</div>
  <div v-else>
    <p v-if="!canWrite" class="settings-readonly"><ShieldCheck class="ui-icon" aria-hidden="true"/>当前工号仅可查看标签模型配置。</p>
    <div class="notice compact ai-tag-model-notice"><Sparkles class="ui-icon" aria-hidden="true"/><span>此阶段只保存模型连接参数。系统分析开关保持关闭，尚未接入分析执行器。</span></div>
    <form class="ai-tag-model-form" @submit.prevent="save">
      <fieldset :disabled="!canWrite||saving">
        <div class="settings-form-grid"><label class="field">厂商编码<input v-model="draft.providerCode" class="input" maxlength="64" placeholder="例如 openai" required></label><label class="field">厂商名称<input v-model="draft.providerName" class="input" maxlength="128" required></label><label class="field">厂商模型名称 / ID<input v-model="draft.providerModelId" class="input" maxlength="128" required></label><label class="field">协议<select v-model="draft.protocol" class="select"><option value="openai_chat">OpenAI 兼容 Chat Completions</option><option value="custom">自定义兼容协议</option></select></label><label class="field ai-tag-model-url">API Base URL<input v-model="draft.baseUrl" class="input" type="url" maxlength="2048" placeholder="https://api.example.com/v1" required></label><label class="field">API Key<input v-model="draft.apiKey" class="input" type="password" autocomplete="new-password" spellcheck="false" :placeholder="snapshot?.keyConfigured?'已加密保存，留空保持原值':'请输入 API Key'" :required="!snapshot?.keyConfigured"></label><label class="field">超时（毫秒）<input v-model.number="draft.timeoutMs" class="input" type="number" min="1000" max="300000" step="1000" required></label><label class="field">失败重试次数<input v-model.number="draft.maxRetries" class="input" type="number" min="0" max="5" required></label></div>
      </fieldset>
      <p v-if="error" class="settings-inline-error" role="alert">{{error}}</p><p v-if="notice" class="pricing-notice" role="status">{{notice}}</p>
      <footer class="pricing-footer"><p class="meta">版本 {{snapshot?.version||'—'}}<span v-if="snapshot?.updatedAt"> · 更新于 {{new Date(snapshot.updatedAt).toLocaleString('zh-CN')}}</span><span v-if="dirty"> · 有未保存修改</span></p><button class="btn primary" type="submit" :disabled="!canWrite||saving||!valid||!dirty"><Save class="ui-icon" aria-hidden="true"/>{{saving?'保存中…':'保存模型配置'}}</button></footer>
    </form>
  </div>
</section>
</template>
<style scoped>
.ai-tag-model-settings{margin-top:18px}.ai-tag-model-notice{display:flex;align-items:flex-start;gap:10px;margin:14px 16px 0}.ai-tag-model-form{padding:16px}.ai-tag-model-form fieldset{border:0;padding:0;margin:0;min-width:0}.ai-tag-model-url{grid-column:span 2}.ai-tag-model-settings .pricing-footer{padding:16px 0 0}@media(max-width:700px){.ai-tag-model-url{grid-column:auto}.ai-tag-model-settings .panel-head{align-items:flex-start;gap:12px}}
</style>
