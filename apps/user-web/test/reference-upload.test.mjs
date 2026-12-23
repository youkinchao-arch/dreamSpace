import assert from 'node:assert/strict';
import test from 'node:test';
import { createReferenceUpload, referenceUploadHint } from '../src/reference-upload.js';
import { UiError, setLocale, t as translate } from '../src/i18n.js';
await setLocale('zh-CN');

test('the reference button distinguishes loading, retry, text-only, no route and ready', () => {
  const route = { loaded: true, generation: true, reference: true };
  for (const [state, key] of [
    [{}, 'referenceLoading'],
    [{ failed: true }, 'referenceLoadFailed'],
    [{ loaded: true, reference: true, generation: false }, 'noModelRoute'],
    [{ ...route, reference: false }, 'referenceOff'],
    [route, 'addReference'],
    [{ ...route, busy: true }, 'referenceUploadInProgress'],
    [{ ...route, submitting: true }, 'submitting']
  ]) assert.equal(referenceUploadHint(state), 'generation.' + key);
});

function fixture(test, enabled = true, prepare = async file => file) {
  const nodes = new Map(), accepted = [], requests = [], messages = [];
  const saved = { document: globalThis.document, XMLHttpRequest: globalThis.XMLHttpRequest };
  globalThis.document = {getElementById(id) {
    if (!nodes.has(id)) nodes.set(id, { classList: new Set() });
    const node = nodes.get(id);
    node.classList.remove = (...names) => names.forEach(name => node.classList.delete(name));
    return node;
  }};
  globalThis.XMLHttpRequest = class {
    upload = {};
    open(method, path) { this.path = path; this.method = method; }
    setRequestHeader() {}
    send(body) { this.body = body; requests.push(this); }
    abort() { this.aborted = true; }
    respond(code, result) { this.status = code; this.responseText = JSON.stringify(result); this.onload(); }
  };
  const flow = createReferenceUpload({
    prepare, session: () => 'fixture', canUpload: () => enabled, notify: text => messages.push(text()),
    refresh() {}, accept: (key, url) => accepted.push({key,url}),
  });
  test.after(() => {
    flow.reset();
    accepted.forEach(item => URL.revokeObjectURL(item.url));
    Object.assign(globalThis, saved);
  });
  return { nodes, accepted, requests, messages, flow };
}
const file = new File(['isolated'], 'example.png', { type: 'image/png' });
const response = {referenceObjectKey:'reference/11111111-1111-1111-1111-111111111111'};

test('a disabled route, non-image or oversized file makes no upload request', t => {
  const off = fixture(t, false);
  off.flow.upload(file);
  assert.equal(off.messages.length, 1);
  assert.equal(off.flow.preview, null);
  assert.equal(off.requests.length, 0);
});
test('invalid files do not replace the draft or create an upload', t => {
  const f = fixture(t);
  f.flow.upload(new File(['no'], 'wrong.txt', {type:'text/plain'}));
  f.flow.upload({size:49_000_001, type:'image/jpeg'});
  assert.equal(f.messages.length, 2);
  assert.equal(f.flow.preview, null);
  assert.equal(f.requests.length, 0);
});
test('preview survives failure and retry, but only a valid server key becomes a reference', async t => {
  const {flow, requests, nodes, accepted} = fixture(t);
  await flow.upload(file);
  const preview = flow.preview;
  assert.match(preview,/^blob:/);
  assert.equal(flow.busy,true);
  assert.equal(requests[0].method,'POST');
  assert.equal(requests[0].path,'/api/user/generation/reference-images');
  assert.equal(requests[0].body.get('file').name, file.name);
  requests[0].upload.onprogress({lengthComputable:true,loaded:5,total:10});
  assert.equal(nodes.get('referenceUploadProgress').value,50);
  requests[0].respond(503,{});
  assert.equal(flow.busy,false);
  assert.equal(flow.preview,preview);
  assert.equal(nodes.get('referenceUploadRetry').classList.has('hidden'),false);
  nodes.get('referenceUploadRetry').onclick();
  requests[1].respond(201,{referenceObjectKey:'blob:fake'});
  assert.deepEqual(accepted,[]);
  nodes.get('referenceUploadRetry').onclick();
  requests[2].respond(201,response);
  assert.deepEqual(accepted,[{key:response.referenceObjectKey,url:preview}]);
  assert.equal(flow.preview,null);
  assert.equal(nodes.get('referenceUploadStatus').classList.has('hidden'),true);
});
test('cancel or change of draft clears pending preview, ignores a late result, allows the same file again', async t => {
  const {flow, requests, nodes, accepted} = fixture(t);
  await flow.upload(file);
  const previous = flow.preview;
  nodes.get('referenceUploadCancel').onclick();
  assert.equal(requests[0].aborted,true);
  assert.equal(flow.preview,null);
  assert.equal(flow.busy,false);
  await flow.upload(file);
  assert.notEqual(flow.preview,previous);
  requests[0].respond(201,response);
  assert.deepEqual(accepted,[]);
  assert.equal(flow.busy,true);
  requests[1].ontimeout();
  flow.reset();
  assert.equal(flow.preview,null);
  assert.equal(nodes.get('referenceUploadStatus').classList.has('hidden'),true);
});

