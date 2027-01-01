import { publicInspiration } from './public-author.js';

const uuid = '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}';
const detail = new RegExp('^#?detail/(' + uuid + ')$', 'i');
const returning = new RegExp('^#?(login|register)/detail/(' + uuid + ')/(recreate|reference)$');
const publicImage = new RegExp('^/api/user/inspirations/' + uuid + '/image$', 'i');

export function detailId(hash) {
  return detail.exec(hash)?.[1].toLowerCase() || null;
}

export function shareLink(origin, id) {
  const value = detailId('detail/' + id);
  if (!value) return null;
  // Never carry a draft, payment parameters, invitation, session or provider callback into a share.
  return new URL('/#detail/' + value, origin).href;
}

export function detailLogin(hash) {
  const match = returning.exec(hash);
  return match ? { type: 'artwork', mode: match[1], id: match[2], action: match[3] } : null;
}

export function detailLoginHash(mode, intent) {
  if (intent?.type !== 'artwork') return null;
  const hash = mode + '/detail/' + intent.id + '/' + intent.action;
  return detailLogin(hash) ? hash : null;
}

export async function publicWork(request, id, signal) {
  if (!detailId('detail/' + id)) return null;
  const result = await request('/api/user/inspirations/' + id, {
    cache: 'no-store', credentials: 'omit', signal
  });
  if (result.status === 404 || result.status === 400) return null;
  if (!result.ok) throw new Error('Unavailable');
  const value = await result.json();
  const valid = value?.media_type === 'video'
    ? value.image_url === '/api/user/inspirations/'+id+'/cover' && value.video_url === '/api/user/inspirations/'+id+'/video'
    : publicImage.test(value?.image_url);
  if (value?.id !== id || !valid) throw new Error('Invalid public work');
  return publicInspiration(value);
}

// Cancelling a view or switching artwork must invalidate both fetch and late JSON results.
export function publicWorkLoader(request, onResult, onFailure) {
  let running;
  function cancel() {
    running?.abort();
    running = null;
  }
  async function load(id, context) {
    cancel();
    const controller = running = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 15000);
    let work;
    try {
      work = await publicWork(request, id, controller.signal);
    } catch {
      if (running === controller) {
        running = null;
        onFailure(context);
      }
      return;
    } finally {
      clearTimeout(timeout);
    }
    if (running !== controller) return;
    running = null;
    onResult(work, context);
  }
  return { load, cancel };
}

export async function shareAction(platform, link, system) {
  try {
    if (system) await platform.share({ url: link });
    else await platform.clipboard.writeText(link);
    return system ? 'sent' : 'copied';
  } catch (error) {
    return system && error?.name === 'AbortError' ? 'cancelled' : 'manual';
  }
}
