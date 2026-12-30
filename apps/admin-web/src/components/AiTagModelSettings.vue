<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref } from 'vue';
import { Plus, RefreshCw, Save, ShieldCheck, Sparkles, X } from 'lucide-vue-next';
import { AdminApiError, type AiTagModelSettings, type TagAnalysisProbe, type createAdminApi } from '../admin-api';

const props = defineProps<{api:ReturnType<typeof createAdminApi>;canWrite:boolean}>();
const models = ref<AiTagModelSettings[]>([]);
const loading = ref(false);
const saving = ref(false);
const togglingId = ref('');
const deletingId = ref('');
const error = ref('');
const notice = ref('');
const testingId = ref('');
const probe = ref<TagAnalysisProbe & { name:string }>();
const probeFeedback = ref<HTMLElement>();
const actionError = ref<HTMLElement>();
const busy = computed(() => loading.value || saving.value || Boolean(testingId.value || togglingId.value || deletingId.value));
const modal = ref(false);
const editorTitle = ref<HTMLElement>();
let opener: HTMLElement | null = null;
const editing = ref<AiTagModelSettings>();
const baseline = ref('');
type Protocol = AiTagModelSettings['protocol'];
const protocols:Record<Protocol, { label:string; suffix:string }> = {
  openai_chat: { label:'Chat Completions', suffix:'/chat/completions' },
  openai_responses: { label:'Responses API', suffix:'/responses' },
  custom: { label:'自定义兼容协议', suffix:'' },
};
const supported = (protocol:Protocol) => !!protocols[protocol]?.suffix;
const form = reactive({
  displayName:'', modelCode:'', providerCode:'', providerName:'', providerModelId:'',
  protocol:'openai_chat' as Protocol, baseUrl:'', apiKey:'',
  timeoutMs:30000, maxRetries:1, enabled:false,
});

