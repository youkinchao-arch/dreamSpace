<script setup lang="ts">
import { nextTick, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { Check, Copy, Share2, X } from 'lucide';
import { ToolIcon } from './workspace';
import { shareAction, shareLink } from './inspiration-share.js';

const { t } = useI18n({ useScope: 'global' });
const dialog = ref<HTMLDialogElement>();
const field = ref<HTMLInputElement>();
const link = ref('');
const nativeShare = typeof navigator.share === 'function';
const status = ref('');
const busy = ref(false);
let revision = 0;
function close() {
  revision++;
  dialog.value?.close();
  busy.value = false;
  status.value = link.value = '';
}
async function open(id: string) {
  close();
  link.value = shareLink(location.origin, id) || '';
  if (!link.value) return;
  const current = revision;
  await nextTick();
  if (current === revision) dialog.value?.showModal();
}
async function act(system = false) {
  if (busy.value || !link.value) return;
  const current = revision;
  busy.value = true;
  const outcome = await shareAction(navigator, link.value, system);
  if (current !== revision) return;
  busy.value = false;
  status.value = outcome;
  if (outcome === 'manual') {
    field.value?.focus();
    field.value?.select();
  }
}
defineExpose({ open, close });
</script>

<template>
  <dialog ref="dialog" class="artwork-share" aria-labelledby="artwork-share-title" @click.self="close" @cancel.prevent="close">
    <section>
      <header>
        <h2 id="artwork-share-title">{{ t('share.title') }}</h2>
        <button type="button" class="icon-btn" :aria-label="t('common.close')" @click="close"><ToolIcon :icon="X" /></button>
      </header>
      <p>{{ t('share.public') }}</p>
      <input ref="field" class="form-input" :value="link" :aria-label="t('share.link')" readonly @click="field?.select()" @focus="field?.select()">
      <footer>
        <button type="button" class="action-btn primary" :disabled="busy" autofocus @click="act()">
          <ToolIcon :icon="status === 'copied' ? Check : Copy" />
          <span aria-live="polite">{{ t(status === 'copied' ? 'share.copied' : 'share.copy') }}</span>
        </button>
        <button v-if="nativeShare" type="button" class="action-btn" :disabled="busy" @click="act(true)">
          <ToolIcon :icon="Share2" />{{ t('share.system') }}
        </button>
      </footer>
      <p v-if="status === 'manual'" role="status">{{ t('share.manual') }}</p>
    </section>
  </dialog>
</template>

<style scoped>
.artwork-share { width: min(416px, 100% - 28px); max-width: none; max-height: calc(100dvh - 32px); overflow: auto; margin: auto; padding: 0; color: var(--text); background: var(--surface); border: 1px solid var(--border); border-radius: 16px; box-shadow: 0 18px 72px #041a2440; }
.artwork-share::backdrop { background: rgb(7 19 25 / 48%); backdrop-filter: blur(3px); }
.artwork-share section { padding: 12px 20px 20px; }
header, footer { display: flex; align-items: center; gap: 10px; justify-content: space-between; }
h2 { font-size: 18px; margin: 0; }
p { color: var(--muted); font-size: 13px; line-height: 1.6; margin: 4px 0 16px; }
button.icon-btn { width: 44px; height: 44px; margin-right: -10px; }
svg { width: 17px; height: 17px; flex: none; }
input { background: var(--surface-strong); text-overflow: ellipsis; }
footer { margin-top: 16px; flex-wrap: wrap; }
footer button { flex: 1 1 115px; min-height: 44px; padding: 0 8px; }
footer + p { margin: 12px 0 0; }
</style>
