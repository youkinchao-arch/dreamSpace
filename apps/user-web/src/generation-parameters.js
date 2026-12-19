export const IMAGE_RATIOS = ['智能', '21:9', '16:9', '3:2', '4:3', '1:1', '3:4', '2:3', '9:16'];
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

// History predating image_parameters used PNG and automatic quality, not today's defaults.
export function draftFromTask(task) {
  const saved = task.imageParameters || {};
  return {
    prompt: task.prompt || '', model: 'auto', ratio: task.aspectRatio || '1:1',
    resolution: task.resolution || '2K', count: Number(task.imageCount || 1),
    reference: task.referenceObjectKey || null, privateContent: Boolean(task.privateContent), sourceTaskId: task.id,
    quality: saved.quality || 'auto', outputFormat: saved.outputFormat || 'png',
    outputCompression: saved.outputCompression ?? null, background: saved.background || 'opaque',
  };
}

const PRESET_SIZES = {
  '2K': { '21:9': [2048,880], '16:9': [2048,1152], '3:2': [2048,1360], '4:3': [2048,1536], '1:1': [2048,2048], '3:4': [1536,2048], '2:3': [1360,2048], '9:16': [1152,2048] },
  '4K': { '21:9': [3840,1648], '16:9': [3840,2160], '3:2': [3520,2352], '4:3': [3312,2480], '1:1': [2880,2880], '3:4': [2480,3312], '2:3': [2352,3520], '9:16': [2160,3840] },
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
