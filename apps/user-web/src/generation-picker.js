import { t, displayValue } from './i18n.js';

// This selector is UI-only. Video is not a draft setting or an API capability.
const generationType = { key: 'type', label: 'generation.type', columns: 1 };
const fields = [
  { key: 'ratio', label: 'generation.aspectRatio', columns: 3, format: displayValue },
  { key: 'resolution', label: 'generation.resolution', columns: 2 },
  { key: 'count', label: 'generation.imageCount', columns: 4, format: n => t('generation.imagesCount', { p0: n }) },
  { key: 'quality', label: 'generation.quality', columns: 2, format: value => t('generation.qualityOption.' + value) },
  { key: 'outputFormat', label: 'generation.outputFormat', columns: 3, format: value => value.toUpperCase() },
];

function icon(name) {
  const paths = {
    image: '<rect x="3" y="3" width="18" height="18" rx="3"/><circle cx="8.5" cy="8.5" r="1.5"/><path d="m5 21 10-10 6 6"/>',
    video: '<rect x="2" y="5" width="14" height="14" rx="3"/><path d="m16 10 6-4v12l-6-4"/>',
    check: '<path d="m5 12 4 4L19 6"/>',
  };
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('aria-hidden', 'true');
  svg.innerHTML = paths[name];
  return svg;
}

