import { apiError, bindText, errorText, formatNumber, t } from './i18n.js';

export function mountRechargeRedeem({ session, login, loadPlans, refreshBalance, signal }) {
  const byId = id => document.getElementById(id);
  const backdrop = byId('rechargeRedeemBackdrop');
  const mobileButton = byId('homeRechargeRedeemButton');
  const menuButton = byId('accountMenuButton');
  const closeButton = byId('rechargeRedeemClose');
  const form = byId('redeemPanel');
  const input = byId('redeemModalCode');
  const feedback = byId('redeemModalError');
  const submit = byId('redeemModalSubmit');
  const pending = new Map();
  let active = null;

  function message(state = '', read = () => '') {
    feedback.dataset.state = state;
    bindText(feedback, read);
  }

  function resetForm() {
    input.value = '';
    input.readOnly = false;
    submit.disabled = false;
    message();
  }

  function selectTab(recharge) {
    for (const [name, selected] of [['recharge', recharge], ['redeem', !recharge]]) {
      const tab = byId(name + 'Tab');
      tab.classList.toggle('active', selected);
      tab.setAttribute('aria-selected', String(selected));
      byId(name + 'Panel').classList.toggle('hidden', !selected);
    }
    if (!recharge) input.focus();
  }

  function open(event) {
    if (!session().loggedIn) return login();
    active = { trigger: event.currentTarget === mobileButton ? mobileButton : menuButton };
    byId('accountMenu').classList.add('hidden');
    menuButton.setAttribute('aria-expanded', 'false');
    resetForm();
    selectTab(true);
    backdrop.classList.remove('hidden');
    backdrop.querySelector('.recharge-redeem-dialog').scrollTop = 0;
    closeButton.focus();
    return loadPlans();
  }

  function close(restoreFocus = true) {
    if (!active) return;
    const { trigger } = active;
    active = null;
    backdrop.classList.add('hidden');
    resetForm();
    if (restoreFocus) {
      // Rotation can switch between the profile shortcut and the desktop menu.
      const alternate = trigger === mobileButton ? menuButton : mobileButton;
      (trigger.getClientRects().length ? trigger : alternate).focus();
    }
  }

  function updateSubmit() {
    submit.disabled = input.readOnly || feedback.dataset.state === 'success'
      || pending.get(input.value.trim()) === session().authToken;
  }

  async function redeem(event) {
    event.preventDefault();
    const dialog = active;
    const token = session().authToken;
    const code = input.value.trim();
    if (!dialog || !token || submit.disabled || pending.get(code) === token) return;
    if (!code) {
      message('error', () => t('errors.codeRequired'));
      input.focus();
      return;
    }

    // Closing the dialog does not cancel a redemption already sent to the server.
    const isCurrent = () => active === dialog && session().authToken === token && !signal.aborted;
    pending.set(code, token);
    input.readOnly = true;
    if (document.activeElement === submit) input.focus({ preventScroll: true });
    updateSubmit();
    message('pending', () => t('payment.redeeming'));
    try {
      const response = await fetch('/api/user/entitlements/redeem', {
        method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
        body: JSON.stringify({ code })
      });
      const result = await response.json().catch(() => null);
      if (!response.ok) throw apiError(result, 'errors.invalidRedemption', {
        status: response.status, uncertain: 'errors.redemptionUncertain'
      });
      if (session().authToken !== token || signal.aborted) return;
      await refreshBalance();
      if (isCurrent()) message('success', () => t('payment.redeemedPoints', { p0: formatNumber(result?.points) }));
    } catch (error) {
      if (isCurrent()) message('error', () => errorText(error, 'errors.redemptionUncertain'));
    } finally {
      if (pending.get(code) === token) pending.delete(code);
      if (isCurrent()) input.readOnly = false;
      if (active && session().authToken === token && !signal.aborted) updateSubmit();
    }
  }

  mobileButton.addEventListener('click', open, { signal });
  byId('rechargeRedeemMenuButton').addEventListener('click', open, { signal });
  closeButton.addEventListener('click', () => close(), { signal });
  backdrop.addEventListener('click', event => { if (event.target === backdrop) close(); }, { signal });
  byId('rechargeTab').addEventListener('click', () => selectTab(true), { signal });
  byId('redeemTab').addEventListener('click', () => selectTab(false), { signal });
  input.addEventListener('input', () => { message(); updateSubmit(); }, { signal });
  form.addEventListener('submit', redeem, { signal });
  return { close };
}
