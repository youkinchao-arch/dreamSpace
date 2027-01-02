<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { Mail, Server, Send, ShieldCheck, RefreshCw, Save, RotateCcw, Eye, CheckCircle2, AlertCircle, Code2 } from 'lucide-vue-next';
import { AdminApiError, type createAdminApi, type MailSettings, type MailSettingsInput, type MailTemplateInput } from '../admin-api';

const props = defineProps<{api:ReturnType<typeof createAdminApi>;canWrite:boolean}>();
const smtp = reactive<MailSettingsInput>({host:'',port:587,username:'',password:'',fromEmail:'',fromName:'梦貘 AI',tlsMode:'starttls'});
const savedSmtp = ref('');
const passwordConfigured = ref(false);
const updatedAt = ref('');
const languages = ['zh-CN', 'en'] as const;
const language = ref<'zh-CN'|'en'>('zh-CN');
const drafts = reactive<Record<string,MailTemplateInput>>({'zh-CN':{subject:'',htmlBody:''},en:{subject:'',htmlBody:''}});
const savedTemplates = reactive<Record<string,string>>({'zh-CN':'',en:''});
const template = computed(() => drafts[language.value]);
const templateDirty = computed(() => JSON.stringify(template.value) !== savedTemplates[language.value]);
const smtpDirty = computed(() => !!savedSmtp.value && JSON.stringify(smtp) !== savedSmtp.value);
const dirty = computed(() => smtpDirty.value || languages.some(lang => savedTemplates[lang] && JSON.stringify(drafts[lang]) !== savedTemplates[lang]));
const loading = ref(true);
const loaded = ref(false);
const loadError = ref('');
const busy = ref('');
const smtpError = ref('');
const templateError = ref('');
const smtpNotice = ref('');
const templateNotice = ref('');
const connectionResult = ref('');
const connectionFor = ref('');
const recipient = ref('');
const testResult = ref('');
const testError = ref('');
const previewTick = ref(0);
const restoreDialog = ref<HTMLDialogElement>();
const restoreTrigger = ref<HTMLButtonElement>();
const variables = ['{{site_name}}', '{{code}}', '{{expire_minutes}}'];
const readableTime = computed(() => updatedAt.value ? new Date(updatedAt.value).toLocaleString('zh-CN', {hour12:false}) : '尚未保存');
const smtpReady = computed(() => !!smtp.host.trim() && Number.isInteger(smtp.port) && smtp.port > 0 && smtp.port <= 65535 && !!smtp.fromEmail.trim() && (!smtp.username.trim() || !!smtp.password || passwordConfigured.value));
const verifiedConnection = computed(() => connectionFor.value === JSON.stringify(smtp));
const message = (error:unknown) => error instanceof AdminApiError ? error.message : '服务暂时不可用，请稍后重试。';
const replaceVariables = (source:string) => source.replaceAll('{{site_name}}','梦貘 AI').replaceAll('{{code}}','123456').replaceAll('{{expire_minutes}}','10');
const previewSubject = computed(() => replaceVariables(template.value.subject));
const previewHtml = computed(() => {
  void previewTick.value;
  // A separate opaque document with no scripts, navigation, external content or same-origin access.
  const doc = new DOMParser().parseFromString(replaceVariables(template.value.htmlBody), 'text/html');
  const policy = doc.createElement('meta'); policy.httpEquiv = 'Content-Security-Policy';
  policy.content = "default-src 'none'; style-src 'unsafe-inline'; img-src 'none'; form-action 'none'; base-uri 'none'";
  doc.head.prepend(policy);
  return '<!doctype html>' + doc.documentElement.outerHTML;
});

