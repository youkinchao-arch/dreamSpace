import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const contract = readFileSync(new URL('../openapi.yaml', import.meta.url), 'utf8');
test('monitor and dashboard drilldown paths match implemented read APIs', () => {
  for (const path of [
    '/api/admin/dashboard/snapshot','/api/admin/dashboard/details',
    '/api/admin/generation/tasks/{taskId}',
    '/api/admin/operations/monitor/snapshot','/api/admin/operations/monitor/trends',
    '/api/admin/operations/monitor/errors','/api/admin/operations/monitor/instances'
    ,'/api/admin/operations/monitor/jobs','/api/admin/operations/monitor/lifecycle'
    ,'/api/admin/users/{id}/recharge-result'
    ,'/api/admin/users/page','/api/admin/users/summary','/api/admin/users/export'
  ]) assert.match(contract,new RegExp(`^  ${path.replaceAll('/','\\/')}:`,'m'));
  assert.match(contract,/eventBasis: \{ type: string, const: charge\.created_at \}/);
  assert.match(contract,/status: \{ type: string, enum: \[current, stale, unknown\] \}/);
  assert.match(contract,/name: windowMinutes, schema: \{ type: integer, minimum: 5, maximum: 10080/);
  assert.match(contract,/enum: \[minute, hour, day\]/);
  assert.match(contract,/non_heap_used_bytes/);
  assert.match(contract,/gc_collection_time_ms/);
  assert.match(contract,/name: pageSize, schema: \{ type: integer, minimum: 1, maximum: 100, default: 20 \}/);
});
