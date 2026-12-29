import * as localeRuntime from '../src/i18n.js';
await localeRuntime.setLocale('zh-CN');
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { mountCreditHistory, creditHistoryDateRange, creditHistorySize, creditHistoryTable, creditHistoryRows, creditHistoryNotice } from '../src/credit-history.js';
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
function ledgerHarness() {
  const elements = new Map();
  const element = key => {
    if (!elements.has(key)) elements.set(key, {
      value: '', textContent: '', innerHTML: '', disabled: false, listeners: {},
      get children() { return this.innerHTML ? [{}] : []; },
      classList: { add() {}, remove() {}, toggle() {} },
      setAttribute() {}, focus() {},
      querySelector(selector) {
        if (selector === '.credit-history-row') return this.innerHTML.includes('class="credit-history-row') ? {} : null;
        return element(selector);
      },
      replaceChildren() { this.innerHTML = ''; },
      addEventListener(type, callback) { this.listeners[type] = callback; }
    });
    return elements.get(key);
  };
  const requests = [];
  let applyDateRange;
  let nextResponse = async () => ({ ok: true, json: async () => ({ items: [], nextCursor: 'page-two' }) });
  const state = { loggedIn: true, authToken: 'test-token' };
  const history = mountCreditHistory({
    state, content: element('creditHistoryContent'), dateHost: element('dateHost'),
    mountPicker(host, options) { applyDateRange = options.onApply; return { setLocale() {}, setRange(value) { state.filter=value; }, destroy() {} }; },
    signal: new AbortController().signal,
    request: async url => { requests.push(new URL(url, 'http://localhost')); return nextResponse(); },
    onUnauthorized() { state.loggedIn = false; }
  });
  return {
    element, requests,
    respondWith(callback) { nextResponse = callback; },
    open: history.open, cancel: history.cancel, reset: history.reset, invalidate: history.invalidate, state,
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
test('standalone renderer and mounted ledger render five fields and omit prompt and note even from hidden markup', async () => {
  const ui = ledgerHarness();
  ui.respondWith(async () => ({ ok: true, json: async () => ({ items: [sample] }) }));
  await ui.open();
  for (const html of [creditHistoryTable(creditHistoryRows([sample])), ui.element('creditHistoryContent').innerHTML + ui.element('tbody').innerHTML]) {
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

test('check-in refresh at midnight advances Today and resets the cursor, preserving explicit dates',async ctx=>{
  ctx.mock.timers.enable({apis:['Date'],now:new Date(2026,11,31,23,59,59)});
  const ui=ledgerHarness();
  await ui.open();
  await ui.click('[data-history-next]');
  ctx.mock.timers.tick(2000);
  await ui.open();
  assert.deepEqual(ui.state.filter,{from:'2027-01-01',to:'2027-01-01',preset:'today'});
  assert.equal(ui.requests.at(-1).searchParams.has('cursor'),false);
  assert.equal(ui.requests.at(-1).searchParams.get('from'),new Date(2027,0,1).toISOString());
  await ui.applyRange('2026-12-30','2026-12-30');
  ctx.mock.timers.tick(86400000);
  await ui.open();
  assert.equal(ui.requests.at(-1).searchParams.get('from'),new Date(2026,11,30).toISOString());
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

test('paging offline preserves the last good rows, retry keeps the cursor, settlement starts on page one', async () => {
  const ui = ledgerHarness();
  const page = (points, nextCursor) => async () => ({
    ok: true, json: async () => ({ items: [{ ...sample, points }], nextCursor })
  });
  ui.respondWith(page(26, 'more'));
  await ui.open();
  await ui.applyRange('', '');
  const first = ui.element('tbody').innerHTML;
  assert.match(first, /data-number="26"/);
  ui.respondWith(async () => ({ ok: false, status: 503 }));
  await ui.click('[data-history-next]');
  assert.equal(ui.element('tbody').innerHTML, first);
  ui.respondWith(page(27, null));
  await ui.click('[data-history-retry]');
  assert.equal(ui.requests.at(-1).searchParams.get('cursor'), 'more');
  assert.match(ui.element('tbody').innerHTML, /data-number="27"/);
  ui.invalidate();
  ui.respondWith(page(28, 'newer'));
  await ui.open();
  assert.equal(ui.requests.at(-1).search, '?limit=30');
  assert.match(ui.element('tbody').innerHTML, /data-number="28"/);
});

test('a delayed ledger response cannot replace the next account’s history or sign it out', async () => {
  for (const old of [{ ok: false, status: 401 }, { ok: true, json: async () => ({ items: [sample] }) }]) {
    const ui = ledgerHarness();
    let resolve;
    ui.respondWith(() => new Promise(done => { resolve = done; }));
    const pending = ui.open();
    ui.reset();
    ui.state.authToken = 'next-account';
    ui.respondWith(async () => ({ ok: true, json: async () => ({ items: [{ ...sample, points: 77 }] }) }));
    await ui.open();
    resolve(old);
    await pending;
    assert.equal(ui.state.loggedIn, true);
    assert.match(ui.element('tbody').innerHTML, /data-number="77"/);
    assert.doesNotMatch(ui.element('tbody').innerHTML, /data-number="20"/);
  }
});