function acceptSmtp(value:MailSettings) {
  Object.assign(smtp, {host:value.host,port:value.port,username:value.username,password:'',fromEmail:value.fromEmail,fromName:value.fromName,tlsMode:value.tlsMode});
  passwordConfigured.value = value.passwordConfigured; updatedAt.value = value.updatedAt;
  savedSmtp.value = JSON.stringify(smtp);
}
async function load() {
  loading.value = true; loadError.value = ''; loaded.value = false;
  try {
    const [config, zh, en] = await Promise.all([props.api.mailSettings(), props.api.mailTemplate('zh-CN'), props.api.mailTemplate('en')]);
    acceptSmtp(config);
    for (const item of [zh,en]) {
      drafts[item.language] = {subject:item.subject,htmlBody:item.htmlBody};
      savedTemplates[item.language] = JSON.stringify(drafts[item.language]);
    }
    loaded.value = true;
  } catch(error) { loadError.value = message(error); }
  finally { loading.value = false; }
}
async function saveSmtp() {
  if (busy.value || !props.canWrite || !smtpReady.value) return;
  busy.value = 'save-smtp'; smtpError.value = ''; smtpNotice.value = '';
  try { acceptSmtp(await props.api.saveMailSettings({...smtp})); smtpNotice.value = '邮件服务器配置已保存。'; }
  catch(error) { smtpError.value = message(error); }
  finally { busy.value = ''; }
}
async function testConnection() {
  if (busy.value || !props.canWrite || !smtpReady.value) return;
  busy.value = 'connection'; connectionResult.value = ''; smtpError.value = ''; connectionFor.value = '';
  const snapshot = {...smtp};
  try { const result = await props.api.testMailConnection(snapshot); connectionResult.value = result.message; connectionFor.value = JSON.stringify(snapshot); }
  catch(error) { smtpError.value = message(error); }
  finally { busy.value = ''; }
}
async function sendTest() {
  if (busy.value || !props.canWrite || !smtpReady.value) return;
  busy.value = 'send-test'; testError.value = ''; testResult.value = '';
  try {
    const result = await props.api.testMail({settings:{...smtp},recipient:recipient.value.trim(),language:language.value,template:{...template.value}});
    testResult.value = result.message;
  } catch(error) { testError.value = message(error); }
  finally { busy.value = ''; }
}
async function saveTemplate() {
  if (busy.value || !props.canWrite) return;
  busy.value = 'save-template'; templateError.value = ''; templateNotice.value = '';
  const lang = language.value;
  try {
    const result = await props.api.saveMailTemplate(lang,{...drafts[lang]});
    drafts[lang] = {subject:result.subject,htmlBody:result.htmlBody};
    savedTemplates[lang] = JSON.stringify(drafts[lang]);
    templateNotice.value = '当前语言的验证码模板已保存。';
  } catch(error) { templateError.value = message(error); }
  finally { busy.value = ''; }
}
async function restoreTemplate() {
  restoreDialog.value?.close();
  if (busy.value || !props.canWrite) return;
  busy.value = 'restore'; templateError.value = ''; templateNotice.value = '';
  const lang = language.value;
  try { const result = await props.api.restoreMailTemplate(lang); drafts[lang] = {subject:result.subject,htmlBody:result.htmlBody}; templateNotice.value = '默认模板已恢复到编辑区，保存后生效。'; }
  catch(error) { templateError.value = message(error); }
  finally { busy.value = ''; restoreTrigger.value?.focus(); }
}
function canLeave() { return !dirty.value || window.confirm('邮件设置有未保存的修改，确定离开并放弃修改吗？'); }
function beforeUnload(event:BeforeUnloadEvent) { if (dirty.value) { event.preventDefault(); event.returnValue = ''; } }
defineExpose({canLeave});
onMounted(() => { load(); window.addEventListener('beforeunload',beforeUnload); });
onBeforeUnmount(() => { smtp.password = ''; window.removeEventListener('beforeunload',beforeUnload); });
</script>

