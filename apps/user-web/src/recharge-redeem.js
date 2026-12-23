import { apiError, bindText, errorText, formatNumber, t, UiError } from './i18n.js';

export function mountRechargeRedeem({ session, refreshBalance, signal, onUnauthorized }) {
  const form = document.getElementById('redeemPanel');
  const input = document.getElementById('redeemCode');
  const feedback = document.getElementById('redeemError');
  const submit = document.getElementById('redeemSubmit');
  // Switching panels cannot cancel a redemption that already reached the service.
  const pending = new Map();
  let active = null;

  function message(state = '', read = () => '') {
    feedback.dataset.state = state;
    bindText(feedback, read);
    input.setAttribute('aria-invalid', String(state === 'error'));
  }

  function updateSubmit() {
    const code = input.value.trim();
    submit.disabled = !active || !code || input.readOnly || pending.get(code) === session().authToken;
  }

  function close() {
    active = null;
    input.value = '';
    input.readOnly = false;
    message();
    updateSubmit();
  }

  function open() {
    if (!session().loggedIn || active) return;
    close();
    active = {};
    updateSubmit();
  }

  async function redeem(event) {
    event.preventDefault();
    const panel = active;
    const token = session().authToken;
    const code = input.value.trim();
    if (!panel || !token || !code || submit.disabled || pending.get(code) === token) return;

    const isCurrent = () => active === panel && session().authToken === token && !signal.aborted;
    pending.set(code, token);
    input.readOnly = true;
    if (document.activeElement === submit) input.focus({ preventScroll: true });
    updateSubmit();
    message('pending', () => t('payment.redeeming'));
    try {
      const response = await fetch('/api/user/entitlements/redeem', {
        method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token },
        body: JSON.stringify({ code }), signal
      });
      const result = await response.json().catch(() => null);
      if (session().authToken !== token || signal.aborted) return;
      if (response.status === 401 || response.status === 403) onUnauthorized();
      if (!response.ok) throw apiError(result, 'errors.invalidRedemption', {
        status: response.status, uncertain: 'errors.redemptionUncertain'
      });
      if (isCurrent()) input.value = '';
      await refreshBalance();
      if (!Number.isSafeInteger(result?.points) || result.points < 1) throw new UiError('errors.redemptionUncertain');
      if (isCurrent()) message('success', () => t('payment.redeemedPoints', { p0: formatNumber(result.points) }));
    } catch (error) {
      if (isCurrent()) message('error', () => errorText(error, 'errors.redemptionUncertain'));
    } finally {
      if (pending.get(code) === token) pending.delete(code);
      if (isCurrent()) input.readOnly = false;
      if (active && session().authToken === token && !signal.aborted) updateSubmit();
    }
  }

  input.addEventListener('input', () => { message(); updateSubmit(); }, { signal });
  form.addEventListener('submit', redeem, { signal });
  signal.addEventListener('abort', close, { once: true });
  return { open, close };
}
