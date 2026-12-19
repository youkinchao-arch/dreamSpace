import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { parse } = require('vue/compiler-sfc');

test('兑换码明细只属于兑换码模块，查看按钮与明细留在同一条件分支', () => {
  const source = readFileSync(new URL('../src/App.vue', import.meta.url), 'utf8');
  const { descriptor, errors } = parse(source);
  assert.deepEqual(errors, []);
  // Parse the Vue template rather than treating adjacent one-line templates as interchangeable.
  const ast = descriptor.template.ast;
  const detailBranches = [];
  const visit = (node, branch = '') => {
    if (node.type === 1) {
      const condition = node.props?.find(p => p.type === 7 && ['if', 'else-if'].includes(p.name));
      if (condition?.exp?.content?.startsWith('page ===')) branch = condition.exp.content;
      if (condition?.exp?.content === 'codeDetailsBatch') detailBranches.push(branch);
    }
    if (node.type === 9) {
      for (const b of node.branches) {
        const condition = b.condition?.content;
        const next = condition?.startsWith('page ===') ? condition : branch;
        if (condition === 'codeDetailsBatch') detailBranches.push(branch);
        for (const child of b.children || []) visit(child, next);
      }
    } else for (const child of node.children || []) visit(child, branch);
  };
  visit(ast);
  assert.deepEqual(detailBranches, ["page === 'codes'"]);
});

test('内容与生成在主页面容器中只渲染一次，且详情仅由用户选择展开', () => {
  const source = readFileSync(new URL('../src/App.vue', import.meta.url), 'utf8');
  const { descriptor, errors } = parse(source);
  assert.deepEqual(errors, []);
  const ast = descriptor.template.ast;
  const teleports = [];
  const contentMains = [];
  const pageMains = [];
  const visit = node => {
    if (node.type === 1) {
      if (node.tag === 'Teleport') teleports.push(node);
      if (node.tag === 'main') {
        const condition = node.props.find(prop => prop.type === 7 && prop.name === 'if')?.exp?.content;
        if (condition === "page === 'content'") contentMains.push(node);
        if (node.props.some(prop => prop.name === 'class' && prop.value?.content === 'page')) pageMains.push(node);
      }
      for (const child of node.children || []) visit(child);
    } else if (node.type === 9) {
      for (const branch of node.branches) for (const child of branch.children || []) visit(child);
    } else for (const child of node.children || []) visit(child);
  };
  visit(ast);

  assert.equal(contentMains.length, 0);
  assert.equal(pageMains.length, 1);
  const contentTeleports = teleports.filter(node => node.props.find(prop => prop.type === 7 && prop.name === 'if')?.exp?.content === "page === 'content'");
  const contentWorkspace = contentTeleports.find(node => node.props.find(prop => prop.type === 6 && prop.name === 'to')?.value?.content === '.content-shell > main.page');
  assert.ok(contentWorkspace);
  assert.match(contentWorkspace.loc.source, /<section v-if="selectedTaskPresent" class="panel section-gap task-detail-panel">/);
  assert.doesNotMatch(contentWorkspace.loc.source, /task\.prompt|prompt-box|提示词/);
  assert.doesNotMatch(source, /selectedTask && false/);
});
