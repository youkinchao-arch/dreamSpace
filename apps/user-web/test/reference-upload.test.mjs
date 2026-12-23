import assert from 'node:assert/strict';
import test from 'node:test';
import { createReferenceUpload, referenceUploadHint } from '../src/reference-upload.js';
import { setLocale } from '../src/i18n.js';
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

function fixture(test, enabled = true) {
  const nodes = new Map(), accepted = [], requests = [], messages = [];
  const saved = { document: globalThis.document, XMLHttpRequest: globalThis.XMLHttpRequest };
  globalThis.document = {getElementById(id) {
    if (!nodes.has(id)) nodes.set(id, { classList: new Set() });
    const node = nodes.get(id);
    node.classList.remove = node.classList.delete.bind(node.classList);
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
    session: () => 'fixture', canUpload: () => enabled, notify: text => messages.push(text()),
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
test('preview survives failure and retry, but only a valid server key becomes a reference', t => {
  const {flow, requests, nodes, accepted} = fixture(t);
  flow.upload(file);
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
test('cancel or change of draft clears pending preview, ignores a late result, allows the same file again', t => {
  const {flow, requests, nodes, accepted} = fixture(t);
  flow.upload(file);
  const previous = flow.preview;
  nodes.get('referenceUploadCancel').onclick();
  assert.equal(requests[0].aborted,true);
  assert.equal(flow.preview,null);
  assert.equal(flow.busy,false);
  flow.upload(file);
  assert.notEqual(flow.preview,previous);
  requests[0].respond(201,response);
  assert.deepEqual(accepted,[]);
  assert.equal(flow.busy,true);
  requests[1].ontimeout();
  flow.reset();
  assert.equal(flow.preview,null);
  assert.equal(nodes.get('referenceUploadStatus').classList.has('hidden'),true);
});
