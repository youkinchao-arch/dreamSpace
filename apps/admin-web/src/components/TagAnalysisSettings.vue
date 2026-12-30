<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { RefreshCw, ShieldCheck, Sparkles } from 'lucide-vue-next';
import { AdminApiError, type TagAnalysisSettings, type createAdminApi } from '../admin-api';

const props = defineProps<{api:ReturnType<typeof createAdminApi>; canWrite:boolean; onNavigateModels:()=>void}>();
const value = ref<TagAnalysisSettings>();
const loading = ref(false), saving = ref(false), error = ref('');
const disabled = computed(() => !props.canWrite || loading.value || saving.value || !value.value
  || (!value.value.enabled && !value.value.available));

async function load() {
  if (loading.value || saving.value) return;
  loading.value = true;
  error.value = '';
  try { value.value = await props.api.tagAnalysisSettings(); }
  catch (e) {
    value.value = undefined;
    error.value = e instanceof AdminApiError ? e.message : '标签分析状态读取失败，请重试。';
  } finally { loading.value = false; }
}

async function toggle() {
  if (disabled.value || !value.value) return;
  saving.value = true;
  error.value = '';
  try {
    value.value = await props.api.saveTagAnalysisSettings({
      enabled: !value.value.enabled, expectedVersion: value.value.version
    });
  } catch (e) {
    error.value = e instanceof AdminApiError ? e.message : '开关保存失败，请刷新后重试。';
  } finally { saving.value = false; }
}
onMounted(load);
</script>

<template>
  <section class="settings-card tag-analysis-settings" aria-labelledby="tag-analysis-title">
    <header class="settings-card-head">
      <div class="settings-heading">
        <span class="settings-section-icon"><Sparkles aria-hidden="true"/></span>
        <div><h2 id="tag-analysis-title">AI 标签自动分析</h2><p>一次分析生成 15 字以内的中文作品标题和 3～5 个标签，保留已有标题和手选标签。</p></div>
      </div>
      <button class="btn" type="button" :disabled="loading||saving" @click="load">
        <RefreshCw class="ui-icon" :class="{'settings-spin':loading}" aria-hidden="true"/>刷新
      </button>
    </header>
    <div class="tag-analysis-body">
      <div v-if="loading && !value" class="settings-state" role="status">正在读取分析开关状态…</div>
      <p v-if="!canWrite" class="settings-readonly"><ShieldCheck class="ui-icon" aria-hidden="true"/>当前工号仅可查看系统设置。</p>
      <template v-if="value">
        <div class="tag-analysis-state">
          <div role="status">
            <span class="settings-tag" :class="{active:value.enabled}">{{ saving ? '保存中…' : value.enabled ? '已开启' : '已关闭' }}</span>
            <p id="tag-analysis-reason">{{value.reason}}</p>
          </div>
          <button type="button" class="switch" :class="{on:value.enabled}" role="switch"
                  aria-label="AI 标签自动分析" aria-describedby="tag-analysis-reason tag-analysis-hint"
                  :aria-checked="value.enabled" :disabled="disabled" @click="toggle">
            <span class="switch-thumb"></span>
          </button>
        </div>
        <p id="tag-analysis-hint">开启后，新建的非私密作品通过审核时，会将提示词发送给分析服务商，可能产生调用费用。关闭后停止新的分析，保留已有标题和标签。</p>
        <button v-if="!value.available" class="link" type="button" @click="onNavigateModels">前往模型配置</button>
        <p class="meta">配置版本 {{value.version}}<span v-if="value.updatedAt"> · 更新于 {{new Date(value.updatedAt).toLocaleString('zh-CN')}}</span></p>
      </template>
      <div v-if="error" class="settings-inline-error" role="alert">
        {{error}} <button class="link" type="button" :disabled="loading||saving" @click="load">刷新状态</button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.tag-analysis-body { padding: 18px 22px; display: grid; gap: 14px; }
.tag-analysis-state { display: flex; justify-content: space-between; align-items: center; gap: 20px; }
.tag-analysis-state .switch { flex: none; }
.settings-tag.active { background: var(--green-soft); color: var(--green); }
#tag-analysis-reason { margin: 8px 0 0; color: var(--muted); line-height: 1.6; }
#tag-analysis-hint { margin: 0; padding: 12px 14px; border-radius: 10px; background: var(--surface-2); line-height: 1.6; }
.tag-analysis-body .link { justify-self: start; }
.tag-analysis-body .meta { margin: 0; }
@media(max-width:760px) { .tag-analysis-body { padding: 16px; } }
</style>
