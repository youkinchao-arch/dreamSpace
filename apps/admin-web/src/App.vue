<script setup lang="ts">
import VideoReview from './components/VideoReview.vue';
import TaskSpecs from './components/TaskSpecs.vue';
import TaskReconciliation from './components/TaskReconciliation.vue';
import { fileSummary, taskSpecs } from './image-spec';
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue';
import { createAdminApi, AdminApiError, ADMIN_TOKEN_KEY, restoreStoredToken } from './admin-api';
import { clearKeys, configurationChanges, formFor, groupModels, keyRequired, nodeStatus, requestFor, supportsReferenceImage, PROVIDERS, type ModelForm, type ModelGroup } from './model-configuration';
import { operationId } from './model-drafts';
import type { AdminInspirationRow, AdminModelRow, AdminGenerationTaskRow, AdminGenerationAssetRow, AdminModelConfigurationAuditRow, ModelConfigurationRequest } from '../../../packages/api-contract/src/index';
import { LayoutDashboard, Users, Package, Ticket, Images, Sparkles, Settings, Activity, SlidersHorizontal, ShieldCheck, KeyRound, RefreshCw, Plus, Download, Search, CalendarDays, X, Info, FileText, Moon, Sun, PanelLeftClose, PanelLeftOpen, ChevronDown, UserRound, LogOut, Bell } from "lucide-vue-next";
import NodeFields from './components/NodeFields.vue';
import ReleasePreflightPanel from './components/ReleasePreflightPanel.vue';
import PostgresBackupPanel from './components/PostgresBackupPanel.vue';
import OperationsMonitorPanel from './components/OperationsMonitorPanel.vue';
import SystemSettings from './components/SystemSettings.vue';
import ModelWorkspace from './components/ModelWorkspace.vue';
import DateRangeFilter from './components/DateRangeFilter.vue';
import { preserveSelectedReviewTask } from './review-workspace';

const nav = [
  ['dashboard', '仪表盘'], ['users', '用户管理'], ['operations', '业务运营'], ['plans', '套餐管理'], ['codes', '兑换码'],
  ['content', '内容与生成'], ['inspirations', '灵感管理'], ['models', '模型配置'], ['risk', '风控审核'], ['access', '工号与权限'], ['announcements', '系统公告'], ['audits', '操作日志'], ['settings', '系统设置'],
] as const;
const navIcons = { dashboard: LayoutDashboard, users: Users, operations: Activity, plans: Package, codes: Ticket, content: Images, inspirations: Sparkles, models: SlidersHorizontal, risk: ShieldCheck, access: KeyRound, announcements: Bell, audits: FileText, settings: Settings };
const pageNames = Object.fromEntries(nav.map(([id, name]) => [id, name]));
const pageMeta: Record<string, { title: string; description: string }> = {
  dashboard: { title: '经营与生成概览', description: '区分现金收入与生成实扣点数，避免后台充值额度被误算为现金收入。' },
  users: { title: '用户管理', description: '统一管理终端账号、点数余额、生成行为和账号状态。' },
  operations: { title: '业务运营', description: '监控生成服务质量、调用时延与消息链路，及时发现运行异常。' },
  plans: { title: '套餐管理', description: '已发布版本不可修改价格与点数，变更需创建新版本。' },
  codes: { title: '兑换码库存', description: '兑换码按套餐版本管理；外部领码与用户核销是两个独立步骤。' },
  content: { title: '内容与生成', description: '查询生成任务、审核结果并管理用户端可见内容。' },
  inspirations: { title: '灵感管理', description: '管理用户端首页可见的精选灵感。' },
  models: { title: '模型配置', description: '管理当前生成服务，配置图片与视频模型的参数和价格。' },
  risk: { title: '风控审核', description: '查看审核队列、策略开关和审核结算结果，快速进入待处理任务。' },
  access: { title: '工号与权限', description: '维护管理工号、角色和最小权限范围，所有写操作记录审计。' },
  announcements: { title: '系统公告', description: '创建、发布和归档平台公告，控制生效时间与展示级别。' },
  settings: { title: '系统设置', description: '管理生成资费、标签分析、奖励点数、邮件、支付与微信登录。' },
  audits: { title: '操作日志', description: '查看管理端写操作记录，便于追踪配置和运营变更。' },
};
const page = ref('dashboard');
const settingsPanel = ref<InstanceType<typeof SystemSettings>>();
const openTags = ref(false);
function goToModels() { openTags.value = true; page.value = 'models'; }
const currentPageMeta = computed(() => pageMeta[page.value] || { title: pageNames[page.value] || '', description: '' });
const sidebarCollapsed = ref(localStorage.getItem('dream-space-admin-sidebar') === 'collapsed');
const darkMode = ref(localStorage.getItem('dream-space-admin-theme') === 'dark');
const profileOpen = ref(false);
const token = ref(restoreStoredToken(sessionStorage, localStorage));
const loggedIn = ref(false);
const adminPermissions = ref<string[]>([]);
const permissionForPage: Record<string,string> = { dashboard:'dashboard.read', users:'users.read', operations:'operations.read', plans:'entitlements.read', codes:'entitlements.read', content:'generation.read', inspirations:'generation.read', models:'models.read', risk:'generation.read', access:'access.read', announcements:'announcements.read', audits:'access.read', settings:'system_settings.read' };
function can(permission: string) { return adminPermissions.value.includes(permission); }
function canPage(pageId: string) { return !permissionForPage[pageId] || can(permissionForPage[pageId]); }
function firstAllowedPage() { return nav.find(([id]) => canPage(id))?.[0] || 'dashboard'; }
const loading = ref(false);
const loginError = ref('');
const toast = ref('');
const rows = ref<AdminModelRow[]>([]);
const reviewMedia=ref('all');
let reviewListEpoch=0;
const reviewTasks = ref<AdminGenerationTaskRow[]>([]);
const reviewLoadError = ref(false);
const reviewAssets = ref<AdminGenerationAssetRow[]>([]);
const reviewAssetsLoading = ref(false);
const reviewAssetsError = ref(false);
const selectedReviewTaskIds = ref<string[]>([]);
const reviewSelectAllElement = ref<HTMLInputElement>();
const taskBatchPublishing = ref(false);
// Kept for the legacy unreachable template below; the active workflow selects tasks.
const selectedPublishAssetIds = ref<string[]>([]);
const inspirationPublishing = ref(false);
const inspirationPublishingAssetIds = ref<string[]>([]);
const modelConfigAudits = ref<AdminModelConfigurationAuditRow[]>([]);
const selectedTask = ref<AdminGenerationTaskRow>({} as AdminGenerationTaskRow);
const selectedSpec = computed(() => taskSpecs(selectedTask.value));
const selectedTaskPresent = computed(() => Boolean(selectedTask.value.id));
let reviewSelectionEpoch = 0;
const reviewLoading = ref(false);
function localDateValue(date: Date) {
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
}
const contentToday = localDateValue(new Date());
const contentFrom = ref(contentToday);
const contentTo = ref(contentToday);
const contentOperator = ref('');
const contentPage = ref(1);
const contentPageSize = ref(10);
const visibleReviewTasks = computed(() => reviewTasks.value.slice((contentPage.value - 1) * contentPageSize.value, contentPage.value * contentPageSize.value));
const publishableReviewTasks = computed(() => reviewTasks.value.filter(canSelectReviewTask));
const allPublishableTasksSelected = computed(() => publishableReviewTasks.value.length > 0 && publishableReviewTasks.value.every(task => selectedReviewTaskIds.value.includes(task.id)));
const somePublishableTasksSelected = computed(() => {
  const count = publishableReviewTasks.value.filter(task => selectedReviewTaskIds.value.includes(task.id)).length;
  return count > 0 && count < publishableReviewTasks.value.length;
});
watch(somePublishableTasksSelected, value => {
  if (reviewSelectAllElement.value) reviewSelectAllElement.value.indeterminate = value;
}, { flush: 'post' });
const reviewRequired = ref<boolean | null>(null);
const reviewPolicySaving = ref(false);
const riskSummary = ref<import('./admin-api').AdminRiskSummary>();
const riskLoading = ref(false);
const inspirations = ref<AdminInspirationRow[]>([]);
const inspirationStatus = ref('');
const inspirationQuery = ref('');
const inspirationLoading = ref(false);
const inspirationLoadError = ref(false);
const inspirationBatchSaving = ref(false);
const selectedInspirationIds = ref<string[]>([]);
const inspirationSelectAllElement = ref<HTMLInputElement>();
const MAX_INSPIRATION_BATCH = 500;
const imageUrls = reactive<Record<string, string>>({});
const plans = ref<import('./admin-api').AdminPlanRow[]>([]);
const codeForm = reactive({ planVersionId: '', quantity: 5000, remark: '' });
const codeResult = ref<{batchNo:string;codes:string[]} | null>(null);
const codeBatches = ref<import('./admin-api').AdminCodeBatchRow[]>([]);
const codeDetails = ref<import('./admin-api').AdminCodeDetail[]>([]); const codeDetailsBatch = ref('');
const manualOrderModal = ref(false); const manualOrderSaving = ref(false);
const manualOrderForm = reactive({ externalOrderNo: '', planVersionId: '', reason: '' });
const users = ref<import('./admin-api').AdminUserRow[]>([]); const userQuery = ref(''); const userStatus = ref('');
const userFrom = ref(''); const userTo = ref(''); const userPreset = ref('all');
const userExporting = ref(false);
const userSectionTab = ref<'users'|'staff'>('users');
const userPage = ref(1); const userPageSize = ref(20); const userTotal = ref(0); const userSummary = ref<import('./admin-api').AdminUserSummary>();
const userSort = ref('created_at'); const userDirection = ref<'asc'|'desc'>('desc'); const userLoading = ref(false);
const reconciliation = ref<any>();
const runtimeHealth = ref<import('./admin-api').AdminRuntimeHealth>();
const storageProbeLoading = ref(false);
const operationsAlerts = ref<import('./admin-api').AdminOperationsAlerts>();
const alertActionId = ref('');
const reconciliationDetails = ref<import('./admin-api').AdminReconciliationDetails>();
const reconciliationDate = ref(contentToday);
const reconciliationUserId = ref(''); const reconciliationTaskId = ref(''); const reconciliationLoading = ref(false);
const rechargeModal = ref<import('./admin-api').AdminUserRow>(); const rechargeForm = reactive({ points: 100, note: '', idempotencyKey: '' }); const rechargeSaving = ref(false);
const userDetail = ref<import('./admin-api').AdminUserRow>(); const userDetailLoading = ref(false); const userDetailTab = ref<'ledger'|'tasks'>('ledger'); const userDetailRows = ref<Array<Record<string,unknown>>>([]); const userDetailTotal = ref(0); const userDetailPage = ref(1); const userDetailPageSize = 20;
const accessUsers = ref<import('./admin-api').AdminAccessUser[]>([]); const accessRoles = ref<import('./admin-api').AdminRole[]>([]); const accessModal = ref(false); const accessSaving = ref(false); const accessEditing = ref<import('./admin-api').AdminAccessUser>();
const accessForm = reactive({employeeNo:'',displayName:'',email:'',password:'',status:'active',roleCodes:[] as string[]});
const auditModal = ref(false); const audits = ref<import('./admin-api').AdminAuditRow[]>([]); const auditLoading = ref(false);
const auditSearch = ref(''); const auditMethod = ref(''); const auditStatus = ref(''); const auditPage = ref(1); const auditPageSize = ref(20); const auditFrom = ref(contentToday); const auditTo = ref(contentToday); const auditError = ref('');
const announcements = ref<import('./admin-api').AdminAnnouncement[]>([]);
const announcementModal = ref(false); const announcementSaving = ref(false); const announcementEditing = ref<import('./admin-api').AdminAnnouncement>();
const announcementForm = reactive({ title: '', content: '', level: 'info', startsAt: '', endsAt: '' });
const userEditing = ref<import('./admin-api').AdminUserRow>();
const userModal = ref(false); const userSaving = ref(false);
const userForm = reactive({ email: '', password: '', status: 'active' });
const dashboard = ref<import('./admin-api').AdminDashboardResult>();
const dashboardRange = ref('today'); const dashboardFrom = ref(''); const dashboardTo = ref(''); const dashboardLoading = ref(false);
const dashboardMetric = ref<'success_images'|'success_clips'|'charged_points'|'revenue_cents'>('success_images');
const dashboardMetricOptions = [{id:'success_images',label:'通过图片'},{id:'success_clips',label:'通过视频'},{id:'charged_points',label:'实扣点数'},{id:'revenue_cents',label:'收入'}] as const;
const dashboardDetail = ref(false); const dashboardDetailMetric = ref('all'); const dashboardDetailUser = ref('');
const dashboardDetailDay = ref('');
const dashboardDetails = ref<import('./admin-api').AdminDashboardDetails>(); const dashboardDetailsLoading = ref(false); const dashboardDetailsError = ref('');
const operationsTab = ref<'monitor'|'finance'|'delivery'>('monitor');
const operationsTabs = [{ id: 'monitor', label: '运维监控' }, { id: 'finance', label: '对账' }, { id: 'delivery', label: '备份与发布' }] as const;
function onOperationsTabKey(event: KeyboardEvent, id: typeof operationsTab.value) {
  const index = operationsTabs.findIndex(tab => tab.id === id);
  const next = event.key === 'ArrowRight' ? (index + 1) % 3 : event.key === 'ArrowLeft' ? (index + 2) % 3 : event.key === 'Home' ? 0 : event.key === 'End' ? 2 : -1;
  if (next < 0) return;
  event.preventDefault();
  operationsTab.value = operationsTabs[next].id;
  nextTick(() => document.getElementById(`operations-tab-${operationsTab.value}`)?.focus());
}
const planEditing = ref<import('./admin-api').AdminPlanRow>();
const planCreate = ref(false); const planCreateSaving = ref(false);
const planCreateForm = reactive({ planCode: 'PLAN_10', version: 2, priceCents: 1000, grantPoints: 500, status: 'draft' });
const planStatus = ref('draft');
const planSaving = ref(false);
const modal = ref(false);
const editing = ref<ModelGroup>();
const form = reactive<ModelForm>(formFor());
const modelDialog=ref<HTMLDialogElement>();
const legacySaving=ref(false);
const legacyRefreshing=ref(false);
const legacyError=ref('');
const legacyUnknown=ref(false);
const legacyConflict=ref(false);
const legacyPreview=ref<ModelConfigurationRequest>();
const legacyChanges=computed(()=>legacyPreview.value?configurationChanges(legacyPreview.value,editing.value):[]);
const legacyVersion=ref(0);
let legacyRevision=0;
let modelReturnFocus:HTMLElement|null=null;
const api = createAdminApi({ token: () => token.value, unauthorized: () => showLogin('登录状态已失效，请重新登录。') });
let toastTimer: ReturnType<typeof setTimeout> | undefined;

