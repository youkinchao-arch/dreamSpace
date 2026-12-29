<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { Check, Copy, X } from 'lucide';
import { ToolIcon } from './workspace';
import { invitationLink, nextBeijingDay, rewardClient, rewardStatusChanged } from './rewards.js';
import { shareAction } from './inspiration-share.js';

import type { RewardStatus as Status } from '../../../packages/api-contract/src/index';
const { t, locale } = useI18n({ useScope:'global' });
type Operation = 'status' | 'invitation' | 'checkin';
type Account = { state:{ loggedIn:boolean; authToken:string }; onUnauthorized:()=>void; refreshBalance:()=>Promise<void> };
const status = ref<Status>();
const busy = ref<Operation>();
const acting = computed(() => busy.value === 'checkin' || busy.value === 'invitation');
const issue = ref('');
const inviteButton = ref<HTMLButtonElement>();
const dialog = ref<HTMLDialogElement>();
const codeField = ref<HTMLInputElement>();
const linkField = ref<HTMLInputElement>();
const code = ref('');
const link = computed(() => invitationLink(location.origin, code.value));
const copyStatus = ref('');
const copying = ref(false);
const received = computed(() => status.value?.receivedToday || 0);
const amount = (n:number) => n.toLocaleString(locale.value);
const shown = (n:number) => n ? '+' + amount(n) : t('rewards.paused');
let client:ReturnType<typeof rewardClient>|undefined;
let account:Account|undefined;
let clock:number|undefined;
let revision = 0;
let needsBalance = false;

function dismiss(restoreFocus = true) {
  revision++;
  dialog.value?.close();
  code.value = copyStatus.value = '';
  copying.value = false;
  if (restoreFocus) inviteButton.value?.focus({ preventScroll:true });
}
function close() {
  dismiss(false);
  window.clearTimeout(clock);
  client?.close();
  client = undefined;
  account = undefined;
  status.value = busy.value = undefined;
  issue.value = '';
  needsBalance = false;
}
function schedule() {
  window.clearTimeout(clock);
  if (client && !document.hidden) clock = window.setTimeout(refresh, Math.min(60000, nextBeijingDay()));
}
function refresh() {
  if (document.hidden || !client || busy.value) return;
  void run('status');
}
function returned() {
  if (!document.hidden && client) {
    needsBalance = true;
    refresh();
  }
}
async function run(action:Operation) {
  if (!client || acting.value || (action === 'status' && busy.value)) return;
  if (action === 'checkin' && (!status.value?.checkinPoints || received.value)) return;
  const active = client;
  busy.value = action;
  const uncertain = issue.value === 'rewards.uncertain';
  try {
    const result = await active.run(action);
    if (active !== client || busy.value !== action || !result) return;
    issue.value = '';
    if (action === 'invitation') {
      if (status.value) status.value.invitePoints = result.invitePoints;
      code.value = result.code;
      await nextTick();
      if (active === client && code.value) dialog.value?.showModal();
    } else {
      const changed = rewardStatusChanged(status.value, result);
      status.value = result;
      if (action === 'status' && (uncertain || needsBalance || changed)) {
        needsBalance = false;
        void account?.refreshBalance();
      }
    }
  } catch {
    if (active === client && busy.value === action) issue.value = action === 'checkin' || uncertain ? 'rewards.uncertain' : 'rewards.failed';
  } finally {
    if (active === client && busy.value === action) {
      busy.value = undefined;
      schedule();
    }
  }
}
function open(options:Account) {
  close();
  account = options;
  client = rewardClient(options);
  void run('status');
}
async function copy(which:'code'|'link') {
  if (!code.value || copying.value) return;
  const current = revision;
  copying.value = true;
  const isCode = which === 'code';
  const result = await shareAction(navigator, isCode ? code.value : link.value, false);
  if (current !== revision) return;
  copying.value = false;
  copyStatus.value = (isCode ? 'rewards.' : 'share.') + result;
  if (result === 'manual') {
    const field = isCode ? codeField.value : linkField.value;
    field?.focus();
    field?.select();
  }
}
onMounted(() => {
  document.addEventListener('visibilitychange', returned);
  window.addEventListener('focus', returned);
});
onBeforeUnmount(() => {
  close();
  document.removeEventListener('visibilitychange', returned);
  window.removeEventListener('focus', returned);
});
defineExpose({ open, close, refresh });
</script>

