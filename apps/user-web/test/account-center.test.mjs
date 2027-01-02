import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { accountRangeLabel, accountRoute, accountSection, creditDisplay, mountAccountCenter, renderCredits, reservationWatch } from '../src/account-center.js';
import { setLocale, t } from '../src/i18n.js';
import { dateRangeForPreset } from '../../../packages/ui/date-range-picker.js';

const privateRoutes = {
  profile: ['profile', 'profile'],
  recharge: ['recharge', 'recharge'],
  'recharge/success?order_id=example': ['recharge', 'recharge'],
  'recharge/cancel': ['recharge', 'recharge'],
  redeem: ['redeem', 'recharge'],
  billing: ['billing', 'billing'],
  'billing/orders': ['orders', 'billing']
};

test('deep links select the right panel and preserve old payment return addresses', () => {
  for (const [hash, [page, section]] of Object.entries(privateRoutes)) {
    assert.equal(accountRoute('#' + hash), page);
    assert.equal(accountRoute(hash), page);
    assert.equal(accountSection(page), section);
  }
  for (const other of ['author/123', 'generate', 'inspiration', 'recharge/other', 'rechargeX', 'constructor', '__proto__', '']) {
    assert.equal(accountRoute('#' + other), null);
    assert.equal(accountSection(other), null);
  }
});

test('all private links require authentication, including when a token has not yet been verified', () => {
  const source = readFileSync(new URL('../src/user-interface.js', import.meta.url), 'utf8');
  const locked = source.slice(source.indexOf('const protectedRoutes ='), source.indexOf('let personalHome,'));
  const router = source.slice(source.indexOf('function route('), source.indexOf('let paymentReturn ='));
  const verified = [], rendered = [], entries = [], feeds = [];
  const state = { loggedIn: false, authToken: 'checking', page: 'inspiration', authMode: 'login' };
  const location = { hash: '#login' };
  const route = runInNewContext(locked + router + '\nroute', {
    clips: { close() {} }, state, accountSection, wechat: { enter() {} }, recoverSession: page => verified.push(page),
    accountCenter: { show(page) { rendered.push(page); } },
    showEntrance: view => entries.push(view), checkAnnouncements() {},
    filters: {}, discovery: { load: (_, options) => feeds.push(options.refresh) },
    picker: { close() {} }, pages: {}, location, window: { location, scrollTo() {} },
    document: { getElementById: () => ({ classList: { toggle() {} } }), querySelectorAll: () => [] }
  });
  const pages = [...new Set(['generate', ...Object.values(privateRoutes).map(([page]) => page)])];
  for (const page of pages) route(page);
  assert.deepEqual(verified, pages);
  assert.deepEqual(rendered, []);
  for (const loggedIn of [false, true]) {
    state.loggedIn = loggedIn;
    location.hash = '';
    route('home', { keepRoot: true });
    assert.equal(location.hash, '');
    assert.equal(entries.at(-1), 'home');
    assert.equal(feeds.length, 0);
  }
  state.loggedIn = false;
  state.authToken = '';
  route('home');
  assert.equal(entries.at(-1), 'home');
  assert.equal(feeds.length, 0);
  route('inspiration');
  assert.equal(location.hash, 'inspiration');
  assert.equal(entries.at(-1), null);
  assert.deepEqual(feeds, [true]);
  assert.equal(rendered.at(-1), 'inspiration');
  for (const page of pages) {
    route(page);
    assert.equal(rendered.at(-1), 'login');
    assert.equal(entries.at(-1), 'login');
    assert.equal(state.pendingIntent.page, page);
  }
});

