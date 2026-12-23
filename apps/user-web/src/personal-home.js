import { workSettings, fileDescription, imageMime, downloadWork } from './work-image.js';
import { numberParam, dateHtml, numberHtml, errorText, errorHtml, t, h, attrMessage, bindText, bindAttr, getLocale, setLocale, onLocaleChange, formatDate, formatNumber, displayValue, apiError, apiMessage, UiError } from './i18n.js';
import { mountDateRangePicker } from '../../../packages/ui/date-range-picker.js';
// The personal gallery is owner-only. Public author pages use their own API in the next work package.
export function creationPreviewLayout(aspectRatio) {
  const match = /^([1-9]\d*)\s*:\s*([1-9]\d*)$/.exec(String(aspectRatio || ''));
  const ratio = match ? Math.max(.25, Math.min(4, Number(match[1]) / Number(match[2]))) : 1;
  return { ratio, width: Math.round(Math.max(132, Math.min(340, 164 * Math.sqrt(ratio / (9 / 16))))) };
}

export function galleryParams(view, range, cursor) {
  const query = new URLSearchParams({ limit: '24' });
  if (cursor) query.set('cursor', cursor);
  if (view === 'following') return query;
  if (range.from) query.set('from', new Date(`${range.from}T00:00:00`).toISOString());
  if (range.to) {
    // Advance a calendar day in local time, including 23/25-hour days.
    const end = new Date(`${range.to}T00:00:00`);
    end.setDate(end.getDate() + 1);
    query.set('to', end.toISOString());
  }
  return query;
}

export function galleryCountText({ total, nextCursor, timeFiltered }, loaded, requireTimeFilter = false) {
  // Older servers omit social totals and always return the all-time creations total.
  if (total === undefined || (requireTimeFilter && timeFiltered !== true)) {
    return nextCursor === null ? formatNumber(loaded) : '';
  }
  if (!Number.isSafeInteger(total) || total < loaded || (nextCursor && total === loaded)) return '';
  return formatNumber(total);
}

