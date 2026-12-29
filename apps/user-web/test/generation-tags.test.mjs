import test from 'node:test';
import assert from 'node:assert/strict';
import { addGenerationTag, generationTagIds, tagQueryAt } from '../src/generation-tags.js';

test('recognizes a hashtag trigger at the caret and preserves the original prompt text', () => {
  const prompt = '山海之间 #动漫';
  assert.equal(tagQueryAt(prompt, prompt.length), '动漫');
  assert.equal(tagQueryAt('请画一个#头像', 8), null);
  assert.equal(tagQueryAt('摄影 #', 3), null);
  assert.equal(tagQueryAt('摄影 #', 5), '');
  assert.equal(prompt, '山海之间 #动漫');
});

test('adds unique structured tags with a five-tag limit', () => {
  const initial = [];
  const first = addGenerationTag(initial, {id:'b',name:'人像'});
  assert.equal(first.added, true);
  assert.deepEqual(first.tags, [{id:'b',name:'人像',slug:''}]);
  assert.equal(addGenerationTag(first.tags, {id:'b',name:'人像'}).reason, 'duplicate');
  const five = ['a','b','c','d','e'].map(id => ({id,name:id}));
  assert.equal(addGenerationTag(five, {id:'f',name:'摄影'}).reason, 'limit');
  assert.deepEqual(generationTagIds([{id:'b'},{id:'a'},{id:'b'}]), ['a','b']);
});
