import { t, displayValue } from './i18n.js';
import { modelName } from './model-picker.js';

const generationType = { key: 'type', label: 'generation.type', columns: 1 };
const modelField = { key: 'model', label: 'generation.imageModel' };
const fields = [
  { key: 'mode', label: 'video.modeLabel', columns: 2, format: value => t('video.mode.'+value) },
  { key: 'ratio', label: 'generation.aspectRatio', columns: 3, format: displayValue },
  { key: 'resolution', label: 'generation.resolution', columns: 2, format:v=>v==='默认'?t('generation.adaptive'):displayValue(v) },
  { key: 'duration', label:'video.duration',columns:2,format:value=>t('video.seconds',{p0:value}) },
  { key: 'count', label: 'generation.imageCount', columns: 4, format: n => t('generation.imagesCount', { p0: n }) },
  { key: 'quality', label: 'generation.quality', columns: 2, format: value => t('generation.qualityOption.' + value) },
  { key: 'outputFormat', label: 'generation.outputFormat', columns: 3, format: value => value.toUpperCase() },
];
const compactFields = [
  { key: 'output', label: 'generation.outputSettings', includes: ['resolution', 'count'] },
  { key: 'appearance', label: 'generation.appearance', includes: ['quality', 'outputFormat'] },
  { key: 'all', label: 'generation.parameters', includes: fields.map(field => field.key) },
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
export function mountGenerationPicker(bar, select, selectModel, signal) {
  let detail='', retryCatalog=false, videoAllowed=false, disabledHint='', video=false, follow=false;
  const panel = document.createElement('div');
  panel.className = 'parameter-menu hidden';
  panel.id = 'generationChoices';
  panel.setAttribute('role', 'menu');
  document.body.append(panel);
  let active = null;
  let choices;
  let settings;
  const buttons = new Map();
  const summaryLine=document.createElement('span');
  summaryLine.className='composer-summary';
  bar.nextElementSibling?.prepend(summaryLine);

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
    if (window.innerWidth < 768 && !panel.classList.contains('generation-type-menu')) {
      const viewport = window.visualViewport;
      panel.style.maxHeight = Math.max(100, (viewport?.height || window.innerHeight) - 16) + 'px';
      panel.style.left = Math.max(8, (window.innerWidth - width) / 2) + 'px';
      panel.style.top = Math.max((viewport?.offsetTop || 0) + 8,
        (viewport?.offsetTop || 0) + (viewport?.height || window.innerHeight) - height - 8) + 'px';
      return;
    }
    panel.style.maxHeight = '';
    const left = active === generationType ? anchor.left : anchor.left + (anchor.width - width) / 2;
    const roomBelow = window.innerHeight - anchor.bottom;
    const above = anchor.top >= height + 16 && (active === generationType || window.innerWidth < 768 || roomBelow < height + 16);
    const top = above ? anchor.top - height - 8 : anchor.bottom + 8;
    panel.style.left = Math.max(8, Math.min(left, window.innerWidth - width - 8)) + 'px';
    panel.style.top = Math.max(8, Math.min(top, window.innerHeight - height - 8)) + 'px';
  }

  const selectable = (key, values, draft) => values.length > 1 || values.length === 1 && draft[key] !== values[0];
  const setting = (field, draft) => field.key==='ratio' && follow && !draft.reference ? t('video.follow') : draft[field.key] == null
    ? t('generation.selectValue') : (field.format || String)(draft[field.key]);

  function open(field) {
    if (buttons.get(field.key).disabled) return;
    if (field === modelField) { close(); selectModel(buttons.get(field.key)); return; }
    if (active === field) return close(true);
    close();
    active = field;
    const { key, label, format = String, columns } = field;
    const isType = field === generationType;
    buttons.get(key).setAttribute('aria-expanded', 'true');
    panel.setAttribute('aria-label', t(label));
    panel.classList.toggle('generation-type-menu', isType);
    panel.classList.toggle('ratio-menu', key === 'ratio');
    panel.classList.toggle('generation-combined-menu', Boolean(field.includes));
    panel.replaceChildren();
    if (!isType) {
      const heading = document.createElement('div');
      heading.className = 'parameter-menu-title';
      heading.textContent = t(label);
      panel.append(heading);
    }
    function addChoices({ key, format = String, columns }) {
      const grid = document.createElement('div');
      grid.className = 'parameter-choices';
      const values = isType ? ['image', 'video'] : choices[key];
      if (key === 'duration' && values.length > 8) columns = 4;
      grid.style.setProperty('--columns', columns);
      // Keep Auto above complete rows of fixed ratios when available.
      const autoRow = key === 'ratio' && values[0] === '智能' && (values.length - 1) % columns === 0;
      if (autoRow) grid.classList.add('auto-row');
      const ordered = key === 'duration' ? [...values].sort((a, b) => a - b) : values;
      for (const value of ordered) {
        const option = document.createElement('button');
        option.type = 'button';
        option.tabIndex = -1;
        option.setAttribute('role', 'menuitemradio');
        option.setAttribute('aria-checked', String(value === (isType ? (video?'video':'image') : settings[key])));
        if (isType) {
          option.disabled = value==='video' && !videoAllowed && !video && !retryCatalog;
          option.append(icon(value), t(value==='video'?'generation.videoGeneration':'generation.imageGeneration'));
          const status = document.createElement('small');
          if (option.disabled || (value==='video' && retryCatalog)) status.textContent = disabledHint;
          else if (value===(video?'video':'image')) status.append(icon('check'));
          option.append(status);
        } else {
          option.textContent = format(value);
        }
        option.onclick = () => {
          if (isType) { close(true);select('type',value);return; }
          if(key==='mode'){close(true);select(key,value);return;}
          select(key, value);
          if (field.includes && active === field) {
            for (const sibling of grid.children) sibling.setAttribute('aria-checked', String(sibling === option));
          } else close(true);
        };
        grid.append(option);
      }
      panel.append(grid);
    }
    if (field.includes) {
      for (const child of fields.filter(item => field.includes.includes(item.key) && choices[item.key].length)) {
        const subtitle = document.createElement('div');
        subtitle.className = 'parameter-menu-subtitle';
        const editable = selectable(child.key, choices[child.key], settings);
        subtitle.textContent = t(child.label) + (editable ? '' : ' · ' + setting(child, settings));
        panel.append(subtitle);
        if (editable) addChoices(child);
      }
    } else addChoices({key, format, columns});
    if (key === 'resolution' && settings.ratio === '智能') {
      const note = document.createElement('p');
      note.textContent = t('generation.autoSize');
      panel.append(note);
    }
    if (!isType) {
      const extra=document.createElement('p');
      extra.className='parameter-detail';
      extra.hidden=!detail;
      extra.textContent=detail;
      panel.append(extra);
    }
    panel.classList.remove('hidden');
    position();
    (panel.querySelector('[aria-checked="true"]') || panel.querySelector('button'))?.focus({ preventScroll: key !== 'ratio' && key !== 'duration' });
  }

  for (const field of [generationType, modelField, ...fields, ...compactFields]) {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'parameter-trigger';
    if (field === generationType) {
      button.classList.add('generation-type');
      button.append(icon('image'));
    } else {
      button.dataset.parameter = field.key;
      if (field !== modelField) button.append(document.createElement('span'));
    }
    button.setAttribute('aria-haspopup', 'menu');
    button.setAttribute('aria-controls', field === modelField ? 'generationModelChoices' : panel.id);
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
    const gap = Number(event.target.parentElement?.style.getPropertyValue('--columns')) || active.columns || 1;
    let next = { ArrowLeft: i - 1, ArrowRight: i + 1, ArrowUp: i - gap,
      ArrowDown: i + gap, Home: 0, End: options.length - 1 }[event.key];
    if (next === undefined) return;
    event.preventDefault();
    if (!active.includes && panel.querySelector('.auto-row')) {
      if (event.key === 'ArrowUp' && i <= active.columns) next = i === 0 ? options.length - 1 : 0;
      if (event.key === 'ArrowDown' && (i === 0 || next >= options.length)) next = i === 0 ? 1 : 0;
    }
    options[(next + options.length) % options.length]?.focus();
  }, { signal });
  const outside = event => {
    if (active && !panel.contains(event.target) && !buttons.get(active.key).contains(event.target)) close();
  };
  document.addEventListener('pointerdown', outside, { signal });
  document.addEventListener('focusin', outside, { signal });
  window.addEventListener('resize', position, { signal });
  window.addEventListener('scroll', position, { signal, passive: true });
  window.visualViewport?.addEventListener('resize', position, { signal });
  window.visualViewport?.addEventListener('scroll', position, { signal });
  const observer = new ResizeObserver(position);
  observer.observe(bar.closest('.composer'));
  signal.addEventListener('abort', () => {
    observer.disconnect();
    panel.remove();
    summaryLine.remove();
    for (const button of buttons.values()) button.remove();
  }, { once: true });

  function update(draft, options, {disabled, model, modelDisabled, pixels, actualRatio, limits, unit,
    typeDisabled,allowVideo,videoHint,videoRetry,followRatio}) {
    const nextVideo=draft.mediaType==='video';
    if(video!==nextVideo || (active===generationType && videoAllowed!==allowVideo)) close();
    video=nextVideo;videoAllowed=allowVideo;retryCatalog=videoRetry;disabledHint=videoHint;follow=followRatio;
    options={duration:[],mode:[],...options};
    for (const key of ['ratio','resolution']) {
      if (options[key].length===1 && options[key][0]==='默认') options[key]=[];
    }
    const fixedFormat=!options.quality.length && options.outputFormat.length===1 ? options.outputFormat[0].toUpperCase() : '';
    bar.classList.toggle('fixed-format', Boolean(fixedFormat));
    detail=[modelName(model),fixedFormat,pixels && pixels!=='auto'?pixels.replace('x',' × ')+' px':'',unit,limits].filter(Boolean).join(' · ');
    const extra=panel.querySelector('.parameter-detail');
    if(extra) { extra.textContent=detail; extra.hidden=!detail; }
    const optionsChanged = active && active !== generationType && (active.includes || [active.key])
      .some(key => JSON.stringify(choices[key]) !== JSON.stringify(options[key]));
    if (disabled || optionsChanged) close();
    settings = draft;
    choices = options;
    const typeButton = buttons.get(generationType.key);
    const kind=video?'video':'image';
    if(typeButton.dataset.kind!==kind){
      typeButton.dataset.kind=kind;
      typeButton.firstElementChild.replaceWith(icon(kind));
    }
    typeButton.lastElementChild.textContent = t(video?'video.type':'generation.imageType');
    typeButton.title = t('generation.type') + ' · ' + t(video?'generation.videoGeneration':'generation.imageGeneration');
    typeButton.setAttribute('aria-label', typeButton.title);
    typeButton.disabled = Boolean(typeDisabled);
    const modelButton = buttons.get(modelField.key);
    const name = modelName(model) || t(video?'video.choose':'generation.chooseImageModel');
    modelButton.lastElementChild.textContent = name;
    modelButton.title = t(video?'video.model':modelField.label) + ' · ' + name;
    modelButton.setAttribute('aria-label', modelButton.title);
    modelButton.disabled = modelDisabled;
    function updateControl(button, keys) {
      const fixed = !keys.some(key => selectable(key, options[key], draft));
      button.classList.toggle('parameter-fixed', fixed);
      button.disabled = Boolean(disabled || fixed);
      if (fixed) button.removeAttribute('aria-haspopup');
      else button.setAttribute('aria-haspopup', 'menu');
    }
    bar.classList.toggle('has-appearance', Boolean(options.quality.length));
    for (const { key, label, format = String } of fields) {
      const button = buttons.get(key);
      const value = key==='ratio' && draft.ratio==='自动' && actualRatio && !['自动','auto'].includes(actualRatio) ?
        displayValue(draft.ratio)+' → '+actualRatio : setting({key,format}, draft);
      button.hidden = !options[key].length;
      button.firstElementChild.textContent = t(key==='mode'||key==='duration'?label:'generation.short.' + key);
      button.lastElementChild.textContent = value;
      if (key==='resolution') button.lastElementChild.dataset.format=fixedFormat;
      button.title = t(label) + ' · ' + value + (key==='resolution' && fixedFormat ? ' · '+fixedFormat : '');
      button.setAttribute('aria-label', button.title);
      updateControl(button, [key]);
    }
    for (const { key, label, includes } of compactFields) {
      const button = buttons.get(key);
      const summary = includes.filter(item=>options[item].length)
        .map(item=>setting(fields.find(field=>field.key===item),draft)).join(' · ');
      if(key==='all')summaryLine.textContent=fields
        .filter(({key})=>options[key].length && !['outputFormat','quality','mode'].includes(key))
        .map(({key})=>buttons.get(key).lastElementChild.textContent).join(' · ');
      button.lastElementChild.textContent = key==='all' ? t(label) : summary;
      button.title = t(label) + ' · ' + summary;
      button.firstElementChild.textContent = t(label);
      button.setAttribute('aria-label', t(label) + ' · ' + summary);
      updateControl(button, includes);
      button.hidden = !includes.some(item => options[item].length);
    }
  }
  return { update, close };
}