<template>
  <div class="rewards" :aria-busy="!!busy">
    <div v-if="issue" class="reward-retry" role="status">
      <span>{{ t(issue) }}</span>
      <button type="button" class="text-link" :disabled="!!busy" @click="run('status')">{{ t('common.refresh') }}</button>
    </div>
    <div v-else-if="status" class="reward-actions">
      <button type="button" :disabled="!!received || !status.checkinPoints" :aria-disabled="acting || !!received || !status.checkinPoints"
              :title="t('rewards.daily')" aria-describedby="reward-help" @click="run('checkin')">
        <span>{{ t(busy === 'checkin' ? 'rewards.checking' : received ? 'rewards.checked' : 'rewards.checkin') }}</span>
        <strong :class="{ muted: received || !status.checkinPoints }">{{ shown(received || status.checkinPoints) }}</strong>
      </button>
      <button ref="inviteButton" type="button" :aria-disabled="acting" aria-haspopup="dialog" @click="run('invitation')">
        <span>{{ t(busy === 'invitation' ? 'common.loading' : 'rewards.invite') }}</span>
        <strong :class="{ muted: !status.invitePoints }">{{ shown(status.invitePoints) }}</strong>
      </button>
      <span class="reward-sr" id="reward-help">{{ t('rewards.daily') }}</span>
      <span class="reward-sr" aria-live="polite">{{ received ? t('rewards.earned', {p0:amount(received)}) : '' }}</span>
    </div>
    <div v-else class="reward-loading" role="status">{{ t('common.loading') }}</div>
    <dialog ref="dialog" aria-labelledby="reward-invite-title" @click.self="dismiss()" @cancel.prevent="dismiss()">
      <section>
        <header>
          <h2 id="reward-invite-title">{{ t('rewards.invite') }}</h2>
          <button type="button" class="icon-btn" :aria-label="t('common.close')" @click="dismiss()"><ToolIcon :icon="X" /></button>
        </header>
        <p>{{ status?.invitePoints ? t('rewards.inviteHint', {p0:amount(status.invitePoints)}) : t('rewards.invitePaused') }}</p>
        <label for="reward-code">{{ t('rewards.code') }}</label>
        <div class="invite-code">
          <input ref="codeField" id="reward-code" readonly :value="code" @click="codeField?.select()" @focus="codeField?.select()" />
          <button class="icon-btn" :disabled="copying" :aria-label="t('rewards.copyCode')" :title="t('rewards.copyCode')" type="button" @click="copy('code')">
            <ToolIcon :icon="copyStatus === 'rewards.copied' ? Check : Copy" />
          </button>
        </div>
        <label for="reward-link">{{ t('rewards.link') }}</label>
        <input ref="linkField" id="reward-link" class="form-input" :value="link" readonly @click="linkField?.select()" @focus="linkField?.select()" />
        <button class="action-btn primary" type="button" autofocus :disabled="copying" @click="copy('link')">
          <ToolIcon :icon="copyStatus === 'share.copied' ? Check : Copy" />{{ t('share.copy') }}
        </button>
        <p v-if="copyStatus" role="status">{{ t(copyStatus) }}</p>
      </section>
    </dialog>
  </div>
</template>

<style scoped>
.rewards { margin-top: 12px; padding-top: 12px; border-top: 1px solid var(--border); font-size: 13px; }
.reward-actions { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 8px; }
.reward-actions button {
  display: flex; flex-wrap: wrap; align-content: center; justify-content: center; align-items: baseline;
  min-width: 0; gap: 1px 5px; padding: 6px 4px; color: var(--text); background: var(--surface-strong);
  border: 1px solid transparent; border-radius: 8px; font-size: 13px; line-height: 1.45; overflow-wrap: anywhere;
}
.reward-actions button:first-child:enabled { background: var(--primary-soft); }
.reward-actions button:enabled[aria-disabled="false"]:hover { border-color: var(--account-accent); }
.reward-actions strong { color: var(--account-accent); font-weight: 650; }
.reward-actions button[aria-disabled="true"] { cursor: default; }
.reward-actions .muted, .reward-actions button:disabled, .reward-loading { color: var(--muted); }
.reward-retry, .reward-loading { display: flex; align-items: center; justify-content: space-between; gap: 8px; min-height: 44px; }
.reward-retry button { flex: none; }
.reward-sr { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
dialog {
  width: min(416px, 100% - 28px); max-width: none; max-height: calc(100dvh - 32px); overflow: auto;
  margin: auto; padding: 0; color: var(--text); background: var(--surface); border: 1px solid var(--border);
  border-radius: 16px; box-shadow: 0 18px 72px #041a2440; overscroll-behavior: contain;
}
dialog::backdrop { background: rgb(7 19 25 / 48%); backdrop-filter: blur(3px); }
section { padding: 12px 20px 20px; }
header, .invite-code { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
h2 { font-size: 18px; margin: 0; }
p { color: var(--muted); font-size: 13px; line-height: 1.6; margin: 4px 0 16px; }
label { display: block; margin: 16px 0 6px; font-weight: 600; }
button.icon-btn { width: 44px; flex: none; }
header button { margin-right: -10px; }
svg { width: 17px; height: 17px; flex: none; }
.invite-code, #reward-link { background: var(--surface-strong); border: 1px solid var(--border); border-radius: var(--radius); }
#reward-code { min-width: 0; flex: 1; padding-left: 12px; background: transparent; border: 0; font: 600 16px monospace; letter-spacing: 1px; color: var(--account-accent); }
#reward-link { text-overflow: ellipsis; }
.primary { width: 100%; margin-top: 18px; }
.primary + p { margin: 12px 0 0; text-align: center; }
@media (max-width: 720px) {
  .rewards { margin-top: 8px; padding-top: 8px; }
  #reward-code { letter-spacing: .5px; }
}
</style>
