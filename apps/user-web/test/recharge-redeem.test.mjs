import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { refreshBindings, t } from '../src/i18n.js';
import { mountRechargeRedeem } from '../src/recharge-redeem.js';

function wallet(context) {
  const nodes = new Map();
  let focused;
  function node(id) {
    if (!nodes.has(id)) nodes.set(id, {
      dataset: {}, listeners: {}, isConnected: true,
      classList: {
        add(name) { this[name] = true; }, remove(name) { this[name] = false; },
        toggle(name, on) { this[name] = on; }
      },
      addEventListener(event, listener) { this.listeners[event] = listener; },
      setAttribute(name, value) { this[name] = value; },
      querySelector: node, getClientRects: () => [{}], focus() { focused = id; }
    });
    return nodes.get(id);
  }
  const requests = [];
  const session = { loggedIn: true, authToken: 'session-a' };
  const actions = [];
  const controller = new AbortController();
  const previous = globalThis.document;
  globalThis.document = { getElementById: node, get activeElement() { return nodes.get(focused); } };
  context.after(() => { controller.abort(); globalThis.document = previous; });
  context.mock.method(globalThis, 'fetch', (url, options) => new Promise(resolve => {
    requests.push({
      url, options,
      finish(ok = true) { resolve({ ok, json: async () => ok ? { points: 500 } : { requestId: 'old-request' } }); }
    });
  }));
  const dialog = mountRechargeRedeem({
    session: () => session, login: () => actions.push('login'),
    loadPlans: () => actions.push('plans'), refreshBalance: () => actions.push('refresh'),
    signal: controller.signal
  });
  const input = node('redeemModalCode');
  function click(id) { return node(id).listeners.click({ currentTarget: node(id), target: node(id) }); }
  return {
    node, input, actions, requests, session, dialog, click, focused: () => focused,
    feedback: node('redeemModalError'), button: node('redeemModalSubmit'),
    open() { click('homeRechargeRedeemButton'); click('redeemTab'); },
    type(code) { input.value = code; input.listeners.input(); },
    submit() { return node('redeemPanel').listeners.submit({ preventDefault() {} }); }
  };
}

test('mobile profile and desktop settings open one wallet and restore focus to a visible trigger', context => {
  const app = readFileSync(new URL('../src/App.vue', import.meta.url), 'utf8');
  assert.match(app, /id="homeEditProfile"[\s\S]{0,200}id="homeRechargeRedeemButton"[^>]*aria-controls="rechargeRedeemBackdrop"[\s\S]{0,110}payment\.topUpAndRedeem/);
  const ui = wallet(context);
  ui.open();
  assert.equal(ui.focused(), 'redeemModalCode');
  ui.type('unfinished');
  ui.click('rechargeRedeemClose');
  assert.equal(ui.focused(), 'homeRechargeRedeemButton');
  assert.equal(ui.input.value, '');
  ui.click('rechargeRedeemMenuButton');
  assert.equal(ui.node('rechargeTab')['aria-selected'], 'true');
  assert.equal(ui.node('accountMenuButton')['aria-expanded'], 'false');
  ui.click('rechargeRedeemBackdrop');
  assert.equal(ui.focused(), 'accountMenuButton');
  ui.open();
  ui.node('homeRechargeRedeemButton').getClientRects = () => [];
  ui.dialog.close();
  assert.equal(ui.focused(), 'accountMenuButton');
  ui.session.loggedIn = false;
  ui.click('homeRechargeRedeemButton');
  assert.deepEqual(ui.actions, ['plans', 'plans', 'plans', 'login']);
});

test('empty and rejected codes are cleared on dismissal including translated feedback', async context => {
  const ui = wallet(context);
  ui.open();
  ui.type('  ');
  await ui.submit();
  assert.equal(ui.feedback.textContent, t('errors.codeRequired'));
  assert.equal(ui.requests.length, 0);
  ui.type('invalid');
  const attempt = ui.submit();
  ui.requests[0].finish(false);
  await attempt;
  assert.equal(ui.feedback.textContent, t('errors.invalidRedemption'));
  assert.doesNotMatch(ui.feedback.textContent, /old-request/);
  assert.equal(ui.button.disabled, false);
  ui.click('rechargeRedeemBackdrop');
  ui.open();
  refreshBindings();
  assert.equal(ui.feedback.textContent, '');
  assert.equal(ui.input.value, '');
});

test('one request while submitting, one balance refresh, no previous result on reopen', async context => {
  const ui = wallet(context);
  ui.open();
  ui.type('  first  ');
  ui.button.focus();
  const attempt = ui.submit();
  await ui.submit();
  assert.equal(ui.focused(), 'redeemModalCode');
  assert.equal(ui.input.readOnly, true);
  assert.equal(ui.button.disabled, true);
  assert.equal(ui.requests.length, 1);
  const { url, options, finish } = ui.requests[0];
  assert.equal(url, '/api/user/entitlements/redeem');
  assert.equal(options.method, 'POST');
  assert.equal(options.headers.Authorization, 'Bearer session-a');
  assert.deepEqual(JSON.parse(options.body), { code: 'first' });
  finish();
  await attempt;
  assert.match(ui.feedback.textContent, /500/);
  assert.deepEqual(ui.actions, ['plans', 'refresh']);
  await ui.submit();
  assert.equal(ui.requests.length, 1);
  ui.click('rechargeRedeemClose');
  ui.open();
  assert.equal(ui.input.value, '');
  assert.equal(ui.feedback.textContent, '');
  assert.equal(ui.input.readOnly, false);
  assert.equal(ui.button.disabled, false);
});

test('late success refreshes the balance without touching a newer redemption or releasing its lock', async context => {
  const ui = wallet(context);
  ui.open();
  ui.type('first');
  const first = ui.submit();
  ui.dialog.close();
  ui.open();
  ui.type('first');
  await ui.submit();
  assert.equal(ui.requests.length, 1);
  ui.type('second');
  const second = ui.submit();
  ui.requests[0].finish();
  await first;
  assert.equal(ui.input.value, 'second');
  assert.equal(ui.feedback.textContent, t('payment.redeeming'));
  assert.equal(ui.button.disabled, true);
  assert.deepEqual(ui.actions, ['plans', 'plans', 'refresh']);
  ui.dialog.close();
  ui.open();
  ui.requests[1].finish(false);
  await second;
  assert.equal(ui.feedback.textContent, '');
  assert.equal(ui.button.disabled, false);
});

test('a previous login cannot update the next account or suppress its submission', async context => {
  const ui = wallet(context);
  ui.open();
  ui.type('first');
  const old = ui.submit();
  ui.dialog.close(false);
  ui.session.authToken = 'session-b';
  ui.open();
  ui.type('first');
  const current = ui.submit();
  ui.requests[0].finish();
  await old;
  assert.deepEqual(ui.actions, ['plans', 'plans']);
  assert.equal(ui.button.disabled, true);
  assert.equal(ui.feedback.textContent, t('payment.redeeming'));
  ui.requests[1].finish(false);
  await current;
  assert.equal(ui.button.disabled, false);
});
