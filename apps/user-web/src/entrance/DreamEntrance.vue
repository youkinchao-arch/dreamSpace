<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import { Pause, Play } from 'lucide';
import { ToolIcon, useWorkspace } from '../workspace';
import WorkspaceToolbar from '../WorkspaceToolbar.vue';
import BrandSeal from '../BrandSeal.vue';
import DreamIllustration from './DreamIllustration.vue';
import { animateDream } from './dream-motion.js';

const { t, locale } = useI18n({ useScope: 'global' });
const { dark } = useWorkspace();
const root = ref<HTMLElement>();
const view = ref<'home' | 'login' | 'register' | null>(null);
const home = computed(() => view.value === 'home');
const account = ref<'guest' | 'checking' | 'member' | 'retry'>('guest');
const chapter = ref(0);
const scene = computed(() => home.value ? chapter.value : 0);
const reduced = matchMedia('(prefers-reduced-motion: reduce)');
const paused = ref(reduced.matches);
const close = ref<HTMLButtonElement>();
const backHome = ref(true);
const text = (part: string) => t('landing.scene' + scene.value + '.' + part);
let motion: ReturnType<typeof animateDream> | undefined;
let lastTrigger: HTMLElement | null = null;

function show(page: typeof view.value, fromHome = false) {
  if (home.value && page && page !== 'home') lastTrigger = document.activeElement as HTMLElement;
  backHome.value = fromHome;
  view.value = page;
}
function jump(next: number) {
  if (!home.value || next < 0 || next > 2) return;
  chapter.value = next;
}
function cycle() { jump((chapter.value + 1) % 3); }
function setAccount(status: typeof account.value) { account.value = status; }
defineExpose({ show, setAccount });

// Keep the real form mounted for the existing email, invitation and WeChat flows.
// Only the two public entry screens need a canvas or global gesture listeners.
watch(() => !!view.value, (visible, _, onCleanup) => {
  if (!visible || !root.value) return;
  const controller = new AbortController();
  reduced.addEventListener('change', () => { paused.value = reduced.matches; }, { signal: controller.signal });
  motion = animateDream(root.value, controller.signal, {
    home, scene, paused, jump, close: () => close.value?.click()
  });
  onCleanup(() => { controller.abort(); motion = undefined; });
}, { flush: 'post' });
watch([home, scene, paused, dark, locale], () => motion?.refresh(), { flush: 'post' });
watch(view, (page, previous) => {
  if (!page || !root.value || previous && previous !== 'home' && page !== 'home') return;
  if (page === 'home' && previous) lastTrigger?.focus({ preventScroll: true });
  if (page !== 'home') {
    const small = matchMedia('(max-width:760px), (max-aspect-ratio:9/10)').matches;
    const target = root.value.querySelector<HTMLElement>(small ? '#loginTitle' : '#usernameInput:enabled');
    target?.focus({ preventScroll: true });
  }
}, { flush: 'post' });
</script>

<template>
  <div ref="root" class="dream-entrance" :data-theme="dark ? 'dark' : 'light'" :data-view="view"
       :data-ch="scene" :class="{ paused }">
    <div v-if="view" id="sky" aria-hidden="true">
      <div id="painting"><DreamIllustration /><canvas id="dust"></canvas></div>
      <div id="veil"></div>
    </div>
    <header class="bar">
      <button type="button" id="logo" data-route="home" :aria-label="t('landing.home')" @click="jump(0)">
        <BrandSeal class="icon" />
        <span>{{ t('landing.brand') }}</span>
      </button>
      <div class="actions">
        <WorkspaceToolbar entrance />
        <span class="divider"></span>
        <div class="entries" :aria-busy="account === 'checking'">
          <button v-show="account === 'guest'" type="button" class="textButton" data-route="login">{{ t('auth.signIn') }}</button>
          <button v-show="account === 'guest'" type="button" class="outline" data-route="register">{{ t('auth.registerTab') }}</button>
          <span v-if="account === 'checking'" class="identity-placeholder" role="status" :aria-label="t('common.loading')"></span>
          <button v-show="account === 'retry'" type="button" id="identityRetry" class="textButton"
                  :title="t('account.sessionRetry')">{{ t('common.retry') }}</button>
          <button v-show="account === 'member'" type="button" class="entrance-avatar" data-route="profile" data-profile-trigger
                  :aria-label="t('profile.title')">
            <span class="nav-identity" aria-hidden="true" v-once><i data-lucide="user-round"></i></span>
          </button>
        </div>
        <button type="button" ref="close" id="loginClose" class="textButton">
          <svg class="icon arrow" aria-hidden="true" viewBox="-2 -12 24 24"><use href="#mm-arr" /></svg>
          <span>{{ t(backHome ? 'landing.back' : 'landing.return') }}</span>
        </button>
      </div>
    </header>
    <main id="cover" v-show="home">
      <section id="copy" aria-labelledby="headline">
        <div id="verse" aria-live="polite" aria-atomic="true">
          <p id="kicker">
            <span class="needle"><svg class="icon" aria-hidden="true" viewBox="-12 -12 24 24"><use href="#mm-spark" /></svg></span>
            <span id="caption">{{ text('caption') }}</span>
          </p>
          <h1 id="headline"><span id="line1">{{ text('first') }}</span><span id="line2">{{ text('second') }}</span></h1>
          <p id="description">{{ text('description') }}</p>
        </div>
        <div id="calls">
          <button type="button" id="create" class="primary" data-route="generate">
            <span>{{ t('landing.start') }}</span><svg class="icon arrow" aria-hidden="true" viewBox="-2 -12 24 24"><use href="#mm-arr" /></svg>
          </button>
          <a id="explore" class="textButton" href="#inspiration">
            <span>{{ t('landing.explore') }}</span><svg class="icon arrow" aria-hidden="true" viewBox="-2 -12 24 24"><use href="#mm-arr" /></svg>
          </a>
        </div>
      </section>
      <button type="button" id="touchStar" tabindex="-1" :aria-label="t(scene === 2 ? 'landing.first' : 'landing.seed')" @click="cycle"></button>
    </main>
    <main id="auth" v-show="!home" aria-labelledby="loginTitle">
      <slot />
    </main>
    <footer id="controls" v-show="home">
      <nav id="chapters" :aria-label="t('landing.chapters')">
        <template v-for="n in 3" :key="n">
          <span v-if="n > 1" class="track"></span>
          <button type="button" class="chapter" :aria-current="scene === n - 1 ? 'step' : undefined" @click="jump(n - 1)">
            <span class="num">0{{ n }}</span>{{ t('landing.ch' + (n - 1)) }}
          </button>
        </template>
      </nav>
      <button type="button" id="wheel" :aria-label="t(scene === 2 ? 'landing.first' : 'landing.next')" @click="cycle">
        <svg viewBox="0 0 28 48" aria-hidden="true" fill="none" stroke="currentColor" stroke-linecap="round" stroke-linejoin="round" stroke-width="1.5"><rect x="5" y="3" width="18" height="28" rx="9"/><path class="scrollDot" d="M14 9v6"/><path class="scrollArrow" d="M9 38l5 5 5-5"/></svg>
      </button>
      <button type="button" id="motion" class="round" :aria-label="t(paused ? 'landing.play' : 'landing.pause')"
              :title="t(paused ? 'landing.play' : 'landing.pause')" @click="paused = !paused">
        <ToolIcon :icon="paused ? Play : Pause" />
      </button>
    </footer>
    <div id="signature">{{ t('landing.motto') }}<small>WWW.MENGMOAI.COM</small></div>
  </div>
</template>