export function mountPersonalHome({ state, request, signal, showToast, onEditProfile, onOpenTask, onOpenAuthor, onUnauthorized }) {
  const byId = id => document.getElementById(id);
  const setText = (id, value) => { const node = byId(id); if (node) bindText(node, () => typeof value === 'function' ? value() : value); };
  const gallery = byId('homeGallery');
  const backdrop = byId('creationDetailBackdrop');
  const urls = new Map();
  const imageRequests = new Map();
  const today = new Date();
  const todayValue = `${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}-${String(today.getDate()).padStart(2, '0')}`;
  let items = [], nextCursor = null, generation = 0, profileRequest = 0, avatarRequest = 0, view = 'creations';
  let timeRange = { from: todayValue, to: todayValue };
  let selected = null, detailTrigger = null, avatarUrl = null, loading = false, observer = null;
  let thumbQueue = [], runningThumbs = 0;
  const fitGallery = () => gallery.style.setProperty('--work-scale', String(Math.max(.8, Math.min(1, (gallery.clientWidth - 42) / 656))));
  const layoutObserver = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(fitGallery);
  layoutObserver?.observe(gallery);
  fitGallery();
  const icons = () => { if (window.lucide) window.lucide.createIcons(); };
  const listen = (node, event, action) => node.addEventListener(event, action, { signal });
  const timePicker = mountDateRangePicker(byId('homeTimeFilter'), {
    mode: 'date-range', locale: getLocale().startsWith('en') ? 'en' : 'zh',
    from: timeRange.from, to: timeRange.to, presets: ['today', '3d', '7d', 'month', 'all'],
    defaultToday: true,
    onApply: range => {
      timeRange = { from: range.from, to: range.to };
      clearGallery(); void loadCreations();
    }
  });
  onLocaleChange(locale => timePicker.setLocale(locale.startsWith('en') ? 'en' : 'zh'), signal);
  const authorized = async (url, options = {}) => {
    const response = await request(url, { ...options, cache: 'no-store', headers: { ...options.headers, Authorization: `Bearer ${state.authToken}` } });
    if (response.status === 401 || response.status === 403) { onUnauthorized(); throw new UiError("errors.sessionExpiredPeriod"); }
    if (!response.ok) throw new UiError("errors.loadUnavailable");
    return response;
  };
  const date = (value, time = false) => value && Number.isFinite(Date.parse(value))
    ? formatDate(value, time ? {hour:'2-digit',minute:'2-digit',second:'2-digit'} : {}) : t("common.noRecords");

  function clearGallery() {
    generation += 1;
    observer?.disconnect(); observer = null; thumbQueue = [];
    urls.forEach(url => URL.revokeObjectURL(url)); urls.clear(); imageRequests.clear();
    items = []; nextCursor = null; loading = false;
    gallery.replaceChildren(); gallery.setAttribute('aria-busy', 'false');
    byId('homeLoadMore').classList.add('hidden'); byId('homeGalleryEnd').classList.add('hidden');
    setText('homeCreationCount', '');
  }

  function closeDetail(restoreFocus = true) {
    selected = null; backdrop.classList.add('hidden');
    byId('creationDetailImage').removeAttribute('src');
    document.body.classList.remove('home-dialog-open');
    if (restoreFocus && detailTrigger?.isConnected) detailTrigger.focus();
    detailTrigger = null;
  }

  function status(title, copy, mode = '') {
    const box = byId('homeGalleryState');
    box.classList.remove('hidden');
    box.classList.toggle('has-items', items.length > 0);
    bindText(byId('homeGalleryStateTitle'), () => typeof title === 'function' ? title() : title);
    bindText(byId('homeGalleryStateCopy'), () => typeof copy === 'function' ? copy() : copy);
    byId('homeGalleryRetry').classList.toggle('hidden', mode !== 'error');
    byId('homeStartCreating').classList.toggle('hidden', mode !== 'empty');
  }

  function matchesTime(item) {
    if (!timeRange.from && !timeRange.to) return true;
    const raw = item.createdAt || item.publishedAt || item.followedAt;
    const timestamp = raw ? Date.parse(raw) : NaN;
    if (!Number.isFinite(timestamp)) return false;
    const from = timeRange.from ? new Date(`${timeRange.from}T00:00:00`).getTime() : -Infinity;
    const to = timeRange.to ? new Date(`${timeRange.to}T23:59:59.999`).getTime() : Infinity;
    return timestamp >= from && timestamp <= to;
  }

  async function imageUrl(item, version, token) {
    if (urls.has(item.assetId)) return urls.get(item.assetId);
    if (imageRequests.has(item.assetId)) return imageRequests.get(item.assetId);
    const pending = (async () => {
      const response = item.publicImage ? await request(item.imageUrl, { cache: 'no-store' }) : await authorized(`/api/user/generation/assets/${item.assetId}/download`);
      if (!response.ok) throw new UiError('errors.imageDisplay');
      const blob = await response.blob();
      const mime = await imageMime(blob);
      if (version !== generation || token !== state.authToken || signal.aborted) return null;
      item.contentType = mime;
      const url = URL.createObjectURL(blob.slice(0, blob.size, mime)); urls.set(item.assetId, url); return url;
    })();
    imageRequests.set(item.assetId, pending);
    try { return await pending; }
    finally { if (imageRequests.get(item.assetId) === pending) imageRequests.delete(item.assetId); }
  }

  async function pumpThumbnails() {
    while (runningThumbs < 3 && thumbQueue.length) {
      const { card, item, version, token } = thumbQueue.shift();
      if (version !== generation || token !== state.authToken) continue;
      runningThumbs += 1;
      void (async () => {
        try {
          const source = await imageUrl(item, version, token);
          if (!source || !card.isConnected || version !== generation) return;
          const image = document.createElement('img'); image.src = source; bindAttr(image, 'alt', () => t("profile.generatedImage")); image.decoding = 'async';
          image.addEventListener('load', () => card.querySelector('.home-image-message')?.classList.add('hidden'), { once: true });
          image.addEventListener('error', () => { image.remove(); const message = card.querySelector('.home-image-message'); if (message) { bindText(message, () => t("common.imageUnavailable")); message.classList.remove('hidden'); } }, { once: true });
          card.querySelector('.home-work-media').append(image);
        } catch {
          const message = card.querySelector('.home-image-message'); if (message && card.isConnected) bindText(message, () => t("common.imageUnavailable"));
        } finally { runningThumbs -= 1; void pumpThumbnails(); }
      })();
    }
  }

  function appendCards(added) {
    const version = generation, token = state.authToken;
    if (!observer && typeof IntersectionObserver !== 'undefined') {
      observer = new IntersectionObserver(entries => {
        for (const entry of entries) if (entry.isIntersecting) {
          observer?.unobserve(entry.target);
          const item = items.find(work => work.assetId === entry.target.dataset.assetId);
          if (item) thumbQueue.push({ card: entry.target, item, version, token });
        }
        void pumpThumbnails();
      }, { rootMargin: '160px' });
    }
    for (const item of added) {
      const layout = creationPreviewLayout(item.aspectRatio);
      const card = document.createElement('button'); card.type = 'button'; card.className = 'home-work'; card.dataset.assetId = item.assetId;
      card.classList.toggle('home-work-wide', layout.ratio > 1.2);
      card.style.setProperty('--work-ratio', String(layout.ratio)); card.style.setProperty('--work-width', `${layout.width}px`);
      bindAttr(card, 'aria-label', () => t("profile.viewNamedWork", {p0: String(item.prompt || item.title || t("generation.generatedImage")).slice(0, 60)}));
      card.innerHTML = `<span class="home-work-media"><span class="home-image-message">${h("common.loadingImage")}</span></span><span class="home-work-prompt"></span><span class="home-work-meta"></span>`;
      bindText(card.querySelector('.home-work-prompt'),()=>{const summary=Array.from(item.prompt||t('generation.noPrompt'));return summary.length>80?`${summary.slice(0,80).join('')}…`:summary.join('');});
      bindText(card.querySelector('.home-work-meta'), () => `${displayValue(item.aspectRatio) || t("generation.noAspectRatio")} · ${item.resolution || t("generation.noSpecifications")}`);
      if (item.privateContent || item.published) {
        const badge = document.createElement('span'); badge.className = 'home-work-badge';
        badge.innerHTML = `<i data-lucide="${item.privateContent ? 'lock-keyhole' : 'globe'}" aria-hidden="true"></i>`;
        const label=document.createElement('span');bindText(label,()=>item.privateContent?t('generation.privateContent'):t('profile.published'));badge.append(label);
        card.querySelector('.home-work-media').append(badge);
      }
      gallery.append(card);
      if (observer) observer.observe(card); else thumbQueue.push({ card, item, version, token });
    }
    icons(); void pumpThumbnails();
  }

  function appendFollowing(authors) {
    for (const author of authors) {
      const card = document.createElement('button'); card.type = 'button'; card.className = 'home-follow-author'; card.dataset.authorId = author.id;
      const avatar = document.createElement('span'); avatar.className = 'home-follow-avatar';
      if (author.avatarUrl) { const image = document.createElement('img'); image.src = author.avatarUrl; image.alt = ''; avatar.append(image); }
      else bindText(avatar, () => [...author.nickname][0] || t("profile.creatorInitial"));
      const copy = document.createElement('span'); copy.className = 'home-follow-copy'; copy.innerHTML = `<strong></strong><small></small>`; copy.querySelector('strong').textContent = author.nickname; bindText(copy.querySelector('small'), () => author.biography || t("profile.noCreatorBio"));
      card.append(avatar, copy); gallery.append(card);
    }
  }

  async function loadCreations(more = false) {
    if (loading || !state.loggedIn) return;
    const version = generation, token = state.authToken;
    loading = true; gallery.setAttribute('aria-busy', 'true');
    byId('homeLoadMore').disabled = true; bindText(byId('homeLoadMore'), () => t("common.loadingMore"));
    byId('homeGalleryRetry').disabled = true;
    if (!more) status(() => view === 'creations' ? t("profile.loadingCreations") : view === 'liked' ? t("profile.loadingLikes") : view === 'favorites' ? t("profile.loadingFavorites") : view === 'published' ? t("profile.loadingPublished") : t("profile.loadingFollowing"), () => t("common.pleaseWait"));
    try {
      const query = galleryParams(view, timeRange, more ? nextCursor : null);
      const endpoint = view === 'creations' ? `/api/user/profile/creations?${query}` : view === 'following' ? `/api/user/social/following?${query}` : view === 'published' ? `/api/user/social/published?${query}` : `/api/user/social/saved/${view}?${query}`;
      const response = await authorized(endpoint);
      const page = await response.json();
      if (version !== generation || token !== state.authToken || signal.aborted) return;
      if (!Array.isArray(page?.items)) throw new UiError('errors.loadUnavailable');
      const sourceItems = page.items;
      const existing = new Set(items.map(item => item.assetId));
      if (view === 'following') {
        const addedAuthors = sourceItems.filter(item => matchesTime(item) && !items.some(existingAuthor => existingAuthor.id === item.id));
        items.push(...addedAuthors); nextCursor = page.nextCursor; appendFollowing(addedAuthors);
        setText('homeCreationCount', '');
        byId('homeGalleryState').classList.add('hidden'); byId('homeLoadMore').classList.toggle('hidden', !nextCursor); byId('homeGalleryEnd').classList.toggle('hidden', !items.length || Boolean(nextCursor));
        if (!items.length) status(() => t("profile.noFollowing"), () => t("profile.noFollowingHelp"), 'empty');
        return;
      }
      const added = sourceItems.map(item => view === 'creations' ? item : ({ assetId: item.id, taskId: null, sessionId: null, assetIndex: 0, prompt: item.publicPrompt, title: item.title, aspectRatio: item.aspectRatio, resolution: item.resolution, imageCount: item.imageCount,
        quality: item.quality, outputFormat: item.outputFormat, pixelWidth: item.pixelWidth, pixelHeight: item.pixelHeight,
        contentType: item.contentType, createdAt: item.publishedAt, publishedAt: item.publishedAt, privateContent: false, published: true, imageUrl: item.imageUrl, publicImage: true }));
      const unique = added.filter(item => matchesTime(item) && !existing.has(item.assetId)); items.push(...unique); nextCursor = page.nextCursor;
      const loaded = items.length;
      const requireTimeFilter = view === 'creations' && (query.has('from') || query.has('to'));
      setText('homeCreationCount', () => galleryCountText(page, loaded, requireTimeFilter));
      byId('homeGalleryState').classList.add('hidden'); appendCards(unique);
      byId('homeLoadMore').classList.toggle('hidden', !nextCursor);
      byId('homeGalleryEnd').classList.toggle('hidden', !items.length || Boolean(nextCursor));
      if (!items.length) status(() => view === 'creations' ? t("profile.noCreations") : view === 'following' ? t("profile.noFollowing") : view === 'liked' ? t("profile.noLikes") : view === 'published' ? t("profile.noPublished") : t("profile.noFavorites"), () => view === 'creations' ? t("profile.noCreationsHelp") : t("profile.hiddenPublicContent"), 'empty');
    } catch (error) {
      if (version === generation && token === state.authToken) status(() => t("profile.creationsUnavailable"), () => errorText(error) || t("errors.retryLater"), 'error');
    } finally {
      if (version === generation) {
        loading = false; gallery.setAttribute('aria-busy', 'false'); byId('homeGalleryRetry').disabled = false;
        byId('homeLoadMore').disabled = false; bindText(byId('homeLoadMore'), () => t("common.loadMore"));
      }
    }
  }

  function setView(next) {
    if (!['creations', 'liked', 'favorites', 'published', 'following'].includes(next) || view === next) return;
    view = next; clearGallery();
    document.querySelectorAll('[data-home-view]').forEach(button => { const active = button.dataset.homeView === view; button.classList.toggle('active', active); button.setAttribute('aria-selected', String(active)); });
    bindText(byId('homeCreationsLabel'), () => view === 'creations' ? t("profile.myCreations") : view === 'liked' ? t("profile.liked") : view === 'favorites' ? t("profile.favorites") : view === 'published' ? t("profile.publishedInspiration") : t("profile.following"));
    byId('homeGalleryToolbarNote').innerHTML = `<i data-lucide="${view === 'creations' ? 'lock-keyhole' : 'heart'}" aria-hidden="true"></i>${view === 'creations' ? h("profile.privateNewestFirst") : h("profile.privateOfflineHidden")}`;
    icons(); void loadCreations();
  }

  function syncCredits(frozenPoints) {
    if (!state.loggedIn) return;
    bindText(byId('homeAvailablePoints'), () => Number(state.creditsRemaining).toLocaleString(getLocale()));
    if (frozenPoints !== undefined) bindText(byId('homeFrozenPoints'), () => Number(frozenPoints).toLocaleString(getLocale()));
  }

  async function updateAvatar(profile) {
    const version = ++avatarRequest, token = state.authToken;
    if (avatarUrl) { URL.revokeObjectURL(avatarUrl); avatarUrl = null; }
    const target = byId('homeAvatar'); target.querySelector(':scope > img')?.remove();
    target.querySelector(':scope > svg')?.classList.remove('hidden');
    if (!profile.avatarAvailable) return;
    try {
      const response = await authorized('/api/user/auth/profile/avatar'); const blob = await response.blob();
      if (version !== avatarRequest || token !== state.authToken || signal.aborted) return;
      avatarUrl = URL.createObjectURL(blob); const image = document.createElement('img'); image.src = avatarUrl; bindAttr(image, 'alt', () => t("profile.avatar"));
      target.querySelector(':scope > svg')?.classList.add('hidden'); target.prepend(image);
    } catch { /* Keep a usable default avatar if the image is unavailable. */ }
  }

  function setProfile(profile) {
    profileRequest += 1;
    byId('homeNickname').textContent = profile.nickname;
    bindText(byId('homeBiography'), () => profile.biography || t("profile.noBio"));
    bindText(byId('homeJoinedAt'), () => t("profile.joinedAt", {p0: date(profile.createdAt)}));
    state.creditsRemaining = profile.availablePoints; syncCredits(profile.frozenPoints);
    byId('homeAvatar').disabled = false; byId('homeEditProfile').disabled = false;
    byId('homeProfileNotice').classList.add('hidden'); void updateAvatar(profile);
  }

  async function loadProfile() {
    const version = ++profileRequest, token = state.authToken;
    try {
      const response = await authorized('/api/user/auth/profile'); const profile = await response.json();
      if (version !== profileRequest || token !== state.authToken || signal.aborted) return;
      setProfile(profile);
    } catch (error) {
      if (version === profileRequest && token === state.authToken) {
        byId('homeProfileNotice').classList.remove('hidden'); bindText(byId('homeProfileNotice').querySelector('p'), () => errorText(error));
        bindText(byId('homeJoinedAt'), () => t("profile.unavailable"));
      }
    }
  }

  async function enter() {
    clearGallery(); const version = generation;
    await Promise.allSettled([loadProfile(), loadCreations()]);
    if (version !== generation) return;
  }

  async function openDetail(item, trigger) {
    selected = item; detailTrigger = trigger;
    const image = byId('creationDetailImage'); image.removeAttribute('src');
    bindText(byId('creationDetailPrompt'), () => item.prompt || t("common.noRecords"));
    for (const [id, key] of Object.entries({ Ratio: 'ratio', Resolution: 'resolution', Count: 'count', Quality: 'quality', Format: 'outputFormat' })) {
      bindText(byId('creationDetail' + id), () => workSettings(item)[key]);
    }
    bindText(byId('creationDetailCreatedAt'), () => date(item.createdAt, true));
    bindText(byId('creationDetailPixels'), () => t("common.reading"));
    byId('creationDetailError').classList.add('hidden');
    byId('creationDetailCopy').disabled = !item.prompt;
    byId('creationDetailDownload').disabled = true;
    byId('creationDetailTask').classList.toggle('hidden', Boolean(item.publicImage));
    const workStatus = byId('creationDetailStatus'); workStatus.replaceChildren();
    bindText(workStatus, () => item.publicImage ? t("profile.detailPublic") : item.privateContent ? t("profile.detailPrivate") : item.published ? t("profile.detailPublished") : t("profile.detailUnpublished"));
    backdrop.classList.remove('hidden'); document.body.classList.add('home-dialog-open'); byId('creationDetailClose').focus();
    const version = generation, token = state.authToken;
    try {
      const source = await imageUrl(item, version, token);
      if (!source || selected !== item || version !== generation) return;
      image.onload = () => { if (selected === item) bindText(byId('creationDetailPixels'), () => fileDescription(image.naturalWidth, image.naturalHeight, item.contentType)); };
      image.onerror = () => { if (selected === item) { bindText(byId('creationDetailPixels'), () => t("common.noRecords")); bindText(byId('creationDetailError'), () => t("errors.imageDisplay")); byId('creationDetailError').classList.remove('hidden'); byId('creationDetailDownload').disabled = true; } };
      image.src = source; byId('creationDetailDownload').disabled = false;
    } catch (error) {
      if (selected === item) { bindText(byId('creationDetailPixels'), () => t("common.noRecords")); bindText(byId('creationDetailError'), () => errorText(error)); byId('creationDetailError').classList.remove('hidden'); }
    }
  }

  listen(gallery, 'click', event => {
    const authorCard = event.target.closest('[data-author-id]'); if (authorCard) { onOpenAuthor?.(authorCard.dataset.authorId); return; }
    const card = event.target.closest('[data-asset-id]'); if (!card) return;
    const item = items.find(work => work.assetId === card.dataset.assetId); if (item) void openDetail(item, card);
  });
  document.querySelectorAll('[data-home-view]').forEach(button => listen(button, 'click', () => setView(button.dataset.homeView)));
  listen(byId('homeProfileRetry'), 'click', async () => { byId('homeProfileRetry').disabled = true; try { await loadProfile(); } finally { byId('homeProfileRetry').disabled = false; } });
  listen(byId('homeGalleryRetry'), 'click', () => { void loadCreations(items.length > 0); });
  listen(byId('homeLoadMore'), 'click', () => { void loadCreations(true); });
  listen(byId('homeEditProfile'), 'click', event => onEditProfile(event.currentTarget, 'identity'));
  listen(byId('homeAvatar'), 'click', event => onEditProfile(event.currentTarget, 'avatar'));
  listen(byId('creationDetailClose'), 'click', () => closeDetail());
  listen(backdrop, 'click', event => { if (event.target === backdrop) closeDetail(); });
  listen(byId('creationDetailCopy'), 'click', async () => {
    if (!selected?.prompt) return;
    try { await navigator.clipboard.writeText(selected.prompt); showToast(() => t("generation.promptCopied")); }
    catch { showToast(() => t("errors.copyPrompt")); }
  });
  listen(byId('creationDetailDownload'), 'click', () => {
    const source = selected && urls.get(selected.assetId); if (!source) return;
    downloadWork(source, 'dream-' + selected.assetId, selected.contentType);
  });
  listen(byId('creationDetailTask'), 'click', async () => {
    const item = selected; if (!item) return; closeDetail(false); await onOpenTask(item);
  });
  listen(document, 'keydown', event => {
    if (backdrop.classList.contains('hidden')) return;
    if (event.key === 'Escape') { event.preventDefault(); event.stopImmediatePropagation(); closeDetail(); }
    if (event.key === 'Tab') {
      const nodes = [...backdrop.querySelectorAll('button:not(:disabled), [tabindex="0"]')]; const first = nodes[0], last = nodes[nodes.length - 1];
      if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last?.focus(); }
      else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first?.focus(); }
    }
  });

  function leave() { closeDetail(false); clearGallery(); }
  function reset() {
    leave(); profileRequest += 1; avatarRequest += 1;
    if (avatarUrl) { URL.revokeObjectURL(avatarUrl); avatarUrl = null; }
    byId('homeAvatar').querySelector(':scope > img')?.remove(); byId('homeAvatar').querySelector(':scope > svg')?.classList.remove('hidden');
    byId('homeAvatar').disabled = true; byId('homeEditProfile').disabled = true;
    for (const id of ['homeBiography', 'homeJoinedAt']) byId(id).textContent = '';
    bindText(byId('homeNickname'), () => t("profile.title"));
    byId('homeAvailablePoints').textContent = '—'; byId('homeFrozenPoints').textContent = '—';
  }
  signal.addEventListener('abort', () => { layoutObserver?.disconnect(); timePicker.destroy(); reset(); }, { once: true });
  return { enter, leave, reset, setProfile, refreshProfile: loadProfile, syncCredits };
}
