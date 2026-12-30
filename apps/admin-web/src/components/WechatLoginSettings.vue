<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { Link2, MessageCircle, Monitor, RefreshCw, Save, ShieldCheck, Smartphone } from 'lucide-vue-next';
import { AdminApiError, type WechatLoginSettings, type WechatLoginInput, type createAdminApi } from '../admin-api';

const props = defineProps<{ api:ReturnType<typeof createAdminApi>; canWrite:boolean }>();
const channels = [
  { title:'电脑扫码', name:'网站应用', detail:'使用微信开放平台的网站应用。', icon:Monitor,
    app:'websiteAppId', secret:'websiteSecret', configured:'websiteSecretConfigured' },
  { title:'微信内授权', name:'服务号', detail:'使用已认证并开通网页授权的服务号。', icon:Smartphone,
    app:'serviceAppId', secret:'serviceSecret', configured:'serviceSecretConfigured' }
] as const;
type Channel = typeof channels[number];
const saved = ref<WechatLoginSettings>();
const draft = reactive({ enabled:false, websiteAppId:'', websiteSecret:'', serviceAppId:'', serviceSecret:'' });
const loading = ref(false);
const saving = ref(false);
const error = ref('');
const errorPanel = ref<HTMLElement>();
const refreshButton = ref<HTMLButtonElement>();
const notice = ref('');
const dirty = computed(() => !!saved.value && (draft.enabled!==saved.value.enabled
  || channels.some(c => draft[c.app]!==saved.value![c.app] || !!draft[c.secret])));
const validApp = (value:string) => /^wx[a-zA-Z0-9]{16}$/.test(value);
function reuse(channel:Channel) {
  return saved.value?.[channel.configured] && saved.value[channel.app]===draft[channel.app];
}
function appHint(channel:Channel) {
  const value = draft[channel.app];
  if (!value && !saved.value?.[channel.app] && !draft[channel.secret]) return '';
  if (!validApp(value)) return '请填写以 wx 开头的 18 位 AppID。';
  if (draft.websiteAppId===draft.serviceAppId) return '网站应用和服务号须使用不同的 AppID。';
  return '';
}
function secretHint(channel:Channel) {
  const value = draft[channel.secret];
  if (value && !/^[!-~]{16,256}$/.test(value)) return '请检查密钥的长度和空格。';
  if (!value && !reuse(channel) && validApp(draft[channel.app])) return '请填写该 AppID 对应的密钥。';
  return '';
}
const needsApp = computed(() => draft.enabled && !draft.websiteAppId && !draft.serviceAppId);
const allowed = computed(() => props.canWrite && dirty.value && !loading.value && !saving.value && !needsApp.value
  && (!draft.enabled || !!saved.value?.callbackUrl) && channels.every(c => !appHint(c) && !secretHint(c)));
