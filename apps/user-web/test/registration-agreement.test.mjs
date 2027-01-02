import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { runInNewContext } from 'node:vm';
import * as i18n from '../src/i18n.js';
import { invitationFromHash } from '../src/rewards.js';
import { detailLoginHash } from '../src/inspiration-share.js';

// Exercise the same form handlers as the browser without sending mail or creating users.
const agreementVersions = ['terms:2027-01-02','privacy:2027-01-02','ai:2027-01-02'];
const source = readFileSync(new URL('../src/user-interface.js', import.meta.url), 'utf8');
const template = readFileSync(new URL('../src/App.vue', import.meta.url), 'utf8');
const start = source.indexOf('const loginModeButton =');
const end = source.indexOf("document.getElementById('timeline').addEventListener", start);

function form(allow = true, rejectCode = '', pending = '', rejected = '') {
  const nodes = new Map();
  function element(id) {
    if (!nodes.has(id)) nodes.set(id, {
      id, after(node) { node.previous = id; },
      value: '', checked: false, textContent: '', listeners: {}, focus() { this.focused = true; },
      classList: { toggle(name, active) { this[name] = active; } },
      getAttribute(name) { return this[name]; },
      setAttribute(name, value) { this[name] = value; },
      removeAttribute(name) { delete this[name]; },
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
    reader:{ reset(){}, ready:()=>!state.unread, versions:agreementVersions },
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
      querySelectorAll(selector) { assert.equal(selector, '#loginForm .register-only'); return [row,element('invitationRow'),element('passwordHelp')]; }
    },
    window: { async fetch(path, options) {
      if (path.endsWith('/logout')) {state.discarded=options.headers.Authorization;return {ok:true};}
      const body = JSON.parse(options.body);
      requests.push({ path, body });
      if (rejected) return { status:400, ok:false, json:async()=>({messageKey:rejected}) };
      if (rejectCode && body.invitationCode === rejectCode) return {
        status:400, ok:false, json:async()=>({messageKey:'errors.invalidInvitation'})
      };
      return { status: path.endsWith('verification-codes') ? 204 : 200, ok: true, json: async () => ({ token: 'test', userId: 'user' }) };
    } },
    checkSharedAccount:()=>!!state.otherAccount,
    TextEncoder, wechat: {canUseEmail:()=>!state.emailBusy,binding:()=>pending,setEmailBusy(value){state.emailBusy=value;},
      clearNotices(){state.cleared=true;},
      async bind(body,slider) {
        return slider.run('wechat_binding',body.email,async proof=>{
          body={...body,...proof};
        requests.push({path:'/api/user/auth/wechat/bind',body:JSON.parse(JSON.stringify({...body,attempt:pending,confirmed:true}))});
        if (rejected) throw new i18n.UiError(rejected);
        return {token:'test',userId:'user'};
        });
      },
      async register(body) {
        requests.push({path:'/api/user/auth/wechat/register',body:JSON.parse(JSON.stringify({...body,attempt:pending}))});
        if (rejectCode && body.invitationCode === rejectCode) throw new i18n.UiError('errors.invalidInvitation');
        if (rejected) throw new i18n.UiError(rejected);
        return {token:'test',userId:'user'};
      },
      completeBinding(){state.linked=true;},exitBinding(reason){state.failure=reason;}},
    clearGenerationHistory() {}, syncAccountState() {}, showToast() {},
    route(page,options) { state.page = page; state.editing = options?.editDraft; }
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

test('after sign-in a guest text draft returns to the editor without placing an order',async()=>{
  const ui=form();
  ui.state.pendingIntent={type:'transfer',withReference:false};
  ui.state.draft={prompt:'一片海',modelId:'public-id',resolution:'1K'};
  await ui.submit();
  assert.equal(ui.state.page,'generate');
  assert.equal(ui.state.editing,true);
  assert.deepEqual(ui.state.draft,{prompt:'一片海',modelId:'public-id',resolution:'1K'});
  assert.deepEqual(ui.requests.map(r=>r.path),['/api/user/auth/login']);
});

test('first WeChat signup requires consent and never sends credentials even when autofilled',async()=>{
  const pending='a'.repeat(32);
  const ui = form(true,'',pending);
  ui.select('register');
  assert.equal(ui.element('loginSubmit').textContent,i18n.t('auth.wechatRegister'));
  await ui.submit();
  assert.deepEqual(ui.requests,[]);
  assert.equal(ui.error.textContent,i18n.t('errors.agreementRequired'));
  assert.equal(ui.agreement.focused,true);
  ui.agreement.checked=true;
  ui.agreement.listeners.change();
  assert.equal(ui.error.textContent,'');
  const sending=ui.submit();
  assert.equal(ui.state.emailBusy,true);
  await sending;
  assert.equal(ui.state.emailBusy,false);
  assert.equal(ui.state.linked,true);
  assert.deepEqual(ui.requests,[{path:'/api/user/auth/wechat/register',
    body:{agreementAccepted:true,agreementVersions,attempt:pending}}]);
  assert.equal(ui.element('verificationCodeRow').classList.hidden,true);
  for (const id of ['passwordHelp','usernameInput','passwordInput','usernameLabel','passwordLabel']) {
    assert.equal(ui.element(id).classList.hidden,true);
  }
  assert.equal(ui.element('wechatAccountHint').classList.hidden,false);
  await ui.element('sendVerificationButton').listeners.click();
  assert.deepEqual(ui.challenges,[]);
  assert.equal(ui.state.page,'generate');
});

test('linking an existing account uses the current password, a dedicated challenge and explicit confirmation',async()=>{
  const attempt='a'.repeat(32);
  const ui=form(true,'',attempt);
  ui.select('register');
  ui.element('invitationInput').value='ABCDABCDABCD';
  ui.agreement.checked=true;
  ui.element('passwordInput').value='forgotten';
  ui.element('verificationCodeInput').value='456123';
  ui.select('login');
  const code=ui.element('verificationCodeRow'), password=ui.element('passwordInput');
  assert.equal(password.value,'');
  assert.equal(password.autocomplete,'current-password');
  assert.equal(ui.element('verificationCodeInput').value,'');
  assert.equal(code.classList.hidden,true);
  assert.equal(ui.element('invitationRow').classList.hidden,true);
  assert.equal(ui.agreement.checked,false);
  assert.equal(ui.agreement.disabled,true);
  assert.equal(ui.element('loginSubmit').textContent,i18n.t('auth.wechatBind'));
  ui.element('usernameInput').value=' user@example.com ';
  await ui.element('loginForm').listeners.submit({preventDefault(){}});
  assert.equal(ui.error.textContent,i18n.t('errors.passwordRequired'));
  assert.equal(password.focused,true);
  assert.deepEqual(ui.challenges,[]);
  await Promise.all([ui.submit(),ui.submit()]);
  assert.deepEqual(ui.challenges,[{purpose:'wechat_binding',binding:'user@example.com'}]);
  const fields = {attempt,email:'user@example.com',password:'test-password'};
  assert.deepEqual(ui.requests,[{path:'/api/user/auth/wechat/bind',body:{...fields,sliderChallengeId:'proof',sliderX:112,confirmed:true}}]);
  assert.equal(ui.state.linked,true);
  assert.equal(ui.state.page,'generate');
});

test('binding errors, expiry, cancelled puzzle and keyboard switching keep credentials out of registration',async()=>{
  for(const error of ['errors.invalidCredentials','errors.wechatExpired','errors.wechatConflict','']) {
    const ui=form(!!error,'','a'.repeat(32),error);
    await ui.submit();
    if (!error) {
      assert.equal(ui.requests.length,0);
      assert.equal(ui.element('loginSubmit').focused,true);
      assert.equal(ui.error.textContent,'');
    } else if (error==='errors.invalidCredentials') {
      const password=ui.element('passwordInput');
      assert.equal(password['aria-invalid'],'true');
      assert.equal(password.focused,true);
      assert.equal(ui.state.failure,undefined);
      password.listeners.input();
      assert.equal(password['aria-invalid'],'false');
      assert.equal(ui.error.textContent,'');
    } else assert.equal(ui.state.failure.messageKey,error);
    assert.equal(ui.state.authToken,undefined);
    assert.equal(ui.state.emailBusy,false);
    ui.element('authModeSwitch').listeners.keydown({key:'Home',preventDefault(){}});
    assert.equal(ui.element('passwordInput').value,'');
    assert.equal(ui.element('verificationCodeRow').classList.hidden,true);
    assert.equal(ui.element('registerModeButton').focused,true);
    ui.element('authModeSwitch').listeners.keydown({key:'End',preventDefault(){}});
    assert.equal(ui.element('loginModeButton').focused,true);
    assert.equal(ui.element('usernameInput').disabled,false);
  }
});

test('new WeChat registration also succeeds with every credential field empty',async()=>{
  const ui=form(true,'','c'.repeat(32));
  ui.select('register');
  ui.agreement.checked=true;
  await ui.element('loginForm').listeners.submit({preventDefault(){}});
  assert.deepEqual(ui.requests[0].body,{agreementAccepted:true,agreementVersions,attempt:'c'.repeat(32)});
  assert.equal(ui.state.linked,true);
});

test('a late WeChat response cannot replace an account that just signed in elsewhere',async()=>{
  const ui = form(true,'','d'.repeat(32));
  ui.select('register');
  ui.agreement.checked=true;
  const response=ui.submit();
  ui.state.otherAccount=true;
  await response;
  assert.equal(ui.state.discarded,'Bearer test');
  assert.equal(ui.state.authToken,undefined);
  assert.equal(ui.state.page,undefined);
});

test('expired authorizations return to email without logging in',async()=>{
  const ui = form(true,'','d'.repeat(32),'errors.wechatExpired');
  ui.select('register');
  ui.agreement.checked=true;
  await ui.submit();
  assert.equal(ui.state.failure.messageKey,'errors.wechatExpired');
  assert.equal(ui.state.linked,undefined);
  assert.equal(ui.state.page,undefined);
});

test('a lost WeChat registration response ends the pending form without a duplicate submission',async()=>{
  const ui=form(true,'','e'.repeat(32),'errors.wechatUncertain');
  ui.select('register');
  ui.agreement.checked=true;
  await Promise.all([ui.submit(),ui.submit()]);
  assert.equal(ui.requests.length,1);
  assert.equal(ui.state.failure.messageKey,'errors.wechatUncertain');
  assert.equal(ui.state.linked,undefined);
  assert.equal(ui.state.emailBusy,false);
  assert.equal(ui.state.page,undefined);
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
    body: { email: 'user@example.com', password: 'test-password', verificationCode: '123456', agreementAccepted: true, agreementVersions }
  }]);
});

