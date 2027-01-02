<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import { Check, X } from 'lucide';
import { ToolIcon } from './workspace';
import zh from './locales/agreements.zh-CN.json';
import en from './locales/agreements.en.json';

const { t, locale } = useI18n({ useScope: 'global' });
const edition = '2027-01-02';
const versions = ['terms','privacy','ai'].map(id => id + ':' + edition);
const documents = computed(() => locale.value === 'en' ? en : zh);
const dialog = ref<HTMLDialogElement>();
const page = ref<HTMLElement>();
const selected = ref(0);
const current = computed(() => documents.value[selected.value]);
const completed = ref(new Set<number>());
const positions = new Map<number,number>();
const guided = ref(false);
const ready = () => completed.value.size === versions.length;
const unread = () => versions.findIndex((_, i) => !completed.value.has(i));
const valid = computed(() => current.value?.title && current.value.blocks.length > 0 &&
  current.value.blocks.every(line => line.trim().length > 0));
let observer: ResizeObserver | undefined;
let returnTo: HTMLElement | undefined;

function measure() {
  const el = page.value;
  if (!dialog.value?.open || !valid.value || !el || el.clientHeight < 1 ||
      el.id !== 'reader-page-' + selected.value) return;
  positions.set(selected.value, el.scrollTop);
  if (el.scrollTop + el.clientHeight >= el.scrollHeight - 2) completed.value.add(selected.value);
}
async function select(index: number, opening = false) {
  if (!documents.value[index]) return;
  if (!opening && index !== selected.value) measure();
  observer?.disconnect();
  selected.value = index;
  await nextTick();
  if (index !== selected.value || !dialog.value?.open || !page.value) return;
  page.value.scrollTop = positions.get(index) || 0;
  dialog.value.querySelector<HTMLElement>('[aria-selected="true"]')?.focus({preventScroll:true});
  observer ??= new ResizeObserver(measure);
  observer.observe(page.value);
  measure();
}
function open(index: number, prompt = false) {
  guided.value = prompt;
  returnTo = document.activeElement instanceof HTMLElement ? document.activeElement : undefined;
  if (!dialog.value?.open) dialog.value?.showModal();
  select(index, true);
}
function close() {
  measure();
  observer?.disconnect();
  dialog.value?.close();
  returnTo?.focus({preventScroll:true});
  returnTo = undefined;
}
function reset() {
  if (dialog.value?.open) close();
  completed.value.clear();
  positions.clear();
  if (page.value) page.value.scrollTop = 0;
  guided.value = false;
  const box = document.getElementById('agreement') as HTMLInputElement | null;
  if (box) box.checked = false;
}
function guard(event: MouseEvent) {
  if (ready()) return;
  event.preventDefault();
  open(unread(), true);
}
function navigate(event: KeyboardEvent) {
  const count = versions.length;
  const target = ({ ArrowRight:(selected.value + 1) % count, ArrowLeft:(selected.value + count - 1) % count,
    Home:0, End:count - 1 } as Record<string,number>)[event.key];
  if (target === undefined) return;
  event.preventDefault();
  select(target);
}
function trap(event: KeyboardEvent) {
  const nodes = dialog.value?.querySelectorAll<HTMLElement>('button:enabled:not([tabindex="-1"]),[role="tabpanel"]');
  if (!nodes?.length) return;
  const first = nodes[0], last = nodes[nodes.length-1];
  if (document.activeElement === (event.shiftKey ? first : last)) {
    event.preventDefault();
    (event.shiftKey ? last : first).focus();
  }
}
watch(locale,reset);
onBeforeUnmount(() => observer?.disconnect());
defineExpose({open, guard, reset, ready, versions});
</script>

