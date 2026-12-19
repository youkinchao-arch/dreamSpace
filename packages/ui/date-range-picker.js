const labels = {
  zh: { start: '开始日期', end: '结束日期', date: '选择日期', today: '今天', yesterday: '昨天', '3d': '近 3 天', '7d': '7 天', week: '本周', '30d': '30 天', month: '本月', all: '全部时间', apply: '确认执行', invalid: '结束日期不能早于开始日期。', required: '请选择日期。', requiredRange: '请同时选择开始和结束日期。', calendar: '选择日期范围', invalidValue: '请输入有效日期（不早于 1900-01-01）。' },
  en: { start: 'Start date', end: 'End date', date: 'Select date', today: 'Today', yesterday: 'Yesterday', '3d': 'Last 3 days', '7d': '7 days', week: 'This week', '30d': '30 days', month: 'This month', all: 'All time', apply: 'Apply', invalid: 'End date must be on or after start date.', required: 'Select a date.', requiredRange: 'Choose both a start and end date.', calendar: 'Choose date range', invalidValue: 'Enter a valid date on or after 1900-01-01.' }
};
const presetKeys = ['today', 'yesterday', '3d', '7d', 'week', '30d', 'month', 'all'];

function localDate(date) {
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
}
export function dateRangeForPreset(key, mode = 'date-range', referenceDate = new Date()) {
  const today = new Date(referenceDate.getFullYear(), referenceDate.getMonth(), referenceDate.getDate());
  const end = new Date(today.getFullYear(), today.getMonth(), today.getDate());
  const start = new Date(end);
  if (key === 'all') return { from: '', to: '' };
  if (key === 'yesterday') { start.setDate(start.getDate() - 1); end.setDate(end.getDate() - 1); }
  if (key === '3d') start.setDate(start.getDate() - 2);
  if (key === '7d') start.setDate(start.getDate() - 6);
  if (key === '30d') start.setDate(start.getDate() - 29);
  if (key === 'week') start.setDate(start.getDate() - ((start.getDay() + 6) % 7));
  if (key === 'month') start.setDate(1);
  const from = localDate(start), to = localDate(end);
  if (mode === 'datetime-range') return { from: `${from}T00:00:00`, to: `${to}T23:59:59` };
  return { from, to };
}
function displayValue(value, mode) {
  if (!value) return '';
  return mode === 'datetime-range' ? value.replace('T', ' ') : value;
}

