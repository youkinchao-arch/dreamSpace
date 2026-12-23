import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createAdminApi, AdminApiError } from '../.test-dist/admin-api.js';
import { formFor, supportsReferenceImage, requestFor } from '../.test-dist/model-configuration.js';

test('model list and editor agree on the configured reference capability after switching', () => {
  for (const [capabilities, expected] of [['{"referenceImage":true}', true], ['{"referenceImage":false}', false],
    ['{"referenceImage":"false"}', false], ['{}', false], ['null', false], ['invalid', false]]) {
    const model = { model_code: 'test', provider_code: 'openai', display_name: 'Test', model_status: 'active',
      provider_model_id: 'gpt-image-2', capabilities };
    const endpoint = { credential_configured: true, base_url: 'https://model.example.test', protocol: 'openai_images' };
    const group = { model, primary: endpoint, backup: endpoint };
    const form = formFor(group);
    assert.equal(supportsReferenceImage(model), expected);
    assert.equal(form.referenceImage, expected);
    const saved = requestFor(form, group);
    assert.equal(saved.referenceImage, expected);
    assert.equal(saved.primary.apiKey, undefined);
    assert.equal(saved.backup.apiKey, undefined);
  }
});

for (const status of [200, 204]) {
  for (const enabled of [true, false]) {
    test(`model toggle ${enabled} accepts empty HTTP ${status}`, async () => {
      const api = createAdminApi({
        token: () => 'test-session', unauthorized: () => assert.fail('unexpected expiry'),
        fetch: async (url, options) => {
          assert.equal(url, '/api/admin/models/model-1');
          assert.equal(options.method, 'PATCH');
          assert.deepEqual(JSON.parse(options.body), { enabled });
          return new Response(null, { status });
        },
      });
      assert.equal(await api.toggleModel('model-1', enabled), undefined);
    });
  }
}
test('model list still parses JSON after a successful toggle', async () => {
  const rows = [{ model_id: 'model-1', model_status: 'active' }];
  const api = createAdminApi({ token: () => 'test', unauthorized: () => {}, fetch: async (url) =>
    url.endsWith('/models') ? Response.json(rows) : new Response(null, { status: 200 }) });
  await api.toggleModel('model-1', true);
  assert.deepEqual(await api.models(), rows);
});
test('failed model toggle must not be treated as success', async () => {
  const api = createAdminApi({ token: () => 'test', unauthorized: () => {}, fetch: async () => new Response(null, { status: 403 }) });
  await assert.rejects(api.toggleModel('model-1', true), error => error instanceof AdminApiError && error.status === 403);
});
