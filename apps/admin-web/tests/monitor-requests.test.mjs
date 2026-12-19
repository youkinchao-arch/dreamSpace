import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createAdminApi, AdminApiError } from '../.test-dist/admin-api.js';

test('leaving the monitor aborts every pending section without expiring authentication', async () => {
  const controller = new AbortController();
  let calls = 0;
  const api = createAdminApi({ token: () => 'monitor-test', unauthorized: () => assert.fail('abort is not authentication expiry'),
    fetch: async (url, options) => {
      assert.equal(options.headers.Authorization, 'Bearer monitor-test');
      calls++;
      return new Promise((_, reject) => options.signal.addEventListener('abort', () => reject(new Error('cancelled')), { once: true }));
    }
  });
  const pending = [api.monitorSnapshot(controller.signal), api.monitorTrends(24, 'hour', controller.signal), api.monitorErrors(24, controller.signal), api.monitorInstances(controller.signal)];
  controller.abort();
  const result = await Promise.allSettled(pending);
  assert.equal(calls, 4);
  assert.ok(result.every(row => row.status === 'rejected' && row.reason instanceof AdminApiError));
});

test('optional instance storage reports unavailable without invalidating the trend response', async () => {
  const api = createAdminApi({ token: () => 'monitor-test', unauthorized: () => assert.fail('unexpected expiry'),
    fetch: async url => Response.json(url.includes('/instances') ? { status: 'unavailable', instances: [] } : { status: 'available', points: [{requests:0,p95_ms:null}] })
  });
  const [instances, trends] = await Promise.all([api.monitorInstances(), api.monitorTrends()]);
  assert.equal(instances.status, 'unavailable');
  assert.equal(trends.points[0].p95_ms, null);
});
