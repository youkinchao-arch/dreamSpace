import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const read = name => readFileSync(new URL(`../src/${name}`, import.meta.url), 'utf8');
test('theme overrides load after shared form and table styles', () => {
  const main = read('main.ts');
  assert.ok(main.indexOf("'./theme.css'") > main.indexOf("'./tables.css'"));
  assert.ok(main.indexOf("'./theme.css'") > main.indexOf("'./forms.css'"));
});
test('root dark theme covers tables, inputs, and sibling modal surfaces', () => {
  const css = read('theme.css');
  for (const selector of ['#app.admin-dark th', '#app.admin-dark td', '#app.admin-dark :is(.input,.select,textarea)', '#app.admin-dark :is(.modal-head,.modal-foot,.audit-pagination)']) assert.ok(css.includes(selector), selector);
  assert.ok(read('App.vue').includes("classList.toggle('admin-dark', value)"));
});
test('content workspace keeps all task fields visible and scrolls its table on narrow screens', () => {
  const css = read('style.css');
  assert.match(css, /main\.page\.content-workspace\.content-workspace-has-detail/);
  assert.match(css, /main\.page\.content-workspace\.content-workspace-has-detail \{ display:grid; grid-template-columns:minmax\(0,2\.2fr\) minmax\(320px,\.8fr\);/);
  assert.match(css, /@media \(max-width: 1360px\)[\s\S]*?main\.page\.content-workspace\.content-workspace-has-detail \{ display:block;/);
  assert.match(css, /generation-tasks-panel table \{ width:100%; min-width:760px;/);
  assert.match(css, /generation-tasks-panel \.table-wrap \{ max-width:100%; max-height:none; overflow:auto;/);
  assert.doesNotMatch(css, /generation-tasks-panel[^\n]*nth-child\(4\)[^\n]*display:none/);
  assert.match(css, /@media \(max-width: 760px\)[\s\S]*?generation-tasks-panel table \{ min-width:760px;/);
  assert.doesNotMatch(read('theme.css'), /generation-tasks-panel :is\(th,td\):nth-child\(4\)[\s\S]*?display:none/);
});