<template>
  <div class="mail-settings">
    <div v-if="loading" class="settings-state" role="status"><RefreshCw class="settings-spin" aria-hidden="true"/>正在读取邮件配置与模板…</div>
    <div v-else-if="loadError" class="settings-state error-state" role="alert"><AlertCircle aria-hidden="true"/><p>{{ loadError }}</p><button class="btn" @click="load">重新加载</button></div>
    <template v-if="loaded">
      <p v-if="!canWrite" class="settings-readonly"><ShieldCheck aria-hidden="true"/>当前工号具有查看权限，修改与测试需要系统配置写权限。</p>
      <section class="settings-card" aria-labelledby="smtp-title">
        <header class="settings-card-head"><div class="settings-heading"><span class="settings-section-icon"><Server aria-hidden="true"/></span><div><h2 id="smtp-title">SMTP 设置</h2><p>配置用于发送验证码的邮件服务</p></div></div><div class="settings-head-actions"><span class="settings-tag" :class="passwordConfigured ? 'configured' : ''">{{ passwordConfigured ? '凭据已配置' : '待配置' }}</span><button class="btn" type="button" :disabled="!!busy || !canWrite || !smtpReady" @click="testConnection"><RefreshCw class="ui-icon" :class="{'settings-spin':busy==='connection'}" aria-hidden="true"/>{{ busy==='connection' ? '正在连接…' : '测试连接' }}</button></div></header>
        <form @submit.prevent="saveSmtp">
          <fieldset class="settings-body" :disabled="!canWrite || !!busy">
            <div class="settings-form-grid">
              <label class="settings-field">SMTP 主机<input v-model="smtp.host" class="input" required maxlength="255" placeholder="smtp.example.com" autocomplete="off"><small>邮件服务商提供的 SMTP 服务器地址</small></label>
              <label class="settings-field">SMTP 端口<input v-model.number="smtp.port" class="input" type="number" required min="1" max="65535"><small>常见端口：587（STARTTLS）或 465（SSL/TLS）</small></label>
              <label class="settings-field">SMTP 用户名<input v-model="smtp.username" class="input" maxlength="320" placeholder="your-email@example.com" autocomplete="off"><small>通常为完整邮箱地址；无认证中继可留空</small></label>
              <label class="settings-field">SMTP 密码<input v-model="smtp.password" class="input" type="password" maxlength="2048" autocomplete="new-password" :placeholder="passwordConfigured ? '已配置，留空保留现有密码' : '请输入密码或 SMTP 授权码'"><small>{{ passwordConfigured ? '不回显已保存密码，输入新值后保存以替换' : '使用邮件服务商提供的密码或授权码' }}</small></label>
              <label class="settings-field">发件人邮箱<input v-model="smtp.fromEmail" class="input" type="email" required maxlength="320" placeholder="noreply@example.com"><small>须符合邮件服务商允许的发信地址</small></label>
              <label class="settings-field">发件人名称<input v-model="smtp.fromName" class="input" maxlength="120" placeholder="梦貘 AI"><small>展示在收件人的发件人栏</small></label>
            </div>
            <div class="settings-security"><div><strong>连接加密</strong><p>按邮件服务商要求选择连接方式</p></div><select v-model="smtp.tlsMode" class="select" aria-label="SMTP 连接加密方式"><option value="starttls">STARTTLS · 通常使用 587</option><option value="ssl">SSL/TLS · 通常使用 465</option><option value="none">不加密 · 仅用于可信内网中继</option></select></div>
          </fieldset>
          <div class="settings-feedback" aria-live="polite"><p v-if="smtpError" class="settings-error" role="alert"><AlertCircle aria-hidden="true"/>{{ smtpError }}</p><p v-if="smtpNotice" class="settings-success"><CheckCircle2 aria-hidden="true"/>{{ smtpNotice }}</p><p v-if="connectionResult && verifiedConnection" class="settings-success"><CheckCircle2 aria-hidden="true"/>{{ connectionResult }}</p></div>
          <footer class="settings-card-foot"><span>{{ smtpDirty ? '有未保存的配置修改' : `最近保存：${readableTime}` }}</span><button class="btn primary" type="submit" :disabled="!!busy || !canWrite || !smtpReady || !smtpDirty"><Save class="ui-icon" aria-hidden="true"/>{{ busy==='save-smtp' ? '保存中…' : '保存 SMTP 配置' }}</button></footer>
        </form>
      </section>
      <section class="settings-card" aria-labelledby="template-title">
        <header class="settings-card-head"><div class="settings-heading"><span class="settings-section-icon"><Code2 aria-hidden="true"/></span><div><h2 id="template-title">邮件模板</h2><p>自定义验证码邮件主题与 HTML 内容</p></div></div><div class="settings-head-actions"><button class="btn" type="button" @click="previewTick++"><Eye class="ui-icon" aria-hidden="true"/>预览 / 刷新</button><button ref="restoreTrigger" class="btn" type="button" :disabled="!!busy || !canWrite" @click="restoreDialog?.showModal()"><RotateCcw class="ui-icon" aria-hidden="true"/>恢复默认模板</button><button class="btn primary" type="button" :disabled="!!busy || !canWrite || !templateDirty" @click="saveTemplate"><Save class="ui-icon" aria-hidden="true"/>{{ busy==='save-template' ? '保存中…' : '保存模板' }}</button></div></header>
        <div class="settings-body">
          <div class="settings-form-grid settings-template-selectors"><label class="settings-field">事件<select class="select" aria-label="邮件事件"><option>邮箱验证码</option></select></label><label class="settings-field">语言<select v-model="language" class="select" :disabled="!!busy" @change="templateError='';templateNotice='' "><option value="zh-CN">中文</option><option value="en">English</option></select></label></div>
          <div class="settings-template-info"><div><strong>邮箱验证码</strong><span class="settings-tag configured">认证安全</span><span class="settings-tag">事务邮件</span></div><p>用于邮箱注册验证码。预览和测试使用示例验证码，不会创建注册账号。</p><div class="settings-variables"><span>支持变量</span><code v-for="item in variables" :key="item">{{ item }}</code></div></div>
          <div class="settings-editor-grid"><div class="settings-editor"><label class="settings-field">主题<input v-model="template.subject" class="input" required maxlength="200" :disabled="!!busy || !canWrite" placeholder="邮件主题"></label><label class="settings-field settings-html-field">HTML 模板<textarea v-model="template.htmlBody" class="input settings-code" required maxlength="40000" spellcheck="false" :disabled="!!busy || !canWrite" aria-describedby="template-help"/></label><small id="template-help" class="settings-help">必须包含验证码变量。支持基础 HTML 与内联样式；不支持脚本、外链、图片或表单。最大 40 KB。</small></div><div class="settings-preview"><header><strong>实时预览</strong><p>{{ previewSubject || '邮件主题' }}</p><small>示例：123456 · 10 分钟有效</small></header><iframe :key="previewTick" title="验证码邮件实时预览" sandbox="" referrerpolicy="no-referrer" :srcdoc="previewHtml"/></div></div>
          <div class="settings-feedback" aria-live="polite"><p v-if="templateError" class="settings-error" role="alert"><AlertCircle aria-hidden="true"/>{{ templateError }}</p><p v-if="templateNotice" class="settings-success"><CheckCircle2 aria-hidden="true"/>{{ templateNotice }}</p><p v-else-if="templateDirty" class="settings-help">当前语言的模板有未保存修改。</p></div>
        </div>
      </section>
      <section class="settings-card" aria-labelledby="test-title"><header class="settings-card-head"><div class="settings-heading"><span class="settings-section-icon"><Send aria-hidden="true"/></span><div><h2 id="test-title">发送测试邮件</h2><p>使用当前 SMTP 表单和 {{ language==='zh-CN' ? '中文' : '英文' }}模板验证实际邮件效果</p></div></div></header><form class="settings-body" @submit.prevent="sendTest"><div class="settings-test-row"><label class="settings-field">收件人邮箱<input v-model="recipient" class="input" type="email" required maxlength="320" placeholder="请输入测试收件邮箱" :disabled="!!busy || !canWrite"></label><button class="btn primary" type="submit" :disabled="!!busy || !canWrite || !smtpReady || !recipient.trim()"><Send class="ui-icon" aria-hidden="true"/>{{ busy==='send-test' ? '正在发送…' : '发送测试邮件' }}</button></div><p class="settings-help">测试不自动保存配置或模板。发送成功表示 SMTP 服务器已接受邮件，请到收件箱确认送达。</p><div class="settings-feedback" aria-live="polite"><p v-if="testError" class="settings-error" role="alert"><AlertCircle aria-hidden="true"/>{{ testError }}</p><p v-if="testResult" class="settings-success"><CheckCircle2 aria-hidden="true"/>{{ testResult }}</p></div></form></section>
    </template>
    <dialog ref="restoreDialog" class="settings-confirm" aria-labelledby="restore-title" @close="restoreTrigger?.focus()"><h2 id="restore-title">恢复默认模板？</h2><p>将替换当前{{ language==='zh-CN' ? '中文' : '英文' }}编辑内容。保存模板后才会生效。</p><div class="actions"><button class="btn" @click="restoreDialog?.close()">取消</button><button class="btn primary" @click="restoreTemplate">恢复到编辑区</button></div></dialog>
  </div>
</template>