test('quota shows available over awarded, never fabricating a total or a percentage', async () => {
  for (const locale of ['zh-CN', 'en']) {
    await setLocale(locale);
    assert.deepEqual(creditDisplay(2035, 2800), { value: '2,035 / 2,800', percent: 73, retry: false });
    assert.deepEqual(creditDisplay(0, 200), { value: '0 / 200', percent: 0, retry: false });
    assert.deepEqual(creditDisplay(0, 0), { value: '0', percent: null, retry: false });
    assert.deepEqual(creditDisplay(50, 49), { value: '50', percent: null, retry: true });
    assert.equal(creditDisplay(12_000_000_000, 24_000_000_000).percent, 50);
    for (const invalid of [undefined, null, -1, 1.25, '7', NaN, {}, Infinity, Number.MAX_SAFE_INTEGER + 1]) {
      assert.deepEqual(creditDisplay(7, invalid), { value: '7', percent: null, retry: true });
      assert.deepEqual(creditDisplay(invalid, 7), { value: '—', percent: null, retry: true });
    }
  }
});

test('localized date shortcuts are used only when the selected days still match', async () => {
  const today = new Date(2026, 11, 23, 12);
  for (const locale of ['zh-CN', 'en']) {
    await setLocale(locale);
    for (const [preset, key] of Object.entries({ today:'today', '3d':'last3Days', '7d':'last7Days', '30d':'last30Days', month:'thisMonth', all:'allTime' })) {
      const range = dateRangeForPreset(preset, 'date-range', today);
      assert.equal(accountRangeLabel({ ...range, preset }, today), t('common.' + key));
    }
    assert.equal(accountRangeLabel({ from:'2026-12-22', to:'2026-12-22', preset:'today' }, today), '2026-12-22');
    assert.equal(accountRangeLabel({ from:'2026-12-03', to:'2026-12-09' }, today), '2026-12-03 – 2026-12-09');
  }
});

function view(context) {
  const nodes = new Map(), previous = globalThis.document;
  const node = id => {
    if (!nodes.has(id)) nodes.set(id, {
      id, listeners: {}, style: {}, dataset: {},
      classList: { toggle(key, value) { this[key] = Boolean(value); } },
      addEventListener(name, fn) { this.listeners[name] = fn; },
      setAttribute(key, value) { this[key] = value; },
      removeAttribute(key) { delete this[key]; },
      getAttribute(key) { return this[key]; },
      querySelectorAll() { return []; },
      focus() { this.focused = true; }
    });
    return nodes.get(id);
  };
  const menu = ['profile', 'recharge', 'billing'].map(name => node('menu-' + name));
  const tabs = ['recharge', 'redeem', 'billing', 'orders'].map(name => node('tab-' + name));
  for (const item of [...menu, ...tabs]) item.dataset.route = item.id.split('-')[1];
  node('profilePage').querySelectorAll = selector => selector.includes('.account-sections') ? menu : tabs;
  globalThis.document = { getElementById: node, querySelectorAll: () => [node('nav')] };
  const originalWindow = globalThis.window, originalFrame = globalThis.requestAnimationFrame;
  globalThis.window = { scrollY: 0 };
  globalThis.requestAnimationFrame = () => {};
  context.after(() => {
    globalThis.document = previous;
    globalThis.window = originalWindow;
    globalThis.requestAnimationFrame = originalFrame;
  });
  return node;
}

test('changing panels moves headings, menu selection, keyboard tabs and filters together', async context => {
  await setLocale('zh-CN');
  const node = view(context);
  const state = { loggedIn:true };
  const center = mountAccountCenter({ state, signal: new AbortController().signal });
  let previous = 'login';
  for (const [page, section] of Object.values(privateRoutes)) {
    state.page = page;
    center.show(page, previous);
    assert.equal(node('accountTitle').textContent, { profile:'与我相关', recharge:'充值与兑换', billing:'订单与账单' }[section]);
    assert.equal(node('menu-' + section)['aria-current'], 'page');
    assert.equal(node('homeTimeFilter').classList.hidden, page !== 'profile');
    assert.equal(node('creditHistoryDateFilter').classList.hidden, page !== 'billing');
    assert.equal(node('ordersRefresh').classList.hidden, page !== 'orders');
    for (const name of ['orders', 'billing', 'recharge', 'redeem']) {
      assert.equal(node('tab-' + name).tabIndex, name === page ? 0 : -1);
      assert.equal(node('tab-' + name)['aria-selected'], String(name === page));
    }
    previous = page;
  }
  node('quotaHelp').listeners.click();
  assert.equal(node('quotaDescription').classList.hidden, false);
  center.show('author', previous);
  assert.equal(node('quotaDescription').classList.hidden, true);
  assert.equal(node('nav')['aria-current'], undefined);
});

