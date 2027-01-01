import { isVideo, videoInput } from './video-selection.js';
import { DEFAULT_PARAMETERS, normalizedSettings } from './generation-parameters.js';

const dimensions = {
  ratio: 'aspectRatios', resolution: 'resolutions', count: 'imageCounts',
  quality: 'qualities', outputFormat: 'outputFormats',
};

export const selectionKeys = Object.keys(dimensions);

const MAX_PROMPT_LENGTH = 8000;
export function promptUsage(draft, options) {
  const offered = options?.model?.maxPromptLength;
  const limited = !isVideo(draft) && Number.isInteger(offered) && offered > 0 && offered < MAX_PROMPT_LENGTH;
  const limit = limited ? offered : MAX_PROMPT_LENGTH;
  const text = draft.prompt ?? '';
  const length = limited ? Array.from(text).length : text.length;
  return { length, limit, limited, over: length > limit || text.length > MAX_PROMPT_LENGTH };
}

export function referenceKeys(draft) {
  return draft?.references || (draft?.reference ? [draft.reference] : []);
}
export function setReferences(draft, keys, required = false) {
  draft.references = [...keys];
  draft.reference = keys[0] || null;
  if(draft.mediaType==='video')return;
  draft.mode = keys.length || required ? 'reference' : 'text';
}

export function modeFor(options, draft) {
  if (!options) return null;
  const preferred = referenceKeys(draft).length || draft.mode === 'reference' ? 'reference' : 'text';
  return options.modes.find(mode => mode.id === preferred)
    || options.modes.find(mode => mode.id === 'text') || options.modes[0] || null;
}

export function offeredChoices(mode) {
  return Object.fromEntries(Object.entries(dimensions).map(([key, field]) => [key, mode?.[field] || []]));
}

export function fitsReference(mode, metadata) {
  const limits = mode?.reference;
  if (!limits || limits.max < 1) return false;
  if (!metadata) return true; // Older uploads still have to pass the server checks.
  const { contentType, byteSize, width, height } = metadata;
  const sides = [width, height].sort((a, b) => a - b);
  return limits.formats.includes(contentType) && byteSize <= limits.maxBytes && width * height <= limits.maxPixels
    && (!limits.maxSide || sides[1] <= limits.maxSide)
    && (!limits.maxAspectRatio || sides[1] <= limits.maxAspectRatio * sides[0]);
}

const rank = (key, value) => key === 'count' ? Number(value) : Number.parseInt(value, 10);

// A deliberate model change retains compatible values and uses the model's
// configured defaults otherwise. Background catalog updates still guard upgrades.
export function settingsForModel(draft, mode) {
  const values = offeredChoices(mode);
  const next = Object.fromEntries(selectionKeys.map(key =>
    [key, values[key].includes(draft[key]) ? draft[key] : values[key][0]]));
  return reconcileSelection(draft, mode, next);
}
export function reconcileSelection(draft, mode, remembered, fresh = false) {
  const choices = offeredChoices(mode);
  const settings = {};
  const changes = [];
  for (const key of selectionKeys) {
    const values = choices[key];
    const previous = draft[key];
    let value = remembered?.[key];
    if (!values.includes(value)) {
      if (!values.length) value = null;
      else if (values.includes(previous) && !fresh) value = previous;
      else if (!fresh && previous != null && (key === 'count' || key === 'resolution')) {
        const ordered = values.filter(item => rank(key, item) <= rank(key, previous))
          .sort((a, b) => rank(key, b) - rank(key, a));
        value = ordered[0] ?? null;
      } else value = values[0];
      if (fresh && values.includes(DEFAULT_PARAMETERS[key]) && mode.backgrounds?.length) value = DEFAULT_PARAMETERS[key];
    }
    settings[key] = value ?? null;
    if (previous !== settings[key] && (previous != null || settings[key] != null)) changes.push({ key, previous, value: settings[key] });
  }
  const normalized = normalizedSettings({ ...settings,
    background: remembered?.background ?? draft.background,
    outputCompression: remembered?.outputCompression ?? draft.outputCompression,
  });
  settings.background = mode.backgrounds?.includes(normalized.background) ? normalized.background : mode.backgrounds?.[0] ?? null;
  settings.outputCompression = mode.compressionFormats?.includes(settings.outputFormat) ? normalized.outputCompression : null;
  return { settings, changes };
}

export function selectionReady(draft, mode) {
  return Boolean(mode) && Object.entries(offeredChoices(mode))
    .every(([key, values]) => !values.length || values.includes(draft[key]));
}

export function quoteInput(draft, options, mode, referencePrompt) {
  if (promptUsage(draft, options).over) return null;
  if(isVideo(draft))return videoInput(draft,options,mode);
  const keys = referenceKeys(draft);
  if (!options || !selectionReady(draft, mode) || keys.length > (mode.reference?.max ?? 0)
      || keys.some(key => !key) || new Set(keys).size !== keys.length) return null;
  const prompt = draft.prompt.trim() || (keys.length ? referencePrompt : '');
  const input = { modelId: options.model.id, modelVersion: options.model.version, mode: mode.id,
    prompt, aspectRatio: draft.ratio, resolution: draft.resolution, imageCount: draft.count,
    ...(keys.length > 1 ? { referenceObjectKeys: [...keys] } : { referenceObjectKey: keys[0] || null }) };
  if (mode.qualities.length) input.quality = draft.quality;
  // A single format is a statement of what will be delivered, not a selectable input.
  if (mode.outputFormats.length > 1) input.outputFormat = draft.outputFormat;
  if (mode.backgrounds?.length) input.background = draft.background;
  if (mode.compressionFormats?.length) {
    input.outputCompression = mode.compressionFormats.includes(draft.outputFormat) ? draft.outputCompression : null;
  }
  return input;
}
