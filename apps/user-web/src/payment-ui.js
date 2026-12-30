import QRCode from 'qrcode';
import { dateHtml, errorText, errorHtml, paymentFailureKey, t, h, attrMessage, bindText,
  onLocaleChange, formatMoney, formatNumber, apiError, UiError } from './i18n.js';

const paymentKeys = {
  pending: 'payment.awaitingPayment', payment_processing: 'payment.processing', paid: 'payment.crediting',
  credited: 'payment.credited', failed: 'payment.incomplete', cancelled: 'payment.cancelled',
  refund_requested: 'payment.refundRequested', refunded: 'payment.refunded', refund_failed: 'payment.refundFailed'
};
const paypalKeys = {
  creating: 'payment.paypalCreating', awaiting_approval: 'payment.paypalApproval', confirming: 'payment.confirming',
  pending: 'payment.paypalPending', needs_attention: 'payment.providerReview',
  declined: 'payment.paypalDeclined', expired: 'payment.expired'
};
export function paymentReturnOrder(hash, search = '') {
  const fragment = hash.includes('?') ? hash.slice(hash.indexOf('?') + 1) : '';
  const value = new URLSearchParams(fragment).get('order_id') || new URLSearchParams(search).get('order_id');
  return /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value || '') ? value : null;
}

export function paypalReturnContext(hash, search = '') {
  const fragment = new URLSearchParams(hash.includes('?') ? hash.slice(hash.indexOf('?') + 1) : '');
  const query = new URLSearchParams(search);
  const token = fragment.get('token') || query.get('token');
  const orderId = paymentReturnOrder(hash, search);
  const cancelled = /^#recharge\/cancel(?:\?|$)/.test(hash) || fragment.has('paypal_cancel') || query.has('paypal_cancel');
  if (!orderId || (!token && !cancelled && !fragment.has('paypal_return') && !query.has('paypal_return'))) return null;
  return { orderId, token: token && /^[A-Za-z0-9_-]{1,64}$/.test(token) ? token : null, cancelled };
}

const pending = order => ['pending', 'payment_processing'].includes(order.status);
const terminal = order => ['credited', 'failed', 'cancelled', 'refunded'].includes(order.status);

export function paymentStateKey(order) {
  if (pending(order) && order.provider === 'paypal' && typeof order.paypal_state === 'string' && Object.hasOwn(paypalKeys, order.paypal_state)) {
    return paypalKeys[order.paypal_state];
  }
  return typeof order.status === 'string' && Object.hasOwn(paymentKeys, order.status)
    ? paymentKeys[order.status] : 'payment.awaitingConfirmation';
}
export function paymentLabel(order) { return t(paymentStateKey(order)); }
export function paymentAction(order) {
  if (!pending(order)) return '';
  if (order.provider === 'paypal') return t(order.paypal_state === 'awaiting_approval' ? 'payment.resume' : 'payment.reconfirm');
  return order.checkout_uncertain ? '' : t('payment.resume');
}

export function checkoutUrl(value) {
  const url = new URL(value);
  const local = url.protocol === 'http:' && ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname);
  if ((!local && url.protocol !== 'https:') || url.username || url.password) throw new UiError('errors.invalidCheckoutUrl');
  return url.href;
}

const paymentStorageKey = (user, plan, method) => `dreamspace.payment.${user}.${plan}.${method}`;

export function paymentRequestKey(storage, user, plan, method, uuid = () => crypto.randomUUID()) {
  const key = paymentStorageKey(user, plan, method);
  let record;
  try { record = JSON.parse(storage.getItem(key) || 'null'); } catch { /* No readable previous attempt. */ }
  if (!record?.key) {
    record = { key: uuid() };
    storage.setItem(key, JSON.stringify(record));
  }
  return record.key;
}

function methodName(method) {
  if (method.provider === 'paypal') return 'PayPal';
  const type = ['wechat', 'alipay'].includes(method.provider) ? method.provider : method.type;
  if (['wechat', 'alipay', 'unionpay', 'card', 'wallet'].includes(type)) {
    const name = t('payment.methods.' + type);
    return method.type === 'h5' ? name + ' · H5' : name;
  }
  const known = { stripe: 'Stripe', creem: 'Creem', visa: 'Visa', mastercard: 'Mastercard', epay: 'Epay', waffo_pancake: 'Waffo' };
  return method.name || (Object.hasOwn(known, type) && known[type]) ||
    (Object.hasOwn(known, method.provider) ? known[method.provider] : t('account.otherMethod'));
}