test('frozen points and retry indicators clear on release and on incomplete balances', context => {
  const node = view(context);
  const account = { creditsRemaining: 80, creditsTotal: 100, frozenPoints: 20 };
  renderCredits(account);
  assert.match(node('homeFrozenPoints').textContent, /20/);
  assert.equal(node('quotaProgress').style.width, '80%');
  renderCredits({ ...account, creditsRemaining: 100, frozenPoints: 0 });
  assert.equal(node('homeFrozenPoints').textContent, '');
  assert.equal(node('quotaProgress').style.width, '100%');
  renderCredits({ ...account, creditsTotal: null });
  assert.equal(node('quotaProgress').style.width, '0%');
  assert.equal(node('homeFrozenPoints').textContent, '');
  assert.equal(node('quotaRetry').classList.hidden, false);
  renderCredits({ creditsRemaining: 0, creditsTotal: 0 });
  assert.equal(node('quotaPercent').textContent, t('account.noCredits'));
  assert.equal(node('quotaRetry').classList.hidden, true);
});

test('after a reload only visible private pages check reservations and stop when the account changes', async context => {
  view(context);
  const original = { setTimeout, clearTimeout };
  context.after(() => Object.assign(globalThis, original));
  let timer, reads = 0, changes = 0;
  globalThis.setTimeout = (callback, delay) => timer = { callback, delay };
  globalThis.clearTimeout = handle => { if (handle === timer) timer = null; };
  const state = { loggedIn: true, authToken: 'first', creditsRemaining: 90, frozenPoints: 10, page: 'author' };
  let response = { availablePoints: 90, frozenPoints: 10 };
  const watch = reservationWatch({
    state, read: async () => { reads++; return response; }, onChange: () => { changes++; }
  });
  watch.sync();
  assert.equal(timer, null);
  state.page = 'profile';
  document.hidden = true;
  watch.sync();
  assert.equal(timer, null);
  document.hidden = false;
  watch.sync();
  for (const ms of [5000, 10000, 20000, 40000, 60000, 60000]) {
    assert.equal(timer.delay, ms);
    await timer.callback();
  }
  assert.equal(changes, 0);
  response = { availablePoints: 90, frozenPoints: 0 };
  await timer.callback();
  assert.equal(changes, 1, 'settlement may leave the available amount unchanged');
  let resolve;
  response = new Promise(done => { resolve = done; });
  state.page = 'billing';
  watch.sync();
  const late = timer.callback();
  state.authToken = 'second';
  resolve({ availablePoints: 100, frozenPoints: 0 });
  await late;
  assert.equal(changes, 1);
  assert.equal(reads, 8);
  state.frozenPoints = 0;
  watch.sync();
  assert.equal(timer, null);
  state.frozenPoints = 10;
  watch.sync();
  const queued = timer.callback;
  watch.stop();
  await queued();
  assert.equal(reads, 8);
});

test('payment orders live under billing and the profile toolbar has no duplicate settings', () => {
  const template = readFileSync(new URL('../src/AccountCenter.vue', import.meta.url), 'utf8');
  assert.doesNotMatch(template, /paymentOrdersLink|data-dark-mode|platformTerms|LanguagePicker/);
  assert.match(template, /id="billingPage"[\s\S]*id="ordersTab"[^>]*data-route="orders"/);
  assert.match(template, /id="activityPanel"[\s\S]*id="homeTimeFilter"/);
  assert.match(template, /id="billingPage"[\s\S]*id="creditHistoryDateFilter"/);
  assert.match(template, /class="account-tools">\s*<button[^>]*id="accountAction"/);
});
