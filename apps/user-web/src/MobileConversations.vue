<script setup lang="ts">
import { computed, nextTick, ref, shallowRef } from 'vue';
import { useI18n } from 'vue-i18n';
import { Check, ChevronDown, MessagesSquare, SquarePen, X } from 'lucide';
import { ToolIcon } from './workspace';

type Entry = { id: string; title: string; updated: string };
type Snapshot = { current: string | null; entries: Entry[]; hasDraft: boolean };
type Controller = {
  available: () => boolean;
  load: () => Promise<Snapshot | null>;
  select: (id: string | null, fresh: boolean) => void;
};

const { t, locale } = useI18n({ useScope: 'global' });
const trigger = ref<HTMLButtonElement>();
const sheet = ref<HTMLDialogElement>();
const title = ref('');
const open = ref(false);
const loading = ref(false);
const snapshot = shallowRef<Snapshot | null>(null);
const history = computed(() => snapshot.value?.entries.filter(item => item.id !== snapshot.value?.current) ?? []);
const formatter = computed(() => new Intl.DateTimeFormat(locale.value, {
  year: 'numeric', month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit', second: '2-digit'
}));
function timestamp(value: string) {
  const time = Date.parse(value);
  return Number.isFinite(time) ? formatter.value.format(time) : '';
}

let controller: Controller;
let revision = 0;
function close(restoreFocus = true) {
  revision++;
  open.value = false;
  snapshot.value = null;
  if (!sheet.value?.open) return;
  sheet.value.close();
  if (restoreFocus) trigger.value?.focus({ preventScroll: true });
}
async function load() {
  const request = ++revision;
  loading.value = true;
  const data = await controller.load();
  // The dialog may have closed, reopened or changed accounts during the request.
  if (request !== revision || !open.value) return;
  snapshot.value = data;
  loading.value = false;
  await nextTick();
  if (request === revision) sheet.value?.querySelector<HTMLButtonElement>('[aria-current], .conversation-retry')?.focus({ preventScroll: true });
}
function show() {
  if (!controller.available() || open.value) return;
  open.value = true;
  sheet.value?.showModal();
  void load();
}
function select(id: string | null, fresh = false) {
  close();
  if (controller.available()) controller.select(id, fresh);
}
function key(event: KeyboardEvent) {
  if (event.isComposing || !sheet.value) return;
  const buttons = [...sheet.value.querySelectorAll<HTMLButtonElement>('button:enabled')];
  const index = buttons.indexOf(document.activeElement as HTMLButtonElement);
  const last = buttons.length - 1;
  const go: Record<string, number> = { Home: 0, End: last, ArrowDown: index + 1, ArrowUp: index - 1 };
  if (event.key === 'Tab') {
    if (event.shiftKey && index <= 0) go.Tab = last;
    if (!event.shiftKey && index === last) go.Tab = 0;
  }
  if (Object.hasOwn(go, event.key)) {
    event.preventDefault();
    buttons[(go[event.key] + buttons.length) % buttons.length]?.focus();
  }
}
defineExpose({
  connect(api: Controller) { controller = api; },
  setTitle(value: string) { title.value = value; },
  close
});
</script>

<template>
  <button ref="trigger" id="conversationTrigger" type="button" aria-haspopup="dialog"
          aria-controls="conversationDialog" :aria-expanded="open"
          :aria-label="t('generation.chooseConversation') + ' · ' + (title || t('generation.currentConversation'))"
          @click="show">
    <ToolIcon :icon="MessagesSquare" />
    <span>{{ title || t('generation.currentConversation') }}</span>
    <ToolIcon :icon="ChevronDown" />
  </button>
  <dialog id="conversationDialog" ref="sheet" aria-labelledby="conversationHeading"
          @click.self="close()" @cancel.prevent="close()" @keydown="key">
    <div class="conversation-sheet">
      <header>
        <h2 id="conversationHeading">{{ t('generation.chooseConversation') }}</h2>
        <button type="button" :aria-label="t('common.close')" @click="close()"><ToolIcon :icon="X" /></button>
      </header>
      <p v-if="loading" role="status">{{ t('common.loading') }}</p>
      <div v-else-if="!snapshot" class="conversation-error">
        <p role="alert">{{ t('generation.conversationsUnavailable') }}</p>
        <button class="conversation-retry" type="button" @click="load">{{ t('common.retry') }}</button>
      </div>
      <template v-else>
        <div class="conversation-list">
          <button type="button" aria-current="true" @click="close()">
            <ToolIcon :icon="MessagesSquare" />
            <span>
              <strong>{{ title || t('generation.currentConversation') }}</strong>
              <small v-if="title">{{ t('generation.currentConversation') }}</small>
            </span>
            <ToolIcon :icon="Check" />
          </button>
          <button v-if="snapshot.hasDraft" class="conversation-draft" type="button" @click="select(null)">
            <ToolIcon :icon="SquarePen" />
            <strong>{{ t('generation.resumeDraft') }}</strong>
          </button>
          <h3>{{ t('generation.conversationHistory') }}</h3>
          <p v-if="!history.length">{{ t('generation.noOtherConversations') }}</p>
          <button v-for="item in history" :key="item.id" type="button" @click="select(item.id)">
            <ToolIcon :icon="MessagesSquare" />
            <span>
              <strong>{{ item.title }}</strong>
              <small>{{ timestamp(item.updated) }}</small>
            </span>
          </button>
        </div>
        <footer>
          <button type="button" @click="select(null, true)">
            <ToolIcon :icon="SquarePen" />
            {{ t('generation.startConversation') }}
          </button>
        </footer>
      </template>
    </div>
  </dialog>
</template>
