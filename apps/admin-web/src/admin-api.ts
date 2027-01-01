import { privateClip } from '../../../packages/ui/private-video';
import type { VideoEvent, VideoReconciliationInput, AcceptedImageSpec, AiTagProtocol, WechatLoginSettings, WechatLoginInput, RewardSettings, RewardSettingsInput, AdminInspirationRow, AdminModelRow, ModelConfigurationRequest, ModelSavedResponse, AdminGenerationTaskRow, AdminGenerationAttemptRow, AdminGenerationAssetRow, AdminReviewAssetResponse, AdminModelConfigurationAuditRow } from '../../../packages/api-contract/src/index';

import type { Assessment, Change, Draft, Media, Page, Preset, PresetOperation, PresetReceipt, Preview, PublicationAudit, PublicationChange, PublicationDirectory, PublicationReceipt, Readiness, Save, Saved, Summary } from './model-drafts';
export type { WechatLoginSettings, WechatLoginInput, RewardSettings, RewardSettingsInput } from '../../../packages/api-contract/src/index';
export interface TransferCounts {
  images:number; videos:number; tags:number; presets:number; enabled:number; defaults:number;
  pending:number; added:number; skipped:number; conflicts:number;
}
export interface TransferPreview {
  previewId?:string; counts:TransferCounts;
  lines:{category:string;row:number;name:string;result:string;detail:string}[];
}
interface TransferFile { requestId:string; password:string; file:string }
const xlsx='application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
export interface MailSettings { host:string; port:number; username:string; passwordConfigured:boolean; fromEmail:string; fromName:string; tlsMode:'none'|'starttls'|'ssl'; updatedAt:string }
export interface MailSettingsInput { host:string; port:number; username:string; password:string; fromEmail:string; fromName:string; tlsMode:'none'|'starttls'|'ssl' }
export interface MailTemplateInput { subject:string; htmlBody:string }
export interface MailTemplate extends MailTemplateInput { event:'verification_code'; language:'zh-CN'|'en'; updatedBy:string; updatedAt:string }
export interface AiTagModelSettings { id:string;displayName:string;modelCode:string;providerCode:string;providerName:string;providerModelId:string;protocol:AiTagProtocol;baseUrl:string;keyConfigured:boolean;configured:boolean;timeoutMs:number;maxRetries:number;status:'active'|'disabled';version:number;updatedBy:string;updatedAt:string }
export interface AiTagModelSettingsInput { displayName:string;modelCode:string;providerCode:string;providerName:string;providerModelId:string;protocol:AiTagProtocol;baseUrl:string;apiKey:string;timeoutMs:number;maxRetries:number;enabled:boolean;expectedVersion?:number }
export interface TagAnalysisSettings { enabled:boolean;available:boolean;modelConfigured:boolean;reason:string;version:number;updatedBy:string;updatedAt:string }
export interface MailTestResult { success:boolean; message:string }
export type PaymentGateway = 'epay'|'stripe'|'creem'|'waffo_pancake'|'waffo'|'airwallex'|'paypal'|'wechat'|'alipay';
export interface PaymentSettings { version:number; enabled:boolean; provider:PaymentGateway; testMode:boolean; merchantRegion:string; currency:'CNY'; stripeSecretConfigured:boolean; stripeWebhookSecretConfigured:boolean; airwallexClientIdConfigured:boolean; airwallexClientSecretConfigured:boolean; airwallexWebhookSecretConfigured:boolean; successUrl:string; cancelUrl:string; updatedBy:string; updatedAt:string; wechatEnabled:boolean; alipayEnabled:boolean; unionpayEnabled:boolean; visaEnabled:boolean; mastercardEnabled:boolean; gatewayConfigs:Record<string,Record<string,unknown>>; paymentMethods:Array<{name:string;type:string;icon?:string;provider?:string;minAmountMinor?:number;payMethodName?:string}> }
export interface PaymentSettingsInput { version?:number; enabled:boolean; provider:PaymentGateway; testMode:boolean; merchantRegion:string; currency:'CNY'; stripeSecret:string; stripeWebhookSecret:string; airwallexClientId:string; airwallexClientSecret:string; airwallexWebhookSecret:string; successUrl:string; cancelUrl:string; wechatEnabled:boolean; alipayEnabled:boolean; unionpayEnabled:boolean; visaEnabled:boolean; mastercardEnabled:boolean; gatewayConfigs:Record<string,Record<string,unknown>>; paymentMethods:Array<{name:string;type:string;icon?:string;provider?:string;minAmountMinor?:number;payMethodName?:string}> }
export interface AdminSession { employeeNo: string; expiresAt: string; permissions?: string[] }
export interface AdminLoginResult { token: string; employeeNo: string; permissions: string[] }
export interface AdminPlanRow { code:string; name:string; version_id:string; version:number; price_cents:number; grant_points:number; status:string; expires_at:string }
export interface AdminCodeBatchRow { batch_id:string; batch_no:string; quantity:number; created_at:string; plan_code:string; plan_name:string; version:number; grant_points:number; available_count:number; allocated_count:number; redeemed_count:number; void_count:number }
export interface AdminCodeDetail { id:string; status:string; external_order_no?:string; allocated_at?:string; redeemed_at?:string; redeemed_email?:string|null; redeemed_user_id?:string|null; code_mask:string }
export interface AdminUserRow { id:string; email:string|null; nickname?:string|null; status:string; banned_until?:string; created_at:string; available_points:number; frozen_points:number; generation_count:number; approved_clip_count?:number; video_seconds?:number; approved_image_count?:number; last_generation_at?:string }
export interface AdminUserPage { items:AdminUserRow[]; total:number; page:number; pageSize:number; sort:string; direction:'asc'|'desc'; query:string; status:string }
export interface AdminUserSummary { total_users:number; active_users:number; banned_users:number; disabled_users:number; available_points:number; frozen_points:number; generation_count:number; approved_clip_count?:number; video_seconds?:number; approved_image_count:number }
export type { PricingType, PricingSettingsInput as PricingInput, PricingSettings as AdminPricing } from '../../../packages/api-contract/src/index';
import type { PricingType, PricingSettingsInput as PricingInput, PricingSettings as AdminPricing } from '../../../packages/api-contract/src/index';
// Additional settings are omitted when generation.read is absent.
type TaskSummary = Record<string, unknown> & AcceptedImageSpec & {
  aspect_ratio?: string; resolution?: string; image_count: number|null;
  quality?: AdminGenerationTaskRow['quality']; output_format?: AdminGenerationTaskRow['output_format'];
};
export interface AdminReconciliationDetails {
  date:string; from:string; to:string;
  transactions:Array<Record<string, unknown>>;
  grants:Array<Record<string, unknown>>;
  tasks:TaskSummary[];
  unreconciledMovements:Array<Record<string, unknown>>;
  balanceDifferences:Array<Record<string, unknown>>;
}
export interface AdminRole { code:string; name:string; assigned_count?:number; permission_count?:number }
export interface AdminPermission { code:string; name:string; enabled?:boolean }
export interface AdminAccessUser { id:string; employee_no:string; display_name:string; email?:string; status:string; last_login_at?:string; created_at?:string; role_codes?:string; role_names?:string; bootstrap?:boolean }
export interface AdminAnnouncement { id:string; title:string; content:string; level:'info'|'warning'|'critical'; status:'draft'|'published'|'archived'; starts_at:string; ends_at?:string; created_by:string; created_at:string; updated_at:string; published_at?:string }
export interface AdminAuditRow { id:string; employee_no:string; http_method:string; path:string; status:number; request_id?:string; created_at:string }
export type { AdminDashboardResult, AdminMonitorInstances } from '../../../packages/api-contract/src/index';
import type { AdminDashboardResult, AdminMonitorInstances } from '../../../packages/api-contract/src/index';
export interface AdminDashboardDetails { items:Array<Record<string,unknown>>; total:number; page:number; pageSize:number; metric:string; eventBasis:string; from:string; to:string; timezone:string }
export interface AdminMonitorTrend { windowHours:number; windowMinutes?:number; granularity:string; observedAt:string; from?:string; to?:string; status:string; points:Array<Record<string,unknown>>; summary?:{requests:number;errors:number;successes:number;completed:number;p50_ms:number|null;p95_ms:number|null;generationTasks:number;outboxMessages:number;inboxMessages:number} }
export interface AdminMonitorErrors { windowHours:number; observedAt:string; status:string; byErrorType:Array<Record<string,unknown>>; byNode:Array<Record<string,unknown>> }
export interface AdminMonitorJobs { windowHours:number; observedAt:string; status:'available'|'unavailable'; jobs:Array<Record<string,unknown>> }
export interface AdminMonitorLifecycle { windowHours:number; observedAt:string; status:'available'|'unavailable'; events:Array<Record<string,unknown>> }
export interface AdminRuntimeHealth {
  status:string; dataStatus?:string; checkedAt:string; leaseSeconds?:number;
  queue:{queued:number|null;running:number|null;staleRunning:number|null;reconciliationRequired?:number|null;oldestQueuedAt?:string;oldestRunningUpdatedAt?:string};
  outbox:{unpublished:number|null;failed:number|null;oldestOccurredAt?:string};
  inbox:{pending:number|null;failed:number|null;oldestReceivedAt?:string};
  recentFailures24h:number|null; failuresByNode24h:Array<{node_role:string;failures:number}>;
  generationConsistency?:{windowHours:number;status:string;upstreamShortResults24h:number;upstreamOverResults24h:number;terminalAssetCountMismatch24h:number;terminalChargeMismatch24h:number;terminalNonFinalAttempts24h:number;historicalNonFinalAttempts:number;recentMismatchCount:number};
  endpoints:Array<Record<string,unknown>>;
  storage?: AdminStorageDiagnostics;
  dependencies:Array<{name:string;status:string;message?:string}>;
}
export interface AdminInstanceMetrics {
  status:string;
  persistence?:'available'|'empty'|'unavailable'|'not_configured';
  sampleCount:number;
  retentionSamples:number;
  instance?:Record<string,unknown>;
  history:Array<Record<string,unknown>>;
}
export interface AdminMonitorSnapshot extends AdminRuntimeHealth {
  observedAt:string;
  freshness:string;
  scope:string;
  instanceMetrics:AdminInstanceMetrics;
}
export interface AdminStorageDiagnostics {
  backend:string; configStatus:string; status:string; probeStatus:string; probeRequested?:boolean;
  credentialsConfigured:boolean; bucket?:string; endpointHost?:string; root?:string;
  rootExists?:boolean; rootReadable?:boolean; rootWritable?:boolean; message?:string;
}
export interface AdminPostgresBackupArchive {
  file:string; sizeBytes:number; modifiedAt?:string; checksumFile:boolean; manifestFile:boolean;
  state:'complete'|'missing_checksum'|'checksum_failed'|'manifest_mismatch'|'unreadable'; reason:string; sha256?:string;
}
export interface AdminPostgresRecoveryVerification {
  status:'passed'|'not_recorded'|'invalid'; message:string; verifiedAt?:string; archiveFile?:string;
  archiveSha256?:string; scope?:string; coreTableCounts?:Record<string, number>;
}
export interface AdminPostgresBackupDiagnostics {
  checkedAt:string; readOnly:boolean; directory:string; databaseName:string; directoryExists:boolean;
  directoryReadable:boolean; availableBytes?:number; totalCapacityBytes?:number; archiveCount:number;
  completeCount:number; invalidCount:number; totalBytes:number; latestCompleteArchive?:string;
  latestCompleteModifiedAt?:string; latestCompleteAgeSeconds?:number;
  freshnessPolicyStatus:'configured'|'not_configured'|'invalid'; freshnessMaxAgeSeconds?:number;
  freshnessStatus:'fresh'|'stale'|'not_configured'|'not_available'|'unknown'|'future_timestamp'|'invalid_policy';
  freshnessMessage:string; status:'healthy'|'warning'|'critical'|'unavailable'; message:string;
  archives:AdminPostgresBackupArchive[]; verificationScope:string; restoreVerification:'passed'|'not_recorded'|'invalid';
  recoveryVerification:AdminPostgresRecoveryVerification;
}
export interface AdminProductionConfigCheck { code:string; name:string; status:'healthy'|'warning'|'critical'; detail:string; remediation:string; evidence:Record<string, unknown> }
export interface AdminProductionConfigPreflight { checkedAt:string; readOnly:boolean; status:'healthy'|'warning'|'critical'; message:string; checks:AdminProductionConfigCheck[] }
export interface AdminReleasePreflight { checkedAt:string; readOnly:boolean; status:'warning'|'critical'; rollbackVerified:boolean; message:string; checks:Array<Omit<AdminProductionConfigCheck, 'evidence'>> }
export interface AdminStorageLifecycleDiagnostics {
  checkedAt:string; totalAssets:number; expiredAssets:number; expiringWithin7Days:number;
  longRetentionAssets:number; readOnly:boolean;
  oldestExpiredAt?:string; latestAssetCreatedAt?:string; message:string;
}
export interface AdminOperationsAlert {
  id:string; dedupe_key:string; code:string; severity:'critical'|'warning'|'info'; title:string; detail:string;
  status:'open'|'acknowledged'|'resolved'; occurrence_count:number; first_seen_at:string; last_seen_at:string;
  acknowledged_at?:string; acknowledged_by?:string; resolved_at?:string; resolved_by?:string;
}
export interface AdminRiskSummary {
  reviewRequired: boolean; policyUpdatedAt?: string; reviewingTasks: number; pendingAssets: number;
  reconciliationTasks: number; recentReviewTasks24h: number; oldestReviewAt?: string; checkedAt: string;
}
export interface AdminOperationsAlerts { checkedAt:string; activeCount:number; alerts:AdminOperationsAlert[]; error?:string }
export class AdminApiError extends Error {
  status: number;
  constructor(status: number, message: string) { super(message); this.status = status; }
}

