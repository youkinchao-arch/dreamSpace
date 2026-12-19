<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { AdminApiError, type AdminApi, type AdminPostgresBackupDiagnostics } from '../admin-api';

const props = defineProps<{ api: AdminApi }>();
const result = ref<AdminPostgresBackupDiagnostics>();
const loading = ref(false);
const error = ref('');

async function refresh() {
  if (loading.value) return;
  loading.value = true;
  error.value = '';
  try {
    result.value = await props.api.postgresBackupDiagnostics();
  } catch (e) {
    error.value = e instanceof AdminApiError ? e.message : '备份诊断暂不可用，请重试。';
  } finally {
    loading.value = false;
  }
}

function statusClass(status: string) {
  return status === 'critical' || status === 'invalid' || status === 'stale' || status === 'future_timestamp' || status === 'unknown'
    ? 'fail' : status === 'warning' || status === 'not_configured' || status === 'not_available' ? 'wait' : 'ok';
}
function statusLabel(status: string) {
  return status === 'healthy' || status === 'fresh' || status === 'passed' ? '正常'
    : status === 'critical' || status === 'invalid' || status === 'invalid_policy' ? '阻断'
      : status === 'stale' ? '已过期' : status === 'future_timestamp' ? '时间异常'
        : status === 'unknown' ? '无法核验' : status === 'unavailable' ? '不可用' : '未配置/未记录';
}
function ageLabel(seconds?: number) {
  if (seconds === undefined || seconds === null) return '—';
  if (seconds < 60) return `${seconds} 秒`;
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return `${minutes} 分钟`;
  const hours = Math.floor(minutes / 60);
  if (hours < 48) return `${hours} 小时`;
  return `${Math.floor(hours / 24)} 天`;
}
function dateLabel(value?: string) {
  return value ? new Date(value).toLocaleString('zh-CN') : '—';
}

onMounted(refresh);
</script>

<template>
  <section class="panel section-gap postgres-backup-panel">
    <div class="panel-head">
      <div><strong>PostgreSQL 备份诊断</strong><p class="meta">只读核验本机归档、校验清单、恢复演练证据和备份新鲜度；不会触发备份、恢复或清理。</p></div>
      <button type="button" class="btn" :disabled="loading" @click="refresh">{{ loading ? '检查中…' : '刷新诊断' }}</button>
    </div>
    <p v-if="error" class="notice danger-notice" role="alert">{{ error }}</p>
    <template v-if="result">
      <p class="notice" :class="result.status === 'critical' ? 'danger-notice' : ''">{{ result.message }}</p>
      <div class="kpis postgres-backup-kpis">
        <article class="kpi"><span>完整归档</span><strong>{{ result.completeCount }} / {{ result.archiveCount }}</strong><small>异常 {{ result.invalidCount }} 份</small></article>
        <article class="kpi"><span>最新完整归档</span><strong class="backup-file-value" :title="result.latestCompleteArchive || '暂无'">{{ result.latestCompleteArchive || '暂无' }}</strong><small>{{ dateLabel(result.latestCompleteModifiedAt) }}</small></article>
        <article class="kpi"><span>备份新鲜度</span><strong>{{ ageLabel(result.latestCompleteAgeSeconds) }}</strong><small><span class="status" :class="statusClass(result.freshnessStatus)">{{ statusLabel(result.freshnessStatus) }}</span></small></article>
        <article class="kpi"><span>恢复演练</span><strong><span class="status" :class="statusClass(result.recoveryVerification.status)">{{ statusLabel(result.recoveryVerification.status) }}</span></strong><small>{{ result.recoveryVerification.verifiedAt ? dateLabel(result.recoveryVerification.verifiedAt) : '暂无登记证据' }}</small></article>
      </div>
      <div class="postgres-backup-note meta">
        <span>校验策略：{{ result.freshnessPolicyStatus === 'configured' ? `超过 ${ageLabel(result.freshnessMaxAgeSeconds)} 标记过期` : result.freshnessPolicyStatus === 'invalid' ? '配置无效' : '未配置时效阈值' }}</span>
        <span>新鲜度：{{ result.freshnessMessage }}</span>
        <span>检查时间：{{ dateLabel(result.checkedAt) }}</span>
      </div>
      <div class="table-wrap postgres-backup-table">
        <table><thead><tr><th>归档文件</th><th>修改时间</th><th>大小</th><th>校验状态</th><th>恢复绑定</th></tr></thead>
          <tbody>
            <tr v-for="archive in result.archives" :key="archive.file">
              <td class="mono"><span class="backup-file-value" :title="archive.file">{{ archive.file }}</span><small v-if="archive.reason" class="backup-reason">{{ archive.reason }}</small></td>
              <td>{{ dateLabel(archive.modifiedAt) }}</td><td>{{ archive.sizeBytes.toLocaleString() }} B</td>
              <td><span class="status" :class="statusClass(archive.state)">{{ statusLabel(archive.state) }}</span></td>
              <td>{{ result.recoveryVerification.archiveFile === archive.file ? '已登记' : '—' }}</td>
            </tr>
            <tr v-if="!result.archives.length"><td colspan="5" class="empty">尚未发现当前数据库的本机归档。</td></tr>
          </tbody>
        </table>
      </div>
      <p class="meta">{{ result.verificationScope }}</p>
    </template>
  </section>
</template>
