<script setup lang="ts">
import SliderChallenge from './SliderChallenge.vue';
import ArtworkShare from './ArtworkShare.vue';
import RewardActions from './RewardActions.vue';
import AccountCenter from './AccountCenter.vue';
import MobileConversations from './MobileConversations.vue';
import WorkspaceToolbar from './WorkspaceToolbar.vue';
import { provideWorkspace, ToolIcon } from './workspace';
import { ChevronDown, MessageCircle, SquarePen, X } from 'lucide';
import { useI18n } from 'vue-i18n';
import { onMounted, onUnmounted, ref } from 'vue';
import { mountUserInterface } from './user-interface.js';

const { t } = useI18n({useScope:'global'});
provideWorkspace();
const slider = ref<InstanceType<typeof SliderChallenge>>();
const artworkShare = ref<InstanceType<typeof ArtworkShare>>();
const rewards = ref<InstanceType<typeof RewardActions>>();
const conversations = ref<InstanceType<typeof MobileConversations>>();
let dispose: (() => void) | undefined;
onMounted(() => { dispose = mountUserInterface(conversations.value!, slider.value!, artworkShare.value!, rewards.value!); });
onUnmounted(() => { dispose?.(); });
</script>

<template>
<div class="app" id="app">
    <nav class="primary-nav" id="primaryNav" :aria-label="t('navigation.main')">
      <button class="brand-mark" type="button" :aria-label="t('navigation.backToExplore')" data-route="inspiration"></button>
      <div class="nav-stack">
        <button class="nav-btn active" type="button" data-route="inspiration"><i data-lucide="house" aria-hidden="true"></i><span>{{ t('navigation.explore') }}</span></button>
        <button class="nav-btn" type="button" data-route="generate"><i data-lucide="sparkles" aria-hidden="true"></i><span>{{ t('navigation.create') }}</span></button>
        <button class="nav-btn mobile-only" id="mobileAccount" type="button" data-route="profile" data-profile-trigger>
          <span class="nav-identity" aria-hidden="true" v-once><i data-lucide="log-in"></i></span>
          <span id="mobileAccountLabel" v-once>{{ t('auth.signIn') }}</span>
        </button>
      </div>
      <div class="nav-spacer"></div>
      <div class="desktop-dock">
        <button class="dock-icon dock-tooltip" id="announcementButton" type="button" :aria-label="t('common.notifications')" :data-tooltip="t('common.notifications')"><i data-lucide="bell" aria-hidden="true"></i><span class="announcement-badge hidden" id="announcementBadge" :aria-label="t('common.unreadAnnouncements')"></span></button>
        <div class="dock-divider"></div>
        <button class="account-avatar dock-tooltip" id="accountMenuButton" type="button" data-route="profile" data-profile-trigger
          :aria-label="t('auth.signIn')" :data-tooltip="t('auth.signIn')" v-once>
          <span class="nav-identity" aria-hidden="true"><i data-lucide="log-in"></i></span>
        </button>
      </div>
    </nav>
    <div class="legal-backdrop hidden" id="announcementBackdrop" role="dialog" aria-modal="true" :aria-label="t('announcements.title')"><section class="legal-dialog credit-history-dialog"><header class="legal-header"><h2>{{ t('announcements.title') }}</h2><button class="icon-btn" id="announcementClose" type="button" :aria-label="t('common.close')"><i data-lucide="x" aria-hidden="true"></i></button></header><div class="legal-content" id="announcementContent"><p>{{ t('common.loading') }}</p></div></section></div>
    <div class="legal-backdrop hidden" id="profileBackdrop" role="dialog" aria-modal="true" aria-labelledby="profileTitle"><section class="legal-dialog profile-dialog"><header class="legal-header"><h2 id="profileTitle">{{ t('profile.editTitle') }}</h2><button class="icon-btn" id="profileClose" type="button" :aria-label="t('common.close')"><i data-lucide="x" aria-hidden="true"></i></button></header><div class="legal-content profile-content" id="profileContent"><p id="profileLoading">{{ t('profile.loading') }}</p><div class="hidden" id="profileDetails"><section class="profile-identity"><div class="profile-avatar" id="profileAvatar" :aria-label="t('profile.currentAvatar')"><i data-lucide="user-round" aria-hidden="true"></i></div><div class="profile-avatar-actions"><strong>{{ t('profile.avatarShort') }}</strong><span>{{ t('profile.avatarHint') }}</span><div><button class="action-btn" id="profileAvatarChoose" type="button" v-once><i data-lucide="image-plus" aria-hidden="true"></i><span data-message="profile.changeAvatar">{{ t('profile.changeAvatar') }}</span></button><button class="action-btn hidden" id="profileAvatarReset" type="button">{{ t('profile.restoreDefault') }}</button></div><input class="hidden" id="profileAvatarInput" type="file" accept="image/png,image/jpeg"></div></section><form novalidate class="profile-identity-form" id="profileIdentityForm"><h3>{{ t('profile.publicIdentity') }}</h3><p class="profile-form-hint">{{ t('profile.publicIdentityHelp') }}</p><label>{{ t('profile.nickname') }}<input class="input" id="profileNickname" type="text" maxlength="48" autocomplete="nickname" required aria-describedby="profileNicknameHint"><small id="profileNicknameHint">{{ t('profile.nicknameHint') }}</small></label><label>{{ t('profile.bio') }}<textarea class="input" id="profileBiography" rows="3" maxlength="240" :placeholder="t('profile.bioPlaceholder')" aria-describedby="profileBiographyHint"></textarea><small id="profileBiographyHint">{{ t('profile.bioHint') }}</small></label><p class="form-error" id="profileIdentityMessage" role="status" aria-live="polite"></p><button class="action-btn primary" id="profileIdentitySubmit" type="submit">{{ t('profile.save') }}</button></form><dl class="profile-facts"><div><dt>{{ t('auth.email') }}</dt><dd id="profileEmail" v-once>—</dd></div><div><dt>{{ t('account.status') }}</dt><dd id="profileStatus" v-once>—</dd></div><div><dt>{{ t('profile.joined') }}</dt><dd id="profileCreatedAt" v-once>—</dd></div></dl>
        <section class="profile-email-panel hidden" id="emailLinkPanel" aria-labelledby="emailLinkTitle">
          <div class="profile-email-intro">
            <div>
              <h3 id="emailLinkTitle">{{ t('profile.wechatLogin') }}</h3>
              <p class="profile-form-hint">{{ t('profile.emailOptional') }}</p>
            </div>
            <button class="action-btn" id="emailLinkOpen" type="button" aria-expanded="false" aria-controls="emailLinkForm">{{ t('profile.linkEmail') }}</button>
          </div>
          <form novalidate class="profile-password-form hidden" id="emailLinkForm">
            <label>{{ t('auth.email') }}
              <input class="input" id="emailLinkAddress" type="email" autocomplete="email" inputmode="email" maxlength="320" required aria-describedby="emailLinkMessage">
            </label>
            <div>
              <label for="emailLinkCode">{{ t('auth.emailCode') }}</label>
              <div class="code-row">
                <input class="input" id="emailLinkCode" type="text" inputmode="numeric" maxlength="6" autocomplete="one-time-code" required aria-describedby="emailLinkMessage">
                <button class="action-btn code-btn" id="emailLinkSend" type="button" v-once>{{ t('auth.sendCode') }}</button>
              </div>
            </div>
            <label>{{ t('auth.setPassword') }}
              <input class="input" id="emailLinkPassword" type="password" autocomplete="new-password" minlength="8" maxlength="72" required aria-describedby="emailLinkMessage">
              <small>{{ t('auth.passwordHint') }}</small>
            </label>
            <label>{{ t('auth.confirmPassword') }}
              <input class="input" id="emailLinkConfirm" type="password" autocomplete="new-password" minlength="8" maxlength="72" required aria-describedby="emailLinkMessage">
            </label>
            <small>{{ t('profile.emailCodeHint') }}</small>
            <p class="form-error" id="emailLinkMessage" role="status" aria-live="polite" tabindex="-1" v-once></p>
            <div class="profile-email-actions">
              <button class="action-btn primary" id="emailLinkSubmit" type="submit">{{ t('profile.linkEmail') }}</button>
              <button class="action-btn" id="emailLinkCancel" type="button">{{ t('common.cancel') }}</button>
            </div>
          </form>
        </section>
        <form novalidate class="profile-password-form" id="profilePasswordForm"><h3>{{ t('auth.changePassword') }}</h3><label>{{ t('auth.currentPassword') }}<input class="input" id="profileCurrentPassword" type="password" autocomplete="current-password" required></label><label>{{ t('auth.newPassword') }}<input class="input" id="profileNewPassword" type="password" autocomplete="new-password" minlength="8" maxlength="72" required><small>{{ t('auth.passwordHint') }}</small></label><label>{{ t('auth.confirmPassword') }}<input class="input" id="profileConfirmPassword" type="password" autocomplete="new-password" minlength="8" maxlength="72" required></label><p class="form-error" id="profilePasswordMessage" role="alert" aria-live="polite"></p><button class="action-btn primary" id="profilePasswordSubmit" type="submit">{{ t('auth.updatePassword') }}</button></form>
        <section class="profile-preferences" :aria-label="t('account.watermark')">
          <label class="account-tool"><i data-lucide="badge-check" aria-hidden="true"></i>{{ t('account.watermark') }}<input class="theme-switch" id="watermarkSwitch" type="checkbox" checked></label>
          <small>{{ t('account.version') }} v0.1</small>
        </section>
      </div></div></section></div>

    <main class="page" id="inspirationPage">
      <header class="toolbar">
        <div class="inspiration-toolbar-controls">
          <nav class="inspiration-categories" id="inspirationCategories" :aria-label="t('explore.categories')">
            <button class="inspiration-category active" type="button" data-category="recommended" aria-pressed="true">{{ t('explore.recommended') }}</button>
            <button class="inspiration-category" type="button" data-category="design" aria-pressed="false">{{ t('explore.design') }}</button>
            <button class="inspiration-category" type="button" data-category="portrait" aria-pressed="false">{{ t('explore.portrait') }}</button>
            <button class="inspiration-category" type="button" data-category="anime" aria-pressed="false">{{ t('explore.anime') }}</button>
            <button class="inspiration-category" type="button" data-category="photography" aria-pressed="false">{{ t('explore.photography') }}</button>
            <button class="inspiration-category" type="button" data-category="illustration" aria-pressed="false">{{ t('explore.illustration') }}</button>
          </nav>
          <div class="search-wrap">
            <i data-lucide="search" aria-hidden="true"></i>
            <input class="search-input" id="inspirationSearch" maxlength="120" autocomplete="off" enterkeyhint="search" aria-controls="searchHistoryPanel" :aria-label="t('explore.searchLabel')" :placeholder="t('explore.searchPlaceholder')">
            <span class="search-hint" aria-hidden="true"><span>{{ t('explore.searchPlaceholder') }}</span></span>
            <button class="icon-btn search-clear hidden" id="searchClear" type="button" :aria-label="t('explore.clearSearch')"><i data-lucide="x" aria-hidden="true"></i></button>
            <section class="search-history-panel hidden" id="searchHistoryPanel" :aria-label="t('explore.searchHistory')">
              <div class="search-history-header"><strong id="searchHistoryTitle">{{ t('explore.searchHistory') }}</strong><button class="action-btn search-history-clear" id="searchHistoryClear" type="button"><i data-lucide="trash-2" aria-hidden="true"></i><span id="searchHistoryClearLabel">{{ t('common.clear') }}</span></button></div>
              <div class="search-history-list" id="searchHistoryList"></div>
              <div class="search-tag-suggestions hidden" id="searchTagSuggestions" aria-live="polite"><div class="search-suggestion-label">{{ t('explore.tagSuggestions') }}</div><div class="search-tag-list" id="searchTagList"></div></div>
            </section>
          </div>
        </div>
        <WorkspaceToolbar />
      </header>
      <section class="masonry" id="masonry" :aria-label="t('explore.gallery')"></section>
      <section class="empty-state hidden" id="emptyState" role="status">
        <div><strong id="emptyTitle" v-once><span data-message="explore.noResults">{{ t('explore.noResults') }}</span></strong><span id="emptyCopy" v-once><span data-message="explore.noResultsHelp">{{ t('explore.noResultsHelp') }}</span></span><br><br><button class="action-btn" id="resetSearch" type="button">{{ t('explore.backToRecommended') }}</button></div>
      </section>
      <section class="inspiration-feed-footer" id="inspirationFeedFooter" aria-live="polite">
        <p class="hidden" id="inspirationLoading">{{ t('common.loading') }}</p>
        <p class="hidden" id="inspirationError">{{ t('errors.inspirationUnavailable') }}</p>
        <button class="action-btn hidden" id="inspirationLoadMore" type="button">{{ t('common.loadMore') }}</button>
        <button class="action-btn hidden" id="inspirationRetry" type="button">{{ t('common.retry') }}</button>
        <p class="hidden" id="inspirationFeedEnd">{{ t('explore.inspirationEnd') }}</p>
      </section>
    </main>

    <AccountCenter><RewardActions ref="rewards" /></AccountCenter>
    <div class="legal-backdrop hidden" id="creationDetailBackdrop" role="dialog" aria-modal="true" aria-labelledby="creationDetailTitle"><section class="legal-dialog creation-detail-dialog"><header class="legal-header"><h2 id="creationDetailTitle">{{ t('profile.workDetails') }}</h2><button class="icon-btn" id="creationDetailClose" type="button" :aria-label="t('profile.closeWork')"><i data-lucide="x" aria-hidden="true"></i></button></header><div class="creation-detail-layout"><div class="creation-detail-stage"><img id="creationDetailImage" :alt="t('profile.workPreview')"><button type="button" class="clip-overlay clip-only" id="creationDetailPlay"><i data-lucide="play" aria-hidden="true"></i>{{ t('video.play') }}</button></div><section class="creation-detail-info"><div class="home-work-status" id="creationDetailStatus"></div><h3 class="creation-artwork-title" id="creationArtworkTitle" v-once></h3><h3><span class="still-only">{{ t('generation.imagePrompt') }}</span><span class="clip-only">{{ t('generation.prompt') }}</span></h3><p class="creation-detail-prompt" id="creationDetailPrompt" v-once></p>
        <section class="detail-tags hidden" id="creationDetailTags" :aria-label="t('explore.tags')">
          <h3>{{ t('explore.tags') }}</h3>
          <div class="detail-tags-list" v-once></div>
        </section>
        <dl class="creation-detail-parameters">
        <div><dt><span class="still-only">{{ t('generation.imageModel') }}</span><span class="clip-only">{{ t('video.model') }}</span></dt><dd id="creationDetailModel" v-once>—</dd></div>
        <div class="hidden" id="creationDetailBilling"><dt>{{ t('generation.taskCharge') }}</dt><dd id="creationDetailCharge" v-once>—</dd></div>
        <div><dt>{{ t('generation.aspectRatio') }}</dt><dd id="creationDetailRatio" v-once>—</dd></div>
        <div><dt>{{ t('generation.resolution') }}</dt><dd id="creationDetailResolution" v-once>—</dd></div>
        <div><dt><span class="still-only">{{ t('generation.taskImageCount') }}</span><span class="clip-only">{{ t('video.duration') }}</span></dt><dd id="creationDetailCount" v-once>—</dd></div>
        <div><dt><span class="still-only">{{ t('generation.quality') }}</span><span class="clip-only">{{ t('video.modeLabel') }}</span></dt><dd id="creationDetailQuality" v-once>—</dd></div>
        <div><dt>{{ t('generation.outputFormat') }}</dt><dd id="creationDetailFormat" v-once>—</dd></div>
        <div><dt>{{ t('generation.actualSize') }}</dt><dd id="creationDetailPixels" v-once>—</dd></div>
        <div><dt>{{ t('generation.createdAt') }}</dt><dd id="creationDetailCreatedAt" v-once>—</dd></div>
      </dl><p class="home-detail-error hidden" id="creationDetailError" role="status" v-once></p><div class="creation-detail-actions"><button class="action-btn" id="creationDetailCopy" type="button"><i data-lucide="copy" aria-hidden="true"></i>{{ t('generation.copyPrompt') }}</button><button class="action-btn" id="creationDetailDownload" type="button"><i data-lucide="download" aria-hidden="true"></i><span class="still-only">{{ t('generation.download') }}</span><span class="clip-only">{{ t('video.download') }}</span></button><button class="action-btn primary" id="creationDetailTask" type="button"><i data-lucide="messages-square" aria-hidden="true"></i>{{ t('generation.viewTask') }}</button></div></section></div></section></div>

    <main class="page personal-home hidden" id="authorPage" :aria-label="t('profile.publicProfile')">
      <div class="home-layout author-layout">
        <aside class="home-sidebar" :aria-label="t('profile.publicDetails')">
          <button class="author-back" id="authorBack" type="button"><i data-lucide="arrow-left" aria-hidden="true"></i>{{ t('navigation.backToExplore') }}</button>
          <div class="home-identity"><div class="profile-avatar home-avatar author-avatar" id="authorAvatar" :aria-label="t('profile.authorAvatar')"></div><div class="home-name"><span class="home-eyebrow">{{ t('profile.creatorProfile') }}</span><h1 id="authorName" tabindex="-1" v-once><span data-message="profile.creator">{{ t('profile.creator') }}</span></h1></div></div>
          <p class="home-biography" id="authorBiography" v-once></p>
          <div class="author-summary"><strong id="authorPublishedCount" v-once>—</strong><span>{{ t('profile.publishedWorks') }}</span><strong id="authorFollowerCount" v-once>—</strong><span>{{ t('social.followers') }}</span><strong id="authorFollowingCount" v-once>—</strong><span>{{ t('profile.following') }}</span></div>
          <button class="action-btn author-follow-button" id="authorFollowButton" type="button" v-once><i data-lucide="user-plus" aria-hidden="true"></i><span>{{ t('social.follow') }}</span></button>
          <p class="author-privacy-note">{{ t('profile.publicOnly') }}</p>
        </aside>
        <section class="home-content" aria-labelledby="authorWorksTitle">
          <header class="home-content-header"><div><h2 id="authorWorksTitle">{{ t('profile.publishedWorks') }}<span id="authorCount" v-once></span></h2></div><button class="action-btn" id="authorRefresh" type="button" :aria-label="t('profile.refreshAuthor')"><i data-lucide="refresh-cw" aria-hidden="true"></i>{{ t('common.refresh') }}</button></header>
          <div class="home-gallery-toolbar"><span>{{ t('explore.public') }}</span><span>{{ t('explore.newestFirst') }}</span></div>
          <div class="home-gallery" id="authorGallery" :aria-label="t('profile.authorWorks')" aria-busy="false"></div>
          <section class="home-gallery-state" id="authorState" role="status" aria-live="polite"><h3 id="authorStateTitle" v-once><span data-message="profile.loadingAuthor">{{ t('profile.loadingAuthor') }}</span></h3><p id="authorStateCopy" v-once><span data-message="common.pleaseWait">{{ t('common.pleaseWait') }}</span></p><button class="action-btn hidden" id="authorRetry" type="button">{{ t('common.reload') }}</button></section>
          <div class="home-gallery-footer"><button class="action-btn hidden" id="authorMore" type="button" v-once><span data-message="common.loadMore">{{ t('common.loadMore') }}</span></button><p class="hidden" id="authorEnd">{{ t('profile.authorEnd') }}</p></div>
        </section>
      </div>
    </main>

    <main class="page hidden" id="detailPage">
      <section class="shared-state hidden" id="sharedState">
        <p id="sharedMessage" tabindex="-1" role="status" v-once></p>
        <div>
          <button type="button" class="action-btn" id="sharedBack">{{ t('navigation.backToExplore') }}</button>
          <button type="button" class="action-btn primary hidden" id="sharedRetry">{{ t('common.retry') }}</button>
        </div>
      </section>
      <div class="detail-layout">
        <section class="detail-stage" :aria-label="t('explore.workPreview')">
          <img class="detail-image" id="detailImage" :alt="t('explore.inspirationPreview')">
          <button class="icon-btn detail-close" id="detailClose" type="button" :aria-label="t('explore.closeDetails')"><i data-lucide="x" aria-hidden="true"></i></button>
          <div class="pager">
            <button class="icon-btn" id="prevArtwork" type="button" :aria-label="t('explore.previousWork')"><i data-lucide="chevron-up" aria-hidden="true"></i></button>
            <button class="icon-btn" id="nextArtwork" type="button" :aria-label="t('explore.nextWork')"><i data-lucide="chevron-down" aria-hidden="true"></i></button>
          </div>
        </section>
        <aside class="detail-panel">
          <header class="detail-heading">
            <div class="author-line">
              <a class="author-identity-link" id="detailAuthorLink" href="#inspiration" :aria-label="t('profile.viewAuthor')"><span class="avatar" id="detailAvatar"></span><strong id="detailAuthor" v-once><span data-message="profile.creator">{{ t('profile.creator') }}</span></strong><i data-lucide="chevron-right" aria-hidden="true"></i></a>
              <button class="follow-btn" id="detailFollow" type="button" v-once><i data-lucide="user-plus" aria-hidden="true"></i><span><span data-message="social.follow">{{ t('social.follow') }}</span></span></button>
            </div>
            <div class="panel-actions">
              <button class="icon-btn" id="likeButton" type="button" :aria-label="t('social.like')"><i data-lucide="heart" aria-hidden="true"></i></button><span id="likeCount" v-once>0</span>
              <button class="icon-btn" id="favoriteButton" type="button" :aria-label="t('social.favorite')"><i data-lucide="bookmark" aria-hidden="true"></i></button><span id="favoriteCount" v-once>0</span>
            </div>
            <h2 class="detail-copy" id="detailTitle" v-once></h2>
            <p class="detail-date" id="detailDate" v-once><span data-message="explore.initialPublished">{{ t('explore.initialPublished') }}</span></p>
            <button type="button" id="shareArtwork" class="share-artwork"><i data-lucide="share-2" aria-hidden="true"></i>{{ t('share.open') }}</button>
          </header>
          <div class="prompt-label">{{ t('generation.imagePrompt') }}</div>
          <p class="prompt-text prompt-text-collapsed" id="detailPrompt"></p><button class="prompt-toggle hidden" id="detailPromptToggle" type="button" aria-expanded="false" v-once><span data-message="generation.expandPrompt">{{ t('generation.expandPrompt') }}</span></button>
          <section class="detail-tags hidden" id="detailTagsSection" :aria-label="t('explore.tags')"><div class="prompt-label">{{ t('explore.tags') }}</div><div class="detail-tags-list" id="detailTags"></div></section>
          <section class="work-spec" :aria-label="t('generation.parameters')">
            <div class="work-spec-chips" id="detailSpecs" v-once></div>
            <p class="work-file" id="detailFile" v-once></p>
          </section>
          <div class="detail-actions">
            <button class="action-btn" id="makeSame" type="button"><i data-lucide="refresh-cw" aria-hidden="true"></i>{{ t('explore.recreate') }}</button>
            <button class="action-btn" id="useReference" type="button"><i data-lucide="image-plus" aria-hidden="true"></i>{{ t('explore.useReference') }}</button>
            <button class="action-btn" id="copyPrompt" type="button"><i data-lucide="copy" aria-hidden="true"></i>{{ t('generation.copyPrompt') }}</button>
            <button class="action-btn" id="downloadArtwork" type="button"><i data-lucide="download" aria-hidden="true"></i>{{ t('generation.download') }}</button>
          </div>
        </aside>
      </div>
    </main>

    <main class="page hidden" id="generatePage">
      <aside class="session-sidebar">
        <div class="sidebar-heading"><span>{{ t('generation.startCreating') }}</span></div>
        <button class="action-btn new-session" id="newSession" type="button"><i data-lucide="square-pen" aria-hidden="true"></i>{{ t('generation.newConversation') }}</button>
        <div class="session-label">{{ t('generation.recent') }}</div>
      </aside>
      <section class="generation-main">
        <header class="generation-top">
          <div class="generation-filters">
            <div class="generation-search-control" id="generationSearchControl">
              <div class="generation-search-panel" id="generationSearchPanel">
                <i data-lucide="search" aria-hidden="true"></i>
                <input id="generationSearchInput" type="search" :aria-label="t('generation.searchConversation')" :placeholder="t('generation.searchConversation')" autocomplete="off">
                <button class="icon-btn generation-search-clear" id="generationSearchClear" type="button" :aria-label="t('explore.clearSearch')"><i data-lucide="x" aria-hidden="true"></i></button>
              </div>
              <button class="field-btn" id="generationSearch" type="button" :aria-label="t('common.search')"><i data-lucide="search" aria-hidden="true"></i><span>{{ t('common.search') }}</span></button>
            </div>
            <div class="generation-refine">
              <div id="generationTimeFilter" class="generation-time-filter" :aria-label="t('common.time')"></div>
              <button class="field-btn generation-filter" type="button" aria-haspopup="menu" aria-expanded="false" data-filter-name="操作类型"><span class="filter-label">{{ t('generation.status') }}</span><i data-lucide="chevron-down" aria-hidden="true"></i></button>
            </div>
          </div>
          <WorkspaceToolbar />
          <MobileConversations ref="conversations" />
        </header>
        <div class="timeline" id="timeline"></div>
        <button class="composer-open" id="composerOpen" type="button" aria-controls="generateComposer"
                aria-expanded="false" :aria-label="t('generation.openComposer')" :title="t('generation.openComposer')">
          <ToolIcon :icon="SquarePen" />
        </button>
        <section class="composer composer-shell" id="generateComposer" :aria-label="t('generation.generator')">
          <div class="composer-handle">
            <span>{{ t('generation.prompt') }}</span>
            <button class="composer-collapse" id="composerCollapse" type="button" aria-controls="generateComposer"
                    :aria-label="t('generation.collapseComposer')" :title="t('generation.collapseComposer')">
              <ToolIcon :icon="ChevronDown" /><span>{{ t('generation.collapse') }}</span>
            </button>
          </div>
          <p id="draftPrivacyHint" class="draft-privacy-hint hidden" role="status"></p>
          <button type="button" class="video-reuse hidden" id="videoReuse">{{t('video.reuse')}}</button>
          <input id="referenceFileInput" multiple hidden type="file" accept="image/png,image/jpeg,image/webp,image/heic,image/heif,.png,.jpg,.jpeg,.webp,.heic,.heif">
          <div class="prompt-row">
            <button class="upload-btn" id="referenceUploadButton" type="button" aria-disabled="true" v-once>
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true"><path d="M12 5v14M5 12h14"/></svg>
            </button>
            <div class="ref-strip hidden" id="generateRefStrip"></div>
            <textarea id="generatePrompt" :aria-label="t('generation.prompt')" aria-describedby="promptLengthHint" rows="1" maxlength="8000" :placeholder="t('generation.promptPlaceholder')"></textarea>
          </div>
          <div class="prompt-meta">
            <span class="reference-ready hidden" id="referenceReady" role="status" v-once></span>
            <span class="prompt-length-hint" id="promptLengthHint" aria-live="polite"></span>
          </div>
          <div class="generation-tag-picker" id="generationTagPicker">
            <div class="generation-tag-chips" id="generationTagChips" role="list" aria-label="已选标签"></div>
            <div class="generation-tag-menu hidden" id="generationTagMenu" role="listbox" aria-label="系统标签建议" aria-live="polite"></div>
          </div>
          <div class="reference-upload-status hidden" id="referenceUploadStatus" role="status" aria-live="polite">
            <span id="referenceUploadMessage"></span>
            <progress id="referenceUploadProgress" aria-labelledby="referenceUploadMessage" max="100" value="0" class="hidden"></progress>
            <button id="referenceUploadRetry" class="action-btn hidden" type="button">{{ t('common.retry') }}</button>
            <button id="referenceUploadChoose" class="action-btn hidden" type="button">{{ t('generation.refChoose') }}</button>
            <button id="referenceUploadCancel" class="action-btn" type="button">{{ t('common.cancel') }}</button>
          </div>
          <div id="referenceImportError" role="alert" class="reference-upload-status hidden">
            <span>{{ t('errors.referenceUpload') }}</span>
            <button id="importRetry" class="action-btn" type="button">{{ t('common.retry') }}</button>
            <button id="importCancel" class="action-btn" type="button">{{ t('common.cancel') }}</button>
          </div>
          <p id="generationSelectionNotice" class="generation-selection-notice hidden" role="status"></p>
          <div class="composer-footer">
            <div class="parameter-bar" id="parameterBar" role="group" :aria-label="t('generation.parameters')"></div>
            <div class="composer-actions">
              <span class="cost-label" id="costLabel" aria-live="polite" v-once>{{ t('generation.pricingLoading') }}</span>
              <details id="generationQuoteDetails" class="generation-quote-details hidden">
                <summary :aria-label="t('generation.quoteDetails')" :title="t('generation.quoteDetails')"><i data-lucide="info" aria-hidden="true"></i></summary>
                <p></p>
              </details>
              <button id="pricingRetry" class="hidden" type="button">{{ t('common.retry') }}</button>
              <button class="submit-btn" id="generateSubmit" type="button" v-once :aria-label="t('generation.submit')" disabled>
                <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 20V4m-7 7 7-7 7 7"/></svg>
              </button>
            </div>
          </div>
        </section>
      </section>
    </main>

    <main class="page session-page hidden" id="sessionPage">
      <section>
        <p id="sessionStatus" role="status" v-once>{{ t('common.loading') }}</p>
        <button class="action-btn primary" type="button" id="sessionRetry" disabled>{{ t('common.retry') }}</button>
        <button type="button" data-route="inspiration" class="text-link">{{ t('navigation.backToExplore') }}</button>
      </section>
    </main>

    <main class="page login-page hidden" id="loginPage">
      <section class="login-visual" :aria-label="t('brand.artwork')">
        <div class="login-scene" aria-hidden="true"></div>
        <div class="login-brand"><span class="brand-mark"></span><span class="login-brand-copy"><strong>{{ t('brand.title') }}</strong><small>AI IMAGE STUDIO</small></span></div>
        <div class="login-quote"><strong>{{ t('brand.authTagline') }}</strong><span>CREATE BEYOND IMAGINATION · 2026</span></div>
      </section>
      <section class="login-form-wrap">
        <button class="icon-btn login-close" id="loginClose" type="button" :aria-label="t('auth.close')"><i data-lucide="x" aria-hidden="true"></i></button>
        <form novalidate class="login-form" id="loginForm">
          <h1 id="loginTitle" v-once><span data-message="auth.loginTitle">{{ t('auth.loginTitle') }}</span></h1>
          <p class="login-subtitle" id="loginSubtitle" v-once><span data-message="auth.loginCopy">{{ t('auth.loginCopy') }}</span></p>
          <div class="wechat-pending hidden" id="wechatPending">
            <p role="status">{{ t('auth.wechatPending') }}</p>
            <button type="button" class="wechat-cancel" id="wechatCancel">{{ t('auth.wechatCancel') }}</button>
          </div>
          <fieldset id="emailFields" class="login-fields">
          <div class="auth-mode-switch" id="authModeSwitch" role="tablist" :aria-label="t('auth.tabs')">
            <button class="auth-mode-btn active" id="loginModeButton" type="button" role="tab" aria-selected="true" v-once><span data-message="auth.signIn">{{ t('auth.signIn') }}</span></button>
            <button class="auth-mode-btn" id="registerModeButton" type="button" role="tab" aria-selected="false" v-once><span data-message="auth.registerTab">{{ t('auth.registerTab') }}</span></button>
          </div>
          <p class="wechat-account-hint hidden" id="wechatAccountHint">{{ t('auth.wechatAssets') }}</p>
          <label class="form-label" for="usernameInput" id="usernameLabel" v-once><span data-message="auth.emailOrAccount">{{ t('auth.emailOrAccount') }}</span></label>
          <input class="form-input" id="usernameInput" type="text" autocomplete="username">
          <div class="hidden" id="verificationCodeRow">
            <label class="form-label" for="verificationCodeInput" id="verificationCodeLabel" v-once><span data-message="auth.emailCode">{{ t('auth.emailCode') }}</span></label>
            <div class="code-row"><input class="form-input" id="verificationCodeInput" inputmode="numeric" autocomplete="one-time-code" maxlength="6"><button class="action-btn code-btn" id="sendVerificationButton" type="button" v-once><span data-message="auth.sendCode">{{ t('auth.sendCode') }}</span></button></div>
          </div>
          <label class="form-label" for="passwordInput" id="passwordLabel" v-once><span data-message="auth.password">{{ t('auth.password') }}</span></label>
          <input class="form-input" id="passwordInput" type="password" autocomplete="current-password">
          <p class="password-help register-only hidden" id="passwordHelp">{{ t('auth.passwordHintPeriod') }}</p>
          <div class="register-only hidden" id="invitationRow">
            <label class="form-label" for="invitationInput">{{ t('auth.invitationCode') }}</label>
            <div class="invitation-input">
              <input class="form-input" id="invitationInput" type="text" autocomplete="off" autocapitalize="characters"
                     spellcheck="false" maxlength="64" aria-describedby="loginError" disabled>
              <button class="icon-btn hidden" id="invitationClear" type="button" :aria-label="t('auth.clearInvitation')">
                <ToolIcon :icon="X" />
              </button>
            </div>
          </div>
          <label class="agreement register-only hidden">
            <input id="agreement" type="checkbox" autocomplete="off" disabled>
            <span>{{ t('legal.acceptPrefix') }}<button class="agreement-link" type="button" data-legal="legal.terms">{{ t('legal.terms') }}</button>{{ t('legal.comma') }}<button class="agreement-link" type="button" data-legal="legal.privacy">{{ t('legal.privacy') }}</button>{{ t('common.and') }}<button class="agreement-link" type="button" data-legal="legal.aiTerms">{{ t('legal.aiTerms') }}</button>{{ t('legal.period') }}</span>
          </label>
          <div class="login-error" id="loginError" role="status" aria-live="polite"></div>
          <button class="action-btn primary login-submit" id="loginSubmit" type="submit" v-once><span data-message="auth.signIn">{{ t('auth.signIn') }}</span></button>
          </fieldset>
          <div class="wechat-access hidden" id="wechatAccess">
            <div class="wechat-divider">{{ t('auth.wechatOr') }}</div>
            <button class="action-btn wechat-start" type="button" id="wechatStart" aria-controls="wechatHint">
              <ToolIcon :icon="MessageCircle"/><span id="wechatStartLabel" v-once></span>
            </button>
            <p id="wechatHint" class="wechat-hint hidden" role="status" v-once></p>
          </div>
          <p id="wechatFeedback" class="wechat-feedback hidden" role="status" tabindex="-1" v-once></p>
        </form>
      </section>
    </main>

    <SliderChallenge ref="slider" />
    <ArtworkShare ref="artworkShare" />

    <div class="legal-backdrop hidden" id="legalBackdrop" role="presentation">
      <section class="legal-dialog" role="dialog" aria-modal="true" aria-labelledby="legalTitle">
        <header class="legal-header"><h2 id="legalTitle" v-once><span data-message="legal.title">{{ t('legal.title') }}</span></h2><button class="icon-btn" id="legalClose" type="button" :aria-label="t('legal.close')"><i data-lucide="x" aria-hidden="true"></i></button></header>
        <div class="legal-content" id="legalContent">
          <h3>{{ t('legal.scopeTitle') }}</h3><p>{{ t('legal.scope') }}</p>
          <h3>{{ t('legal.accountTitle') }}</h3><p>{{ t('legal.account') }}</p>
          <h3>{{ t('legal.contentTitle') }}</h3><p>{{ t('legal.content') }}</p>
          <h3>{{ t('legal.privacyTitle') }}</h3><p>{{ t('legal.privacyCopy') }}</p>
          <h3>{{ t('legal.serviceTitle') }}</h3><p>{{ t('legal.service') }}</p>
          <h3>{{ t('legal.contactTitle') }}</h3><p>{{ t('legal.contact') }}</p>
        </div>
      </section>
    </div>

    <div class="image-preview-backdrop hidden" id="imagePreviewBackdrop" role="dialog" aria-modal="true" :aria-label="t('generation.preview')">
      <img id="imagePreviewImage" :alt="t('generation.generatedPreview')">
      <div class="image-preview-actions"><button class="icon-btn" id="imagePreviewDownload" type="button" :aria-label="t('generation.download')"><i data-lucide="download" aria-hidden="true"></i></button><button class="icon-btn" id="imagePreviewClose" type="button" :aria-label="t('generation.closePreview')"><i data-lucide="x" aria-hidden="true"></i></button></div>
    </div>

    <div class="toast" id="toast" role="status" aria-live="polite"></div>
  </div>
</template>
