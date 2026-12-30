import { apiError, bindText, errorText, t, UiError } from './i18n.js';

// Only a signed-in user who explicitly opens the email form can request this proof.
export function mountProfileEmail({state, slider, signal, onLinked, onUnauthorized}) {
  const byId = id => document.getElementById(id);
  const panel = byId('emailLinkPanel'), form = byId('emailLinkForm');
  const openButton = byId('emailLinkOpen'), cancel = byId('emailLinkCancel');
  const address = byId('emailLinkAddress'), code = byId('emailLinkCode');
  const password = byId('emailLinkPassword'), confirmation = byId('emailLinkConfirm');
  const send = byId('emailLinkSend'), submit = byId('emailLinkSubmit'), feedback = byId('emailLinkMessage');
  const fields = [address,code,password,confirmation];
  const endpoint = '/api/user/auth/profile/email';
  const cooldowns = new Map();
  let version = 0, timer, sending = false, saving = false, expanded = false, request;
  const email = () => address.value.trim().toLowerCase();
  function message(key,field) {
    feedback.classList.toggle('notice',!field);
    for (const input of fields) input.setAttribute('aria-invalid',String(field === input));
    bindText(feedback,()=>key ? t(key) : '');
    field?.focus();
  }
  function refresh() {
    clearTimeout(timer);
    const wait = Math.ceil(((cooldowns.get(email()) || 0) - Date.now()) / 1000);
    const busy = sending || saving;
    send.disabled = busy || wait > 0;
    submit.disabled = cancel.disabled = busy;
    byId('profileClose').disabled = saving;
    for (const input of fields) input.disabled = busy;
    form.setAttribute('aria-busy',String(busy));
    bindText(send,()=>wait > 0 ? wait + 's' : t(cooldowns.has(email()) ? 'auth.resendCode' : 'auth.sendCode'));
    if (expanded && wait > 0) timer = setTimeout(refresh,1000);
  }
  function reset() {
    version++;
    if (sending) slider.cancel();
    request?.abort();
    sending = saving = expanded = false;
    form.reset();
    message('');
    refresh();
    form.classList.add('hidden');
    openButton.classList.remove('hidden');
    openButton.setAttribute('aria-expanded','false');
  }
  function show(email) {
    const linked = typeof email === 'string' && !!email.trim();
    if (linked) reset();
    panel.classList.toggle('hidden',linked);
    byId('profilePasswordForm').classList.toggle('hidden',!linked);
    bindText(byId('profileEmail'),()=>linked ? email : t('profile.emailUnlinked'));
  }
  function open() {
    if (panel.classList.contains('hidden') || saving || sending) return;
    expanded = true;
    form.classList.remove('hidden');
    openButton.classList.add('hidden');
    openButton.setAttribute('aria-expanded','true');
    refresh();
    address.focus();
    panel.scrollIntoView({block:'start'});
  }
  const validEmail = () => email().length <= 320 && /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email());
  const current = (n,token) => n === version && token === state.authToken && !signal.aborted;
  function post(path,body,token,signal) {
    return window.fetch(path,{method:'POST',headers:{'Content-Type':'application/json',Authorization:'Bearer '+token},
      body:JSON.stringify(body),cache:'no-store',redirect:'error',signal});
  }
  function failure(error,fallback) {
    if (error?.messageKey === 'errors.emailExists') return message('errors.emailLinkOccupied',address);
    const field = error?.messageKey === 'errors.verificationExpired' ? code : null;
    feedback.classList.remove('notice');
    bindText(feedback,()=>errorText(error,fallback));
    field?.setAttribute('aria-invalid','true');
    (field || feedback).focus();
  }
  openButton.addEventListener('click',open,{signal});
  cancel.addEventListener('click',()=>{reset();openButton.focus();},{signal});
  form.addEventListener('input',event=>{
    if (event.target === address) { code.value=''; refresh(); }
    message('');
  },{signal});
  send.addEventListener('click',async()=>{
    if (send.disabled || !expanded || !state.loggedIn) return;
    if (!validEmail()) return message('errors.emailInvalid',address);
    const n = ++version, token = state.authToken, recipient = email();
    sending = true;
    message('');
    refresh();
    try {
      const response = await slider.run('email_link',recipient,(proof,signal)=>
        post(endpoint+'/verification-codes',{email:recipient,...proof},token,signal));
      if (!current(n,token)) return;
      if (!response) return;
      if (response.status === 401) return onUnauthorized();
      if (response.status !== 204) throw apiError(await response.json(),'errors.verificationSend');
      if (!current(n,token)) return;
      for (const [key,time] of cooldowns) if (time <= Date.now()) cooldowns.delete(key);
      cooldowns.set(recipient,Date.now()+60000);
      message('auth.codeSent');
    } catch (error) {
      if (current(n,token)) { sending=false; refresh(); failure(error,'errors.verificationSend'); }
    } finally {
      if (current(n,token) && sending) {
        sending=false;
        refresh();
        (send.disabled ? code : send).focus();
      }
    }
  },{signal});
  form.addEventListener('submit',async event=>{
    event.preventDefault();
    if (saving || sending || !expanded || !state.loggedIn) return;
    if (!validEmail()) return message('errors.emailInvalid',address);
    if (!/^\d{6}$/.test(code.value.trim())) return message('errors.verificationRequired',code);
    if (password.value.length < 8) return message('errors.passwordLength',password);
    if (new TextEncoder().encode(password.value).length > 72) return message('errors.wechatPasswordBytes',password);
    if (confirmation.value !== password.value) return message('errors.passwordMismatch',confirmation);
    const n = ++version, token=state.authToken, recipient=email();
    const controller = request = new AbortController();
    const timeout = setTimeout(()=>controller.abort(),15000);
    saving=true;
    message('common.saving');
    refresh();
    try {
      const response=await post(endpoint,{email:recipient,password:password.value,verificationCode:code.value.trim()},token,controller.signal);
      if (!current(n,token)) return;
      if (response.status===401) return onUnauthorized();
      const result=await response.json();
      if (!current(n,token)) return;
      if (!response.ok) throw apiError(result,'errors.emailLinkFailed',{status:response.status,uncertain:'errors.emailLinkUncertain'});
      if (result?.userId !== state.userId || result.email !== recipient || typeof result.token !== 'string'
          || !result.token.trim() || result.token === token || typeof result.expiresAt !== 'string'
          || !Number.isFinite(Date.parse(result.expiresAt)))
        throw new UiError('errors.emailLinkUncertain');
      saving=false;
      show(result.email);
      onLinked(result);
    } catch (error) {
      if (current(n,token)) { saving=false; refresh(); failure(error,'errors.emailLinkUncertain'); }
    } finally {
      clearTimeout(timeout);
      if (request === controller) request=undefined;
    }
  },{signal});
  signal.addEventListener('abort',reset,{once:true});
  return {reset,show,open,saving:()=>saving};
}