function clearSecrets() {
  draft.websiteSecret = '';
  draft.serviceSecret = '';
}
function accept(value:WechatLoginSettings, submitted?:WechatLoginInput) {
  // A proxy may return an empty or partial success response. Do not discard a
  // draft or report the change as saved until the configuration is complete.
  if (!value || !Number.isSafeInteger(value.version) || value.version < 1
    || typeof value.enabled!=='boolean' || typeof value.callbackUrl!=='string'
    || channels.some(c => typeof value[c.app]!=='string' || !!value[c.app]!==value[c.configured])
    || (value.enabled && !value.websiteAppId && !value.serviceAppId)
    || (submitted && (value.version<=submitted.version || value.enabled!==submitted.enabled
      || channels.some(c => value[c.app]!==submitted[c.app])))) {
    throw new Error('Incomplete WeChat login settings');
  }
  saved.value=value;
  draft.enabled=value.enabled;
  draft.websiteAppId=value.websiteAppId;
  draft.serviceAppId=value.serviceAppId;
  clearSecrets();
}
function canLeave() {
  return !saving.value && (!dirty.value || window.confirm('微信登录有未保存的修改，确定放弃吗？'));
}
async function load(refocusing = false) {
  if (loading.value || !canLeave()) return;
  loading.value=true;
  error.value=notice.value='';
  saved.value=undefined;
  clearSecrets();
  try { accept(await props.api.wechatLoginSettings()); }
  catch (e) { error.value=e instanceof AdminApiError ? e.message : '微信登录配置读取失败，请重试。'; }
  finally { loading.value=false; }
  if (refocusing) {
    await nextTick();
    // Only restore focus lost when the retry control was removed or disabled.
    if (globalThis.document?.activeElement===globalThis.document?.body) {
      (error.value?errorPanel.value:refreshButton.value)?.focus?.();
    }
  }
}
function toggle() {
  if (!props.canWrite || !saved.value || saving.value || loading.value) return;
  draft.enabled=!draft.enabled;
  notice.value='';
}
async function save() {
  if (!saved.value || !allowed.value) return;
  const input:WechatLoginInput = { version:saved.value.version, enabled:draft.enabled,
    websiteAppId:draft.websiteAppId, serviceAppId:draft.serviceAppId };
  for (const c of channels) if (draft[c.secret]) input[c.secret]=draft[c.secret];
  saving.value=true;
  error.value=notice.value='';
  try {
    accept(await props.api.saveWechatLoginSettings(input),input);
    notice.value=draft.enabled ? '设置已保存。请使用已配置的入口验证微信授权。' : '设置已保存，微信登录已关闭。';
  } catch(e) {
    error.value=e instanceof AdminApiError ? e.message : '暂时无法确认保存结果，请刷新核对后再试。';
    await nextTick();
    errorPanel.value?.focus?.();
  } finally { saving.value=false; }
}
function protect(event:BeforeUnloadEvent) {
  if (dirty.value || saving.value) { event.preventDefault(); event.returnValue=''; }
}
onMounted(() => { void load(); window.addEventListener('beforeunload',protect); });
onBeforeUnmount(() => { clearSecrets(); window.removeEventListener('beforeunload',protect); });
defineExpose({canLeave});
</script>

<template>
  <section class="settings-card wechat-settings" aria-labelledby="wechat-title">
    <header class="settings-card-head">
      <div class="settings-heading">
        <span class="settings-section-icon"><MessageCircle aria-hidden="true"/></span>
        <div><h2 id="wechat-title">微信登录</h2><p>管理扫码和微信内授权。关闭登录会保留绑定关系，不影响微信支付。</p></div>
      </div>
      <button type="button" ref="refreshButton" class="btn" :disabled="loading||saving" @click="load(true)">
        <RefreshCw class="ui-icon" :class="{'settings-spin':loading}" aria-hidden="true"/>刷新
      </button>
    </header>
    <form @submit.prevent="save" autocomplete="off">
      <div class="settings-body wx-body">
        <div v-if="loading" class="settings-state" role="status">正在读取微信登录配置…</div>
        <template v-if="saved&&!loading">
          <p v-if="!canWrite" class="settings-readonly"><ShieldCheck class="ui-icon" aria-hidden="true"/>当前工号仅可查看微信登录设置。</p>
          <div class="wx-option">
            <div>
              <h3>启用微信登录</h3>
              <p>可单独配置一种登录方式。密钥加密保存，已配置的密钥留空可沿用。</p>
            </div>
            <button type="button" role="switch" class="wx-toggle" aria-label="启用微信登录"
                    :aria-checked="draft.enabled" :disabled="!canWrite || saving" @click="toggle">
              {{ draft.enabled ? '开启' : '关闭' }}
              <span class="switch" :class="{on:draft.enabled}" aria-hidden="true"><span class="switch-thumb"></span></span>
            </button>
          </div>
          <p v-if="saved.enabled && !draft.enabled" class="wx-error wx-disable-warning" role="alert">
            关闭后，仅使用微信登录的用户将无法再次登录。请先提醒他们在个人资料中绑定邮箱。
          </p>
          <div class="wx-callback">
            <h3><Link2 class="ui-icon" aria-hidden="true"/>授权回调地址</h3>
            <template v-if="saved.callbackUrl">
              <code>{{ saved.callbackUrl }}</code>
              <p>在微信平台登记上述地址对应的域名。两个入口使用同一回调地址。</p>
            </template>
            <p v-else>尚未配置回调地址。请先在部署配置中将 USER_PUBLIC_URL 设为 HTTPS 用户站点地址。</p>
          </div>
          <div class="settings-form-grid wx-channels">
            <fieldset v-for="c in channels" :key="c.app" :disabled="!canWrite||saving" class="wx-channel">
              <legend><component :is="c.icon" class="ui-icon" aria-hidden="true"/>{{ c.title }}</legend>
              <p>{{ c.detail }}</p>
              <label class="settings-field" :for="c.app">AppID
                <input :id="c.app" class="input" type="text" :aria-label="c.name+' AppID'" spellcheck="false"
                       autocomplete="off" :placeholder="c.name+' AppID'" v-model.trim="draft[c.app]" @input="notice=''"
                       :aria-invalid="!!appHint(c)" :aria-describedby="appHint(c) ? c.app+'-hint' : undefined"/>
                <small v-if="appHint(c)" :id="c.app+'-hint'" class="wx-error">{{ appHint(c) }}</small>
              </label>
              <label class="settings-field" :for="c.secret">AppSecret
                <input :id="c.secret" class="input" type="password" :aria-label="c.name+' AppSecret'"
                       autocomplete="new-password" :placeholder="reuse(c)?'已配置，留空沿用':'请输入密钥'" v-model="draft[c.secret]"
                       :aria-invalid="!!secretHint(c)" :aria-describedby="secretHint(c) ? c.secret+'-hint' : undefined" @input="notice=''"/>
                <small v-if="secretHint(c)" :id="c.secret+'-hint'" class="wx-error">{{ secretHint(c) }}</small>
              </label>
            </fieldset>
          </div>
          <p v-if="needsApp" class="wx-error" role="status">请至少配置网站应用或服务号，再开启微信登录。</p>
          <p v-if="notice&&!dirty" class="pricing-notice" role="status">{{ notice }}</p>
        </template>
        <div v-if="error" ref="errorPanel" class="wx-error" role="alert" tabindex="-1">{{ error }}
          <button type="button" class="link" :disabled="loading||saving" @click="load(true)">重新加载</button>
        </div>
      </div>
      <footer v-if="saved&&!loading" class="settings-card-foot">
        <span>{{ dirty ? '有未保存修改' : '配置版本 ' + saved.version }}</span>
        <button type="submit" class="btn primary" :disabled="!allowed">
          <Save class="ui-icon" aria-hidden="true"/>{{ saving ? '保存中…' : '保存微信登录' }}
        </button>
      </footer>
    </form>
  </section>
