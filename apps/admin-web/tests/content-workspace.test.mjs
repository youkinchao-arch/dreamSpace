import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { parse } = require('vue/compiler-sfc');
const source = readFileSync(new URL('../src/App.vue', import.meta.url), 'utf8');

test('task query defaults to today and uses the shared date-range picker', () => {
  assert.match(source, /const contentToday = localDateValue\(new Date\(\)\);\s*const contentFrom = ref\(contentToday\);\s*const contentTo = ref\(contentToday\);/);
  assert.match(source, /function applyContentRange\(range: \{ from: string; to: string \}\)/);
  assert.match(source, /DateRangeFilter mode="date-range" :from="contentFrom" :to="contentTo"[^\n]*@apply="applyContentRange"/);
  assert.doesNotMatch(source, /content-query-toolbar[\s\S]{0,500}type="date"/);
});

test('task images are static in detail and user labels prefer nickname', () => {
  const { descriptor, errors } = parse(source);
  assert.deepEqual(errors, []);
  const imageClickHandlers = [];
  const visit = node => {
    if (node.type === 1) {
      if (node.tag === 'img' && node.props.some(prop => prop.type === 6 && prop.name === 'class' && prop.value?.content.includes('admin-preview-image'))) {
        imageClickHandlers.push(node.props.some(prop => prop.type === 7 && prop.name === 'on' && prop.arg?.content === 'click'));
      }
      for (const child of node.children || []) visit(child);
    } else if (node.type === 9) {
      for (const branch of node.branches) for (const child of branch.children || []) visit(child);
    } else for (const child of node.children || []) visit(child);
  };
  visit(descriptor.template.ast);
  assert.deepEqual(imageClickHandlers, [false]);
  assert.match(source, /return name \|\| account \|\| '未知用户'/);
  assert.doesNotMatch(source, /previewAdminImage|imagePreviewDialog|admin-image-preview/);
});

test('desktop task panels share a grid row and narrow layouts stack', () => {
  const styles = readFileSync(new URL('../src/style.css', import.meta.url), 'utf8');
  assert.match(styles, /content-workspace-has-detail[^\n]*align-items:stretch/);
  assert.match(styles, /@media \(max-width: 1360px\)[\s\S]*?content-workspace-has-detail \{ display:block; \}/);
});

test('inspirations display and filter the same title without replacing the public prompt', () => {
  assert.match(source, /v-model="inspirationQuery"[^>]*placeholder="搜索标题或作者"/);
  assert.match(source, /filteredInspirations[\s\S]*?item\.title \|\| ''[\s\S]*?item\.author \|\| ''/);
  assert.match(source, /class="inspiration-copy">\s*<strong v-if="item.title">{{ item.title }}<\/strong>\s*<details v-if="item.public_prompt"/);
  assert.match(source, /<summary>查看公开提示词<\/summary><p>{{ item.public_prompt }}<\/p>/);
});
