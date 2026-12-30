import assert from 'node:assert/strict';
import test from 'node:test';
import { createInspirationDiscovery, discoveryUrl } from '../src/inspiration-discovery.js';

const all = { category: 'recommended', query: '' };
const design = { category: 'design', query: '海报' };
const tag = { id: 'public-tag-id', name: '设计' };
const reply = value => ({ ok: true, json: async () => value });
const page = (ids, nextCursor = null) => reply({ items: ids.map(id => ({ id })), nextCursor });

function fixture() {
  const controller = new AbortController();
  const requests = [], updates = [], suggestions = [];
  const discovery = createInspirationDiscovery({
    signal: controller.signal,
    request: (url, options) => new Promise(resolve => requests.push({ url, options, resolve })),
    onFeed: feed => updates.push(feed),
    onSuggestions: tags => suggestions.push(tags)
  });
  return { controller, requests, updates, suggestions, discovery };
}

test('a tag filters by ID alone, text and cursor stay encoded and category scopes both', () => {
  const params = filters => new URL(discoveryUrl(filters, 'next+/='), 'http://localhost').searchParams;
  assert.deepEqual(Object.fromEntries(params({ ...design, tag })), {
    category: 'design', tag: tag.id, limit: '24', cursor: 'next+/='
  });
  assert.equal(params({ ...all, query: '  #海报 + 100% & 精选  ' }).get('q'), '#海报 + 100% & 精选');
  assert.equal(params(all).has('tag'), false);
  assert.equal(params(all).has('q'), false);
});

test('selecting an AI suggestion searches by real text with category and paging preserved', async () => {
  const { discovery, requests, suggestions } = fixture();
  const ai = { source: 'ai', name: '雪山湖边倒影' };
  const first = discovery.suggest({ ...design, query: '＃湖边' });
  assert.equal(new URL(requests[0].url, 'http://localhost').searchParams.get('q'), '＃湖边');
  requests[0].resolve(reply([tag, ai, { name: 'unknown' }, { source: 'ai', name: ' ' },
    { source: 'ai', name: 42 }, { source: 'ai', name: 'bad', id: 'fake' }]));
  await first;
  assert.deepEqual(suggestions.at(-1), [tag, ai]);
  const params = new URL(discoveryUrl({ ...design, tag: ai }, 'next'), 'http://localhost').searchParams;
  assert.deepEqual(Object.fromEntries(params), { category: 'design', limit: '24', q: ai.name, cursor: 'next' });
});

test('switching category cancels a late first page, including its failure state', async () => {
  const { discovery, updates, requests } = fixture();
  const first = discovery.load(all);
  assert.deepEqual(updates[0], { items: [], cursor: null, loading: true, failed: false });
  const second = discovery.load(design);
  assert.equal(requests[0].options.signal.aborted, true);
  requests[1].resolve(page(['new']));
  await second;
  requests[0].resolve({ ok: false });
  await first;
  assert.deepEqual(discovery.feed.items.map(item => item.id), ['new']);
  assert.equal(discovery.feed.failed, false);
  assert.equal(discovery.feed.loading, false);
  assert.equal(updates.length, 3);
});

test('one request per cursor, one card per work, retry keeps existing results and finishes at the last page', async () => {
  const { discovery, requests } = fixture();
  const first = discovery.load(all);
  await discovery.load(all);
  assert.equal(requests.length, 1);
  requests[0].resolve(page(['a', 'a', 'b'], 'C1'));
  await first;
  const saved = discovery.feed.items;
  const second = discovery.load(all, { more: true });
  await discovery.load(all, { more: true });
  assert.equal(requests.length, 2);
  requests[1].resolve({ ok: false });
  await second;
  assert.equal(discovery.feed.failed, true);
  assert.equal(discovery.feed.items, saved);
  const retry = discovery.load(all, { more: true });
  await discovery.load(all, { more: true });
  assert.equal(requests.length, 3);
  assert.equal(requests[1].url, requests[2].url);
  assert.match(requests[2].url, /cursor=C1/);
  requests[2].resolve(page(['b', 'c']));
  await retry;
  assert.equal(discovery.feed.failed, false);
  assert.deepEqual(discovery.feed.items.map(item => item.id), ['a','b','c']);
  assert.equal(discovery.feed.items[0], saved[0]);
  await discovery.load(all, { more: true });
  assert.equal(requests.length, 3);
});

