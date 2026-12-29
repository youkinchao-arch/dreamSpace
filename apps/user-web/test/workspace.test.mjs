import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import { cityIndex, cityName, validForecast, weatherKind } from '../src/weather/cities.js';
import { t, setLocale } from '../src/i18n.js';

const read = file => readFileSync(new URL('../src/' + file, import.meta.url), 'utf8');
const data = JSON.parse(read('weather/cities.json'));
const index = cityIndex(data);

test('the three page headers share tools in the same order and registration keeps its links', () => {
  const app = read('App.vue'), account = read('AccountCenter.vue'), toolbar = read('WorkspaceToolbar.vue');
  assert.equal(app.match(/<WorkspaceToolbar \/>/g).length, 2);
  assert.equal(account.match(/<WorkspaceToolbar \/>/g).length, 1);
  assert.deepEqual([...toolbar.matchAll(/<ToolbarPopover name="(\w+)"/g)].map(m => m[1]),
    ['thought', 'weather', 'language', 'theme']);
  assert.doesNotMatch(app + account, /guest-utilities|platformTerms|auth\.loginContinue|systemTheme|data-dark-mode|studioDate|weatherText/);
  assert.match(app, /id="loginSubmit"[^>]*>.*auth\.signIn/);
  assert.equal(app.match(/class="agreement-link"/g).length, 3);
  assert.match(app, /id="watermarkSwitch"/);
});

test('inspiration categories stay before search in one responsive horizontal control row', () => {
  const app = read('App.vue'), desktop = read('style.css'), mobile = read('mobile-workspace.css');
  const rowStart = app.indexOf('<div class="inspiration-toolbar-controls">');
  const rowEnd = app.indexOf('</div>', app.indexOf('id="inspirationSearch"', rowStart));
  const categories = app.indexOf('id="inspirationCategories"', rowStart);
  const search = app.indexOf('id="inspirationSearch"', rowStart);
  assert.ok(rowStart >= 0 && rowEnd > search && categories > rowStart && categories < search);
  assert.match(app.slice(rowStart, rowEnd), /data-category="recommended"[\s\S]*data-category="design"[\s\S]*data-category="portrait"[\s\S]*data-category="anime"[\s\S]*data-category="photography"[\s\S]*data-category="illustration"/);
  assert.match(desktop, /\.inspiration-toolbar-controls\s*\{[^}]*display:\s*flex/);
  assert.match(desktop, /\.inspiration-toolbar-controls \.inspiration-categories\s*\{[^}]*overflow-x:\s*auto/);
  assert.match(mobile, /\.phone-workspace \.toolbar \.inspiration-toolbar-controls\s*\{[^}]*display:\s*flex/);
  assert.match(mobile, /\.phone-workspace \.toolbar \.inspiration-toolbar-controls \.search-wrap\s*\{[^}]*min-width:\s*0/);
  assert.doesNotMatch(desktop + mobile, /\.inspiration-toolbar-controls\s*\{[^}]*(?:overflow(?:-[xy])?:\s*(auto|scroll|hidden|clip)|flex-wrap:\s*wrap)/);
  assert.match(mobile, /\.inspiration-toolbar-controls:has\(\.search-wrap:focus-within\) \.inspiration-categories\s*\{[^}]*flex-basis:\s*0/);
  assert.match(desktop, /\.inspiration-category:focus-visible\s*\{[^}]*outline-offset:\s*-/);
});

test('the bundled GeoNames data has unique IDs, valid coordinates and no placeholder names', () => {
  assert.match(data.source, /GeoNames.*CC BY/);
  assert.ok(data.cities.length > 30000);
  assert.equal(new Set(data.cities.map(row => row[0])).size, data.cities.length);
  for (const [id, lat, lon, area, name] of data.cities) {
    assert.ok(Number.isSafeInteger(id) && id > 0);
    assert.ok(Number.isInteger(lat) && Math.abs(lat) <= 9000);
    assert.ok(Number.isInteger(lon) && Math.abs(lon) <= 18000);
    assert.match(area, /^[A-Z]{2}\./);
    assert.ok(name.trim() && !/https?:|DUPLICATE OF/i.test(name));
  }
});

test('city lookup supports Chinese, pinyin, English, accented variants and disambiguation', () => {
  for (const [query, name] of [['深圳市', '深圳'], ['Shen Zhen', '深圳'], ['chengdu', '成都'],
    ["Xi'an", '西安'], ['紐約', '纽约'], ['Beijing', '北京'], ['New York', '纽约'], ['Los Angeles', '洛杉矶'],
    ['Sao Paulo', '圣保罗'], ['广州', '广州'], ['Taipei', '台北']]) {
    assert.equal(cityName(index.search(query)[0], 'zh-CN'), name, query);
  }
  assert.equal(index.describe(index.find(1795565), 'zh-CN'), '广东 · 中国');
  assert.equal(index.describe(index.find(1795565), 'en'), 'Guangdong · China');
  const names = index.search('Springfield').map(city => index.describe(city, 'en'));
  assert.ok(new Set(names).size >= 2);
  assert.deepEqual(index.search('NotACity123456789'), []);
  assert.ok(index.search('a').length <= 12);
});

test('on-device proximity finds a city without accepting invalid or remote positions', () => {
  assert.equal(index.nearby(22.55012, 114.07065).id, 1795565);
  assert.equal(index.nearby(39.91, 116.4).id, 1816670);
  assert.equal(index.nearby(0, 0), null);
  assert.equal(index.nearby(90.1, 0), null);
  assert.equal(index.nearby(NaN, 0), null);
  assert.equal(index.nearby(20, Infinity), null);
  const dateLine = cityIndex({ regions: {}, cities: [[10, 0, -17999, 'FJ.', 'Island', '']] });
  assert.equal(dateLine.nearby(0, 179.95).id, 10);
});

test('only valid readings from the applicable hour are displayed, including zero and stale forecasts', () => {
  const now = Date.parse('2026-01-01T14:30:00Z');
  const reading = { temperature: 0, symbol: 'rain', stale: false, forecastAt: '2026-01-01T14:00:00Z',
    updatedAt: '2026-01-01T13:45:00Z' };
  assert.equal(validForecast(reading, now), true);
  assert.equal(validForecast({ ...reading, stale: true, temperature: -17 }, now), true);
  assert.equal(validForecast(reading, now + 1800_000), false);
  assert.equal(validForecast(null, now), false);
  for (const bad of [{ temperature: null }, { temperature: NaN }, { temperature: 110 }, { updatedAt: '' },
    { symbol: '<script>' }, { stale: 'false' }, { forecastAt: '2026-01-02T14:00:00Z' }]) {
    assert.equal(validForecast({ ...reading, ...bad }, now), false);
  }
});

test('hourly weather symbols have localized descriptions including neutral fallback', async () => {
  for (const locale of ['zh-CN', 'en']) {
    await setLocale(locale);
    for (const [symbol, kind] of Object.entries({
      clearsky_day: 'sunny', clearsky_night: 'clearNight', fair_day: 'partlyCloudy',
      partlycloudy_night: 'cloudyNight', cloudy: 'cloudy', fog: 'fog', lightsnow: 'snow',
      sleetshowers_day: 'sleet', heavyrain: 'rain', rainshowersandthunder_day: 'thunder', unknown: 'forecast'
    })) {
      assert.equal(weatherKind(symbol), kind);
      assert.notEqual(t('weather.' + kind), 'weather.' + kind);
    }
  }
});
