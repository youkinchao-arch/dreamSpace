export const IMAGE_RATIOS = ['智能', '21:9', '16:9', '3:2', '4:3', '1:1', '4:5', '3:4', '2:3', '9:16'];
export const IMAGE_RESOLUTIONS = ['2K', '4K'];
export const IMAGE_COUNTS = [1, 2, 3, 4, 5, 6, 7, 8];
export const IMAGE_QUALITIES = ['auto', 'low', 'medium', 'high'];
export const IMAGE_FORMATS = ['png', 'jpeg', 'webp'];
export const IMAGE_BACKGROUNDS = ['auto', 'opaque', 'transparent'];
export const DEFAULT_PARAMETERS = Object.freeze({
  ratio: '智能', resolution: '2K', count: 1, quality: 'medium', outputFormat: 'jpeg',
});

export function newGenerationDraft() {
  return { prompt: '', model: 'auto', reference: null, ...DEFAULT_PARAMETERS, outputCompression: 100, background: 'opaque' };
}

// On a phone opening a LAN HTTP address, the browser may expose getRandomValues
// without randomUUID. Keep the same UUIDv4 contract for both generation IDs.
export function newGenerationId(random = globalThis.crypto) {
  if (typeof random?.randomUUID === 'function') return random.randomUUID();
  if (typeof random?.getRandomValues !== 'function') return null;
  const bytes = random.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('');
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-');
}

// History predating image_parameters used PNG and automatic quality, not today's defaults.
import { videoDraft,isVideo } from './video-selection.js';
// Preserve the accepted offer until we have loaded its current, server-authorized choices.
export const offeredRatio = value => ['自动','默认','智能'].includes(value) || /^[1-9]\d{0,2}:[1-9]\d{0,2}$/.test(value);
export function draftFromTask(task) {
  if(isVideo(task))return videoDraft(task);
  const saved = task.imageParameters || {};
  const independent = task.imagePrice?.source === 'independent';
  const ratio = saved.selectedAspectRatio || task.aspectRatio;
  const refs = task.referenceObjectKeys || (task.referenceObjectKey ? [task.referenceObjectKey] : []);
  const references = Array.from({length: task.referenceCount ?? refs.length}, (_, i) => refs[i] || null);
  return {
    prompt: task.prompt || '', model: 'auto', ...(task.modelId ? {modelId: task.modelId, modelName: task.modelName} : {requiresModelSelection: true}),
    ratio: offeredRatio(ratio) ? ratio : DEFAULT_PARAMETERS.ratio,
    mode: task.imagePrice?.mode || (references.length ? 'reference' : 'text'),
    resolution: task.resolution || '2K', count: Number(task.imageCount || 1),
    reference: references[0] || null, ...(references.length > 1 || references.includes(null) ? { references } : {}), privateContent: Boolean(task.privateContent), sourceTaskId: task.id,
    tagIds: Array.isArray(task.tagIds) ? [...task.tagIds] : [],
    tags: Array.isArray(task.tags) ? task.tags.filter(tag => tag && typeof tag.id === 'string').map(tag => ({id:tag.id,name:String(tag.name||'标签'),slug:String(tag.slug||'')})) : [],
    quality: saved.quality || (independent ? null : 'auto'), outputFormat: saved.outputFormat || (independent ? null : 'png'),
    outputCompression: saved.outputCompression ?? null, background: saved.background || (independent ? null : 'opaque'),
  };
}

const PRESET_SIZES = {
  '2K': { '21:9': [2048,880], '16:9': [2048,1152], '3:2': [2048,1360], '4:3': [2048,1536], '1:1': [2048,2048], '4:5': [1600,2000], '3:4': [1536,2048], '2:3': [1360,2048], '9:16': [1152,2048] },
  '4K': { '21:9': [3840,1648], '16:9': [3840,2160], '3:2': [3520,2352], '4:3': [3312,2480], '1:1': [2880,2880], '4:5': [2560,3200], '3:4': [2480,3312], '2:3': [2352,3520], '9:16': [2160,3840] },
};

export function normalizedSettings(value = {}) {
  const ratio = IMAGE_RATIOS.includes(value.ratio) ? value.ratio : DEFAULT_PARAMETERS.ratio;
  const resolution = IMAGE_RESOLUTIONS.includes(value.resolution) ? value.resolution : DEFAULT_PARAMETERS.resolution;
  const quality = IMAGE_QUALITIES.includes(value.quality) ? value.quality : DEFAULT_PARAMETERS.quality;
  const outputFormat = IMAGE_FORMATS.includes(value.outputFormat) ? value.outputFormat : DEFAULT_PARAMETERS.outputFormat;
  let background = IMAGE_BACKGROUNDS.includes(value.background) ? value.background : 'opaque';
  if (background === 'transparent' && outputFormat === 'jpeg') background = 'opaque';
  const outputCompression = outputFormat === 'png' ? null
    : Number.isInteger(value.outputCompression) && value.outputCompression >= 0 && value.outputCompression <= 100
      ? value.outputCompression : 100;
  return { ratio, resolution, quality, outputFormat, outputCompression, background };
}

export function requestedSize(settings = {}) {
  const normalized = normalizedSettings(settings);
  if (normalized.ratio === '智能') return 'auto';
  const [width, height] = PRESET_SIZES[normalized.resolution][normalized.ratio];
  return `${width}x${height}`;
}

export function priceTier(settings = {}) {
  return normalizedSettings(settings).resolution;
}

export function estimatedPoints(settings = {}, pointsByResolution = {}) {
  const unit = pointsByResolution[priceTier(settings)];
  const count = Number(settings.count);
  return Number.isInteger(unit) && unit > 0 && IMAGE_COUNTS.includes(count) ? unit * count : null;
}

export function isTransparentCombinationAllowed(format, background) {
  return background !== 'transparent' || format === 'png' || format === 'webp';
}