export function mountDateRangePicker(host, options = {}) {
  const mode = options.mode || 'date-range';
  let locale = options.locale === 'en' ? 'en' : 'zh';
  let words = labels[locale];
  const presets = (options.presets || ['today', '7d', 'week', '30d', 'month']).filter(key => presetKeys.includes(key));
  const defaultToday = Boolean(options.defaultToday);
  const initialToday = localDate(new Date());
  let value = { from: options.from || (defaultToday ? initialToday : ''), to: options.to || (defaultToday ? initialToday : '') };
  let draft = { ...value };
  let activePreset = '';
  let appliedPreset = '';
  let destroyed = false;
  let focusFrame;
  let disabled = Boolean(options.disabled);
  const requireCompleteRange = Boolean(options.requireCompleteRange);
  const applyPresetImmediately = Boolean(options.applyPresetImmediately);
  const root = host.shadowRoot || host.attachShadow({ mode: 'open' });
  host.classList.add('date-range-picker-host');
  const single = mode === 'single-date';
  const datetime = mode === 'datetime-range';
  const inputType = datetime ? 'datetime-local' : 'date';
  const minDate = datetime ? '1900-01-01T00:00:00' : '1900-01-01';
  const calendarIcon = '<svg class="icon" width="18" height="18" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><rect x="3.5" y="5" width="17" height="16" rx="2"/><path d="M16 3v4M8 3v4M4 10h16"/></svg>';
  root.innerHTML = `
    <style>
      :host{display:block;min-width:0;color:#202938;font:inherit;--picker-accent:var(--date-picker-accent,#1677e8);--picker-border:var(--date-picker-border,#d7d9dd);--picker-muted:var(--date-picker-muted,#6f7d91);--picker-surface:var(--date-picker-surface,#fff);--picker-text:var(--date-picker-text,#202938)}
      *{box-sizing:border-box}.wrap{position:relative;min-width:0}.trigger{width:100%;min-width:0;height:38px;padding:0 10px;display:flex;align-items:center;gap:8px;border:1px solid var(--picker-border);border-radius:8px;background:var(--picker-surface);color:var(--picker-text);font:inherit;text-align:left;cursor:pointer;box-shadow:0 1px 2px rgb(16 24 40 / 5%)}
      .trigger:hover{border-color:#aeb8c6}.trigger[aria-expanded="true"]{background:color-mix(in srgb,var(--picker-accent) 8%,var(--picker-surface));border-color:var(--picker-accent)}.trigger:focus-visible,.input:focus-visible,.preset:focus-visible,.apply:focus-visible{outline:2px solid var(--picker-accent);outline:3px solid color-mix(in srgb,var(--picker-accent) 24%,transparent);outline-offset:1px;border-color:var(--picker-accent)}.icon{display:block;width:18px;height:18px;min-width:18px;max-width:18px;flex:0 0 18px;fill:none;stroke:var(--picker-muted);stroke-width:1.8;stroke-linecap:round;stroke-linejoin:round}.summary{min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-variant-numeric:tabular-nums}.summary.empty{color:var(--picker-muted)}
      .popover{position:fixed;z-index:1000;top:0;left:0;width:calc(100vw - 24px);max-width:520px;max-height:calc(100vh - 24px);max-height:min(70vh,520px,calc(100dvh - 24px));overflow-y:auto;overscroll-behavior:contain;padding:11px;background:var(--picker-surface);border:1px solid var(--picker-border);border:1px solid color-mix(in srgb,var(--picker-border) 75%,transparent);border-radius:12px;box-shadow:0 18px 45px rgb(20 31 48 / 18%)}.popover[hidden]{display:none}.fields{display:grid;grid-template-columns:minmax(0,1fr) auto minmax(0,1fr);align-items:end;gap:8px}.fields.single{grid-template-columns:minmax(0,1fr)}.field{display:grid;min-width:0;gap:4px;color:var(--picker-muted);font-size:12px}.input{width:100%;min-width:0;height:36px;padding:0 8px;border:1px solid var(--picker-border);border-radius:6px;background:var(--picker-surface);color:var(--picker-text);font:inherit;font-variant-numeric:tabular-nums;color-scheme:inherit}.separator{padding:0 0 12px;color:var(--picker-muted)}.presets{display:grid;grid-template-columns:repeat(auto-fit,minmax(76px,1fr));gap:6px;margin-top:9px}.preset{min-height:32px;padding:0 7px;border:1px solid var(--picker-border);border-radius:6px;background:var(--picker-surface);color:var(--picker-text);font:inherit;cursor:pointer}.preset:hover{border-color:var(--picker-accent);color:var(--picker-accent)}.preset[aria-pressed="true"]{border-color:var(--picker-accent);background:color-mix(in srgb,var(--picker-accent) 9%,var(--picker-surface));color:var(--picker-accent)}.error{min-height:16px;margin:6px 0 0;color:var(--date-picker-error,#b42318);font-size:12px}.error:empty{display:none}.footer{display:flex;justify-content:flex-end;margin-top:6px}.apply{min-height:36px;padding:0 14px;border:1px solid var(--picker-accent);border-radius:7px;background:var(--picker-accent);color:#fff;font:inherit;font-weight:600;cursor:pointer}.apply:hover{filter:brightness(.94)}:host([disabled]) .trigger{opacity:.55;cursor:not-allowed}
      @media(max-width:560px){.popover{position:fixed;top:auto;left:12px;right:12px;bottom:12px;width:auto;padding:14px;box-shadow:0 8px 40px rgb(20 31 48 / 25%)}.fields:not(.single){grid-template-columns:minmax(0,1fr)}.separator{display:none}.presets{grid-template-columns:repeat(3,minmax(0,1fr))}}
    </style>
    <div class="wrap">
      <button class="trigger" type="button" aria-haspopup="dialog" aria-controls="date-range-picker-panel" aria-expanded="false">${calendarIcon}<span class="summary"></span></button>
      <section id="date-range-picker-panel" class="popover" role="dialog" aria-label="${words.calendar}" hidden>
        <div class="fields ${single ? 'single' : ''}">
          <label class="field"><span>${single ? words.date : words.start}</span><input class="input" data-edge="from" type="${inputType}" min="${minDate}" step="${datetime ? '1' : 'any'}"></label>
          ${single ? '' : `<span class="separator" aria-hidden="true">~</span><label class="field"><span>${words.end}</span><input class="input" data-edge="to" type="${inputType}" min="${minDate}" step="${datetime ? '1' : 'any'}"></label>`}
        </div>
        <div class="presets" role="group" aria-label="${locale === 'en' ? 'Quick ranges' : '快捷范围'}"></div>
        <p class="error" role="alert" aria-live="polite"></p>
        <div class="footer"><button class="apply" type="button">${words.apply}</button></div>
      </section>
    </div>`;
  const trigger = root.querySelector('.trigger');
  const summary = root.querySelector('.summary');
  const popover = root.querySelector('.popover');
  const fromInput = root.querySelector('[data-edge="from"]');
  const toInput = root.querySelector('[data-edge="to"]');
  const error = root.querySelector('.error');
  const presetBox = root.querySelector('.presets');
  const inputs = [fromInput, toInput].filter(Boolean);

  function updateSummary() {
    const from = displayValue(value.from, mode);
    const to = displayValue(value.to, mode);
    summary.textContent = single ? (from || (locale === 'en' ? 'Choose date' : '选择日期')) : from && to ? `${from} ~ ${to}` : from || to || words.all;
    summary.classList.toggle('empty', !value.from && !value.to);
    trigger.title = summary.textContent;
  }
  function setOpen(open) {
    if (destroyed || (open && disabled)) return;
    cancelAnimationFrame(focusFrame);
    popover.hidden = !open;
    host.toggleAttribute('data-date-picker-open', open);
    trigger.setAttribute('aria-expanded', String(open));
    if (open) {
      draft = { ...value };
      activePreset = appliedPreset;
      renderPresets();
      fromInput.value = draft.from;
      if (toInput) toInput.value = draft.to;
      error.textContent = '';
      positionPopover();
      focusFrame = requestAnimationFrame(() => { if (!destroyed && !disabled && !popover.hidden) fromInput.focus(); });
    } else trigger.focus();
  }
  function positionPopover() {
    if (destroyed || popover.hidden) return;
    // Remove desktop coordinates before CSS switches to the bottom sheet.
    if (window.matchMedia('(max-width: 560px)').matches) {
      popover.style.removeProperty('top');
      popover.style.removeProperty('left');
      return;
    }
    const rect = trigger.getBoundingClientRect();
    const width = Math.min(560, window.innerWidth - 24);
    const left = Math.max(12, Math.min(rect.left, window.innerWidth - width - 12));
    const height = popover.getBoundingClientRect().height;
    const below = rect.bottom + 8;
    const preferredTop = below + height <= window.innerHeight - 12 ? below : rect.top - height - 8;
    const top = Math.max(12, Math.min(preferredTop, window.innerHeight - height - 12));
    popover.style.left = `${left}px`;
    popover.style.top = `${top}px`;
  }
  function renderPresets() {
    presetBox.innerHTML = '';
    for (const key of presets) {
      const button = document.createElement('button');
      button.type = 'button'; button.className = 'preset'; button.textContent = words[key];
      button.setAttribute('aria-pressed', String(activePreset === key));
      button.addEventListener('click', () => {
        const range = dateRangeForPreset(key, mode);
        draft = single ? { from: range.from || localDate(new Date()), to: range.to || localDate(new Date()) } : range;
        fromInput.value = draft.from;
        if (toInput) toInput.value = draft.to;
        activePreset = key;
        presetBox.querySelectorAll('.preset').forEach(item => item.setAttribute('aria-pressed', String(item === button)));
        error.textContent = '';
        if (applyPresetImmediately) {
          value = { ...draft };
          appliedPreset = activePreset;
          updateSummary();
          setOpen(false);
          host.dispatchEvent(new CustomEvent('range-apply', { bubbles: true, composed: true, detail: { ...value, mode, preset: activePreset } }));
          options.onApply?.({ ...value, mode, preset: activePreset });
        }
      });
      presetBox.append(button);
    }
  }
  trigger.addEventListener('click', () => {
    setOpen(popover.hidden);
  });
  for (const input of inputs) input.addEventListener('input', () => { draft[input.dataset.edge] = input.value; activePreset = ''; renderPresets(); error.textContent = ''; });
  root.querySelector('.apply').addEventListener('click', () => {
    if (disabled || destroyed || popover.hidden) return;
    if (inputs.some(input => !input.validity.valid)) { error.textContent = words.invalidValue; positionPopover(); return; }
    // Native datetime inputs omit zero seconds in some browsers.
    const inputValue = input => datetime && input.value.length === 16 ? `${input.value}:00` : input.value;
    const from = inputValue(fromInput), to = single ? from : inputValue(toInput);
    if (single && !from) { error.textContent = words.required; positionPopover(); return; }
    if (requireCompleteRange && !single && ((!from && to) || (from && !to))) { error.textContent = words.requiredRange; positionPopover(); return; }
    if (from && to && from > to) { error.textContent = words.invalid; positionPopover(); return; }
    value = { from, to };
    appliedPreset = activePreset;
    if (single) value.to = from;
    updateSummary();
    setOpen(false);
    host.dispatchEvent(new CustomEvent('range-apply', { bubbles: true, composed: true, detail: { ...value, mode, preset: activePreset } }));
    options.onApply?.({ ...value, mode, preset: activePreset });
  });
  const onKeydown = event => {
    if (event.key === 'Escape' && !popover.hidden) { event.preventDefault(); event.stopPropagation(); setOpen(false); }
  };
  root.addEventListener('keydown', onKeydown);
  const onOutside = event => { if (!host.contains(event.target) && !event.composedPath().includes(host) && !popover.hidden) { cancelAnimationFrame(focusFrame); popover.hidden = true; host.removeAttribute('data-date-picker-open'); trigger.setAttribute('aria-expanded', 'false'); } };
  document.addEventListener('pointerdown', onOutside);
  window.addEventListener('resize', positionPopover);
  window.addEventListener('scroll', positionPopover, true);
  function setDisabled(next) {
    disabled = Boolean(next); host.toggleAttribute('disabled', disabled); trigger.disabled = disabled;
    if (disabled) { cancelAnimationFrame(focusFrame); popover.hidden = true; host.removeAttribute('data-date-picker-open'); trigger.setAttribute('aria-expanded', 'false'); }
  }
  setDisabled(disabled);
  renderPresets(); updateSummary();

  return {
    setRange(next) {
      value = { from: next.from || '', to: next.to || '' };
      draft = { ...value }; activePreset = appliedPreset = next.preset || '';
      if (!popover.hidden) { fromInput.value = value.from; if (toInput) toInput.value = value.to; }
      updateSummary(); renderPresets();
    },
    setLocale(next) {
      locale = next === 'en' ? 'en' : 'zh'; words = labels[locale];
      root.querySelector('.popover').setAttribute('aria-label', words.calendar);
      root.querySelector('.apply').textContent = words.apply;
      root.querySelectorAll('.field span').forEach((label, index) => { label.textContent = single ? words.date : index === 0 ? words.start : words.end; });
      root.querySelector('.presets').setAttribute('aria-label', locale === 'en' ? 'Quick ranges' : '快捷范围');
      renderPresets(); updateSummary();
    },
    setDisabled,
    destroy() {
      if (destroyed) return;
      destroyed = true; cancelAnimationFrame(focusFrame);
      document.removeEventListener('pointerdown', onOutside); window.removeEventListener('resize', positionPopover); window.removeEventListener('scroll', positionPopover, true);
      root.removeEventListener('keydown', onKeydown); root.replaceChildren();
      host.removeAttribute('disabled'); host.removeAttribute('data-date-picker-open'); host.classList.remove('date-range-picker-host');
    }
  };
}
