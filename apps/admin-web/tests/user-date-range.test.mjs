import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import ts from 'typescript';
import { ref } from 'vue';
import { createAdminApi } from '../.test-dist/admin-api.js';

const source = readFileSync(new URL('../src/App.vue', import.meta.url), 'utf8');

test('only the user list starts on the all-time preset', () => {
  const picker = source.match(/<DateRangeFilter [^>]+@apply="applyUserRange"[^>]*>/)?.[0];
  assert.match(picker, /:from="userFrom" :to="userTo" :preset="userPreset"/);
  assert.match(picker, /'all'/);
  assert.doesNotMatch(picker, /default-today/);
  for (const handler of ['applyDashboardRange', 'applyAuditRange', 'applyContentRange']) {
    assert.match(source, new RegExp('<DateRangeFilter [^>]+default-today[^>]+@apply="' + handler + '"'));
  }
});

// Exercise the app's actual handlers and API client with a disposable CSV download target.
test('list, totals and export keep the same registration range through pagination and manual changes', async () => {
  const urls = [];
  const api = createAdminApi({
    token: () => 'fixture', unauthorized: () => assert.fail('unexpected expiry'),
    async fetch(url) {
      urls.push(new URL(url, 'http://localhost'));
      return url.includes('/export') ? new Response('email') : Response.json({ items: [{}], total: 24 });
    }
  });
  const code = [
    source.slice(source.indexOf('const users = ref'), source.indexOf('const reconciliation = ref')),
    source.slice(source.indexOf('async function loadUsers('), source.indexOf('function changeUserSort(')),
    source.slice(source.indexOf('function applyUserRange('), source.indexOf('function applyContentRange(')),
    source.slice(source.indexOf('async function exportUsers('), source.indexOf('function editPlan(')),
    '({ userPage, userPreset, loadUsers, applyUserRange, exportUsers })'
  ].join('\n');
  const app = runInNewContext(ts.transpile(code, { target: ts.ScriptTarget.ES2022 }), {
    ref, api, URL, document: { createElement: () => ({ click() {} }) }, showToast() {}
  });

  async function checkPage(page, from, to, preset) {
    await app.exportUsers();
    assert.equal(app.userPage.value, page);
    assert.equal(app.userPreset.value, preset);
    assert.deepEqual(urls.map(url => url.pathname.split('/').pop()), ['page', 'summary', 'export']);
    for (const { pathname, searchParams } of urls.splice(0)) {
      assert.equal(searchParams.get('from'), from);
      assert.equal(searchParams.get('to'), to);
      if (!pathname.endsWith('/summary')) assert.equal(searchParams.get('page'), String(page));
    }
  }
  await app.loadUsers();
  await checkPage(1, '', '', 'all');
  app.userPage.value++;
  await app.loadUsers();
  await checkPage(2, '', '', 'all');
  for (const [from, to, preset] of [
    ['2026-01-01', '2026-01-07', '7d'], ['2025-12-01', '2026-02-01', ''], ['', '', 'all']
  ]) {
    app.applyUserRange({ from, to, preset });
    await new Promise(setImmediate);
    await checkPage(1, from, to, preset);
    app.userPage.value++;
    await app.loadUsers();
    await checkPage(2, from, to, preset);
  }
});
