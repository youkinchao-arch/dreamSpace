import { test } from 'node:test';
import assert from 'node:assert/strict';
import { groupVideoEvents, preserveSelectedReviewTask } from '../.test-dist/review-workspace.js';

test('collapse only consecutive normal checks without losing errors, node changes or operator evidence', () => {
  const row = {actor:'worker',role:'primary',version:1,stage:'polling',action:'claim'};
  const check = [row,{...row,action:'wait'}];
  const rows = [...check,...check,{...row,action:'wait',reason:'暂时无法查询'},...check,
    {...row,role:'backup'}, {...row,version:2}, {...row,actor:'operator'}, {...row,evidence:'ticket'},
    {...row,stage:'saving'}, {...row,action:'auto_approve',stage:'approved'}];
  const groups = groupVideoEvents(rows);
  assert.deepEqual(groups.map(group=>group.length),[4,1,2,1,1,1,1,1,1]);
  assert.deepEqual(groups.flat(),rows);
  assert.deepEqual(groupVideoEvents([]),[]);
});

test('review workspace stays unselected until the operator opens a task and preserves valid selection after refresh', () => {
  const tasks = [{id:'newest'}, {id:'older'}];
  assert.equal(preserveSelectedReviewTask(tasks), undefined);
  assert.equal(preserveSelectedReviewTask(tasks, 'older').id, 'older');
  assert.equal(preserveSelectedReviewTask([], 'missing'), undefined);
});
