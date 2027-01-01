import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { detailId, detailLogin, detailLoginHash, publicWork, publicWorkLoader, shareAction, shareLink } from '../src/inspiration-share.js';

const id = '00845c18-b815-46dd-b8fc-b55c61c5aa11';
const second = '5fd8a825-4a9d-4e78-9262-8a49e9a39171';
const image = '/api/user/inspirations/' + second + '/image';
const work = { id, image_url: image, title: 'Example', public_prompt: 'Public', private_prompt: 'Secret', tags: [{ id, name:'Art', hidden:1 }] };
const link = 'https://example.test/#detail/' + id;
const response = (value = work) => ({ ok: true, status: 200, json: async () => value });

test('only a canonical work id is shared, even when entry carried other parameters', () => {
  assert.equal(shareLink('https://example.test/pay?state=ignored#register/abc', id.toUpperCase()), link);
  assert.equal(detailId(new URL(link).hash), id);
  for (const invalid of ['a', 'x/' + id, id + '?a=1', id + '/login', id + '#profile', 'https://example.test/', '']) {
    assert.equal(detailId('#detail/' + invalid), null);
    assert.equal(shareLink('https://example.test/', invalid), null);
  }
});

test('login return accepts two actions, no arbitrary target and no invite parameters', () => {
  for (const mode of ['register','login']) {
    for (const action of ['recreate','reference']) {
      const intent = { type:'artwork', mode, id, action };
      const path = mode + '/detail/' + id + '/' + action;
      assert.equal(detailLoginHash(mode, intent), path);
      assert.deepEqual(detailLogin('#' + path), intent);
      for (const extra of ['/', '?invite=other', '/generate', '#/', '%2F']) assert.equal(detailLogin(path + extra), null);
    }
  }
  for (const action of ['download', 'generate', '//example.test', '']) {
    assert.equal(detailLoginHash('register',{ type:'artwork', id, action }), null);
  }
  assert.equal(detailLoginHash('login', { type:'route', id, action:'reference' }), null);
});

test('detail fetch uses the public route without credentials and maps only public fields', async () => {
  const { signal } = new AbortController();
  const item = await publicWork(async (url, options) => {
    assert.equal(url, '/api/user/inspirations/' + id);
    assert.deepEqual(options, { cache:'no-store', credentials:'omit', signal });
    return response();
  }, id, signal);
  assert.equal(item.image, image);
  assert.equal(item.id, id);
  assert.equal(item.prompt, 'Public');
  assert.equal(item.tags[0].name, 'Art');
  assert.ok(!JSON.stringify(item).includes('Secret'));
  assert.ok(!('hidden' in item.tags[0]));
  assert.equal(await publicWork(assert.fail, 'bad-id'), null);
});

test('private and missing works are unavailable, failures and invalid responses are retryable', async () => {
  for (const status of [400,404]) assert.equal(await publicWork(async () => ({ status }), id), null);
  for (const status of [401,429,500,503]) await assert.rejects(publicWork(async () => ({ status }), id));
  for (const value of [null, { ...work, id:second }, { ...work, image_url:'//example.test/image' }, { ...work, image_url:image+'?unsafe' }]) {
    await assert.rejects(publicWork(async () => response(value),id));
  }
});

test('late json, abandoned requests and errors cannot replace a newer work', async () => {
  const calls = [], results = [];
  const loader = publicWorkLoader((url, {signal}) => new Promise((resolve,reject) => calls.push({ signal, resolve, reject })),
    (item, context) => results.push([item?.id, context]), context => results.push(['retry',context]));
  const old = loader.load(id, 'old');
  let ready;
  const json = new Promise(resolve => { ready = resolve; });
  calls[0].resolve({ ok:true, json:() => json });
  await Promise.resolve();
  const latest = loader.load(second, 'latest');
  assert.ok(calls[0].signal.aborted);
  calls[1].resolve(response({ ...work,id:second }));
  await latest;
  ready(work);
  await old;
  const abandoned = loader.load(id,'cancel');
  loader.cancel();
  calls[2].reject(new Error('cancelled'));
  await abandoned;
  const retry = loader.load(id,'offline');
  calls[3].reject(new Error('offline'));
  await retry;
  const recover = loader.load(id,'recovered');
  calls[4].resolve(response());
  await recover;
  assert.deepEqual(results,[[second,'latest'],['retry','offline'],[id,'recovered']]);
});

