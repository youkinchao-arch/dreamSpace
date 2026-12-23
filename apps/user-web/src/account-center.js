import { bindText, formatNumber, t } from './i18n.js';
import { dateRangeForPreset, mountDateRangePicker } from '../../../packages/ui/date-range-picker.js';

const presetMessages = {
  today: 'common.today', '3d': 'common.last3Days', '7d': 'common.last7Days',
  '30d': 'common.last30Days', month: 'common.thisMonth', all: 'common.allTime'
};

export function accountRangeLabel({ from, to, preset }, today = new Date()) {
  if (!from && !to) return t('common.allTime');
  if (Object.hasOwn(presetMessages, preset)) {
    const range = dateRangeForPreset(preset, 'date-range', today);
    if (from === range.from && to === range.to) return t(presetMessages[preset]);
  }
  return from === to ? from : [from, to].filter(Boolean).join(' – ');
}

// Keep the shared picker’s validation and keyboard handling. Only these two
// account filters use compact labels and larger touch targets.
export function mountAccountPicker(host, options) {
  let value = { from: options.from, to: options.to, preset: 'today' };
  const picker = mountDateRangePicker(host, {
    ...options, requireCompleteRange: true,
    onApply(range) { summarize(range); options.onApply(range); }
  });
  const root = host.shadowRoot;
  const style = document.createElement('style');
  style.textContent = `
    .trigger, .preset, .apply, .input { min-height: 44px; }
    .trigger { height: auto; padding-block: 8px; }
    .trigger::after { content: ''; width: 5px; height: 5px; flex: none; margin: 0 4px 4px auto;
      border: solid currentColor; border-width: 0 1px 1px 0; transform: rotate(45deg); }
    .summary { white-space: normal; line-height: 1.4; }
    @media (max-width: 767px) {
      .popover { max-height: min(72dvh, calc(100dvh - 96px)); }
      .input { font-size: 16px; }
    }
    @media (max-width: 560px) { .popover { bottom: calc(70px + env(safe-area-inset-bottom)); } }
  `;
  root.append(style);
  function summarize(range) {
    value = range;
    const summary = root.querySelector('.summary');
    if (!summary) return;
    summary.textContent = accountRangeLabel(range);
    host.classList.toggle('full-range', summary.textContent.includes(' – '));
  }
  picker.setRange(value);
  summarize(value);
  return {
    setRange(range) { picker.setRange(range); summarize(range); },
    setLocale(locale) { picker.setLocale(locale); summarize(value); },
    destroy: picker.destroy
  };
}

const pages = {
  profile: 'profile', recharge: 'recharge', redeem: 'recharge', billing: 'billing', orders: 'billing'
};
const titles = { profile: 'account.activity', recharge: 'payment.topUpAndRedeem', billing: 'account.billing' };

export function accountSection(page) {
  return Object.hasOwn(pages, page) ? pages[page] : null;
}

