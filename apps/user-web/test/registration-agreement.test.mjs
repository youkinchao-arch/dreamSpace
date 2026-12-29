import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { runInNewContext } from 'node:vm';
import * as i18n from '../src/i18n.js';
import { invitationFromHash } from '../src/rewards.js';
import { detailLoginHash } from '../src/inspiration-share.js';

// Exercise the same form handlers as the browser without sending mail or creating users.
const source = readFileSync(new URL('../src/user-interface.js', import.meta.url), 'utf8');
const template = readFileSync(new URL('../src/App.vue', import.meta.url), 'utf8');
const start = source.indexOf('const loginModeButton =');
const end = source.indexOf("document.getElementById('timeline').addEventListener", start);

function form(allow = true, rejectCode = '') {
  const nodes = new Map();
  function element(id) {
    if (!nodes.has(id)) nodes.set(id, {
      value: '', checked: false, textContent: '', listeners: {}, focus() { this.focused = true; },
      classList: { toggle(name, active) { this[name] = active; } },
      getAttribute(name) { return this[name]; },
      setAttribute(name, value) { this[name] = value; },
      addEventListener(name, listener) { this.listeners[name] = listener; }
    });
    return nodes.get(id);
  }
  const requests = [], challenges = [];
  const state = { authMode: 'login', pendingIntent: { type: 'route', page: 'generate' } };
  const row = element('agreementRow');
  runInNewContext(source.slice(start, end), {
    history: { replaceState(_, title, hash) { state.hash = hash; } },
    loadSharedWork(id, action) { state.lookup = { id, action }; },
    ...i18n, state, detailLoginHash, invitationFromHash, location:{hash:'#login'}, sessionsStorageKey: '', loginAttempt: 0, lifecycle: new AbortController(),
    slider: {
      cancel() {},
      async run(purpose, binding, send) {
        challenges.push({ purpose, binding });
        return allow ? send({ sliderChallengeId: 'proof', sliderX: 112 }) : null;
      }
    },
    setTimeout() {}, clearTimeout() {},
    document: {
      getElementById: element,
      querySelectorAll(selector) { assert.equal(selector, '#loginForm .register-only'); return [row]; }
    },
    window: { async fetch(path, options) {
      const body = JSON.parse(options.body);
      requests.push({ path, body });
      if (rejectCode && body.invitationCode === rejectCode) return {
        status:400, ok:false, json:async()=>({messageKey:'errors.invalidInvitation'})
      };
      return { status: path.endsWith('verification-codes') ? 204 : 200, ok: true, json: async () => ({ token: 'test', userId: 'user' }) };
    } },
    clearGenerationHistory() {}, syncAccountState() {},
    route(page) { state.page = page; }
  });
  return {
    state, row, requests, challenges, element, agreement: element('agreement'), error: element('loginError'),
    select(mode) { element(mode + 'ModeButton').listeners.click(); },
    submit() {
      element('usernameInput').value = ' user@example.com ';
      element('passwordInput').value = 'test-password';
      element('verificationCodeInput').value = '123456';
      return element('loginForm').listeners.submit({ preventDefault() {} });
    }
  };
}

