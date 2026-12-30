<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ChevronsRight, RefreshCw, X } from 'lucide';
import { ToolIcon } from './workspace';
import { apiError } from './i18n.js';

type Puzzle = { challengeId: string, background: string, piece: string, maxX: number };
type Proof = { sliderChallengeId: string, sliderX: number };
type Attempt = {
  purpose: 'login' | 'verification_code' | 'wechat_binding' | 'email_link', binding: string,
  send: (proof: Proof, signal: AbortSignal) => Promise<Response>, finish: (response: Response | null) => void,
  fail: (error: unknown) => void
};
const { t } = useI18n({ useScope: 'global' });
const dialog = ref<HTMLDialogElement>();
const range = ref<HTMLInputElement>();
const reload = ref<HTMLButtonElement>();
const puzzle = ref<Puzzle>();
const position = ref(0);
const message = ref('');
const loading = ref(false);
const submitting = ref(false);
let current: Attempt | undefined;
let request: AbortController | undefined;
let sending: AbortController | undefined;
let expires: number | undefined;
let dragging = false;

function clearPuzzle() {
  request?.abort();
  window.clearTimeout(expires);
  dragging = false;
  position.value = 0;
  puzzle.value = undefined;
}
function close() {
  clearPuzzle();
  current = undefined;
  dialog.value?.close();
  submitting.value = loading.value = false;
}
function cancel() {
  const pending = current;
  sending?.abort();
  close();
  pending?.finish(null);
}
function run(purpose: Attempt['purpose'], binding: string, send: Attempt['send']) {
  cancel();
  return new Promise<Response | null>((finish, fail) => {
    current = { purpose, binding, send, finish, fail };
    dialog.value!.showModal();
    void load();
  });
}
async function load(notice = '') {
  const pending = current;
  if (!pending || submitting.value) return;
  clearPuzzle();
  message.value = notice;
  loading.value = true;
  const issuedAt = Date.now();
  const op = request = new AbortController();
  const timeout = window.setTimeout(() => op.abort(), 12000);
  try {
    const response = await fetch('/api/user/auth/slider-challenges', {
      method: 'POST', cache: 'no-store', signal: op.signal, headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ purpose: pending.purpose, binding: pending.binding })
    });
    const result = await response.json();
    if (!response.ok) throw apiError(result, 'errors.sliderUnavailable');
    if (result?.maxX !== 268 || !result.challengeId || !result.background || !result.piece) throw new Error();
    const images = await Promise.all([result.background, result.piece].map(async data => {
      const image = new Image();
      image.src = 'data:image/png;base64,' + data;
      await image.decode();
      return image.src;
    }));
    if (pending !== current || request !== op) return;
    puzzle.value = { ...result, background: images[0], piece: images[1] };
    expires = window.setTimeout(() => {
      if (submitting.value || pending !== current) return;
      clearPuzzle();
      message.value = 'errors.sliderExpired';
      void nextTick(() => reload.value?.focus());
    }, Math.max(0, issuedAt + 120000 - Date.now()));
  } catch (error) {
    if (pending === current && request === op) message.value = (error as { messageKey?: string })?.messageKey || 'errors.sliderUnavailable';
  } finally {
    window.clearTimeout(timeout);
    if (pending === current && request === op) {
      loading.value = false;
      await nextTick();
      if (pending === current) (puzzle.value ? range : reload).value?.focus({ preventScroll: true });
    }
  }
}
async function submit() {
  const pending = current;
  if (!pending || !puzzle.value || submitting.value || !position.value) return;
  submitting.value = true;
  message.value = '';
  const op = sending = new AbortController();
  const timeout = window.setTimeout(() => op.abort(), 30000);
  try {
    const result = await pending.send({ sliderChallengeId: puzzle.value.challengeId, sliderX: position.value }, op.signal);
    if (pending !== current) return;
    if (result.status === 400 && (await result.clone().json().catch(() => null))?.messageKey === 'errors.sliderInvalid') {
      if (pending !== current) return;
      submitting.value = false;
      return void load('errors.sliderInvalid');
    }
    close();
    pending.finish(result);
  } catch (error) {
    if (pending !== current) return;
    close();
    pending.fail(error);
  } finally {
    window.clearTimeout(timeout);
    if (sending === op) sending = undefined;
  }
}
function release() {
  if (dragging) { dragging = false; void submit(); }
}
onBeforeUnmount(cancel);
defineExpose({ run, cancel });
</script>

