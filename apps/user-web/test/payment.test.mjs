import * as localeRuntime from '../src/i18n.js';
await localeRuntime.setLocale('zh-CN');
import test from 'node:test';
import assert from 'node:assert/strict';
import {checkoutUrl,paymentReturnOrder,paymentRequestKey,compatibleMethods,createPaymentUi} from '../src/payment-ui.js';
test('payment callback supports hash routes and validates UUID',()=>{const id='12345678-1234-1234-1234-123456789abc';assert.equal(paymentReturnOrder(`#recharge/success?order_id=${id}`),id);assert.equal(paymentReturnOrder(`#recharge/cancel?order_id=${id}`),id);assert.equal(paymentReturnOrder('',`?order_id=${id}`),id);assert.equal(paymentReturnOrder('#recharge?order_id=evil'),null);});
test('checkout URL only allows HTTPS or local development and no credentials',()=>{assert.equal(checkoutUrl('https://checkout.example/pay#token=123'),'https://checkout.example/pay#token=123');assert.equal(checkoutUrl('http://127.0.0.1:9000/pay'),'http://127.0.0.1:9000/pay');for(const url of ['javascript:alert(1)','data:text/html,hi','http://public.example','https://secret@public.example'])assert.throws(()=>checkoutUrl(url));});
test('ambiguous checkout retries reuse same key scoped to user plan and channel',()=>{const values=new Map(),storage={getItem:key=>values.get(key),setItem:(key,value)=>values.set(key,value)};let ids=0;const uuid=()=>`key-${++ids}`;assert.equal(paymentRequestKey(storage,'user','plan','stripe:card',uuid),'key-1');assert.equal(paymentRequestKey(storage,'user','plan','stripe:card',uuid),'key-1');assert.equal(paymentRequestKey(storage,'user','plan','epay:card',uuid),'key-2');assert.equal(paymentRequestKey(storage,'other','plan','stripe:card',uuid),'key-3');});
import {paypalReturnContext,paymentAction,paymentLabel,paymentStateKey} from '../src/payment-ui.js';
test('payment status, help text and order history reject raw, unknown and non-error keys', async () => {
  const {setLocale, t, paymentFailureKey} = localeRuntime;
  try {
    for (const locale of ['zh-CN','en']) {
      await setLocale(locale);
      for (const value of ['ERR_GATEWAY', 'constructor', '__proto__', 'payment.credited', null, {}]) {
        for (const provider of ['paypal', 'other']) {
          const order = {provider, status:value, paypal_state:value};
          assert.equal(paymentStateKey(order), 'payment.awaitingConfirmation');
          assert.equal(paymentLabel(order), t('payment.awaitingConfirmation'));
          assert.equal(paymentAction(order), '');
          assert.equal(paymentFailureKey(value), 'payment.unconfirmed');
        }
      }
      assert.equal(paymentFailureKey('payment.paypalReversalReview'), 'payment.paypalReversalReview');
      assert.equal(paymentFailureKey('errors.paypalUnconfirmed'), 'errors.paypalUnconfirmed');
      assert.equal(paymentLabel({status:'failed'}), t('payment.incomplete'));
    }
  } finally { await setLocale('zh-CN'); }
});
test('PayPal return preserves token from query or hash and cancellation never implies payment',()=>{const id='12345678-1234-1234-1234-123456789abc';assert.deepEqual(paypalReturnContext(`#recharge/success?order_id=${id}&paypal_return=1`,'?token=PPORDER&PayerID=buyer'),{orderId:id,token:'PPORDER',cancelled:false});assert.deepEqual(paypalReturnContext(`#recharge/cancel?order_id=${id}&paypal_cancel=1`,'?token=PPORDER'),{orderId:id,token:'PPORDER',cancelled:true});assert.equal(paypalReturnContext('#recharge/success?token=arbitrary'),null);assert.equal(paypalReturnContext(`#recharge?order_id=${id}`),null);assert.equal(paypalReturnContext(`#recharge/success?order_id=${id}&token=bad%3Cscript%3E`).token,null);});
test('PayPal UI uses capture state and offers reconciliation without implying success',()=>{const order={provider:'paypal',status:'payment_processing',paypal_state:'pending'};assert.equal(paymentLabel(order),'PayPal 付款处理中');assert.equal(paymentAction(order),'重新确认');assert.equal(paymentAction({...order,paypal_state:'awaiting_approval'}),'继续支付');assert.equal(paymentLabel({...order,status:'credited',paypal_state:'completed'}),'已到账');assert.equal(paymentAction({...order,status:'credited'}),'');assert.equal(paymentAction({provider:'creem',status:'pending',checkout_uncertain:true}),'');});

import QRCode from 'qrcode';
test('WeChat Native payload produces a local QR matrix without a third-party QR service',()=>{const code=QRCode.create('weixin://wxpay/bizpayurl?pr=local-test');assert.ok(code.modules.size>0);assert.ok(code.modules.data.some(Boolean));});

test('checkout requires an explicit plan version match and leaves the method list intact', () => {
  const methods = [
    { id: 'unconfigured' }, { id: 'unavailable', planVersionIds: [] },
    { id: 'one', planVersionIds: ['v1'] }, { id: 'multiple', planVersionIds: ['v1', 'v2'] },
    { id: 'malformed', planVersionIds: 'v10' }
  ];
  assert.deepEqual(compatibleMethods(methods, 'v1').map(m => m.id), ['one', 'multiple']);
  assert.deepEqual(compatibleMethods(methods, 'v2').map(m => m.id), ['multiple']);
  assert.deepEqual(compatibleMethods(methods, 'v3'), []);
  assert.equal(methods.length, 5);
});

