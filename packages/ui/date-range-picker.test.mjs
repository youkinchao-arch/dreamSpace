import test from 'node:test';
import assert from 'node:assert/strict';
import { dateRangeForPreset } from './date-range-picker.js';

const reference = new Date(2026, 10, 29, 15, 30, 0);

test('yesterday preset ends on yesterday for date ranges', () => {
  assert.deepEqual(dateRangeForPreset('yesterday', 'date-range', reference), {
    from: '2026-11-28',
    to: '2026-11-28'
  });
});

test('date presets use inclusive local calendar days', () => {
  assert.deepEqual(dateRangeForPreset('7d', 'date-range', reference), {
    from: '2026-11-23',
    to: '2026-11-29'
  });
});

test('datetime presets cover the full selected days', () => {
  assert.deepEqual(dateRangeForPreset('yesterday', 'datetime-range', reference), {
    from: '2026-11-28T00:00:00',
    to: '2026-11-28T23:59:59'
  });
});
