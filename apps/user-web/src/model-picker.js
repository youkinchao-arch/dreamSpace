import { t, getLocale, errorText } from './i18n.js';

export function modelName(model) {
  return model && (getLocale() === 'en' ? model.englishName || model.name : model.name);
}

function node(tag, done) {
  const el = document.createElement(tag);
  if (done) done(el);
  return el;
}

// A non-modal dropdown anchored to the same control as the other parameters.
export function mountModelPicker({ list, lookup, choose, signal }) {
  const panel = node('div', el => {
    el.className = 'parameter-menu model-picker';
    el.id = 'generationModelChoices';
    el.hidden = true;
    el.tabIndex = -1;
  });
  const search = node('input', el => { el.type = 'search'; el.maxLength = 100; });
  const note = node('p', el => { el.className = 'model-picker-note'; el.setAttribute('role', 'status'); });
  const results = node('div', el => { el.className = 'model-picker-results'; el.setAttribute('role', 'menu'); });
  const seen = new Set();
  let hasNext = false, focusNext = false;
  const more = node('button', el => { el.type = 'button'; el.className = 'model-picker-more'; });
  panel.append(search, note, results, more);
  document.body.append(panel);
  let video = false, current = null, trigger, epoch = 0, timer, displayed = 0, loading = false, revision;
  function close(restore = false) {
    if (panel.hidden) return;
    epoch++;
    clearTimeout(timer);
    panel.hidden = true;
    trigger.setAttribute('aria-expanded', 'false');
    if (restore) trigger.focus({preventScroll: true});
  }

  function position() {
    if (panel.hidden) return;
    if (!trigger.isConnected || trigger.disabled || !trigger.getClientRects().length) return close();
    const anchor = trigger.getBoundingClientRect();
    const viewport = window.visualViewport;
    const top = (viewport?.offsetTop || 0) + 8;
    const bottom = top + (viewport?.height || innerHeight) - 16;
    const above = anchor.top - 8 - top;
    const below = bottom - anchor.bottom - 8;
    const up = above >= below;
    panel.style.maxHeight = Math.min(408, bottom - top, Math.max(170, above, below)) + 'px';
    const box = panel.getBoundingClientRect();
    panel.style.left = Math.max(8, Math.min(anchor.left, innerWidth - box.width - 8)) + 'px';
    panel.style.top = Math.max(top, Math.min(up ? anchor.top - box.height - 8 : anchor.bottom + 8, bottom - box.height)) + 'px';
  }
  const observer = new ResizeObserver(position);
  observer.observe(panel);
  const outside = event => {
    if (!panel.hidden && !panel.contains(event.target) && !trigger.contains(event.target)) close();
  };
  document.addEventListener('pointerdown', outside, {capture: true, signal});
  document.addEventListener('focusin', outside, {signal});
  window.addEventListener('resize', position, {signal});
  window.addEventListener('scroll', position, {capture: true, signal});
  window.visualViewport?.addEventListener('resize', position, {signal});
  window.visualViewport?.addEventListener('scroll', position, {signal});

  function row(model) {
    const selected = model.id === current?.id;
    const item = node('button', el => {
      el.type = 'button'; el.className = 'model-picker-option';
      el.setAttribute('role', 'menuitemradio');
      el.setAttribute('aria-checked', String(selected));
    });
    const title = node('strong', el => el.textContent = modelName(model));
    const badges = node('span', el => {
      el.className = 'model-picker-badges';
      if (model.defaultModel) el.append(node('small', chip => chip.textContent = t('generation.defaultModel')));
      if (selected) el.append(node('small', chip => chip.textContent = t('generation.currentModel')));
    });
    const top = node('div', el => el.append(title, badges));
    const details = node('div', el => {
      el.className = 'model-picker-details';
      el.textContent = [model.modes.map(mode => t((video?'video.mode.':'generation.imageMode.') + mode)).join(' / '),
        model.maxReferences ? t('generation.modelReferenceCount', {p0: model.maxReferences}) : null,
        t(video?'video.from':'generation.unitFrom', {p0: model.startingPoints})].filter(Boolean).join(' · ');
    });
    item.append(top, details);
    const description = getLocale() === 'en' ? model.englishDescription || model.description : model.description;
    if (description) item.append(node('span', el => { el.className = 'model-picker-description'; el.textContent = description; }));
    item.onclick = () => { close(true); if (!selected || current.version !== model.version) queueMicrotask(() => choose(model)); };
    return item;
  }

  function loadNearBottom() {
    if (!panel.hidden && !loading && hasNext && results.clientHeight &&
        results.scrollHeight - results.scrollTop - results.clientHeight < 72) void load(true);
  }
  results.addEventListener('scroll', loadNearBottom, {passive:true, signal});
  const viewportObserver = new ResizeObserver(loadNearBottom);
  viewportObserver.observe(results);

  async function load(append = false) {
    const ticket = ++epoch;
    loading = true;
    more.hidden = true;
    note.textContent = t('common.loading');
    if (!append) {
      seen.clear();
      hasNext = focusNext = false;
      if (results.contains(document.activeElement) || document.activeElement===more) search.focus({preventScroll:true});
      results.replaceChildren();
      results.scrollTop = displayed = 0;
    }
    results.setAttribute('aria-busy','true');
    try {
      const query = search.value.trim();
      const result = await list(query, displayed);
      if (panel.hidden || epoch !== ticket) return;
      if (append && result.revision !== revision) return void load();
      revision = result.revision;
      if (!append && current && !query) {
        let selected = result.items.find(item => item.id === current.id);
        if (!selected && result.total > result.items.length) {
          try { selected = (await lookup(current.id)).model; }
          catch (error) { if (error.code !== 'MODEL_UNAVAILABLE') throw error; }
          if (panel.hidden || epoch !== ticket) return;
        }
        if (selected) { seen.add(selected.id); results.append(row(selected)); }
      }
      const previous = results.lastElementChild;
      for (const model of result.items) {
        if (seen.has(model.id)) continue;
        seen.add(model.id);
        results.append(row(model));
      }
      displayed += result.items.length;
      note.textContent = results.childElementCount ? '' : t('generation.noModelMatches');
      hasNext = result.items.length > 0 && displayed < result.total;
      if (focusNext && previous && document.activeElement===previous) previous.nextElementSibling?.focus();
      focusNext = false;
      requestAnimationFrame(loadNearBottom);
    } catch (error) {
      if (panel.hidden || epoch !== ticket) return;
      note.textContent = errorText(error, 'errors.parametersLoad');
      hasNext = focusNext = false;
      more.hidden = false;
      more.textContent = t('common.retry');
      more.onclick = () => {
        if (loading) return;
        (results.lastElementChild || search).focus({preventScroll:true});
        void load(append);
      };
    } finally { if (epoch === ticket) { loading = false; results.setAttribute('aria-busy','false'); } }
  }

  search.oninput = () => {
    ++epoch;
    hasNext = focusNext = false;
    clearTimeout(timer);
    results.replaceChildren();
    more.hidden = true;
    note.textContent = t('common.loading');
    timer = setTimeout(() => void load(), 200);
  };
  panel.addEventListener('keydown', event => {
    if (event.isComposing) return;
    if (event.key === 'Escape') {
      event.preventDefault();
      event.stopPropagation();
      return close(true);
    }
    const buttons = [...results.querySelectorAll('button')];
    if (event.key === 'Enter' && event.target === search && buttons.length) {
      event.preventDefault();
      return buttons[0].click();
    }
    if (!buttons.length || !['ArrowDown', 'ArrowUp'].includes(event.key)) return;
    const index = buttons.indexOf(event.target);
    if (![panel,search,more].includes(event.target) && index < 0) return;
    event.preventDefault();
    if (event.key==='ArrowDown' && index===buttons.length-1 && hasNext) {
      focusNext=true;
      if(!loading) void load(true);
      return;
    }
    buttons[(index < 0 ? (event.key === 'ArrowDown' ? 0 : buttons.length - 1)
      : (index + (event.key === 'ArrowDown' ? 1 : -1) + buttons.length) % buttons.length)].focus();
  });
  signal.addEventListener('abort', () => { close(); observer.disconnect(); viewportObserver.disconnect(); panel.remove(); }, {once: true});
  function open(model, button, clip = false) {
    if (!panel.hidden) return close(true);
    video = clip;
    trigger = button;
    current = model;
    trigger.setAttribute('aria-expanded', 'true');
    results.setAttribute('aria-label', t(video ? 'video.choose' : 'generation.chooseImageModel'));
    search.placeholder = t('generation.searchModels');
    search.setAttribute('aria-label', search.placeholder);
    search.value = '';
    panel.hidden = false;
    void load();
    position();
    // Keep the mobile keyboard closed until the user taps Search.
    panel.focus({preventScroll: true});
  }
  return { open, close };
}
