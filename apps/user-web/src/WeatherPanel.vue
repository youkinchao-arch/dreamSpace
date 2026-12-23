<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue';
import { useI18n } from 'vue-i18n';
import { ArrowLeft, Check, LocateFixed, MapPin, RefreshCw, Search, X } from 'lucide';
import { ToolIcon, useWorkspace } from './workspace';
import type { City } from './weather/store';
import { cityName, weatherKind } from './weather/cities.js';
import { weatherIcons } from './weather/icons';

defineEmits(['close']);
const { t, locale } = useI18n({ useScope: 'global' });
const { index, indexFailed, city, selected, pending, forecast, failed, prepare, select, refresh } = useWorkspace().weather;
const term = ref(''), error = ref('');
const editing = ref(!selected.value);
const locating = ref(false);
const suggestion = shallowRef<City>();
const search = ref<HTMLInputElement>();
const change = ref<HTMLButtonElement>();
const confirm = ref<HTMLButtonElement>();
const results = computed<City[]>(() => index.value?.search(term.value) || []);
const kind = computed(() => forecast.value && weatherKind(forecast.value.symbol));
const name = (item: City) => cityName(item, locale.value);
const region = (item: City) => index.value?.describe(item, locale.value);
const date = (text: string) => new Intl.DateTimeFormat(locale.value, {
  month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit'
}).format(new Date(text));
let attempt = 0;

function reset() {
  attempt++;
  locating.value = false;
  suggestion.value = undefined;
  error.value = '';
}
onBeforeUnmount(reset);
onMounted(() => { void prepare(); });

async function edit(value: boolean) {
  reset();
  term.value = '';
  editing.value = value;
  await nextTick();
  (value ? search : change).value?.focus({ preventScroll: true });
}

function choose(item?: City) {
  select(item);
  void edit(!item);
}

function locate() {
  reset();
  if (!window.isSecureContext) { error.value = 'weather.insecure'; return; }
  if (!navigator.geolocation) { error.value = 'weather.locationFailed'; return; }
  const current = attempt;
  locating.value = true;
  try {
    navigator.geolocation.getCurrentPosition(async position => {
      if (current !== attempt) return;
      locating.value = false;
      suggestion.value = index.value?.nearby(position.coords.latitude, position.coords.longitude);
      if (!suggestion.value) { error.value = 'weather.noCity'; return; }
      await nextTick();
      confirm.value?.focus();
    }, reason => {
      if (current !== attempt) return;
      locating.value = false;
      error.value = reason.code === 1 ? 'weather.denied' : 'weather.locationFailed';
    }, { enableHighAccuracy: false, timeout: 8000, maximumAge: 0 });
  } catch {
    locating.value = false;
    error.value = 'weather.locationFailed';
  }
}

function move(event: KeyboardEvent) {
  if (event.isComposing || !['ArrowDown', 'ArrowUp'].includes(event.key)) return;
  const list = (event.currentTarget as HTMLElement).querySelectorAll<HTMLButtonElement>('.city-result');
  const start = [...list].indexOf(document.activeElement as HTMLButtonElement);
  if (event.target !== search.value && start === -1) return;
  event.preventDefault();
  const next = start + (event.key === 'ArrowDown' ? 1 : -1);
  if (next >= 0 && next < list.length) list[next].focus();
  else search.value?.focus();
}
</script>

