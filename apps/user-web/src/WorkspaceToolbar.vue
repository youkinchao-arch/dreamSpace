<script setup lang="ts">
import { computed, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { Check, ChevronDown, CloudOff, CloudSun, Globe, Monitor, Moon, RefreshCw, Sparkles, Sun, X } from 'lucide';
import { setLocale, supportedLocales } from './i18n.js';
import { ToolIcon, themes, useWorkspace } from './workspace';
import ToolbarPopover from './ToolbarPopover.vue';
import WeatherPanel from './WeatherPanel.vue';
import { cityName, weatherKind } from './weather/cities.js';
import { weatherIcons } from './weather/icons';

defineProps<{ entrance?: boolean }>();
const { t, locale } = useI18n({ useScope: 'global' });
const { thought, nextThought, theme, chooseTheme, weather } = useWorkspace();
const { city, forecast, pending, indexFailed, failed } = weather;
const themeIcons = { system: Monitor, dark: Moon, light: Sun };
const language = computed(() => supportedLocales.find(option => option.id === locale.value)!);
const quote = computed(() => t(`explore.thought${thought.value}`));
const excerpt = ref<HTMLElement>();

function switchIfVisible() {
  const text = excerpt.value;
  if (!text?.clientWidth || text.scrollWidth > text.clientWidth) return false;
  nextThought();
  return true;
}

const location = computed(() => city.value ? cityName(city.value, locale.value) : t('weather.choose'));
const degrees = computed(() => forecast.value ? Math.round(forecast.value.temperature) + '°' : '');
const condition = computed(() => forecast.value ? weatherKind(forecast.value.symbol) : null);
const error = computed(() => failed.value || indexFailed.value);
const weatherLabel = computed(() => {
  if (condition.value) return [location.value, t('weather.' + condition.value), degrees.value + 'C',
    forecast.value?.stale ? t('weather.stale') : ''].join(' ').trim();
  return [location.value, pending.value ? t('common.loading') : error.value ? t('weather.unavailable') : ''].join(' ').trim();
});
</script>

<template>
  <div class="workspace-tools" role="group" :aria-label="t('explore.workspaceInfo')">
    <ToolbarPopover name="thought" v-if="!entrance" :label="quote" :direct="switchIfVisible">
      <template #trigger>
        <ToolIcon :icon="Sparkles" />
        <span ref="excerpt" class="thought-excerpt" aria-live="polite">{{ quote }}</span>
      </template>
      <template #default="{ close }">
        <div class="tool-panel-head">
          <strong><ToolIcon :icon="Sparkles" />{{ t('explore.thoughtTitle') }}</strong>
          <button type="button" :aria-label="t('common.close')" @click="close()"><ToolIcon :icon="X" /></button>
        </div>
        <p aria-live="polite">{{ quote }}</p>
        <button class="tool-action" data-initial-focus type="button" @click="nextThought">
          <ToolIcon :icon="RefreshCw" />{{ t('explore.nextThought') }}
        </button>
      </template>
    </ToolbarPopover>
    <span v-if="!entrance" class="workspace-divider" aria-hidden="true"></span>
    <ToolbarPopover name="weather" v-if="!entrance" :label="t('weather.title') + ' · ' + weatherLabel">
      <template #trigger>
        <ToolIcon :icon="condition ? weatherIcons[condition] : error ? CloudOff : CloudSun" />
        <span class="weather-city" :class="{ chosen: city }">{{ location }}</span>
        <span v-if="forecast" class="weather-degrees" :class="{ stale: forecast.stale }">{{ degrees }}</span>
        <span v-else-if="pending" aria-hidden="true">…</span>
        <span v-else-if="error" class="weather-issue" aria-hidden="true">!</span>
      </template>
      <template #default="{ close }"><WeatherPanel @close="close()" /></template>
    </ToolbarPopover>
    <span v-if="!entrance" class="workspace-divider" aria-hidden="true"></span>
    <ToolbarPopover name="language" :label="t('language.choose') + ' · ' + language.name" menu>
      <template #trigger>
        <ToolIcon :icon="Globe" /><span>{{ entrance ? language.name : language.short }}</span><ToolIcon :icon="ChevronDown" />
      </template>
      <template #default="{ close }">
        <button v-for="item in supportedLocales" :key="item.id" class="language-option" role="menuitemradio"
                type="button" :lang="item.id" :aria-checked="item.id === locale" @click="setLocale(item.id); close()">
          <span class="language-abbr">{{ item.short }}</span><span>{{ item.name }}</span>
          <ToolIcon v-if="item.id === locale" :icon="Check" />
        </button>
      </template>
    </ToolbarPopover>
    <ToolbarPopover name="theme" :label="t('theme.title') + ' · ' + t('theme.' + theme)" menu>
      <template #trigger><ToolIcon :icon="themeIcons[theme]" /><ToolIcon v-if="!entrance" :icon="ChevronDown" /></template>
      <template #default="{ close }">
        <button v-for="mode in themes" :key="mode" class="theme-option" role="menuitemradio"
                type="button" :aria-checked="mode === theme" @click="chooseTheme(mode); close()">
          <ToolIcon :icon="themeIcons[mode]" /><span>{{ t('theme.' + mode) }}</span>
          <ToolIcon v-if="mode === theme" :icon="Check" />
        </button>
      </template>
    </ToolbarPopover>
  </div>
</template>