test('cancel wins over a returned token and a settled order wins over a stale PayPal state', () => {
  const id = '12345678-1234-1234-1234-123456789abc';
  for (const [hash, search] of [
    ['#recharge/cancel?order_id=' + id, '?token=REMOTE'],
    ['#recharge?order_id=' + id + '&token=REMOTE', '?paypal_cancel=1']
  ]) {
    assert.deepEqual(paypalReturnContext(hash, search), { orderId: id, token: 'REMOTE', cancelled: true });
  }
  for (const status of ['paid', 'credited', 'failed', 'refunded', 'cancelled']) {
    const order = { status, provider: 'paypal', paypal_state: 'awaiting_approval' };
    assert.equal(paymentAction(order), '');
    assert.equal(paymentStateKey(order), paymentStateKey({ status }));
  }
});

test('leaving orders or signing out ignores a delayed list without issuing a payment', async context => {
  const nodes = new Map();
  function byId(id) {
    if (!nodes.has(id)) nodes.set(id, {
      innerHTML: '', children: [], addEventListener() {}, setAttribute() {}, querySelectorAll: () => [],
      replaceChildren() { this.innerHTML = ''; }, classList: { add() {}, remove() {} }
    });
    return nodes.get(id);
  }
  const previous = { document: globalThis.document, window: globalThis.window, fetch: globalThis.fetch };
  const controller = new AbortController();
  context.after(() => { controller.abort(); Object.assign(globalThis, previous); });
  globalThis.document = { getElementById: byId };
  globalThis.window = {};
  const calls = [];
  let resolve;
  globalThis.fetch = (url, options) => {
    calls.push([url, options.method || 'GET']);
    return new Promise(done => { resolve = done; });
  };
  const ui = createPaymentUi({
    session: () => ({ authToken: 'first-session', userId: 'first' }),
    signal: controller.signal, escape: String
  });
  for (const leave of [ui.cancelBilling, ui.reset]) {
    const pending = ui.billing();
    leave();
    const before = byId('billingPageContent').innerHTML;
    resolve({ ok: true, json: async () => ({ items: [{ id: 'old-order', status: 'pending' }] }) });
    await pending;
    assert.equal(byId('billingPageContent').innerHTML, before);
    assert.doesNotMatch(before, /old-order/);
  }
  assert.deepEqual(calls, Array(2).fill(['/api/user/payments/orders?limit=20', 'GET']));
});

test('checkout prefers a usable method and opens optional email setup without placing an order or auto-paying on return',async context=>{
  const previous={document:globalThis.document,window:globalThis.window,fetch:globalThis.fetch};
  const controller=new AbortController();
  context.after(()=>{controller.abort();Object.assign(globalThis,previous);});
  const nodes={}, requests=[], opened=[];
  function node(id) {
    const listeners={}, classes=new Set();
    return nodes[id] ??= {id,addEventListener:(name,fn)=>listeners[name]=fn,
      click:method=>listeners.click({target:{closest:()=>({dataset:{paymentMethod:method}})}}),
      querySelectorAll:()=>[], classList:{add:key=>classes.add(key),remove:key=>classes.delete(key),contains:key=>classes.has(key)}};
  }
  const plan={version_id:'v1',price_cents:1000,grant_points:200};
  const restricted={id:'creem:card',provider:'creem',type:'card',planVersionIds:['v1'],requiresEmailLink:true};
  const wallet={id:'wechat:wallet',provider:'wechat',type:'wallet',planVersionIds:['v1'],requiresEmailLink:false};
  let methods=[restricted,wallet];
  globalThis.document={getElementById:node};globalThis.window={};
  globalThis.fetch=async(url,init)=>{
    requests.push([url,init.method||'GET']);
    return {ok:true,json:async()=>url.endsWith('/plans')?[plan]:methods};
  };
  const ui=createPaymentUi({session:()=>({authToken:'first',userId:'user'}),escape:String,
    signal:controller.signal,onLinkEmail:trigger=>opened.push(trigger.id)});
  const button=node('checkoutSubmit'),hint=node('checkoutEmailHint'),picker=node('paymentMethodPicker');
  await ui.refreshMethods();
  assert.ok(picker.innerHTML.includes(localeRuntime.t('payment.needsEmail')));
  assert.ok(hint.classList.contains('hidden'));
  const confirmLabel=button.textContent;
  picker.click(restricted.id);
  assert.equal(hint.classList.contains('hidden'),false);
  assert.equal(button.textContent,localeRuntime.t('profile.linkEmail'));
  assert.notEqual(confirmLabel,button.textContent);
  await button.click();
  methods=[{...restricted,requiresEmailLink:false}];
  await ui.refreshMethods();
  assert.equal(button.textContent,confirmLabel);assert.ok(hint.classList.contains('hidden'));
  assert.deepEqual(opened,['checkoutSubmit']);
  methods=[restricted];await ui.refreshMethods();
  assert.equal(button.textContent,localeRuntime.t('profile.linkEmail'));
  assert.deepEqual(requests,Array(3).fill([['/api/user/payments/plans','GET'],['/api/user/payments/methods','GET']]).flat());
});
