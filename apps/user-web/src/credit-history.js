import { attrMessage, dateHtml, displayValue, h, numberHtml } from './i18n.js';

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
  if (!Number.isSafeInteger(item.image_count) || item.image_count < 1 || !['2K', '4K'].includes(item.resolution)) return '—';
  const ratio = item.aspect_ratio;
  return typeof ratio === 'string' && (ratio === '智能' || /^[1-9]\d{0,2}:[1-9]\d{0,2}$/.test(ratio))
    ? displayValue(ratio) + ' · ' + item.resolution : item.resolution;
}

const headings = ['common.time', 'common.type', 'credits.unit', 'billing.images', 'billing.size'];
const types = {
  recharge: 'billing.recharge', adjustment: 'billing.adjustment', reserve: 'billing.reserve',
  charge: 'billing.charge', release: 'billing.release', refund: 'billing.refund',
  refund_hold: 'billing.refundHold', refund_release: 'billing.refundRelease', payment_refund: 'billing.paymentRefund'
};

export function creditHistoryNotice(key) {
  return `<tr><td class="credit-history-empty" colspan="${headings.length}">${h(key)}</td></tr>`;
}

// Both billing views render the same five fields. Prompts and notes never enter the markup.
export function creditHistoryRows(items, emptyKey = 'billing.noMatchingRecords') {
  if (!items.length) return creditHistoryNotice(emptyKey);
  return items.map(item => {
    const type = typeof item.type === 'string' && Object.hasOwn(types, item.type) ? types[item.type] : 'billing.other';
    const sign = ['charge', 'reserve', 'refund_hold'].includes(item.type) ? '−'
      : ['recharge', 'release', 'refund_release'].includes(item.type) ? '+' : '';
    const points = item.points;
    const count = item.image_count;
    const hasImages = Number.isSafeInteger(count) && count > 0;
    const size = item.aspect_ratio === '智能' && hasImages && ['2K', '4K'].includes(item.resolution)
      ? `${h('generation.auto')} · ${item.resolution}` : creditHistorySize(item);
    return `<tr class="credit-history-row${hasImages ? ' has-images' : ''}" role="row">
      <td role="cell">${dateHtml(item.created_at)}</td>
      <td role="cell">${h(type)}</td>
      <td role="cell">${Number.isSafeInteger(points) && points > 0 ? sign + numberHtml(points) : '—'}<span class="credit-unit" aria-hidden="true">${h('billing.creditUnit')}</span></td>
      <td role="cell">${hasImages ? h('generation.imagesCount', { p0: count }) : '—'}</td>
      <td role="cell">${size}</td>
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
