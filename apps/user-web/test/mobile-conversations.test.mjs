import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { newGenerationDraft } from '../src/generation-parameters.js';

const source = readFileSync(new URL('../src/user-interface.js', import.meta.url), 'utf8');
function between(start, end) {
  const from = source.indexOf(start);
  const to = source.indexOf(end, from);
  assert.ok(from >= 0 && to > from);
  return source.slice(from, to);
}

// Run the controller used by the Vue picker with no browser, network or account.
function fixture() {
  const state = { draft: newGenerationDraft(), currentSessionId: null, authToken: 'first', loggedIn: true, page: 'generate' };
  const timeline = { scrollTop: 28 };
  const context = {
    state, document: { getElementById: () => timeline, querySelectorAll: () => [] },
    workspace: { compact: true, open() { this.opened = true; }, close() { this.opened = false; } },
    upload: {}, referenceImportRequest: null, submitting: false, historyReady: false, historyRequest: null,
    picker: { close() {} }, toast: { textContent: '' }, applyDraft() {}, persistCurrentSession() {}, changeDraftContext() {},
    previousDraft: null, sessionTimelines: new Map([['A', ''], ['B', '']]),
    serverTasks: new Map(), newGenerationDraft, t: key => key, showToast(fn) { context.message = fn(); },
    loadSession(id) { state.currentSessionId = id; }, renderNewConversationState() { state.currentSessionId = null; },
    conversations: { connect(api) { context.api = api; } }, confirm: () => false
  };
  runInNewContext([
    between('const phoneDrafts =', 'function persistCurrentSession('),
    between('function ensureHistory(', 'function clearGenerationHistory('),
    between('function discardDeletedEdit(', "document.getElementById('timeline').addEventListener('click', async")
  ].join('\n'), context);
  return context;
}

test('switching keeps the initial draft and each conversation independent, including references and privacy', () => {
  const { state, api, workspace } = fixture();
  Object.assign(state.draft, { prompt: 'Clouds', reference: 'reference/a', resolution: '4K' });
  const initial = state.draft;
  api.select('A');
  assert.deepEqual(state.draft, newGenerationDraft());
  Object.assign(state.draft, { prompt: 'Mountain', privateContent: true, sourceTaskId: 'source' });
  const edited = state.draft;
  api.select('B');
  assert.deepEqual(state.draft, newGenerationDraft());
  api.select('A');
  assert.equal(state.draft, edited);
  assert.equal(workspace.opened, false);
  api.select(null);
  assert.equal(state.draft, initial);
  assert.equal(workspace.opened, true);
  api.select('A');
  assert.equal(state.draft, edited);
});

test('new conversation confirms overwriting an unsent draft even when it is parked', () => {
  const f = fixture();
  const { state, api } = f;
  state.draft.prompt = 'Keep';
  api.select(null, true);
  assert.equal(state.draft.prompt, 'Keep');
  api.select('A');
  state.draft.count = 2;
  api.select(null, true);
  assert.equal(state.currentSessionId, 'A');
  f.confirm = () => true;
  api.select(null, true);
  assert.deepEqual(state.draft, newGenerationDraft());
  api.select('A');
  assert.equal(state.draft.count, 2);
  api.select(null);
  assert.deepEqual(state.draft, newGenerationDraft());
});

test('the picker cannot abandon busy uploads, pending retries or unconfirmed submissions', () => {
  const f = fixture();
  for (const [target, key] of [[f, 'submitting'], [f, 'referenceImportRequest'], [f.upload, 'busy'],
    [f.upload, 'pending'], [f.state.draft, 'importFailed']]) {
    target[key] = true;
    assert.equal(f.api.available(), false);
    assert.match(f.message, /waitToSwitch|refUploadFailed/);
    target[key] = false;
    assert.equal(f.api.available(), true);
  }
  f.api.select('no-longer-available');
  assert.equal(f.message, 'errors.conversationUnavailable');
  assert.equal(f.state.currentSessionId, null);
  f.state.loggedIn = false;
  assert.equal(f.api.available(), false);
});

test('profile links and picker share a single in-flight request, including forced refreshes', async () => {
  const f = fixture();
  let resolve, calls = 0;
  f.historyReady = true;
  f.restoreServerHistory = () => new Promise(done => { calls++; resolve = done; });
  const refresh = f.ensureHistory('new-work');
  const picker = f.api.load();
  assert.equal(calls, 1);
  assert.equal(f.ensureHistory(), refresh);
  f.state.authToken = 'another-account';
  f.historyReady = true;
  resolve();
  assert.equal(await picker, null);
  assert.equal(f.historyRequest, null);
});

test('an inline retry replaces the phone toast and leaves the draft intact', async () => {
  const f = fixture();
  f.state.draft.prompt = 'No refresh needed';
  let removed;
  f.toast = { textContent: 'generation.reopenConversations', classList: { remove(name) { removed = name; } } };
  f.restoreServerHistory = async () => {};
  assert.equal(await f.api.load(), null);
  assert.equal(removed, 'show');
  f.restoreServerHistory = async () => { f.historyReady = true; };
  assert.equal((await f.api.load()).entries.length, 0);
  assert.equal(f.state.draft.prompt, 'No refresh needed');
});

test('an acknowledged deletion only clears its confirmed edit, never a different or newer draft', () => {
  const f = fixture();
  const { state, api } = f;
  const task = { sessionId: 'A', id: 'source' };
  api.select('A');
  const edited = Object.assign(state.draft, { prompt: 'original', sourceTaskId: task.id });
  const sent = { ...edited };
  state.draft.prompt = 'kept typing';
  f.discardDeletedEdit(task, edited, sent);
  assert.equal(state.draft.prompt, 'kept typing');
  api.select('B');
  state.draft.prompt = 'other';
  f.discardDeletedEdit(task, edited, { ...edited });
  assert.equal(state.draft.prompt, 'other');
  api.select('A');
  assert.deepEqual(state.draft, newGenerationDraft());
});
