import { test } from 'node:test';
import assert from 'node:assert/strict';
import { preserveSelectedReviewTask } from '../.test-dist/review-workspace.js';

test('review workspace stays unselected until the operator opens a task and preserves valid selection after refresh', () => {
  const tasks = [{id:'newest'}, {id:'older'}];
  assert.equal(preserveSelectedReviewTask(tasks), undefined);
  assert.equal(preserveSelectedReviewTask(tasks, 'older').id, 'older');
  assert.equal(preserveSelectedReviewTask([], 'missing'), undefined);
});