<template>
  <dialog ref="dialog" class="registration-reader" aria-labelledby="legalTitle" @cancel.prevent="close"
          @click.self="close" @keydown.tab="trap">
    <section class="reader-frame">
      <header>
        <h2 id="legalTitle">{{ t('legal.title') }}</h2>
        <button type="button" class="icon-btn" :aria-label="t('legal.close')" @click="close"><ToolIcon :icon="X" /></button>
      </header>
      <div class="reader-tabs" role="tablist" :aria-label="t('legal.title')" @keydown="navigate">
        <button v-for="(doc,i) in documents" :key="i" type="button" role="tab" :id="'reader-tab-'+i"
                :aria-selected="selected === i" :aria-controls="selected === i ? 'reader-page-'+i : undefined"
                :tabindex="selected === i ? 0 : -1" @click="select(i)">
          <span>{{ doc.title }}</span>
          <span v-if="completed.has(i)" class="is-read" :aria-label="t('legal.read')"><ToolIcon :icon="Check"/></span>
        </button>
      </div>
      <article ref="page" :key="selected" :id="'reader-page-'+selected" :aria-labelledby="'reader-tab-'+selected"
               tabindex="0" role="tabpanel" @scroll="measure">
        <template v-if="valid">
          <h3>{{ current.title }}</h3>
          <div class="reader-date">{{ t('legal.edition', {p0:edition}) }}</div>
          <template v-for="(block,i) in current.blocks" :key="i">
            <h4 v-if="block.startsWith('### ')">{{ block.slice(4) }}</h4>
            <p v-else :class="{intro:i===0}">
              <template v-for="(piece,index) in block.split('**')" :key="index">
                <strong v-if="index % 2">{{ piece }}</strong><template v-else>{{ piece }}</template>
              </template>
            </p>
          </template>
        </template>
        <p v-else role="alert">{{ t('legal.unavailable') }}</p>
      </article>
      <footer>
        <div role="status">
          <b>{{ t('legal.progress', {p0:completed.size}) }}</b>
          <span>{{ ready() ? t('legal.returnHint') : guided ? t('legal.readFirst') : t('legal.scroll') }}</span>
        </div>
        <button type="button" class="action-btn primary" :disabled="!ready() && !completed.has(selected)"
                @click="ready() ? close() : select(unread())">{{ t(ready() ? 'legal.return' : 'legal.next') }}</button>
      </footer>
    </section>
  </dialog>
</template>

<style scoped>
.registration-reader {
  --accent: color-mix(in srgb, var(--primary) 76%, var(--text));
  width: min(720px, 100% - 40px); height: min(780px, 90dvh); margin: auto; padding: 0;
  border: 1px solid var(--border); border-radius: 16px; background: var(--surface); color: var(--text);
  max-width: none; max-height: none; box-shadow: 0 28px 90px #0003; overflow: hidden;
}
.registration-reader::backdrop { background: #090d1299; }
.reader-frame { display: grid; grid-template-rows: auto auto minmax(0,1fr) auto; height: 100%; overflow-wrap: anywhere; }
header, footer { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 16px 24px; }
header { padding-block: 14px 10px; }
h2 { margin: 0; font-size: 18px; }
.reader-tabs { display: flex; gap: 20px; padding: 0 24px; border-bottom: 1px solid var(--border); }
.reader-tabs button {
  display: flex; justify-content: center; align-items: center; gap: 5px; min-height: 46px; border: 0;
  background: none; border-bottom: 2px solid transparent; padding: 6px 2px; cursor: pointer; color: var(--muted);
}
.reader-tabs button[aria-selected=true] { color: var(--accent); border-color: currentColor; font-weight: 600; }
.reader-tabs button:hover { color: var(--text); }
.is-read { display: inline-flex; color: var(--accent); }
.is-read :deep(svg) { width: 15px; height: 15px; stroke-width: 2.6; }
article { min-width: 0; padding: 24px 26px 30px; overflow: auto; overscroll-behavior: contain; font-size: 15px; line-height: 1.8; }
article:focus-visible, .reader-tabs button:focus-visible { outline: 2px solid var(--primary); outline-offset: -3px; }
h3 { font-size: 22px; margin: 0; }
.reader-date { color: var(--muted); font-size: 13px; }
h4 { font-size: 16px; margin: 24px 0 8px; }
p { margin: 8px 0 12px; color: color-mix(in srgb,var(--text) 82%, var(--muted)); }
strong { color: var(--text); }
.intro { margin: 18px 0; background: var(--primary-soft); border-radius: 10px; padding: 14px 16px; }
footer { border-top: 1px solid var(--border); }
footer b, footer span { display: block; }
footer span { margin-top: 3px; font-size: 12px; line-height: 1.45; color: var(--muted); }
footer button:disabled { opacity: .52; cursor: not-allowed; }
footer button { min-height: 40px; max-width: 46%; flex-shrink: 0; white-space: normal; height: auto; }
@media (max-width: 580px) {
  .registration-reader { width: 100%; height: 100dvh; border: 0; border-radius: 0; }
  header { padding: calc(10px + env(safe-area-inset-top)) 16px 2px; }
  .reader-tabs { padding: 0 12px; gap: 8px; justify-content: space-between; font-size: 13px; }
  .reader-tabs button { gap: 2px; }
  article { padding: 16px; }
  footer { padding: 12px 16px calc(12px + env(safe-area-inset-bottom)); }
  footer button { padding: 8px 12px; }
}
@media (max-height: 450px) {
  header, footer { padding-block: 4px; }
  .reader-tabs button { min-height: 32px; }
  footer span { display: inline; margin-left: 6px; }
}
</style>
