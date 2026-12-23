import { UiError } from './i18n.js';
import { imageExtension, imageMime } from './work-image.js';

// Match GptImage2Parameters. Only photos that need conversion go through a canvas.
export const MAX_REFERENCE_BYTES = 49_000_000;
const MAX_REFERENCE_PIXELS = 16_777_216;
const photoName = /\.(?:jpe?g|png|webp|hei[cf])$/i;

export function referenceFileError(file) {
  if (!file.size) return 'errors.referenceUnreadable';
  if (file.size > MAX_REFERENCE_BYTES) return 'generation.refUploadTooLarge';
  if (/^image\/(?:jpe?g|png|webp|hei[cf])$/i.test(file.type)) return null;
  // Some mobile pickers omit the MIME type. The byte signature is checked below.
  if ((!file.type || file.type === 'application/octet-stream') && photoName.test(file.name)) return null;
  return 'errors.referenceFormat';
}

export function pastedImages(data) {
  if (!data) return [];
  const files = Array.from(data.files || []);
  if (!files.length) {
    for (const item of data.items || []) {
      if (item.kind !== 'file') continue;
      const file = item.getAsFile();
      if (file) files.push(file);
    }
  }
  return files.filter(file => file.type.startsWith('image/') || photoName.test(file.name));
}

export function referenceDimensions(width, height, convert = false) {
  if (!(width > 0 && height > 0)) throw new UiError('errors.referenceUnreadable');
  if (!convert && width * height <= MAX_REFERENCE_PIXELS) return null;
  // Keep both canvas axes within 4096 on mobile, without upscaling smaller photos.
  const scale = Math.min(1, Math.sqrt(MAX_REFERENCE_PIXELS) / Math.max(width, height));
  return [Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale))];
}

async function sourceType(file) {
  try { return await imageMime(file); }
  catch {
    // HEIF is accepted only as a local input. Never send it to the reference API.
    const brand = String.fromCharCode(...new Uint8Array(await file.slice(4, 12).arrayBuffer()));
    if (/^ftyp(?:heic|heix|hevc|hevx|mif1|msf1)$/.test(brand)) return 'image/heic';
    throw new UiError('errors.referenceFormat');
  }
}

function checkActive(signal) {
  if (signal.aborted) throw signal.reason || new DOMException('Cancelled', 'AbortError');
}

async function encode(image, width, height, type, signal) {
  const canvas = document.createElement('canvas');
  try {
    // Retry at a lower resolution if this device cannot allocate the first canvas
    // or lossless encoding would exceed the server's byte limit.
    for (const scale of [1, 0.75, 0.5]) {
      checkActive(signal);
      canvas.width = Math.max(1, Math.round(width * scale));
      canvas.height = Math.max(1, Math.round(height * scale));
      const ctx = canvas.getContext('2d');
      if (!ctx) continue;
      ctx.imageSmoothingQuality = 'high';
      ctx.drawImage(image, 0, 0, canvas.width, canvas.height);
      const blob = await new Promise(resolve => canvas.toBlob(resolve, type, 0.94));
      checkActive(signal);
      if (blob?.size && blob.size <= MAX_REFERENCE_BYTES && imageExtension(blob.type)) {
        return new File([blob], 'reference.' + imageExtension(blob.type), { type: blob.type });
      }
    }
    throw new UiError('errors.referenceDimensions');
  } finally {
    canvas.width = canvas.height = 0;
  }
}

export async function prepareReferenceImage(file, signal) {
  const type = await sourceType(file);
  checkActive(signal);
  const convert = type === 'image/heic';
  const source = type === file.type ? file : new File([file], file.name, { type });
  const image = new Image();
  const url = URL.createObjectURL(source);
  const release = () => image.removeAttribute('src');
  signal.addEventListener('abort', release, { once: true });
  try {
    image.src = url;
    try { await image.decode(); }
    catch { throw new UiError(convert ? 'generation.refHeicUnavailable' : 'errors.referenceUnreadable'); }
    checkActive(signal);
    // Natural dimensions and drawImage share the browser's EXIF orientation.
    const size = referenceDimensions(image.naturalWidth, image.naturalHeight, convert);
    if (!size) return source;
    return await encode(image, size[0], size[1], convert ? 'image/jpeg' : type, signal);
  } finally {
    signal.removeEventListener('abort', release);
    release();
    URL.revokeObjectURL(url);
  }
}