test('copy uses the exact public link and offers manual copy on permission failure', async () => {
  const calls = [];
  assert.equal(await shareAction({ clipboard:{ writeText:value => calls.push(value) } },link,false),'copied');
  assert.deepEqual(calls,[link]);
  assert.equal(await shareAction({},link,false),'manual');
  assert.equal(await shareAction({ clipboard:{ writeText:async () => { throw new Error(); } } },link,false),'manual');
});

test('system share only sends url and distinguishes user cancellation from failure', async () => {
  const calls = [];
  assert.equal(await shareAction({ share:value => calls.push(value) },link,true),'sent');
  assert.deepEqual(calls,[{url:link}]);
  assert.equal(await shareAction({share:() => { throw new DOMException('Cancel','AbortError'); }},link,true),'cancelled');
  assert.equal(await shareAction({},link,true),'manual');
});

test('guest reference import requires authentication, text recreation is editable before sign-in', () => {
  const source = readFileSync(new URL('../src/user-interface.js', import.meta.url), 'utf8');
  const body = source.slice(source.indexOf('function transferToGenerate('),source.indexOf('async function resumeDetailAction('));
  for (const reference of [true,false]) {
    const draft = { prompt:'existing' };
    const state = { selected:0, loggedIn:false, draft };
    const steps = [];
    const context = { state, checkingAction:null, submitting:false, detailArtworks:[work], upload:{},referenceImportRequest:null,
      previousDraft:null, supported:{}, changeDraftContext(){}, draftFromWork:()=>({draft:{prompt:work.public_prompt},missing:[]}),
      applyDraft(){}, showToast(){},
      setAuthMode:mode => steps.push(mode), route:page => steps.push(page),
      document:{querySelector:()=>({classList:{add(){}}}), getElementById:key => ({classList:{add(){}},append(){},focus:() => steps.push(key) }) } };
    runInNewContext(body + '\ntransferToGenerate(' + reference + ');',context);
    if (!reference) {
      assert.equal(state.draft.prompt,work.public_prompt);
      assert.deepEqual(steps,['generatePrompt']);
      assert.equal(state.pendingIntent,undefined);
      continue;
    }
    assert.equal(state.draft, draft);
    assert.deepEqual({ ...state.pendingIntent }, { type:'artwork', id, action:reference ? 'reference' : 'recreate' });
    assert.deepEqual(steps,['register','login','usernameInput']);
  }
});

test('a stale sign-in is checked before acting, and leaving the work abandons the check', async () => {
  const source = readFileSync(new URL('../src/user-interface.js', import.meta.url), 'utf8');
  const body = source.slice(source.indexOf('async function resumeDetailAction('), source.indexOf('function submitDetailGeneration('));
  for (const outcome of ['expired','offline','changed','valid']) {
    const state = { page:'detail', selected:0, authToken:'test-only', loggedIn:true };
    const calls = [];
    const context = { state, checkingAction:null, creationActions:[], sessionIdentityReady:Promise.resolve(), detailArtworks:[work],
      work, lifecycle:new AbortController(), clearActionCheck() { context.checkingAction = null; },
      async validateStoredSession() {
        if (outcome === 'expired') Object.assign(state,{ authToken:'', loggedIn:false });
        if (outcome === 'changed') context.detailArtworks = [];
        return outcome === 'valid' || outcome === 'changed';
      },
      transferToGenerate(reference, checked) { calls.push([reference, checked, state.loggedIn]); } };
    await runInNewContext(body + '\nresumeDetailAction(work,true);',context);
    assert.equal(context.checkingAction,null);
    assert.deepEqual(calls, ['valid','expired'].includes(outcome) ? [[true,true,outcome === 'valid']] : []);
  }
});