export function compatibleMethods(methods, planId) {
  return methods.filter(method => Array.isArray(method.planVersionIds) && method.planVersionIds.includes(planId));
}

export function createPaymentUi({ session, refreshBalance, toast, route, escape, signal, onUnauthorized, onLinkEmail }) {
  const byId = id => document.getElementById(id);
  const choices = byId('checkoutChoices'), submit = byId('checkoutSubmit'), notice = byId('rechargeState');
  const planList = byId('rechargePlans'), methodList = byId('paymentMethodPicker');
  const orderArea = byId('rechargeOrder'), orderCopy = byId('rechargeOrderCopy'), retry = byId('rechargeRetry');
  const ledger = byId('billingPageContent'), refresh = byId('ordersRefresh');
  const backToPlans = byId('rechargeBack');
  const keyFor = (plan, method) => paymentStorageKey(session().userId, plan, method);
  const lastKey = () => `dreamspace.payment.last.${session().userId}`;
  const valid = n => Number.isSafeInteger(n) && n >= 0;
  const money = amount => valid(amount) ? formatMoney(amount) : '—';
  const points = n => valid(n) ? t('credits.count', { p0: formatNumber(n) }) : '—';
  const icon = name => `<i data-lucide="${name}" aria-hidden="true"></i>`;
  const check = `<span class="choice-check" aria-hidden="true">${icon('check')}</span>`;
  let plans = [], methods = [], planId = '', methodId = '', wallet = 0, billingVersion = 0;
  let activeOrder = '', pollTimer, checking = false, busy = false, submitting = null;
  let orders = [], cursor = '', loadingOrders = false, ordersError = false;

  // A response is valid only for the account and view that requested it.
  function scope(panel) {
    const token = session().authToken;
    const version = panel === 'orders' ? billingVersion : wallet;
    return () => !signal.aborted && token && session().authToken === token &&
      version === (panel === 'orders' ? billingVersion : wallet);
  }
  async function request(path, options = {}) {
    const token = session().authToken;
    if (!token) throw new UiError('errors.signInRequired');
    const response = await fetch('/api/user/payments' + path, {
      ...options, headers: { Authorization: 'Bearer ' + token, ...options.headers }, cache: 'no-store', signal
    });
    const data = await response.json().catch(() => null);
    if (!response.ok) {
      if (response.status === 401 && token === session().authToken) onUnauthorized();
      if (path.startsWith('/orders/') && [403, 404].includes(response.status)) {
        throw new UiError('payment.orderUnavailable');
      }
      const uncertain = options.method !== 'POST' ? undefined
        : path === '/orders' ? 'errors.checkoutUncertain' : 'payment.unconfirmed';
      throw apiError(data, 'errors.paymentUnavailable', { status: response.status, uncertain });
    }
    return data;
  }

  function updateChoices() {
    const plan = plans.find(p => p.version_id === planId);
    const compatible = compatibleMethods(methods, planId);
    if (!compatible.some(m => m.id === methodId))
      methodId = (compatible.find(m=>!m.requiresEmailLink) || compatible[0])?.id || '';
    const needsEmail = compatible.some(m => m.id === methodId && m.requiresEmailLink);
    const hint = byId('checkoutEmailHint');
    if (needsEmail && !activeOrder) hint.classList.remove('hidden');
    else hint.classList.add('hidden');
    const locked = busy || Boolean(submitting) || checking || Boolean(activeOrder);
    for (const button of planList.querySelectorAll('button')) {
      button.setAttribute('aria-pressed', String(button.dataset.plan === planId));
      button.disabled = locked;
    }
    for (const button of methodList.querySelectorAll('button')) {
      button.setAttribute('aria-pressed', String(button.dataset.paymentMethod === methodId));
      button.disabled = locked;
    }
    byId('checkoutPoints').textContent = plan ? points(plan.grant_points) : '—';
    submit.disabled = locked || !methodId || !plan;
    submit.textContent = busy || submitting ? t('payment.creatingOrder') : activeOrder ? t('payment.awaitingConfirmation')
      : !plan || !methodId ? t('payment.unavailableMethod') : needsEmail ? t('profile.linkEmail') : t('account.confirmPayment', { p0: money(plan.price_cents) });
  }
  function renderMethods() {
    const compatible = compatibleMethods(methods, planId);
    methodList.innerHTML = compatible.length ? compatible.map(method => {
      const type = method.provider === 'wechat' || method.type === 'wechat' ? 'message-circle'
        : ['visa', 'mastercard', 'card', 'unionpay'].includes(method.type) ? 'credit-card' : 'wallet';
      return `<button class="payment-method-option" type="button" data-payment-method="${escape(method.id)}">
        ${icon(type)}<span>${escape(methodName(method))}${method.requiresEmailLink ? '<small>'+h('payment.needsEmail')+'</small>' : ''}</span>${check}</button>`;
    }).join('') : `<p class="account-empty" role="status">${h('payment.noMethods')}</p>`;
    updateChoices();
    window.lucide?.createIcons();
  }
  function renderPlans() {
    planList.innerHTML = plans.map(plan => {
      const title = ['PLAN_10', 'PLAN_20', 'PLAN_50'].includes(plan.code) ? '' : plan.name;
      const price = money(plan.price_cents).replace(/\.00$/, '');
      return `<button class="recharge-plan" type="button" data-plan="${escape(plan.version_id)}">
        <span class="plan-credits">${icon('sparkles')}${escape(points(plan.grant_points))}</span>
        ${check}<strong>${escape(price)}</strong>${title ? `<small>${escape(title)}</small>` : ''}</button>`;
    }).join('');
    renderMethods();
  }
  async function load() {
    const current = scope('recharge');
    choices.classList.add('hidden');
    notice.classList.remove('hidden');
    notice.innerHTML = h('payment.loading');
    try {
      const [p, m] = await Promise.all([request('/plans'), request('/methods')]);
      if (!current()) return;
      plans = p.filter(plan => plan.version_id && valid(plan.grant_points) && valid(plan.price_cents));
      methods = m.filter(method => method.id);
      if (!plans.length) { notice.innerHTML = h('payment.noPlans'); return; }
      if (!plans.some(plan => plan.version_id === planId)) {
        planId = (plans.find(plan => compatibleMethods(methods, plan.version_id).length) || plans[0]).version_id;
      }
      renderPlans();
      choices.classList.remove('hidden');
      notice.classList.add('hidden');
    } catch (error) {
      if (!current()) return;
      notice.innerHTML = `${errorHtml(error, 'errors.paymentUnavailable')}
        <button class="action-btn" type="button" data-payment-reload>${h('common.retry')}</button>`;
    }
  }
  planList.addEventListener('click', event => {
    const button = event.target.closest('[data-plan]');
    if (!button || button.disabled) return;
    planId = button.dataset.plan;
    renderMethods();
  }, { signal });
  methodList.addEventListener('click', event => {
    const button = event.target.closest('[data-payment-method]');
    if (!button || button.disabled) return;
    methodId = button.dataset.paymentMethod;
    updateChoices();
  }, { signal });
  notice.addEventListener('click', event => {
    if (event.target.closest('[data-payment-reload]')) void load();
  }, { signal });

  function remember(id) {
    try { sessionStorage.setItem(lastKey(), id); } catch { /* Current page still tracks the order. */ }
  }
  function lastOrder() {
    try { return sessionStorage.getItem(lastKey()); } catch { return null; }
  }
  function forgetLast(id) {
    try { if (lastOrder() === id) sessionStorage.removeItem(lastKey()); } catch { /* Storage is optional. */ }
  }
  function finish(order) {
    forgetLast(order.id);
    try {
      const key = keyFor(order.plan_version_id, `${order.provider}:${order.payment_method}`);
      const previous = JSON.parse(sessionStorage.getItem(key) || 'null');
      if (previous?.orderId === order.id) sessionStorage.removeItem(key);
    } catch { /* A blocked browser store cannot affect settlement. */ }
  }
  function stopPolling() {
    wallet++;
    clearOrder();
  }
  function clearOrder() {
    clearTimeout(pollTimer);
    activeOrder = '';
    checking = false;
    busy = false;
    orderArea.classList.add('hidden');
    orderCopy.replaceChildren();
  }
  function showOrder(id, verified) {
    activeOrder = id;
    orderArea.classList.remove('hidden');
    retry.classList.remove('hidden');
    backToPlans.classList.remove('hidden');
    byId('rechargeContinue').classList.add('hidden');
    orderCopy.innerHTML = '<p data-payment-status role="status"></p>';
    if (verified) {
      remember(id);
      orderCopy.insertAdjacentHTML('afterbegin', `<code class="payment-order-id">${escape(id)}</code>`);
    }
    updateChoices();
  }
  // Closing a pending checkout only stops the view. Keep its idempotency key:
  // the same plan and method must still refer to the same unsettled order.
  backToPlans.addEventListener('click', () => {
    if (checking || busy || submitting) return;
    forgetLast(activeOrder);
    clearOrder();
    updateChoices();
    (planList.querySelector('[aria-pressed="true"]') || byId('rechargeTab')).focus();
  }, { signal });
  async function renderQr(payload, current) {
    if (orderCopy.querySelector('.payment-qr-presentation')) return;
    orderCopy.insertAdjacentHTML('afterbegin', `<div class="payment-qr-presentation">
      <strong>${h('payment.scanToPay')}</strong><div class="payment-qr-frame">
      <canvas id="paymentQr" ${attrMessage('payment.qrCode', 'aria-label')}></canvas></div></div>`);
    try {
      await QRCode.toCanvas(byId('paymentQr'), payload, { width: 220, margin: 2, errorCorrectionLevel: 'M' });
    } catch {
      if (current()) orderCopy.querySelector('.payment-qr-presentation').innerHTML = h('payment.qrRenderFailed');
    }
  }
  async function showResult(order, remaining, current) {
    const credited = order.status === 'credited';
    const action = order.checkout_action;
    if (pending(order) && action?.type === 'qr') await renderQr(action.payload, current);
    if (!current()) return;
    if (!pending(order)) orderCopy.querySelector('.payment-qr-presentation')?.remove();
    const status = orderCopy.querySelector('[data-payment-status]');
    const detail = credited ? 'payment.creditedDetails' : ['failed', 'cancelled'].includes(order.status)
      ? 'payment.retryDetails' : order.status === 'paid' ? 'payment.waitForCredits'
        : ['refund_requested', 'refunded', 'refund_failed'].includes(order.status) ? '' : paymentFailureKey(order.failure_key);
    bindText(status, () => t('payment.orderSummary', {
      p0: paymentLabel(order), p1: money(order.amount_minor),
      p2: valid(order.granted_points) ? formatNumber(order.granted_points) : '—', p3: detail ? t(detail) : ''
    }));
    if (terminal(order)) {
      finish(order);
      activeOrder = '';
      retry.classList.add('hidden');
      backToPlans.classList.add('hidden');
      byId('rechargeContinue').classList.toggle('hidden', !credited);
      if (credited) await refreshBalance();
    } else if (remaining > 0 && (pending(order) || order.status === 'paid')) {
      pollTimer = setTimeout(() => {
        if (current() && activeOrder === order.id) void queryOrder(order.id, remaining - 1);
      }, 3000);
    }
  }
  async function queryOrder(id, remaining = 20, confirm = false, returnToken = null) {
    if (!id || checking) return;
    clearTimeout(pollTimer);
    const current = scope('recharge');
    if (activeOrder !== id) showOrder(id, false);
    checking = retry.disabled = backToPlans.disabled = true;
    let status = orderCopy.querySelector('[data-payment-status]');
    if (!status.textContent || remaining === 20) bindText(status, () => t('payment.checkingOrder'));
    try {
      const path = '/orders/' + encodeURIComponent(id);
      let order = await request(path);
      if (!current()) return;
      if (order?.id !== id) throw new UiError('payment.orderUnavailable');
      if (!orderCopy.querySelector('.payment-order-id')) {
        showOrder(id, true);
        status = orderCopy.querySelector('[data-payment-status]');
      }
      if (confirm && order.provider === 'paypal' && pending(order)) {
        bindText(status, () => t('payment.confirmingPaypal'));
        order = await request(path + '/confirm', {
          method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ token: returnToken })
        });
        if (!current()) return;
        if (order?.id !== id) throw new UiError('payment.orderUnavailable');
      }
      await showResult(order, remaining, current);
    } catch (error) {
      if (!current()) return;
      if (error.messageKey === 'payment.orderUnavailable') {
        forgetLast(id);
        clearOrder();
        updateChoices();
        toast(() => t('payment.orderUnavailable'));
      } else bindText(status, () => errorText(error, 'payment.unconfirmed'));
    } finally {
      if (current()) {
        checking = retry.disabled = backToPlans.disabled = false;
        updateChoices();
      }
    }
  }
  // Only explicit checkout or resume can hand control to a provider. A return,
  // reload or language change must never submit the previous checkout again.
  async function openOrder(order, current) {
    if (!current()) return;
    showOrder(order.id, true);
    retry.disabled = backToPlans.disabled = false;
    if (pending(order)) {
      const action = order.checkout_action;
      if (action?.type === 'form-post') {
        const form = document.createElement('form');
        form.method = 'POST';
        form.action = checkoutUrl(action.url);
        form.hidden = true;
        for (const [name, value] of Object.entries(action.fields || {})) {
          const input = document.createElement('input');
          input.type = 'hidden';
          input.name = name;
          input.value = String(value);
          form.append(input);
        }
        document.body.append(form);
        HTMLFormElement.prototype.submit.call(form);
        form.remove();
        return;
      }
      if (action?.type !== 'qr' && (action?.url || order.checkout_url)) {
        window.location.assign(checkoutUrl(action?.url || order.checkout_url));
        return;
      }
    }
    await showResult(order, 20, current);
    if (current()) orderArea.scrollIntoView({ block: 'nearest' });
  }
  async function createOrder() {
    if (busy || submitting || submit.disabled || !planId || !methodId || !compatibleMethods(methods, planId).some(m => m.id === methodId)) return;
    if (methods.some(m=>m.id === methodId && m.requiresEmailLink)) return onLinkEmail(submit);
    const current = scope('recharge');
    const token = session().authToken;
    const plan = planId, method = methodId;
    busy = true;
    submitting = token;
    updateChoices();
    try {
      const key = paymentRequestKey(sessionStorage, session().userId, plan, method);
      const order = await request('/orders', {
        method: 'POST', headers: { 'Content-Type': 'application/json', 'Idempotency-Key': key },
        body: JSON.stringify({ planVersionId: plan, paymentMethod: method, idempotencyKey: key })
      });
      if (token !== session().authToken || signal.aborted) return;
      if (!order?.id) throw new UiError('errors.checkoutUncertain');
      try { sessionStorage.setItem(keyFor(plan, method), JSON.stringify({ key, orderId: order.id })); }
      catch { /* Keep the existing request key if the storage quota changed. */ }
      if (current()) await openOrder(order, current);
      else if (terminal(order)) {
        finish(order);
        if (order.status === 'credited') await refreshBalance();
      }
      else remember(order.id);
    } catch (error) {
      if (current()) toast(() => errorText(error, 'errors.checkoutUncertain'));
    } finally {
      if (submitting === token) submitting = null;
      if (current()) busy = false;
      if (token === session().authToken && !signal.aborted) updateChoices();
    }
  }
  submit.addEventListener('click', createOrder, { signal });
  retry.addEventListener('click', () => { if (activeOrder) void queryOrder(activeOrder); }, { signal });
  async function page(context) {
    stopPolling();
    const current = scope('recharge');
    const id = context?.orderId || lastOrder();
    if (context?.resumed) {
      void openOrder(context.resumed, current).catch(error => {
        if (current()) toast(() => errorText(error, 'payment.unconfirmed'));
      });
    } else if (id) {
      if (context?.cancelled) toast(() => t('payment.returned'));
      void queryOrder(id, 20, !context?.cancelled && Boolean(context?.token), context?.token);
    }
    await load();
  }

  function orderRow(order) {
    const action = paymentAction(order);
    const status = order.status === 'credited' ? 'credited' : pending(order) ? 'pending' : 'other';
    const method = methodName({ type: order.payment_method, provider: order.provider });
    const detail = order.failure_key || order.failure_reason ? h(paymentFailureKey(order.failure_key)) : '';
    return `<tr class="order-row" data-status="${status}">
      <td class="order-time">${dateHtml(order.created_at, { hour: '2-digit', minute: '2-digit' })}
        <code class="payment-order-id">${escape(order.id)}</code></td>
      <td class="order-amount"><strong>${escape(money(order.amount_minor))}</strong><span>${escape(points(order.granted_points))}</span></td>
      <td class="order-method">${escape(method)}</td>
      <td class="order-status"><strong>${h(paymentStateKey(order))}</strong>${detail ? `<small>${detail}</small>` : ''}</td>
      <td class="order-action">${action ? `<button class="action-btn" type="button" data-payment-resume="${escape(order.id)}">${escape(action)}</button>`
        : order.checkout_uncertain ? h('payment.awaitingProvider') : order.status === 'credited' && valid(order.granted_points)
          ? `<span class="mobile-result">${icon('circle-check')}${h('payment.creditedPoints', { p0: formatNumber(order.granted_points) })}</span>` : ''}</td>
    </tr>`;
  }
  function renderOrders() {
    const table = orders.length ? `<table class="payment-table" ${attrMessage('billing.paymentOrders', 'aria-label')}>
      <thead><tr>${['billing.timeAndOrder', 'billing.amountAndCredits', 'billing.provider', 'common.status', 'common.actions']
        .map(key => `<th scope="col">${h(key)}</th>`).join('')}</tr></thead>
      <tbody>${orders.map(orderRow).join('')}</tbody></table>` : '';
    const footer = loadingOrders ? `<p role="status">${h('payment.loadingOrders')}</p>`
      : ordersError ? `<p class="form-error" role="alert">${h('errors.billingRetry')}</p>
          <button type="button" class="action-btn" data-payment-retry>${h('common.retry')}</button>`
        : !orders.length ? `<p class="account-empty">${h('payment.noOrders')}</p>`
          : cursor ? `<button type="button" class="action-btn" data-payment-more>${h('common.loadMore')}</button>` : '';
    ledger.innerHTML = `${table}<div class="payment-billing-footer">${footer}</div>`;
    refresh.disabled = loadingOrders || busy;
    ledger.querySelectorAll('[data-payment-resume]').forEach(button => { button.disabled = busy || loadingOrders; });
    window.lucide?.createIcons();
  }
  function cancelBilling() {
    billingVersion++;
    busy = loadingOrders = false;
    ledger.setAttribute('aria-busy', 'false');
  }
  let retryAppend = false;
  async function billing(append = false) {
    if (loadingOrders || busy || (append && !cursor)) return;
    const current = scope('orders');
    const previous = orders.length;
    loadingOrders = true;
    ordersError = false;
    ledger.setAttribute('aria-busy', 'true');
    renderOrders();
    try {
      const page = await request('/orders?limit=20' + (append ? '&before=' + encodeURIComponent(cursor) : ''));
      if (!current()) return;
      const outstanding = new Set(orders.filter(order => !terminal(order)).map(order => order.id));
      outstanding.add(lastOrder());
      const seen = new Set(append ? orders.map(order => order.id) : []);
      const added = page.items.filter(order => {
        if (!order.id || seen.has(order.id)) return false;
        seen.add(order.id);
        return true;
      });
      orders = append ? [...orders, ...added] : added;
      cursor = page.nextCursor;
      for (const order of added) if (terminal(order)) finish(order);
      if (added.some(order => order.status === 'credited' && outstanding.has(order.id))) void refreshBalance();
    } catch {
      if (current()) { ordersError = true; retryAppend = append; }
    } finally {
      if (current()) {
        loadingOrders = false;
        ledger.setAttribute('aria-busy', 'false');
        renderOrders();
        if (append && !ordersError) {
          const row = ledger.querySelectorAll('.order-row')[previous];
          if (row) { row.tabIndex = -1; row.focus({ preventScroll: true }); }
        }
      }
    }
  }
  async function resume(id) {
    if (busy || loadingOrders || !orders.some(order => order.id === id && paymentAction(order))) return;
    const current = scope('orders');
    busy = true;
    renderOrders();
    try {
      const order = await request('/orders/' + encodeURIComponent(id) + '/resume', { method: 'POST' });
      if (current() && id === order.id) route('recharge', { resumed: order });
    } catch (error) {
      if (current()) toast(() => errorText(error, 'payment.unconfirmed'));
    } finally {
      if (current()) { busy = false; renderOrders(); }
    }
  }
  ledger.addEventListener('click', event => {
    const resumeButton = event.target.closest('[data-payment-resume]');
    if (resumeButton) void resume(resumeButton.dataset.paymentResume);
    else if (event.target.closest('[data-payment-more]')) void billing(true);
    else if (event.target.closest('[data-payment-retry]')) void billing(retryAppend);
  }, { signal });
  refresh.addEventListener('click', () => void billing(), { signal });
  onLocaleChange(() => {
    if (plans.length) renderPlans();
    if (ledger.children.length) renderOrders();
  }, signal);

  function reset() {
    stopPolling();
    cancelBilling();
    submitting = null;
    plans = []; methods = []; orders = [];
    cursor = planId = methodId = '';
    for (const node of [planList, methodList, ledger, notice]) node.replaceChildren();
    choices.classList.add('hidden');
    updateChoices();
  }
  return { page, billing, stopPolling, cancelBilling, reset, refreshMethods:load };
}