// One small menu at a time. Mount outside the composer so it can flip at the viewport edge.
export function mountGenerationPicker(bar, select, signal) {
  const panel = document.createElement('div');
  panel.className = 'parameter-menu hidden';
  panel.id = 'generationChoices';
  panel.setAttribute('role', 'menu');
  document.body.append(panel);
  let active = null;
  let choices;
  let settings;
  const buttons = new Map();

  function close(restoreFocus = false) {
    if (!active) return;
    const button = buttons.get(active.key);
    active = null;
    button.setAttribute('aria-expanded', 'false');
    panel.classList.add('hidden');
    if (restoreFocus) button.focus({ preventScroll: true });
  }

  function position() {
    if (!active) return;
    const anchor = buttons.get(active.key).getBoundingClientRect();
    const { width, height } = panel.getBoundingClientRect();
    const left = active === generationType ? anchor.left : anchor.left + (anchor.width - width) / 2;
    const roomBelow = window.innerHeight - anchor.bottom;
    const above = anchor.top >= height + 16 && (active === generationType || window.innerWidth < 768 || roomBelow < height + 16);
    const top = above ? anchor.top - height - 8 : anchor.bottom + 8;
    panel.style.left = Math.max(8, Math.min(left, window.innerWidth - width - 8)) + 'px';
    panel.style.top = Math.max(8, Math.min(top, window.innerHeight - height - 8)) + 'px';
  }

  function open(field) {
    if (active === field) return close(true);
    close();
    active = field;
    const { key, label, format = String, columns } = field;
    const isType = field === generationType;
    buttons.get(key).setAttribute('aria-expanded', 'true');
    panel.setAttribute('aria-label', t(label));
    panel.classList.toggle('generation-type-menu', isType);
    panel.classList.toggle('ratio-menu', key === 'ratio');
    panel.replaceChildren();
    if (!isType) {
      const heading = document.createElement('div');
      heading.className = 'parameter-menu-title';
      heading.textContent = t(label);
      panel.append(heading);
    }
    const grid = document.createElement('div');
    grid.className = 'parameter-choices';
    grid.style.setProperty('--columns', columns);
    const values = isType ? ['image', 'video'] : choices[key];
    // Keep Auto above complete rows of fixed ratios when available.
    const autoRow = key === 'ratio' && values[0] === '智能' && (values.length - 1) % columns === 0;
    if (autoRow) grid.classList.add('auto-row');
    for (const value of values) {
      const option = document.createElement('button');
      option.type = 'button';
      option.tabIndex = -1;
      option.setAttribute('role', 'menuitemradio');
      option.setAttribute('aria-checked', String(value === (isType ? 'image' : settings[key])));
      if (isType) {
        option.disabled = value === 'video';
        option.append(icon(value), option.disabled ? t('generation.videoGeneration') : t('generation.imageGeneration'));
        const status = document.createElement('small');
        if (option.disabled) status.textContent = t('generation.comingSoon');
        else status.append(icon('check'));
        option.append(status);
      } else {
        option.textContent = format(value);
      }
      option.onclick = () => {
        close(true);
        if (!isType) select(key, value);
      };
      grid.append(option);
    }
    panel.append(grid);
    if (key === 'resolution' && settings.ratio === '智能') {
      const note = document.createElement('p');
      note.textContent = t('generation.autoSize');
      panel.append(note);
    }
    panel.classList.remove('hidden');
    position();
    (grid.querySelector('[aria-checked="true"]') || grid.firstElementChild)?.focus({ preventScroll: key !== 'ratio' });
  }

  for (const field of [generationType, ...fields]) {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'parameter-trigger';
    if (field === generationType) {
      button.classList.add('generation-type');
      button.append(icon('image'));
    } else {
      button.dataset.parameter = field.key;
      button.append(document.createElement('span'));
    }
    button.setAttribute('aria-haspopup', 'menu');
    button.setAttribute('aria-controls', panel.id);
    button.setAttribute('aria-expanded', 'false');
    button.append(document.createElement('strong'));
    button.addEventListener('click', () => open(field), { signal });
    button.addEventListener('keydown', event => {
      if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp') return;
      event.preventDefault();
      open(field);
    }, { signal });
    bar.append(button);
    buttons.set(field.key, button);
  }

  panel.addEventListener('keydown', event => {
    if (event.key === 'Tab') return close(true);
    if (event.key === 'Escape') {
      event.preventDefault();
      event.stopPropagation();
      return close(true);
    }
    const options = [...panel.querySelectorAll('button:not(:disabled)')];
    const i = options.indexOf(event.target);
    let next = { ArrowLeft: i - 1, ArrowRight: i + 1, ArrowUp: i - active.columns,
      ArrowDown: i + active.columns, Home: 0, End: options.length - 1 }[event.key];
    if (next === undefined) return;
    event.preventDefault();
    if (panel.querySelector('.auto-row')) {
      if (event.key === 'ArrowUp' && i <= active.columns) next = i === 0 ? options.length - 1 : 0;
      if (event.key === 'ArrowDown' && (i === 0 || next >= options.length)) next = i === 0 ? 1 : 0;
    }
    options[(next + options.length) % options.length]?.focus({ preventScroll: active.key !== 'ratio' });
  }, { signal });
  const outside = event => {
    if (active && !panel.contains(event.target) && !buttons.get(active.key).contains(event.target)) close();
  };
  document.addEventListener('pointerdown', outside, { signal });
  document.addEventListener('focusin', outside, { signal });
  window.addEventListener('resize', position, { signal });
  window.addEventListener('scroll', position, { signal, passive: true });
  const observer = new ResizeObserver(position);
  observer.observe(bar.closest('.composer'));
  signal.addEventListener('abort', () => {
    observer.disconnect();
    panel.remove();
    for (const button of buttons.values()) button.remove();
  }, { once: true });

  function update(draft, options, disabled) {
    const optionsChanged = active && active !== generationType
      && JSON.stringify(choices[active.key]) !== JSON.stringify(options[active.key]);
    if (disabled || optionsChanged) close();
    settings = draft;
    choices = options;
    const typeButton = buttons.get(generationType.key);
    typeButton.lastElementChild.textContent = t('generation.imageType');
    typeButton.title = t('generation.type') + ' · ' + t('generation.imageGeneration');
    typeButton.setAttribute('aria-label', typeButton.title);
    typeButton.disabled = disabled;
    for (const { key, label, format = String } of fields) {
      const button = buttons.get(key);
      const value = format(draft[key]);
      button.firstElementChild.textContent = t('generation.short.' + key);
      button.lastElementChild.textContent = value;
      button.title = t(label) + ' · ' + value;
      button.setAttribute('aria-label', button.title);
      button.disabled = disabled;
    }
  }
  return { update, close };
}
