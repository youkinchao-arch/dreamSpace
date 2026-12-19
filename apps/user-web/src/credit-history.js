import { displayValue } from './i18n.js';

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
  if (!item.image_count || !['2K', '4K'].includes(item.resolution)) return '—';
  const ratio = item.aspect_ratio;
  return (ratio === '智能' || /^[1-9]\d{0,2}:[1-9]\d{0,2}$/.test(ratio))
    ? displayValue(ratio) + ' · ' + item.resolution : item.resolution;
}
