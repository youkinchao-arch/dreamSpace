import * as localeRuntime from '../src/i18n.js';
await localeRuntime.setLocale('zh-CN');
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { creditHistoryDateRange, creditHistorySize, creditHistoryTable, creditHistoryRows, creditHistoryNotice } from '../src/credit-history.js';
import { dateRangeForPreset } from '../../../packages/ui/date-range-picker.js';

test('shared presets resolve local calendar date ranges and all time', () => {
  const now = new Date(2026, 10, 27, 15, 30);
  assert.deepEqual(dateRangeForPreset('today', 'date-range', now), { from: '2026-11-27', to: '2026-11-27' });
  assert.deepEqual(dateRangeForPreset('7d', 'date-range', now), { from: '2026-11-21', to: '2026-11-27' });
  assert.deepEqual(dateRangeForPreset('all', 'date-range', now), { from: '', to: '' });
});

test('preset time filters cover whole local calendar days', () => {
  const now = new Date(2026, 10, 27, 15, 30);
  const dayStart = new Date(2026, 10, 27).toISOString();
  const tomorrow = new Date(2026, 10, 28).toISOString();
  assert.deepEqual(creditHistoryDateRange('all', '', '', now), { from: null, to: null });
  assert.deepEqual(creditHistoryDateRange('today', '', '', now), { from: dayStart, to: tomorrow });
  assert.deepEqual(creditHistoryDateRange('7d', '', '', now), { from: new Date(2026, 10, 21).toISOString(), to: tomorrow });
  assert.deepEqual(creditHistoryDateRange('30d', '', '', now), { from: new Date(2026, 9, 29).toISOString(), to: tomorrow });
});

test('custom range includes both selected days and rejects incomplete or reversed dates', () => {
  const expected = { from: new Date(2026, 10, 25).toISOString(), to: new Date(2026, 10, 27).toISOString() };
  assert.deepEqual(creditHistoryDateRange('custom', '2026-11-25', '2026-11-26'), expected);
  assert.equal(creditHistoryDateRange('custom', '2026-11-26', '2026-11-25'), null);
  assert.equal(creditHistoryDateRange('custom', '', '2026-11-26'), null);
  assert.equal(creditHistoryDateRange('custom', 'invalid', '2026-11-26'), null);
  assert.equal(creditHistoryDateRange('custom', '2026-02-30', '2026-03-02'), null);
});

test('credit history size shows requested specifications, never guesses output dimensions', () => {
  assert.equal(creditHistorySize({ image_count: 2, resolution: '4K', aspect_ratio: '9:16' }), '9:16 · 4K');
  assert.equal(creditHistorySize({ image_count: 1, resolution: '2K', aspect_ratio: '16:9' }), '16:9 · 2K');
  assert.equal(creditHistorySize({ image_count: 1, resolution: '4K', aspect_ratio: '1:1' }), '1:1 · 4K');
  assert.equal(creditHistorySize({ image_count: 1, resolution: '2K', aspect_ratio: '智能' }), '智能 · 2K');
  assert.equal(creditHistorySize({ image_count: null, resolution: null, aspect_ratio: null }), '—');
  assert.equal(creditHistorySize({ image_count: 1, resolution: '4K', aspect_ratio: 'unknown' }), '4K');
  assert.equal(creditHistorySize({ image_count: 1, resolution: '4K', aspect_ratio: '0:0' }), '4K');
  assert.equal(creditHistorySize({ image_count: 1, resolution: '4K', aspect_ratio: ['3:4'] }), '4K');
  assert.equal(creditHistorySize({ image_count: -2, resolution: '4K', aspect_ratio: '智能' }), '—');
});

