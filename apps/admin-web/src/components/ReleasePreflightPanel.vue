<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { AdminApiError, type AdminApi, type AdminReleasePreflight } from '../admin-api';
const props = defineProps<{ api: AdminApi }>();
const result = ref<AdminReleasePreflight>();
const loading = ref(false);
const error = ref('');
async function refresh() {
  if (loading.value) return;
  loading.value = true;
  error.value = '';
  result.value = undefined;
  try { result.value = await props.api.releasePreflight(); }
  catch (e) { error.value = e instanceof AdminApiError ? e.message : '发布预检暂不可用，请重试。'; }
  finally { loading.value = false; }
}
onMounted(refresh);
</script>

<template>
  <section class="panel section-gap release-preflight">
    <div class="panel-head">
      <div><strong>发布与回滚预检</strong><p class="meta">只读核查部署证据，不执行发布、回滚或数据库迁移。</p></div>
      <button type="button" class="btn" :disabled="loading" @click="refresh">{{ loading ? '检查中…' : '刷新预检' }}</button>
    </div>
    <p v-if="error" class="notice danger-notice" role="alert">{{ error }}</p>
    <template v-if="result">
      <p class="notice">{{ result.message }}</p>
      <p class="meta">检查时间：{{ new Date(result.checkedAt).toLocaleString('zh-CN') }} · 回滚尚未验证</p>
      <div class="release-check-list">
        <article v-for="check in result.checks" :key="check.code" class="release-check">
          <div class="release-check-heading"><strong>{{ check.name }}</strong><span class="status" :class="check.status === 'critical' ? 'fail' : check.status === 'warning' ? 'wait' : 'ok'">{{ check.status === 'critical' ? '阻断' : check.status === 'warning' ? '待核实' : '文件已发现' }}</span></div>
          <p>{{ check.detail }}</p><p class="meta">建议：{{ check.remediation }}</p>
        </article>
      </div>
    </template>
  </section>
</template>

<style scoped>
.release-preflight .panel-head { display: flex; flex-wrap: wrap; gap: 12px; align-items: flex-start; }
.release-preflight .panel-head > div { flex: 1; min-width: min(100%, 240px); }
.release-check-list { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 320px), 1fr)); gap: 12px; }
.release-check { min-width: 0; padding: 14px; border: 1px solid var(--border, #e2e8f0); border-radius: 10px; overflow-wrap: anywhere; }
.release-check-heading { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; }
.release-check p { margin: 8px 0 0; line-height: 1.6; }
</style>
