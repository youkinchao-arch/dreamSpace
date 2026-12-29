import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createAdminApi, AdminApiError } from '../.test-dist/admin-api.js';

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