// Exercise the actual ledger handlers without a real account or network writes.
const { readFileSync } = await import('node:fs');
const { runInNewContext } = await import('node:vm');
const uiSource = readFileSync(new URL('../src/user-interface.js', import.meta.url), 'utf8');
function ledgerHarness() {
  const elements = new Map();
  const element = key => {
    if (!elements.has(key)) elements.set(key, {
      value: '', textContent: '', innerHTML: '', disabled: false, listeners: {},
      classList: { add() {}, remove() {}, toggle() {} },
      setAttribute() {}, focus() {},
      querySelector: element,
      addEventListener(type, callback) { this.listeners[type] = callback; }
    });
    return elements.get(key);
  };
  const requests = [];
  let applyDateRange;
  let nextResponse = async () => ({ ok: true, json: async () => ({ items: [], nextCursor: 'page-two' }) });
  const start = uiSource.indexOf('    let creditHistoryCursors =');
  const end = uiSource.indexOf('    const redeemBackdrop =', start);
  runInNewContext(uiSource.slice(start, end), {
    ...localeRuntime,
    creditHistoryBackdrop: element('backdrop'), creditHistoryButton: element('button'), creditHistoryTrigger: null,
    state: { loggedIn: true, authToken: 'test-token' },
    document: { getElementById: element }, creditHistoryDateRange, creditHistoryTable, creditHistoryRows, creditHistoryNotice, URLSearchParams,
    mountDateRangePicker(host, options) { host.shadowRoot = {}; applyDateRange = options.onApply; return { setLocale() {}, destroy() {} }; },
    lifecycle: { signal: { addEventListener() {} } },
    fetch: async url => { requests.push(new URL(url, 'http://localhost')); return nextResponse(); },
    validateStoredSession() {}, route() {}
  });
  return {
    element, requests,
    respondWith(callback) { nextResponse = callback; },
    async open() { element('button').listeners.click(); await new Promise(setImmediate); },
    async applyRange(from, to) { applyDateRange({ from, to, preset: '' }); await new Promise(setImmediate); },
    async click(selector) { element('creditHistoryContent').listeners.click({target: {closest: candidate => candidate === selector}}); await new Promise(setImmediate); }
  };
}

const sample = {
  created_at: '2026-12-23T04:22:55Z', type: 'charge', points: 20, image_count: 1,
  aspect_ratio: '3:4', resolution: '4K', prompt: 'private-prompt'.repeat(500),
  note: 'private-note', note_key: 'billing.onlineTopup', note_params: { p0: 'private-note' }
};
test('invalid ledger values do not become an amount, dimensions or technical text', () => {
  for (const invalid of [null, -20, 'INTERNAL', ['3:4'], {}, Number.MAX_SAFE_INTEGER + 1]) {
    const row = creditHistoryRows([{...sample, aspect_ratio: invalid, points: invalid, image_count: invalid}]);
    assert.doesNotMatch(row, /INTERNAL|3:4|\[object Object\]|data-number|NaN|4K|has-images/);
  }
});
test('both ledger views render five fields and omit prompt and note even from hidden markup', async () => {
  const ui = ledgerHarness();
  ui.respondWith(async () => ({ ok: true, json: async () => ({ items: [sample] }) }));
  await ui.open();
  const start = uiSource.indexOf('    async function loadCreditBillingPage()');
  const end = uiSource.indexOf('    async function openAuthorPage(', start);
  const content = {};
  const renderPage = runInNewContext(`(${uiSource.slice(start, end).trim()})`, {
    ...localeRuntime, creditHistoryTable, creditHistoryRows, state: {authToken: 'isolated'},
    document: {getElementById: () => content, querySelector: () => ({classList:{contains: () => true}})},
    fetch: async () => ({ok: true, json: async () => ({items:[sample]})})
  });
  await renderPage();
  for (const html of [content.innerHTML, ui.element('creditHistoryContent').innerHTML + ui.element('tbody').innerHTML]) {
    assert.equal(html.match(/<th /g)?.length, 5);
    assert.equal(html.match(/<td /g)?.length, 5);
    assert.match(html, /生图消费/);
    assert.match(html, /−<span data-number="20">20/);
    assert.match(html, /1 张/);
    assert.match(html, /3:4 · 4K/);
    assert.doesNotMatch(html, /private-|提示词|说明|credit-history-prompt|billing.description|billing.onlineTopup/);
  }
});
test('five-column loading, empty and error cells, safe unknown types, signs and bilingual long lists', async () => {
  for (const key of ['billing.loadingRecords', 'billing.noMatchingRecords', 'errors.recordsRetry']) {
    assert.match(creditHistoryNotice(key), /colspan="5"/);
  }
  assert.match(creditHistoryRows([]), /colspan="5"/);
  try {
    for (const language of ['en', 'zh-CN']) {
      await localeRuntime.setLocale(language);
      const html = creditHistoryRows(Array.from({length:30}, (_, index) =>
        ({...sample, type: ['reserve','release','recharge','unknown_code','constructor'][index%5]})));
      assert.equal(html.match(/role="cell"/g)?.length, 150);
      assert.match(html, /\+<span data-number="20"/);
      assert.match(html, /−<span data-number="20"/);
      assert.ok(html.includes(localeRuntime.t('billing.other')));
      assert.doesNotMatch(html, /unknown_code|constructor|private-/);
    }
  } finally { await localeRuntime.setLocale('zh-CN'); }
});

