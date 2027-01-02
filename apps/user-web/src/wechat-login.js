import { apiError, bindText, errorText, getLocale, t, UiError } from './i18n.js';
import { detailLogin, detailLoginHash } from './inspiration-share.js';

const base = '/api/user/auth/wechat';
const storageKey = 'dream-space-wechat-attempt';
const validAttempt = value => typeof value === 'string' && /^[a-f0-9]{32}$/.test(value);

// Check the full session before publishing it to the other tabs or displaying an account balance.
function validSession(session) {
  return typeof session?.token === 'string' && !!session.token.trim()
    && typeof session.userId === 'string' && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.test(session.userId)
    && (session.email === null || (typeof session.email === 'string' && !!session.email.trim()))
    && typeof session.expiresAt === 'string' && Number.isFinite(Date.parse(session.expiresAt))
    && Number.isSafeInteger(session.creditsRemaining) && Number.isSafeInteger(session.creditsTotal);
}

export function wechatChannel(options, browser) {
  const agent = browser.userAgent || '';
  if (/MicroMessenger/i.test(agent)) return options?.service === true ? 'service' : '';
  const mobile = /Android|iPhone|iPad|iPod|Mobile/i.test(agent)
    || (/Macintosh/i.test(agent) && browser.maxTouchPoints > 1);
  if (mobile) return options?.service === true ? 'guide' : '';
  return options?.website === true ? 'website' : '';
}

export function wechatOutcome(hash) {
  return /^#wechat\/(complete|cancelled|expired|failed)$/.exec(hash)?.[1] || '';
}

export function authorizationTarget(result, channel) {
  if (!validAttempt(result?.attempt) || !['website','service'].includes(channel)) throw new UiError('errors.wechatUnavailable');
  const url = new URL(result.authorizationUrl);
  const path = channel === 'website' ? '/connect/qrconnect' : '/connect/oauth2/authorize';
  if (url.origin !== 'https://open.weixin.qq.com' || url.username || url.password || url.pathname !== path
    || url.searchParams.get('state') !== result.attempt || url.hash !== '#wechat_redirect')
    throw new UiError('errors.wechatUnavailable');
  return url.href;
}

// The proof cookie stays HttpOnly. This tab retains only the public request id and navigation intent.
export function rememberWechat(storage, attempt, context) {
  if (!validAttempt(attempt)) throw new UiError('errors.wechatExpired');
  const data = JSON.stringify({attempt, ...safeContext(context)});
  storage.setItem(storageKey,data);
  if (storage.getItem(storageKey) !== data) throw new UiError('errors.wechatUnavailable');
}
function safeContext(context) {
  if (typeof context?.artwork === 'string') {
    const work = detailLogin(context.artwork);
    if (work) return {artwork:detailLoginHash(work.mode,work)};
  }
  const saved = {};
  if (['generate','profile','billing','orders','redeem','recharge'].includes(context?.page)) saved.page=context.page;
  if (context?.mode === 'register') saved.mode='register';
  const invitation = typeof context?.invitationCode === 'string' ? context.invitationCode.trim() : '';
  if (/^[a-zA-Z0-9]{12}$/.test(invitation)) saved.invitationCode=invitation.toUpperCase();
  return saved;
}
export function takeWechat(storage) {
  try {
    const raw = storage.getItem(storageKey);
    storage.removeItem(storageKey);
    const data = JSON.parse(raw);
    if (validAttempt(data?.attempt)) return {attempt:data.attempt,...safeContext(data)};
  } catch { /* Storage unavailable, malformed or stale. Do not exchange anything. */ }
  return null;
}