function showToast(message: string) { toast.value = message; clearTimeout(toastTimer); toastTimer = setTimeout(() => toast.value = '', 2800); }
function toggleSidebar() { sidebarCollapsed.value = !sidebarCollapsed.value; localStorage.setItem('dream-space-admin-sidebar', sidebarCollapsed.value ? 'collapsed' : 'expanded'); }
function toggleTheme() { darkMode.value = !darkMode.value; localStorage.setItem('dream-space-admin-theme', darkMode.value ? 'dark' : 'light'); }
async function loadReviewPolicy() {
  reviewRequired.value = null;
  try { reviewRequired.value = (await api.reviewPolicy()).reviewRequired; }
  catch { showToast('人工审核设置加载失败'); }
}
async function loadRiskOverview() {
  if (riskLoading.value || reviewPolicySaving.value) return;
  riskLoading.value = true;
  try {
    const [summary, policy] = await Promise.all([api.riskSummary(), api.reviewPolicy()]);
    riskSummary.value = summary;
    reviewRequired.value = policy.reviewRequired;
  } catch (error) { reviewRequired.value = null; showToast(error instanceof AdminApiError ? error.message : '风控概览加载失败。'); }
  finally { riskLoading.value = false; }
}
async function changeReviewPolicy(event: Event) {
  const input = event.target as HTMLInputElement;
  const next = input.checked;
  input.checked = reviewRequired.value === true;
  if (!can('generation.write') || reviewRequired.value === null || reviewPolicySaving.value || riskLoading.value) return;
  reviewPolicySaving.value = true;
  try {
    reviewRequired.value = (await api.saveReviewPolicy(next)).reviewRequired;
    showToast(next ? '图片和视频已开启人工审核' : '人工审核已关闭，新保存的合格图片和视频将自动结算');
  } catch (error) { showToast(error instanceof AdminApiError ? error.message : '审核设置保存失败'); }
  finally { reviewPolicySaving.value = false; }
}
function scrollToCodeGenerator() { document.getElementById('code-generator')?.scrollIntoView({ behavior: 'smooth' }); }
function showLogin(message = '') { if (modal.value) closeModal(true); loggedIn.value = false; adminPermissions.value = []; token.value = ''; sessionStorage.removeItem(ADMIN_TOKEN_KEY); loginError.value = message; }
async function login(event: SubmitEvent) {
  event.preventDefault(); loginError.value = ''; loading.value = true;
  const target = event.currentTarget as HTMLFormElement;
  const data = new FormData(target);
  try {
    const result = await api.login(String(data.get('employeeNo') || '').trim(), String(data.get('password') || ''));
    token.value = result.token; sessionStorage.setItem(ADMIN_TOKEN_KEY, token.value); adminPermissions.value = result.permissions || []; loggedIn.value = true; page.value = firstAllowedPage();
    // The dashboard is already the initial page, so its watcher may not fire after login.
    // Load the initial data explicitly to avoid a blank, all-dash dashboard on first entry.
    await Promise.all([can('models.read') ? loadModels() : Promise.resolve(), can('entitlements.read') ? loadPlans() : Promise.resolve(), can('dashboard.read') ? loadDashboard() : Promise.resolve()]);
  }
  catch (error) { loginError.value = error instanceof AdminApiError ? error.message : '登录服务暂不可用。'; }
  finally { loading.value = false; }
}
async function logout() { if (page.value === 'settings' && settingsPanel.value && !settingsPanel.value.canLeave()) return; try { if (token.value) await api.logout(); } catch { /* Clear local state even if server is unavailable. */ } showLogin(); }
async function restore() { if (!token.value) return; try { const session = await api.me(); adminPermissions.value = session.permissions || []; loggedIn.value = true; page.value = firstAllowedPage(); await Promise.all([can('models.read') ? loadModels() : Promise.resolve(), can('entitlements.read') ? loadPlans() : Promise.resolve(), can('dashboard.read') ? loadDashboard() : Promise.resolve()]); } catch (error) { showLogin(error instanceof AdminApiError && error.status === 403 ? error.message : '登录状态已失效，请重新登录。'); } }
async function loadModels() {
  loading.value = true;
  try {
    rows.value = await api.models();
    try { modelConfigAudits.value = await api.modelConfigurationAudits(); }
    catch { modelConfigAudits.value = []; }
  } catch (error) { showToast(error instanceof AdminApiError ? error.message : '模型列表加载失败。'); }
  finally { loading.value = false; }
}
function auditState(value: AdminModelConfigurationAuditRow['after_state'] | null) { if (!value) return '首次创建'; try { const state = typeof value === 'string' ? JSON.parse(value) : value; return `${state.displayName || state.code || '模型'} · ${state.providerModelId || '—'} · ${state.status === 'active' ? '启用' : '停用'}`; } catch { return '配置已变更'; } }
async function loadPlans() { try { plans.value = await api.plans(); if (!codeForm.planVersionId && plans.value.length) codeForm.planVersionId = plans.value.find(p => p.status === 'published')?.version_id || plans.value[0].version_id; } catch (error) { showToast(error instanceof AdminApiError ? error.message : '套餐列表加载失败。'); } }
async function loadCodeBatches() { try { codeBatches.value = await api.codeBatches(); } catch (error) { showToast(error instanceof AdminApiError ? error.message : '批次库存加载失败。'); } }
async function loadUsers() {
  if (userLoading.value) return;
  userLoading.value = true;
  try {
    const [pageResult, summaryResult] = await Promise.all([
      api.usersPage({ q:userQuery.value, status:userStatus.value, from:userFrom.value, to:userTo.value, page:userPage.value, pageSize:userPageSize.value, sort:userSort.value, direction:userDirection.value }),
      api.usersSummary(userQuery.value, userStatus.value, userFrom.value, userTo.value)
    ]);
    users.value = pageResult.items; userTotal.value = pageResult.total; userSummary.value = summaryResult;
  } catch (error) { showToast(error instanceof AdminApiError ? error.message : '用户列表加载失败。'); }
  finally { userLoading.value = false; }
}
function resetUserPage() { userPage.value = 1; loadUsers(); }
function changeUserSort(key:string) { if (userSort.value === key) userDirection.value = userDirection.value === 'asc' ? 'desc' : 'asc'; else { userSort.value = key; userDirection.value = key === 'email' ? 'asc' : 'desc'; } userPage.value = 1; loadUsers(); }
async function loadOperations() {
  reconciliationLoading.value = true;
  try {
    const [nextReconciliation, nextDetails, nextRuntimeHealth, nextAlerts] = await Promise.all([
      api.reconciliation(),
      api.reconciliationDetails({ date: reconciliationDate.value, userId: reconciliationUserId.value.trim(), taskId: reconciliationTaskId.value.trim() }),
      api.runtimeHealth(), api.alerts()
    ]);
    reconciliation.value = nextReconciliation; reconciliationDetails.value = nextDetails; runtimeHealth.value = nextRuntimeHealth; operationsAlerts.value = nextAlerts;
  } catch (error) { showToast(error instanceof AdminApiError ? error.message : '业务运营数据加载失败。'); }
  finally { reconciliationLoading.value = false; }
}
async function refreshRuntimeHealth() {
  if (page.value !== 'operations' || operationsTab.value !== 'monitor') return;
  const [health, alerts] = await Promise.allSettled([api.runtimeHealth(), api.alerts()]);
  if (health.status === 'fulfilled') runtimeHealth.value = health.value;
  if (alerts.status === 'fulfilled') operationsAlerts.value = alerts.value;
}
async function probeStorage() {
  if (storageProbeLoading.value) return;
  storageProbeLoading.value = true;
  try {
    const storage = await api.storageDiagnostics(true);
    if (runtimeHealth.value) runtimeHealth.value = { ...runtimeHealth.value, storage };
    showToast(storage.status === 'healthy' ? '对象存储只读探测通过。' : (storage.message || '对象存储探测失败。'));
  } catch (error) { showToast(error instanceof AdminApiError ? error.message : '对象存储探测失败。'); }
  finally { storageProbeLoading.value = false; }
}
function ledgerType(value:unknown) {
  return value === 'daily_checkin' ? '签到奖励' : value === 'invite_reward' ? '邀请奖励' : formatLedgerValue(value);
}
function formatLedgerValue(value: unknown) { if (value === null || value === undefined || value === '') return '—'; return String(value); }
function reconciliationRowClass(row: Record<string, unknown>) { return row.reconciled === false ? 'ledger-alert' : ''; }
async function handleAlertAction(alert: import('./admin-api').AdminOperationsAlert, action:'acknowledge'|'resolve') {
  if (alertActionId.value) return;
  alertActionId.value = alert.id;
  try {
    if (action === 'acknowledge') await api.acknowledgeAlert(alert.id); else await api.resolveAlert(alert.id);
    operationsAlerts.value = await api.alerts();
  } catch (error) { showToast(error instanceof AdminApiError ? error.message : '告警状态更新失败。'); }
  finally { alertActionId.value = ''; }
}
function alertSeverityLabel(value:string) { return value === 'critical' ? '严重' : value === 'warning' ? '需关注' : '提示'; }
function alertStatusLabel(value:string) { return value === 'acknowledged' ? '已确认' : value === 'resolved' ? '已关闭' : '未处理'; }

