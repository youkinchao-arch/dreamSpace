import assert from 'node:assert/strict';
import { test } from 'node:test';
import { creationPreviewLayout, defaultGalleryRange, galleryCountText, galleryParams } from '../src/personal-home.js';

test('all personal gallery tabs initially request all dates, including subsequent pages', () => {
  assert.deepEqual(defaultGalleryRange, { from:'', to:'', preset:'all' });
  for (const view of ['creations','liked','favorites','published','following']) {
    assert.equal(galleryParams(view, defaultGalleryRange).toString(), 'limit=24');
    assert.equal(galleryParams(view, defaultGalleryRange, 'more').toString(), 'limit=24&cursor=more');
  }
});

test('desktop gallery fits four portrait images and two landscape images without stretching', () => {
  const portrait = creationPreviewLayout('9:16'), landscape = creationPreviewLayout('16:9');
  const width = 740, gap = 14;
  assert.ok(portrait.width * 4 + gap * 3 <= width);
  assert.ok(portrait.width * 5 + gap * 4 > width);
  assert.ok(landscape.width * 2 + gap <= width);
  assert.ok(landscape.width * 3 + gap * 2 > width);
  const portraitArea = portrait.width ** 2 / portrait.ratio;
  const landscapeArea = landscape.width ** 2 / landscape.ratio;
  assert.ok(Math.abs(portraitArea / landscapeArea - 1) < .02);
});

test('other supported aspect ratios keep comparable image area and bounded card dimensions', () => {
  const baseline = creationPreviewLayout('9:16');
  const area = baseline.width ** 2 / baseline.ratio;
  for (const value of ['1:1', '2:3', '3:2', '3:4', '4:3', '21:9', '9:21']) {
    const item = creationPreviewLayout(value);
    assert.ok(item.width >= 132 && item.width <= 340);
    assert.ok(Math.abs((item.width ** 2 / item.ratio) / area - 1) < .02);
  }
});

test('missing or malformed historical ratios have a safe finite fallback', () => {
  for (const value of [null, undefined, '', '—', '0:16', '-1:2', 'width:height', '1; color:red']) {
    const item = creationPreviewLayout(value);
    assert.equal(item.ratio, 1); assert.ok(Number.isFinite(item.width));
  }
});

test('the heading shows the full filtered total including zero, not the current page size', () => {
  assert.equal(galleryCountText({ total: 6, nextCursor: null }, 6), '6');
  assert.equal(galleryCountText({ total: 0, nextCursor: null }, 0), '0');
  assert.equal(galleryCountText({ total: 51, nextCursor: 'page2' }, 24), '51');
  assert.equal(galleryCountText({ total: 51, nextCursor: 'page3' }, 48), '51');
  assert.equal(galleryCountText({ total: 51, nextCursor: null }, 51), '51');
  assert.equal(galleryCountText({ total: 12345, nextCursor: 'more' }, 24), '12,345');
});

test('absent or invalid counts never render NaN or a partial page as the total', () => {
  assert.equal(galleryCountText({ nextCursor: null }, 6), '6');
  assert.equal(galleryCountText({ nextCursor: null }, 0), '0');
  assert.equal(galleryCountText({ nextCursor: 'more' }, 24), '');
  assert.equal(galleryCountText({ total: 24, nextCursor: 'more' }, 24), '');
  for (const total of [null, '', 'unknown', NaN, Infinity, -1, 2.5, false, {}, 0, Number.MAX_SAFE_INTEGER + 1]) {
    assert.equal(galleryCountText({ total, nextCursor: null }, 6), '');
  }
});

test('an older creations endpoint can return an all-time total even for a date filter', () => {
  const legacy = { total: 35, nextCursor: 'more' };
  assert.equal(galleryCountText(legacy, 24, true), '');
  assert.equal(galleryCountText(legacy, 24, false), '35');
  assert.equal(galleryCountText({ total: 35, nextCursor: null }, 8, true), '8');
  assert.equal(galleryCountText({ total: 35, nextCursor: null }, 0, true), '0');
  assert.equal(galleryCountText({ total: 27, timeFiltered: true, nextCursor: 'more' }, 24, true), '27');
});

test('all four image lists send the complete selected local days on every page', () => {
  for (const view of ['creations', 'published', 'liked', 'favorites']) {
    for (const [month, day] of [[2, 8], [10, 1], [11, 31]]) {
      const date = `2026-${String(month + 1).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
      const range = { from: date, to: date };
      const first = galleryParams(view, range, null);
      assert.deepEqual(Object.fromEntries(first), {
        limit: '24', from: new Date(2026, month, day).toISOString(), to: new Date(2026, month, day + 1).toISOString()
      });
      const second = galleryParams(view, range, 'cursor');
      assert.deepEqual(Object.fromEntries(second), { ...Object.fromEntries(first), cursor: 'cursor' });
    }
    assert.equal(galleryParams(view, { from: '', to: '' }, null).toString(), 'limit=24');
    assert.equal(galleryParams(view, { from: '2026-12-23' }).has('to'), false);
    assert.equal(galleryParams(view, { to: '2026-12-23' }).has('from'), false);
  }
  assert.equal(galleryParams('following', { from: '2026-12-01', to: '2026-12-03' }, 'next').toString(), 'limit=24&cursor=next');
});