export function mountWechatLogin({signal,context,restore,onSession,onBinding,onCancel,focus = node => node.focus()}) {
  const byId = id => document.getElementById(id);
  const area = byId('wechatAccess');
  const button = byId('wechatStart');
  const label = byId('wechatStartLabel');
  const hint = byId('wechatHint');
  const feedback = byId('wechatFeedback');
  const email = byId('emailFields');
  const pending = byId('wechatPending');
  let channel = '', attempt = '', generation = 0, busy = false, open = false;
  const cancelButton = byId('wechatCancel');
  let request, receiving = '', emailBusy = false;
  let bindingDeadline = 0, expiryTimer, submittingBinding = false;

  function message(node,read) {
    bindText(node,read);
    node.classList.toggle('hidden',!node.textContent);
  }
  function setEmailBusy(value,submitting = false) {
    const wasSubmitting = submittingBinding;
    submittingBinding = value && submitting && !!attempt;
    emailBusy = value;
    email.disabled = busy || submittingBinding;
    cancelButton.disabled = value;
    button.disabled = busy || emailBusy;
    // Let the server finish a submission made just before expiry. The caller clears
    // the binding synchronously on success. Only a form still open needs a timer.
    if (wasSubmitting && !submittingBinding && attempt) queueMicrotask(checkExpiry);
  }
  function clearBinding() {
    clearTimeout(expiryTimer);
    bindingDeadline = 0;
    attempt = '';
  }
  function checkExpiry() {
    if (!attempt || submittingBinding) return false;
    clearTimeout(expiryTimer);
    const remaining = bindingDeadline - Date.now();
    if (remaining > 0) {
      expiryTimer = setTimeout(checkExpiry,remaining);
      return false;
    }
    exitBinding(new UiError('errors.wechatExpired'));
    return true;
  }
  function setBusy(value) {
    busy = value;
    email.disabled = busy || submittingBinding;
    button.disabled = busy || emailBusy;
    button.setAttribute('aria-busy',String(busy));
    const key = busy ? 'auth.wechatWorking' : channel === 'website' ? 'auth.wechatScan'
      : channel === 'guide' ? 'auth.wechatHowTo' : 'auth.wechatSignIn';
    bindText(label,() => t(key));
  }
  function showFailure(error) {
    feedback.classList.toggle('notice',error?.messageKey === 'auth.wechatCancelled');
    message(feedback,()=>errorText(error,'errors.wechatUnavailable'));
    focus(feedback);
  }
  function clearNotices() {
    if (button.getAttribute('aria-expanded') === 'true') button.setAttribute('aria-expanded','false');
    message(hint,()=> '');
    message(feedback,()=> '');
  }
  function send(action,body,signal) {
    return window.fetch(base+'/'+action,{
      method:body ? 'POST' : 'GET', credentials:'same-origin',cache:'no-store',redirect:'error',
      headers:body ? {'Content-Type':'application/json'} : {},body:body ? JSON.stringify(body) : undefined,signal
    });
  }
  async function readResult(action,response) {
    const result = await response.json();
    if ((action === 'register' || action === 'bind') && (response.status >= 500 || response.status === 408)
        && result?.messageKey !== 'errors.wechatUnavailable') throw new UiError('errors.wechatUncertain');
    if (!response.ok) throw apiError(result,'errors.wechatUnavailable');
    return result;
  }
  async function api(action,body) {
    const active = new AbortController();
    request = active;
    const timeout = setTimeout(()=>active.abort(),12000);
    try {
      return await readResult(action,await send(action,body,active.signal));
    } finally {
      clearTimeout(timeout);
      if (request === active) request = null;
    }
  }
  async function submitLink(action,fields,slider) {
    if (!open || !attempt || !emailBusy) throw new UiError('errors.wechatExpired');
    const id = attempt;
    try {
      let result;
      if (action === 'bind') {
        // Keep the original authorization deadline while the puzzle is open. A
        // failed puzzle must return its raw response for the slider to refresh.
        const response = await slider.run('wechat_binding',fields.email,(proof,signal)=>{
          if (!open || attempt !== id || checkExpiry()) throw new UiError('errors.wechatExpired');
          setEmailBusy(true,true);
          return send(action,{...fields,...proof,attempt:id},signal).then(response=>{
            if (response.status === 400 && attempt === id) setEmailBusy(true,false);
            return response;
          });
        });
        if (!response) return null;
        result = await readResult(action,response);
      } else {
        result = await api(action,{...fields,attempt:id});
      }
      if (!validSession(result)) throw new UiError('errors.wechatUncertain');
      return result;
    } catch (error) {
      if (error instanceof UiError) throw error;
      throw new UiError('errors.wechatUncertain');
    }
  }
  function cancel(id) {
    if (!validAttempt(id)) return;
    void window.fetch(base+'/cancel',{method:'POST',headers:{'Content-Type':'application/json'},
      credentials:'same-origin',redirect:'error',keepalive:true,body:JSON.stringify({attempt:id})}).catch(()=>{});
  }
  function take() {
    try { return takeWechat(window.sessionStorage); } catch { return null; }
  }
  async function options() {
    const expected = generation;
    try {
      const available = await api('options');
      if (!open || expected !== generation || busy || attempt) return;
      channel = wechatChannel(available,window.navigator);
      setBusy(false);
      area.classList.toggle('hidden',!channel);
      if (channel === 'guide') button.setAttribute('aria-expanded','false');
      else button.removeAttribute('aria-expanded');
    } catch { /* An optional provider must never prevent normal email sign-in. */ }
  }
  async function start() {
    if (!open || !channel || busy || emailBusy || attempt || byId('loginSubmit').disabled) return;
    if (channel === 'guide') {
      const expanded = button.getAttribute('aria-expanded') === 'true';
      button.setAttribute('aria-expanded',String(!expanded));
      message(hint,()=>expanded ? '' : t('auth.wechatGuide'));
      if (!expanded) hint.scrollIntoView({block:'nearest'});
      return;
    }
    const navigation = context();
    if (!navigation) return;
    const expected = generation;
    message(feedback,()=> '');
    setBusy(true);
    let started;
    try {
      const result = await api('start',{channel,language:getLocale()});
      started = result?.attempt;
      if (!open || generation !== expected) return cancel(started);
      const target = authorizationTarget(result,channel);
      rememberWechat(window.sessionStorage,started,navigation);
      window.location.assign(target);
    } catch (error) {
      if (!open || generation !== expected) return;
      const saved = take();
      cancel(started || saved?.attempt);
      setBusy(false);
      showFailure(error);
      // The switch or channel may have changed since this tab opened.
      if (!started && error.messageKey === 'errors.wechatUnavailable') await options();
    }
  }

  async function enter(outcome) {
    if (open && (!outcome || busy || attempt || emailBusy)) return;
    open = true;
    const expected = ++generation;
    const saved = take();
    if (!outcome) {
      cancel(saved?.attempt);
      return options();
    }
    if (saved) restore(saved);
    if (outcome !== 'complete' || !saved) {
      cancel(saved?.attempt);
      const key = outcome === 'cancelled' ? 'auth.wechatCancelled'
        : outcome === 'failed' ? 'errors.wechatUnavailable' : 'errors.wechatExpired';
      showFailure(new UiError(key));
      return options();
    }
    setBusy(true);
    feedback.classList.add('notice');
    message(feedback,()=>t('auth.wechatWorking'));
    receiving = saved.attempt;
    try {
      const result = await api('complete',{attempt:receiving});
      if (!open || generation !== expected) return;
      receiving = '';
      setBusy(false);
      message(feedback,()=> '');
      if (result.bindingRequired === true && result.session === null) {
        const remaining = result.bindingExpiresInMs;
        if (!Number.isSafeInteger(remaining) || remaining <= 0 || remaining > 600000)
          throw new UiError('errors.wechatExpired');
        attempt = saved.attempt;
        bindingDeadline = Date.now()+remaining;
        if (checkExpiry()) return;
        pending.classList.remove('hidden');
        onBinding(saved);
        return;
      }
      if (result.bindingRequired !== false || result.bindingExpiresInMs !== 0 || !validSession(result.session))
        throw new UiError('errors.wechatUnavailable');
      onSession(result.session);
    } catch (error) {
      if (!open || generation !== expected) return;
      cancel(saved.attempt);
      receiving = '';
      setBusy(false);
      showFailure(error);
      void options();
    }
  }
  function leave() {
    open = false;
    generation++;
    request?.abort();
    cancel(attempt || receiving);
    clearBinding();
    receiving = channel = '';
    setEmailBusy(false);
    setBusy(false);
    area.classList.add('hidden');
    pending.classList.add('hidden');
    clearNotices();
  }

  function exitBinding(error) {
    if (!attempt) return;
    leave();
    onCancel();
    void enter();
    if (error) showFailure(error);
  }
  email.addEventListener('input',()=>{
    if (open && !busy && feedback.textContent) message(feedback,()=> '');
  },{signal});
  button.addEventListener('click',start,{signal});
  cancelButton.addEventListener('click',()=>exitBinding(),{signal});
  window.addEventListener('pageshow',event=>{
    if (event.persisted && checkExpiry()) return;
    if (!open || !event.persisted || !busy) return;
    leave();
    void enter('cancelled');
  },{signal});
  window.addEventListener('focus',checkExpiry,{signal});
  signal.addEventListener('abort',leave,{once:true});
  return {
    enter,leave,setEmailBusy,exitBinding,clearNotices,canUseEmail:()=>!busy && !emailBusy && !checkExpiry(),
    register:({agreementAccepted,agreementVersions,invitationCode})=>submitLink('register',{agreementAccepted,agreementVersions,invitationCode}),
    bind:({email,password},slider)=>submitLink('bind',{email,password,confirmed:true},slider),
    binding:()=>attempt,completeBinding:clearBinding,
    discard() {
      const saved = take();
      cancel(saved?.attempt);
      return saved?.artwork;
    }
  };
}