test('an invalid first page or stuck cursor supports retry, while an empty page is a success', async () => {
  const { discovery, requests } = fixture();
  const first = discovery.load(all);
  requests[0].resolve(reply({ items: null }));
  await first;
  assert.equal(discovery.feed.failed, true);
  const retry = discovery.load(all);
  requests[1].resolve(page(['a'], 'stuck'));
  await retry;
  const more = discovery.load(all, { more: true });
  requests[2].resolve(page(['b'], 'stuck'));
  await more;
  assert.equal(discovery.feed.failed, true);
  assert.equal(discovery.feed.items.length, 1);
  const reset = discovery.load(design);
  requests[3].resolve(page([]));
  await reset;
  assert.deepEqual(discovery.feed, { items: [], cursor: null, loading: false, failed: false });
});

test('return from detail revalidates the loaded range, focuses by ID and drops removed works', async () => {
  const first = Array.from({ length: 24 }, (_, i) => String(i + 1));
  const answers = [page(first, 'p2'), page(['25', '26']), page(first, 'new-p2'), page(['26']), page(first)];
  const visited = [];
  const gallery = createInspirationDiscovery({
    signal: new AbortController().signal, onFeed() {}, onSuggestions() {},
    request: async url => { visited.push(url); return answers.shift(); }
  });
  await gallery.load(all);
  await gallery.load(all, { more: true });
  assert.equal(await gallery.restore(all, '26', () => true), 24);
  assert.match(visited[3], /cursor=new-p2/);
  assert.equal(gallery.feed.items.some(item => item.id === '25'), false);
  assert.equal(await gallery.restore(all, '26', () => true), -1);
  assert.equal(visited.length, 5);
});

test('suggestions are category-aware, tolerate failure and ignore stale JSON after clearing', async () => {
  const { discovery, requests, suggestions } = fixture();
  let finish;
  const first = discovery.suggest(design);
  requests[0].resolve({ ok: true, json: () => new Promise(resolve => { finish = resolve; }) });
  await Promise.resolve();
  assert.match(requests[0].url, /category=design/);
  const second = discovery.suggest(all);
  requests[1].resolve(reply([tag, null, { name: 'missing ID' }]));
  await second;
  finish([{ ...tag, name: 'old' }]);
  await first;
  assert.deepEqual(suggestions.at(-1), [tag]);
  const failed = discovery.suggest(all);
  requests[2].resolve({ ok: false });
  await failed;
  assert.deepEqual(suggestions.at(-1), []);
  await discovery.suggest({ ...all, tag });
  assert.equal(requests.length, 3);
  assert.equal(discovery.feed.failed, false);
});

test('composition, immediate commit, category changes and teardown cancel pending searches', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const { controller, discovery, requests } = fixture();
  discovery.schedule(design, true);
  t.mock.timers.tick(500);
  assert.equal(requests.length, 0);
  discovery.schedule(design);
  t.mock.timers.tick(150);
  const submitted = discovery.load(design);
  t.mock.timers.tick(500);
  assert.equal(requests.length, 1);
  requests[0].resolve(page(['a']));
  await submitted;
  discovery.schedule(design);
  discovery.schedule(all);
  t.mock.timers.tick(260);
  assert.equal(requests.length, 3);
  assert.match(requests[1].url, /feed\?category=recommended/);
  assert.match(requests[2].url, /tags\?category=recommended/);
  controller.abort();
  assert.ok(requests.every(entry => entry.options.signal.aborted));
  discovery.schedule(design);
  t.mock.timers.tick(500);
  assert.equal(requests.length, 3);
});
