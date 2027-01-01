import { errorText, t, h, bindText, bindAttr, formatNumber, displayValue, UiError } from './i18n.js';
import { clipTrigger, publicClipUrl } from './video-player.js';
import { artworkTitle } from './work-image.js';
import { creationPreviewLayout, galleryCountText } from './personal-home.js';

const uuid = '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}';
export function authorRouteId(hash) { return new RegExp(`^#?author/(${uuid})$`, 'i').exec(hash)?.[1] || null; }
export function isOwnAuthor(authorId, userId) {
  return Boolean(authorId && userId && authorId.toLowerCase() === userId.toLowerCase());
}
export const escapePublicText = value => String(value ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
export function pixelDimensions(width, height) {
  const w = Number(width), h = Number(height);
  return Number.isInteger(w) && w > 0 && Number.isInteger(h) && h > 0 ? `${w} × ${h}` : '—';
}
export function publicInspiration(item, author = null) {
  return {
    id: item.id, image: item.image_url ?? item.imageUrl, title: artworkTitle(item),
    mediaType: item.media_type ?? item.mediaType ?? 'image',
    videoUrl: publicClipUrl(item.id,item.video_url ?? item.videoUrl),
    durationSeconds: item.duration_seconds ?? item.durationSeconds, videoMode:item.video_mode ?? item.videoMode,
    authorId: author?.id ?? item.author_id, author: author?.nickname ?? item.author_nickname ?? t("profile.creator"),
    authorIsDefault: !(author?.nickname ?? item.author_nickname),
    authorAvatar: author?.avatarUrl ?? item.author_avatar_url ?? null,
    source: t("explore.selection"),
    modelId: item.model_id ?? item.modelId ?? null, modelName: item.model_name ?? item.modelName ?? null,
    ratio: item.aspect_ratio ?? item.aspectRatio ?? '—', resolution: item.resolution || '—',
    quality: item.quality ?? null, outputFormat: item.output_format ?? item.outputFormat ?? null,
    contentType: item.content_type ?? item.contentType ?? null,
    pixelWidth: item.pixel_width ?? item.pixelWidth, pixelHeight: item.pixel_height ?? item.pixelHeight,
    pixelSize: item.pixel_size ?? item.pixelSize ?? pixelDimensions(item.pixel_width ?? item.pixelWidth, item.pixel_height ?? item.pixelHeight),
    imageCount: Number(item.image_count ?? item.imageCount) || 0,
    likeCount: Number(item.like_count ?? item.likeCount) || 0,
    favoriteCount: Number(item.favorite_count ?? item.favoriteCount) || 0,
    liked: Boolean(item.liked), favorited: Boolean(item.favorited),
    prompt: item.public_prompt ?? item.publicPrompt ?? '', publishedAt: item.published_at ?? item.publishedAt,
    category: item.category,
    aiTags: Array.isArray(item.ai_tags ?? item.aiTags)
      ? (item.ai_tags ?? item.aiTags).filter(name => typeof name === 'string').slice(0, 5) : [],
    tags: Array.isArray(item.tags) ? item.tags.filter(tag => tag?.id && (tag.name || tag.slug))
      .map(({ id, slug, name }) => ({ id, slug, name })) : undefined
  };
}

export function mountPublicAuthor({ clips, request, signal, onOpenWork, onBack, getAuthToken, onRequireLogin, showToast }) {
  const byId = id => document.getElementById(id), gallery = byId('authorGallery');
  let authorId = null, author = null, items = [], cursor = null, version = 0, loading = false, pendingFocus = null;
  const fit = () => gallery.style.setProperty('--work-scale', String(Math.max(.8, Math.min(1, (gallery.clientWidth - 42) / 656))));
  const observer = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(fit); observer?.observe(gallery);
  const listen = (node, name, action) => node.addEventListener(name, action, { signal });
  const get = async url => {
    const token = getAuthToken?.();
    const response = await request(url, { cache: 'no-store', headers: token ? { Authorization: `Bearer ${token}` } : {} });
    if (!response.ok) throw new UiError(response.status === 404 ? 'profile.authorUnavailable' : 'errors.loadUnavailableShort');
    return response.json();
  };
  function notice(title, text, retry = false) {
    byId('authorState').classList.remove('hidden'); byId('authorState').classList.toggle('has-items', items.length > 0);
    bindText(byId('authorStateTitle'), () => typeof title === 'function' ? title() : title); bindText(byId('authorStateCopy'), () => typeof text === 'function' ? text() : text);
    byId('authorRetry').classList.toggle('hidden', !retry);
  }
  function renderCards(added) {
    for (const item of added) {
      const layout = creationPreviewLayout(item.ratio), clip = item.mediaType==='video';
      const card = document.createElement(clip ? 'div' : 'button');
      if (!clip) card.type = 'button';
      card.className = 'home-work author-work'; card.dataset.inspirationId = item.id;
      card.classList.toggle('home-work-wide', layout.ratio > 1.2);
      card.style.setProperty('--work-width', `${layout.width}px`); card.style.setProperty('--work-ratio', String(layout.ratio));
      const media = document.createElement('span'); media.className = 'home-work-media';
      const image = document.createElement('img'); image.src = item.image; image.alt = item.title; image.loading = 'lazy'; image.decoding = 'async';
      image.addEventListener('error', () => { image.remove(); const message = document.createElement('span'); message.className = 'home-image-message'; bindText(message, () => t("common.imageUnavailable")); media.append(message); }, { once: true });
      media.append(image); card.append(media);
      bindAttr(clip ? clipTrigger(media,item,clips) : card, 'aria-label',
        () => t("profile.viewPublishedWork", {p0:item.title || t(clip ? 'video.type' : 'generation.generatedImage')}));
      if (item.title) {
        const title = document.createElement('span');
        title.className = 'home-work-prompt'; title.textContent = item.title;
        card.append(title);
      }
      const meta = document.createElement('span'); meta.className = 'home-work-meta'; bindText(meta, () => displayValue(item.ratio) + " · " + item.resolution);
      card.append(meta); gallery.append(card);
    }
    if (pendingFocus) { const target = [...gallery.children].find(card => card.dataset.inspirationId === pendingFocus); if (target) { (target.querySelector('.clip-trigger') || target).focus(); pendingFocus = null; } }
  }
  async function loadWorks(more = false) {
    if (loading || !author) return;
    const epoch = version; loading = true; gallery.setAttribute('aria-busy','true'); byId('authorMore').disabled = true; bindText(byId('authorMore'), () => t("common.loadingMore"));
    try {
      const params = new URLSearchParams({ limit: '24' }); if (more && cursor) params.set('cursor',cursor);
      const page = await get(`/api/user/authors/${authorId}/works?${params}`); if (epoch !== version || signal.aborted) return;
      const seen = new Set(items.map(item => item.id)), added = page.items.filter(item => !seen.has(item.id)).map(item => publicInspiration(item,author));
      items.push(...added); cursor = page.nextCursor; renderCards(added);
      const loaded = items.length;
      const count = () => galleryCountText(page, loaded);
      bindText(byId('authorCount'), count);
      if (count()) bindText(byId('authorPublishedCount'), count);
      byId('authorState').classList.add('hidden'); byId('authorMore').classList.toggle('hidden', !cursor); byId('authorEnd').classList.toggle('hidden', !items.length || Boolean(cursor));
      if (!items.length) notice(() => t("profile.noAuthorWorks"), () => t("profile.authorPublicOnly"));
      return true;
    } catch (error) { if (epoch === version) notice(() => t("profile.worksUnavailable"), () => errorText(error), true); }
    finally { if (epoch === version) { loading = false; gallery.setAttribute('aria-busy','false'); byId('authorMore').disabled = false; bindText(byId('authorMore'), () => t("common.loadMore")); } }
  }
  function leave() { version += 1; items = []; cursor = null; author = null; loading = false; gallery.replaceChildren(); }
  const countText = value => Number.isSafeInteger(value) && value >= 0 ? formatNumber(value) : '—';
  function setFollowing(following) {
    const button = byId('authorFollowButton');
    button.setAttribute('aria-pressed', String(following));
    bindText(button.querySelector('span'), () => t(following ? 'social.following' : 'social.follow'));
    button.querySelector('svg,i')?.setAttribute('data-lucide', following ? 'user-minus' : 'user-plus');
    window.lucide?.createIcons();
  }
  async function enter(id, { focusWorkId = null } = {}) {
    leave(); authorId = id; pendingFocus = focusWorkId; const epoch = version;
    bindText(byId('authorName'), () => t("profile.creator")); byId('authorBiography').textContent = ''; byId('authorAvatar').replaceChildren();
    bindText(byId('authorCount'), () => '');
    for (const field of ['authorPublishedCount', 'authorFollowerCount', 'authorFollowingCount']) bindText(byId(field), () => '—');
    const followButton = byId('authorFollowButton');
    followButton.disabled = true;
    followButton.classList.add('hidden');
    setFollowing(false);
    byId('authorMore').classList.add('hidden'); byId('authorEnd').classList.add('hidden'); byId('authorRefresh').disabled = true;
    notice(() => t("profile.loadingAuthor"), () => t("common.pleaseWait"));
    try {
      const profile = await get(`/api/user/authors/${id}`); if (epoch !== version || signal.aborted) return;
      author = profile; byId('authorName').textContent = profile.nickname; bindText(byId('authorBiography'), () => profile.biography || t("profile.noCreatorBio"));
      bindText(byId('authorFollowerCount'), () => countText(profile.followerCount)); bindText(byId('authorFollowingCount'), () => countText(profile.followingCount));
      const fallback = document.createElement('span'); bindText(fallback, () => [...profile.nickname][0] || t("profile.creatorInitial")); byId('authorAvatar').append(fallback);
      if (profile.avatarUrl) {
        const image = document.createElement('img'); image.src = profile.avatarUrl; bindAttr(image, 'alt', () => t("profile.namedAvatar", {p0: profile.nickname}));
        image.addEventListener('load', () => fallback.classList.add('hidden'),{ once:true }); image.addEventListener('error', () => image.remove(),{ once:true }); byId('authorAvatar').append(image);
      }
      bindText(byId('authorPublishedCount'), () => countText(profile.publishedCount));
      followButton.classList.toggle('hidden', isOwnAuthor(id, getAuthToken?.('userId')));
      if (getAuthToken?.()) {
        try {
          const follow = await get('/api/user/social/authors/' + id);
          if (epoch === version) setFollowing(follow.following);
        } catch { /* Public works remain available even when social state is unavailable. */ }
      }
      if (epoch !== version || signal.aborted) return;
      followButton.disabled = false;
      if (!focusWorkId) byId('authorName').focus(); await loadWorks();
      // Re-read current visibility and restore focus even when the opened work was on a later page.
      while (pendingFocus && cursor && epoch === version && !signal.aborted) {
        if (!(await loadWorks(true))) break;
      }
      if (pendingFocus && epoch === version) { pendingFocus = null; byId('authorName').focus(); }
    } catch (error) { if (epoch === version) notice(() => errorText(error), () => t("profile.authorUnavailableHelp"), true); }
    finally { if (epoch === version) byId('authorRefresh').disabled = false; }
  }
  listen(byId('authorBack'),'click',onBack); listen(byId('authorRefresh'),'click',() => void enter(authorId));
  listen(byId('authorFollowButton'),'click', async () => {
    if (!getAuthToken?.()) { onRequireLogin?.(); return; }
    const button = byId('authorFollowButton'), active = button.getAttribute('aria-pressed') === 'true';
    const epoch = version;
    button.disabled = true;
    try {
      const response = await request('/api/user/social/authors/' + authorId + '/follow', {
        method: active ? 'DELETE' : 'PUT', cache: 'no-store', headers: { Authorization: 'Bearer ' + getAuthToken() }
      });
      if (epoch !== version) return;
      if (response.status === 401) { onRequireLogin?.(); return; }
      if (!response.ok) throw new Error();
      const result = await response.json();
      if (epoch !== version) return;
      setFollowing(result.following);
      bindText(byId('authorFollowerCount'), () => countText(result.followerCount));
    } catch {
      if (epoch === version) showToast?.(() => t('account.followRetry'));
    } finally {
      if (epoch === version) button.disabled = false;
    }
  });
  listen(byId('authorRetry'),'click',() => { if (author) void loadWorks(items.length > 0); else void enter(authorId); });
  listen(byId('authorMore'),'click',() => void loadWorks(true));
  listen(gallery,'click',event => { const card = event.target.closest('[data-inspiration-id]'); if (card) onOpenWork(items.findIndex(item => item.id === card.dataset.inspirationId),[...items],authorId); });
  signal.addEventListener('abort',() => { observer?.disconnect(); leave(); },{once:true});
  return { enter, leave };
}