</template>

<style scoped>
.wx-body { display:grid;gap:22px;grid-template-columns:minmax(0,1fr); }
.wx-body p { margin:0;font-size:13px;line-height:1.65;color:var(--muted);overflow-wrap:anywhere; }
.wx-option { display:flex;align-items:center;justify-content:space-between;gap:14px; }
h3,legend { display:flex;align-items:center;gap:8px;font-size:15px;font-weight:650;color:var(--text);margin:0 0 5px;padding:0; }
.wx-toggle { padding:0;border:0;background:transparent;display:flex;align-items:center;gap:10px;color:var(--text);flex:none;cursor:pointer;font:inherit; }
.wx-toggle:disabled { color:var(--muted);cursor:default; }
.wx-disable-warning { padding:12px 14px;border:1px solid currentColor;border-radius:10px; }
.wx-callback { padding:14px 16px;border:1px solid var(--line);background:var(--surface-2);border-radius:12px;min-width:0; }
.wx-callback code { user-select:all;display:block;font-size:13px;color:var(--settings-accent);line-height:1.6;overflow-wrap:anywhere;margin:6px 0; }
.wx-channel { padding:0;margin:0;min-width:0;border:0; }
.wx-channel label { margin-top:16px; }
.wx-channel input { font-weight:400; }
.wx-error[role=alert] { scroll-margin-block:84px; }
.wx-error[role=alert]:focus-visible { outline:2px solid var(--settings-accent);outline-offset:4px; }
.wx-body .wx-error, .wx-channel .settings-field small.wx-error { color:var(--red,#c43b3b);font-size:13px;line-height:1.6;overflow-wrap:anywhere; }
@media(max-width:850px) {
  .wx-channel + .wx-channel legend { width:100%;border-top:1px solid var(--line);padding-top:20px; }
  .wx-channels { gap:24px; }
}
@media(max-width:560px) {
  .wx-option { flex-direction:column;align-items:stretch;gap:4px; }
  .wx-toggle { justify-content:space-between; }
  .wx-body { gap:18px; }
}
</style>
