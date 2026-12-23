// GeoNames CC BY 4.0. Each record contains the ID, hundredths of a degree,
// region, name, Chinese name and optional aliases. All matching stays on device.
const normalize = value => value.normalize('NFKD').toLowerCase().replace(/[\p{M}\p{P}\s]+/gu, '');

export function cityIndex({ cities, regions }) {
  const entries = cities.map(([id, lat, lon, area, name, zh, aliases = []]) => ({
    id, lat: lat / 100, lon: lon / 100, area, name, zh,
    key: normalize(name), aliases
  }));
  const byId = new Map(entries.map(entry => [entry.id, entry]));
  function search(input, limit = 12) {
    const term = normalize(input).replace(/(.+)市$/, '$1');
    if (!term) return input.trim() ? [] : entries.slice(0, limit);
    const exact = [], prefix = [], partial = [];
    for (const city of entries) {
      if (city.key === term || city.zh === term || city.aliases.includes(term)) exact.push(city);
      else if (prefix.length < limit &&
        (city.key.startsWith(term) || city.zh.startsWith(term) || city.aliases.some(n => n.startsWith(term)))) prefix.push(city);
      else if (partial.length < limit &&
        (city.key.includes(term) || city.zh.includes(term) || city.aliases.some(n => n.includes(term)))) partial.push(city);
      if (exact.length >= limit) break;
    }
    return [...exact, ...prefix, ...partial].slice(0, limit);
  }

  function nearby(latitude, longitude) {
    if (!Number.isFinite(latitude) || !Number.isFinite(longitude) ||
        Math.abs(latitude) > 90 || Math.abs(longitude) > 180) return null;
    const radians = Math.PI / 180;
    // Half-angle formula, with a 100 km cutoff to avoid suggesting a distant city.
    let closest = null, best = Math.sin(100 / (2 * 6371)) ** 2;
    const latitudeCos = Math.cos(latitude * radians);
    for (const city of entries) {
      if (Math.abs(city.lat - latitude) > 1) continue;
      const distance = Math.sin((city.lat - latitude) * radians / 2) ** 2 +
        latitudeCos * Math.cos(city.lat * radians) * Math.sin((city.lon - longitude) * radians / 2) ** 2;
      if (distance < best) { closest = city; best = distance; }
    }
    return closest;
  }

  function describe(city, locale) {
    const country = city.area.split('.')[0];
    const region = regions[city.area] || [];
    let label = country;
    try { label = new Intl.DisplayNames([locale], { type: 'region' }).of(country) || country; } catch {}
    const area = locale === 'zh-CN' && region[1] || region[0];
    const name = cityName(city, locale);
    return [...new Set([area, label].filter(part => part && part !== name))].join(' · ');
  }

  return { find: id => byId.get(id), search, nearby, describe };
}

export const cityName = (city, locale) => locale === 'zh-CN' && city.zh || city.name;

export function weatherKind(symbol) {
  if (symbol.includes('thunder')) return 'thunder';
  if (symbol.includes('sleet')) return 'sleet';
  if (symbol.includes('snow')) return 'snow';
  if (symbol.includes('rain')) return 'rain';
  if (symbol === 'fog') return 'fog';
  if (symbol === 'cloudy') return 'cloudy';
  if (symbol.startsWith('partlycloudy') || symbol.startsWith('fair')) {
    return symbol.endsWith('_night') ? 'cloudyNight' : 'partlyCloudy';
  }
  if (symbol.startsWith('clearsky')) return symbol.endsWith('_night') ? 'clearNight' : 'sunny';
  return 'forecast';
}

export function validForecast(value, now = Date.now()) {
  const hour = Date.parse(value?.forecastAt);
  const updated = Date.parse(value?.updatedAt);
  return Number.isFinite(value?.temperature) && value.temperature >= -100 && value.temperature <= 70 &&
    typeof value.symbol === 'string' && /^[a-z_]{2,65}$/.test(value.symbol) &&
    typeof value.stale === 'boolean' && Number.isFinite(updated) &&
    hour <= now + 60_000 && now < hour + 3_600_000;
}