/** Only credentials typed into a form go into its request body, never a URL or browser storage. */
export function createAdminApi(options: {
  baseUrl?: string;
  token: () => string;
  unauthorized: () => void;
  fetch?: typeof fetch;
}) {
  const base = (options.baseUrl || '/api/admin').replace(/\/+$/, '');
  const send = options.fetch || globalThis.fetch;
  const publicationPath=(media:Media)=>media==='video'?'/models/video':'/models';
  async function request<T>(path: string, method = 'GET', body?: unknown, authenticated = true, signal?: AbortSignal, timeoutMs = 15000, workbook = false): Promise<T> {
    const controller = new AbortController();
    const abort = () => controller.abort();
    if (signal?.aborted) controller.abort();
    else signal?.addEventListener('abort', abort, { once: true });
    const timeout = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const headers: Record<string, string> = { Accept: workbook ? xlsx+', application/json' : 'application/json' };
      if (body !== undefined) headers['Content-Type'] = 'application/json';
      if (authenticated) headers.Authorization = `Bearer ${options.token()}`;
      const response = await send(`${base}${path}`, {
        method, headers, body: body === undefined ? undefined : JSON.stringify(body),
        signal: controller.signal, cache: 'no-store', redirect: 'error',
      });
      if (response.status === 401) {
        if (authenticated) options.unauthorized();
        throw new AdminApiError(401, authenticated ? '登录状态已失效，请重新登录。' : '工号或密码错误。');
      }
      if (!response.ok) {
        const content = await response.text().catch(() => '');
        if (response.status === 403 && content.trim() === 'Invalid CORS request') {
          throw new AdminApiError(403, '请求来源与管理站点不一致，请检查反向代理和 ADMIN_PUBLIC_URL 配置。');
        }
        let failure;
        try { failure = JSON.parse(content); } catch { /* Never display raw proxy errors. */ }
        const safe = failure && ['MODEL_CONFIGURATION_ERROR', 'MODEL_CONFIGURATION_UNAVAILABLE', 'SYSTEM_SETTINGS_ERROR'].includes(failure.code)
          && typeof failure.message === 'string' && failure.message.length <= 300;
        throw new AdminApiError(response.status, safe ? failure.message
          : response.status !== 403 ? '服务请求失败，请稍后重试。'
          : failure?.code === 'FORBIDDEN' ? '当前工号没有此操作权限。' : '请求被拒绝，请检查站点访问限制。');
      }
      if (workbook) {
        if (response.headers.get('content-type')?.split(';')[0]!==xlsx) throw new AdminApiError(0,'没有收到加密工作簿，请重试。');
        return await response.blob() as T;
      }
      if (response.status === 204) return undefined as T;
      // Successful mutation endpoints may return HTTP 200 with no body.
      const content = await response.text();
      return content.trim() ? JSON.parse(content) as T : undefined as T;
    } catch (error) {
      if (error instanceof AdminApiError) throw error;
      // Do not echo fetch/parse errors, response text, credentials or the request URL.
      throw new AdminApiError(0, method === 'PUT'
        ? '保存请求未完成，请刷新列表核对结果后再重试。'
        : '服务暂时无法连接，请检查服务是否启动后重试。');
    } finally { clearTimeout(timeout); signal?.removeEventListener('abort', abort); }
  }
  return {
    login: (employeeNo: string, password: string) => request<AdminLoginResult>('/auth/login', 'POST', { employeeNo, password }, false),
    me: () => request<AdminSession>('/auth/me'),
    logout: () => request<void>('/auth/logout', 'POST'),
    audits: (limit = 50) => request<AdminAuditRow[]>(`/access/audits?limit=${limit}`),
    exportModels: (requestId:string,password:string) =>
      request<Blob>('/models/transfer/export','POST',{requestId,password},true,undefined,90000,true),
    previewModels: (body:TransferFile) =>
      request<TransferPreview>('/models/transfer/preview','POST',body,true,undefined,90000),
    importModels: (body:TransferFile & { previewId:string }) =>
      request<TransferCounts>('/models/transfer/import','POST',body,true,undefined,90000),
    modelPresets: () => request<Preset[]>('/models/presets'),
    presetTemplates: () => request<Preset[]>('/models/presets/templates'),
    archivedPresets: () => request<Preset[]>('/models/presets/archived'),
    managePreset: (body:PresetOperation) => request<PresetReceipt>('/models/presets','POST',body),
    modelPublications: (media:Media='image') => request<PublicationDirectory>(publicationPath(media)+'/publications'),
    publicationHistory: (media:Media='image') => request<PublicationAudit[]>(publicationPath(media)+'/publications/history'),
    draftReadiness: (id:string,media:Media='image') => request<Readiness>(`${publicationPath(media)}/drafts/${encodeURIComponent(id)}/readiness`),
    publishDraft: (id:string, body:PublicationChange,media:Media='image') =>
      request<PublicationReceipt>(`${publicationPath(media)}/drafts/${encodeURIComponent(id)}/publish`,'POST',body),
    changePublication: (id:string, body:PublicationChange,media:Media='image') =>
      request<PublicationReceipt>(`${publicationPath(media)}/publications/${encodeURIComponent(id)}`,'PATCH',body),
    drafts: (media:Media, q:string, status:string, page:number, size=10) =>
      request<Page<Summary>>('/models/drafts?' + new URLSearchParams({media,q,status,page:String(page),size:String(size)})),
    draft: (id:string) => request<Draft>('/models/drafts/' + encodeURIComponent(id)),
    draftHistory: (page:number, size=10) => request<Page<Change>>(`/models/drafts/history?page=${page}&size=${size}`),
    saveDraft: (id:string|null, body:Save, priceOnly=false) => id
      ? request<Saved>(`/models/drafts/${encodeURIComponent(id)}${priceOnly ? '/pricing' : ''}`, 'PUT', body)
      : request<Saved>('/models/drafts', 'POST', body),
    previewDraft: (body:Preview, signal?:AbortSignal) =>
      request<Assessment>('/models/drafts/preview', 'POST', body, true, signal),
    mailSettings: () => request<MailSettings>('/system-settings/mail'),
    paymentSettings: () => request<PaymentSettings>('/system-settings/payment'),
    savePaymentSettings: (body:PaymentSettingsInput) => request<PaymentSettings>('/system-settings/payment', 'PUT', body),
    saveMailSettings: (body:MailSettingsInput) => request<MailSettings>('/system-settings/mail', 'PUT', body),
    testMailConnection: (body:MailSettingsInput) => request<MailTestResult>('/system-settings/mail/test-connection', 'POST', body, true, undefined, 30000),
    testMail: (body:{settings:MailSettingsInput;recipient:string;language:'zh-CN'|'en';template:MailTemplateInput}) => request<MailTestResult>('/system-settings/mail/test-email', 'POST', body, true, undefined, 30000),
    mailTemplate: (language:'zh-CN'|'en') => request<MailTemplate>(`/system-settings/mail/templates/${language}`),
    saveMailTemplate: (language:'zh-CN'|'en', body:MailTemplateInput) => request<MailTemplate>(`/system-settings/mail/templates/${language}`, 'PUT', body),
    restoreMailTemplate: (language:'zh-CN'|'en') => request<MailTemplate>(`/system-settings/mail/templates/${language}/restore`, 'POST'),
    announcements: () => request<AdminAnnouncement[]>('/announcements'),
    createAnnouncement: (body: {title:string;content:string;level:string;startsAt:string;endsAt?:string}) => request<AdminAnnouncement>('/announcements', 'POST', body),
    updateAnnouncement: (id:string, body: {title:string;content:string;level:string;startsAt:string;endsAt?:string}) => request<AdminAnnouncement>(`/announcements/${encodeURIComponent(id)}`, 'PATCH', body),
    publishAnnouncement: (id:string) => request<AdminAnnouncement>(`/announcements/${encodeURIComponent(id)}/publish`, 'POST'),
    archiveAnnouncement: (id:string) => request<AdminAnnouncement>(`/announcements/${encodeURIComponent(id)}/archive`, 'POST'),
    models: async () => {
      const result = await request<AdminModelRow[]>('/models');
      if (!Array.isArray(result)) throw new AdminApiError(0, '模型列表响应格式异常，请稍后重试。');
      return result;
    },
    aiTagModelSettings: async () => {
      const result = await request<AiTagModelSettings[]>('/models/ai-tag-analysis');
      if (!Array.isArray(result)) throw new AdminApiError(0, '标签分析模型列表响应格式异常，请稍后重试。');
      return result;
    },
    createAiTagModelSettings: (body:AiTagModelSettingsInput) => request<AiTagModelSettings>('/models/ai-tag-analysis','POST',body),
    saveAiTagModelSettings: (id:string, body:AiTagModelSettingsInput) => request<AiTagModelSettings>(`/models/ai-tag-analysis/${encodeURIComponent(id)}`,'PUT',body),
    toggleAiTagModelSettings: (id:string, enabled:boolean, expectedVersion:number) => request<AiTagModelSettings>(`/models/ai-tag-analysis/${encodeURIComponent(id)}`,'PATCH',{enabled,expectedVersion}),
    deleteAiTagModelSettings: (id:string) => request<void>(`/models/ai-tag-analysis/${encodeURIComponent(id)}`,'DELETE'),
    wechatLoginSettings: () => request<WechatLoginSettings>('/system-settings/wechat-login'),
    saveWechatLoginSettings: (body:WechatLoginInput) => request<WechatLoginSettings>('/system-settings/wechat-login','PUT',body),
    rewardSettings: () => request<RewardSettings>('/system-settings/rewards'),
    saveRewardSettings: (body:RewardSettingsInput) => request<RewardSettings>('/system-settings/rewards','PUT',body),
    tagAnalysisSettings: () => request<TagAnalysisSettings>('/system-settings/tag-analysis'),
    saveTagAnalysisSettings: (body:{enabled:boolean;expectedVersion:number}) => request<TagAnalysisSettings>('/system-settings/tag-analysis','PUT',body),
    saveModel: (code: string, body: ModelConfigurationRequest) =>
      request<ModelSavedResponse>(`/models/configurations/${encodeURIComponent(code)}`, 'PUT', body),
    modelConfigurationAudits: () => request<AdminModelConfigurationAuditRow[]>('/models/configuration-audits?limit=50'),
    deleteModel: (id: string) => request<void>(`/models/${encodeURIComponent(id)}`, 'DELETE'),
    toggleModel: (id: string, enabled: boolean) =>
      request<void>(`/models/${encodeURIComponent(id)}`, 'PATCH', { enabled }),
    reviewTasks: (status = 'reviewing', params: {from?: string; to?: string; operator?: string; mediaType?:string} = {}) => {
      const query = new URLSearchParams({ status });
      if (params.from) query.set('from', params.from);
      if (params.to) query.set('to', params.to);
      if (params.operator) query.set('operator', params.operator);
      if (params.mediaType && params.mediaType!=='all') query.set('mediaType',params.mediaType);
      return request<AdminGenerationTaskRow[]>(`/generation/tasks?${query.toString()}`);
    },
    reviewTask: (taskId: string) => request<AdminGenerationTaskRow>(`/generation/tasks/${encodeURIComponent(taskId)}`),
    retryImageDownload: (taskId: string, revision: number) =>
      request<{ taskId: string; status: 'queued'; revision: number }>(
        `/generation/tasks/${encodeURIComponent(taskId)}/retry-download`, 'POST', { revision }),
    releaseGeneration: (taskId: string, decision: { userId: string; points: number; reason: string }) =>
      request<{ taskId: string; releasedPoints: number; status: 'failed' }>(
        `/generation/tasks/${encodeURIComponent(taskId)}/release`, 'POST', decision),
    reviewPolicy: () => request<{ reviewRequired: boolean }>('/generation/review-policy'),
    riskSummary: () => request<AdminRiskSummary>('/generation/risk-summary'),
    saveReviewPolicy: (reviewRequired: boolean) => request<{ reviewRequired: boolean }>('/generation/review-policy', 'PUT', { reviewRequired }),
    reviewAssets: (taskId: string) => request<AdminGenerationAssetRow[]>(`/generation/tasks/${encodeURIComponent(taskId)}/assets`),
    reviewAttempts: (taskId: string) => request<AdminGenerationAttemptRow[]>(`/generation/tasks/${encodeURIComponent(taskId)}/attempts`),
    reviewAssetDownloadUrl: (assetId: string) => `${base}/generation/assets/${encodeURIComponent(assetId)}/download`,
    reviewAssetImage: async (assetId: string, cover = false) => {
      const response = await send(`${base}/generation/assets/${encodeURIComponent(assetId)}/${cover?'cover':'preview'}`, { headers: { Authorization: `Bearer ${options.token()}` }, cache: 'no-store', redirect: 'error' });
      if (response.status === 401) { options.unauthorized(); throw new AdminApiError(401, '登录状态已失效，请重新登录。'); }
      if (!response.ok) throw new AdminApiError(response.status, '图片暂不可预览。');
      return URL.createObjectURL(await response.blob());
    },
    videoEvents:(taskId:string)=>request<VideoEvent[]>('/generation/tasks/'+encodeURIComponent(taskId)+'/video/events'),
    resolveVideo:(taskId:string,body:VideoReconciliationInput)=>request<{taskId:string;status:string;releasedPoints:number}>(
      '/generation/tasks/'+encodeURIComponent(taskId)+'/video/resolve','POST',body),
    previewVideo:(asset:AdminGenerationAssetRow,signal:AbortSignal)=>privateClip(async (range,stop)=>{
      const response=await send(base+'/generation/assets/'+encodeURIComponent(asset.id)+'/preview',{
        signal:stop,headers:{Authorization:'Bearer '+options.token(),Range:range},cache:'no-store',redirect:'error'});
      if(response.status===401)options.unauthorized();
      return response;
    },signal,asset.byte_size),
    reviewAsset: (assetId: string, approved: boolean, reason?:string) => request<AdminReviewAssetResponse>(`/generation/assets/${encodeURIComponent(assetId)}/review`, 'POST', { approved, reason }),
    inspirations: (status = '') => request<AdminInspirationRow[]>(`/generation/inspirations?status=${encodeURIComponent(status)}`),
    publishInspiration: (taskId: string, assetIndex: number) => request<any>(`/generation/tasks/${encodeURIComponent(taskId)}/inspirations`, 'POST', { assetIndex }),
    publishInspirations: (assetIds: string[]) => request<{requestedCount:number;publishedCount:number;skippedCount:number;results:Array<{assetId:string;result:'published'|'already_published'|'skipped';reason?:string}>}>('/generation/inspirations/batch-publish', 'POST', { assetIds }),
    publishTaskInspirations: (taskIds: string[]) => request<{requestedTaskCount:number;publishedCount:number;skippedCount:number;results:Array<{taskId:string;publishedCount:number;skippedCount:number;result:'published'|'skipped'|'private'|'deleted'|'missing'}>}>('/generation/inspirations/batch-publish-tasks', 'POST', { taskIds }),
    updateInspiration: (id: string, publishStatus: 'published'|'off_shelf') => request<any>(`/generation/inspirations/${encodeURIComponent(id)}`, 'PATCH', { publishStatus }),
    updateInspirationsStatus: (ids: string[], publishStatus: 'published'|'off_shelf') => request<{requestedCount:number;updatedCount:number;unchangedCount:number;publishStatus:'published'|'off_shelf'}>('/generation/inspirations/batch-status', 'PATCH', { ids, publishStatus }),
    deleteInspiration: (id: string) => request<void>(`/generation/inspirations/${encodeURIComponent(id)}`, 'DELETE'),
    plans: () => request<AdminPlanRow[]>('/entitlements/plans'),
    codeBatches: () => request<AdminCodeBatchRow[]>('/entitlements/codes/batches'),
    codeBatchDetails: (id:string) => request<AdminCodeDetail[]>(`/entitlements/codes/batches/${encodeURIComponent(id)}`),
    users: (q='', status='') => request<AdminUserRow[]>(`/users?q=${encodeURIComponent(q)}&status=${encodeURIComponent(status)}`),
    usersPage: (params:{q?:string;status?:string;from?:string;to?:string;page?:number;pageSize?:number;sort?:string;direction?:'asc'|'desc'} = {}) => {
      const query = new URLSearchParams(); query.set('q', params.q || ''); query.set('status', params.status || '');
      query.set('from', params.from || ''); query.set('to', params.to || '');
      query.set('page', String(params.page || 1)); query.set('pageSize', String(params.pageSize || 20));
      query.set('sort', params.sort || 'created_at'); query.set('direction', params.direction || 'desc');
      return request<AdminUserPage>(`/users/page?${query.toString()}`);
    },
    usersSummary: (q='', status='', from='', to='') => request<AdminUserSummary>(`/users/summary?q=${encodeURIComponent(q)}&status=${encodeURIComponent(status)}&from=${encodeURIComponent(from)}&to=${encodeURIComponent(to)}`),
    exportUsers: async (params:{q?:string;status?:string;from?:string;to?:string;page?:number;pageSize?:number} = {}) => {
      const query = new URLSearchParams({ q: params.q || '', status: params.status || '', from: params.from || '', to: params.to || '', page: String(params.page || 1), pageSize: String(params.pageSize || 20) });
      const controller = new AbortController();
      const timeout = setTimeout(() => controller.abort(), 15000);
      try {
        const response = await send(`${base}/users/export?${query.toString()}`, { headers: { Accept: 'text/csv', Authorization: `Bearer ${options.token()}` }, signal: controller.signal, cache: 'no-store', redirect: 'error' });
        if (response.status === 401) { options.unauthorized(); throw new AdminApiError(401, '登录状态已失效，请重新登录。'); }
        if (!response.ok) throw new AdminApiError(response.status, '用户导出失败，请稍后重试。');
        return await response.blob();
      } catch (error) {
        if (error instanceof AdminApiError) throw error;
        throw new AdminApiError(0, '用户导出未完成，请检查服务后重试。');
      } finally { clearTimeout(timeout); }
    },
    user: (id:string) => request<AdminUserRow>(`/users/${encodeURIComponent(id)}`),
    userCreditHistoryPage: (id:string, page=1, pageSize=20) => request<{items:Array<Record<string,unknown>>;total:number;page:number;pageSize:number}>(`/users/${encodeURIComponent(id)}/credit-history/page?page=${page}&pageSize=${pageSize}`),
    userTasksPage: (id:string, page=1, pageSize=20) => request<{items:TaskSummary[];total:number;page:number;pageSize:number}>(`/users/${encodeURIComponent(id)}/tasks?page=${page}&pageSize=${pageSize}`),
    dashboard: (from?:string,to?:string) => request<AdminDashboardResult>(`/dashboard/summary?from=${encodeURIComponent(from || '')}&to=${encodeURIComponent(to || '')}`),
    dashboardDetails: (params:{metric?:string;from?:string;to?:string;userId?:string;page?:number;pageSize?:number} = {}) => { const query=new URLSearchParams(); for (const [key,value] of Object.entries(params)) if(value!==undefined&&value!=='') query.set(key,String(value)); return request<AdminDashboardDetails>(`/dashboard/details?${query.toString()}`); },
    createUser: (body:{email:string;password:string;status:string}) => request<AdminUserRow>('/users', 'POST', body),
    updateUser: (id:string, body:{email:string;password?:string;status:string}|{status:string}) => request<AdminUserRow>(`/users/${encodeURIComponent(id)}`, 'PATCH', body),
    deleteUser: (id:string) => request<void>(`/users/${encodeURIComponent(id)}`, 'DELETE'),
    banUser: (id:string) => request<AdminUserRow>(`/users/${encodeURIComponent(id)}/ban`, 'POST'),
    unbanUser: (id:string) => request<AdminUserRow>(`/users/${encodeURIComponent(id)}/unban`, 'POST'),
    rechargeUser: (id:string, body:{points:number;note?:string;idempotencyKey:string}) => request<AdminUserRow>(`/users/${encodeURIComponent(id)}/recharge`, 'POST', body),
    rechargeResult: (id:string, idempotencyKey:string) => request<Record<string,unknown>>(`/users/${encodeURIComponent(id)}/recharge-result?idempotencyKey=${encodeURIComponent(idempotencyKey)}`),
    userCreditHistory: (id:string) => request<any[]>(`/users/${encodeURIComponent(id)}/credit-history`),
    pricing: (type:PricingType) => request<AdminPricing>(`/system-settings/pricing/${type}`),
    savePricing: (type:PricingType,body:PricingInput) => request<AdminPricing>(`/system-settings/pricing/${type}`,'PUT',body),
    reconciliation: () => request<any>('/operations/reconciliation'),
    reconciliationDetails: (params:{date?:string;userId?:string;taskId?:string} = {}) => { const query = new URLSearchParams(); if (params.date) query.set('date', params.date); if (params.userId) query.set('userId', params.userId); if (params.taskId) query.set('taskId', params.taskId); return request<AdminReconciliationDetails>(`/operations/reconciliation/details?${query.toString()}`); },
    runtimeHealth: () => request<AdminRuntimeHealth>('/operations/runtime-health'),
    monitorSnapshot: (signal?:AbortSignal) => request<AdminMonitorSnapshot>('/operations/monitor/snapshot','GET',undefined,true,signal),
    monitorInstances: (signal?:AbortSignal) => request<AdminMonitorInstances>('/operations/monitor/instances','GET',undefined,true,signal),
    monitorJobs: (windowHours=24, signal?:AbortSignal) => request<AdminMonitorJobs>(`/operations/monitor/jobs?windowHours=${windowHours}`,'GET',undefined,true,signal),
    monitorLifecycle: (windowHours=24, signal?:AbortSignal) => request<AdminMonitorLifecycle>(`/operations/monitor/lifecycle?windowHours=${windowHours}`,'GET',undefined,true,signal),
    monitorTrends: (windowHours=24, granularity='hour', signal?:AbortSignal, windowMinutes?:number) => request<AdminMonitorTrend>(`/operations/monitor/trends?windowHours=${windowHours}&granularity=${encodeURIComponent(granularity)}${windowMinutes == null ? '' : `&windowMinutes=${windowMinutes}`}`,'GET',undefined,true,signal),
    monitorErrors: (windowHours=24, signal?:AbortSignal, windowMinutes?:number) => request<AdminMonitorErrors>(`/operations/monitor/errors?windowHours=${windowHours}${windowMinutes == null ? '' : `&windowMinutes=${windowMinutes}`}`,'GET',undefined,true,signal),
    storageDiagnostics: (probe = false) => request<AdminStorageDiagnostics>(`/operations/storage-diagnostics?probe=${probe ? 'true' : 'false'}`),
    storageLifecycleDiagnostics: () => request<AdminStorageLifecycleDiagnostics>('/operations/storage-lifecycle-diagnostics'),
    postgresBackupDiagnostics: () => request<AdminPostgresBackupDiagnostics>('/operations/postgres-backup-diagnostics'),
    releasePreflight: () => request<AdminReleasePreflight>('/operations/release-preflight'),
    productionConfigPreflight: () => request<AdminProductionConfigPreflight>('/operations/production-config-preflight'),
    alerts: (status:'active'|'all'|'resolved' = 'active') => request<AdminOperationsAlerts>(`/operations/alerts?status=${status}`),
    acknowledgeAlert: (id:string) => request<AdminOperationsAlert>(`/operations/alerts/${encodeURIComponent(id)}/acknowledge`, 'POST'),
    resolveAlert: (id:string) => request<AdminOperationsAlert>(`/operations/alerts/${encodeURIComponent(id)}/resolve`, 'POST'),
    accessRoles: () => request<AdminRole[]>('/access/roles'),
    accessPermissions: () => request<AdminPermission[]>('/access/permissions'),
    rolePermissions: (code:string) => request<AdminPermission[]>(`/access/roles/${encodeURIComponent(code)}/permissions`),
    updateRolePermissions: (code:string, permissionCodes:string[]) => request<AdminPermission[]>(`/access/roles/${encodeURIComponent(code)}/permissions`,'PUT',{permissionCodes}),
    accessUsers: () => request<AdminAccessUser[]>('/access/users'),
    createAccessUser: (body:{employeeNo:string;displayName:string;email?:string;password:string;status:string;roleCodes?:string[]}) => request<AdminAccessUser>('/access/users','POST',body),
    updateAccessUser: (id:string, body:{employeeNo:string;displayName:string;email?:string;password?:string;status:string;roleCodes?:string[]}) => request<AdminAccessUser>(`/access/users/${encodeURIComponent(id)}`,'PATCH',body),
    updateAccessUserRoles: (id:string, roleCodes:string[]) => request<Array<{code:string;name:string}>>(`/access/users/${encodeURIComponent(id)}/roles`, 'PUT', { roleCodes }),
    resetAccessPassword: (id:string,password:string) => request<void>(`/access/users/${encodeURIComponent(id)}/reset-password`,'POST',{password}),
    updatePlan: (id:string, body:{priceCents:number;grantPoints:number;status:string}) => request<void>(`/entitlements/plans/${encodeURIComponent(id)}`, 'PATCH', body),
    createPlanVersion: (body:{planCode:string;version:number;priceCents:number;grantPoints:number;status:string}) => request<{versionId:string}>('/entitlements/plans', 'POST', body),
    generateCodes: (body:{planVersionId:string;quantity:number;remark?:string}) => request<{batchId:string;batchNo:string;codes:string[]}>('/entitlements/codes/batches','POST',body),
    manualOrder: (body:{externalOrderNo:string;planVersionId:string;reason:string}) => request<{externalOrderNo:string;codeId:string;status:string}>('/entitlements/codes/manual-orders','POST',body),
  };
}
export type AdminApi = ReturnType<typeof createAdminApi>;

export const ADMIN_TOKEN_KEY = 'dream-space-admin-token';
export function restoreStoredToken(session: Storage, legacy: Storage): string {
  // Move the former persistent token to tab-scoped storage; never migrate passwords or API Keys.
  let token = '';
  try { token = session.getItem(ADMIN_TOKEN_KEY) || legacy.getItem(ADMIN_TOKEN_KEY) || ''; }
  catch { /* Browser storage may be unavailable. */ }
  try { legacy.removeItem(ADMIN_TOKEN_KEY); } catch { /* No usable legacy storage. */ }
  try { if (token) session.setItem(ADMIN_TOKEN_KEY, token); } catch { /* Remain memory-only. */ }
  return token;
}