const rechargeIntent = ref<{userId:string;key:string}>();
function openRecharge(user: import('./admin-api').AdminUserRow) { rechargeModal.value=user; rechargeForm.points=100; rechargeForm.note=''; if (!rechargeIntent.value || rechargeIntent.value.userId !== user.id) { rechargeIntent.value={userId:user.id,key:crypto.randomUUID()}; } rechargeForm.idempotencyKey=rechargeIntent.value.key; }
async function queryRechargeResult() { if (!rechargeModal.value || !rechargeForm.idempotencyKey) return; try { const result=await api.rechargeResult(rechargeModal.value.id,rechargeForm.idempotencyKey); showToast(result.status==='succeeded' ? `充值已成功：${result.points} 点。` : '尚未查到充值结果，请稍后重试。'); if (result.status==='succeeded') { rechargeIntent.value=undefined; rechargeModal.value=undefined; await loadUsers(); } } catch(error) { showToast(error instanceof AdminApiError ? error.message : '充值结果查询失败。'); } }
async function openUserDetail(user: import('./admin-api').AdminUserRow) { userDetail.value=user; userDetailTab.value='ledger'; userDetailPage.value=1; await loadUserDetailRows(); }
async function loadUserDetailRows(pageNumber = userDetailPage.value) {
  if (!userDetail.value || userDetailLoading.value) return;
  userDetailLoading.value=true;
  try {
    const result = userDetailTab.value === 'ledger' ? await api.userCreditHistoryPage(userDetail.value.id,pageNumber,userDetailPageSize) : await api.userTasksPage(userDetail.value.id,pageNumber,userDetailPageSize);
    userDetailRows.value=result.items; userDetailTotal.value=result.total; userDetailPage.value=result.page;
  } catch(error) { showToast(error instanceof AdminApiError ? error.message : '用户详情加载失败。'); }
  finally { userDetailLoading.value=false; }
}
function changeUserDetailTab(tab:'ledger'|'tasks') { if (userDetailTab.value===tab) return; userDetailTab.value=tab; userDetailPage.value=1; void loadUserDetailRows(1); }
async function submitRecharge() { if (!rechargeModal.value || rechargeSaving.value) return; rechargeSaving.value=true; try { await api.rechargeUser(rechargeModal.value.id,{points:Number(rechargeForm.points),note:rechargeForm.note,idempotencyKey:rechargeForm.idempotencyKey}); rechargeIntent.value=undefined; rechargeModal.value=undefined; await loadUsers(); showToast('点数已充值。'); } catch(error) { showToast(error instanceof AdminApiError ? error.message : '充值结果未确认，请查询结果或沿用当前幂等键重试。'); } finally { rechargeSaving.value=false; } }
async function loadAccessUsers() { try { [accessUsers.value, accessRoles.value] = await Promise.all([api.accessUsers(), api.accessRoles()]); } catch (error) { showToast(error instanceof AdminApiError ? error.message : '工号或角色列表加载失败。'); } }
async function loadAudits() {
  if (auditLoading.value) return;
  auditLoading.value = true; auditError.value = '';
  try { audits.value = await api.audits(); }
  catch (error) { auditError.value = error instanceof AdminApiError ? error.message : '操作日志加载失败，请重试。'; }
  finally { auditLoading.value = false; }
}
async function openAudits() { auditModal.value=true; await loadAudits(); }
const filteredAudits = computed(() => {
  const q = auditSearch.value.trim().toLowerCase();
  const from = auditFrom.value ? new Date(`${auditFrom.value}T00:00:00`).getTime() : -Infinity;
  const to = auditTo.value ? new Date(`${auditTo.value}T23:59:59.999`).getTime() : Infinity;
  return audits.value.filter(a => {
    const time = new Date(a.created_at).getTime();
    return (!q || `${a.employee_no} ${a.path}`.toLowerCase().includes(q))
      && (!auditStatus.value || (auditStatus.value === 'success' ? a.status < 400 : a.status >= 400))
      && time >= from && time <= to;
  });
});
watch(darkMode, value => document.getElementById('app')?.classList.toggle('admin-dark', value), { immediate: true });
const auditTotalPages = computed(() => Math.max(1, Math.ceil(filteredAudits.value.length / auditPageSize.value)));
watch(auditTotalPages, total => { auditPage.value = Math.min(auditPage.value, total); });
watch([auditFrom, auditTo, auditPageSize], () => { auditPage.value = 1; });
const pagedAudits = computed(() => filteredAudits.value.slice((auditPage.value - 1) * auditPageSize.value, auditPage.value * auditPageSize.value));
function resetAuditFilters() { auditSearch.value = ''; auditMethod.value = ''; auditStatus.value = ''; auditFrom.value = contentToday; auditTo.value = contentToday; auditPage.value = 1; }
function auditTime(value: string) { const date = new Date(value); return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN', { hour12: false }); }
function auditStatusLabel(status: number) { return Number(status) < 400 ? '成功' : '失败'; }
function auditStatusClass(status: number) { return Number(status) < 400 ? 'ok' : 'fail'; }
function dashboardDates() {
  const todayParts = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(new Date());
  const today = `${todayParts.find(p => p.type === 'year')?.value}-${todayParts.find(p => p.type === 'month')?.value}-${todayParts.find(p => p.type === 'day')?.value}`;
  const end = new Date(`${today}T00:00:00+08:00`);
  if (dashboardRange.value === 'custom') return { from: dashboardFrom.value, to: dashboardTo.value };
  const start = new Date(end);
  if (dashboardRange.value === '3d') start.setDate(start.getDate()-2);
  else if (dashboardRange.value === '7d') start.setDate(start.getDate()-6);
  else if (dashboardRange.value === 'month') start.setDate(1);
  const iso=(d:Date)=>new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).format(d);
  return {from:iso(start),to:today};
}
const dashboardDateRange = computed(() => dashboardDates());
function applyDashboardRange(range: { from: string; to: string }) {
  dashboardRange.value = 'custom'; dashboardFrom.value = range.from; dashboardTo.value = range.to;
  void loadDashboard();
}
function applyUserRange(range: { from: string; to: string; preset: string }) {
  userFrom.value = range.from;
  userTo.value = range.to;
  userPreset.value = range.from || range.to ? range.preset : 'all';
  resetUserPage();
}
function applyContentRange(range: { from: string; to: string }) {
  contentFrom.value = range.from; contentTo.value = range.to;
}
function applyAuditRange(range: { from: string; to: string }) {
  auditFrom.value = range.from; auditTo.value = range.to;
}
const trendMax = computed(() => Math.max(1, ...(dashboard.value?.dailyTrend || []).map(item => Number(item[dashboardMetric.value] || 0))));
function trendValue(item: Record<string, unknown>) { return Number(item[dashboardMetric.value] || 0); }
function trendHeight(item: Record<string, unknown>) { return `${Math.max(4, trendValue(item) / trendMax.value * 100)}%`; }
function formatTrendValue(value: number) { return dashboardMetric.value === 'revenue_cents' ? `¥${(value / 100).toFixed(2)}` : dashboardMetric.value === 'charged_points' ? `${value.toLocaleString()} 点` : dashboardMetric.value==='success_clips' ? value.toLocaleString()+' 段' : value.toLocaleString()+' 张'; }
function periodDelta(key:'redemptions'|'revenue_cents'|'charged_points'|'success_images') {
  const current=Number(dashboard.value?.summary?.[key] || 0), previous=Number(dashboard.value?.previousSummary?.[key] || 0), delta=current-previous;
  if (previous === 0) return current === 0 ? '较上一等长周期持平' : `较上一等长周期新增 ${key==='revenue_cents' ? `¥${(current/100).toFixed(2)}` : current.toLocaleString()}`;
  return `${delta > 0 ? '增加' : delta < 0 ? '减少' : '持平'} ${key==='revenue_cents' ? `¥${(Math.abs(delta)/100).toFixed(2)}` : Math.abs(delta).toLocaleString()} · 同比 ${delta >= 0 ? '+' : ''}${(delta/previous*100).toFixed(1)}%`;
}
async function loadDashboard() {
  if (dashboardLoading.value) return;
  dashboardLoading.value=true;
  try {
    const d=dashboardDates();
    if (!d.from || !d.to || d.from > d.to) throw new Error('请选择有效的统计日期范围。');
    dashboard.value=await api.dashboard(d.from,d.to);
  } catch(error) { showToast(error instanceof AdminApiError || error instanceof Error ? error.message : '仪表盘加载失败。'); }
  finally { dashboardLoading.value=false; }
}
async function openDashboardDetails(metric: string, userId = '', day = '') {
  dashboardDetail.value=true; dashboardDetailMetric.value=metric === 'revenue_cents' ? 'revenue' : metric; dashboardDetailUser.value=userId; dashboardDetailDay.value=day; dashboardDetails.value=undefined;
  await loadDashboardDetails(1);
}
async function loadDashboardDetails(pageNumber: number) {
  const dates=dashboardDates(); dashboardDetailsLoading.value=true; dashboardDetailsError.value='';
  try { dashboardDetails.value=await api.dashboardDetails({metric:dashboardDetailMetric.value,from:dashboardDetailDay.value || dates.from,to:dashboardDetailDay.value || dates.to,userId:dashboardDetailUser.value,page:pageNumber,pageSize:20}); }
  catch(error) { dashboardDetailsError.value=error instanceof AdminApiError ? error.message : '明细暂不可用，请重试。'; }
  finally { dashboardDetailsLoading.value=false; }
}
function openDashboardTask(taskId: unknown) {
  if (typeof taskId !== 'string' || !taskId) return;
  dashboardDetail.value=false; page.value='content'; selectedTask.value={} as AdminGenerationTaskRow; reviewAssets.value=[];
  void api.reviewTask(taskId).then(task => selectReviewTask(task)).catch(error => {
    showToast(error instanceof AdminApiError ? error.message : '任务详情暂不可用，请重试。');
  });
}
async function toggleBan(user: import('./admin-api').AdminUserRow) { const wasBanned=user.status==='banned'; try { wasBanned ? await api.unbanUser(user.id) : await api.banUser(user.id); await loadUsers(); showToast(wasBanned ? '用户已解封。' : '用户已封禁。'); } catch (error) { showToast(error instanceof AdminApiError ? error.message : '操作失败。'); } }
function openUser(user?: import('./admin-api').AdminUserRow) { userEditing.value = user; userForm.email = user?.email || ''; userForm.password = ''; userForm.status = user?.status || 'active'; userModal.value = true; }
function closeUser() { if (!userSaving.value) userModal.value = false; }
async function saveUser() { if (userSaving.value) return; userSaving.value = true; try { const body = { email: userForm.email.trim(), ...(userForm.password ? { password: userForm.password } : {}), status: userForm.status }; if (userEditing.value) await api.updateUser(userEditing.value.id, userEditing.value.email === null ? {status:userForm.status} : body); else await api.createUser({ ...body, password: userForm.password }); userModal.value = false; await loadUsers(); showToast(userEditing.value ? '用户已更新。' : '用户已创建。'); } catch (error) { showToast(error instanceof AdminApiError ? error.message : '用户保存失败。'); } finally { userSaving.value = false; } }
async function removeUser(user: import('./admin-api').AdminUserRow) { if (!confirm(`确认删除用户 ${user.email || user.id}？存在业务数据的用户只能封禁。`)) return; try { await api.deleteUser(user.id); await loadUsers(); showToast('用户已删除。'); } catch (error) { showToast(error instanceof AdminApiError ? error.message : '用户删除失败。'); } }
async function exportUsers() {
  if (!users.value.length || userExporting.value) return showToast('暂无当前页用户数据可导出。');
  userExporting.value = true;
  try {
    const blob = await api.exportUsers({ q: userQuery.value, status: userStatus.value, from:userFrom.value, to:userTo.value, page: userPage.value, pageSize: userPageSize.value });
    const url = URL.createObjectURL(blob); const link = document.createElement('a');
    link.href = url; link.download = `mengmoai-users-page-${userPage.value}-${new Date().toISOString().slice(0, 10)}.csv`; link.click(); URL.revokeObjectURL(url);
    showToast('当前页用户已导出。');
  } catch (error) { showToast(error instanceof AdminApiError ? error.message : '用户导出失败。'); }
  finally { userExporting.value = false; }
}
function editPlan(plan: import('./admin-api').AdminPlanRow) { planEditing.value = plan; planStatus.value = plan.status; }
async function savePlan() {
  const plan = planEditing.value;
  if (!plan || planSaving.value) return;
  planSaving.value = true;
  try { await api.updatePlan(plan.version_id, {priceCents:plan.price_cents,grantPoints:plan.grant_points,status:planStatus.value}); planEditing.value = undefined; await loadPlans(); showToast('套餐已更新。'); }
  catch (error) { showToast(error instanceof AdminApiError ? error.message : '套餐更新失败。'); }
  finally { planSaving.value = false; }
}
function openPlanCreate() {
  const first = plans.value[0];
  planCreateForm.planCode = first?.code || 'PLAN_10';
  planCreateForm.version = Math.max(1, ...plans.value.filter(p => p.code === planCreateForm.planCode).map(p => p.version)) + 1;
  const defaults: Record<string,[number,number]> = { PLAN_10:[1000,500], PLAN_20:[2000,1100], PLAN_50:[5000,2500] };
  [planCreateForm.priceCents, planCreateForm.grantPoints] = defaults[planCreateForm.planCode] || [1000,500];
  planCreate.value = true;
}
async function createPlanVersion() {
  if (planCreateSaving.value) return; planCreateSaving.value = true;
  try { await api.createPlanVersion({...planCreateForm}); planCreate.value = false; await loadPlans(); showToast('套餐新版本已创建。'); }
  catch (error) { showToast(error instanceof AdminApiError ? error.message : '套餐新版本创建失败。'); }
  finally { planCreateSaving.value = false; }
}
async function generateCodes() { if (!codeForm.planVersionId) return showToast('请选择套餐版本。'); try { codeResult.value = await api.generateCodes(codeForm); showToast(`已生成 ${codeResult.value.codes.length} 个兑换码。`); } catch (error) { showToast(error instanceof AdminApiError ? error.message : '兑换码生成失败。'); } }
function openManualOrder() { manualOrderForm.externalOrderNo = `MANUAL-${new Date().toISOString().slice(0,10).replaceAll('-','')}-`; manualOrderForm.planVersionId = plans.value.find(p => p.status === 'published')?.version_id || ''; manualOrderForm.reason = ''; manualOrderModal.value = true; }
async function submitManualOrder() { if (manualOrderSaving.value) return; manualOrderSaving.value = true; try { await api.manualOrder({...manualOrderForm}); manualOrderModal.value = false; await loadCodeBatches(); showToast('人工订单已分配兑换码。'); } catch (error) { showToast(error instanceof AdminApiError ? error.message : '人工订单处理失败。'); } finally { manualOrderSaving.value = false; } }
async function viewCodeBatch(batch: import('./admin-api').AdminCodeBatchRow) { try { codeDetails.value = await api.codeBatchDetails(batch.batch_id); codeDetailsBatch.value = batch.batch_no; } catch (error) { showToast(error instanceof AdminApiError ? error.message : '批次明细加载失败。'); } }
function openAccess(user?: import('./admin-api').AdminAccessUser) { accessEditing.value=user; Object.assign(accessForm,{employeeNo:user?.employee_no||'',displayName:user?.display_name||'',email:user?.email||'',password:'',status:user?.status||'active',roleCodes:user?.role_codes ? user.role_codes.split(',').filter(Boolean) : ['SUPER_ADMIN']}); accessModal.value=true; }
async function saveAccess() { if(accessSaving.value)return; if(!accessForm.roleCodes.length) return showToast('请至少选择一个角色。'); if((!accessEditing.value || accessEditing.value.bootstrap) && accessForm.password.length < 8) return showToast('请输入至少 8 位登录密码。'); accessSaving.value=true; try { if(accessEditing.value && !accessEditing.value.bootstrap) await api.updateAccessUser(accessEditing.value.id,{employeeNo:accessForm.employeeNo,displayName:accessForm.displayName,email:accessForm.email,password:accessForm.password||undefined,status:accessForm.status,roleCodes:accessForm.roleCodes}); else await api.createAccessUser({employeeNo:accessForm.employeeNo,displayName:accessForm.displayName,email:accessForm.email,password:accessForm.password,status:accessForm.status,roleCodes:accessForm.roleCodes}); accessModal.value=false; await loadAccessUsers(); showToast(accessEditing.value?.bootstrap?'引导账号已转为数据库工号。':accessEditing.value?'工号已更新。':'工号已创建。'); } catch(error){showToast(error instanceof AdminApiError?error.message:'工号保存失败。');} finally{accessSaving.value=false;} }
async function resetAccess(user: import('./admin-api').AdminAccessUser) { const p=prompt('请输入新的登录密码（至少 8 位）'); if(!p)return; try{await api.resetAccessPassword(user.id,p);showToast('密码已重置。');}catch(error){showToast(error instanceof AdminApiError?error.message:'密码重置失败。');} }
function formatDateTime(value?: string) { if (!value) return '—'; const date = new Date(value); return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN', { hour12: false }); }
function displayAdminUser(nickname?: unknown, email?: unknown, userId?: unknown) {
  const name = typeof nickname === 'string' ? nickname.trim() : '';
  const account = typeof email === 'string' ? email.trim() : '';
  if (!name && !account && typeof userId === 'string' && userId)
    return '用户' + userId.replaceAll('-', '').slice(-8);
  return name || account || '未知用户';
}
function reviewStatusClass(status: string) { return status === 'succeeded' || status === 'partially_succeeded' ? 'ok' : status === 'failed' || status === 'rejected' ? 'fail' : 'wait'; }
function reviewStatusLabel(status: string) { return status === 'succeeded' || status === 'partially_succeeded' ? '已完成' : status === 'failed' || status === 'rejected' ? '失败' : status === 'reconciliation_required' ? '待核对' : status === 'queued' ? '排队中' : status === 'running' ? '处理中' : '待审核'; }
async function loadReviewTasks() {
  const epoch=++reviewListEpoch;
  reviewLoading.value = true;
  reviewLoadError.value = false;
  try {
    contentPage.value = 1;
    selectedReviewTaskIds.value = [];
    const rows=await api.reviewTasks('all', { from: contentFrom.value, to: contentTo.value, operator: contentOperator.value, mediaType:reviewMedia.value });
    if(epoch!==reviewListEpoch)return;
    reviewTasks.value=rows;
    const next = preserveSelectedReviewTask(reviewTasks.value, selectedTask.value?.id);
    if (next) await selectReviewTask(next);
    else {
      reviewSelectionEpoch += 1;
      selectedTask.value = {} as AdminGenerationTaskRow;
      reviewAssets.value = [];
      reviewAssetsError.value = false;
      reviewAssetsLoading.value = false;
    }
  }
  catch (error) { if(epoch!==reviewListEpoch)return; reviewTasks.value=[];reviewSelectionEpoch++;selectedTask.value={} as AdminGenerationTaskRow;reviewLoadError.value = true; showToast(error instanceof AdminApiError ? error.message : '生成任务加载失败。'); }
  finally { if(epoch===reviewListEpoch)reviewLoading.value = false; }
}
function canSelectReviewTask(task: AdminGenerationTaskRow) {
  return Number(task.publishable_asset_count ?? task.publishable_image_count ?? 0) > 0 && !task.is_private && !task.deleted_at;
}
function setReviewTaskSelected(taskId: string, selected: boolean) {
  selectedReviewTaskIds.value = selected
    ? [...new Set([...selectedReviewTaskIds.value, taskId])]
    : selectedReviewTaskIds.value.filter(id => id !== taskId);
}
function setAllPublishableTasksSelected(selected: boolean) {
  selectedReviewTaskIds.value = selected ? publishableReviewTasks.value.map(task => task.id) : [];
}
function togglePublishAsset(assetId: string, selected: boolean) {
  if (selected && !selectedPublishAssetIds.value.includes(assetId)) selectedPublishAssetIds.value = [...selectedPublishAssetIds.value, assetId];
  if (!selected) selectedPublishAssetIds.value = selectedPublishAssetIds.value.filter(id => id !== assetId);
}
async function publishSelectedInspirations() { return; }
async function publishSelectedTasks() {
  const taskIds = selectedReviewTaskIds.value.filter(id => publishableReviewTasks.value.some(task => task.id === id));
  if (!taskIds.length || taskBatchPublishing.value || !can('generation.write')) return;
  if (!confirm(`确认批量发布所选 ${taskIds.length} 个任务中通过审核且非隐私的作品？`)) return;
  const selectedTaskId = selectedTask.value?.id;
  taskBatchPublishing.value = true;
  try {
    const result = await api.publishTaskInspirations(taskIds);
    selectedReviewTaskIds.value = [];
    await loadReviewTasks();
    if (selectedTaskId) {
      const refreshed = reviewTasks.value.find(task => task.id === selectedTaskId);
      if (refreshed) await selectReviewTask(refreshed);
    }
    await loadInspirations();
    showToast(`批量发布完成：发布 ${result.publishedCount} 件，跳过 ${result.skippedCount} 件。`);
  } catch (error) { showToast(error instanceof AdminApiError ? error.message : '批量发布失败，请重新核对任务状态。'); }
  finally { taskBatchPublishing.value = false; }
}
async function loadInspirations() {
  inspirationLoading.value = true;
  inspirationLoadError.value = false;
  try {
    inspirations.value = await api.inspirations(inspirationStatus.value);
    selectedInspirationIds.value = [];
    await Promise.all(inspirations.value.map(async item => {
      if (!item.asset_id || imageUrls[item.asset_id]) return;
      try { imageUrls[item.asset_id] = await api.reviewAssetImage(item.asset_id,item.media_type==='video'); } catch { /* keep the row usable when a preview is unavailable */ }
    }));
    return true;
  }
  catch (error) { inspirationLoadError.value = true; showToast(error instanceof AdminApiError ? error.message : '灵感列表加载失败。'); return false; }
  finally { inspirationLoading.value = false; }
}
async function loadAnnouncements() {
  try { announcements.value = await api.announcements(); }
  catch (error) { showToast(error instanceof AdminApiError ? error.message : '公告列表加载失败。'); }
}
function localDateTimeInput(value?: string) {
  if (!value) return '';
  const date = new Date(value); if (Number.isNaN(date.getTime())) return '';
  const pad = (part: number) => String(part).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}
function localDateInput(value?: string) {
  if (!value) return '';
  const date = new Date(value); if (Number.isNaN(date.getTime())) return '';
  const pad = (part: number) => String(part).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}
function openAnnouncement(item?: import('./admin-api').AdminAnnouncement) {
  announcementEditing.value = item;
  Object.assign(announcementForm, {
    title: item?.title || '', content: item?.content || '', level: item?.level || 'info',
    startsAt: localDateInput(item?.starts_at) || contentToday,
    endsAt: localDateInput(item?.ends_at)
  });
  announcementModal.value = true;
}
function closeAnnouncement() { if (!announcementSaving.value) announcementModal.value = false; }
async function saveAnnouncement() {
  if (announcementSaving.value) return;
  announcementSaving.value = true;
  try {
    const body = { title: announcementForm.title.trim(), content: announcementForm.content.trim(), level: announcementForm.level,
      startsAt: announcementForm.startsAt ? `${announcementForm.startsAt}T00:00:00+08:00` : '', endsAt: announcementForm.endsAt ? `${announcementForm.endsAt}T23:59:59+08:00` : '' };
    if (announcementEditing.value) await api.updateAnnouncement(announcementEditing.value.id, body);
    else await api.createAnnouncement(body);
    announcementModal.value = false; await loadAnnouncements(); showToast(announcementEditing.value ? '公告已更新。' : '公告草稿已创建。');
  } catch (error) { showToast(error instanceof AdminApiError ? error.message : '公告保存失败。'); }
  finally { announcementSaving.value = false; }
}
async function publishAnnouncement(item: import('./admin-api').AdminAnnouncement) {
  try { await api.publishAnnouncement(item.id); await loadAnnouncements(); showToast('公告已发布。'); }
  catch (error) { showToast(error instanceof AdminApiError ? error.message : '公告发布失败。'); }
}
async function archiveAnnouncement(item: import('./admin-api').AdminAnnouncement) {
  if (!confirm(`确认归档公告“${item.title}”？`)) return;
  try { await api.archiveAnnouncement(item.id); await loadAnnouncements(); showToast('公告已归档。'); }
  catch (error) { showToast(error instanceof AdminApiError ? error.message : '公告归档失败。'); }
}
function announcementStatusLabel(status: string) { return status === 'published' ? '已发布' : status === 'archived' ? '已归档' : '草稿'; }
function announcementLevelLabel(level: string) { return level === 'critical' ? '重要' : level === 'warning' ? '提醒' : '信息'; }
const filteredInspirations = computed(() => {
  const query = inspirationQuery.value.trim().toLowerCase();
  return inspirations.value.filter(item => !query || `${item.title || ''} ${item.author || ''}`.toLowerCase().includes(query));
});
const allVisibleInspirationsSelected = computed(() => filteredInspirations.value.length > 0
  && filteredInspirations.value.every(item => selectedInspirationIds.value.includes(item.id)));
const someVisibleInspirationsSelected = computed(() => {
  const selectedCount = filteredInspirations.value.filter(item => selectedInspirationIds.value.includes(item.id)).length;
  return selectedCount > 0 && selectedCount < filteredInspirations.value.length;
});
watch(inspirationQuery, () => { selectedInspirationIds.value = []; });
watch(someVisibleInspirationsSelected, value => {
  if (inspirationSelectAllElement.value) inspirationSelectAllElement.value.indeterminate = value;
}, { flush: 'post' });
function setInspirationSelected(id: string, selected: boolean) {
  if (selected) {
    if (selectedInspirationIds.value.length >= MAX_INSPIRATION_BATCH) { showToast(`每批最多处理 ${MAX_INSPIRATION_BATCH} 条，请缩小筛选范围。`); return; }
    if (!selectedInspirationIds.value.includes(id)) selectedInspirationIds.value = [...selectedInspirationIds.value, id];
  } else selectedInspirationIds.value = selectedInspirationIds.value.filter(value => value !== id);
}
function setAllVisibleInspirationsSelected(event: Event) {
  const selected = (event.target as HTMLInputElement).checked;
  if (selected && filteredInspirations.value.length > MAX_INSPIRATION_BATCH) return;
  selectedInspirationIds.value = selected ? filteredInspirations.value.map(item => item.id) : [];
}
async function updateSelectedInspirations(publishStatus: 'published'|'off_shelf') {
  if (inspirationBatchSaving.value || !selectedInspirationIds.value.length || !can('generation.write')) return;
  const selected = inspirations.value.filter(item => selectedInspirationIds.value.includes(item.id));
  const unchanged = selected.filter(item => item.publish_status === publishStatus).length;
  const action = publishStatus === 'published' ? '上架' : '下架';
  const changed = selected.length - unchanged;
  if (!changed) { showToast(`所选灵感已全部${action}。`); return; }
  if (!confirm(`确认批量${action} ${changed} 条灵感？${unchanged ? `另有 ${unchanged} 条已处于目标状态，将跳过。` : ''}`)) return;
  inspirationBatchSaving.value = true;
  try {
    const result = await api.updateInspirationsStatus(selectedInspirationIds.value, publishStatus);
    const reloaded = await loadInspirations();
    showToast(reloaded
      ? `批量${action}完成：更新 ${result.updatedCount} 条，跳过 ${result.unchangedCount} 条。`
      : `已更新 ${result.updatedCount} 条，但列表刷新失败；重新进入灵感管理核对。`);
  } catch (error) {
    showToast(error instanceof AdminApiError ? error.message : `批量${action}失败，未修改任何项目。`);
  } finally { inspirationBatchSaving.value = false; }
}
function canPublishAsset(asset: AdminGenerationAssetRow) {
  return asset.review_status === 'approved' && !asset.storage_deleted_at && !asset.inspiration_publish_status
    && !selectedTask.value?.is_private && !selectedTask.value?.deleted_at;
}
async function publishInspiration(asset: AdminGenerationAssetRow) {
  if (!selectedTask.value || !canPublishAsset(asset) || inspirationPublishingAssetIds.value.includes(asset.id)) return;
  inspirationPublishingAssetIds.value = [...inspirationPublishingAssetIds.value, asset.id];
  try {
    const outcome = await api.publishInspiration(selectedTask.value.id, asset.asset_index);
    showToast(outcome.created ? '灵感已发布。' : '这件作品已发布或已下架。');
    await selectReviewTask(selectedTask.value);
    await loadInspirations();
  } catch (error) { showToast(error instanceof AdminApiError ? error.message : '灵感发布失败。'); }
  finally { inspirationPublishingAssetIds.value = inspirationPublishingAssetIds.value.filter(id => id !== asset.id); }
}
async function toggleInspiration(item: AdminInspirationRow) {
  const next = item.publish_status === 'published' ? 'off_shelf' : 'published';
  try { await api.updateInspiration(item.id, next); await loadInspirations(); showToast(next === 'published' ? '灵感已发布。' : '灵感已下架。'); }
  catch (error) { showToast(error instanceof AdminApiError ? error.message : '灵感状态更新失败。'); }
}
async function deleteInspiration(item: AdminInspirationRow) {
  if (!confirm(`确认删除这条灵感？原任务保留时，图片保留；原任务已删除且图片无其他引用时，会立即删除图片，无法恢复。`)) return;
  try { await api.deleteInspiration(item.id); await loadInspirations(); showToast('灵感已删除，图片按任务引用规则清理。'); }
  catch (error) { showToast(error instanceof AdminApiError ? error.message : '灵感删除失败。'); }
}
const unitLabels:Record<string,string>={queued:'待发',sending:'制作中',received:'转存中',stored:'已保存',pending:'待审',approved:'已通过',rejected:'未通过',failed:'未交付',unknown:'待核对',cancelled:'已取消'};
async function releasedTask(taskId: string, points: number,recovered=false) {
  if (!loggedIn.value || selectedTask.value.id !== taskId) return;
  showToast(recovered?'已核对，已保存的图片按审核结果结算。':`已释放 ${points} 点，任务已关闭。`);
  await selectReviewTask(selectedTask.value);
  if (selectedTask.value.id === taskId) reviewTasks.value = reviewTasks.value.map(t => t.id === taskId ? selectedTask.value : t);
}
async function selectReviewTask(task: AdminGenerationTaskRow) {
  const epoch = ++reviewSelectionEpoch;
  selectedTask.value = task;
  reviewAssets.value = [];
  reviewAssetsError.value = false;
  reviewAssetsLoading.value = true;
  try {
    const [detail, assets] = await Promise.all([api.reviewTask(task.id), api.reviewAssets(task.id)]);
    if (epoch !== reviewSelectionEpoch) return;
    selectedTask.value = detail;
    reviewAssets.value = assets;
    if(detail.media_type==='video')return;
    await Promise.all(assets.filter(asset => !asset.storage_deleted_at && (asset.review_status === 'approved' || asset.review_status === 'pending')).map(async asset => {
      try { imageUrls[asset.id] = await api.reviewAssetImage(asset.id); } catch { /* unavailable image is shown as failed preview */ }
    }));
  }
  catch (error) {
    if (epoch !== reviewSelectionEpoch) return;
    reviewAssetsError.value = true;
    showToast(error instanceof AdminApiError ? error.message : '任务结果加载失败。');
  }
  finally { if (epoch === reviewSelectionEpoch) reviewAssetsLoading.value = false; }
}
async function refreshDownload(id:string, quiet=false) {
  if (!loggedIn.value || selectedTask.value.id!==id) return;
  const epoch=reviewSelectionEpoch;
  if (quiet) {
    try {
      const detail=await api.reviewTask(id);
      if (epoch!==reviewSelectionEpoch || selectedTask.value.id!==id) return;
      selectedTask.value=detail;
    } catch {
      if (epoch===reviewSelectionEpoch) showToast('取图进度更新失败，请刷新状态。');
      return;
    }
  }
  if (!quiet || selectedTask.value.status!=='reconciliation_required') await selectReviewTask(selectedTask.value);
  if (selectedTask.value.id===id) reviewTasks.value=reviewTasks.value.map(row=>row.id===id?selectedTask.value:row);
}
function taskStatus(task:AdminGenerationTaskRow) {
  if (task.status==='reconciliation_required' && task.download_state) {
    if (task.download_state==='waiting' && !task.reconciliation_due) return '等待取图';
    if (['queued','fetching','received'].includes(task.download_state)) return '正在取图';
  }
  return reviewStatusLabel(task.status);
}
async function refreshClip(message:string,id:string){
  if(!loggedIn.value||selectedTask.value.id!==id)return;
  if(message)showToast(message);
  await selectReviewTask(selectedTask.value);
  if(selectedTask.value.id===id)reviewTasks.value=reviewTasks.value.map(row=>row.id===id?selectedTask.value:row);
}
const previewPixels = reactive<Record<string,string>>({});
function rememberPixels(id: string, event: Event) {
  const image = event.currentTarget as HTMLImageElement;
  if (image.naturalWidth && image.naturalHeight) previewPixels[id] = image.naturalWidth + ' × ' + image.naturalHeight + ' px';
}
function reviewImageUrl(assetId: string) { return imageUrls[assetId] || ''; }
function openModel(group:ModelGroup|undefined, revision:number, version=0) {
  if (!can('models.write') || !revision) return;
  editing.value=group;
  Object.assign(form,formFor(group));
  if (group && !PROVIDERS.some(item=>item.code===group.model.provider_code)) form.providerCode=group.model.provider_code;
  legacyRevision=revision; legacyVersion.value=version;
  legacyError.value=''; legacyUnknown.value=legacyConflict.value=false; legacyPreview.value=undefined;
  modelReturnFocus=document.activeElement as HTMLElement;
  modal.value=true; nextTick(()=>modelDialog.value?.showModal());
}
function openPublishedModel(modelId:string, revision:number, version:number) {
  const group = modelGroups.value.find(item=>item.model.model_id===modelId);
  if (!group) { void loadModels(); return showToast('配置未加载完成，请刷新后重试。'); }
  openModel(group,revision,version);
}
function closeModal(force=false) {
  if (!force && (legacySaving.value||legacyRefreshing.value)) return;
  if (!force && legacyUnknown.value && !confirm('尚未收到回执。关闭前可用原操作核对；确定关闭？')) return;
  clearKeys(form); legacyPreview.value=undefined;
  modelDialog.value?.close(); modal.value=false;
  nextTick(()=> (modelReturnFocus?.isConnected?modelReturnFocus:document.getElementById('model-image'))?.focus());
}
function reviewModelConfiguration() {
  if(legacySaving.value) return;
  try {
    const body=requestFor(form,editing.value);
    legacyError.value='';
    legacyPreview.value={...body,mutation:{requestId:operationId(),expectedRevision:legacyRevision,expectedVersion:legacyVersion.value}};
    nextTick(()=>document.getElementById('legacy-preview-title')?.focus());
  } catch(error) { legacyError.value=error instanceof Error?error.message:'请检查模型配置。'; }
}
function returnToModelFields() {
  legacyPreview.value=undefined; legacyError.value=''; legacyConflict.value=false; legacyUnknown.value=false;
  nextTick(()=>modelDialog.value?.querySelector<HTMLInputElement>('input')?.focus());
}
async function saveModel() {
  const body=legacyPreview.value;
  if (!body || legacySaving.value || legacyConflict.value) return;
  legacySaving.value=true; legacyError.value='';
  try {
    const pathCode=editing.value?.model.model_code||body.code!;
    const result=await api.saveModel(pathCode,body);
    if(!result?.id || result.code!==body.code) throw new AdminApiError(0,'未收到完整的保存回执。');
    closeModal(true); await loadModels();
    showToast(body.enabled?'GPT 兼容模型配置已发布。':'模型配置已保存，尚未启用。');
  } catch(error) {
    legacyConflict.value=error instanceof AdminApiError&&error.status===409;
    legacyUnknown.value=!(error instanceof AdminApiError)||error.status===0||error.status>=500;
    legacyError.value=legacyUnknown.value?'未收到保存回执，可沿用本次操作核对。':legacyConflict.value?'目录或配置已更新。读取最新版本后，可以保留当前填写内容并重新核对。':error instanceof Error?error.message:'保存配置失败。';
    nextTick(()=>document.getElementById('legacy-editor-error')?.focus());
  } finally { legacySaving.value=false; }
}
async function deleteModel(group: ModelGroup) {
  if (group.model.model_status === 'active') { showToast('启用中的模型不能删除，请先停用。'); return; }
  if (!confirm(`确认删除模型“${group.model.display_name}”（${group.model.model_code}）？`)) return;
  try { await api.deleteModel(group.model.model_id); await loadModels(); showToast('模型配置已删除。'); }
  catch (error) { showToast(error instanceof AdminApiError ? error.message : '模型删除失败。'); }
}
async function refreshLegacyBaseline() {
  if(legacySaving.value||legacyRefreshing.value) return;
  legacyRefreshing.value=true;
  try {
    const directory=await api.modelPublications();
    const groups=groupModels(await api.models());
    const currentId=editing.value?.model.model_id;
    const latest=currentId?groups.find(item=>item.model.model_id===currentId):undefined;
    if(currentId&&!latest) throw new Error('原配置已不存在，请关闭后重新选择。');
    if(!currentId&&groups.some(item=>item.model.model_code===form.code.trim())) throw new Error('该编码已被使用。请返回修改编码，再读取目录。');
    const release=directory.items.find(item=>item.modelId===currentId);
    if(release?.enabled) form.enabled=true;
    editing.value=latest;
    legacyRevision=directory.revision;
    legacyVersion.value=release?.version||0;
    returnToModelFields();
  } catch(error) {
    legacyError.value=error instanceof Error?error.message:'读取最新配置失败。';
    nextTick(()=>document.getElementById('legacy-editor-error')?.focus());
  } finally { legacyRefreshing.value=false; }
}
const modelGroups = computed(() => groupModels(rows.value));
const unpublishedGroups=(released:string[])=>modelGroups.value.filter(group=>!released.includes(group.model.model_id));
const currentGroup = computed(() => editing.value);
onMounted(async () => {
  await restore();
  if (loggedIn.value && page.value === 'content') await loadReviewTasks();
});
let revertingPage = false;
watch(page, (value, previous) => {
  if (revertingPage) { revertingPage = false; return; }
  if (loggedIn.value && previous === 'settings' && settingsPanel.value && !settingsPanel.value.canLeave()) {
    revertingPage = true; page.value = previous;
    return;
  }
  if (!loggedIn.value) return;
  if (value === 'content') { loadReviewTasks(); loadInspirations(); }
  if (value === 'inspirations') loadInspirations();
  if (value === 'models') loadModels();
  else openTags.value = false;
  if (value === 'risk') loadRiskOverview();
  if (value === 'users') { loadUsers(); }
  if (value === 'operations') loadOperations();
  if (value === 'dashboard') loadDashboard();
  if (value === 'plans' || value === 'codes') loadPlans();
  if (value === 'codes') loadCodeBatches();
  if (value === 'access') loadAccessUsers();
  if (value === 'audits') { auditPage.value = 1; loadAudits(); }
  if (value === 'announcements') loadAnnouncements();
});
watch(contentPageSize, () => { contentPage.value = 1; });
</script>

<template>
  <main v-if="!loggedIn" class="admin-login">
    <section class="login-card">
      <div class="login-brand"><span class="brand-mark" aria-hidden="true"></span><span><strong>梦貘 AI 管理台</strong><small>OPERATIONS CONSOLE</small></span></div>
      <h1>工号登录</h1><p>登录后进入运营管理工作台。</p>
      <form class="login-form" @submit="login">
        <label>工号<input class="input" name="employeeNo" autocomplete="username" required></label>
        <label>密码<input class="input" name="password" type="password" autocomplete="current-password" required></label>
        <p class="error" role="alert">{{ loginError }}</p>
        <button class="btn primary submit" :disabled="loading">{{ loading ? '正在登录…' : '登录' }}</button>
      </form>
      <small class="login-note">开发环境使用本地工号密码，短信验证码已关闭。</small>
    </section>
  </main>

  <div v-else class="app-shell" :class="{ 'sidebar-collapsed': sidebarCollapsed, 'theme-dark': darkMode }" @click.self="profileOpen = false">
    <aside class="sidebar">
      <div class="brand"><span class="brand-mark" aria-hidden="true"></span><span class="brand-copy"><strong>梦貘 AI</strong><small>OPERATIONS CONSOLE</small></span></div>
      <nav class="nav" aria-label="管理导航">
        <div class="nav-label">总览</div>
        <button v-for="(item, index) in nav" :key="item[0]" v-show="(index === 0 || index === 1) && canPage(item[0])" class="nav-btn" :class="{ active: page === item[0] }" :title="item[1]" :aria-label="item[1]" @click="page = item[0]"><component :is="navIcons[item[0]]" class="nav-icon" aria-hidden="true"/><span>{{ item[1] }}</span></button>
        <div class="nav-label">业务运营</div>
        <button v-for="item in nav.slice(2, 7)" :key="item[0]" v-show="canPage(item[0])" class="nav-btn" :class="{ active: page === item[0] }" :title="item[1]" :aria-label="item[1]" @click="page = item[0]"><component :is="navIcons[item[0]]" class="nav-icon" aria-hidden="true"/><span>{{ item[1] }}</span></button>
        <div class="nav-label">平台治理</div>
        <button v-for="item in nav.slice(7)" :key="item[0]" v-show="canPage(item[0])" class="nav-btn" :class="{ active: page === item[0] }" :title="item[1]" :aria-label="item[1]" @click="page = item[0]"><component :is="navIcons[item[0]]" class="nav-icon" aria-hidden="true"/><span>{{ item[1] }}</span></button>
      </nav>
      <div class="sidebar-tools">
        <button class="sidebar-tool" type="button" @click="toggleTheme"><Moon v-if="!darkMode" class="ui-icon" aria-hidden="true"/><Sun v-else class="ui-icon" aria-hidden="true"/><span>{{ darkMode ? '浅色模式' : '深色模式' }}</span></button>
        <button class="sidebar-tool" type="button" @click="toggleSidebar"><PanelLeftClose v-if="!sidebarCollapsed" class="ui-icon" aria-hidden="true"/><PanelLeftOpen v-else class="ui-icon" aria-hidden="true"/><span>{{ sidebarCollapsed ? '展开' : '收起' }}</span></button>
      </div>
    </aside>
    <div class="shell content-shell">
      <header class="topbar"><div class="topbar-title"><h1>{{ currentPageMeta.title }}</h1><p>{{ currentPageMeta.description }}</p></div><div class="top-actions"><div class="profile-menu"><button class="profile-trigger" type="button" :aria-expanded="profileOpen" @click.stop="profileOpen = !profileOpen"><span class="profile-avatar">AD</span><span class="profile-copy"><strong>admin</strong><small>Admin</small></span><ChevronDown class="profile-chevron" aria-hidden="true"/></button><div v-if="profileOpen" class="profile-popover" @click.stop><div class="profile-summary"><span class="profile-avatar large">AD</span><div><strong>admin</strong><small>admin@dream.local · Admin</small></div></div><button class="profile-action" type="button" @click="page = 'access'; profileOpen = false"><UserRound class="ui-icon" aria-hidden="true"/>个人资料</button><div class="profile-divider"></div><button class="profile-action danger-text" type="button" @click="logout"><LogOut class="ui-icon" aria-hidden="true"/>退出登录</button></div></div></div></header>
      <main class="page" :class="{ 'users-staff-mode': page === 'users' && userSectionTab === 'staff', 'content-workspace': page === 'content', 'content-workspace-has-detail': page === 'content' && selectedTaskPresent }" :data-operations-tab="page === 'operations' ? operationsTab : ''">
        <div v-if="page === 'operations'" class="operations-tabs" role="tablist" aria-label="业务运营分区">
          <button v-for="tab in operationsTabs" :id="`operations-tab-${tab.id}`" :key="tab.id" class="btn" :class="{ primary: operationsTab === tab.id }" role="tab" :aria-controls="`operations-${tab.id}`" :aria-selected="operationsTab === tab.id" :tabindex="operationsTab === tab.id ? 0 : -1" @click="operationsTab = tab.id" @keydown="onOperationsTabKey($event, tab.id)">{{ tab.label }}</button>
        </div>
        <SystemSettings v-if="page === 'settings'" ref="settingsPanel" :api="api" :can-write="can('system_settings.write')" :on-navigate-models="goToModels"/>
        <ModelWorkspace v-else-if="page === 'models'" :api="api" :loading="loading" :start-tags="openTags"
          :rights="{edit:can('models.write'),prices:can('system_settings.read'),priceEdit:can('system_settings.read')&&can('system_settings.write'),revoke:can('models.credentials.rotate'),transfer:can('models.transfer')&&can('models.write')&&can('system_settings.write')&&can('system_settings.read')}"
          @refresh="loadModels" @create="openModel(undefined,$event)" @edit-legacy="openPublishedModel" @message="showToast">
          <template #legacy="{releasedModelIds,revision}">
            <div v-if="unpublishedGroups(releasedModelIds).length" class="table-wrap md-unpublished">
              <div class="md-head"><div><h2>原有未发布配置</h2><p>启用前核对配置，通过后才进入用户目录。</p></div></div>
              <table>
                <thead><tr><th>模型显示名</th><th>厂商</th><th>厂商模型名称</th><th>主节点</th><th>备用节点</th><th>发布状态</th><th>操作</th></tr></thead>
                <tbody>
                  <tr v-for="group in unpublishedGroups(releasedModelIds)" :key="group.model.model_id">
                    <td><strong>{{ group.model.display_name }}</strong><br>
                      <span class="muted mono">{{ group.model.model_code }}</span><br>
                      <span class="muted">{{ supportsReferenceImage(group.model) ? '文生图、参考图生成' : '仅文生图' }}</span>
                    </td>
                    <td data-title="厂商">{{ group.model.provider_name }}</td>
                    <td data-title="厂商型号" class="mono">{{ group.model.provider_model_id }}</td>
                    <td data-title="主节点"><span class="status" :class="nodeStatus(group.primary).class">{{ nodeStatus(group.primary).text }}</span></td>
                    <td data-title="备用节点"><span class="status" :class="nodeStatus(group.backup).class">{{ nodeStatus(group.backup).text }}</span></td>
                    <td data-title="发布状态"><span class="status wait">未发布</span></td>
                    <td><span v-if="!can('models.write')" class="muted">只读</span>
                      <template v-else>
                        <button class="link" :disabled="loading" @click="openModel(group,revision)">编辑配置</button>
                        <button class="link danger-text" :title="group.model.model_status === 'active' ? '请先停用再删除' : '删除模型配置'" @click="deleteModel(group)">删除</button>
                      </template>
                    </td>
                  </tr>
                  <tr v-if="!modelGroups.length"><td colspan="7" class="empty">{{ loading ? '加载中…' : '暂无已配置模型，请新增配置。' }}</td></tr>
                </tbody>
              </table>
            </div>
          </template>
          <template #history>
            <section class="panel section-gap"><div class="panel-head"><strong>图片模型配置记录</strong><span class="meta">记录配置修改，不含任务运行时的自动切备</span></div><div class="table-wrap"><table><thead><tr><th>时间</th><th>模型</th><th>操作者</th><th>变更前</th><th>变更后</th></tr></thead><tbody><tr v-for="audit in modelConfigAudits" :key="audit.id"><td class="mono">{{ formatDateTime(audit.created_at) }}</td><td>{{ audit.model_code }}</td><td>{{ audit.changed_by || '系统 / 未记录' }}</td><td>{{ auditState(audit.before_state || null) }}</td><td>{{ auditState(audit.after_state) }}</td></tr><tr v-if="!modelConfigAudits.length"><td colspan="5" class="empty">暂无配置变更记录。</td></tr></tbody></table></div></section>
          </template>
        </ModelWorkspace>
        <template v-else-if="page === 'users'"><div class="page-head"><div><h1>用户管理</h1><p>分别管理终端创作账号与后台管理工号。</p></div><div class="actions"><template v-if="userSectionTab === 'users'"><button class="btn primary" @click="openUser()"><Plus class="ui-icon" aria-hidden="true"/>新增用户</button><button class="btn" @click="exportUsers"><Download class="ui-icon" aria-hidden="true"/>导出当前页</button></template><button v-else class="btn" @click="loadAccessUsers"><RefreshCw class="ui-icon" aria-hidden="true"/>刷新工号</button></div></div><div class="user-section-tabs" role="tablist" aria-label="用户管理对象"><button class="btn" :class="{primary:userSectionTab === 'users'}" role="tab" :aria-selected="userSectionTab === 'users'" @click="userSectionTab='users'">终端用户</button><button v-if="can('access.read')" class="btn" :class="{primary:userSectionTab === 'staff'}" role="tab" :aria-selected="userSectionTab === 'staff'" @click="userSectionTab='staff'; loadAccessUsers()">管理工号</button></div><template v-if="userSectionTab === 'users'"><section class="user-summary"><article><span>匹配用户</span><strong>{{ userSummary?.total_users ?? userTotal }}</strong><small>当前筛选结果</small></article><article><span>正常用户</span><strong>{{ userSummary?.active_users ?? '—' }}</strong><small>可正常登录和创作</small></article><article><span>可用点数</span><strong>{{ userSummary?.available_points ?? '—' }}</strong><small>当前筛选余额合计</small></article><article><span>审核通过图片</span><strong>{{ userSummary?.approved_image_count ?? '—' }}</strong><small>视频 {{userSummary?.approved_clip_count??0}} 段 · {{userSummary?.video_seconds??0}} 秒</small></article></section><section class="panel users-panel"><div class="toolbar"><div class="search"><Search class="ui-icon" aria-hidden="true"/><input v-model="userQuery" class="input" placeholder="昵称 / 邮箱 / 用户 ID" @keyup.enter="resetUserPage"></div><select v-model="userStatus" class="select" @change="resetUserPage"><option value="">全部状态</option><option value="active">正常</option><option value="banned">临时封禁</option><option value="disabled">停用</option></select><DateRangeFilter mode="date-range" :from="userFrom" :to="userTo" :preset="userPreset" :presets="['today','7d','week','30d','month','all']" :disabled="userLoading" @apply="applyUserRange" /><button class="btn" :disabled="userLoading" @click="loadUsers"><RefreshCw class="ui-icon" aria-hidden="true"/>刷新</button><div class="right"><span class="muted">共 {{ userTotal || 0 }} 人</span></div></div><div class="table-wrap"><table class="users-table"><thead><tr><th><button class="table-sort" @click="changeUserSort('email')">用户</button></th><th>账号</th><th><button class="table-sort" @click="changeUserSort('available_points')">可用 / 冻结</button></th><th><button class="table-sort" @click="changeUserSort('generation_count')">任务 / 图片 / 视频</button></th><th><span>最近生成</span></th><th><button class="table-sort" @click="changeUserSort('status')">状态</button></th><th><button class="table-sort" @click="changeUserSort('created_at')">注册时间</button></th><th>操作</th></tr></thead><tbody><tr v-for="user in users" :key="user.id"><td :title="user.email || user.id"><strong>{{ displayAdminUser(user.nickname, user.email?.split('@')[0], user.id) }}</strong></td><td :title="user.email || user.id">{{ user.email || '邮箱未绑定' }}<small v-if="!user.email" class="meta"> · {{ user.id.slice(-8) }}</small></td><td><strong>{{ user.available_points }}</strong> / {{ user.frozen_points }} 点</td><td>{{ user.generation_count }} / {{ user.approved_image_count ?? '—' }} / {{user.approved_clip_count??0}}</td><td :title="user.last_generation_at ? formatDateTime(user.last_generation_at) : '—'">{{ user.last_generation_at ? formatDateTime(user.last_generation_at) : '—' }}</td><td><span class="status" :class="user.status === 'active' ? 'ok' : user.status === 'banned' ? 'fail' : 'wait'">{{ user.status === 'active' ? '正常' : user.status === 'banned' ? '临时封禁' : '停用' }}</span></td><td :title="formatDateTime(user.created_at)">{{ formatDateTime(user.created_at) }}</td><td><div class="user-row-actions"><button class="link" @click="openRecharge(user)">充值</button><button class="link" @click="openUser(user)">编辑</button><button class="link" @click="toggleBan(user)">{{ user.status === 'banned' ? '解封' : '封禁' }}</button><button class="link danger-text" @click="removeUser(user)">删除</button></div></td></tr><tr v-if="!users.length"><td colspan="7" class="empty">{{ userLoading ? '加载中…' : '暂无匹配用户。' }}</td></tr></tbody></table></div><footer class="list-footer"><span>第 {{ userPage }} / {{ Math.max(1, Math.ceil(userTotal / userPageSize)) }} 页</span><label>每页 <select v-model.number="userPageSize" class="select" @change="resetUserPage"><option :value="20">20</option><option :value="50">50</option><option :value="100">100</option></select></label><button class="btn" :disabled="userPage <= 1 || userLoading" @click="userPage--; loadUsers()">上一页</button><button class="btn" :disabled="userPage >= Math.max(1, Math.ceil(userTotal / userPageSize)) || userLoading" @click="userPage++; loadUsers()">下一页</button></footer></section></template><section v-else class="panel staff-users-panel"><div class="staff-panel-head"><div><strong>管理工号</strong><p class="meta">后台登录账号。编辑姓名、邮箱和状态；角色权限仍在“工号与权限”中维护。</p></div><div class="actions"><button class="btn primary" @click="openAccess()"><Plus class="ui-icon" aria-hidden="true"/>新增工号</button></div></div><div class="table-wrap"><table><thead><tr><th>工号</th><th>姓名</th><th>邮箱</th><th>角色</th><th>最后登录</th><th>状态</th><th>操作</th></tr></thead><tbody><tr v-for="u in accessUsers" :key="u.id"><td class="mono">{{u.employee_no}}<span v-if="u.bootstrap" class="meta staff-bootstrap-label">引导账号</span></td><td>{{u.display_name}}</td><td>{{u.email || '—'}}</td><td>{{u.role_names || '未分配'}}</td><td>{{u.last_login_at || '—'}}</td><td><span class="status" :class="u.status==='active'?'ok':u.status==='bootstrap'?'info':'wait'">{{u.status==='active'?'正常':u.status==='bootstrap'?'未入库':'停用'}}</span></td><td><button class="link" @click="openAccess(u)">{{u.bootstrap ? '转为数据库工号' : '编辑'}}</button><button v-if="!u.bootstrap" class="link" @click="resetAccess(u)">重置密码</button></td></tr><tr v-if="!accessUsers.length"><td colspan="7" class="empty">暂无工号数据。</td></tr></tbody></table></div></section></template>
        <template v-else-if="page === 'plans'"><div class="page-head"><div><h1>套餐管理</h1><p>已发布版本不可修改价格与点数，变更需创建新版本。</p></div><div class="actions"><button class="btn" @click="loadPlans"><RefreshCw class="ui-icon" aria-hidden="true"/>刷新</button><button class="btn primary" @click="openPlanCreate"><Plus class="ui-icon" aria-hidden="true"/>新建套餐版本</button></div></div><section class="kpis plan-kpis"><article v-for="plan in plans.slice(0,3)" :key="plan.version_id" class="kpi"><div class="kpi-top"><span>{{ plan.name }}</span><span class="status" :class="plan.status === 'published' ? 'ok' : 'wait'">{{ plan.status === 'published' ? '上架' : '下架' }}</span></div><div class="kpi-value">{{ plan.grant_points }} 点</div><div class="trend">版本 V{{ plan.version }} · 截止 2099-12-31</div></article></section><section class="panel"><div class="panel-head"><strong>版本记录</strong></div><div class="table-wrap"><table><thead><tr><th>套餐编码</th><th>版本</th><th>标价</th><th>发放点数</th><th>状态</th><th>发布时间</th><th>操作</th></tr></thead><tbody><tr v-for="plan in plans" :key="plan.version_id"><td class="mono">{{ plan.code || plan.name }}</td><td>V{{ plan.version }}</td><td>¥{{ (plan.price_cents/100).toFixed(2) }}</td><td>{{ plan.grant_points }}</td><td><span class="status" :class="plan.status === 'published' ? 'ok' : 'wait'">{{ plan.status === 'published' ? '已发布' : plan.status === 'off_shelf' ? '已下架' : '草稿' }}</span></td><td>2099-12-31 23:59:59</td><td><button class="link" @click="editPlan(plan)">编辑</button><button class="link" @click="editPlan(plan)">{{ plan.status === 'published' ? '下架' : '上架' }}</button><button class="link" @click="openPlanCreate">复制新版本</button></td></tr><tr v-if="!plans.length"><td colspan="7" class="empty">暂无套餐数据。</td></tr></tbody></table></div></section></template>
        <template v-else-if="page === 'codes'"><div class="page-head"><div><h1>兑换码库存</h1><p>兑换码按套餐版本管理；外部领码与用户核销是两个独立步骤。</p></div><div class="actions"><button class="btn" @click="openManualOrder"><Plus class="ui-icon" aria-hidden="true"/>登记人工订单</button><button class="btn primary" @click="scrollToCodeGenerator"><Plus class="ui-icon" aria-hidden="true"/>生成兑换码</button></div></div><div class="notice"><strong>Q13 暂缓：</strong>链动小铺开放接口尚未联调。当前仅展示内部“未销售 → 已分配 → 待核销 → 已核销”状态。</div><section class="kpis"><article class="kpi"><div class="kpi-top"><span>未销售</span><span class="kpi-icon green">◇</span></div><div class="kpi-value">{{ codeBatches.reduce((n,b) => n + Number(b.available_count || 0), 0) }}</div><div class="trend">可供并发原子领取</div></article><article class="kpi"><div class="kpi-top"><span>已分配</span><span class="kpi-icon amber">◷</span></div><div class="kpi-value">{{ codeBatches.reduce((n,b) => n + Number(b.allocated_count || 0), 0) }}</div><div class="trend">等待售出确认或超时释放</div></article><article class="kpi"><div class="kpi-top"><span>待核销</span><span class="kpi-icon blue">⌁</span></div><div class="kpi-value">—</div><div class="trend">已交付外部订单</div></article><article class="kpi"><div class="kpi-top"><span>今日核销</span><span class="kpi-icon green">✓</span></div><div class="kpi-value">{{ codeBatches.reduce((n,b) => n + Number(b.redeemed_count || 0), 0) }}</div><div class="trend">重复核销由接口幂等保证</div></article></section><section id="code-generator" class="panel"><div class="panel-head"><strong>生成兑换码</strong><span class="meta">生成后仅本次显示明文</span></div><form class="grid-2" style="padding:16px" @submit.prevent="generateCodes"><label class="field">绑定套餐版本<select v-model="codeForm.planVersionId" class="select" required><option v-for="plan in plans.filter(p => p.status === 'published')" :key="plan.version_id" :value="plan.version_id">{{ plan.name }} · V{{ plan.version }} · {{ plan.grant_points }} 点</option></select></label><label class="field">生成数量<input v-model.number="codeForm.quantity" class="input" type="number" min="1" max="100000" required></label><label class="field">批次备注<input v-model="codeForm.remark" class="input"></label><div class="actions"><button class="btn primary" type="submit">生成兑换码</button></div></form><div v-if="codeResult" class="notice section-gap">批次 {{ codeResult.batchNo }} 已生成 {{ codeResult.codes.length }} 个兑换码。明文仅在当前页面显示，请立即导出保存。<textarea class="input" style="height:140px;margin-top:10px" readonly :value="codeResult.codes.join('\n')"></textarea></div></section><section class="panel section-gap"><div class="panel-head"><strong>批次库存</strong><button class="btn" @click="loadCodeBatches"><RefreshCw class="ui-icon" aria-hidden="true"/>刷新</button></div><div class="toolbar"><div class="search"><Search class="ui-icon" aria-hidden="true"/><input class="input" placeholder="掩码 / 批次 / 外部订单号"></div><select class="select"><option>全部套餐</option><option>10 元基础包</option><option>20 元进阶包</option><option>50 元畅享包</option></select><select class="select"><option>全部状态</option><option>未销售</option><option>已分配</option><option>已核销</option></select></div><div class="table-wrap"><table><thead><tr><th>兑换码</th><th>套餐</th><th>批次</th><th>状态</th><th>外部订单</th><th>分配时间</th><th>核销用户</th><th>操作</th></tr></thead><tbody><tr v-for="batch in codeBatches" :key="batch.batch_id"><td class="mono">{{ batch.batch_no }}</td><td>{{ batch.plan_name }} · {{ batch.grant_points }} 点</td><td class="mono">{{ batch.batch_no }}</td><td><span class="status info">批次汇总</span></td><td>未销售 {{ batch.available_count }}</td><td>{{ batch.created_at }}</td><td>已核销 {{ batch.redeemed_count }}</td><td><button class="link" @click="viewCodeBatch(batch)">查看</button></td></tr><tr v-if="!codeBatches.length"><td colspan="7" class="empty">暂无兑换码库存数据。</td></tr></tbody></table></div></section><div v-if="codeDetailsBatch" class="notice section-gap"><strong>批次 {{ codeDetailsBatch }} 明细</strong><button class="btn" style="float:right" @click="codeDetailsBatch=''">关闭</button><div class="table-wrap section-gap"><table><thead><tr><th>兑换码</th><th>状态</th><th>外部订单</th><th>分配时间</th><th>核销用户</th></tr></thead><tbody><tr v-for="item in codeDetails" :key="item.id"><td class="mono">{{ item.code_mask }}</td><td>{{ item.status }}</td><td>{{ item.external_order_no || '—' }}</td><td>{{ item.allocated_at || '—' }}</td><td>{{ item.redeemed_email || item.redeemed_user_id || '—' }}</td></tr></tbody></table></div></div></template>
        <template v-else-if="page === 'dashboard'">
          <div class="page-head"><div><h1>经营与生成概览</h1><p>收入、实扣点数与通过审核图片按结算时间统计；队列为独立即时快照。</p></div><div class="actions"><DateRangeFilter mode="date-range" :from="dashboardDateRange.from" :to="dashboardDateRange.to" default-today :presets="['today','3d','7d','month']" :disabled="dashboardLoading" @apply="applyDashboardRange" /><button class="btn" :disabled="dashboardLoading" @click="loadDashboard"><RefreshCw class="ui-icon" aria-hidden="true"/>{{ dashboardLoading ? '刷新中' : '刷新' }}</button></div></div>
          <div class="notice"><strong>统计口径：</strong>收入只折算来自套餐订阅的成功实扣；图片和视频按审核通过并结算的张数、段数分别统计；后台充值/赠送点数不形成现金收入。数据截至 {{ dashboard?.computedAt ? formatDateTime(dashboard.computedAt) : '—' }}（北京时间）。</div>
          <section class="kpis">
            <article class="kpi"><div class="kpi-top"><span>套餐核销</span><span class="kpi-icon green">✓</span></div><div class="kpi-value">{{ dashboard?.summary.redemptions ?? '—' }}</div><div class="trend">{{ dashboard ? periodDelta('redemptions') : '按成功核销时间 · 统计周期内' }}</div></article>
            <button class="kpi dashboard-drill-kpi" type="button" :disabled="!dashboard" @click="openDashboardDetails('revenue')"><div class="kpi-top"><span>实际收入</span><span class="kpi-icon blue">¥</span></div><div class="kpi-value">{{ dashboard ? `¥${(Number(dashboard.summary.revenue_cents || 0) / 100).toFixed(2)}` : '—' }}</div><div class="trend">{{ dashboard ? periodDelta('revenue_cents') : '' }} · 实扣 {{ dashboard?.summary.charged_points ?? '—' }} 点 · 点击查看明细</div></button>
            <button class="kpi dashboard-drill-kpi" type="button" :disabled="!dashboard" @click="openDashboardDetails('all')"><div class="kpi-top"><span>已结算作品</span><span class="kpi-icon amber">▧</span></div><div class="kpi-value">{{ dashboard?.summary.success_images ?? '—' }} <small>张</small></div><div class="trend">视频 {{dashboard?.summary.success_clips??'—'}} 段 · {{dashboard?.summary.video_seconds??'—'}} 秒 · 查看明细</div></button>
            <article class="kpi"><div class="kpi-top"><span>当前排队任务</span><span class="kpi-icon red">≡</span></div><div class="kpi-value">{{ dashboard?.summary.queued_tasks ?? '—' }}</div><div class="trend">即时快照 · 处理中 {{ dashboard?.summary.running_tasks ?? '—' }} · 待审核 {{ dashboard?.summary.reviewing_tasks ?? '—' }} · 待核对 {{ dashboard?.summary.reconciliation_tasks ?? '—' }}</div></article>
          </section>
          <div class="layout-2 section-gap">
            <section class="panel"><div class="panel-head dashboard-chart-head"><strong>经营趋势</strong><div class="dashboard-metric-tabs" role="group" aria-label="趋势指标"><button v-for="option in dashboardMetricOptions" :key="option.id" class="btn" :class="{primary:dashboardMetric===option.id}" @click="dashboardMetric=option.id">{{ option.label }}</button></div></div><div class="chart dashboard-chart"><div v-for="item in dashboard?.dailyTrend || []" :key="item.trend_day" class="bar-wrap"><button class="bar dashboard-bar" :style="{ '--h': trendHeight(item) }" :aria-label="`${item.trend_day} ${formatTrendValue(trendValue(item))}`" :title="`${item.trend_day} · ${formatTrendValue(trendValue(item))}`" @click="openDashboardDetails(dashboardMetric,'',item.trend_day)"></button><span>{{ item.trend_day.slice(5) }}</span><small>{{ formatTrendValue(trendValue(item)) }}</small></div><div v-if="!dashboard?.dailyTrend.length" class="empty-inline">{{ dashboardLoading ? '正在读取趋势…' : '当前周期暂无结算数据。' }}</div></div></section>
            <section class="panel"><div class="panel-head"><strong>用户用量排名</strong><span class="meta">Top 10 · 按实扣点数</span></div><div class="table-wrap"><table><thead><tr><th>排名</th><th>用户</th><th>通过作品</th><th>消耗点数</th></tr></thead><tbody><tr v-for="(item,index) in dashboard?.userRanking || []" :key="item.user_id"><td>{{ index + 1 }}</td><td><button class="link" :title="item.email || item.user_id" @click="openDashboardDetails('charged_points',item.user_id)">{{ displayAdminUser(item.nickname, item.email, item.user_id) }}</button></td><td>{{ item.success_images }} 张 · {{item.success_clips??0}} 段</td><td>{{ Number(item.charged_points).toLocaleString() }}</td></tr><tr v-if="!dashboard?.userRanking?.length"><td colspan="4" class="empty">{{ dashboardLoading ? '正在读取排名…' : '当前周期暂无统计数据。' }}</td></tr></tbody></table></div></section>
          </div>
        </template>
        <template v-else-if="page === 'inspirations'"><div class="page-head"><div><h1>灵感管理</h1><p>管理用户端首页可见的精选灵感。</p></div></div><section class="panel inspiration-panel"><div class="toolbar inspiration-toolbar"><input v-model="inspirationQuery" class="input" placeholder="搜索标题或作者" aria-label="搜索标题或作者"></div><div v-if="inspirationLoadError" class="notice inspiration-load-error" role="alert">灵感列表加载失败。<button class="link" :disabled="inspirationLoading" @click="loadInspirations">重试</button></div><div v-if="can('generation.write')" class="inspiration-batch-bar"><label class="inspiration-select-all"><input ref="inspirationSelectAllElement" type="checkbox" :checked="allVisibleInspirationsSelected" :disabled="inspirationLoading || inspirationBatchSaving || !filteredInspirations.length || filteredInspirations.length > MAX_INSPIRATION_BATCH" :aria-checked="someVisibleInspirationsSelected ? 'mixed' : allVisibleInspirationsSelected" @change="setAllVisibleInspirationsSelected">全选当前筛选</label><span class="inspiration-selection-count" aria-live="polite">已选 {{ selectedInspirationIds.length }} 项<span v-if="filteredInspirations.length > MAX_INSPIRATION_BATCH" class="meta"> · 当前筛选超过 {{ MAX_INSPIRATION_BATCH }} 条，请缩小范围</span></span><template v-if="selectedInspirationIds.length"><button class="btn" :disabled="inspirationBatchSaving || !selectedInspirationIds.some(id => inspirations.find(item => item.id === id)?.publish_status !== 'published')" @click="updateSelectedInspirations('published')">批量上架</button><button class="btn" :disabled="inspirationBatchSaving || !selectedInspirationIds.some(id => inspirations.find(item => item.id === id)?.publish_status !== 'off_shelf')" @click="updateSelectedInspirations('off_shelf')">批量下架</button><button class="link inspiration-clear-selection" :disabled="inspirationBatchSaving" @click="selectedInspirationIds = []">清除选择</button></template></div><div v-else class="inspiration-readonly" role="status">当前工号仅有查看权限，不能修改灵感。</div><div class="table-wrap"><table class="inspiration-table"><thead><tr><th v-if="can('generation.write')" class="inspiration-check-cell"><span class="visually-hidden">选择</span></th><th>作品 / 公开提示词</th><th>画面参数</th><th>作者</th><th>状态</th><th>操作</th></tr></thead><tbody><tr v-for="item in filteredInspirations" :key="item.id"><td v-if="can('generation.write')" class="inspiration-check-cell"><input type="checkbox" :checked="selectedInspirationIds.includes(item.id)" :disabled="inspirationLoading || inspirationBatchSaving || (!selectedInspirationIds.includes(item.id) && selectedInspirationIds.length >= MAX_INSPIRATION_BATCH)" :aria-label="`选择灵感 ${item.title || '未命名'}`" @change="setInspirationSelected(item.id, ($event.target as HTMLInputElement).checked)"></td><td><div class="inspiration-cell"><img :src="item.asset_id && reviewImageUrl(item.asset_id) ? reviewImageUrl(item.asset_id) : item.image_url" :alt="item.media_type==='video'?'视频封面':'灵感图片'" @load="item.media_type!=='video' && rememberPixels(item.asset_id, $event)"><div class="inspiration-copy"><strong v-if="item.title">{{ item.title }}</strong><details v-if="item.public_prompt" class="inspiration-prompt"><summary>查看公开提示词</summary><p>{{ item.public_prompt }}</p></details><span v-else class="meta">暂无公开提示词</span></div></div></td><td><div class="inspiration-specs">
  <TaskSpecs :row="item" detailed public-artwork />
  <span class="image-file-meta">{{item.media_type==='video'?'视频':'成图'}} {{ fileSummary(item, previewPixels[item.asset_id]) }}</span>
</div></td><td>{{ item.author || '平台精选' }}</td><td><span class="status" :class="item.publish_status === 'published' ? 'ok' : 'wait'">{{ item.publish_status === 'published' ? '已上架' : '已下架' }}</span></td><td><button class="link" @click="toggleInspiration(item)">{{ item.publish_status === 'published' ? '下架' : '上架' }}</button><button class="link danger-text" @click="deleteInspiration(item)">删除</button></td></tr><tr v-if="!filteredInspirations.length"><td :colspan="can('generation.write') ? 6 : 5" class="empty">{{ inspirationLoading ? '正在加载灵感…' : inspirationLoadError ? '列表暂不可用，请重试。' : inspirations.length ? '当前筛选没有灵感数据。' : '暂无灵感数据。' }}</td></tr></tbody></table></div></section></template>
        <template v-else-if="page === 'risk'"><div class="page-head"><div><h1>风控审核</h1><p>审核队列、审核策略和额度结算状态。</p></div><div class="actions"><button class="btn" :disabled="riskLoading || reviewPolicySaving" @click="loadRiskOverview"><RefreshCw class="ui-icon" aria-hidden="true"/>刷新</button><button class="btn primary" @click="page = 'content'">进入审核队列</button></div></div><section class="kpis"><article class="kpi"><span>待审核任务</span><strong>{{ riskSummary?.reviewingTasks ?? '—' }}</strong><small>生成状态为 reviewing</small></article><article class="kpi"><span>待审核作品</span><strong>{{ riskSummary?.pendingAssets ?? '—' }}</strong><small>待人工给出结论</small></article><article class="kpi"><span>待核对任务</span><strong>{{ riskSummary?.reconciliationTasks ?? '—' }}</strong><small>需核对结果与账务</small></article><article class="kpi"><span>近 24 小时审核</span><strong>{{ riskSummary?.recentReviewTasks24h ?? '—' }}</strong><small>最早 {{ riskSummary?.oldestReviewAt ? formatDateTime(riskSummary.oldestReviewAt) : '—' }}</small></article></section><section class="panel section-gap"><div class="panel-head"><div><strong>人工审核 · 图片和视频共用</strong><p class="meta">开启后，作品需人工审核通过才结算。关闭后，保存并校验成功的图片和视频自动通过并结算，包括重试转存的原单。已有待审核作品仍需人工处理。</p></div><label class="switch-label"><input type="checkbox" :checked="reviewRequired === true" aria-label="图片和视频人工审核" :disabled="!can('generation.write') || riskLoading || reviewPolicySaving || reviewRequired === null" @change="changeReviewPolicy"><span>{{ reviewPolicySaving ? '保存中…' : riskLoading ? '加载中…' : reviewRequired === true ? '已开启' : reviewRequired === false ? '已关闭' : '加载失败，请刷新' }}</span></label></div><div class="notice">通过：按审核通过的作品结算；拒绝：释放对应预占额度；待核对：保留任务供运营复核。</div></section></template>
        <template v-else-if="page === 'announcements'"><div class="page-head"><div><h1>系统公告</h1><p>创建、发布和归档平台公告，控制生效时间与展示级别。</p></div><div class="actions"><button class="btn" @click="loadAnnouncements"><RefreshCw class="ui-icon" aria-hidden="true"/>刷新</button><button v-if="can('announcements.write')" class="btn primary" @click="openAnnouncement()"><Plus class="ui-icon" aria-hidden="true"/>新建公告</button></div></div><section class="panel"><div class="table-wrap"><table><thead><tr><th>标题</th><th>级别</th><th>状态</th><th>生效时间</th><th>失效时间</th><th>更新人</th><th>操作</th></tr></thead><tbody><tr v-for="item in announcements" :key="item.id"><td><strong>{{ item.title }}</strong><br><span class="muted announcement-preview">{{ item.content }}</span></td><td><span class="status" :class="item.level === 'critical' ? 'fail' : item.level === 'warning' ? 'wait' : 'info'">{{ announcementLevelLabel(item.level) }}</span></td><td><span class="status" :class="item.status === 'published' ? 'ok' : item.status === 'archived' ? 'info' : 'wait'">{{ announcementStatusLabel(item.status) }}</span></td><td>{{ formatDateTime(item.starts_at) }}</td><td>{{ item.ends_at ? formatDateTime(item.ends_at) : '长期有效' }}</td><td>{{ item.created_by }}</td><td><template v-if="can('announcements.write')"><button v-if="item.status !== 'archived'" class="link" @click="openAnnouncement(item)">编辑</button><button v-if="item.status === 'draft'" class="link" @click="publishAnnouncement(item)">发布</button><button v-if="item.status === 'published'" class="link" @click="archiveAnnouncement(item)">归档</button></template><span v-else class="muted">只读</span></td></tr><tr v-if="!announcements.length"><td colspan="7" class="empty">暂无公告，点击“新建公告”创建草稿。</td></tr></tbody></table></div></section></template>
        <template v-else-if="page === 'audits'"><div class="page-head audit-page-head"><div><h1>操作日志</h1><p>查看管理端写操作记录，便于追踪配置和运营变更。</p></div></div><section class="audit-workspace"><div class="audit-toolbar"><label class="audit-search"><Search class="ui-icon" aria-hidden="true"/><input v-model="auditSearch" class="input" placeholder="搜索工号或请求路径" @input="auditPage = 1"></label><select v-model="auditMethod" class="select audit-select" aria-label="请求方法" @change="auditPage = 1"><option value="">全部方法</option><option>GET</option><option>POST</option><option>PUT</option><option>PATCH</option><option>DELETE</option></select><select v-model="auditStatus" class="select audit-select" aria-label="结果状态" @change="auditPage = 1"><option value="">全部结果</option><option value="success">成功</option><option value="failed">失败</option></select><button class="btn" type="button" @click="resetAuditFilters">重置</button><button class="btn audit-refresh" :disabled="auditLoading" type="button" @click="loadAudits"><RefreshCw class="ui-icon" aria-hidden="true"/>刷新</button></div><div v-if="auditError" class="notice" role="alert">{{ auditError }}</div><div class="audit-date-filters"><DateRangeFilter mode="date-range" :from="auditFrom" :to="auditTo" default-today @apply="applyAuditRange" /><small>筛选及分页仅针对接口最近返回的记录。</small></div><div class="audit-panel-head"><strong>审计记录</strong><span>最近加载 {{ audits.length }} 条 · 匹配 {{ filteredAudits.length }} 条</span></div><div class="table-wrap audit-table-wrap"><table class="audit-table"><thead><tr><th>时间</th><th>工号</th><th>方法</th><th>请求路径</th><th>结果</th></tr></thead><tbody><tr v-for="a in pagedAudits" :key="a.id"><td class="audit-time">{{auditTime(a.created_at)}}</td><td class="mono">{{a.employee_no}}</td><td><span class="audit-method">{{a.http_method}}</span></td><td class="mono audit-path" :title="a.path">{{a.path}}</td><td><span class="status" :class="auditStatusClass(a.status)">{{ auditStatusLabel(a.status) }} {{a.status}}</span></td></tr><tr v-if="!pagedAudits.length"><td colspan="5" class="empty">{{ auditLoading ? '加载中…' : auditError ? '加载失败，请点击刷新重试。' : '没有匹配的操作记录。' }}</td></tr></tbody></table></div><div class="audit-pagination"><span>显示 {{ filteredAudits.length ? (auditPage - 1) * auditPageSize + 1 : 0 }} 至 {{ Math.min(auditPage * auditPageSize, filteredAudits.length) }}，共 {{ filteredAudits.length }} 条结果</span><label>每页 <select v-model.number="auditPageSize" class="select" aria-label="日志每页数量"><option :value="10">10</option><option :value="20">20</option><option :value="50">50</option></select></label><button class="icon-btn" :disabled="auditPage <= 1" aria-label="上一页" @click="auditPage--">‹</button><strong>{{ auditPage }} / {{ auditTotalPages }}</strong><button class="icon-btn" :disabled="auditPage >= auditTotalPages" aria-label="下一页" @click="auditPage++">›</button></div></section></template>
        <template v-else-if="page === 'access'"><div class="page-head"><div><h1>工号与权限</h1><p>维护管理工号、角色和最小权限范围，所有写操作记录审计。</p></div><div class="actions"><button class="btn" @click="loadAccessUsers"><RefreshCw class="ui-icon" aria-hidden="true"/>刷新</button><button class="btn primary" @click="openAccess()"><Plus class="ui-icon" aria-hidden="true"/>新增工号</button></div></div><section class="panel"><div class="panel-head"><strong>管理工号</strong><span class="meta">RBAC · 审计开启</span></div><div class="table-wrap"><table><thead><tr><th>工号</th><th>姓名</th><th>邮箱</th><th>角色</th><th>最后登录</th><th>状态</th><th>操作</th></tr></thead><tbody><tr v-for="u in accessUsers" :key="u.id"><td class="mono">{{u.employee_no}}</td><td>{{u.display_name}}</td><td>{{u.email || '—'}}</td><td>{{u.role_names || '未分配'}}</td><td>{{u.last_login_at || '—'}}</td><td><span class="status" :class="u.status==='active'?'ok':'wait'">{{u.status==='active'?'正常':'停用'}}</span></td><td><button class="link" @click="openAccess(u)">编辑</button><button class="link" @click="resetAccess(u)">重置</button></td></tr><tr v-if="!accessUsers.length"><td colspan="7" class="empty">暂无工号数据。</td></tr></tbody></table></div></section></template><template v-else-if="page !== 'operations' && page !== 'content'"><div class="page-head"><div><h1>{{ pageNames[page] }}</h1><p>页面结构按管理端 Demo 保留。</p></div></div><section class="panel empty-module"><strong>该模块尚未接入真实业务接口</strong><span>当前阶段不使用静态数据冒充业务结果。</span></section></template>
        <template v-if="page === 'operations'">
          <div v-show="operationsTab === 'monitor'" id="operations-monitor" role="tabpanel" aria-labelledby="operations-tab-monitor" class="operations-area">
            <OperationsMonitorPanel :api="api" :active="operationsTab === 'monitor'" :suspended="!!alertActionId || storageProbeLoading" @refreshed="refreshRuntimeHealth" />
            <section class="panel section-gap runtime-health-panel"><div class="panel-head"><div><strong>任务与依赖运行状态</strong><p class="meta">只读监控队列、租约、事件投递和基础依赖，不会触发任务重试或修改数据。</p></div><div class="runtime-head-actions"><button v-if="runtimeHealth?.storage" class="btn" type="button" :disabled="storageProbeLoading" @click="probeStorage">{{ storageProbeLoading ? '探测中…' : '只读探测对象存储' }}</button><span v-if="runtimeHealth" class="status" :class="runtimeHealth.dataStatus==='unavailable'?'info':runtimeHealth.status==='healthy'?'ok':runtimeHealth.status==='warning'?'wait':'fail'">{{ runtimeHealth.dataStatus==='unavailable'?'未采集':runtimeHealth.status==='healthy'?'正常':runtimeHealth.status==='warning'?'需关注':'异常' }}</span></div></div><template v-if="runtimeHealth"><div class="kpis runtime-kpis"><article class="kpi"><span>排队中</span><strong>{{ runtimeHealth.queue.queued ?? '—' }}</strong><small v-if="runtimeHealth.queue.oldestQueuedAt">最早 {{ formatDateTime(runtimeHealth.queue.oldestQueuedAt) }}</small></article><article class="kpi"><span>处理中</span><strong>{{ runtimeHealth.queue.running ?? '—' }}</strong><small v-if="runtimeHealth.queue.staleRunning" class="runtime-alert">长期未更新 {{ runtimeHealth.queue.staleRunning }}</small></article><article class="kpi"><span>未发布 Outbox</span><strong>{{ runtimeHealth.outbox.unpublished ?? '—' }}</strong><small v-if="runtimeHealth.outbox.failed" class="runtime-alert">失败 {{ runtimeHealth.outbox.failed }}</small></article><article class="kpi"><span>未完成 Inbox</span><strong>{{ runtimeHealth.inbox.pending ?? '—' }}</strong><small v-if="runtimeHealth.inbox.failed" class="runtime-alert">失败 {{ runtimeHealth.inbox.failed }}</small></article></div><div class="runtime-health-grid"><div><strong>近 24 小时失败</strong><span>{{ runtimeHealth.recentFailures24h ?? '—' }} 笔</span><span v-for="row in runtimeHealth.failuresByNode24h" :key="row.node_role">{{ row.node_role }} {{ row.failures }}</span></div><div><strong>依赖与模型节点</strong><span v-for="dep in runtimeHealth.dependencies" :key="dep.name" :class="dep.status==='healthy'?'runtime-ok':'runtime-alert'">{{ dep.name }}：{{ dep.status==='healthy'?'正常':dep.message || dep.status }}</span><span v-if="runtimeHealth.storage" class="runtime-storage-detail" :class="runtimeHealth.storage.status==='healthy'?'runtime-ok':runtimeHealth.storage.status==='critical'?'runtime-alert':''">对象存储：{{ runtimeHealth.storage.status==='healthy'?'正常':runtimeHealth.storage.status==='unknown'?'待探测':runtimeHealth.storage.message || runtimeHealth.storage.status }}<small v-if="runtimeHealth.storage.backend==='local'">（{{ runtimeHealth.storage.rootReadable && runtimeHealth.storage.rootWritable ? '目录可读写' : '目录不可用' }}）</small><small v-else-if="runtimeHealth.storage.endpointHost">（{{ runtimeHealth.storage.endpointHost }}）</small></span><span v-for="endpoint in runtimeHealth.endpoints" :key="`${endpoint.model_code}-${endpoint.role}`" :class="endpoint.health_status==='healthy'?'runtime-ok': 'runtime-alert'">{{ endpoint.model_code }} / {{ endpoint.role }}：{{ endpoint.health_status || 'unknown' }}</span></div></div></template><div v-else class="empty">加载中…</div></section>
            <section class="panel section-gap operations-alerts"><div class="panel-head"><div><strong>运营告警</strong><p class="meta">刷新运行态时自动收敛告警；确认或关闭只影响告警记录，不会修改任务和账务。</p></div><span v-if="operationsAlerts" class="meta">{{ operationsAlerts.activeCount }} 条当前告警</span></div><div v-if="operationsAlerts?.error" class="notice danger-notice">{{ operationsAlerts.error }}</div><div v-if="operationsAlerts && !operationsAlerts.alerts.length" class="empty">当前没有未处理告警。</div><div v-else-if="operationsAlerts" class="alert-list"><article v-for="alert in operationsAlerts.alerts" :key="alert.id" class="operation-alert" :class="`alert-${alert.severity}`"><div class="operation-alert-main"><div class="operation-alert-title"><span class="status" :class="alert.severity==='critical'?'fail':alert.severity==='warning'?'wait':'ok'">{{ alertSeverityLabel(alert.severity) }}</span><strong>{{ alert.title }}</strong><span class="meta">{{ alertStatusLabel(alert.status) }}</span></div><p>{{ alert.detail }}</p><small class="meta">最近 {{ formatDateTime(alert.last_seen_at) }} · 已出现 {{ alert.occurrence_count }} 次</small></div><div class="operation-alert-actions"><button v-if="alert.status==='open'" class="btn" :disabled="alertActionId===alert.id" @click="handleAlertAction(alert,'acknowledge')">确认</button><button v-if="alert.status!=='resolved'" class="btn" :disabled="alertActionId===alert.id" @click="handleAlertAction(alert,'resolve')">关闭</button></div></article></div></section>
          </div>
          <div v-show="operationsTab === 'finance'" id="operations-finance" role="tabpanel" aria-labelledby="operations-tab-finance" class="operations-area">
            <section class="panel section-gap"><div class="panel-head"><strong>点数平衡稽核</strong><span class="meta">只读核对，不修改历史流水</span></div><div class="kpis"><article class="kpi"><span>昨日结余</span><strong>{{ reconciliation?.yesterdayEndingPoints ?? '—' }}</strong></article><article class="kpi"><span>今日充值</span><strong>{{ reconciliation?.todayRechargePoints ?? '—' }}</strong></article><article class="kpi"><span>今日生图实扣</span><strong>{{ reconciliation?.todayChargedPoints ?? '—' }}</strong></article><article class="kpi"><span>今日退款完成</span><strong>{{ reconciliation?.todayRefundedPoints ?? '—' }}</strong></article><article class="kpi"><span>退款保留中</span><strong>{{ reconciliation?.outstandingRefundHeldPoints ?? '—' }}</strong></article><article class="kpi"><span>差额</span><strong>{{ reconciliation?.difference ?? '—' }}</strong></article></div><div class="notice">{{ reconciliation ? (reconciliation.balanced ? '账务平衡。' : '发现差异，请在下方按日期、用户或任务核对。') : '加载中…' }}</div></section>
            <section class="panel section-gap reconciliation-details"><div class="panel-head"><div><strong>对账明细</strong><p class="meta">按业务发生日展示充值、额度发放、预占、扣点、释放、退款和调整流水。</p></div></div><div class="toolbar reconciliation-toolbar"><DateRangeFilter mode="single-date" :from="reconciliationDate" :to="reconciliationDate" default-today :presets="['today','yesterday']" :disabled="reconciliationLoading" @apply="reconciliationDate = $event.from" /><label class="field">用户 ID<input v-model="reconciliationUserId" class="input" placeholder="可选"></label><label class="field">任务 ID<input v-model="reconciliationTaskId" class="input" placeholder="可选"></label><button class="btn primary" :disabled="reconciliationLoading" @click="loadOperations">查询</button></div><div v-if="reconciliationLoading" class="empty">加载中…</div><template v-else-if="reconciliationDetails"><div v-if="reconciliationDetails.unreconciledMovements.length" class="notice danger-notice">发现 {{ reconciliationDetails.unreconciledMovements.length }} 笔未对账流水，请优先核实下方红色记录。</div><div v-else class="notice success-notice">当前筛选范围内没有未对账流水。</div><div class="detail-section"><div class="detail-section-head"><strong>未对账流水</strong><span>{{ reconciliationDetails.unreconciledMovements.length }} 笔</span></div><div class="table-wrap"><table class="ledger-table"><thead><tr><th>时间</th><th>用户</th><th>任务</th><th>类型</th><th>点数</th><th>幂等键</th><th>原因</th></tr></thead><tbody><tr v-for="row in reconciliationDetails.unreconciledMovements" :key="`unreconciled-${row.id}`" class="ledger-alert"><td>{{ formatDateTime(formatLedgerValue(row.created_at)) }}</td><td>{{ formatLedgerValue(row.email || row.nickname || row.user_id) }}</td><td class="mono">{{ formatLedgerValue(row.task_id) }}</td><td>{{ ledgerType(row.type) }}</td><td>{{ formatLedgerValue(row.points) }}</td><td class="mono">{{ formatLedgerValue(row.idempotency_key) }}</td><td>{{ formatLedgerValue(row.unreconciled_reason) }}</td></tr><tr v-if="!reconciliationDetails.unreconciledMovements.length"><td colspan="7" class="empty">暂无未对账流水。</td></tr></tbody></table></div></div><div class="detail-section"><div class="detail-section-head"><strong>流水明细</strong><span>{{ reconciliationDetails.transactions.length }} 笔</span></div><div class="table-wrap"><table class="ledger-table"><thead><tr><th>时间</th><th>用户</th><th>任务</th><th>类型</th><th>点数</th><th>状态</th><th>备注</th></tr></thead><tbody><tr v-for="row in reconciliationDetails.transactions" :key="`tx-${row.id}`" :class="reconciliationRowClass(row)"><td>{{ formatDateTime(formatLedgerValue(row.created_at)) }}</td><td>{{ formatLedgerValue(row.email || row.nickname || row.user_id) }}</td><td class="mono">{{ formatLedgerValue(row.task_id) }}</td><td>{{ ledgerType(row.type) }}</td><td>{{ formatLedgerValue(row.points) }}</td><td><span class="status" :class="row.reconciled === false ? 'fail' : 'ok'">{{ row.reconciled === false ? '未对账' : '已对账' }}</span></td><td>{{ formatLedgerValue(row.note) }}</td></tr><tr v-if="!reconciliationDetails.transactions.length"><td colspan="7" class="empty">当前日期没有流水。</td></tr></tbody></table></div></div><div class="detail-section"><div class="detail-section-head"><strong>生成任务核对</strong><span>{{ reconciliationDetails.tasks.length }} 笔</span></div><div class="table-wrap"><table class="ledger-table"><thead><tr><th>时间</th><th>用户</th><th>任务</th><th>状态</th><th v-if="can('generation.read')">生成规格</th><th>请求数量</th><th>返回数量</th><th>预占 / 实扣 / 释放</th></tr></thead><tbody><tr v-for="row in reconciliationDetails.tasks" :key="`task-${row.task_id}`"><td>{{ formatDateTime(formatLedgerValue(row.created_at)) }}</td><td>{{ formatLedgerValue(row.email || row.nickname || row.user_id) }}</td><td class="mono">{{ formatLedgerValue(row.task_id) }}</td><td>{{ formatLedgerValue(row.status) }}</td><td v-if="can('generation.read')"><TaskSpecs :row="row" /></td><td>{{ row.image_count==null?'1 段':row.image_count+' 张' }}</td><td>{{ formatLedgerValue(row.actual_asset_count) }}</td><td>{{ formatLedgerValue(row.reserved_points) }} / {{ formatLedgerValue(row.charged_points) }} / {{ formatLedgerValue(row.released_points) }}</td></tr><tr v-if="!reconciliationDetails.tasks.length"><td :colspan="can('generation.read') ? 8 : 7" class="empty">当前日期没有生成任务。</td></tr></tbody></table></div></div><div class="detail-section"><div class="detail-section-head"><strong>用户余额差异</strong><span>{{ reconciliationDetails.balanceDifferences.length }} 位</span></div><div class="table-wrap"><table class="ledger-table"><thead><tr><th>用户</th><th>实际余额（含退款保留）</th><th>退款保留</th><th>预期余额</th><th>差异</th><th>状态</th></tr></thead><tbody><tr v-for="row in reconciliationDetails.balanceDifferences" :key="`balance-${row.user_id}`" :class="row.balanced === false ? 'ledger-alert' : ''"><td>{{ formatLedgerValue(row.email || row.nickname || row.user_id) }}</td><td>{{ formatLedgerValue(row.actual_points) }}</td><td>{{ formatLedgerValue(row.actual_refund_held_points) }}</td><td>{{ formatLedgerValue(row.expected_points) }}</td><td>{{ formatLedgerValue(row.difference) }}</td><td><span class="status" :class="row.balanced === false ? 'fail' : 'ok'">{{ row.balanced === false ? '有差异' : '平衡' }}</span></td></tr><tr v-if="!reconciliationDetails.balanceDifferences.length"><td colspan="6" class="empty">当前筛选范围没有可核对的用户。</td></tr></tbody></table></div></div></template></section>
          </div>
          <div v-if="operationsTab === 'delivery'" id="operations-delivery" role="tabpanel" aria-labelledby="operations-tab-delivery" class="operations-area">
            <PostgresBackupPanel :api="api" />
            <ReleasePreflightPanel :api="api" />
          </div>
        </template>
      </main>
    </div>
  </div>

  <dialog v-if="modal" ref="modelDialog" class="model-area model-pop md-legacy-dialog" aria-labelledby="model-title" @cancel.prevent="closeModal()">
    <header class="md-head">
      <div><h2 id="model-title">{{ editing ? '编辑 GPT 兼容配置' : '新增 GPT 兼容配置' }}</h2>
        <p>此入口使用系统资费。其他模型请从预设库配置。</p></div>
      <button type="button" class="md-close" aria-label="关闭配置" :disabled="legacySaving||legacyRefreshing" @click="closeModal()"><X aria-hidden="true"/></button>
    </header>
    <form class="md-action-form" @submit.prevent="legacyPreview ? saveModel() : reviewModelConfiguration()">
      <div class="md-scroll">
        <template v-if="!legacyPreview">
          <div class="md-callout">厂商、模型和主备节点一次保存。API Key 只写入；启用时仅检查配置，不发起渠道请求。</div>
          <div class="grid-2"><label class="field">模型显示名称<input v-model="form.displayName" class="input" required autofocus maxlength="128"></label>
            <label class="field">内部模型编码<input v-model="form.code" class="input" required maxlength="64"></label></div>
          <div class="grid-2"><label class="field">厂商<select v-model="form.providerCode" class="select"><option v-for="provider in PROVIDERS" :key="provider.code" :value="provider.code">{{ provider.name }}</option><option v-if="editing&&!PROVIDERS.some(p=>p.code===editing?.model.provider_code)" :value="editing.model.provider_code">{{editing.model.provider_name}}</option></select></label>
            <label class="field">厂商模型名称 / ID<input v-model="form.providerModelId" class="input" required maxlength="128" placeholder="gpt-image-2"></label></div>
          <label class="field">支持能力<select v-model="form.referenceImage" class="select"><option :value="true">文生图、单参考图</option><option :value="false">文生图</option></select></label>
          <NodeFields :reference="form.referenceImage" title="主节点配置" role="primary" v-model="form.primary" :required="keyRequired(form, 'primary', currentGroup)"/>
          <NodeFields :reference="form.referenceImage" title="备用节点配置" role="backup" v-model="form.backup" :required="keyRequired(form, 'backup', currentGroup)"/>
          <label v-if="editing?.model.model_status!=='active'" class="field inline"><input v-model="form.enabled" type="checkbox">保存并发布到用户目录</label>
        </template>
        <template v-else>
          <h3 id="legacy-preview-title" tabindex="-1">{{legacyPreview.enabled?'确认发布':'确认保存'}}</h3>
          <p><strong>{{legacyPreview.displayName}}</strong><template v-if="legacyVersion"> · 当前发布 V{{legacyVersion}}</template></p>
          <ul v-if="legacyChanges.length" class="md-differences"><li v-for="change in legacyChanges" :key="change">{{change}}</li></ul>
          <p v-else>模型和节点设置未改动。</p>
          <div class="md-callout">
            <template v-if="legacyPreview.enabled">发布后新任务使用此配置及系统图片资费。已受理任务继续按原发布版本和锁定点数处理。</template>
            <template v-else>本次只保存停用配置。用户暂不能选择，已发布历史版本保留。</template>
          </div>
        </template>
        <div v-if="legacyError" id="legacy-editor-error" tabindex="-1" class="md-alert" role="alert">{{legacyError}}</div>
      </div>
      <footer class="md-foot">
        <button v-if="!legacyPreview||legacyUnknown" class="btn" type="button" :disabled="legacySaving||legacyRefreshing" @click="closeModal()">关闭</button>
        <button v-else class="btn" type="button" :disabled="legacySaving||legacyRefreshing" @click="returnToModelFields">返回编辑</button>
        <button v-if="legacyConflict" class="btn primary" type="button" :disabled="legacyRefreshing" @click="refreshLegacyBaseline">{{legacyRefreshing?'读取中…':'读取最新配置'}}</button>
        <button v-else class="btn primary" type="submit" :disabled="legacySaving">{{legacySaving?'保存中…':legacyUnknown?'核对操作':!legacyPreview?'预览配置':legacyPreview.enabled?'保存并发布':'保存配置'}}</button>
      </footer>
    </form>
  </dialog>
  <div v-if="userModal" class="backdrop" @keydown.esc="closeUser">
    <section class="modal" role="dialog" aria-modal="true" aria-labelledby="user-title">
      <header class="modal-head"><h2 id="user-title">{{ userEditing ? '编辑用户' : '新增用户' }}</h2><button class="icon-btn" aria-label="关闭" :disabled="userSaving" @click="closeUser"><X class="ui-icon" aria-hidden="true"/></button></header>
      <form class="modal-body" @submit.prevent="saveUser">
        <div v-if="userEditing && userEditing.email === null" class="notice compact identity-notice">
          <strong>{{ displayAdminUser(userEditing.nickname, null, userEditing.id) }}</strong>
          <div>{{ userEditing.id }}</div>
          邮箱未绑定，仅可修改账号状态。用户可在个人资料中自行绑定邮箱和设置密码。
        </div>
        <div v-else class="grid-2"><label class="field">邮箱<input v-model="userForm.email" class="input" type="email" required></label><label class="field">初始密码{{ userEditing ? '（留空不修改）' : '' }}<input v-model="userForm.password" class="input" type="password" :required="!userEditing" minlength="8" autocomplete="new-password"></label></div>
        <label class="field">状态<select v-model="userForm.status" class="select"><option value="active">正常</option><option value="disabled">停用</option><option value="banned">封禁</option></select></label>
        <div class="notice compact">封禁截止时间统一为 2099-12-31 23:59:59。</div>
        <footer class="modal-foot"><button v-if="userEditing" class="btn" type="button" :disabled="userSaving" @click="openUserDetail(userEditing)">查看详情</button><button v-if="userEditing" class="btn" type="button" :disabled="userSaving" @click="openRecharge(userEditing)">充值点数</button><button class="btn" type="button" :disabled="userSaving" @click="closeUser">取消</button><button class="btn primary" :disabled="userSaving">{{ userSaving ? '保存中…' : '保存' }}</button></footer>
      </form>
    </section>
  </div>
  <div v-if="dashboardDetail" class="backdrop" @keydown.esc="dashboardDetail = false">
    <section class="modal dashboard-detail-modal" role="dialog" aria-modal="true" aria-labelledby="dashboard-detail-title">
      <header class="modal-head"><div><h2 id="dashboard-detail-title">经营明细</h2><small class="meta">按 charge.created_at 归属 · {{ dashboardDetails?.from || dashboardDates().from }} 至 {{ dashboardDetails?.to || dashboardDates().to }}（北京时间）</small></div><button class="icon-btn" aria-label="关闭经营明细" @click="dashboardDetail = false"><X class="ui-icon" aria-hidden="true"/></button></header>
      <div class="modal-body">
        <div v-if="dashboardDetailUser" class="notice compact">用户筛选：{{ displayAdminUser(dashboardDetails?.items[0]?.nickname, dashboardDetails?.items[0]?.email, dashboardDetailUser) }}</div>
        <div v-if="dashboardDetailsLoading" class="empty">正在读取明细…</div>
        <div v-else-if="dashboardDetailsError" class="notice danger-notice" role="alert">{{ dashboardDetailsError }} <button class="link" @click="loadDashboardDetails(dashboardDetails?.page || 1)">重试</button></div>
        <div v-else-if="dashboardDetails" class="dashboard-detail-table-wrap"><table><thead><tr><th>结算时间</th><th>用户</th><th>任务状态</th><th>通过作品</th><th>实扣点数</th><th>套餐折算收入</th><th>任务</th></tr></thead><tbody><tr v-for="row in dashboardDetails.items" :key="String(row.task_id)"><td>{{ formatDateTime(String(row.charge_at || '')) }}</td><td class="dashboard-detail-email" :title="String(row.email || row.user_id || '')">{{ displayAdminUser(row.nickname, row.email, row.user_id) }}</td><td>{{ row.status || '—' }}</td><td>{{ row.success_clips ? row.success_clips+' 段 · '+row.video_seconds+' 秒' : (row.success_images??0)+' 张' }}</td><td>{{ Number(row.charged_points || 0).toLocaleString() }}</td><td>¥{{ (Number(row.revenue_cents || 0) / 100).toFixed(2) }}</td><td><button v-if="can('generation.read')" class="link" @click="openDashboardTask(row.task_id)">查看任务</button><span v-else class="meta">无任务详情权限</span></td></tr><tr v-if="!dashboardDetails.items.length"><td colspan="7" class="empty">当前筛选范围没有匹配的结算记录。</td></tr></tbody></table></div>
        <footer v-if="dashboardDetails" class="dashboard-detail-pagination"><span>共 {{ dashboardDetails.total }} 项 · 第 {{ dashboardDetails.page }} 页</span><div><button class="btn" :disabled="dashboardDetails.page <= 1 || dashboardDetailsLoading" @click="loadDashboardDetails(dashboardDetails.page - 1)">上一页</button><button class="btn" :disabled="dashboardDetails.page * dashboardDetails.pageSize >= dashboardDetails.total || dashboardDetailsLoading" @click="loadDashboardDetails(dashboardDetails.page + 1)">下一页</button></div></footer>
      </div>
    </section>
  </div>
  <div v-if="userDetail" class="backdrop" @keydown.esc="userDetail = undefined">
    <section class="modal" role="dialog" aria-modal="true" aria-labelledby="user-detail-title">
      <header class="modal-head"><h2 id="user-detail-title">用户详情</h2><button class="icon-btn" aria-label="关闭" @click="userDetail = undefined"><X class="ui-icon" aria-hidden="true"/></button></header>
      <div class="modal-body">
        <div class="notice compact identity-notice"><strong>{{ userDetail.email || displayAdminUser(userDetail.nickname, null, userDetail.id) }}</strong><div v-if="!userDetail.email">{{ userDetail.id }} · 邮箱未绑定</div> · {{ userDetail.status }} · 可用 {{ userDetail.available_points }} 点 · 冻结 {{ userDetail.frozen_points }} 点</div>
        <div class="user-detail-overview"><span>注册时间 <strong>{{ formatDateTime(userDetail.created_at) }}</strong></span><span>最近生成 <strong>{{ userDetail.last_generation_at ? formatDateTime(userDetail.last_generation_at) : '—' }}</strong></span><span>累计任务 <strong>{{ userDetail.generation_count ?? '—' }}</strong></span><span>审核通过图片 <strong>{{ userDetail.approved_image_count ?? '—' }}</strong></span><span>通过视频 <strong>{{userDetail.approved_clip_count??0}} 段 · {{userDetail.video_seconds??0}} 秒</strong></span></div>
        <div class="detail-tabs"><button class="btn" :class="{ primary: userDetailTab === 'ledger' }" :disabled="userDetailLoading" @click="changeUserDetailTab('ledger')">点数流水</button><button class="btn" :class="{ primary: userDetailTab === 'tasks' }" :disabled="userDetailLoading" @click="changeUserDetailTab('tasks')">生成任务</button></div>
        <div v-if="userDetailLoading" class="empty">加载中…</div>
        <div v-else class="table-wrap"><table><thead><tr><th>时间</th><th>{{ userDetailTab === 'ledger' ? '类型' : '状态' }}</th><th v-if="userDetailTab === 'tasks' && can('generation.read')">生成规格</th><th>{{ userDetailTab === 'ledger' ? '点数' : '通过作品' }}</th><th>{{ userDetailTab === 'ledger' ? '备注' : '预占 / 实扣' }}</th></tr></thead><tbody><tr v-for="row in userDetailRows" :key="String(row.id)"><td>{{ formatDateTime(String(row.created_at || row.updated_at || '')) }}</td><td>{{ ledgerType(row.type || row.status) }}</td><td v-if="userDetailTab === 'tasks' && can('generation.read')"><TaskSpecs :row="row" /></td><td>{{ row.points ?? (row.approved_clip_count ? row.approved_clip_count+' 段 · '+row.video_seconds+' 秒' : (row.approved_image_count??0)+' 张') }}</td><td>{{ userDetailTab === 'ledger' ? formatLedgerValue(row.note) : (String(row.reserved_points ?? '—') + ' / ' + String(row.charged_points ?? '—')) }}</td></tr><tr v-if="!userDetailRows.length"><td :colspan="userDetailTab === 'tasks' && can('generation.read') ? 5 : 4" class="empty">暂无记录。</td></tr></tbody></table></div>
        <footer class="dashboard-detail-pagination"><span>共 {{ userDetailTotal }} 条 · 第 {{ userDetailPage }} / {{ Math.max(1,Math.ceil(userDetailTotal/userDetailPageSize)) }} 页</span><div><button class="btn" :disabled="userDetailPage<=1 || userDetailLoading" @click="loadUserDetailRows(userDetailPage-1)">上一页</button><button class="btn" :disabled="userDetailPage*userDetailPageSize>=userDetailTotal || userDetailLoading" @click="loadUserDetailRows(userDetailPage+1)">下一页</button></div></footer>
      </div>
    </section>
  </div>
  <div v-if="rechargeModal" class="backdrop" @keydown.esc="!rechargeSaving && (rechargeModal = undefined)">
    <section class="modal recharge-modal" role="dialog" aria-modal="true" aria-labelledby="recharge-title">
      <header class="modal-head"><h2 id="recharge-title">充值点数</h2><button class="icon-btn" aria-label="关闭" :disabled="rechargeSaving" @click="rechargeModal = undefined"><X class="ui-icon" aria-hidden="true"/></button></header>
      <form class="modal-body" @submit.prevent="submitRecharge">
        <div class="notice compact identity-notice"><strong>{{ rechargeModal.email || displayAdminUser(rechargeModal.nickname, null, rechargeModal.id) }}</strong><div v-if="!rechargeModal.email">{{ rechargeModal.id }} · 邮箱未绑定</div> 当前可用 {{ rechargeModal.available_points }} 点，冻结 {{ rechargeModal.frozen_points }} 点。</div>
        <label class="field">充值点数<input v-model.number="rechargeForm.points" class="input" type="number" min="1" max="10000000" step="1" required autofocus></label>
        <label class="field">充值备注（可选）<textarea v-model="rechargeForm.note" class="input" maxlength="500" placeholder="例如：线下订单、活动补发"></textarea></label>
        <div class="notice compact">充值会写入点数流水和用户权益台账，提交后不可撤销。</div>
        <footer class="modal-foot"><button class="btn" type="button" :disabled="rechargeSaving" @click="queryRechargeResult">查询结果</button><button class="btn" type="button" :disabled="rechargeSaving" @click="rechargeModal = undefined">取消</button><button class="btn primary" :disabled="rechargeSaving">{{ rechargeSaving ? '充值中…' : '确认充值' }}</button></footer>
      </form>
    </section>
  </div>
  <div v-if="accessModal" class="backdrop" @keydown.esc="!accessSaving && (accessModal = false)"><section class="modal" role="dialog" aria-modal="true"><header class="modal-head"><h2>{{accessEditing?.bootstrap?'转为数据库工号':accessEditing?'编辑工号':'新增工号'}}</h2><button class="icon-btn" @click="accessModal=false"><X class="ui-icon" aria-hidden="true"/></button></header><form class="modal-body" @submit.prevent="saveAccess"><div class="grid-2"><label class="field">工号<input v-model="accessForm.employeeNo" class="input" :disabled="accessEditing?.bootstrap" required></label><label class="field">姓名<input v-model="accessForm.displayName" class="input" required></label></div><div class="grid-2"><label class="field">邮箱<input v-model="accessForm.email" class="input" type="email"></label><label class="field">密码<input v-model="accessForm.password" class="input" type="password" :required="!accessEditing || accessEditing.bootstrap" minlength="8" :placeholder="accessEditing?.bootstrap ? '设置新的登录密码（至少 8 位）' : ''"></label></div><label class="field">状态<select v-model="accessForm.status" class="select"><option value="active">正常</option><option value="disabled">停用</option></select></label><fieldset class="field access-roles"><legend>角色（至少选择一个）</legend><label v-for="role in accessRoles" :key="role.code" class="check-row"><input v-model="accessForm.roleCodes" type="checkbox" :value="role.code"><span>{{ role.name }}</span><small>{{ role.code }}</small></label></fieldset><footer class="modal-foot"><button class="btn" type="button" @click="accessModal=false">取消</button><button class="btn primary" :disabled="accessSaving">保存</button></footer></form></section></div>
  <div v-if="auditModal" class="backdrop" @keydown.esc="auditModal=false"><section class="modal" role="dialog" aria-modal="true"><header class="modal-head"><h2>操作日志</h2><button class="icon-btn" @click="auditModal=false"><X class="ui-icon" aria-hidden="true"/></button></header><div class="modal-body"><div v-if="auditLoading" class="empty">加载中…</div><div v-else class="table-wrap"><table><thead><tr><th>时间</th><th>工号</th><th>操作</th><th>路径</th><th>结果</th></tr></thead><tbody><tr v-for="a in audits" :key="a.id"><td>{{a.created_at}}</td><td class="mono">{{a.employee_no}}</td><td>{{a.http_method}}</td><td class="mono">{{a.path}}</td><td>{{a.status}}</td></tr><tr v-if="!audits.length"><td colspan="5" class="empty">暂无写操作记录。</td></tr></tbody></table></div></div></section></div>
  <div v-if="manualOrderModal" class="backdrop" @keydown.esc="!manualOrderSaving && (manualOrderModal = false)">
    <section class="modal" role="dialog" aria-modal="true" aria-labelledby="manual-order-title">
      <header class="modal-head"><h2 id="manual-order-title">登记人工订单</h2><button class="icon-btn" aria-label="关闭" :disabled="manualOrderSaving" @click="manualOrderModal = false"><X class="ui-icon" aria-hidden="true"/></button></header>
      <form class="modal-body" @submit.prevent="submitManualOrder">
        <div class="notice compact">链动小铺接口暂缓期间的内部降级入口。提交后会原子分配一个未销售兑换码，并记录订单号。</div>
        <label class="field">人工订单号<input v-model="manualOrderForm.externalOrderNo" class="input" required maxlength="128"></label>
        <label class="field">套餐<select v-model="manualOrderForm.planVersionId" class="select" required><option v-for="plan in plans.filter(p => p.status === 'published')" :key="plan.version_id" :value="plan.version_id">{{ plan.name }} · V{{ plan.version }} · {{ plan.grant_points }} 点</option></select></label>
        <label class="field">处理原因<textarea v-model="manualOrderForm.reason" class="input" style="height:72px;padding-top:9px" required maxlength="500"></textarea></label>
        <footer class="modal-foot"><button class="btn" type="button" :disabled="manualOrderSaving" @click="manualOrderModal = false">取消</button><button class="btn primary" :disabled="manualOrderSaving">{{ manualOrderSaving ? '处理中…' : '分配兑换码' }}</button></footer>
      </form>
    </section>
  </div>
  <div v-if="planCreate" class="backdrop" @keydown.esc="!planCreateSaving && (planCreate = false)">
    <section class="modal" role="dialog" aria-modal="true" aria-labelledby="plan-create-title">
      <header class="modal-head"><h2 id="plan-create-title">新建套餐版本</h2><button class="icon-btn" aria-label="关闭" :disabled="planCreateSaving" @click="planCreate = false"><X class="ui-icon" aria-hidden="true"/></button></header>
      <form class="modal-body" @submit.prevent="createPlanVersion">
        <div class="grid-2"><label class="field">套餐<select v-model="planCreateForm.planCode" class="select"><option value="PLAN_10">10 元基础包</option><option value="PLAN_20">20 元进阶包</option><option value="PLAN_50">50 元畅享包</option></select></label><label class="field">新版本号<input v-model.number="planCreateForm.version" class="input" type="number" min="1" required></label></div>
        <div class="grid-2"><label class="field">标价（元）<input v-model.number="planCreateForm.priceCents" class="input" type="number" min="1" required></label><label class="field">发放点数<input v-model.number="planCreateForm.grantPoints" class="input" type="number" min="1" required></label></div>
        <label class="field">状态<select v-model="planCreateForm.status" class="select"><option value="draft">草稿</option><option value="published">上架</option></select></label>
        <div class="notice compact">有效期统一为 2099-12-31 23:59:59；同一套餐同时只能有一个上架版本。</div>
        <footer class="modal-foot"><button class="btn" type="button" :disabled="planCreateSaving" @click="planCreate = false">取消</button><button class="btn primary" :disabled="planCreateSaving">{{ planCreateSaving ? '创建中…' : '创建版本' }}</button></footer>
      </form>
    </section>
  </div>
  <div v-if="planEditing" class="backdrop" @keydown.esc="!planSaving && (planEditing = undefined)">
    <section class="modal" role="dialog" aria-modal="true" aria-labelledby="plan-title">
      <header class="modal-head"><h2 id="plan-title">编辑套餐版本</h2><button class="icon-btn" aria-label="关闭" :disabled="planSaving" @click="planEditing = undefined"><X class="ui-icon" aria-hidden="true"/></button></header>
      <form class="modal-body" @submit.prevent="savePlan">
        <div class="notice compact">已有版本的价格与点数保持不变；上下架不改变已购买权益。</div>
        <div class="grid-2"><label class="field">套餐<input class="input" :value="planEditing.name" readonly></label><label class="field">版本<input class="input" :value="`V${planEditing.version}`" readonly></label></div>
        <div class="grid-2"><label class="field">标价（元）<input class="input" :value="(planEditing.price_cents / 100).toFixed(2)" readonly></label><label class="field">发放点数<input class="input" :value="planEditing.grant_points" readonly></label></div>
        <label class="field">状态<select v-model="planStatus" class="select" :disabled="planSaving"><option value="draft">草稿</option><option value="published">已上架</option><option value="off_shelf">已下架</option></select></label>
        <footer class="modal-foot"><button class="btn" type="button" :disabled="planSaving" @click="planEditing = undefined">取消</button><button class="btn primary" :disabled="planSaving">{{ planSaving ? '保存中…' : '保存' }}</button></footer>
      </form>
    </section>
  </div>
  <div v-if="announcementModal" class="backdrop" @keydown.esc="closeAnnouncement">
    <section class="modal" role="dialog" aria-modal="true" aria-labelledby="announcement-title">
      <header class="modal-head"><h2 id="announcement-title">{{ announcementEditing ? '编辑公告' : '新建公告' }}</h2><button class="icon-btn" aria-label="关闭" :disabled="announcementSaving" @click="closeAnnouncement"><X class="ui-icon" aria-hidden="true"/></button></header>
      <form class="modal-body" @submit.prevent="saveAnnouncement">
        <label class="field">标题<input v-model="announcementForm.title" class="input" required maxlength="200"></label>
        <label class="field">公告内容<textarea v-model="announcementForm.content" class="input" style="height:150px;padding-top:9px" required maxlength="10000"></textarea></label>
        <div class="grid-2"><label class="field">级别<select v-model="announcementForm.level" class="select"><option value="info">信息</option><option value="warning">提醒</option><option value="critical">重要</option></select></label><label class="field">生效日期<input v-model="announcementForm.startsAt" class="input" type="date" required></label></div>
        <label class="field">失效日期（可选）<input v-model="announcementForm.endsAt" class="input" type="date" :min="announcementForm.startsAt"></label>
        <div class="notice compact">保存后为草稿；发布后用户端只展示当前生效窗口内的公告。</div>
        <footer class="modal-foot"><button class="btn" type="button" :disabled="announcementSaving" @click="closeAnnouncement">取消</button><button class="btn primary" :disabled="announcementSaving">{{ announcementSaving ? '保存中…' : '保存草稿' }}</button></footer>
      </form>
    </section>
  </div>
  <Teleport v-if="page === 'content'" to=".content-shell > main.page">
    <section class="panel task-query-panel">
      <div class="toolbar content-query-toolbar">
        <DateRangeFilter mode="date-range" :from="contentFrom" :to="contentTo" default-today :presets="['today','7d','week','30d','month']" :disabled="reviewLoading" @apply="applyContentRange" />
        <select class="select" v-model="reviewMedia" aria-label="媒体类型" @change="loadReviewTasks">
          <option value="all">全部类型</option><option value="image">图片</option><option value="video">视频</option>
        </select>
        <input v-model="contentOperator" class="input" placeholder="作者昵称 / 邮箱" @keyup.enter="loadReviewTasks">
        <button class="btn primary" :disabled="reviewLoading" @click="loadReviewTasks">{{ reviewLoading ? '查询中…' : '查询' }}</button>
      </div>
    </section>
    <section class="panel section-gap generation-tasks-panel">
      <div class="panel-head"><strong>近期生成任务</strong><span class="meta">仅可发布通过审核且非隐私的图片和视频</span></div>
      <div v-if="can('generation.write')" class="task-publish-bar">
        <label><input ref="reviewSelectAllElement" type="checkbox" :checked="allPublishableTasksSelected" :aria-checked="somePublishableTasksSelected ? 'mixed' : allPublishableTasksSelected" :disabled="taskBatchPublishing || !publishableReviewTasks.length" @change="setAllPublishableTasksSelected(($event.target as HTMLInputElement).checked)">全选可发布任务</label>
        <span aria-live="polite">已选 {{ selectedReviewTaskIds.length }} 个任务</span>
        <button class="btn primary" :disabled="taskBatchPublishing || !selectedReviewTaskIds.length" @click="publishSelectedTasks">{{ taskBatchPublishing ? '发布中…' : '批量发布' }}</button>
      </div>
      <div class="table-wrap"><table><thead><tr><th v-if="can('generation.write')"><span class="visually-hidden">选择</span></th><th>用户</th><th>生成时间</th><th class="task-spec-cell">规格</th><th>请求 / 返回</th><th>可发布</th><th>状态</th><th>操作</th></tr></thead>
        <tbody><tr v-for="task in visibleReviewTasks" :key="task.id">
          <td v-if="can('generation.write')"><input type="checkbox" :checked="selectedReviewTaskIds.includes(task.id)" :disabled="taskBatchPublishing || !canSelectReviewTask(task)" :aria-label="`选择任务 ${task.id}`" @change="setReviewTaskSelected(task.id, ($event.target as HTMLInputElement).checked)"></td>
          <td :title="task.operator_email || task.user_id">{{ displayAdminUser(task.user_nickname, task.operator_email, task.user_id) }}</td><td>{{ formatDateTime(task.created_at) }}</td><td class="task-spec-cell"><TaskSpecs :row="task" /></td><td v-if="task.media_type==='video'">1 / {{task.actual_clip_count??0}} 段</td><td v-else>{{ task.image_count }} / {{ task.actual_image_count ?? 0 }} 张</td><td>{{task.is_private?'隐私':(task.publishable_asset_count ?? task.publishable_image_count ?? 0)+(task.media_type==='video'?' 段':' 张')}}</td><td><span class="status" :class="reviewStatusClass(task.status)">{{ taskStatus(task) }}</span></td><td><button class="link" @click="selectReviewTask(task)">查看详情</button></td>
        </tr><tr v-if="!reviewTasks.length"><td :colspan="can('generation.write') ? 8 : 7" class="empty">{{ reviewLoading ? '加载中…' : reviewLoadError ? '任务列表加载失败，请点击查询重试。' : '暂无生成任务。' }}</td></tr></tbody>
      </table></div>
      <div class="pagination"><label>每页 <select v-model.number="contentPageSize" class="select pagination-size"><option :value="5">5</option><option :value="10">10</option><option :value="20">20</option><option :value="50">50</option></select> 条</label><button class="btn" :disabled="contentPage <= 1" @click="contentPage--">上一页</button><span>第 {{ contentPage }} / {{ Math.max(1, Math.ceil(reviewTasks.length / contentPageSize)) }} 页</span><button class="btn" :disabled="contentPage >= Math.ceil(reviewTasks.length / contentPageSize)" @click="contentPage++">下一页</button></div>
    </section>
    <section v-if="selectedTaskPresent" class="panel section-gap task-detail-panel">
      <div class="panel-head detail-head">
        <strong>任务详情</strong>
        <span class="task-detail-meta">
          <span>作者：{{ displayAdminUser(selectedTask.user_nickname, selectedTask.operator_email, selectedTask.user_id) }}<small v-if="selectedTask.operator_email && selectedTask.user_nickname">（{{ selectedTask.operator_email }}）</small></span>
          <span v-if="selectedTask.is_private" class="status wait">用户隐私内容 · 不可发布灵感</span>
          <span v-if="selectedTask.deleted_at" class="status wait">用户已删除 · 仅处理审核与结算</span>
          <span v-if="selectedTask.media_type==='video'">{{selectedSpec.mode}} · 返回 {{selectedTask.actual_clip_count??0}} 段</span>
          <span v-else-if="selectedTask.has_reference_image != null">{{ selectedTask.has_reference_image ? '参考图生成' : '文生图' }}</span>
          <span v-if="selectedTask.media_type!=='video'">请求 / 返回：{{ selectedTask.image_count }} / {{ selectedTask.actual_image_count ?? 0 }} 张</span>
          <span>耗时：{{ selectedTask.duration_ms ? Math.round((selectedTask.duration_ms || 0) / 1000) + ' 秒' : '—' }}</span>
          <span>预占 {{ selectedTask.reserved_points ?? 0 }} 点</span>
          <template v-if="!['queued','running','reviewing','reconciliation_required'].includes(selectedTask.status)">
            <span>实扣 {{ selectedTask.charged_points ?? 0 }} 点</span><span>释放 {{ selectedTask.released_points ?? 0 }} 点</span>
          </template>
        </span>
        <dl class="review-image-params">
          <div><dt>受理模型</dt><dd>{{ selectedSpec.model }}<template v-if="selectedSpec.version"> · V{{ selectedSpec.version }}</template></dd></div>
          <div v-if="selectedSpec.size"><dt>请求尺寸</dt><dd>{{ selectedSpec.size }}</dd></div>
          <div v-if="selectedSpec.unit != null"><dt>锁定单价</dt><dd>{{ selectedSpec.unit }} 点/{{selectedTask.video_unit==='second'?'秒':selectedTask.video_unit==='clip'?'段':'张'}} · {{ selectedSpec.source }}<template v-if="selectedSpec.promotion"> · 活动价</template></dd></div>
          <div><dt>比例</dt><dd>{{ selectedSpec.ratio }}</dd></div>
          <div><dt>分辨率</dt><dd>{{ selectedSpec.resolution }}</dd></div>
          <div><dt>数量</dt><dd>{{ selectedSpec.count }}</dd></div>
          <div v-if="selectedSpec.quality !== '未记录' || !selectedSpec.mode"><dt>质量</dt><dd>{{ selectedSpec.quality }}</dd></div>
          <div v-if="selectedSpec.format !== '未记录' || !selectedSpec.mode"><dt>格式</dt><dd>{{ selectedSpec.format }}</dd></div>
        </dl>
      </div>
      <div v-if="selectedTask.status === 'failed' || selectedTask.status === 'reconciliation_required'" class="task-failure-reason">
        <div class="task-failure-content">
          <strong>{{ selectedTask.download_state === 'downloaded' ? '取图完成' : selectedTask.download_state ? '图片取回异常' : selectedTask.status === 'reconciliation_required' ? '待核对原因' : '失败原因' }}</strong>
          <span>{{ selectedTask.download_state === 'downloaded' ? '已保存原图，正在核对文件和预占。' : selectedTask.video_issue || selectedTask.failure_reason || '未记录具体失败原因，请查看模型节点日志。' }}</span>
        </div>
      </div>
      <div v-if="selectedTask.unit_states" class="asset-actions" style="margin:12px 16px;gap:8px;flex-wrap:wrap" aria-label="逐张执行记录">
        <span class="md-chip" v-for="(state,i) in selectedTask.unit_states.split(',')" :key="i">第 {{Number(i)+1}} 张 · {{unitLabels[state] || '待核对'}}</span>
      </div>
      <TaskReconciliation v-if="selectedTask.media_type!=='video'" :key="selectedTask.id" :task="selectedTask"
        :allowed="can('generation.write') && can('entitlements.write')" :loading="reviewAssetsLoading || reviewAssetsError"
        :release="api.releaseGeneration" :retry="api.retryImageDownload" :can-retry="can('generation.write')"
        @refresh="refreshDownload" @released="releasedTask" />
      <div v-if="reviewAssetsLoading" class="empty-inline" role="status">正在加载任务结果…</div>
      <div v-else-if="reviewAssetsError" class="notice danger-notice" role="alert">任务结果加载失败。再次点击“查看详情”可重试。</div>
      <VideoReview v-else-if="selectedTask.media_type==='video'" :key="selectedTask.id"
        :task="selectedTask" :asset="reviewAssets[0]" :api="api" :reviewer="can('generation.write')"
        :resolver="can('generation.write') && can('entitlements.write')" @refresh="refreshClip">
        <button v-if="reviewAssets[0]" class="btn" :disabled="!canPublishAsset(reviewAssets[0]) || inspirationPublishingAssetIds.includes(reviewAssets[0].id) || !can('generation.write')" @click="publishInspiration(reviewAssets[0])">
          {{ selectedTask.is_private ? '隐私作品不可发布' : reviewAssets[0].inspiration_publish_status==='published' ? '已发布' : reviewAssets[0].inspiration_publish_status==='off_shelf' ? '已下架' : inspirationPublishingAssetIds.includes(reviewAssets[0].id) ? '发布中…' : '发布为灵感' }}
        </button>
      </VideoReview>
      <div v-else-if="!reviewAssets.length" class="empty-inline">{{ selectedTask.download_state && selectedTask.download_state!=='expired' && selectedTask.status==='reconciliation_required' ? '取回并保存后，图片会显示在这里。' : '暂无图片结果。' }}</div>
      <div v-else class="asset-grid">
        <article v-for="asset in reviewAssets" :key="asset.id" class="asset-card">
          <img v-if="!asset.storage_deleted_at" :src="reviewImageUrl(asset.id)" :alt="`生成图片 ${asset.asset_index + 1}`" class="admin-preview-image" @load="rememberPixels(asset.id, $event)">
          <p v-else class="meta">图片已按删除规则清理</p>
          <span v-if="!asset.storage_deleted_at" class="image-file-meta">成图 {{ fileSummary(asset, previewPixels[asset.id]) }}</span>
          <div class="asset-actions">
            <button v-if="asset.review_status === 'approved'" class="btn" :disabled="!canPublishAsset(asset) || inspirationPublishingAssetIds.includes(asset.id) || !can('generation.write')" @click="publishInspiration(asset)">{{ asset.inspiration_publish_status === 'published' ? '已发布' : asset.inspiration_publish_status === 'off_shelf' ? '已下架' : inspirationPublishingAssetIds.includes(asset.id) ? '发布中…' : '发布' }}</button>
          </div>
        </article>
      </div>
    </section>
  </Teleport>
  <div v-if="toast" class="toast" role="status" aria-live="polite"><Info class="ui-icon" aria-hidden="true"/><span>{{ toast }}</span></div>
</template>
