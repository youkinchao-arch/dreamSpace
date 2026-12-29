import { test } from 'node:test';
import assert from 'node:assert/strict';
import { invitationFromHash, invitationLink, nextBeijingDay, rewardClient, rewardStatusChanged } from '../src/rewards.js';
import { detailLogin, shareLink } from '../src/inspiration-share.js';
import { creditHistoryRows } from '../src/credit-history.js';
import { setLocale, t } from '../src/i18n.js';

const code = 'ZXYA2P34K5L6';
const status = { businessDate:'2026-12-29', checkinPoints:20, invitePoints:50, receivedToday:20, creditsRemaining:20 };
const success = value => ({ok:true,status:200,json:async()=>value});
function setup(request) {
  const state = { loggedIn:true, authToken:'test' };
  const events = [];
  const client = rewardClient({
    state, refreshBalance:()=>events.push('balance'), onUnauthorized:()=>events.push('expired')
  },request);
  return { state,events,...client };
}

test('invitation links and shared images cannot inherit each other or any payment parameters',()=>{
  const id='00845c18-b815-46dd-b8fc-b55c61c5aa11';
  const example='https://example.test/checkout?token=discard#detail/'+id;
  const link=invitationLink(example,code);
  assert.equal(link,'https://example.test/#register/invite/'+code);
  assert.equal(invitationFromHash(new URL(link).hash),code);
  assert.equal(invitationFromHash('register/invite/'+code.toLowerCase()),code);
  assert.equal(detailLogin(new URL(link).hash),null);
  assert.equal(shareLink(link,id),'https://example.test/#detail/'+id);
  for(const bad of [code+'/other','<b>',code+'?id=1',code+'#detail/'+id,'',code.slice(1)]) {
    assert.equal(invitationLink(example,bad),'');
    assert.equal(invitationFromHash('register/invite/'+bad),'');
  }
  assert.equal(invitationFromHash('#login/invite/'+code),'');
  assert.equal(invitationFromHash('#register/detail/'+id+'/reference'),'');
});

test('next check-in refresh is computed in Beijing time across date and year changes',()=>{
  assert.equal(nextBeijingDay(Date.parse('2026-12-31T15:59:59.900Z')),600);
  assert.equal(nextBeijingDay(Date.parse('2027-01-01T00:00:00+08:00')),86400500);
});

test('midnight refreshes the ledger even before the next check-in',()=>{
  const none={...status,receivedToday:0};
  const tomorrow={...none,businessDate:'2026-12-30'};
  assert.equal(rewardStatusChanged(status,tomorrow),true);
  assert.equal(rewardStatusChanged(none,tomorrow),true);
  assert.equal(rewardStatusChanged(none,status),true);
  assert.equal(rewardStatusChanged(status,{...status,invitePoints:0}),false);
  assert.equal(rewardStatusChanged(null,status),false);
  assert.equal(rewardStatusChanged(status,{...status,creditsRemaining:70}),true);
});

test('only a checked-in response triggers balance refresh, parallel clicks do not resubmit',async()=>{
  const calls=[];
  const client=setup(async(path,options)=>{
    calls.push([path,options.method,options.cache,options.headers.Authorization,options.body]);
    return success(path.endsWith('invitation')?{code,invitePoints:50}:status);
  });
  assert.deepEqual(await client.run(),status);
  assert.deepEqual(client.events,[]);
  const [first,repeated] = await Promise.all([client.run('checkin'),client.run('checkin')]);
  assert.deepEqual(first,status);
  assert.equal(repeated,undefined);
  assert.equal((await client.run('invitation')).code,code);
  assert.deepEqual(client.events,['balance']);
  assert.deepEqual(calls,[
    ['/api/user/rewards','GET','no-store','Bearer test',undefined],
    ['/api/user/rewards/checkin','POST','no-store','Bearer test',undefined],
    ['/api/user/rewards/invitation','POST','no-store','Bearer test',undefined]
  ]);
});

test('a foreground action supersedes a slow poll without accepting stale data or duplicate writes',async()=>{
  for (const action of ['checkin','invitation']) {
    const requests = [];
    const client = setup((url,{signal})=>new Promise(resolve=>requests.push({url,signal,resolve})));
    const poll = client.run();
    assert.equal(await client.run(),undefined);
    const actionResult = client.run(action);
    assert.equal(requests[0].signal.aborted,true);
    requests[0].resolve({status:401,ok:false});
    assert.equal(await poll,undefined);
    assert.deepEqual(client.events,[]);
    assert.equal(await client.run(action),undefined);
    assert.equal(await client.run(),undefined);
    assert.equal(requests.length,2);
    const response = action === 'checkin' ? status : {code,invitePoints:50};
    requests[1].resolve(success(response));
    assert.deepEqual(await actionResult,response);
    assert.deepEqual(client.events,action === 'checkin' ? ['balance'] : []);
  }
});

test('zero rewards, invalid data, and a lost response never claim a phantom award',async()=>{
  const responses=[success({...status,checkinPoints:0,receivedToday:0}),
    success({...status,receivedToday:0}), {ok:false,status:503},
    success({...status,invitePoints:100001}),success({...status,creditsRemaining:-1}),success({code:'bad',invitePoints:0}),success(status)];
  const client=setup(async()=>responses.shift());
  assert.equal((await client.run('checkin')).receivedToday,0);
  await assert.rejects(client.run('checkin'),/rewards.uncertain/);
  await assert.rejects(client.run('checkin'),/rewards.uncertain/);
  await assert.rejects(client.run(),/rewards.failed/);
  await assert.rejects(client.run(),/rewards.failed/);
  await assert.rejects(client.run('invitation'),/rewards.failed/);
  assert.deepEqual(await client.run(),status);
  assert.deepEqual(client.events,[]);
});

test('revocation closes the client, sign-out and account changes suppress late JSON',async()=>{
  for (const status of [401,403]) {
    const expired=setup(async()=>({status}));
    await expired.run();await expired.run('checkin');
    assert.deepEqual(expired.events,['expired']);
  }
  for(const close of [true,false]) {
    let finish,signal;
    const client=setup(async(_,init)=>{signal=init.signal;return {ok:true,json:()=>new Promise(resolve=>finish=resolve)};});
    const pending=client.run('checkin');
    await new Promise(setImmediate);
    if (close) client.close(); else client.state.authToken='another';
    finish(status);
    assert.equal(await pending,undefined);
    assert.equal(signal.aborted,close);
    assert.deepEqual(client.events,[]);
  }
});

test('reward ledger entries are positive in both languages and carry no signup identity',async()=>{
  for(const lang of ['zh-CN','en']) {
    await setLocale(lang);
    for(const [type,key] of [['daily_checkin','billing.checkin'],['invite_reward','billing.invitation']]) {
      const row=creditHistoryRows([{type,points:100000,created_at:'2026-12-29T00:00:00Z',note:'test@example.test'}]);
      assert.ok(row.includes(t(key)));
      assert.ok(row.includes('class="positive">+'));
      assert.ok(row.includes('100,000'));
      assert.ok(!row.includes('example.test'));
    }
  }
});