test('a manually toggled checkbox cannot submit before all documents have been read', async () => {
  for (const pending of ['', 'e'.repeat(32)]) {
    const ui = form(true, '', pending);
    ui.select('register');
    ui.state.unread = true;
    ui.agreement.checked = true;
    await ui.submit();
    assert.equal(ui.requests.length, 0);
    assert.equal(ui.error.textContent, i18n.t('errors.agreementRequired'));
  }
});

test('switching modes clears registration consent and its prompt without blocking login', async () => {
  const ui = form();
  ui.select('register');
  assert.equal(ui.state.cleared,true);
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

test('new and existing WeChat users return to the public work to choose the next action',async()=>{
  for (const mode of ['register','login']) for(const action of ['recreate','reference']) {
    const ui=form(true,'','a'.repeat(32));
    const id='00845c18-b815-46dd-b8fc-b55c61c5aa11';
    ui.state.pendingIntent={type:'artwork',id,action};
    ui.select('register');
    ui.select(mode);
    assert.equal(ui.element('loginSubtitle').textContent,i18n.t('share.authReturn'));
    if (mode==='register') ui.agreement.checked=true;
    await ui.submit();
    assert.equal(ui.state.hash,'#detail/'+id);
    assert.equal(ui.state.page,undefined);
    assert.deepEqual(ui.state.lookup,{id,action});
    assert.equal(ui.state.pendingIntent,null);
    assert.deepEqual(ui.requests.map(r=>r.path),['/api/user/auth/wechat/'+(mode==='register'?'register':'bind')]);
  }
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

test('a pending WeChat registration can edit or clear its invitation without spending an email code or losing consent',async()=>{
  for (const correction of ['','abcdefgh2345']) {
    const ui=form(true,'WRONGCODE123','a'.repeat(32));
    ui.select('register');
    const input=ui.element('invitationInput');
    assert.equal(input.disabled,false);
    assert.equal(ui.element('invitationRow').classList.hidden,false);
    ui.agreement.checked=true;
    input.value='invalid';
    await ui.submit();
    assert.equal(ui.requests.length,0);
    assert.equal(ui.error.textContent,i18n.t('errors.invalidInvitation'));
    input.value='wrongcode123';
    input.listeners.input();
    await ui.submit();
    assert.equal(ui.requests[0].body.invitationCode,'WRONGCODE123');
    assert.equal(input.focused,true);
    assert.equal(input.disabled,false);
    assert.equal(ui.element('invitationClear').disabled,false);
    assert.equal(ui.state.failure,undefined);
    assert.equal(ui.agreement.checked,true);
    assert.equal(ui.element('verificationCodeInput').value,'123456');
    if (correction) {input.value=correction;input.listeners.input();}
    else ui.element('invitationClear').listeners.click();
    assert.equal(ui.error.textContent,'');
    await ui.element('loginForm').listeners.submit({preventDefault(){}});
    assert.equal(ui.requests[1].path,'/api/user/auth/wechat/register');
    assert.equal(ui.requests[1].body.invitationCode,correction?correction.toUpperCase():undefined);
    assert.equal(ui.state.linked,true);
  }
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
