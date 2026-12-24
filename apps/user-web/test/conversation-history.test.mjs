import { test } from 'node:test';
import assert from 'node:assert/strict';
import { legacyGroups, tasksByConversation } from '../src/conversation-history.js';

const id = number => `00000000-0000-4000-8000-${String(number).padStart(12, '0')}`;
const article = number => `<article data-task-id="${id(number)}"></article>`;
const noRequest = () => assert.fail('ordinary restores do not need a task preflight');

test('malformed or empty cache entries never count against the migration limit', async () => {
  assert.deepEqual(await legacyGroups(null, noRequest), []);
  const cache = [null, 1, {}, { html: 9 }, ...Array(1004).fill({ html: '' }),
    { name: '雪', html: article(1) + article(2) + article(1) },
    { name: 'Rain', html: article(2) }];
  assert.deepEqual(await legacyGroups(cache, noRequest), [
    { name: '雪', taskIds: [id(1), id(2)] },
    { name: 'Rain', taskIds: [id(2)] }
  ], 'preserve ambiguous membership for the server to resolve');
});

test('large caches keep unassigned tasks at either end, never truncate by position', async () => {
  const saved = Array.from({ length: 1003 }, (_, index) => ({ name: String(index), html: article(index) }));
  const tasks = [{ id: id(0), sessionId: null }, { id: id(1), sessionId: 'assigned' }, { id: id(1002) }];
  assert.equal((await legacyGroups(saved.slice(0, 1000), noRequest)).length, 1000);
  assert.deepEqual(await legacyGroups(saved, async () => tasks), [
    { name: '0', taskIds: [id(0)] }, { name: '1002', taskIds: [id(1002)] }
  ]);
  assert.deepEqual(await legacyGroups(saved, async () => []), []);
  await assert.rejects(legacyGroups(saved, async () => { throw new Error('offline'); }), /offline/);
});

test('one large conversation and duplicate membership across conversations stay intact', async () => {
  const html = Array.from({ length: 1001 }, (_, index) => article(index)).join('');
  const saved = [{ name: 'A', html }, { name: 'B', html: article(1000) }];
  assert.deepEqual(await legacyGroups(saved, async () => [{ id: id(1000), sessionId: null }]), [
    { name: 'A', taskIds: [id(1000)] }, { name: 'B', taskIds: [id(1000)] }
  ]);
});

test('timeline order uses creation time and a stable ID tie-breaker within each conversation', () => {
  const record = (index, sessionId, day) => ({ id: id(index), sessionId, createdAt: `2026-12-${day}T00:00:00Z` });
  const input = [record(4, 'A', 12), record(2, 'B', 10), record(1, 'A', 12), record(7, 'A', 10)];
  const groups = tasksByConversation(input);
  assert.deepEqual(groups.get('A').map(row => row.id), [id(7), id(1), id(4)]);
  assert.deepEqual(groups.get('B'), [input[1]]);
  assert.equal(groups.has('C'), false);
  assert.equal(input[0].id, id(4));
});