test('preparation locks the draft and a late conversion cannot replace the next selection', async t => {
  const resolvers = [];
  const {flow, requests, nodes} = fixture(t, true, () => new Promise(resolve => resolvers.push(resolve)));
  const first = flow.upload(file);
  assert.equal(flow.pending, true);
  assert.equal(flow.busy, true);
  assert.equal(flow.preview, null);
  assert.equal(nodes.get('referenceUploadMessage').textContent, translate('generation.refPreparing'));
  await flow.upload(file);
  assert.equal(resolvers.length, 1);
  flow.reset();
  const second = flow.upload(file);
  resolvers[0](file);
  await first;
  assert.equal(requests.length, 0);
  const resized = new File(['resized'], 'reference.jpg', {type: 'image/jpeg'});
  resolvers[1](resized);
  await second;
  assert.equal(requests.length, 1);
  assert.equal(requests[0].body.get('file').name, 'reference.jpg');
  requests[0].onerror();
  await nodes.get('referenceUploadRetry').onclick();
  assert.equal(resolvers.length, 2);
  assert.equal(await requests[1].body.get('file').text(), 'resized');
});

test('100% sent is still processing and never accepted before a valid key', async t => {
  const {flow, requests, nodes, accepted} = fixture(t);
  await flow.upload(file);
  const xhr = requests[0];
  const message = nodes.get('referenceUploadMessage');
  xhr.upload.onprogress({lengthComputable:true,loaded:999,total:1000});
  assert.equal(message.textContent, translate('generation.refUploadProgress', {p0:99}));
  xhr.upload.onprogress({lengthComputable:true,loaded:1000,total:1000});
  assert.equal(message.textContent, translate('generation.refProcessing'));
  xhr.upload.onload();
  assert.ok(nodes.get('referenceUploadProgress').classList.has('hidden'));
  assert.ok(flow.busy && flow.pending);
  assert.deepEqual(accepted, []);
  xhr.respond(201, {referenceObjectKey:'reference/'+'-'.repeat(36)});
  assert.equal(flow.busy, false);
  assert.ok(flow.pending);
  assert.deepEqual(accepted, []);
  await nodes.get('referenceUploadRetry').onclick();
  requests[1].respond(201, {referenceObjectKey: [response.referenceObjectKey]});
  assert.equal(flow.pending, true);
  assert.deepEqual(accepted, []);
  await nodes.get('referenceUploadRetry').onclick();
  requests[2].respond(201, response);
  assert.equal(flow.pending, false);
  assert.equal(accepted.length, 1);
});

test('incompatible photo offers a new selection and a cancel instead of a futile retry', async t => {
  const {flow, requests, nodes} = fixture(t, true, async () => {throw new UiError('generation.refHeicUnavailable');});
  await flow.upload(file);
  assert.equal(requests.length, 0);
  assert.equal(nodes.get('referenceUploadMessage').textContent, translate('generation.refHeicUnavailable'));
  assert.ok(nodes.get('referenceUploadRetry').classList.has('hidden'));
  assert.ok(!nodes.get('referenceUploadChoose').classList.has('hidden'));
  assert.equal(flow.pending, true);
  nodes.get('referenceUploadCancel').onclick();
  assert.equal(flow.pending, false);
});

test('network, validation, session and gateway errors are localized and only transient errors can retry', async t => {
  const {flow, requests, nodes} = fixture(t);
  for (const [code,key,action] of [
    [400,'errors.referenceDimensions','choose'], [401,'errors.sessionExpired'], [403,'generation.refUploadDenied'],
    [413,'generation.refTransferTooLarge','choose'], [415,'errors.referenceUnreadable','choose'],
    [429,'errors.rateLimited','retry'], [503,'generation.refSaveFailed','retry'],
    [504,'generation.refUploadTimeout','retry'], [200,'generation.refSaveFailed','retry'],
    ['network','generation.refNetworkFailed','retry'], ['timeout','generation.refUploadTimeout','retry']
  ]) {
    await flow.upload(file);
    const xhr = requests.at(-1);
    if (code === 400) xhr.respond(code, {messageKey:key, code:'INVALID_REQUEST', message:'private'});
    else if (code === 'network') xhr.onerror();
    else if (code === 'timeout') xhr.ontimeout();
    else { xhr.status = code; xhr.responseText = '<html>gateway diagnostics</html>'; xhr.onload(); }
    assert.equal(nodes.get('referenceUploadMessage').textContent, translate(key));
    assert.equal(nodes.get('referenceUploadRetry').classList.has('hidden'), action !== 'retry');
    assert.equal(nodes.get('referenceUploadChoose').classList.has('hidden'), action !== 'choose');
    assert.equal(flow.busy, false);
    assert.equal(flow.pending, true);
  }
});