export function accountRoute(hash) {
  const route = hash.replace(/^#/, '');
  if (/^recharge(?:\/(?:success|cancel))?(?:\?.*)?$/.test(route)) return 'recharge';
  if (route === 'billing/orders') return 'orders';
  return accountSection(route) ? route : null;
}

export function creditDisplay(remaining, total) {
  const valid = value => Number.isSafeInteger(value) && value >= 0;
  if (!valid(remaining)) return { value: '—', percent: null, retry: true };
  if (!valid(total) || total < remaining) return { value: formatNumber(remaining), percent: null, retry: true };
  if (!total) return { value: '0', percent: null, retry: false };
  return {
    value: formatNumber(remaining) + ' / ' + formatNumber(total),
    percent: Math.round(remaining / total * 100), retry: false
  };
}

export function renderCredits(state) {
  const byId = id => document.getElementById(id);
  const { value, percent, retry } = creditDisplay(state.creditsRemaining, state.creditsTotal);
  byId('quotaValue').textContent = value;
  byId('quotaProgress').style.width = (percent ?? 0) + '%';
  byId('quotaPercent').textContent = percent !== null ? t('credits.percentRemaining', { p0: percent })
    : retry ? t('account.quotaUnavailable') : t('account.noCredits');
  byId('homeFrozenPoints').textContent = !retry && Number.isSafeInteger(state.frozenPoints) && state.frozenPoints > 0
    ? t('account.reserved', { p0: formatNumber(state.frozenPoints) }) : '';
  byId('quotaRetry').classList.toggle('hidden', !retry);
}

// Reloading the account page clears the studio's task timers. Check only the
// lightweight balance while points are held, never restore sessions or submit work.
export function reservationWatch({ state, read, onChange }) {
  let timer, version = 0;
  function stop() {
    version++;
    clearTimeout(timer);
  }
  function sync() {
    stop();
    const { authToken, frozenPoints, creditsRemaining } = state;
    const current = version;
    const active = () => current === version && authToken === state.authToken && state.loggedIn &&
      accountSection(state.page) && !document.hidden;
    if (!Number.isSafeInteger(frozenPoints) || frozenPoints <= 0 || !active()) return;
    let delay = 5000;
    async function check() {
      if (!active()) return;
      const result = await read().catch(() => null);
      if (!active()) return;
      if (result && Number.isSafeInteger(result.frozenPoints) && Number.isSafeInteger(result.availablePoints) &&
          (result.frozenPoints !== frozenPoints || result.availablePoints !== creditsRemaining)) {
        onChange();
        return;
      }
      // A pending review or reconciliation can last much longer than generation.
      delay = Math.min(delay * 2, 60000);
      timer = setTimeout(check, delay);
    }
    timer = setTimeout(check, delay);
  }
  return { sync, stop };
}

// The wallet and ledger have their own deep links but share the profile shell.
export function mountAccountCenter({ state, signal, refreshBalance }) {
  const byId = id => document.getElementById(id);
  const home = byId('profilePage');
  const title = byId('accountTitle');
  const positions = new Map();
  const help = byId('quotaHelp');
  function explain(open) {
    help.setAttribute('aria-expanded', String(open));
    byId('quotaDescription').classList.toggle('hidden', !open);
  }
  help.addEventListener('click', () => {
    // WebKit leaves pointer focus outside the profile unless it is moved here.
    help.focus({ preventScroll: true });
    explain(help.getAttribute('aria-expanded') !== 'true');
  }, { signal });
  byId('quotaRetry').addEventListener('click', async event => {
    const button = event.currentTarget;
    button.disabled = true;
    try { await refreshBalance(); } finally { button.disabled = false; }
  }, { signal });

  home.addEventListener('keydown', event => {
    if (event.key === 'Escape' && help.getAttribute('aria-expanded') === 'true') {
      explain(false);
      help.focus();
      return;
    }
    const tab = event.target.closest('[role="tab"]');
    if (!tab) return;
    const tabs = [...tab.parentElement.querySelectorAll('[role="tab"]')];
    const index = tabs.indexOf(tab);
    const target = { ArrowRight: (index + 1) % tabs.length, ArrowLeft: (index + tabs.length - 1) % tabs.length,
      Home: 0, End: tabs.length - 1 }[event.key];
    if (target === undefined) return;
    event.preventDefault();
    tabs[target].focus();
    tabs[target].click();
  }, { signal });

  function show(page, previous, source) {
    const section = accountSection(page);
    const within = Boolean(accountSection(previous));
    const previousY = window.scrollY;
    if (within && previous !== page && state.loggedIn) positions.set(previous, previousY);
    document.querySelectorAll('[data-profile-trigger]').forEach(button => {
      button.classList.toggle('active', Boolean(section));
      if (section) button.setAttribute('aria-current', 'page');
      else button.removeAttribute('aria-current');
    });
    if (!section) { explain(false); return; }

    bindText(title, () => t(titles[section]));
    for (const item of home.querySelectorAll('.account-sections button')) {
      if (item.dataset.route === section) item.setAttribute('aria-current', 'page');
      else item.removeAttribute('aria-current');
    }
    for (const tab of home.querySelectorAll('[role="tab"][data-route]')) {
      const selected = tab.dataset.route === page;
      tab.tabIndex = selected ? 0 : -1;
      tab.setAttribute('aria-selected', String(selected));
    }
    const panels = {
      homeTimeFilter: page === 'profile', creditHistoryDateFilter: page === 'billing',
      paymentOrdersLink: section === 'recharge', ordersRefresh: page === 'orders',
      activityPanel: page === 'profile', walletPanel: section === 'recharge',
      rechargePage: page === 'recharge', redeemPage: page === 'redeem',
      billingPage: section === 'billing', creditHistoryContent: page === 'billing',
      billingPageContent: page === 'orders'
    };
    for (const [id, visible] of Object.entries(panels)) byId(id).classList.toggle('hidden', !visible);
    const switchingTab = source?.matches('[role="tab"]');
    const fromNavigation = source?.hasAttribute('data-profile-trigger');
    const switchingSection = source?.closest('.account-sections');
    if (!switchingTab && !switchingSection) title.focus({ preventScroll: true });
    requestAnimationFrame(() => {
      if (signal.aborted || state.page !== page) return;
      // Touch browsers may leave focus on the previous control. Use the actual
      // trigger to keep the tab strip still and reveal the new section heading.
      const compact = window.matchMedia('(max-width: 899px)').matches;
      const heading = Math.max(0, title.getBoundingClientRect().top + window.scrollY - 20);
      let top = 0;
      if (within && !fromNavigation) {
        if (switchingTab) top = previousY;
        else if (!source && positions.has(page)) top = positions.get(page);
        else if (compact) top = heading;
      }
      window.scrollTo(0, top);
    });
  }
  return { show, reset() { positions.clear(); explain(false); } };
}
