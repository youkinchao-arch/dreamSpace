import { clipTrigger, publicClipUrl } from './video-player.js';
import { renderArtworkTags } from './artwork-tags.js';
import { artworkTitle, workSettings, fileDescription, imageMime, downloadWork } from './work-image.js';
import { errorText, t, h, bindText, bindAttr, getLocale, onLocaleChange, formatDate, formatNumber, displayValue, UiError } from './i18n.js';
import { mountAccountPicker, renderCredits, reservationWatch } from './account-center.js';

// Personal images are owner-only. Public author pages use their own API.
export const defaultGalleryRange = Object.freeze({ from: '', to: '', preset: 'all' });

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

export function mountPersonalHome({ clips, state, request, signal, showToast, refreshBalance, onEditProfile, onOpenTask, onOpenAuthor, onSelectTag, onUnauthorized }) {
  const byId = id => document.getElementById(id);
  const setCount = read => bindText(byId('gallery-' + view).querySelector('.view-count'), read);
  const gallery = byId('homeGallery');
  const backdrop = byId('creationDetailBackdrop');
  const urls = new Map();
  const imageRequests = new Map();
  let items = [], nextCursor = null, generation = 0, profileRequest = 0, avatarRequest = 0, view = 'creations';
  let timeRange = defaultGalleryRange;
  let selected = null, detailTrigger = null, avatarUrl = null, loading = false, observer = null;
  let thumbQueue = [], runningThumbs = 0;
  let refreshPending = false, retryMore = false;
  let galleryController = new AbortController();
  const fitGallery = () => gallery.style.setProperty('--work-scale', String(Math.max(.8, Math.min(1, (gallery.clientWidth - 42) / 656))));
  const layoutObserver = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(fitGallery);
  layoutObserver?.observe(gallery);
  fitGallery();
  const icons = () => { if (window.lucide) window.lucide.createIcons(); };
  const listen = (node, event, action) => node.addEventListener(event, action, { signal });
  const timePicker = mountAccountPicker(byId('homeTimeFilter'), {
    mode: 'date-range', locale: getLocale().startsWith('en') ? 'en' : 'zh',
    ...timeRange, presets: ['today', '3d', '7d', 'month', 'all'],
    onApply: range => {
      timeRange = { from: range.from, to: range.to };
      clearGallery(); void loadCreations();
    }
  });
  onLocaleChange(locale => timePicker.setLocale(locale.startsWith('en') ? 'en' : 'zh'), signal);
  const authorized = async (url, options = {}) => {
    const token = state.authToken;
    const response = await request(url, { ...options, cache: 'no-store', headers: { ...options.headers, Authorization: `Bearer ${token}` } });
    if (response.status === 401 || response.status === 403) { if (state.authToken === token) onUnauthorized(); throw new UiError("errors.sessionExpiredPeriod"); }
    if (!response.ok) throw new UiError("errors.loadUnavailable");
    return response;
  };
  const date = (value, time = false) => value && Number.isFinite(Date.parse(value))
    ? formatDate(value, time ? {hour:'2-digit',minute:'2-digit',second:'2-digit'} : {}) : t("common.noRecords");

  function clearGallery() {
    generation += 1;
    galleryController.abort();
    galleryController = new AbortController();
    observer?.disconnect(); observer = null; thumbQueue = [];
    urls.forEach(url => URL.revokeObjectURL(url)); urls.clear(); imageRequests.clear();
    items = []; nextCursor = null; loading = false;
    refreshPending = retryMore = false;
    gallery.replaceChildren(); gallery.setAttribute('aria-busy', 'false');
    byId('homeLoadMore').classList.add('hidden'); byId('homeGalleryEnd').classList.add('hidden');
    setCount(() => '');
  }

  function closeDetail(restoreFocus = true) {
    clips?.close();
    selected = null; backdrop.classList.add('hidden');
    byId('creationArtworkTitle').textContent = '';
    renderArtworkTags(byId('creationDetailTags'), {});
    const image = byId('creationDetailImage');
    image.onload = image.onerror = null;
    image.removeAttribute('src');
    for (const field of ['Prompt', 'Ratio', 'Resolution', 'Count', 'Quality', 'Format', 'CreatedAt', 'Pixels', 'Status', 'Error']) {
      bindText(byId('creationDetail' + field), () => '');
    }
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
      const options = { signal: galleryController.signal, cache: 'no-store' };
      const response = item.publicImage ? await request(item.imageUrl, options)
        : await authorized('/api/user/generation/assets/' + item.assetId + (item.mediaType==='video'?'/cover':'/download'), options);
      if (!response.ok) throw new UiError('errors.imageDisplay');
      const blob = await response.blob();
      const mime = await imageMime(blob);
      if (version !== generation || token !== state.authToken || signal.aborted) return null;
      if(item.mediaType!=='video')item.contentType = mime;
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
          const image = document.createElement('img'); image.src = source; bindAttr(image, 'alt', () => t(item.mediaType==='video'?'video.preview':"profile.generatedImage")); image.decoding = 'async';
          image.addEventListener('load', () => card.querySelector('.home-image-message')?.classList.add('hidden'), { once: true });
          image.addEventListener('error', () => { image.remove(); const message = card.querySelector('.home-image-message'); if (message) { bindText(message, () => t("common.imageUnavailable")); message.classList.remove('hidden'); } }, { once: true });
          card.querySelector('.home-work-media').append(image);
        } catch {
          const message = card.querySelector('.home-image-message'); if (message && card.isConnected) bindText(message, () => t("common.imageUnavailable"));
        } finally { runningThumbs -= 1; void pumpThumbnails(); }
      })();
    }
  }

  function appendCards(added, before = null) {
    const version = generation, token = state.authToken;
    if (!observer && typeof IntersectionObserver !== 'undefined') {
      observer = new IntersectionObserver(entries => {
        if (version !== generation || token !== state.authToken) return;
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
      const clip=item.mediaType==='video';
      const card = document.createElement(clip?'div':'button');
      if (!clip) card.type = 'button';
      card.className = 'home-work'; card.dataset.assetId = item.assetId;
      card.classList.toggle('home-work-wide', layout.ratio > 1.2);
      card.style.setProperty('--work-ratio', String(layout.ratio)); card.style.setProperty('--work-width', `${layout.width}px`);
      card.innerHTML = `<span class="home-work-media"><span class="home-image-message">${h("common.loadingImage")}</span></span><span class="home-work-prompt"></span><span class="home-work-meta"></span>`;
      bindText(card.querySelector('.home-work-prompt'),()=>{const summary=Array.from(item.prompt||t('generation.noPrompt'));return summary.length>80?`${summary.slice(0,80).join('')}…`:summary.join('');});
      bindText(card.querySelector('.home-work-meta'), () => (item.mediaType==='video' ? t('video.type')+' · '+t('video.seconds',{p0:item.durationSeconds})+' · ' : '') + `${displayValue(item.aspectRatio) || t("generation.noAspectRatio")} · ${item.resolution || t("generation.noSpecifications")}`);
      if (item.privateContent || item.published) {
        const badge = document.createElement('span'); badge.className = 'home-work-badge';
        badge.innerHTML = `<i data-lucide="${item.privateContent ? 'lock-keyhole' : 'globe'}" aria-hidden="true"></i>`;
        const label=document.createElement('span');bindText(label,()=>item.privateContent?t('generation.privateContent'):t('profile.published'));badge.append(label);
        card.querySelector('.home-work-media').append(badge);
      }
      const trigger=clip ? clipTrigger(card.querySelector('.home-work-media'),item,clips) : card;
      bindAttr(trigger,'aria-label',()=>t("profile.viewNamedWork",{p0:String(item.prompt || item.title || t(clip?'video.type':'generation.generatedImage')).slice(0,60)}));
      gallery.insertBefore(card, before);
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

  // A task can finish while the owner is reading an earlier page. Fetch the
  // newest page only, retaining the existing cards, detail and pagination cursor.
  function refreshCreations() {
    if (!state.loggedIn || view !== 'creations') return;
    refreshPending = true;
    if (!loading && state.page === 'profile') void loadCreations();
  }

  async function loadCreations(more = false) {
    if (loading || !state.loggedIn) return;
    const version = generation, token = state.authToken;
    const refreshing = !more && items.length > 0;
    if (!more) refreshPending = false;
    retryMore = more;
    loading = true; gallery.setAttribute('aria-busy', 'true');
    byId('homeLoadMore').disabled = true; bindText(byId('homeLoadMore'), () => t("common.loadingMore"));
    byId('homeGalleryRetry').disabled = true;
    if (!more && !refreshing) status(() => view === 'creations' ? t("profile.loadingCreations") : view === 'liked' ? t("profile.loadingLikes") : view === 'favorites' ? t("profile.loadingFavorites") : view === 'published' ? t("profile.loadingPublished") : t("profile.loadingFollowing"), () => t("common.pleaseWait"));
    try {
      const query = galleryParams(view, timeRange, more ? nextCursor : null);
      const endpoint = view === 'creations' ? `/api/user/profile/creations?${query}` : view === 'following' ? `/api/user/social/following?${query}` : view === 'published' ? `/api/user/social/published?${query}` : `/api/user/social/saved/${view}?${query}`;
      const response = await authorized(endpoint, { signal: galleryController.signal });
      const page = await response.json();
      if (version !== generation || token !== state.authToken || signal.aborted) return;
      if (!Array.isArray(page?.items)) throw new UiError('errors.loadUnavailable');
      const sourceItems = page.items;
      const existing = new Set(items.map(item => item.assetId));
      if (view === 'following') {
        const addedAuthors = sourceItems.filter(item => matchesTime(item) && !items.some(existingAuthor => existingAuthor.id === item.id));
        // The API pages by descending follow time. Do not claim an empty result
        // before the page containing the selected range has been reached.
        const last = Date.parse(sourceItems.at(-1)?.followedAt);
        const pastStart = timeRange.from && last < new Date(timeRange.from + 'T00:00:00').getTime();
        items.push(...addedAuthors);
        nextCursor = pastStart ? null : page.nextCursor;
        appendFollowing(addedAuthors);
        setCount(() => '');
        byId('homeGalleryState').classList.add('hidden'); byId('homeLoadMore').classList.toggle('hidden', !nextCursor); byId('homeGalleryEnd').classList.toggle('hidden', !items.length || Boolean(nextCursor));
        if (!items.length && nextCursor) status(() => t('account.moreAuthors'), () => t('account.moreAuthorsHint'), 'more');
        else if (!items.length) {
          status(() => t('profile.noFollowing'), () => t('profile.noFollowingHelp'), 'empty');
          byId('homeStartCreating').classList.add('hidden');
        }
        return;
      }
      const added = sourceItems.map(item => view === 'creations' ? item : ({ assetId: item.id, taskId: null, sessionId: null, assetIndex: 0, prompt: item.publicPrompt, title: item.title, aspectRatio: item.aspectRatio, resolution: item.resolution, imageCount: item.imageCount,
        modelId: item.modelId, modelName: item.modelName, mediaType:item.mediaType,
        videoUrl:publicClipUrl(item.id,item.videoUrl),durationSeconds:item.durationSeconds,videoMode:item.videoMode,
        quality: item.quality, outputFormat: item.outputFormat, pixelWidth: item.pixelWidth, pixelHeight: item.pixelHeight,
        tags: item.tags, aiTags: item.aiTags,
        contentType: item.contentType, createdAt: item.publishedAt, publishedAt: item.publishedAt, privateContent: false, published: true, imageUrl: item.imageUrl, publicImage: true }));
      const unique = added.filter(item => matchesTime(item) && !existing.has(item.assetId));
      const before = refreshing ? gallery.firstElementChild : null;
      if (refreshing) {
        const fresh = new Map(added.map(item => [item.assetId, item]));
        for (const item of items) {
          const update = fresh.get(item.assetId);
          if (!update) continue;
          item.title = update.title;
          item.tags = update.tags;
          item.aiTags = update.aiTags;
          if (item === selected) showMetadata(item);
        }
        items.unshift(...unique);
        // If an entire page arrived in between, keep a path to any intervening rows.
        if (page.nextCursor && !added.some(item => existing.has(item.assetId))) nextCursor = page.nextCursor;
      } else {
        items.push(...unique);
        nextCursor = page.nextCursor;
      }
      const loaded = items.length;
      const requireTimeFilter = view === 'creations' && (query.has('from') || query.has('to'));
      const counted = { ...page, nextCursor };
      setCount(() => galleryCountText(counted, loaded, requireTimeFilter));
      byId('homeGalleryState').classList.add('hidden'); appendCards(unique, before);
      byId('homeLoadMore').classList.toggle('hidden', !nextCursor);
      byId('homeGalleryEnd').classList.toggle('hidden', !items.length || Boolean(nextCursor));
      if (!items.length) status(() => view === 'creations' ? t("profile.noCreations") : view === 'following' ? t("profile.noFollowing") : view === 'liked' ? t("profile.noLikes") : view === 'published' ? t("profile.noPublished") : t("profile.noFavorites"), () => view === 'creations' ? t("profile.noCreationsHelp") : t("profile.hiddenPublicContent"), 'empty');
    } catch (error) {
      if (version === generation && token === state.authToken) {
        byId('homeLoadMore').classList.add('hidden');
        status(() => t("profile.creationsUnavailable"), () => errorText(error) || t("errors.retryLater"), 'error');
      }
    } finally {
      if (version === generation) {
        loading = false; gallery.setAttribute('aria-busy', 'false'); byId('homeGalleryRetry').disabled = false;
        byId('homeLoadMore').disabled = false; bindText(byId('homeLoadMore'), () => t("common.loadMore"));
        if (refreshPending && state.page === 'profile') void loadCreations();
      }
    }
  }

  function setView(next) {
    if (!['creations', 'liked', 'favorites', 'published', 'following'].includes(next) || view === next) return;
    clearGallery();
    view = next;
    syncView();
    const tab = byId('gallery-' + view);
    tab.scrollIntoView({ inline: 'nearest', block: 'nearest' });
    void loadCreations();
  }

  function syncView() {
    gallery.classList.toggle('is-following', view === 'following');
    document.querySelectorAll('[data-home-view]').forEach(button => {
      const active = button.dataset.homeView === view;
      button.setAttribute('aria-selected', String(active));
      button.tabIndex = active ? 0 : -1;
      if (active) button.querySelector('.view-count').id = 'homeCreationCount';
      else button.querySelector('.view-count').removeAttribute('id');
    });
    byId('galleryPanel').setAttribute('aria-labelledby', 'gallery-' + view);
    const note = byId('homeGalleryToolbarNote');
    note.classList.toggle('hidden', view === 'following');
    note.innerHTML = '<i data-lucide="lock-keyhole" aria-hidden="true"></i>' +
      h(view === 'creations' ? 'account.activityHint' : 'profile.privateOfflineHidden');
    icons();
  }

  const reservations = reservationWatch({
    state,
    read: async () => (await authorized('/api/user/auth/profile')).json(),
    onChange() {
      refreshCreations();
      void refreshBalance();
    }
  });
  listen(document, 'visibilitychange', reservations.sync);

  function syncCredits() {
    renderCredits(state);
    reservations.sync();
  }

  // Navigation, the editor and the profile share the same private object URL.
  function paintAvatar(url) {
    const previous = avatarUrl;
    avatarUrl = url;
    for (const target of [byId('homeAvatar'), byId('profileAvatar'), ...document.querySelectorAll('.nav-identity')]) {
      target.querySelector(':scope > img')?.remove();
      target.querySelector(':scope > :is(i,svg)')?.classList.toggle('hidden', Boolean(url));
      if (!url) continue;
      const image = document.createElement('img');
      image.alt = '';
      image.addEventListener('error', () => { if (avatarUrl === url) paintAvatar(null); }, { once: true });
      image.src = url;
      target.prepend(image);
    }
    if (previous && previous !== url) URL.revokeObjectURL(previous);
  }

  function syncNavigation() {
    const key = state.loggedIn ? 'profile.title' : 'auth.signIn';
    for (const button of document.querySelectorAll('[data-profile-trigger]')) {
      const target = button.querySelector('.nav-identity');
      const icon = state.loggedIn ? 'user-round' : 'log-in';
      if (target.dataset.icon !== icon) {
        target.dataset.icon = icon;
        target.innerHTML = '<i data-lucide="' + icon + '"></i>';
      }
      button.setAttribute('aria-label', t(key));
      button.dataset.tooltip = t(key);
      button.classList.toggle('logged-in', state.loggedIn);
    }
    byId('mobileAccountLabel').textContent = t(state.loggedIn ? 'navigation.account' : 'auth.signIn');
    icons();
  }

  async function updateAvatar(available, force) {
    const version = ++avatarRequest, token = state.authToken;
    if (!available) { paintAvatar(null); return; }
    if (avatarUrl && !force) return;
    try {
      const response = await authorized('/api/user/auth/profile/avatar');
      const blob = await response.blob();
      if (version !== avatarRequest || token !== state.authToken || signal.aborted) return;
      paintAvatar(URL.createObjectURL(blob));
    } catch {
      if (version === avatarRequest && token === state.authToken) paintAvatar(null);
    }
  }

  let identityReady = false;
  let profilePending = null;
  function setProfile(profile, { refreshAvatar = false } = {}) {
    profileRequest += 1;
    identityReady = true;
    bindText(byId('homeNickname'), () => profile.nickname || t('profile.title'));
    bindText(byId('homeBiography'), () => profile.biography || t('profile.noBio'));
    bindText(byId('homeJoinedAt'), () => t('profile.joinedAt', { p0: date(profile.createdAt) }));
    state.frozenPoints = profile.availablePoints === state.creditsRemaining ? profile.frozenPoints : null;
    syncCredits();
    byId('homeAvatar').disabled = false;
    byId('homeEditProfile').disabled = false;
    byId('homeProfileNotice').classList.add('hidden');
    void updateAvatar(profile.avatarAvailable, refreshAvatar);
  }

  function loadProfile({ force = false } = {}) {
    if (!state.loggedIn) return;
    if (!force && profilePending) return profilePending;
    const version = ++profileRequest, token = state.authToken;
    const pending = (async () => {
      try {
        const response = await authorized('/api/user/auth/profile');
        const profile = await response.json();
        if (version !== profileRequest || token !== state.authToken || signal.aborted) return;
        setProfile(profile);
      } catch (error) {
        if (version === profileRequest && token === state.authToken) {
          byId('homeProfileNotice').classList.remove('hidden');
          bindText(byId('homeProfileNotice').querySelector('p'), () => errorText(error));
          if (!identityReady) bindText(byId('homeJoinedAt'), () => t('profile.unavailable'));
        }
      } finally {
        if (pending === profilePending) profilePending = null;
      }
    })();
    profilePending = pending;
    return pending;
  }

  function enter() {
    syncView();
    if (!identityReady) void loadProfile();
    if (!loading && (refreshPending || !items.length)) void loadCreations();
  }

  function showMetadata(item) {
    byId('creationArtworkTitle').textContent = artworkTitle(item);
    renderArtworkTags(byId('creationDetailTags'), item, onSelectTag && (tag => {
      closeDetail(false);
      onSelectTag(tag);
    }));
  }

  async function openDetail(item, trigger) {
    clips.stopPreview();
    selected = item; detailTrigger = trigger.querySelector('.clip-trigger') || trigger;
    const clip=item.mediaType==='video';
    backdrop.classList.toggle('is-clip',clip);
    const image = byId('creationDetailImage'); image.removeAttribute('src');
    showMetadata(item);
    bindText(byId('creationDetailPrompt'), () => item.prompt || t("common.noRecords"));
    bindText(byId('creationDetailModel'), () => item.modelName || t('generation.historicModel'));
    const billed = !item.publicImage && Number.isSafeInteger(item.taskChargedPoints);
    byId('creationDetailBilling').classList.toggle('hidden', !billed);
    bindText(byId('creationDetailCharge'), () => billed ? t('generation.pointsValue', {p0:item.taskChargedPoints}) : '');
    for (const [id, key] of Object.entries({ Ratio: 'ratio', Resolution: 'resolution', Count: 'count', Quality: 'quality', Format: 'outputFormat' })) {
      bindText(byId('creationDetail' + id), () => clip ? ({
        Ratio:item.aspectRatio,Resolution:item.resolution,Count:t('video.seconds',{p0:item.durationSeconds}),
        Quality:t('video.mode.'+item.videoMode),Format:'MP4'
      })[id] : workSettings(item)[key]);
    }
    bindText(byId('creationDetailCreatedAt'), () => date(item.createdAt, true));
    bindText(byId('creationDetailPixels'), () => t("common.reading"));
    byId('creationDetailError').classList.add('hidden');
    byId('creationDetailCopy').disabled = !item.prompt;
    byId('creationDetailDownload').disabled = !clip;
    byId('creationDetailTask').classList.toggle('hidden', Boolean(item.publicImage));
    const workStatus = byId('creationDetailStatus'); workStatus.replaceChildren();
    bindText(workStatus, () => item.publicImage ? t("profile.detailPublic") : item.privateContent ? t("profile.detailPrivate") : item.published ? t("profile.detailPublished") : t("profile.detailUnpublished"));
    backdrop.classList.remove('hidden'); document.body.classList.add('home-dialog-open'); byId('creationDetailClose').focus();
    const version = generation, token = state.authToken;
    try {
      const source = await imageUrl(item, version, token);
      if (!source || selected !== item || version !== generation) return;
      image.onload = () => { if (selected === item) bindText(byId('creationDetailPixels'), () => clip?item.pixelWidth+' × '+item.pixelHeight:fileDescription(image.naturalWidth, image.naturalHeight, item.contentType)); };
      image.onerror = () => { if (selected === item) { bindText(byId('creationDetailPixels'), () => t("common.noRecords")); bindText(byId('creationDetailError'), () => t("errors.imageDisplay")); byId('creationDetailError').classList.remove('hidden'); byId('creationDetailDownload').disabled = !clip; } };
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
  listen(byId('homeGalleryRetry'), 'click', () => { void loadCreations(retryMore); });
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
  listen(byId('creationDetailPlay'), 'click', () => {
    if(selected?.mediaType==='video')clips.open(selected.assetId,selected.byteSize,false,selected.videoUrl);
  });
  listen(byId('creationDetailDownload'), 'click', () => {
    if(selected?.mediaType==='video')return clips.open(selected.assetId,selected.byteSize,true,selected.videoUrl);
    const source = selected && urls.get(selected.assetId); if (!source) return;
    downloadWork(source, 'dream-' + selected.assetId, selected.contentType);
  });
  listen(byId('creationDetailTask'), 'click', async () => {
    const item = selected; if (!item) return; closeDetail(false); await onOpenTask(item);
  });
  listen(document, 'keydown', event => {
    if (backdrop.classList.contains('hidden') || document.querySelector('dialog.clip-player[open]')) return;
    if (event.key === 'Escape') { event.preventDefault(); event.stopImmediatePropagation(); closeDetail(); }
    if (event.key === 'Tab') {
      const nodes = [...backdrop.querySelectorAll('button:not(:disabled), [tabindex="0"]')].filter(el=>el.getClientRects().length); const first = nodes[0], last = nodes[nodes.length - 1];
      if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last?.focus(); }
      else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first?.focus(); }
    }
  });

  function leave() { reservations.stop(); closeDetail(false); clearGallery(); }
  // A reload can otherwise start another queued thumbnail during teardown.
  listen(window, 'pagehide', () => { if (state.loggedIn) leave(); });
  listen(window, 'pageshow', event => {
    if (event.persisted && state.loggedIn && state.page === 'profile') enter();
  });
  function reset() {
    leave();
    profileRequest += 1;
    avatarRequest += 1;
    profilePending = null;
    identityReady = false;
    paintAvatar(null);
    view = 'creations';
    timeRange = defaultGalleryRange;
    timePicker.setRange(timeRange);
    byId('homeAvatar').disabled = true;
    byId('homeEditProfile').disabled = true;
    byId('homeProfileNotice').classList.add('hidden');
    for (const id of ['homeBiography', 'homeJoinedAt']) bindText(byId(id), () => '');
    bindText(byId('homeNickname'), () => t('profile.title'));
    state.creditsRemaining = state.creditsTotal = state.frozenPoints = null;
    syncCredits();
  }
  signal.addEventListener('abort', () => { layoutObserver?.disconnect(); reset(); timePicker.destroy(); }, { once: true });
  return { enter, leave, reset, setProfile, refreshCreations, refreshProfile: loadProfile, syncCredits, syncNavigation };
}
