import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync,readdirSync} from 'node:fs';
import * as runtime from '../src/i18n.js';
import {createPaymentUi,paymentLabel,paymentAction} from '../src/payment-ui.js';
const {t,setLocale,getLocale,resolveLocale,bindText,bindAttr,onLocaleChange,apiError,errorText,errorHtml,h,numberParam,formatMoney,formatDate}=runtime;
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
 for(const file of ['App.vue','AccountCenter.vue','WorkspaceToolbar.vue','ToolbarPopover.vue','WeatherPanel.vue']){const template=readFileSync(new URL(`../src/${file}`,import.meta.url),'utf8').split('<template>')[1].replace(/<!--[\s\S]*?-->/g,'').replace(/<[^>]+>/g,'').replace(/\{\{[\s\S]*?\}\}/g,'');assert.doesNotMatch(template,/[\u4e00-\u9fff]/,`${file}: hard-coded interface text`);}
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
 await setLocale('en');assert.equal(error.message,t('errors.currentPassword'));assert.equal(errorText(error),t('errors.currentPassword'));assert.doesNotMatch(errorHtml(error),/req-localization|[\u4e00-\u9fff]/);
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
test('HTML messages escape content and mark only application text',async()=>{
 await setLocale('en');assert.doesNotMatch(h('explore.categoryPreparing',{p0:'<script>"'}),/<script>/);assert.match(h('credits.countOne',{p1:numberParam(12345)}),/12,345/);
});
test('diagnostics and unknown API values never become page content or translated HTML parameters', async () => {
 const raw = 'SQLSTATE XX000 HTTP 502 /internal/path <b>trace</b>';
 for (const language of ['zh-CN','en']) {
  await setLocale(language);
  for (const messageKey of ['errors.unknown', 'payment.credited', 'generation.failedReleased', 'constructor', 'errors.promptTooLong', null, {}]) {
   const error = apiError({messageKey, code:'__proto__', requestId:'internal-id', message:raw, params:{p0:raw,details:raw}});
   for (const message of [error.message, errorText(error), errorHtml(error)]) {
    assert.doesNotMatch(message, /internal-id|trace|SQLSTATE|XX000|HTTP|502|__proto__|constructor|payment.credited|errors.unknown|generation.failedReleased|\{p0\}/);
   }
   assert.notEqual(errorText(error), t('payment.credited'));
  }
  assert.equal(errorText(apiError({code:'FORBIDDEN'})), t('errors.accessDenied'));
  assert.equal(errorText(apiError({messageKey:'errors.promptTooLong',params:{p0:8000}})), t('errors.promptTooLong',{p0:8000}));
  assert.equal(errorText(new TypeError(raw),'errors.loginUnavailable'), t('errors.loginUnavailable'));
  assert.doesNotMatch(errorHtml(new SyntaxError(raw)), /SQLSTATE|trace/);
 }
});
test('ambiguous submissions ask users to check results, while known errors stay specific', async () => {
 for (const locale of ['zh-CN','en']) {
  await setLocale(locale);
  for (const [fallback, uncertain] of [['errors.taskCreate','errors.submissionUncertain'],
     ['errors.invalidRedemption','errors.redemptionUncertain'],['errors.paymentUnavailable','errors.checkoutUncertain'],
     ['errors.paymentUnavailable','payment.unconfirmed']]) {
   for (const status of [408,500,502,503,504]) {
    for (const body of [null, {code:'INTERNAL_ERROR'}, {messageKey:'errors.operationFailed',message:'SQLSTATE'}]) {
     assert.equal(errorText(apiError(body, fallback, {status, uncertain})), t(uncertain));
    }
   }
   assert.equal(errorText(apiError(null, fallback, {status:401, uncertain})),t('errors.sessionExpired'));
  }
  assert.equal(errorText(apiError({code:'UNAUTHORIZED'}, 'errors.invalidCredentials',{status:401})),t('errors.invalidCredentials'));
  assert.equal(errorText(apiError({messageKey:'errors.modelUnavailable'},'errors.taskCreate',
    {status:503,uncertain:'errors.submissionUncertain'})),t('errors.modelUnavailable'));
  assert.equal(errorText(apiError({messageKey:'errors.insufficientCredits',code:'CONFLICT'},'errors.taskCreate',
    {status:409,uncertain:'errors.submissionUncertain'})),t('errors.insufficientCredits'));
 }
});
test('all mapped public API messages resolve without diagnostic jargon in both languages', async () => {
 const reasons = readFileSync(new URL('../../../services/user-api/src/main/java/com/dreamspace/user/localization/UserMessageKeys.java',import.meta.url),'utf8');
 for (const locale of ['zh-CN','en']) {
  await setLocale(locale);
  for (const [,messageKey] of reasons.matchAll(/"((?:errors|payment)\.[\w.]+)"/g)) {
   const error = apiError({messageKey, requestId:'DEBUG_ID',params:{debug:'DEBUG_ID'}});
   assert.equal(errorText(error), t(messageKey), messageKey);
   assert.doesNotMatch(errorHtml(error), /DEBUG_ID/);
  }
  for (const [key, value] of Object.entries(dictionaries[locale])) {
   if (/^(errors|payment|generation)\./.test(key)) {
    assert.doesNotMatch(value, /HTTP\b|请求编号|请求标识|分页标记|主备节点|快照|凭据|环境配置|request id|pagination cursor|credentials|stack trace|reconciliation_required/i, key);
   }
  }
 }
});
test('PayPal processing, approval, cancellation and credited labels follow current locale without changing state',async()=>{
 const order={provider:'paypal',status:'payment_processing',paypal_state:'pending'};const original=JSON.stringify(order);
 for(const locale of ['en','zh-CN','en']){await setLocale(locale);assert.equal(paymentLabel(order),t('payment.paypalPending'));assert.equal(paymentAction(order),t('payment.reconfirm'));assert.equal(paymentAction({...order,paypal_state:'awaiting_approval'}),t('payment.resume'));assert.equal(paymentLabel({...order,status:'credited'}),t('payment.credited'));assert.equal(paymentAction({...order,status:'cancelled'}),'');}
 assert.equal(JSON.stringify(order),original);
});
test('switching during a payment read translates completion, never submits orders and detaches on unmount',async()=>{
 const previousDocument=globalThis.document,previousFetch=globalThis.fetch;const nodes=new Map();
 const node=id=>{if(!nodes.has(id))nodes.set(id,{isConnected:true,children:[],textContent:'',innerHTML:'',disabled:false,replaceChildren(){this.children=[];},classList:{add(){},remove(){},contains(){return false;}},addEventListener(){},querySelectorAll(){return [];}});return nodes.get(id);};
 const reads=[];let release;const gate=new Promise(resolve=>release=resolve);const controller=new AbortController();
 globalThis.document={getElementById:node,querySelectorAll:()=>[],documentElement:{lang:'en'},title:''};
 globalThis.fetch=async(path,options)=>{reads.push({path,method:options.method||'GET'});await gate;return {ok:true,json:async()=>[]};};
 try{await setLocale('en');const ui=createPaymentUi({session:()=>({authToken:'test',userId:'test'}),refreshBalance:async()=>{},toast(){},route(){},escape:String,signal:controller.signal});const load=ui.page();await setLocale('zh-CN');release();await load;assert.match(node('rechargeState').innerHTML,/暂无/);assert.equal(reads.length,2);assert.ok(reads.every(r=>r.method==='GET'));const before=reads.length;await setLocale('en');assert.equal(reads.length,before);controller.abort();ui.stopPolling();}finally{controller.abort();globalThis.document=previousDocument;globalThis.fetch=previousFetch;}
});