test('today is the default, pagination keeps dates, changing range or selecting all resets the cursor', async () => {
  const before = creditHistoryDateRange('today');
  const ui = ledgerHarness(); await ui.open();
  const first = ui.requests.at(-1).searchParams;
  const after = creditHistoryDateRange('today');
  // Allow crossing local midnight while opening the panel.
  const today = first.get('from') === before.from ? before : after;
  assert.equal(first.get('from'), today.from);
  assert.equal(first.get('to'), today.to);
  assert.equal(first.has('cursor'), false);
  await ui.click('[data-history-next]');
  assert.equal(ui.requests.at(-1).searchParams.get('cursor'), 'page-two');
  assert.equal(ui.requests.at(-1).searchParams.get('from'), today.from);
  assert.equal(ui.requests.at(-1).searchParams.get('to'), today.to);
  await ui.applyRange('2026-11-25', '2026-11-25');
  assert.equal(ui.requests.at(-1).searchParams.has('cursor'), false);
  assert.equal(ui.requests.at(-1).searchParams.get('from'), new Date(2026, 10, 25).toISOString());
  assert.equal(ui.requests.at(-1).searchParams.get('to'), new Date(2026, 10, 26).toISOString());
  assert.equal(ui.element('[data-history-page]').textContent, '第 1 页 · 0 条');
  await ui.click('[data-history-next]');
  assert.equal(ui.requests.at(-1).searchParams.get('cursor'), 'page-two');
  await ui.applyRange('', '');
  const all = ui.requests.at(-1).searchParams;
  for (const key of ['from', 'to', 'cursor']) assert.equal(all.has(key), false, key);
  assert.equal(ui.element('[data-history-page]').textContent, '第 1 页 · 0 条');
});

test('failed page shows an error and retries the same cursor instead of staying in loading state', async () => {
  const ui = ledgerHarness(); await ui.open();
  ui.respondWith(async () => { throw new Error('offline'); });
  await ui.click('[data-history-next]');
  assert.equal(ui.element('[data-history-page]').textContent, '第 2 页 · 加载失败');
  assert.match(ui.element('tbody').innerHTML, /记录加载失败/);
  assert.equal(ui.element('[data-history-prev]').disabled, false);
  assert.equal(ui.element('[data-history-next]').disabled, true);
  ui.respondWith(async () => ({ ok: true, json: async () => ({ items: [], nextCursor: null }) }));
  await ui.click('[data-history-retry]');
  assert.equal(ui.requests.at(-1).searchParams.get('cursor'), 'page-two');
  assert.equal(ui.element('[data-history-page]').textContent, '第 2 页 · 0 条');
});
