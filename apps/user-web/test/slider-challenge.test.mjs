import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { setImmediate as tick } from 'node:timers/promises';
import { stripTypeScriptTypes } from 'node:module';
import assert from 'node:assert/strict';
import test from 'node:test';
import { ref, nextTick } from 'vue';
import { apiError } from '../src/i18n.js';

// Instantiate the actual setup functions with a controlled network, clock and dialog.
const source = readFileSync(new URL('../src/SliderChallenge.vue', import.meta.url), 'utf8');
const code = stripTypeScriptTypes(source.slice(source.indexOf('type Puzzle'), source.indexOf('</script>')));
function setup(fetch) {
  const timers = new Map();
  const state = { ref, nextTick, fetch, AbortController, apiError,
    Image: class { async decode() {} },
    window: {
      setTimeout(callback, delay) { timers.set(callback, delay); return callback; },
      clearTimeout(id) { timers.delete(id); }
    },
    useI18n: () => ({}), onBeforeUnmount() {}, defineExpose() {}
  };
  const ui = runInNewContext(code + '\n;({run,cancel,load,submit,dialog,range,reload,puzzle,position,message,submitting,loading})', state);
  ui.dialog.value = { showModal() { this.open = true; }, close() { this.open = false; } };
  ui.range.value = ui.reload.value = { focus() {} };
  ui.fire = ms => {
    const key = [...timers.keys()].find(k => Math.abs(timers.get(k) - ms) < 1000);
    assert.ok(key);
    timers.delete(key);
    key();
  };
  return ui;
}
const challenge = id => Response.json({ challengeId: id, maxX: 268, background: 'bg', piece: 'piece' });

test('a cancelled or replaced challenge cannot overwrite a new challenge or submit a request', async () => {
  let resolve, calls = 0;
  const ui = setup(() => ++calls === 1 ? new Promise(done => { resolve = done; }) : challenge('current'));
  const abandoned = ui.run('login', 'a', assert.fail);
  const active = ui.run('verification_code', 'b', assert.fail);
  assert.equal(await abandoned, null);
  await tick();
  resolve(challenge('obsolete'));
  await tick();
  assert.equal(ui.puzzle.value.challengeId, 'current');
  ui.fire(120000);
  assert.equal(ui.message.value, 'errors.sliderExpired');
  assert.equal(ui.puzzle.value, undefined);
  await ui.submit();
  ui.cancel();
  assert.equal(await active, null);
});

test('a miss resets progress and obtains a new puzzle, double submission sends one proof', async () => {
  let count = 0;
  const ui = setup(() => challenge(String(++count)));
  const proofs = [];
  const result = ui.run('login', 'a', async proof => {
    proofs.push([proof.sliderChallengeId, proof.sliderX]);
    return proofs.length === 1 ? Response.json({ messageKey: 'errors.sliderInvalid' }, { status: 400 })
      : new Response(null, {status: 204});
  });
  await tick();
  ui.position.value = 75;
  await Promise.all([ui.submit(),ui.submit()]);
  await tick();
  assert.equal(ui.message.value, 'errors.sliderInvalid');
  assert.equal(ui.position.value, 0);
  assert.equal(ui.puzzle.value.challengeId, '2');
  ui.position.value = 182;
  await ui.submit();
  assert.equal((await result).status, 204);
  assert.deepEqual(proofs, [['1',75],['2',182]]);
  assert.equal(ui.dialog.value.open, false);
});

test('timeout, rate limit, retry and stalled submission clear busy state without auto-replay', async () => {
  const stalled = signal => new Promise((_, reject) => signal.addEventListener('abort', () => reject(signal.reason)));
  let calls = 0;
  const ui = setup((url, options) => {
    assert.equal(url, '/api/user/auth/slider-challenges');
    assert.deepEqual(JSON.parse(options.body), {purpose: 'verification_code', binding: 'b'});
    if (++calls === 1) return stalled(options.signal);
    if (calls === 2) return Response.json({messageKey:'errors.sliderRateLimited'},{status:429});
    return challenge('retry');
  });
  const result = ui.run('verification_code','b', (_, signal) => stalled(signal));
  ui.fire(12000);
  await tick();
  assert.equal(ui.message.value,'errors.sliderUnavailable');
  assert.equal(ui.loading.value,false);
  await ui.load();
  assert.equal(ui.message.value,'errors.sliderRateLimited');
  await ui.load();
  ui.position.value = 200;
  const send = ui.submit();
  ui.fire(30000);
  await assert.rejects(result, {name: 'AbortError'});
  await send;
  assert.equal(ui.submitting.value,false);
  assert.equal(ui.dialog.value.open,false);
  assert.equal(calls,3);
});
