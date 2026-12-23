import test from 'node:test';
import assert from 'node:assert/strict';
import { newGenerationDraft, newGenerationId, draftFromTask, normalizedSettings, requestedSize, priceTier, estimatedPoints, isTransparentCombinationAllowed } from '../src/generation-parameters.js';

test('generation IDs use the native UUID when present and remain v4 on LAN HTTP', () => {
  assert.equal(newGenerationId({randomUUID: () => 'native'}), 'native');
  assert.equal(newGenerationId({getRandomValues: bytes => bytes.fill(255)}), 'ffffffff-ffff-4fff-bfff-ffffffffffff');
  assert.equal(newGenerationId({getRandomValues: bytes => bytes.fill(0)}), '00000000-0000-4000-8000-000000000000');
  assert.equal(newGenerationId({}), null);
});

test('new drafts reset all five fields, with no reference or inherited prompt', () => {
  const first = newGenerationDraft();
  Object.assign(first, { ratio: '1:1', resolution: '4K', count: 8, quality: 'high', outputFormat: 'png', reference: 'old' });
  assert.deepEqual(newGenerationDraft(), { prompt:'', model:'auto', ratio:'智能', resolution:'2K', count:1,
    quality:'medium', outputFormat:'jpeg', outputCompression:100, background:'opaque', reference:null });
  assert.deepEqual(normalizedSettings(), normalizedSettings(newGenerationDraft()));
});

test('smart ratio requests auto size and reserves the selected tier for 1–8 images', () => {
  const rates = { '2K': 10, '4K': 20 };
  for (const resolution of Object.keys(rates)) {
    const settings = normalizedSettings({ ratio:'智能', resolution });
    assert.equal(requestedSize(settings), 'auto');
    assert.equal(priceTier(settings), resolution);
    for (let count=1;count<=8;count++) assert.equal(estimatedPoints({...settings,count}, rates), rates[resolution]*count);
    assert.equal(estimatedPoints({...settings,count:9}, rates), null);
    assert.equal(estimatedPoints({...settings,count:1}, {}), null);
  }
});

test('history is independent of new defaults, including legacy PNG and saved compression', () => {
  const task = { id:'task', prompt:'original', aspectRatio:'智能', resolution:'4K', imageCount:5, privateContent:true };
  const legacy = draftFromTask(task);
  assert.equal(legacy.quality, 'auto');
  assert.equal(legacy.outputFormat, 'png');
  assert.equal(legacy.resolution, '4K');
  const saved = { quality:'high', outputFormat:'webp', outputCompression:0, background:'transparent' };
  assert.deepEqual(draftFromTask({...task,imageParameters:saved}), {...legacy,...saved});
});

test('PNG omits compression and JPEG cannot request transparency', () => {
  assert.equal(normalizedSettings({outputFormat:'png',outputCompression:35}).outputCompression, null);
  assert.equal(normalizedSettings({outputFormat:'jpeg',background:'transparent'}).background, 'opaque');
  assert.equal(isTransparentCombinationAllowed('jpeg','transparent'), false);
});

test('fixed presets remain within the intended 2K and 4K dimensions', () => {
  assert.equal(requestedSize({ratio:'16:9',resolution:'2K'}), '2048x1152');
  assert.equal(requestedSize({ratio:'1:1',resolution:'4K'}), '2880x2880');
});
