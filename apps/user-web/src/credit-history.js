import { dateRangeForPreset } from '../../../packages/ui/date-range-picker.js';
import { t, bindText, getLocale, onLocaleChange, attrMessage, dateHtml, displayValue, escape, h, numberHtml } from './i18n.js';

export function creditHistoryDateRange(period, fromValue = '', toValue = '', now = new Date()) {
  if (period === 'all') return { from: null, to: null };
  const start = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  const end = new Date(start);
  if (period === 'today') end.setDate(end.getDate() + 1);
  else if (period === '7d') { start.setDate(start.getDate() - 6); end.setDate(end.getDate() + 1); }
  else if (period === '30d') { start.setDate(start.getDate() - 29); end.setDate(end.getDate() + 1); }
  else if (period === 'custom') {
    if (!/^\d{4}-\d{2}-\d{2}$/.test(fromValue) || !/^\d{4}-\d{2}-\d{2}$/.test(toValue) || fromValue > toValue) return null;
    const customStart = new Date(`${fromValue}T00:00:00`), customEnd = new Date(`${toValue}T00:00:00`);
    if (!Number.isFinite(customStart.getTime()) || !Number.isFinite(customEnd.getTime())) return null;
    const validDay = (value, date) => date.getFullYear() === Number(value.slice(0, 4)) && date.getMonth() + 1 === Number(value.slice(5, 7)) && date.getDate() === Number(value.slice(8, 10));
    if (!validDay(fromValue, customStart) || !validDay(toValue, customEnd)) return null;
    customEnd.setDate(customEnd.getDate() + 1);
    return { from: customStart.toISOString(), to: customEnd.toISOString() };
  } else return { from: null, to: null };
  return { from: start.toISOString(), to: end.toISOString() };
}

// A ledger row belongs to a request, not to a single returned file.
export function creditHistorySize(item) {
  if (!Number.isSafeInteger(item.image_count) || item.image_count < 1 || !['1K', '2K', '4K'].includes(item.resolution)) return '—';
  const ratio = item.aspect_ratio;
  return typeof ratio === 'string' && (ratio === '智能' || /^[1-9]\d{0,2}:[1-9]\d{0,2}$/.test(ratio))
    ? displayValue(ratio) + ' · ' + item.resolution : item.resolution;
}

const headings = ['common.time', 'common.type', 'credits.unit', 'billing.images', 'billing.size'];
const types = {
  daily_checkin: 'billing.checkin', invite_reward: 'billing.invitation',
  recharge: 'billing.recharge', adjustment: 'billing.adjustment', reserve: 'billing.reserve',
  charge: 'billing.charge', release: 'billing.release', refund: 'billing.refund',
  refund_hold: 'billing.refundHold', refund_release: 'billing.refundRelease', payment_refund: 'billing.paymentRefund'
};

export function creditHistoryNotice(key) {
  return `<tr><td class="credit-history-empty" colspan="${headings.length}">${h(key)}</td></tr>`;
}

