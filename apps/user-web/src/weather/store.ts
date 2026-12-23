import { onMounted, onBeforeUnmount, ref, shallowRef } from 'vue';
import type { CityWeather as Forecast } from '../../../../packages/api-contract/src/index';
import { cityIndex, validForecast } from './cities.js';

type Index = ReturnType<typeof cityIndex>;
export type City = NonNullable<ReturnType<Index['find']>>;
const key = 'dream-space-weather-city';
const privacy = { credentials: 'omit', referrerPolicy: 'no-referrer' } as const;

function storedCity() {
  try {
    const value = localStorage.getItem(key);
    return value && /^[1-9]\d{0,8}$/.test(value) ? Number(value) : null;
  } catch { return null; }
}

async function readJson(url: URL | string, signal: AbortSignal) {
  const response = await fetch(url, { ...privacy, signal });
  if (!response.ok) throw new Error();
  return response.json();
}

// One store, one timer and at most one forecast request for the whole application.
export function createWeather() {
  const index = shallowRef<Index>();
  const city = shallowRef<City>();
  const forecast = shallowRef<Forecast>();
  const pending = ref(false), indexFailed = ref(false), failed = ref(false);
  let lookup: Promise<void> | undefined, request: AbortController | undefined;
  let loading: AbortController | undefined;
  const selected = ref(storedCity());
  let due = 0, timer: number;

  async function ensureIndex() {
    if (index.value) return;
    if (lookup) return lookup;
    indexFailed.value = false;
    loading = new AbortController();
    const timer = window.setTimeout(() => loading?.abort(), 20000);
    lookup = readJson(new URL('./cities.json', import.meta.url), loading.signal)
      .then(data => { index.value = cityIndex(data); })
      .catch(() => { indexFailed.value = true; })
      .finally(() => { window.clearTimeout(timer); lookup = undefined; });
    return lookup;
  }

  async function refresh() {
    const id = selected.value;
    if (!id || pending.value) return;
    pending.value = true;
    failed.value = false;
    const controller = new AbortController();
    request = controller;
    try {
      await ensureIndex();
      if (controller.signal.aborted || !index.value) return;
      city.value = index.value.find(id);
      if (!city.value) { select(); return; }
      const deadline = window.setTimeout(() => controller.abort(), 8500);
      try {
        const value = await readJson('/api/user/weather/' + id, controller.signal);
        if (controller !== request) return;
        if (!validForecast(value)) throw new Error();
        forecast.value = value;
      } finally { window.clearTimeout(deadline); }
    } catch {
      if (controller !== request) return;
      markOffline();
    } finally {
      if (controller === request) {
        pending.value = false;
        const now = Date.now();
        const nextHour = forecast.value ? Date.parse(forecast.value.forecastAt) + 3_600_000 : Infinity;
        due = Math.min(nextHour, now + (forecast.value && !forecast.value.stale ? 15 : 1) * 60_000);
        window.clearTimeout(timer);
        timer = window.setTimeout(resume, Math.max(0, due - now) + 50);
      }
    }
  }

  function select(next?: City) {
    request?.abort();
    request = undefined;
    window.clearTimeout(timer);
    selected.value = next?.id ?? null;
    city.value = next;
    forecast.value = undefined;
    pending.value = failed.value = false;
    try {
      if (selected.value) localStorage.setItem(key, String(selected.value));
      else localStorage.removeItem(key);
    } catch { /* Keep a tab-local choice when site storage is unavailable. */ }
    if (selected.value) void refresh();
  }

  function resume() {
    if (!document.hidden && selected.value && Date.now() >= due) {
      if (!validForecast(forecast.value)) forecast.value = undefined;
      void refresh();
    }
  }

  function markOffline() {
    if (!selected.value) return;
    failed.value = true;
    // A forecast is only usable for the hour it describes.
    const prior = forecast.value;
    forecast.value = prior && validForecast(prior) ? { ...prior, stale: true } : undefined;
  }

  function reconnect() {
    if (failed.value || indexFailed.value || forecast.value?.stale) due = 0;
    resume();
  }

  onMounted(() => {
    resume();
    document.addEventListener('visibilitychange', resume);
    window.addEventListener('online', reconnect);
    window.addEventListener('offline', markOffline);
    window.addEventListener('pageshow', resume);
  });
  onBeforeUnmount(() => {
    window.clearTimeout(timer);
    document.removeEventListener('visibilitychange', resume);
    window.removeEventListener('online', reconnect);
    window.removeEventListener('offline', markOffline);
    window.removeEventListener('pageshow', resume);
    request?.abort();
    request = undefined;
    loading?.abort();
  });
  function prepare() {
    if (selected.value && !city.value) return refresh();
    return ensureIndex();
  }

  return { city, selected, forecast, index, indexFailed, pending, failed, select, prepare, refresh };
}
