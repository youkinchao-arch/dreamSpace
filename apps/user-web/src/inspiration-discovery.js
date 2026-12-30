import { publicInspiration } from './public-author.js';

const pageSize = 24;

export function discoveryUrl({ category, query = '', tag = null }, cursor = null) {
  const params = new URLSearchParams({ category, limit: String(pageSize) });
  if (tag?.source === 'ai') params.set('q', tag.name);
  else if (tag?.id) params.set('tag', tag.id);
  else if (query.trim()) params.set('q', query.trim());
  if (cursor) params.set('cursor', cursor);
  return '/api/user/inspirations/feed?' + params;
}

// Keep autocomplete independent of the gallery. Either response may arrive after
// a category change, including while its JSON body is still being decoded.
export function createInspirationDiscovery({ signal, onFeed, onSuggestions, request = fetch }) {
  let feed = { items: [], cursor: null, loading: false, failed: false };
  let pageRequest, tagsRequest, timer, firstPage;
  let suggestOnInput = false;
  const publish = change => {
    feed = { ...feed, ...change };
    onFeed(feed);
  };
  function cancelPage() {
    clearTimeout(timer);
    timer = null;
    pageRequest?.abort();
    pageRequest = null;
  }
  function cancelSuggestions() {
    suggestOnInput = false;
    tagsRequest?.abort();
    tagsRequest = null;
    onSuggestions([]);
  }
  signal.addEventListener('abort', () => {
    cancelPage();
    tagsRequest?.abort();
  }, { once: true });

  async function suggest({ category, query, tag }) {
    cancelSuggestions();
    if (signal.aborted || tag) return;
    const operation = new AbortController();
    tagsRequest = operation;
    const params = new URLSearchParams({ category, q: query.trim(), limit: '8' });
    try {
      const response = await request('/api/user/inspirations/tags?' + params, { cache: 'no-store', signal: operation.signal });
      if (!response.ok || operation.signal.aborted) return;
      const tags = await response.json();
      if (!operation.signal.aborted && Array.isArray(tags)) {
        onSuggestions(tags.filter(tag => {
          if (tag?.source === 'ai') return !tag.id && typeof tag.name === 'string' && tag.name.trim();
          return tag?.id && (tag.name || tag.slug);
        }));
      }
    } catch { /* The empty suggestion list leaves history and text search available. */ }
  }

  async function load(filters, { more = false, refresh = false } = {}) {
    const key = discoveryUrl(filters);
    if (signal.aborted) return;
    if (more && (feed.loading || !feed.cursor || firstPage !== key)) return;
    if (!more && !refresh && !timer && firstPage === key && !feed.failed) return;
    cancelPage();
    firstPage = key;
    const operation = new AbortController();
    pageRequest = operation;
    const cursor = more ? feed.cursor : null;
    publish({ loading: true, failed: false, items: more ? feed.items : [], cursor });
    try {
      const response = await request(discoveryUrl(filters, cursor), { cache: 'no-store', signal: operation.signal });
      if (!response.ok) throw new Error('feed');
      const page = await response.json();
      if (operation.signal.aborted) return;
      if (!Array.isArray(page?.items) || page.items.some(item => !item?.id)
          || (page.nextCursor != null && (typeof page.nextCursor !== 'string' || !page.nextCursor || page.nextCursor === cursor))) {
        throw new Error('page');
      }
      const seen = new Set(feed.items.map(item => item.id));
      const added = [];
      for (const item of page.items) {
        if (seen.has(item.id)) continue;
        seen.add(item.id);
        added.push(publicInspiration(item));
      }
      publish({ items: feed.items.concat(added), cursor: page.nextCursor ?? null, loading: false });
      return feed;
    } catch {
      if (!operation.signal.aborted) publish({ loading: false, failed: true });
    }
  }

  // Re-read only the pages that were open before entering detail. A removed
  // work must never be restored from an old copy of the collection.
  async function restore(filters, id, stillBrowsing) {
    const pages = Math.ceil(feed.items.length / pageSize);
    const snapshot = { ...filters };
    let updated = await load(snapshot, { refresh: true });
    for (let i = 1; i < pages && updated?.cursor && updated === feed && stillBrowsing(); i++) {
      updated = await load(snapshot, { more: true });
    }
    if (!updated || updated !== feed || !stillBrowsing() || signal.aborted || firstPage !== discoveryUrl(snapshot)) return -1;
    return updated.items.findIndex(item => item.id === id);
  }

  function schedule(filters, composing = false) {
    cancelPage();
    cancelSuggestions();
    firstPage = null;
    if (composing || signal.aborted) return;
    const snapshot = { ...filters };
    suggestOnInput = true;
    timer = setTimeout(() => {
      void load(snapshot);
      if (suggestOnInput) void suggest(snapshot);
    }, 260);
  }
  return { load, restore, schedule, suggest, cancelSuggestions, get feed() { return feed; } };
}
