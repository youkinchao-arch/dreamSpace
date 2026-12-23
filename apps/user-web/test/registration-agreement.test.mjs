import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { runInNewContext } from 'node:vm';
import * as i18n from '../src/i18n.js';

// Exercise the same form handlers as the browser without sending mail or creating users.
const source = readFileSync(new URL('../src/user-interface.js', import.meta.url), 'utf8');
const template = readFileSync(new URL('../src/App.vue', import.meta.url), 'utf8');
const start = source.indexOf('const loginModeButton =');
const end = source.indexOf("document.getElementById('timeline').addEventListener", start);

function form() {
  const nodes = new Map();
  function element(id) {
    if (!nodes.has(id)) nodes.set(id, {
      value: '', checked: false, textContent: '', listeners: {},
      classList: { toggle(name, active) { this[name] = active; } },
      setAttribute(name, value) { this[name] = value; },
      addEventListener(name, listener) { this.listeners[name] = listener; }
    });
    return nodes.get(id);
  }
  const requests = [];
  const state = { authMode: 'login', pendingIntent: { type: 'route', page: 'generate' } };
  const row = element('agreementRow');
  runInNewContext(source.slice(start, end), {
    ...i18n, state, sessionsStorageKey: '', loginAttempt: 0, lifecycle: new AbortController(),
    document: {
      getElementById: element,
      querySelectorAll(selector) { assert.equal(selector, '#loginForm .register-only'); return [row]; }
    },
    async fetch(path, options) {
      requests.push({ path, body: JSON.parse(options.body) });
      return { ok: true, json: async () => ({ token: 'test', userId: 'user' }) };
    },
    clearGenerationHistory() {}, syncAccountState() {},
    route(page) { state.page = page; }
  });
  return {
    state, row, requests, agreement: element('agreement'), error: element('loginError'),
    select(mode) { element(mode + 'ModeButton').listeners.click(); },
    submit() {
      element('usernameInput').value = ' user@example.com ';
      element('passwordInput').value = 'test-password';
      element('verificationCodeInput').value = '123456';
      return element('loginForm').listeners.submit({ preventDefault() {} });
    }
  };
}

test('initial login hides the agreement and submits only credentials before resuming the requested page', async () => {
  assert.match(template, /<label class="agreement register-only hidden">\s*<input id="agreement"[^>]*disabled/);
  const ui = form();
  await ui.submit();
  assert.deepEqual(ui.requests, [{
    path: '/api/user/auth/login', body: { username: 'user@example.com', password: 'test-password' }
  }]);
  assert.equal(ui.state.page, 'generate');
});

test('registration requires an explicit choice and sends it with the verification code', async () => {
  const ui = form();
  ui.select('register');
  assert.equal(ui.row.classList.hidden, false);
  assert.equal(ui.agreement.disabled, false);
  assert.equal(ui.agreement.checked, false);
  await ui.submit();
  assert.equal(ui.requests.length, 0);
  assert.equal(ui.error.textContent, i18n.t('errors.agreementRequired'));
  ui.agreement.checked = true;
  await ui.submit();
  assert.deepEqual(ui.requests, [{
    path: '/api/user/auth/register',
    body: { email: 'user@example.com', password: 'test-password', verificationCode: '123456', agreementAccepted: true }
  }]);
});

test('switching modes clears registration consent and its prompt without blocking login', async () => {
  const ui = form();
  ui.select('register');
  ui.agreement.checked = true;
  ui.select('login');
  assert.equal(ui.row.classList.hidden, true);
  assert.equal(ui.agreement.disabled, true);
  ui.select('register');
  assert.equal(ui.agreement.checked, false);
  await ui.submit();
  ui.select('login');
  assert.equal(ui.error.textContent, '');
  await ui.submit();
  assert.equal(ui.requests.length, 1);
  assert.equal(ui.requests[0].path, '/api/user/auth/login');
  assert.ok(!('agreementAccepted' in ui.requests[0].body));
});
