import assert from 'node:assert/strict';
import { test } from 'node:test';
import { creationPreviewLayout } from '../src/personal-home.js';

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
