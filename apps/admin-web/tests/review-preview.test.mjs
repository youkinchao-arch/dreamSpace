import { test } from 'node:test';
import assert from 'node:assert/strict';
// Bare Node cannot load TypeScript source; package test script builds this bundle first.
import { createAdminApi, AdminApiError } from '../.test-dist/admin-api.js';

test('review preview uses its authenticated endpoint, not approved download', async () => {
  const api = createAdminApi({
    token: () => 'test-session', unauthorized: () => assert.fail('unexpected expiry'),
    fetch: async (url, options) => {
      assert.equal(url, '/api/admin/generation/assets/asset-1/preview');
      assert.equal(options.headers.Authorization, 'Bearer test-session');
      assert.equal(options.cache, 'no-store');
      assert.equal(options.redirect, 'error');
      return new Response(new Blob(['test image'], { type: 'image/png' }));
    },
  });
  const url = await api.reviewAssetImage('asset-1');
  assert.match(url, /^blob:/);
  URL.revokeObjectURL(url);
  assert.equal(api.reviewAssetDownloadUrl('asset-1'), '/api/admin/generation/assets/asset-1/download');
});

test('expired preview session triggers login and does not produce an image URL', async () => {
  let expired = 0;
  const api = createAdminApi({ token: () => 'expired', unauthorized: () => expired++, fetch: async () => new Response('', { status: 401 }) });
  await assert.rejects(api.reviewAssetImage('asset-1'), error => error instanceof AdminApiError && error.status === 401);
  assert.equal(expired, 1);
});

test('manual release sends only the confirmed identity, hold and reason and never repeats a conflict', async () => {
  let count = 0;
  const decision = { userId:'owner', points:20, reason:'No delivered result' };
  const api = createAdminApi({
    token: () => 'test-session', unauthorized: () => assert.fail('unexpected expiry'),
    fetch: async (url, options) => {
      count++;
      assert.equal(url,'/api/admin/generation/tasks/task%2Fone/release');
      assert.equal(options.method,'POST');
      assert.equal(options.headers.Authorization, 'Bearer test-session');
      assert.deepEqual(JSON.parse(options.body),decision);
      return count === 1 ? Response.json({taskId:'task/one',releasedPoints:20,status:'failed'})
        : Response.json({message:'Task changed'},{status:409});
    },
  });
  assert.deepEqual(await api.releaseGeneration('task/one',decision),{taskId:'task/one',releasedPoints:20,status:'failed'});
  await assert.rejects(api.releaseGeneration('task/one',decision), e => e instanceof AdminApiError && e.status === 409);
  assert.equal(count,2);
});

test('unavailable image returns an explicit error', async () => {
  const api = createAdminApi({ token: () => 'test', unauthorized: () => assert.fail('unexpected expiry'), fetch: async () => new Response('', { status: 404 }) });
  await assert.rejects(api.reviewAssetImage('asset-1'), error => error instanceof AdminApiError && error.status === 404);
});
