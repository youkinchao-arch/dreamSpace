import { computed, inject, onBeforeUnmount, provide, ref, watchEffect, type InjectionKey, h } from 'vue';
import { type IconNode } from 'lucide';
import { createWeather } from './weather/store';

export const themes = ['system', 'dark', 'light'] as const;
type Theme = typeof themes[number];
const storageKey = 'dream-space-theme';
const thoughts = ['Default', 'Craft', 'Attempt', 'Begin', 'Express', 'Curious', 'Step', 'Beauty'];

function loadTheme(): Theme {
  try {
    const raw = localStorage.getItem(storageKey) || 'system';
    const legacy: Record<string, Theme> = { '跟随系统': 'system', '浅色': 'light', '深色': 'dark' };
    if (Object.hasOwn(legacy, raw)) return legacy[raw];
    return themes.find(theme => theme === raw) || 'system';
  } catch { return 'system'; }
}

function createWorkspace() {
  const theme = ref<Theme>(loadTheme());
  const media = window.matchMedia('(prefers-color-scheme: dark)');
  const prefersDark = ref(media.matches);
  const sync = () => { prefersDark.value = media.matches; };
  media.addEventListener('change', sync);
  onBeforeUnmount(() => media.removeEventListener('change', sync));
  const dark = computed(() => theme.value === 'dark' || (theme.value === 'system' && prefersDark.value));
  watchEffect(() => {
    document.body.classList.toggle('theme-dark', dark.value);
    document.documentElement.style.colorScheme = dark.value ? 'dark' : 'light';
  }, { flush: 'sync' });
  function chooseTheme(next: Theme) {
    theme.value = next;
    try { localStorage.setItem(storageKey, next); } catch { /* This tab still updates. */ }
  }

  const thought = ref(thoughts[Math.floor(Math.random() * thoughts.length)]);
  function nextThought() {
    const choices = thoughts.filter(item => item !== thought.value);
    thought.value = choices[Math.floor(Math.random() * choices.length)];
  }
  return { theme, dark, chooseTheme, thought, nextThought, weather: createWeather() };
}

const workspace: InjectionKey<ReturnType<typeof createWorkspace>> = Symbol('workspace');
export function provideWorkspace() { provide(workspace, createWorkspace()); }
export function useWorkspace() { return inject(workspace)!; }

// Vue owns these dynamic icons. The legacy createIcons pass only replaces data-lucide nodes.
export function ToolIcon({ icon }: { icon: IconNode }) {
  return h('svg', { ...icon[1], 'aria-hidden': 'true', 'stroke-width': 1.8 },
    icon[2]?.map(([tag, attributes]) => h(tag, attributes)));
}
