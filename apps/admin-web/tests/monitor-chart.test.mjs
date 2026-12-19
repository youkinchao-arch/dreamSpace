import { test } from 'node:test';
import assert from 'node:assert/strict';
import { axisMaximum, displaySample, linePath, sampleNumber, sampleRate } from '../.test-dist/monitor-chart.js';

test('monitor chart calculations keep unknown samples out of rates and lines', () => {
  assert.equal(sampleNumber(null), null);
  assert.equal(sampleNumber('bad'), null);
  assert.equal(sampleNumber(4), 4);
  assert.ok(Math.abs(sampleRate(2, 3) - 66.66666666666667) < 0.00001);
  assert.equal(sampleRate(2, 0), null);
  assert.equal(sampleRate(4, 3), null);
  assert.equal(linePath([1, null, 3], i => i * 10, value => value * 10).replace(/\s+/g,' '), 'M0,10 M20,30');
  assert.equal(axisMaximum([1, 12, null]), 20);
  assert.equal(displaySample(null, 'ms'), '无样本');
  assert.equal(displaySample(2900, 'ms'), '2.90 s');
  assert.equal(displaySample(66.666, 'percent'), '66.7%');
});
