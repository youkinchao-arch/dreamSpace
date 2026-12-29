<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { RefreshCw, ShieldCheck, Sparkles } from 'lucide-vue-next';
import { AdminApiError, type TagAnalysisSettings, type createAdminApi } from '../admin-api';
const props=defineProps<{api:ReturnType<typeof createAdminApi>;canWrite:boolean;onNavigateModels:()=>void}>();
const value=ref<TagAnalysisSettings>(),loading=ref(false),error=ref('');
async function load(){loading.value=true;error.value='';try{value.value=await props.api.tagAnalysisSettings();}catch(e){error.value=e instanceof AdminApiError?e.message:'标签分析状态读取失败，请重试。';}finally{loading.value=false;}}
onMounted(load);
</script>
<template>
<section class="settings-card tag-analysis-settings" aria-labelledby="tag-analysis-title">
  <header class="settings-card-head"><div class="settings-heading"><span class="settings-section-icon"><Sparkles aria-hidden="true"/></span><div><h2 id="tag-analysis-title">AI 标签自动分析</h2><p>独立控制生成内容的自动标签分析，不改变生图提示词或模型路由。</p></div></div><button class="btn" type="button" :disabled="loading" @click="load"><RefreshCw class="ui-icon" :class="{'settings-spin':loading}" aria-hidden="true"/>刷新</button></header>
  <div class="tag-analysis-body">
    <div v-if="loading&&!value" class="settings-state" role="status">正在读取分析开关状态…</div>
    <div v-else-if="error" class="settings-inline-error" role="alert">{{error}} <button class="link" :disabled="loading" @click="load">重试</button></div>
    <template v-else-if="value">
      <p v-if="!canWrite" class="settings-readonly"><ShieldCheck class="ui-icon" aria-hidden="true"/>当前工号仅可查看系统设置。</p>
      <div class="tag-analysis-state"><div><span class="settings-tag">{{value.enabled?'已开启':'已关闭'}}</span><p class="tag-analysis-reason">{{value.reason}}</p></div><button type="button" class="switch" role="switch" aria-label="AI 标签自动分析" :aria-checked="value.enabled" disabled><span class="switch-thumb"></span></button></div>
      <p v-if="!value.modelConfigured" class="tag-analysis-hint">标签模型尚未完整配置，可先填写厂商、模型、API 地址和加密密钥。</p>
      <p v-else class="tag-analysis-hint">标签分析模型已配置。连接测试和自动分析执行器尚未接入，避免误向外部服务发送用户内容。</p>
      <button v-if="!value.modelConfigured" class="link tag-analysis-link" type="button" @click="onNavigateModels">前往模型配置</button>
      <p class="meta tag-analysis-version">配置版本 {{value.version}}<span v-if="value.updatedAt"> · 更新于 {{new Date(value.updatedAt).toLocaleString('zh-CN')}}</span></p>
    </template>
  </div>
</section>
</template>
<style scoped>
.tag-analysis-body{padding:18px 22px}.tag-analysis-state{display:flex;align-items:center;justify-content:space-between;gap:18px}.tag-analysis-reason{margin:8px 0 0;color:var(--muted,#667085);line-height:1.6}.tag-analysis-hint{margin:16px 0 0;padding:12px 14px;border-radius:10px;background:var(--surface-soft,#f5f8f7);line-height:1.6}.tag-analysis-link{margin-top:12px}.tag-analysis-version{margin:16px 0 0}@media(max-width:600px){.tag-analysis-body{padding:16px}.tag-analysis-state{align-items:flex-start}}
</style>
