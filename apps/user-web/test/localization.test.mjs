import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync,readdirSync} from 'node:fs';
import * as runtime from '../src/i18n.js';
import {createPaymentUi,paymentLabel,paymentAction} from '../src/payment-ui.js';
const {t,setLocale,getLocale,resolveLocale,bindText,bindAttr,onLocaleChange,apiError,errorText,h,numberParam,formatMoney,formatDate,ledgerDescription}=runtime;
const dictionaries=Object.fromEntries(['zh-CN','en'].map(id=>[id,JSON.parse(readFileSync(new URL(`../src/locales/${id}.json`,import.meta.url)))]));

test('every application key and parameter exists in both dictionaries',async()=>{
 const keys=Object.keys(dictionaries.en).sort();assert.deepEqual(Object.keys(dictionaries['zh-CN']).sort(),keys);
 const parameters=value=>[...new Set([...value.matchAll(/\{(p\d+)\}/g)].map(m=>m[1]))].sort();
 for(const key of keys){assert.ok(dictionaries.en[key].trim(),key);if(key!=='language.chinese')assert.doesNotMatch(dictionaries.en[key],/[\u4e00-\u9fff]/,key);assert.deepEqual(parameters(dictionaries.en[key]),parameters(dictionaries['zh-CN'][key]),key);}
 for(const file of readdirSync(new URL('../src',import.meta.url)).filter(f=>/\.(js|vue)$/.test(f))){
  const source=readFileSync(new URL(`../src/${file}`,import.meta.url),'utf8');
  for(const [,key]of source.matchAll(/\b(?:t|h|attrMessage|UiError)\(["']([\w.]+)["']/g)){if(key.endsWith('.'))continue;assert.ok(keys.includes(key),`${file}: ${key}`);}
 }
 const backendKeys=readFileSync(new URL('../../../services/user-api/src/main/java/com/dreamspace/user/localization/UserMessageKeys.java',import.meta.url),'utf8');
 for(const [,key]of backendKeys.matchAll(/"((?:errors|payment)\.[\w.]+)"/g))assert.ok(keys.includes(key),`API reason: ${key}`);
 for(const file of ['App.vue','LanguagePicker.vue']){const template=readFileSync(new URL(`../src/${file}`,import.meta.url),'utf8').split('<template>')[1].replace(/<!--[\s\S]*?-->/g,'').replace(/<[^>]+>/g,'').replace(/\{\{[\s\S]*?\}\}/g,'');assert.doesNotMatch(template,/[\u4e00-\u9fff]/,`${file}: hard-coded interface text`);}
 for(const id of ['zh-CN','en']){await setLocale(id);for(const key of keys){const params=Object.fromEntries(parameters(dictionaries[id][key]).map(p=>[p,2]));assert.notEqual(t(key,params),key,key);}}
});
test('locale preference wins, browser variants resolve, unsupported locales fall back to English',()=>{
 assert.equal(resolveLocale('zh-CN',['en-US']),'zh-CN');assert.equal(resolveLocale(null,['de-DE','en-GB']),'en');assert.equal(resolveLocale(null,['zh-TW']),'zh-CN');assert.equal(resolveLocale('invalid',['ja']),'en');
});
test('counts, calendar and CNY formatting preserve business values',async()=>{
 await setLocale('en');assert.equal(t('generation.imagesCount',{p0:1}),'1 image');assert.equal(t('generation.imagesCount',{p0:2}),'2 images');assert.match(t('credits.countOne',{p1:numberParam(12345)}),/12,345/);assert.match(formatMoney(1000),/CNY\s*10\.00/);assert.match(formatDate('2026-11-28T00:00:00Z',{timeZone:'UTC'}),/2026/);
 await setLocale('zh-CN');assert.match(formatMoney(1000),/10\.00/);assert.match(formatDate('2026-11-28T00:00:00Z',{timeZone:'UTC'}),/2026/);
});
test('structured API failures translate at display time and never leak raw upstream prose',async()=>{
 const error=apiError({code:'INVALID_REQUEST',message:'不要展示这个上游错误',messageKey:'errors.currentPassword',requestId:'req-localization'});
 await setLocale('en');assert.equal(error.message,t('errors.currentPassword'));assert.match(errorText(error),/req-localization/);assert.doesNotMatch(errorText(error),/[\u4e00-\u9fff]/);
 await setLocale('zh-CN');assert.equal(error.message,t('errors.currentPassword'));assert.notEqual(error.message,'不要展示这个上游错误');
 assert.equal(apiError({code:'INVALID_REQUEST',messageKey:'unknown.key',message:'arbitrary'}).message,t('errors.invalidRequest'));
 assert.equal(errorText(new Error('secret or OS-specific message')),t('errors.operationFailed'));
});
test('explicit bindings refresh system text, preserve input, reject unsupported locale and clean listeners',async()=>{
 await setLocale('zh-CN');const attributes=new Map();const node={isConnected:true,textContent:'',value:'用户原始输入 <English>',setAttribute:(k,v)=>attributes.set(k,v),getAttribute:k=>attributes.get(k)};
 bindText(node,()=>t('common.retry'));bindAttr(node,'aria-label',()=>t('language.choose'));const controller=new AbortController();let events=0;onLocaleChange(()=>events++,controller.signal);
 await setLocale('en');assert.equal(node.textContent,'Retry');assert.equal(attributes.get('aria-label'),t('language.choose'));assert.equal(node.value,'用户原始输入 <English>');
 assert.equal(await setLocale('de-DE'),false);assert.equal(getLocale(),'en');assert.equal(events,1);
 node.textContent='User replaced value';controller.abort();await setLocale('zh-CN');assert.equal(node.textContent,'User replaced value');assert.equal(events,1);node.isConnected=false;
});
test('HTML messages escape content and mark only application text; ledger originals stay untouched',async()=>{
 await setLocale('en');assert.doesNotMatch(h('explore.categoryPreparing',{p0:'<script>"'}),/<script>/);assert.match(h('credits.countOne',{p1:numberParam(12345)}),/12,345/);
 assert.equal(ledgerDescription({prompt:'原始提示词 <tag>'}),'原始提示词 &lt;tag&gt;');assert.match(ledgerDescription({note:'自由备注'}),/Original text/);assert.match(ledgerDescription({note:'在线充值',note_key:'billing.onlineTopup'}),/Online top-up/);
});
test('PayPal processing, approval, cancellation and credited labels follow current locale without changing state',async()=>{
 const order={provider:'paypal',status:'payment_processing',paypal_state:'pending'};const original=JSON.stringify(order);
 for(const locale of ['en','zh-CN','en']){await setLocale(locale);assert.equal(paymentLabel(order),t('payment.paypalPending'));assert.equal(paymentAction(order),t('payment.reconfirm'));assert.equal(paymentAction({...order,paypal_state:'awaiting_approval'}),t('payment.resume'));assert.equal(paymentLabel({...order,status:'credited'}),t('payment.credited'));assert.equal(paymentAction({...order,status:'cancelled'}),'');}
 assert.equal(JSON.stringify(order),original);
});
test('switching during a payment read translates completion, never submits orders and detaches on unmount',async()=>{
 const previousDocument=globalThis.document,previousFetch=globalThis.fetch;const nodes=new Map();
 const node=id=>{if(!nodes.has(id))nodes.set(id,{isConnected:true,children:[],textContent:'',innerHTML:'',disabled:false,classList:{add(){},remove(){},contains(){return false;}},addEventListener(){},querySelectorAll(){return [];}});return nodes.get(id);};
 const reads=[];let release;const gate=new Promise(resolve=>release=resolve);const controller=new AbortController();
 globalThis.document={getElementById:node,querySelectorAll:()=>[],documentElement:{lang:'en'},title:''};
 globalThis.fetch=async(path,options)=>{reads.push({path,method:options.method||'GET'});await gate;return {ok:true,json:async()=>[]};};
 try{await setLocale('en');const ui=createPaymentUi({session:()=>({authToken:'test',userId:'test'}),refreshBalance:async()=>{},toast(){},route(){},escape:String,signal:controller.signal});const load=ui.loadModal();await setLocale('zh-CN');release();await load;assert.match(node('rechargeModalPlans').innerHTML,/暂无/);assert.equal(reads.length,2);assert.ok(reads.every(r=>r.method==='GET'));const before=reads.length;await setLocale('en');assert.equal(reads.length,before);controller.abort();ui.stopPolling();}finally{controller.abort();globalThis.document=previousDocument;globalThis.fetch=previousFetch;}
});