// Both layouts render the same five fields. Prompts and notes never enter the markup.
export function creditHistoryRows(items, emptyKey = 'billing.noMatchingRecords') {
  if (!items.length) return creditHistoryNotice(emptyKey);
  return items.map(item => {
    const type = typeof item.type === 'string' && Object.hasOwn(types, item.type) ? types[item.type] : 'billing.other';
    const sign = ['charge', 'reserve', 'refund_hold'].includes(item.type) ? '−'
      : ['recharge', 'release', 'refund_release', 'daily_checkin', 'invite_reward'].includes(item.type) ? '+' : '';
    const points = item.points;
    const video = item.media_type==='video' && Number.isSafeInteger(item.duration_seconds) && item.duration_seconds>0;
    const count = item.image_count;
    const seconds=item.duration_seconds;
    const clipSettings=video ? [item.aspect_ratio,item.resolution].filter(Boolean).map(escape).join(' · '):'';
    const videoRate=video && ['clip','second'].includes(item.video_unit) && Number.isSafeInteger(item.video_unit_points)
      ? h('video.'+item.video_unit,{p0:item.video_unit_points,p1:seconds}):'';
    const clipSpec=video? `<span class="credit-history-spec">${h('video.type')} · ${clipSettings}
      <span class="credit-history-model">${escape(item.video_model_name || '')} · ${h('video.mode.'+item.video_mode)}</span>
      <span class="credit-history-rate">${videoRate}</span></span>` : '';

    const hasImages = Number.isSafeInteger(count) && count > 0;
    const size = item.aspect_ratio === '智能' && hasImages && ['1K', '2K', '4K'].includes(item.resolution)
      ? `${h('generation.auto')} · ${item.resolution}` : creditHistorySize(item);
    return `<tr class="credit-history-row${hasImages || video ? ' has-images' : ''}" role="row">
      <td role="cell">${dateHtml(item.created_at)}</td>
      <td role="cell">${h(video && item.type==='charge'?'video.charged':type)}</td>
      <td role="cell"${sign === '+' ? ' class="positive"' : ''}>${Number.isSafeInteger(points) && points > 0 ? sign + numberHtml(points) : '—'}<span class="credit-unit" aria-hidden="true">${h('billing.creditUnit')}</span></td>
      <td role="cell">${video ? h('video.quantity',{p0:seconds}) : hasImages ? h('generation.imagesCount', { p0: count }) : '—'}</td>
      <td role="cell">${video ? clipSpec : hasImages ? `<span class="credit-history-spec">${size}
        <span class="credit-history-model">${typeof item.image_model_name === 'string' && item.image_model_name.trim()
          ? escape(item.image_model_name) : h('generation.historicModel')}</span>
        ${Number.isSafeInteger(item.image_unit_points) && item.image_unit_points > 0
          ? `<span class="credit-history-rate">${h('billing.lockedUnitPrice', {p0: item.image_unit_points})}</span>` : ''}</span>` : size}</td>
    </tr>`;
  }).join('');
}

export function creditHistoryTable(rows = '') {
  return `<div class="credit-history-table-wrap" tabindex="0" role="region" ${attrMessage('billing.tableLabel', 'aria-label')}>
    <table class="credit-history-table" role="table">
      <thead role="rowgroup"><tr role="row">${headings.map(key => `<th role="columnheader" scope="col">${h(key)}</th>`).join('')}</tr></thead>
      <tbody role="rowgroup">${rows}</tbody>
    </table>
  </div>`;
}

