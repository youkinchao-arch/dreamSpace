import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createAdminApi, AdminApiError } from '../.test-dist/admin-api.js';
import ModelSettings from '../.test-dist/components/AiTagModelSettings.js';
import { content, element, flush, nodes, renderer } from './support/vue-renderer.mjs';

const model = { id: 'model-1', displayName: '标签模型', modelCode: 'tag-default', providerCode: 'openai',
  providerName: 'OpenAI', providerModelId: 'gpt-tag-1', protocol: 'openai_chat', baseUrl: 'https://api.example.test/v1',
  keyConfigured: true, configured: true, timeoutMs: 30000, maxRetries: 1, status: 'active', version: 3,
  updatedBy: 'admin', updatedAt: '2026-12-29T06:00:00Z' };
const input = { displayName: '标签模型', modelCode: 'tag-default', providerCode: 'openai', providerName: 'OpenAI',
  providerModelId: 'gpt-tag-1', protocol: 'openai_chat', baseUrl: 'https://api.example.test/v1', apiKey: '',
  timeoutMs: 30000, maxRetries: 1, enabled: true, expectedVersion: 3 };

function api(fetch) {
  return createAdminApi({ token: () => 'test-session', unauthorized: () => assert.fail('unexpected expiry'), fetch });
}

test('AI tag model list parses an array response', async () => {
  const client = api(async (url, options) => {
    assert.equal(url, '/api/admin/models/ai-tag-analysis');
    assert.equal(options.method, 'GET');
    return Response.json([model]);
  });
  assert.deepEqual(await client.aiTagModelSettings(), [model]);
});

test('AI tag model create sends enabled state and credentials only in the body', async () => {
  const client = api(async (url, options) => {
    assert.equal(url, '/api/admin/models/ai-tag-analysis');
    assert.equal(options.method, 'POST');
    assert.deepEqual(JSON.parse(options.body), input);
    return Response.json(model);
  });
  assert.deepEqual(await client.createAiTagModelSettings(input), model);
});

test('AI tag model edit, toggle and delete use resource endpoints', async () => {
  const calls = [];
  const client = api(async (url, options) => {
    calls.push([url, options.method, options.body && JSON.parse(options.body)]);
    return options.method === 'DELETE' ? new Response(null, { status: 204 }) : Response.json(model);
  });
  await client.saveAiTagModelSettings('model-1', input);
  await client.toggleAiTagModelSettings('model-1', false, 4);
  await client.deleteAiTagModelSettings('model-1');
  assert.deepEqual(calls, [
    ['/api/admin/models/ai-tag-analysis/model-1', 'PUT', input],
    ['/api/admin/models/ai-tag-analysis/model-1', 'PATCH', { enabled: false, expectedVersion: 4 }],
    ['/api/admin/models/ai-tag-analysis/model-1', 'DELETE', undefined],
  ]);
});

test('AI tag model errors are surfaced instead of treated as success', async () => {
  const client = api(async () => new Response(null, { status: 409 }));
  await assert.rejects(client.toggleAiTagModelSettings('model-1', true, 3),
    error => error instanceof AdminApiError && error.status === 409);
});

async function withEditor(overrides, run) {
  const root = element('root');
  const app = renderer.createApp(ModelSettings, {
    api: { aiTagModelSettings: async () => [model], ...overrides }, canWrite: true
  });
  const button = label => nodes(root, n => n.tag === 'button' && content(n).includes(label))[0];
  const dialog = () => nodes(root, n => n.props.role === 'dialog')[0];
  const submit = () => nodes(root, n => n.tag === 'form')[0].props.onSubmit({preventDefault() {}});
  try {
    app.mount(root);
    await flush();
    button('编辑配置').props.onClick();
    await flush();
    const field = nodes(dialog(), n => n.tag === 'input')[0];
    field.value = '编辑后';
    field.dispatchEvent(new Event('input'));
    await flush();
    await run({ root, button, dialog, submit, field });
  } finally { app.unmount(); }
}

test('a single successful save closes the model editor and refreshes the list', async () => {
  let saved = false, calls = 0, finish;
  await withEditor({
    aiTagModelSettings: async () => [saved ? { ...model, displayName: '编辑后' } : model],
    async saveAiTagModelSettings(id, body) {
      assert.equal(id, model.id);
      assert.equal(body.expectedVersion, model.version);
      calls++;
      await new Promise(resolve => { finish = resolve; });
      saved = true;
    }
  }, async ({ root, dialog, submit }) => {
    const pending = submit();
    submit();
    await flush();
    assert.ok(dialog());
    assert.equal(calls, 1);
    finish();
    await pending;
    await flush();
    assert.equal(Boolean(dialog()), false);
    assert.match(content(root), /编辑后/);
    assert.match(content(root), /保存成功/);
  });
});

test('an unsuccessful model write keeps the editable draft, a failed refresh does not resubmit it', async () => {
  let calls = 0;
  await withEditor({
    aiTagModelSettings: async () => { if (calls) throw Error(); return [model]; },
    saveAiTagModelSettings: async () => { if (++calls === 1) throw Error(); }
  }, async ({ root, dialog, submit, field }) => {
    await submit(); await flush();
    assert.match(content(dialog()), /保存失败/);
    assert.equal(field.value, '编辑后');
    await submit(); await flush();
    assert.equal(Boolean(dialog()), false);
    assert.equal(calls, 2);
    assert.match(content(root), /保存成功/);
    assert.match(content(root), /列表读取失败/);
  });
});
