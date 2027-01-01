import { displayValue, t } from './i18n.js';
import { DEFAULT_PARAMETERS, IMAGE_FORMATS, IMAGE_QUALITIES, newGenerationDraft, normalizedSettings, offeredRatio } from './generation-parameters.js';

// Use the server's visibility-checked title only. Older responses may omit it.
export function artworkTitle(item) {
  return typeof item.title === 'string' ? item.title.trim() : '';
}

// Reuse only public settings. The source task, private inputs and storage keys never travel with a work.
export function draftFromWork(item, choices) {
  const draft = newGenerationDraft();
  draft.prompt = item.prompt || '';
  if (item.modelId) Object.assign(draft, {modelId:item.modelId, modelName:item.modelName});
  else draft.requiresModelSelection = true;
  const selected = { ratio: item.ratio, resolution: item.resolution, count: item.imageCount,
    quality: item.quality, outputFormat: item.outputFormat };
  const missing = [];
  for (const [key, value] of Object.entries(selected)) {
    // The public work can come from a non-GPT model. Keep its tier until the
    // current model options have been fetched, and don't invent GPT fields.
    if (item.modelId && key === 'ratio' && offeredRatio(value)) continue;
    if (key === 'resolution' && (value === '1K' || item.modelId && ['1.5K','默认'].includes(value))) continue;
    if (item.modelId && !value && (key === 'quality' || key === 'outputFormat')) continue;
    if (choices[key].includes(value)) draft[key] = value;
    else {
      if (key !== 'ratio') missing.push(key);
      draft[key] = choices[key].includes(DEFAULT_PARAMETERS[key]) ? DEFAULT_PARAMETERS[key] : choices[key][0];
    }
  }
  Object.assign(draft, normalizedSettings(draft));
  if (item.resolution === '1K' || item.modelId && ['1.5K','默认'].includes(item.resolution)) draft.resolution = item.resolution;
  if (item.modelId) {
    if (offeredRatio(item.ratio)) draft.ratio = item.ratio;
    if (!item.quality) draft.quality = null;
    if (!item.outputFormat) draft.outputFormat = null;
    draft.outputCompression = draft.background = null;
  }
  return { draft, missing };
}

export function workSettings(item) {
  const unknown = t('generation.notRecorded');
  const ratio = item.aspectRatio ?? item.ratio;
  return {
    ratio: ratio && ratio !== '—' ? displayValue(ratio) : unknown,
    resolution: item.resolution && item.resolution !== '—' ? displayValue(item.resolution) : unknown,
    count: item.imageCount ? t('generation.imagesCount', { p0: item.imageCount }) : unknown,
    quality: IMAGE_QUALITIES.includes(item.quality) ? t('generation.qualityOption.' + item.quality) : unknown,
    outputFormat: IMAGE_FORMATS.includes(item.outputFormat) ? item.outputFormat.toUpperCase() : unknown
  };
}

export function fileDescription(width, height, mime) {
  const pixels = width > 0 && height > 0 ? width + ' × ' + height + ' px' : '';
  const format = { 'image/jpeg': 'JPEG', 'image/webp': 'WebP', 'image/png': 'PNG', 'video/mp4':'MP4' }[mime];
  return [pixels, format].filter(Boolean).join(' · ') || t('generation.notRecorded');
}

export function imageExtension(mime) {
  return { 'image/jpeg': 'jpg', 'image/webp': 'webp', 'image/png': 'png' }[mime] || null;
}

// Historical downloads may have a compatibility Content-Type. Prefer the file signature.
export async function imageMime(blob) {
  const b = new Uint8Array(await blob.slice(0, 12).arrayBuffer());
  if (b[0] === 0xff && b[1] === 0xd8 && b[2] === 0xff) return 'image/jpeg';
  if (b[0] === 0x89 && String.fromCharCode(...b.slice(1, 4)) === 'PNG') return 'image/png';
  if (String.fromCharCode(...b.slice(0, 4)) === 'RIFF' && String.fromCharCode(...b.slice(8, 12)) === 'WEBP') return 'image/webp';
  throw new Error('Unsupported image data');
}

export function downloadWork(source, name, mime) {
  const extension = imageExtension(mime);
  if (!extension) throw new Error('Unsupported image type');
  const link = document.createElement('a');
  link.href = source;
  link.download = (name || 'dream-space') + '.' + extension;
  document.body.append(link);
  link.click();
  link.remove();
}
