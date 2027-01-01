import { createI18n } from 'vue-i18n';
import { nextTick } from 'vue';
import zh from './locales/zh-CN.json' with { type:'json' };
import en from './locales/en.json' with { type:'json' };

export const supportedLocales = Object.freeze([{id:'zh-CN',name:'简体中文',short:'ZH',flag:'🇨🇳'},{id:'en',name:'English',short:'EN',flag:'🇺🇸'}]);
export function resolveLocale(saved, languages=[]) {
  if (supportedLocales.some(item=>item.id===saved)) return saved;
  for (const value of languages) {const language=String(value).toLowerCase();if(language.startsWith('zh'))return 'zh-CN';if(language.startsWith('en'))return 'en';}
  return 'en';
}
let initial='en';
try {initial=resolveLocale(globalThis.localStorage?.getItem('dream-space-language'),globalThis.navigator?.languages||[]);}catch{}
export const i18n=createI18n({legacy:false,locale:initial,fallbackLocale:'en',flatJson:true,missingWarn:false,fallbackWarn:false,messages:{'zh-CN':zh,en}});
export const getLocale=()=>i18n.global.locale.value;
export const numberParam=value=>({$number:Number(value)||0});
export function t(key,params={}) {const values=Object.fromEntries(Object.entries(params).map(([name,value])=>[name,value&&typeof value==='object'&&'$number' in value?formatNumber(value.$number):value]));const count=params.p0?.$number??params.p0;return i18n.global.t(key,values,typeof count==='number'?count:undefined);}
export const formatNumber=(value,options={})=>new Intl.NumberFormat(getLocale(),{numberingSystem:'latn',...options}).format(Number(value)||0);
export function formatDate(value,options={}) {const date=new Date(value);return Number.isFinite(date.getTime())?new Intl.DateTimeFormat(getLocale(),{calendar:'gregory',numberingSystem:'latn',year:'numeric',month:'2-digit',day:'2-digit',...options}).format(date):'—';}
export const formatMoney=value=>new Intl.NumberFormat(getLocale(),{style:'currency',currency:'CNY',currencyDisplay:getLocale()==='zh-CN'?'symbol':'code'}).format(Number(value)/100);
export const escape=value=>String(value??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const listeners=new Set(),bindings=new Set(),current=new WeakMap();let revision=0;
export function bindText(node,read) {return bind(node,'textContent',read);}
export function bindAttr(node,name,read) {return bind(node,name,read);}
function bind(node,name,read) {
  if(!node)return;let fields=current.get(node);if(!fields){fields=new Map();current.set(node,fields);}const previous=fields.get(name);if(previous)bindings.delete(previous);
  const entry={node:new WeakRef(node),name,read,last:null};fields.set(name,entry);bindings.add(entry);update(entry,node);return entry.last;
}
function update(entry,node){const value=String(entry.read()??'');if(entry.name==='textContent')node.textContent=value;else if(['placeholder','title','alt'].includes(entry.name))node[entry.name]=value;else node.setAttribute(entry.name,value);entry.last=value;}
export function refreshBindings(root=globalThis.document) {
  for(const entry of bindings){const node=entry.node.deref();if(!node||!node.isConnected){bindings.delete(entry);continue;}const actual=entry.name==='textContent'?node.textContent:['placeholder','title','alt'].includes(entry.name)?node[entry.name]:node.getAttribute(entry.name);if(actual!==entry.last){bindings.delete(entry);current.get(node)?.delete(entry.name);continue;}update(entry,node);}
  refreshMessages(root);
}
export function h(key,params={}) {return `<span data-message="${escape(key)}" data-message-params="${escape(JSON.stringify(params))}">${escape(t(key,params))}</span>`;}
export function attrMessage(key,attribute,params={}) {return `${attribute}="${escape(t(key,params))}" data-message-${attribute}="${escape(key)}" data-message-params-${attribute}="${escape(JSON.stringify(params))}"`;}
export function dateHtml(value,options={hour:'2-digit',minute:'2-digit',second:'2-digit'}) {return `<span data-date="${escape(value)}" data-date-options="${escape(JSON.stringify(options))}">${escape(formatDate(value,options))}</span>`;}
export function numberHtml(value){return `<span data-number="${escape(value)}">${escape(formatNumber(value))}</span>`;}
// Only messages chosen by the UI may reach the page. Never render a thrown
// exception, an upstream message, a request ID or arbitrary response parameters.
function displayError(error, fallback, render) {
  if (error instanceof UiError && i18n.global.te(error.messageKey)) {
    return render(error.messageKey, error.params);
  }
  return render(fallback);
}
export const errorText = (error, fallback = 'errors.operationFailed') => displayError(error, fallback, t);
export const errorHtml = (error, fallback = 'errors.operationFailed') => displayError(error, fallback, h);
export function refreshMessages(root=globalThis.document){
  if(!root?.querySelectorAll)return;
  for(const node of root.querySelectorAll('[data-date]')){try{node.textContent=formatDate(node.dataset.date,JSON.parse(node.dataset.dateOptions||'{}'));}catch{}}
  for(const node of root.querySelectorAll('[data-number]'))node.textContent=formatNumber(node.dataset.number);
  for(const node of root.querySelectorAll('[data-message]')) {try{node.textContent=t(node.dataset.message,JSON.parse(node.dataset.messageParams||'{}'));}catch{}}
  for(const attr of ['aria-label','title','placeholder','alt'])for(const node of root.querySelectorAll(`[data-message-${attr}]`)){try{node.setAttribute(attr,t(node.getAttribute(`data-message-${attr}`),JSON.parse(node.getAttribute(`data-message-params-${attr}`)||'{}')));}catch{}}
}
export function onLocaleChange(callback,signal){listeners.add(callback);const off=()=>listeners.delete(callback);signal?.addEventListener('abort',off,{once:true});return off;}
export async function setLocale(locale){
 if(!supportedLocales.some(item=>item.id===locale))return false;
 const epoch=++revision;i18n.global.locale.value=locale;
 try{globalThis.localStorage?.setItem('dream-space-language',locale);}catch{}
 if(globalThis.document){document.documentElement.lang=locale;document.title=t('brand.title');}
 await nextTick();if(epoch!==revision)return false;
 for(const callback of listeners)callback(locale);refreshBindings();return true;
}
export function initializeLocale(){if(globalThis.document){document.documentElement.lang=getLocale();document.title=t('brand.title');}}
export class UiError extends Error {constructor(key,params={}){super();this.name='UiError';this.messageKey=key;this.params=params;Object.defineProperty(this,'message',{get:()=>t(key,params),configurable:true});}}
const errorCodes = {
  UNAUTHORIZED: 'errors.sessionExpired', FORBIDDEN: 'errors.accessDenied',
  PRICING_CHANGED: 'errors.pricingChanged', NOT_FOUND: 'errors.notFound',
  RATE_LIMITED: 'errors.rateLimited', UPSTREAM_UNAVAILABLE: 'errors.serviceUnavailable',
  INVALID_REQUEST: 'errors.invalidRequest', CONFLICT: 'errors.conflict',
  INTERNAL_ERROR: 'errors.serviceUnavailable', REFERENCE_IMAGE_UNAVAILABLE: 'errors.referenceUnavailable',
  PROMPT_TOO_LONG: 'errors.promptTooLong'
};
const paymentReasons = new Set([
  'payment.paypalProcessingHelp', 'payment.paypalIncompleteHelp', 'payment.paypalReviewHelp',
  'payment.paypalOrderReviewHelp', 'payment.paypalExpiredHelp', 'payment.paypalReversalHelp',
  'payment.paypalReversalReview', 'payment.checkoutUnavailable', 'payment.incomplete', 'payment.unconfirmed'
]);
export function paymentFailureKey(key) {
  if (paymentReasons.has(key)) return key;
  if (typeof key === 'string' && /^errors\.(paypal|payment|checkout|refund)/.test(key) && i18n.global.te(key)) return key;
  return 'payment.unconfirmed';
}
export function apiError(body, fallback = 'errors.operationFailed', {status, uncertain} = {}) {
  const reason = body?.messageKey, code = body?.code;
  const knownReason = typeof reason === 'string' && (reason.startsWith('errors.') || paymentReasons.has(reason))
    && i18n.global.te(reason);
  const byCode = typeof code === 'string' && Object.hasOwn(errorCodes, code) ? errorCodes[code] : null;
  const specific = knownReason && reason !== 'errors.operationFailed';
  // A timeout or generic server failure does not prove a submission was rejected.
  if (uncertain && (status >= 500 || status === 408 || code === 'INTERNAL_ERROR') &&
      (!specific || reason === 'errors.serviceUnavailable' || reason === 'errors.paymentUnavailable')) {
    return new UiError(uncertain);
  }
  if (!specific && (status === 401 || code === 'UNAUTHORIZED')) {
    return new UiError(fallback === 'errors.invalidCredentials' ? fallback : 'errors.sessionExpired');
  }
  const key = specific ? reason : byCode || fallback;
  // The prompt length is the only dynamic value in the public error contract.
  if (key === 'errors.promptTooLong') {
    const limit = body?.params?.p0;
    return Number.isSafeInteger(limit) && limit > 0
      ? new UiError(key, { p0: limit }) : new UiError('errors.shortenPrompt');
  }
  return new UiError(key);
}
export const apiMessage=(body,fallback)=>apiError(body,fallback).message;
const values={'默认':'generation.defaultModel','自动':'generation.qualityOption.auto','智能':'generation.auto','推荐':'explore.recommended','人像':'explore.portrait','摄影':'explore.photography','动漫':'explore.anime','插画':'explore.illustration','设计':'explore.design','通用模型':'generation.generalModel','写实模型':'generation.realisticModel','动漫模型':'generation.animeModel'};
export const displayValue=value=>values[value]?t(values[value]):value;
