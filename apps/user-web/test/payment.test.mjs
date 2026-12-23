import * as localeRuntime from '../src/i18n.js';
await localeRuntime.setLocale('zh-CN');
import test from 'node:test';
import assert from 'node:assert/strict';
import {checkoutUrl,paymentReturnOrder,paymentRequestKey} from '../src/payment-ui.js';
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