<template>
  <dialog ref="dialog" class="slider-modal" aria-labelledby="slider-title" aria-describedby="slider-help"
          @cancel.prevent="!submitting && cancel()" @click.self="!submitting && cancel()">
    <section>
      <header>
        <h2 id="slider-title">{{ t('auth.sliderTitle') }}</h2>
        <button type="button" class="icon-btn" :disabled="submitting" :aria-label="t('common.close')" @click="cancel"><ToolIcon :icon="X" /></button>
      </header>
      <p id="slider-help">{{ t('auth.sliderHelp') }}</p>
      <div class="slider-scene" :aria-busy="loading">
        <template v-if="puzzle">
          <img :src="puzzle.background" alt="" draggable="false">
          <img class="slider-piece" :src="puzzle.piece" alt="" draggable="false" :style="{ left: (position / 320 * 100) + '%' }">
        </template>
        <span v-else>{{ t(loading ? 'common.loading' : 'auth.sliderReload') }}</span>
      </div>
      <div class="slider-track" :class="{ inactive: !puzzle || submitting }">
        <div class="slider-progress" :style="{ width: (100 * position / 268) + '%' }">
          <span class="slider-knob"><ToolIcon :icon="ChevronsRight" /></span>
        </div>
        <input ref="range" v-model.number="position" type="range" min="0" max="268" step="1"
               :aria-label="t('auth.sliderRangeLabel')" aria-describedby="slider-help slider-status"
               :disabled="!puzzle || submitting" @keydown.enter.prevent="submit"
               @pointerdown="dragging = true" @pointercancel="dragging = false" @pointerup="release">
      </div>
      <div id="slider-status" aria-live="polite" role="status" :class="{ error: message }">
        {{ submitting ? t('auth.sliderChecking') : message ? t(message) : t('auth.sliderKeyboard') }}
      </div>
      <footer>
        <button ref="reload" type="button" class="text-link" :disabled="loading || submitting" @click="load()">
          <ToolIcon :icon="RefreshCw" />{{ t('auth.sliderRefresh') }}
        </button>
        <button type="button" class="action-btn primary" :disabled="!puzzle || !position || submitting" @click="submit">{{ t('auth.sliderConfirm') }}</button>
      </footer>
    </section>
  </dialog>
</template>

<style scoped>
.slider-modal { width: min(368px, 100% - 28px); max-width: none; max-height: calc(100dvh - 24px - env(safe-area-inset-bottom)); margin: auto; padding: 0; overflow: auto; overscroll-behavior: contain; color: var(--text); background: var(--surface); border: 1px solid var(--border); border-radius: 16px; box-shadow: 0 18px 72px #041a2440; }
.slider-modal::backdrop { background: rgb(7 19 25 / 48%); backdrop-filter: blur(3px); }
.slider-modal section { padding: 12px 22px 18px; }
header, footer { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
h2 { margin: 0; font-size: 18px; font-weight: 600; }
button.icon-btn { width: 44px; height: 44px; margin-right: -10px; }
header svg, footer svg { height: 18px; width: 18px; flex: none; }
p, #slider-status { margin: 0 0 14px; color: var(--muted); font-size: 13px; line-height: 1.5; overflow-wrap: anywhere; }
.slider-scene { position: relative; display: grid; place-items: center; aspect-ratio: 320 / 164; background: var(--surface-strong); color: var(--muted); overflow: hidden; border-radius: 10px; user-select: none; }
.slider-scene img { position: absolute; inset: 0; width: 100%; height: 100%; pointer-events: none; }
.slider-scene .slider-piece { width: 16.25%; filter: drop-shadow(1px 2px 3px #07192390); }
.slider-track { position: relative; height: 46px; background: var(--surface-strong); border-radius: var(--radius); margin: 14px 0 8px; padding-right: 46px; box-shadow: inset 0 0 0 1px var(--border); }
.slider-track:focus-within { outline: 2px solid var(--primary); outline-offset: 2px; }
.slider-track.inactive { opacity: .6; }
.slider-progress { position: relative; height: 100%; background: var(--primary-soft); border-radius: var(--radius) 0 0 var(--radius); }
.slider-knob { position: absolute; left: 100%; display: grid; place-items: center; width: 46px; height: 46px; border-radius: var(--radius); color: white; background: var(--primary); }
input[type=range] { position: absolute; inset: 0; width: 100%; height: 100%; padding: 0; margin: 0; border: 0; opacity: 0; appearance: none; cursor: grab; touch-action: none; }
input[type=range]:active { cursor: grabbing; }
input::-webkit-slider-thumb { appearance: none; width: 46px; height: 46px; }
input::-moz-range-thumb { width: 46px; height: 46px; border: none; }
#slider-status { font-size: 12px; min-height: 18px; margin-bottom: 10px; }
#slider-status.error { color: var(--danger); }
footer button { min-height: 44px; }
footer .text-link { display: inline-flex; align-items: center; gap: 6px; background: none; border: 0; padding: 0; color: var(--text); cursor: pointer; }
footer .action-btn { min-width: 104px; }
footer .action-btn:disabled { background: var(--disabled-bg); color: var(--muted); cursor: not-allowed; }
@media (max-width: 340px) {
  footer .action-btn { min-width: 80px; padding-inline: 10px; }
}
@media (max-width: 380px), (max-height: 480px) {
  .slider-modal section { padding: 6px 14px 12px; }
  p, #slider-status { margin-bottom: 8px; }
  .slider-track { margin-top: 9px; }
}
@media (max-height: 400px) and (min-width: 540px) {
  .slider-modal { width: min(524px, 100% - 24px); }
  .slider-modal section { display: grid; grid-template-columns: minmax(0, 1fr) 196px; gap: 10px 16px; align-items: center; }
  header { grid-area: 1 / 1 / 2 / 3; }
  .slider-scene { grid-area: 2 / 1 / 4 / 2; }
  .slider-track { grid-area: 4 / 1; margin: 0; }
  footer { grid-area: 4 / 2; }
  footer .action-btn { min-width: 76px; padding-inline: 10px; }
  footer .text-link { white-space: nowrap; }
}
</style>