test('initial login hides the agreement and submits credentials and a slider proof before resuming the requested page', async () => {
  assert.match(template, /<label class="agreement register-only hidden">\s*<input id="agreement"[^>]*disabled/);
  const ui = form();
  await ui.submit();
  assert.deepEqual(ui.requests, [{
    path: '/api/user/auth/login', body: { username: 'user@example.com', password: 'test-password', sliderChallengeId: 'proof', sliderX: 112 }
  }]);
  assert.deepEqual(ui.challenges, [{ purpose: 'login', binding: 'user@example.com' }]);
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
  assert.deepEqual(ui.challenges, []);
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

test('registering or logging in from a public work rechecks it instead of executing the pending action', async () => {
  const id = '00845c18-b815-46dd-b8fc-b55c61c5aa11';
  for (const mode of ['login', 'register']) {
    for (const action of ['reference', 'recreate']) {
      const ui = form();
      ui.state.pendingIntent = { type:'artwork', id, action };
      ui.select('register');
      ui.select(mode);
      assert.equal(ui.state.hash, '#' + mode + '/detail/' + id + '/' + action);
      ui.agreement.checked = true;
      await ui.submit();
      assert.equal(ui.state.hash, '#detail/' + id);
      assert.deepEqual(ui.state.lookup, { id, action });
      assert.equal(ui.state.pendingIntent, null);
      assert.equal(ui.state.page, undefined);
      assert.deepEqual(ui.requests.map(call => call.path), ['/api/user/auth/' + mode]);
    }
  }
});

test('a cancelled login keeps credentials, focus and intent without submitting', async () => {
  const ui = form(false);
  await ui.submit();
  assert.equal(ui.requests.length, 0);
  assert.equal(ui.element('loginSubmit').disabled, false);
  assert.equal(ui.element('loginSubmit').focused, true);
  assert.equal(ui.element('usernameInput').value.trim(), 'user@example.com');
  assert.equal(ui.state.pendingIntent.page, 'generate');
});

test('email challenge follows local validation and sends only one request before cooldown', async () => {
  const ui = form();
  ui.select('register');
  const send = ui.element('sendVerificationButton');
  ui.element('usernameInput').value = 'invalid';
  await send.listeners.click();
  assert.deepEqual(ui.challenges, []);
  ui.element('usernameInput').value = ' test@example.org ';
  await Promise.all([send.listeners.click(), send.listeners.click()]);
  assert.deepEqual(ui.challenges, [{ purpose: 'verification_code', binding: 'test@example.org' }]);
  assert.deepEqual(ui.requests, [{ path: '/api/user/auth/verification-codes',
    body: { email: 'test@example.org', sliderChallengeId: 'proof', sliderX: 112 } }]);
  assert.equal(ui.error.classList.notice, true);
  assert.equal(send.textContent, '60s');
  assert.equal(send.disabled, true);
  assert.equal(ui.element('verificationCodeInput').focused, true);
  await send.listeners.click();
  assert.equal(ui.challenges.length, 1);
  const address = ui.element('usernameInput');
  address.value = 'another@example.org';
  address.listeners.input();
  assert.equal(send.disabled, false);
  assert.equal(ui.element('verificationCodeInput').value, '');
  address.value = 'TEST@example.org';
  address.listeners.input();
  assert.equal(send.disabled, true);
});

test('invitation code is optional, editable and sent only on registration', async () => {
  const ui = form();
  ui.select('register');
  const input = ui.element('invitationInput');
  input.value = ' abcdefgh2345 ';
  input.listeners.input();
  ui.select('login');
  assert.equal(input.disabled,true);
  ui.select('register');
  assert.equal(input.disabled,false);
  ui.agreement.checked = true;
  await ui.submit();
  assert.equal(ui.requests[0].body.invitationCode,'ABCDEFGH2345');
  const existing = form();
  existing.select('register');
  existing.element('invitationInput').value = 'ABCDEFGH2345';
  existing.select('login');
  await existing.submit();
  assert.equal(Object.hasOwn(existing.requests[0].body,'invitationCode'),false);
});

test('an invalid invitation can be cleared without losing the agreement or email proof',async()=>{
  const ui = form(true,'Z'.repeat(12));
  ui.select('register');
  ui.agreement.checked = true;
  const input = ui.element('invitationInput');
  input.value = 'bad';
  await ui.submit();
  assert.equal(ui.requests.length,0);
  assert.equal(input['aria-invalid'],'true');
  assert.equal(input.focused,true);
  input.value = 'Z'.repeat(12);
  input.listeners.input();
  await ui.submit();
  assert.equal(ui.requests.length,1);
  assert.equal(ui.error.textContent,i18n.t('errors.invalidInvitation'));
  assert.equal(input.disabled,false);
  assert.equal(input['aria-invalid'],'true');
  ui.element('invitationClear').listeners.click();
  assert.equal(input.value,'');
  assert.equal(ui.error.textContent,'');
  assert.equal(ui.element('verificationCodeInput').value,'123456');
  assert.equal(ui.agreement.checked,true);
  assert.equal(ui.element('passwordInput').value,'test-password');
  await ui.element('loginForm').listeners.submit({preventDefault(){}});
  assert.equal(Object.hasOwn(ui.requests[1].body,'invitationCode'),false);
  assert.equal(ui.requests[1].body.verificationCode,'123456');
  assert.equal(ui.state.page,'generate');
});

test('cancelled email verification does not start the countdown', async () => {
  const ui = form(false);
  ui.select('register');
  ui.element('usernameInput').value = 'test@example.org';
  const button = ui.element('sendVerificationButton');
  await button.listeners.click();
  assert.equal(ui.requests.length, 0);
  assert.equal(button.disabled, false);
  assert.equal(button.focused, true);
});
