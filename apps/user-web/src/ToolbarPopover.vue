<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref, useId } from 'vue';

const props = defineProps<{
  name: string; label: string; menu?: boolean; direct?: () => boolean;
}>();
const anchor = ref<HTMLButtonElement>();
const panel = ref<HTMLElement>();
const open = ref(false);
const id = useId();
let events: AbortController | undefined;
let observer: ResizeObserver | undefined;

function close(returnFocus = true) {
  open.value = false;
  observer?.disconnect();
  events?.abort();
  if (returnFocus) anchor.value?.focus({ preventScroll: true });
}
onBeforeUnmount(() => close(false));

function place() {
  const button = anchor.value, box = panel.value;
  if (!button || !box) return;
  const rect = button.getBoundingClientRect();
  if (!rect.width) { close(false); return; }
  const view = window.visualViewport;
  const start = (view?.offsetTop || 0) + 10;
  const nav = document.getElementById('primaryNav')?.getBoundingClientRect();
  const maxY = start + (view?.height || window.innerHeight) - 20;
  const end = nav?.width === window.innerWidth && nav.top > start + 120 ? Math.min(nav.top - 8, maxY) : maxY;
  const left = (view?.offsetLeft || 0) + 10;
  const width = (view?.width || document.documentElement.clientWidth) - 20;
  const below = end - rect.bottom - 6, above = rect.top - start - 6;
  const minimum = props.name === 'weather' ? 360 : 165;
  const up = below < minimum && above > below;
  const floating = Math.max(above, below) < minimum;
  box.style.maxWidth = width + 'px';
  box.style.maxHeight = Math.max(0, floating ? end - start : up ? above : below) + 'px';
  box.style.left = Math.max(left, Math.min(rect.right - box.offsetWidth, left + width - box.offsetWidth)) + 'px';
  const top = floating ? start + (end - start - box.offsetHeight) / 2
    : up ? rect.top - 6 - box.offsetHeight : rect.bottom + 6;
  box.style.top = Math.max(start, Math.min(top, end - box.offsetHeight)) + 'px';
}

async function show() {
  if (open.value) { close(); return; }
  if (props.direct?.()) return;
  open.value = true;
  await nextTick();
  if (!panel.value || !open.value) return;
  place();
  const outside = (event: Event) => {
    if (!panel.value?.contains(event.target as Node) && !anchor.value?.contains(event.target as Node)) close(false);
  };
  events = new AbortController();
  const options = { signal: events.signal, capture: true };
  document.addEventListener('pointerdown', outside, options);
  document.addEventListener('focusin', outside, options);
  window.addEventListener('hashchange', () => close(false), options);
  window.addEventListener('resize', place, options);
  window.addEventListener('scroll', place, options);
  window.visualViewport?.addEventListener('resize', place, options);
  window.visualViewport?.addEventListener('scroll', place, options);
  observer = new ResizeObserver(place);
  observer.observe(panel.value);
  const target = panel.value.querySelector<HTMLElement>('[aria-checked="true"],[data-initial-focus]');
  (target || panel.value).focus({ preventScroll: true });
}

function key(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    event.preventDefault();
    event.stopPropagation();
    close();
    return;
  }
  const options = [...panel.value!.querySelectorAll<HTMLElement>('button:enabled, input:enabled, a[href]')];
  const index = options.indexOf(document.activeElement as HTMLElement);
  if (event.key === 'Tab') {
    if (props.menu) { close(); return; }
    if (event.shiftKey && index <= 0) { event.preventDefault(); options.at(-1)?.focus(); }
    else if (!event.shiftKey && index === options.length - 1) { event.preventDefault(); options[0]?.focus(); }
    return;
  }
  if (!props.menu) return;
  const positions: Record<string, number> = { ArrowDown: index + 1, ArrowUp: index - 1, Home: 0, End: options.length - 1 };
  const next = positions[event.key];
  if (next !== undefined) {
    event.preventDefault();
    options[(next + options.length) % options.length]?.focus();
  }
}
</script>

<template>
  <button ref="anchor" class="workspace-trigger" :class="name + '-trigger'" type="button" :title="label"
          :aria-label="label" :aria-expanded="open" :aria-haspopup="menu ? 'menu' : 'dialog'"
          :aria-controls="open ? id : undefined" @click="show" @keydown.down.prevent="show">
    <slot name="trigger" />
  </button>
  <Teleport to="body">
    <div v-if="open" :id="id" ref="panel" class="workspace-popover" :class="name + '-menu'"
         :role="menu ? 'menu' : 'dialog'" :aria-label="label" tabindex="-1" @keydown="key">
      <slot :close="close" />
    </div>
  </Teleport>
</template>