const clean = () => JSON.stringify({...form, apiKey:''});
const dirty = computed(() => clean() !== baseline.value || Boolean(form.apiKey));
const baseUrl = computed(() => form.baseUrl.trim().replace(/\/+$/, ''));
const targetChanged = computed(() => !!editing.value && (
  form.providerCode.trim().toLowerCase() !== editing.value.providerCode
  || form.protocol !== editing.value.protocol || baseUrl.value !== editing.value.baseUrl
));
const needsKey = computed(() => !editing.value?.keyConfigured || targetChanged.value);
const endpoint = computed(() => {
  const base = baseUrl.value;
  const suffix = protocols[form.protocol]?.suffix;
  const invalid = { error:'请填写有效的 HTTP 或 HTTPS 地址，不含账号、参数或片段。', path:'' };
  if (!base) return { error:'', path:'' };
  if (!/^https?:\/\/[^\s/?#@\\]+(?:\/[^\s?#\\]*)?$/i.test(base)) return invalid;
  try {
    const url = new URL(base);
    if (!url.hostname || url.port === '0') return invalid;
    if (!suffix) return { error:'', path:'' };
    const path = url.pathname.replace(/\/+$/, '');
    const full = Object.values(protocols).find(p => p.suffix && path.endsWith(p.suffix));
    if (full && full.suffix !== suffix) return { error:'地址与协议不匹配，请改用基础地址或对应的完整接口地址。', path:'' };
    return { error:'', path:full ? path : (path || '/v1') + suffix };
  } catch { return invalid; }
});
const valid = computed(() =>
  !!form.displayName.trim()
  && /^[a-z0-9][a-z0-9._-]{0,63}$/.test(form.modelCode.trim().toLowerCase())
  && /^[a-z0-9][a-z0-9._-]{0,63}$/.test(form.providerCode.trim().toLowerCase())
  && !!form.providerName.trim()
  && !!form.providerModelId.trim()
  && !!baseUrl.value && !endpoint.value.error
  && form.timeoutMs >= 1000 && form.timeoutMs <= 300000
  && form.maxRetries >= 0 && form.maxRetries <= 5
  && (!!form.apiKey.trim() || !needsKey.value)
);

function setForm(model?:AiTagModelSettings) {
  Object.assign(form, {
    displayName:model?.displayName || '', modelCode:model?.modelCode || '',
    providerCode:model?.providerCode || '', providerName:model?.providerName || '',
    providerModelId:model?.providerModelId || '', protocol:model?.protocol || 'openai_chat',
    baseUrl:model?.baseUrl || '', apiKey:'', timeoutMs:model?.timeoutMs || 30000,
    maxRetries:model?.maxRetries ?? 1, enabled:model?.status === 'active',
  });
  baseline.value = clean();
}

function openModel(event:MouseEvent, model?:AiTagModelSettings) {
  if (busy.value) return;
  probe.value = undefined;
  opener = event?.currentTarget as HTMLElement | null;
  editing.value = model;
  setForm(model);
  error.value = '';
  notice.value = '';
  modal.value = true;
  void nextTick(() => editorTitle.value?.focus?.());
}

function closeModal() {
  if (saving.value) return;
  modal.value = false;
  editing.value = undefined;
  form.apiKey = '';
  error.value = '';
  const trigger = opener;
  opener = null;
  void nextTick(() => trigger?.focus());
}

async function load() {
  loading.value = true;
  probe.value = undefined;
  error.value = '';
  try { models.value = await props.api.aiTagModelSettings(); }
  catch (e) { error.value = e instanceof AdminApiError ? e.message : '标签模型列表读取失败，请重试。'; }
  finally { loading.value = false; }
}

async function save() {
  if (saving.value || !props.canWrite || !valid.value || !dirty.value) return;
  saving.value = true;
  error.value = '';
  notice.value = '';
  const payload = {
    displayName:form.displayName.trim(), modelCode:form.modelCode.trim().toLowerCase(),
    providerCode:form.providerCode.trim().toLowerCase(), providerName:form.providerName.trim(),
    providerModelId:form.providerModelId.trim(), protocol:form.protocol,
    baseUrl:baseUrl.value, apiKey:form.apiKey,
    timeoutMs:Number(form.timeoutMs), maxRetries:Number(form.maxRetries), enabled:form.enabled,
    ...(editing.value ? { expectedVersion:editing.value.version } : {}),
  };
  try {
    if (editing.value) await props.api.saveAiTagModelSettings(editing.value.id, payload);
    else await props.api.createAiTagModelSettings(payload);
  } catch (e) {
    error.value = e instanceof AdminApiError ? e.message : '标签模型保存失败，请重试。';
    return;
  } finally { saving.value = false; }
  closeModal();
  notice.value = '标签分析模型保存成功。';
  await load();
}

async function toggle(model:AiTagModelSettings) {
  if (!props.canWrite || busy.value) return;
  notice.value = '';
  probe.value = undefined;
  togglingId.value = model.id;
  error.value = '';
  try { await props.api.toggleAiTagModelSettings(model.id, model.status !== 'active', model.version); await load(); }
  catch (e) { error.value = e instanceof AdminApiError ? e.message : '标签模型启用状态更新失败，请重试。'; }
  finally { togglingId.value = ''; }
}

async function remove(model:AiTagModelSettings) {
  if (!props.canWrite || busy.value) return;
  notice.value = '';
  probe.value = undefined;
  if (model.status === 'active') { error.value = '启用中的模型不能删除，请先停用。'; return; }
  if (!confirm(`确认删除模型“${model.displayName}”（${model.modelCode}）？`)) return;
  deletingId.value = model.id;
  error.value = '';
  try { await props.api.deleteAiTagModelSettings(model.id); await load(); }
  catch (e) { error.value = e instanceof AdminApiError ? e.message : '标签模型删除失败，请重试。'; }
  finally { deletingId.value = ''; }
}

async function testModel(model:AiTagModelSettings) {
  if (!props.canWrite || busy.value || !model.configured || !supported(model.protocol)) return;
  testingId.value = model.id;
  error.value = notice.value = '';
  probe.value = undefined;
  try {
    const result = await props.api.testAiTagModel(model);
    probe.value = { ...result, name:model.displayName };
  } catch (e) {
    error.value = e instanceof AdminApiError && [0,502,504].includes(e.status)
      ? '未收到测试结果，请核对网络和网关超时设置。服务商可能已收到请求，请勿连续重试。'
      : e instanceof AdminApiError ? e.message : '测试分析失败，请检查配置后重试。';
  } finally { testingId.value = ''; }
  await nextTick();
  (probeFeedback.value || actionError.value)?.scrollIntoView?.({block:'nearest'});
}

onMounted(load);
</script>

<template>
  <section class="panel ai-tag-model-settings" aria-labelledby="ai-tag-model-title">
    <div class="panel-head ai-tag-model-head">
      <div>
        <strong id="ai-tag-model-title">AI 标签分析模型</strong>
        <p class="meta">可配置多个 · 同时仅一个启用</p>
      </div>
      <div class="ai-tag-model-actions">
        <button class="btn" type="button" :disabled="busy" @click="notice='';load()"><RefreshCw class="ui-icon" :class="{'settings-spin':loading}" aria-hidden="true"/>刷新</button>
        <button class="btn primary" type="button" :disabled="!canWrite||busy" @click="openModel($event)"><Plus class="ui-icon" aria-hidden="true"/>新增模型配置</button>
      </div>
    </div>
    <p v-if="!canWrite" class="settings-readonly"><ShieldCheck class="ui-icon" aria-hidden="true"/>当前工号仅可查看标签模型配置。</p>
    <div class="notice compact ai-tag-model-notice"><Sparkles class="ui-icon" aria-hidden="true"/><span>在「系统设置 → 基础设置」开启自动分析。测试分析仅发送一条系统示例，可能产生调用费用。</span></div>
    <div v-if="probe" ref="probeFeedback" class="ai-tag-probe" role="status">
      <strong>{{probe.name}} · 测试成功 · {{probe.durationMs}} ms</strong>
      <p>{{probe.sample}}</p>
      <div><span v-for="tag in probe.tags" :key="tag">#{{tag}}</span></div>
    </div>
    <p v-if="notice" class="pricing-notice ai-tag-model-notice" role="status">{{notice}}</p>
    <p v-if="error && !modal" ref="actionError" class="settings-inline-error ai-tag-model-error" role="alert">{{error}}</p>
    <div v-if="loading&&!models.length" class="empty" role="status">正在读取标签模型列表…</div>
    <div v-else class="table-wrap ai-tag-model-table-wrap">
      <table>
        <thead><tr><th>模型显示名</th><th>厂商</th><th>厂商模型名称</th><th>API Base URL</th><th>配置状态</th><th>启用</th><th>操作</th></tr></thead>
        <tbody>
          <tr v-for="model in models" :key="model.id">
            <td><strong>{{model.displayName}}</strong><br><span class="muted mono">{{model.modelCode}}</span><br><span class="muted">{{protocols[model.protocol]?.label || '未知协议'}}</span></td>
            <td data-label="厂商">{{model.providerName}}<br><span class="muted mono">{{model.providerCode}}</span></td>
            <td data-label="模型 ID" class="mono">{{model.providerModelId}}</td>
            <td data-label="API 地址" class="mono ai-tag-model-url-cell" :title="model.baseUrl">{{model.baseUrl}}</td>
            <td><span class="status" :class="model.configured ? 'ok' : 'wait'">{{model.configured ? '已配置' : '未完成'}}</span></td>
            <td><button type="button" class="switch" :class="{on:model.status === 'active'}" role="switch" :aria-checked="model.status === 'active'" :aria-label="`启用${model.displayName}`" :disabled="!canWrite||busy" @click="toggle(model)"><span class="switch-thumb"></span></button></td>
            <td><div class="ai-tag-model-row-actions">
              <button class="link" type="button" :disabled="!canWrite||busy||!model.configured||!supported(model.protocol)"
                      :title="!supported(model.protocol)?'该协议暂不支持测试分析':!model.configured?'请先完善模型配置':'仅使用系统示例进行一次分析'"
                      @click="testModel(model)">{{testingId===model.id?'分析中…':'测试分析'}}</button>
              <button class="link" type="button" :aria-disabled="busy" @click="openModel($event, model)">编辑配置</button>
              <button class="link danger-text" type="button" :disabled="!canWrite||busy" @click="remove(model)">删除</button>
            </div></td>
          </tr>
          <tr v-if="!models.length"><td colspan="7" class="empty">暂无标签分析模型，请新增配置。</td></tr>
        </tbody>
      </table>
    </div>
  </section>

  <div v-if="modal" class="backdrop" role="presentation" @keydown.esc="closeModal">
    <section class="modal ai-tag-model-modal" role="dialog" aria-modal="true" aria-labelledby="ai-tag-model-editor-title">
      <header class="modal-head"><h2 ref="editorTitle" tabindex="-1" id="ai-tag-model-editor-title">{{editing ? '编辑 AI 标签分析模型' : '新增 AI 标签分析模型'}}</h2><button class="icon-btn" type="button" aria-label="关闭" :disabled="saving" @click="closeModal"><X class="ui-icon" aria-hidden="true"/></button></header>
      <form class="modal-body" @submit.prevent="save">
        <div class="notice compact">密钥只写入不回显。启用此模型会停用其他标签分析模型。自动分析由系统设置单独控制。</div>
        <fieldset :disabled="!canWrite||saving" class="ai-tag-model-fieldset">
          <div class="grid-2"><label class="field">模型显示名称<input v-model="form.displayName" class="input" maxlength="128" required></label><label class="field">内部模型编码<input v-model="form.modelCode" class="input" maxlength="64" required></label></div>
          <div class="grid-2"><label class="field">厂商编码<input v-model="form.providerCode" class="input" maxlength="64" placeholder="例如 openai" required></label><label class="field">厂商名称<input v-model="form.providerName" class="input" maxlength="128" required></label></div>
          <div class="grid-2">
            <label class="field">厂商模型名称 / ID<input v-model="form.providerModelId" class="input" maxlength="128" required></label>
            <label class="field">协议<select v-model="form.protocol" class="select" aria-describedby="tag-endpoint">
              <option v-for="(item, code) in protocols" :key="code" :value="code">{{item.label}}</option>
            </select></label>
          </div>
          <div class="field">
            <label for="tag-base-url">API Base URL</label>
            <input id="tag-base-url" v-model="form.baseUrl" class="input" type="url" maxlength="2048" placeholder="https://api.example.com/v1"
                   required aria-describedby="tag-endpoint" :aria-invalid="!!endpoint.error">
            <span id="tag-endpoint" class="meta tag-endpoint" :class="{invalid:endpoint.error}" aria-live="polite">
              <template v-if="endpoint.error">{{endpoint.error}}</template>
              <template v-else-if="!supported(form.protocol)">自定义协议仅供保存，暂不支持测试和自动分析。</template>
              <template v-else>请求路径 <code>{{endpoint.path || '/v1' + protocols[form.protocol].suffix}}</code></template>
            </span>
          </div>
          <div class="grid-2">
            <label class="field">API Key<input v-model="form.apiKey" class="input" type="password" autocomplete="new-password" spellcheck="false"
              :placeholder="needsKey ? '请输入 API Key' : '已加密保存，留空保持原值'" :required="needsKey">
              <span v-if="targetChanged && !form.apiKey.trim()" class="meta tag-endpoint">厂商、协议或地址变更后需重新填写密钥。</span>
            </label>
            <label class="field inline ai-tag-model-enable"><input v-model="form.enabled" type="checkbox"> 启用模型</label>
          </div>
          <div class="grid-2"><label class="field">超时（毫秒）<input v-model.number="form.timeoutMs" class="input" type="number" min="1000" max="300000" step="1000" required></label><label class="field">失败重试次数<input v-model.number="form.maxRetries" class="input" type="number" min="0" max="5" required></label></div>
        </fieldset>
        <p v-if="error" class="settings-inline-error" role="alert">{{error}}</p>
        <footer class="modal-foot"><p class="meta">版本 {{editing?.version || '新建'}}<span v-if="editing?.updatedAt"> · 更新于 {{new Date(editing.updatedAt).toLocaleString('zh-CN')}}</span><span v-if="dirty"> · 有未保存修改</span></p><button class="btn" type="button" :disabled="saving" @click="closeModal">取消</button><button class="btn primary" type="submit" :disabled="!canWrite||saving||!valid||!dirty"><Save class="ui-icon" aria-hidden="true"/>{{saving ? '保存中…' : '保存配置'}}</button></footer>
      </form>
    </section>
  </div>
</template>

<style scoped>
.tag-endpoint { margin: 0; font-weight: 400; line-height: 1.55; overflow-wrap: anywhere; }
.tag-endpoint code { color: var(--text); }
.tag-endpoint.invalid { color: var(--red); }
.ai-tag-probe { margin: 14px 20px; padding: 14px 16px; border-radius: 10px; background: var(--surface-2); overflow-wrap: anywhere; }
.ai-tag-probe, .ai-tag-model-error { scroll-margin-block: 90px 16px; }
.ai-tag-probe p { margin: 6px 0 10px; line-height: 1.6; color: var(--muted); }
.ai-tag-probe div { display: flex; flex-wrap: wrap; gap: 6px; }
.ai-tag-probe span { padding: 4px 9px; border-radius: 20px; background: var(--green-soft); color: var(--green); }
.ai-tag-model-row-actions { flex-wrap: wrap; }
.ai-tag-model-row-actions .link { white-space: nowrap; }
.ai-tag-model-notice .ui-icon { flex: none; }
.ai-tag-model-table-wrap td { overflow-wrap: anywhere; }
.ai-tag-model-modal .modal-head h2:focus { outline: none; }
@media(max-width:760px) {
  .ai-tag-model-head { flex-wrap: wrap; }
  .ai-tag-model-fieldset .grid-2 { grid-template-columns: minmax(0,1fr); }
  .ai-tag-model-settings .ai-tag-model-row-actions .link { min-height: 36px; }
}
.ai-tag-model-head{min-height:60px;padding:12px 20px}.ai-tag-model-head>div:first-child{min-width:0}.ai-tag-model-head strong{display:block;font-size:15px}.ai-tag-model-head .meta{margin:4px 0 0}.ai-tag-model-actions{margin-left:auto;display:flex;gap:8px;flex-wrap:wrap}.ai-tag-model-notice{display:flex;align-items:flex-start;gap:10px;margin:16px 20px 0}.ai-tag-model-error{margin:14px 20px 0}.ai-tag-model-table-wrap{overflow-x:auto}.ai-tag-model-table-wrap table{min-width:1080px}.ai-tag-model-url-cell{max-width:260px;overflow:hidden;text-overflow:ellipsis}.ai-tag-model-row-actions{display:flex;gap:10px}.ai-tag-model-row-actions .link:disabled{opacity:.5;cursor:not-allowed}.ai-tag-model-settings .settings-readonly{margin:14px 20px 0}.ai-tag-model-modal{width:min(760px,calc(100vw - 32px))}.ai-tag-model-fieldset{border:0;padding:0;margin:0;min-width:0;display:grid;gap:14px}.ai-tag-model-enable{align-self:end;min-height:36px}.ai-tag-model-modal .modal-foot{align-items:center}.ai-tag-model-modal .modal-foot .meta{margin-right:auto}@media(max-width:760px){.ai-tag-model-actions{width:100%;margin-left:0}.ai-tag-model-head{align-items:flex-start}.ai-tag-model-modal .modal-foot{align-items:flex-start;flex-direction:column}.ai-tag-model-modal .modal-foot .meta{margin-right:0}}
</style>