// Preserve the applied range and cursor stack while moving between account sections.
export function mountCreditHistory({ content, dateHost, state, request, onUnauthorized, mountPicker, signal }) {
  const find = selector => content.querySelector(selector);
  const locale = () => getLocale().startsWith('en') ? 'en' : 'zh';
  let picker, range, todayFilter, version = 0, loading = false;
  let cursors = [null], index = 0, next = null;
  const resetPages = () => { cursors = [null]; index = 0; next = null; };
  const cancel = () => { version++; loading = false; content.setAttribute('aria-busy', 'false'); };
  function invalidate() {
    cancel();
    resetPages();
    if (picker) find('tbody').innerHTML = creditHistoryNotice('billing.loadingRecords');
  }
  function reset() {
    invalidate();
    picker?.destroy();
    picker = null;
    content.replaceChildren();
  }

  function initialize() {
    todayFilter = true;
    range = creditHistoryDateRange('today');
    const today = new Date(range.from);
    const day = [today.getFullYear(), String(today.getMonth() + 1).padStart(2, '0'), String(today.getDate()).padStart(2, '0')].join('-');
    content.innerHTML = `
      <p class="form-error hidden" data-date-error role="alert">${h('errors.invalidDateRange')}</p>
      ${creditHistoryTable()}
      <p class="form-error hidden" data-history-error role="status">
        ${h('errors.recordsLoad')} <button class="action-btn" type="button" data-history-retry>${h('common.retry')}</button>
      </p>
      <div class="credit-history-pagination">
        <button class="action-btn" type="button" data-history-prev disabled>${h('common.previousPage')}</button>
        <span data-history-page aria-live="polite"></span>
        <button class="action-btn" type="button" data-history-next disabled>${h('common.nextPage')}</button>
      </div>
      <p class="credit-history-note">${h('account.settlement')} ${h('billing.note')}</p>`;
    picker = mountPicker(dateHost, {
      mode: 'date-range', locale: locale(), presets: ['today', '7d', '30d', 'all'],
      from: day, to: day, defaultToday: true, requireCompleteRange: true,
      onApply: ({ from, to, preset }) => {
        const applied = creditHistoryDateRange(from || to ? 'custom' : 'all', from, to);
        find('[data-date-error]').classList.toggle('hidden', Boolean(applied));
        if (!applied) return;
        cancel();
        todayFilter = preset === 'today';
        range = applied;
        resetPages();
        find('tbody').innerHTML = creditHistoryNotice('billing.loadingRecords');
        void open();
      }
    });
  }

  async function open() {
    if (!state.loggedIn || loading) return;
    if (!picker) initialize();
    // A check-in refresh after midnight must follow Today without moving explicit dates.
    if (todayFilter && Date.now() >= Date.parse(range.to)) {
      range = creditHistoryDateRange('today');
      picker.setRange({ ...dateRangeForPreset('today'), preset:'today' });
      resetPages();
      find('tbody').innerHTML = creditHistoryNotice('billing.loadingRecords');
    }
    const token = state.authToken, generation = ++version;
    const current = () => generation === version && token === state.authToken && !signal.aborted;
    const body = find('tbody'), counter = find('[data-history-page]');
    const previous = find('[data-history-prev]'), following = find('[data-history-next]');
    const pageNumber = index + 1;
    loading = previous.disabled = following.disabled = true;
    next = null;
    find('[data-history-error]').classList.add('hidden');
    content.setAttribute('aria-busy', 'true');
    if (!body.children?.length) body.innerHTML = creditHistoryNotice('billing.loadingRecords');
    bindText(counter, () => t('billing.pageLoading', { p0: pageNumber }));
    try {
      const query = new URLSearchParams({ limit: '30' });
      if (cursors[index]) query.set('cursor', cursors[index]);
      if (range.from) query.set('from', range.from);
      if (range.to) query.set('to', range.to);
      const response = await request('/api/user/credits/history/page?' + query, {
        cache: 'no-store', headers: { Authorization: 'Bearer ' + token }
      });
      if (!current()) return;
      if (response.status === 401 || response.status === 403) onUnauthorized();
      if (!response.ok) throw new Error();
      const page = await response.json();
      if (!current()) return;
      body.innerHTML = creditHistoryRows(page.items);
      next = page.nextCursor;
      cursors[index + 1] = next;
      bindText(counter, () => t(page.items.length === 1 ? 'billing.oneRecord' : 'billing.pageCount', { p0: pageNumber, p1: page.items.length }));
    } catch {
      if (!current()) return;
      if (!body.querySelector?.('.credit-history-row')) body.innerHTML = creditHistoryNotice('errors.recordsRetry');
      bindText(counter, () => t('billing.pageFailed', { p0: pageNumber }));
      find('[data-history-error]').classList.remove('hidden');
    } finally {
      if (current()) {
        content.setAttribute('aria-busy', 'false');
        loading = false;
        previous.disabled = index === 0;
        following.disabled = !next;
      }
    }
  }
  content.addEventListener('click', event => {
    if (loading) return;
    if (event.target.closest('[data-history-prev]') && index > 0) index--;
    else if (event.target.closest('[data-history-next]') && next) index++;
    else if (!event.target.closest('[data-history-retry]')) return;
    void open();
  }, { signal });
  onLocaleChange(() => picker?.setLocale(locale()), signal);
  signal.addEventListener('abort', reset, { once: true });
  return { open, cancel, invalidate, reset };
}