<template>
  <div class="tool-panel-head">
    <button v-if="editing && city" type="button" :aria-label="t('common.back')" @click="edit(false)">
      <ToolIcon :icon="ArrowLeft" />
    </button>
    <strong>{{ editing ? t('weather.choose') : t('weather.title') }}</strong>
    <button class="weather-close" type="button" :aria-label="t('common.close')" @click="$emit('close')">
      <ToolIcon :icon="X" />
    </button>
  </div>
  <div v-if="!editing && city" class="weather-report">
    <h3>{{ name(city) }}</h3>
    <span>{{ region(city) }}</span>
    <div role="status" aria-live="polite" :aria-busy="pending">
      <template v-if="forecast && kind">
        <div class="weather-summary">
          <ToolIcon :icon="weatherIcons[kind]" />
          <strong>{{ Math.round(forecast.temperature) }}°C</strong>
          <span>{{ t('weather.' + kind) }}</span>
        </div>
        <div class="weather-times">
          <span>{{ t('weather.period', { p0: date(forecast.forecastAt) }) }}</span>
          <span>{{ t('weather.updated', { p0: date(forecast.updatedAt) }) }}</span>
        </div>
        <p v-if="forecast.stale" class="weather-error">{{ t('weather.stale') }}</p>
      </template>
      <p v-else-if="pending">{{ t('weather.loading') }}</p>
      <p v-else-if="failed" class="weather-error">{{ t('weather.unavailable') }}</p>
    </div>
    <button v-if="failed || forecast?.stale" type="button" class="tool-action weather-retry" :disabled="pending" @click="refresh">
      <ToolIcon :icon="RefreshCw" />{{ pending ? t('weather.loading') : t('common.retry') }}
    </button>
    <div class="weather-actions">
      <button ref="change" type="button" class="tool-action weather-change" data-initial-focus @click="edit(true)">
        <ToolIcon :icon="MapPin" />{{ t('weather.change') }}
      </button>
      <button type="button" class="weather-clear" @click="choose()">{{ t('weather.clear') }}</button>
    </div>
  </div>
  <div v-else-if="!index" class="weather-status" role="status">
    {{ indexFailed ? t('weather.indexFailed') : t('weather.loadingCities') }}
    <button v-if="indexFailed" type="button" class="tool-action" @click="prepare">{{ t('common.retry') }}</button>
    <button v-if="selected" type="button" class="weather-clear" @click="choose()">{{ t('weather.clear') }}</button>
  </div>
  <div v-else class="city-chooser" @keydown="move">
    <label class="city-search">
      <ToolIcon :icon="Search" />
      <input ref="search" v-model="term" type="search" maxlength="80" :placeholder="t('weather.search')"
             :aria-label="t('weather.search')" autocomplete="off" spellcheck="false" @input="reset">
    </label>
    <button type="button" class="tool-action locate-city" :disabled="locating" @click="locate">
      <ToolIcon :icon="LocateFixed" />{{ locating ? t('weather.locating') : t('weather.locate') }}
    </button>
    <p v-if="error" role="status" class="weather-error">{{ t(error) }}</p>
    <div v-else-if="suggestion" class="city-suggestion" role="status">
      <span>{{ t('weather.nearby') }} · {{ region(suggestion) }}</span>
      <button ref="confirm" type="button" class="tool-action" @click="choose(suggestion)">
        <ToolIcon :icon="Check" />{{ t('weather.confirm', { p0: name(suggestion) }) }}
      </button>
    </div>
    <p v-else class="weather-privacy">{{ t('weather.privacy') }}</p>
    <div class="city-results" :aria-label="t('weather.results')" role="group">
      <p v-if="!results.length" role="status">{{ t('weather.noMatch') }}</p>
      <button v-for="item in results" :key="item.id" class="city-result" type="button" @click="choose(item)">
        <span>{{ name(item) }}</span><small>{{ region(item) }}</small>
        <ToolIcon v-if="item.id === city?.id" :icon="Check" />
      </button>
    </div>
  </div>
  <footer class="weather-sources">
    <span>{{ t('weather.attribution') }}</span>
    <a href="https://www.geonames.org/" target="_blank" rel="noopener noreferrer">GeoNames</a> ·
    <a href="https://api.met.no/weatherapi/locationforecast/2.0/documentation" target="_blank" rel="noopener noreferrer">MET Norway</a> ·
    <a href="https://creativecommons.org/licenses/by/4.0/" target="_blank" rel="noopener noreferrer">CC BY 4.0</a>
  </footer>
</template>
