<script setup lang="ts">
import LanguagePicker from './LanguagePicker.vue';
import { useI18n } from 'vue-i18n';
import { onMounted, onUnmounted } from 'vue';
import { mountUserInterface } from './user-interface.js';

const { t } = useI18n({useScope:'global'});
let dispose: (() => void) | undefined;
onMounted(() => { dispose = mountUserInterface(); });
onUnmounted(() => { dispose?.(); });
</script>

<template>
<div class="app" id="app">
    <nav class="primary-nav" id="primaryNav" :aria-label="t('navigation.main')">
      <button class="brand-mark" type="button" :aria-label="t('navigation.backToExplore')" data-route="inspiration"></button>
      <div class="nav-stack">
        <button class="nav-btn active" type="button" data-route="inspiration"><i data-lucide="house" aria-hidden="true"></i><span>{{ t('navigation.explore') }}</span></button>
        <button class="nav-btn" type="button" data-route="generate"><i data-lucide="sparkles" aria-hidden="true"></i><span>{{ t('navigation.create') }}</span></button>
        <button class="nav-btn mobile-only" type="button" data-route="profile"><i data-lucide="user-round" aria-hidden="true"></i><span>{{ t('navigation.account') }}</span></button>
      </div>
      <div class="nav-spacer"></div>
      <div class="desktop-dock">
        <button class="dock-icon dock-tooltip" id="announcementButton" type="button" :aria-label="t('common.notifications')" :data-tooltip="t('common.notifications')"><i data-lucide="bell" aria-hidden="true"></i><span class="announcement-badge hidden" id="announcementBadge" :aria-label="t('common.unreadAnnouncements')"></span></button>
        <div class="dock-divider"></div>
        <button class="account-avatar dock-tooltip" id="accountMenuButton" type="button" :aria-label="t('common.settings')" aria-expanded="false" :data-tooltip="t('common.settings')"><i data-lucide="settings" aria-hidden="true"></i></button>
      </div>
    </nav>
    <section class="account-menu hidden" id="accountMenu" :aria-label="t('account.menu')">
      <button class="menu-row hidden" id="profileMenuButton" type="button"><i data-lucide="circle-user-round" aria-hidden="true"></i>{{ t('profile.title') }}<i class="menu-end" data-lucide="chevron-right" aria-hidden="true"></i></button>
      <button class="menu-row" id="rechargeRedeemMenuButton" type="button"><i data-lucide="wallet-cards" aria-hidden="true"></i>{{ t('payment.topUpAndRedeem') }}<i class="menu-end" data-lucide="chevron-right" aria-hidden="true"></i></button>
      <button class="menu-row hidden" id="rechargeMenuButton" type="button">{{ t('payment.topUp') }}</button>
      <button class="menu-row hidden" id="redeemMenuButton" type="button">{{ t('payment.redemptionCode') }}</button>
      <button class="menu-row hidden" id="billingMenuButton" type="button">{{ t('billing.title') }}</button>
      <button class="menu-row" id="legalMenuButton" type="button"><i data-lucide="file-text" aria-hidden="true"></i>{{ t('legal.platformTerms') }}<i class="menu-end" data-lucide="chevron-right" aria-hidden="true"></i></button>
      <button class="menu-row" type="button"><i data-lucide="scroll-text" aria-hidden="true"></i>{{ t('common.changelog') }}<span class="menu-end">v0.1</span></button>
      <button class="menu-row" id="themeMenuButton" type="button" aria-expanded="false"><i data-lucide="sun-moon" aria-hidden="true"></i>{{ t('theme.title') }}<span class="menu-end" id="themeLabel">{{ t('theme.system') }}</span></button>
      <div class="theme-options hidden" id="themeOptions">
        <button class="menu-row active" type="button" data-theme="system">{{ t('theme.system') }}</button>
        <button class="menu-row" type="button" data-theme="light">{{ t('theme.light') }}</button>
        <button class="menu-row" type="button" data-theme="dark">{{ t('theme.dark') }}</button>
      </div>
      <label class="menu-row"><i data-lucide="badge-check" aria-hidden="true"></i>{{ t('account.watermark') }}<input class="menu-switch" id="watermarkSwitch" type="checkbox" checked></label>
      <section class="quota-panel hidden" id="quotaDisplay" :aria-label="t('credits.initialRemaining')">
        <div class="quota-heading"><i data-lucide="sparkles" aria-hidden="true"></i><span class="quota-title"><strong id="quotaLabel" v-once><span data-message="credits.title">{{ t('credits.title') }}</span></strong><small id="quotaHint" v-once><span data-message="credits.cycleRemaining">{{ t('credits.cycleRemaining') }}</span></small></span><strong class="quota-value" id="quotaValue">80 / 100</strong></div>
        <div class="quota-track" aria-hidden="true"><span id="quotaProgress"></span></div>
        <div class="quota-meta"><span id="quotaPercent" v-once><span data-message="credits.initialPercent">{{ t('credits.initialPercent') }}</span></span><span id="quotaCostHint" v-once><span data-message="generation.pricingLoading">{{ t('generation.pricingLoading') }}</span></span></div><button class="quota-home-link" type="button" data-route="profile">{{ t('credits.viewHistory') }}<i data-lucide="arrow-up-right" aria-hidden="true"></i></button>
      </section>
      <button class="menu-row" id="accountAction" type="button"><i data-account-icon data-lucide="log-in" aria-hidden="true"></i><span id="accountLabel" v-once><span data-message="auth.signIn">{{ t('auth.signIn') }}</span></span></button>
      <div class="menu-footer">{{ t('brand.name') }}<br>{{ t('brand.tagline') }}</div>
    </section>
    <div class="legal-backdrop hidden" id="creditHistoryBackdrop" role="dialog" aria-modal="true" :aria-label="t('billing.creditsAndUsage')"><section class="legal-dialog credit-history-dialog ledger-dialog"><header class="legal-header"><h2>{{ t('billing.creditsAndUsage') }}</h2><button class="icon-btn" id="creditHistoryClose" type="button" :aria-label="t('common.close')"><i data-lucide="x" aria-hidden="true"></i></button></header><div class="legal-content" id="creditHistoryContent"><p>{{ t('common.loading') }}</p></div></section></div>
    <div class="legal-backdrop hidden" id="announcementBackdrop" role="dialog" aria-modal="true" :aria-label="t('announcements.title')"><section class="legal-dialog credit-history-dialog"><header class="legal-header"><h2>{{ t('announcements.title') }}</h2><button class="icon-btn" id="announcementClose" type="button" :aria-label="t('common.close')"><i data-lucide="x" aria-hidden="true"></i></button></header><div class="legal-content" id="announcementContent"><p>{{ t('common.loading') }}</p></div></section></div>
    <div class="legal-backdrop hidden" id="redeemBackdrop" role="dialog" aria-modal="true" :aria-label="t('payment.redemptionCode')"><section class="legal-dialog credit-history-dialog"><header class="legal-header"><h2>{{ t('payment.redemptionCode') }}</h2><button class="icon-btn" id="redeemClose" type="button" :aria-label="t('common.close')"><i data-lucide="x" aria-hidden="true"></i></button></header><form novalidate class="legal-content redeem-form" id="redeemForm"><label>{{ t('payment.enterCode') }}<input class="input" id="redeemCode" maxlength="128" autocomplete="off" required></label><p class="form-error" id="redeemError" role="alert"></p><button class="action-btn" type="submit" id="redeemSubmit">{{ t('payment.redeemNow') }}</button></form></section></div>
    <div class="legal-backdrop hidden" id="rechargeRedeemBackdrop" role="dialog" aria-modal="true" :aria-label="t('payment.topUpAndRedeem')"><section class="legal-dialog credit-history-dialog recharge-redeem-dialog"><header class="legal-header"><h2>{{ t('payment.topUpAndRedeem') }}</h2><button class="icon-btn" id="rechargeRedeemClose" type="button" :aria-label="t('common.close')"><i data-lucide="x" aria-hidden="true"></i></button></header><div class="account-switcher" role="tablist" :aria-label="t('payment.tabs')"><button class="home-social-tab active" id="rechargeTab" type="button" role="tab" aria-selected="true">{{ t('payment.topUp') }}</button><button class="home-social-tab" id="redeemTab" type="button" role="tab" aria-selected="false">{{ t('payment.redemptionCode') }}</button></div><section id="rechargePanel" class="legal-content"><p class="account-page-state" id="rechargeModalState">{{ t('payment.loadingPlans') }}</p><div class="payment-method-picker" id="paymentMethodPicker" role="group" :aria-label="t('payment.method')"></div><div class="recharge-plans" id="rechargeModalPlans"></div><button class="payment-orders-link" id="paymentOrdersLink" type="button">{{ t('payment.viewOrders') }}</button></section><form novalidate id="redeemPanel" class="legal-content redeem-form hidden"><label>{{ t('payment.enterCode') }}<input class="input" id="redeemModalCode" maxlength="128" autocomplete="off" required></label><p class="form-error" id="redeemModalError" role="alert"></p><button class="action-btn primary" type="submit" id="redeemModalSubmit">{{ t('payment.redeemNow') }}</button></form></section></div>
    <div class="legal-backdrop hidden" id="profileBackdrop" role="dialog" aria-modal="true" aria-labelledby="profileTitle"><section class="legal-dialog profile-dialog"><header class="legal-header"><h2 id="profileTitle">{{ t('profile.editTitle') }}</h2><button class="icon-btn" id="profileClose" type="button" :aria-label="t('common.close')"><i data-lucide="x" aria-hidden="true"></i></button></header><div class="legal-content profile-content" id="profileContent"><p id="profileLoading">{{ t('profile.loading') }}</p><div class="hidden" id="profileDetails"><section class="profile-identity"><div class="profile-avatar" id="profileAvatar" :aria-label="t('profile.currentAvatar')"><i data-lucide="user-round" aria-hidden="true"></i></div><div class="profile-avatar-actions"><strong>{{ t('profile.avatarShort') }}</strong><span>{{ t('profile.avatarHint') }}</span><div><button class="action-btn" id="profileAvatarChoose" type="button" v-once><i data-lucide="image-plus" aria-hidden="true"></i><span data-message="profile.changeAvatar">{{ t('profile.changeAvatar') }}</span></button><button class="action-btn hidden" id="profileAvatarReset" type="button">{{ t('profile.restoreDefault') }}</button></div><input class="hidden" id="profileAvatarInput" type="file" accept="image/png,image/jpeg"></div></section><form novalidate class="profile-identity-form" id="profileIdentityForm"><h3>{{ t('profile.publicIdentity') }}</h3><p class="profile-form-hint">{{ t('profile.publicIdentityHelp') }}</p><label>{{ t('profile.nickname') }}<input class="input" id="profileNickname" type="text" maxlength="48" autocomplete="nickname" required aria-describedby="profileNicknameHint"><small id="profileNicknameHint">{{ t('profile.nicknameHint') }}</small></label><label>{{ t('profile.bio') }}<textarea class="input" id="profileBiography" rows="3" maxlength="240" :placeholder="t('profile.bioPlaceholder')" aria-describedby="profileBiographyHint"></textarea><small id="profileBiographyHint">{{ t('profile.bioHint') }}</small></label><p class="form-error" id="profileIdentityMessage" role="status" aria-live="polite"></p><button class="action-btn primary" id="profileIdentitySubmit" type="submit">{{ t('profile.save') }}</button></form><dl class="profile-facts"><div><dt>{{ t('auth.email') }}</dt><dd id="profileEmail">—</dd></div><div><dt>{{ t('account.status') }}</dt><dd id="profileStatus" v-once>—</dd></div><div><dt>{{ t('profile.joined') }}</dt><dd id="profileCreatedAt" v-once>—</dd></div></dl><form novalidate class="profile-password-form" id="profilePasswordForm"><h3>{{ t('auth.changePassword') }}</h3><label>{{ t('auth.currentPassword') }}<input class="input" id="profileCurrentPassword" type="password" autocomplete="current-password" required></label><label>{{ t('auth.newPassword') }}<input class="input" id="profileNewPassword" type="password" autocomplete="new-password" minlength="8" maxlength="72" required><small>{{ t('auth.passwordHint') }}</small></label><label>{{ t('auth.confirmPassword') }}<input class="input" id="profileConfirmPassword" type="password" autocomplete="new-password" minlength="8" maxlength="72" required></label><p class="form-error" id="profilePasswordMessage" role="alert" aria-live="polite"></p><button class="action-btn primary" id="profilePasswordSubmit" type="submit">{{ t('auth.updatePassword') }}</button></form></div></div></section></div>

    <main class="page" id="inspirationPage">
      <header class="toolbar">
        <div class="search-wrap">
          <span class="hidden">{{ t('explore.searchLabel') }}</span>
          <i data-lucide="search" aria-hidden="true"></i>
          <input class="search-input" id="inspirationSearch" :placeholder="t('explore.searchPlaceholder')">
          <button class="icon-btn search-clear hidden" id="searchClear" type="button" :aria-label="t('explore.clearSearch')"><i data-lucide="x" aria-hidden="true"></i></button>
          <section class="search-history-panel hidden" id="searchHistoryPanel" :aria-label="t('explore.searchHistory')">
            <div class="search-history-header"><strong id="searchHistoryTitle">{{ t('explore.searchHistory') }}</strong><button class="action-btn search-history-clear" id="searchHistoryClear" type="button"><i data-lucide="trash-2" aria-hidden="true"></i><span id="searchHistoryClearLabel">{{ t('common.clear') }}</span></button></div>
            <div class="search-history-list" id="searchHistoryList"></div>
          </section>
        </div>
        <div class="toolbar-end">
          <div class="utility-bar" :aria-label="t('explore.workspaceInfo')">
            <button class="utility-button motivation-button" id="dailyFocus" type="button" :title="t('explore.nextThought')"><i data-lucide="sparkles" aria-hidden="true"></i><span class="motivation-window"><span class="motivation-text" id="focusText">{{ t('explore.thoughtDefault') }}</span></span></button>
            <span class="utility-divider" aria-hidden="true"></span>
            <div class="utility-meta date-meta"><i data-lucide="calendar-days" aria-hidden="true"></i><span id="studioDate" v-once><span data-message="explore.initialDate">{{ t('explore.initialDate') }}</span></span></div>
            <div class="utility-meta" :title="t('explore.exampleWeather')"><i data-lucide="cloud-sun" aria-hidden="true"></i><span id="weatherText">{{ t('explore.weather') }}</span></div>
            <span class="utility-divider" aria-hidden="true"></span>
            <LanguagePicker compact />
            </div>
        </div>
      </header>
      <section class="masonry" id="masonry" :aria-label="t('explore.gallery')"></section>
      <section class="empty-state hidden" id="emptyState">
        <div><strong id="emptyTitle" v-once><span data-message="explore.noResults">{{ t('explore.noResults') }}</span></strong><span id="emptyCopy" v-once><span data-message="explore.noResultsHelp">{{ t('explore.noResultsHelp') }}</span></span><br><br><button class="action-btn" id="resetSearch" type="button">{{ t('explore.backToRecommended') }}</button></div>
      </section>
    </main>

    <main class="page personal-home hidden" id="profilePage" :aria-label="t('profile.title')">
      <div class="home-layout profile-home-layout">
        <aside class="home-sidebar" :aria-label="t('profile.accountLabel')">
          <div class="home-identity">
            <button class="profile-avatar home-avatar" id="homeAvatar" type="button" :aria-label="t('profile.editAvatar')" :title="t('profile.editAvatar')" disabled><i data-lucide="user-round" aria-hidden="true"></i><span class="home-avatar-edit"><i data-lucide="camera" aria-hidden="true"></i></span></button>
            <div class="home-name"><span class="home-eyebrow">{{ t('profile.myProfile') }}</span><h1 id="homeNickname" tabindex="-1" v-once><span data-message="profile.title">{{ t('profile.title') }}</span></h1><p class="home-joined" id="homeJoinedAt" v-once><span data-message="profile.loadingIdentity">{{ t('profile.loadingIdentity') }}</span></p></div>
          </div>
          <p class="home-biography" id="homeBiography" v-once></p>
          <div class="home-profile-actions">
            <button class="action-btn home-edit" id="homeEditProfile" type="button" disabled><i data-lucide="square-pen" aria-hidden="true"></i>{{ t('profile.edit') }}</button>
            <button class="action-btn soft home-recharge" id="homeRechargeRedeemButton" type="button" aria-haspopup="dialog" aria-controls="rechargeRedeemBackdrop">
              <i data-lucide="wallet-cards" aria-hidden="true"></i>{{ t('payment.topUpAndRedeem') }}
            </button>
          </div>
          <div class="home-profile-notice hidden" id="homeProfileNotice" role="status" v-once><p><span data-message="profile.unavailable">{{ t('profile.unavailable') }}</span></p><button class="action-btn" id="homeProfileRetry" type="button"><span data-message="profile.reload">{{ t('profile.reload') }}</span></button></div>
          <section class="home-account hidden" id="homeAccount" aria-labelledby="homeAccountTitle">
            <div class="home-account-title"><h2 id="homeAccountTitle">{{ t('credits.title') }}</h2><i data-lucide="sparkles" aria-hidden="true"></i></div>
            <div class="home-balance"><strong id="homeAvailablePoints" v-once>—</strong><span>{{ t('credits.availableShort') }}</span></div>
            <p class="home-frozen">{{ t('credits.reserved') }}<strong id="homeFrozenPoints" v-once>—</strong>{{ t('credits.suffix') }}</p>
            <p class="home-account-note">{{ t('credits.reservationHelp') }}</p>
            <button class="menu-row" id="creditHistoryButton" type="button"><i data-lucide="receipt-text" aria-hidden="true"></i>{{ t('billing.creditsAndUsage') }}<i class="menu-end" data-lucide="chevron-right" aria-hidden="true"></i></button>
            <button class="menu-row" id="redeemButton" type="button"><i data-lucide="ticket-check" aria-hidden="true"></i>{{ t('payment.redemptionCode') }}<i class="menu-end" data-lucide="chevron-right" aria-hidden="true"></i></button>
          </section>
        </aside>
        <section class="home-content" aria-labelledby="homeCreationsTitle">
          <header class="home-content-header"><div><span class="home-eyebrow">MY CREATIONS</span><h2 id="homeCreationsTitle"><span id="homeCreationsLabel" v-once><span data-message="profile.myCreations">{{ t('profile.myCreations') }}</span></span><span id="homeCreationCount" aria-hidden="true">&nbsp;</span></h2></div><div id="homeTimeFilter" class="home-time-filter" :aria-label="t('profile.timeFilter')"></div></header>
          <div class="home-gallery-toolbar home-social-tabs" role="tablist" :aria-label="t('profile.contentList')">
            <button class="home-social-tab active" id="homeViewCreations" type="button" role="tab" aria-selected="true" data-home-view="creations">{{ t('profile.myCreations') }}</button>
            <button class="home-social-tab" id="homeViewLiked" type="button" role="tab" aria-selected="false" data-home-view="liked">{{ t('profile.liked') }}</button>
            <button class="home-social-tab" id="homeViewFavorites" type="button" role="tab" aria-selected="false" data-home-view="favorites">{{ t('profile.favorites') }}</button>
            <button class="home-social-tab" id="homeViewPublished" type="button" role="tab" aria-selected="false" data-home-view="published">{{ t('profile.publishedInspiration') }}</button>
            <button class="home-social-tab" id="homeViewFollowing" type="button" role="tab" aria-selected="false" data-home-view="following">{{ t('profile.following') }}</button>
            <span class="home-gallery-toolbar-note" id="homeGalleryToolbarNote" v-once><i data-lucide="lock-keyhole" aria-hidden="true"></i><span data-message="profile.privateNewestFirst">{{ t('profile.privateNewestFirst') }}</span></span>
          </div>
          <div class="home-gallery" id="homeGallery" :aria-label="t('profile.creationsLabel')" aria-busy="false"></div>
          <section class="home-gallery-state" id="homeGalleryState" role="status" aria-live="polite"><i data-lucide="images" aria-hidden="true"></i><h3 id="homeGalleryStateTitle" v-once><span data-message="profile.loadingCreations">{{ t('profile.loadingCreations') }}</span></h3><p id="homeGalleryStateCopy" v-once><span data-message="common.pleaseWait">{{ t('common.pleaseWait') }}</span></p><button class="action-btn hidden" id="homeGalleryRetry" type="button">{{ t('common.reload') }}</button><button class="action-btn primary hidden" id="homeStartCreating" type="button" data-route="generate">{{ t('generation.start') }}<i data-lucide="arrow-up-right" aria-hidden="true"></i></button></section>
          <div class="home-gallery-footer"><button class="action-btn hidden" id="homeLoadMore" type="button" v-once><span data-message="common.loadMore">{{ t('common.loadMore') }}</span></button><p class="hidden" id="homeGalleryEnd">{{ t('profile.end') }}</p></div>
        </section>
      </div>
    </main>
    <main class="page standalone-account-page hidden" id="rechargePage" :aria-label="t('payment.topUp')">
      <section class="account-page-shell"><header class="account-page-head"><button class="icon-btn" type="button" data-account-back :aria-label="t('common.back')"><i data-lucide="arrow-left" aria-hidden="true"></i></button><div><span class="home-eyebrow">ACCOUNT</span><h1>{{ t('payment.topUp') }}</h1><p>{{ t('payment.introduction') }}</p></div><div class="account-page-balance"><span>{{ t('credits.available') }}</span><strong id="rechargeBalance" v-once>—</strong></div></header><div class="account-page-state hidden" id="rechargeState" role="status"></div><div class="payment-method-picker" id="rechargePageMethods" role="group" :aria-label="t('payment.method')"></div><section class="recharge-plans" id="rechargePlans" aria-live="polite"></section><section class="recharge-order hidden" id="rechargeOrder"><h2>{{ t('payment.orderStatus') }}</h2><p id="rechargeOrderCopy">{{ t('payment.checkingOrder') }}</p><button class="action-btn primary" id="rechargeContinue" type="button">{{ t('generation.continue') }}</button><button class="action-btn" id="rechargeRetry" type="button">{{ t('payment.checkAgain') }}</button></section></section>
    </main>
    <main class="page standalone-account-page hidden" id="redeemPage" :aria-label="t('payment.redemptionCode')">
      <section class="account-page-shell account-narrow"><header class="account-page-head"><button class="icon-btn" type="button" data-account-back :aria-label="t('common.back')"><i data-lucide="arrow-left" aria-hidden="true"></i></button><div><span class="home-eyebrow">ACCOUNT</span><h1>{{ t('payment.redemptionCode') }}</h1><p>{{ t('payment.redeemIntroduction') }}</p></div></header><form novalidate class="account-form" id="redeemPageForm"><label>{{ t('payment.redemptionCode') }}<input class="input" id="redeemPageCode" maxlength="128" autocomplete="off" required></label><p class="form-error" id="redeemPageError" role="alert"></p><button class="action-btn primary" type="submit" id="redeemPageSubmit">{{ t('payment.redeem') }}</button></form><section class="account-success hidden" id="redeemPageSuccess" role="status"><strong id="redeemPageSuccessCopy" v-once><span data-message="payment.redeemSuccess">{{ t('payment.redeemSuccess') }}</span></strong><button class="action-btn" type="button" data-route="generate">{{ t('generation.continue') }}</button></section></section>
    </main>
    <main class="page standalone-account-page hidden" id="billingPage" :aria-label="t('billing.title')">
      <section class="account-page-shell"><header class="account-page-head"><button class="icon-btn" type="button" data-account-back :aria-label="t('common.back')"><i data-lucide="arrow-left" aria-hidden="true"></i></button><div><span class="home-eyebrow">ACCOUNT</span><h1>{{ t('billing.title') }}</h1><p>{{ t('billing.introduction') }}</p></div></header><div class="billing-tabs" role="tablist" :aria-label="t('billing.tabs')"><button class="home-social-tab active" type="button" role="tab" aria-selected="true" data-billing-tab="credits">{{ t('billing.creditHistory') }}</button><button class="home-social-tab" type="button" role="tab" aria-selected="false" data-billing-tab="orders">{{ t('billing.paymentOrders') }}</button></div><div class="billing-content" id="billingPageContent"><p>{{ t('billing.loading') }}</p></div></section>
    </main>
    <div class="legal-backdrop hidden" id="creationDetailBackdrop" role="dialog" aria-modal="true" aria-labelledby="creationDetailTitle"><section class="legal-dialog creation-detail-dialog"><header class="legal-header"><h2 id="creationDetailTitle">{{ t('profile.workDetails') }}</h2><button class="icon-btn" id="creationDetailClose" type="button" :aria-label="t('profile.closeWork')"><i data-lucide="x" aria-hidden="true"></i></button></header><div class="creation-detail-layout"><div class="creation-detail-stage"><img id="creationDetailImage" :alt="t('profile.workPreview')"></div><section class="creation-detail-info"><div class="home-work-status" id="creationDetailStatus"></div><h3>{{ t('generation.imagePrompt') }}</h3><p class="creation-detail-prompt" id="creationDetailPrompt" v-once></p><dl class="creation-detail-parameters">
        <div><dt>{{ t('generation.aspectRatio') }}</dt><dd id="creationDetailRatio" v-once>—</dd></div>
        <div><dt>{{ t('generation.resolution') }}</dt><dd id="creationDetailResolution" v-once>—</dd></div>
        <div><dt>{{ t('generation.taskImageCount') }}</dt><dd id="creationDetailCount" v-once>—</dd></div>
        <div><dt>{{ t('generation.quality') }}</dt><dd id="creationDetailQuality" v-once>—</dd></div>
        <div><dt>{{ t('generation.outputFormat') }}</dt><dd id="creationDetailFormat" v-once>—</dd></div>
        <div><dt>{{ t('generation.actualSize') }}</dt><dd id="creationDetailPixels" v-once>—</dd></div>
        <div><dt>{{ t('generation.createdAt') }}</dt><dd id="creationDetailCreatedAt" v-once>—</dd></div>
      </dl><p class="home-detail-error hidden" id="creationDetailError" role="status" v-once></p><div class="creation-detail-actions"><button class="action-btn" id="creationDetailCopy" type="button"><i data-lucide="copy" aria-hidden="true"></i>{{ t('generation.copyPrompt') }}</button><button class="action-btn" id="creationDetailDownload" type="button"><i data-lucide="download" aria-hidden="true"></i>{{ t('generation.download') }}</button><button class="action-btn primary" id="creationDetailTask" type="button"><i data-lucide="messages-square" aria-hidden="true"></i>{{ t('generation.viewTask') }}</button></div></section></div></section></div>

    <main class="page personal-home hidden" id="authorPage" :aria-label="t('profile.publicProfile')">
      <div class="home-layout author-layout">
        <aside class="home-sidebar" :aria-label="t('profile.publicDetails')">
          <button class="author-back" id="authorBack" type="button"><i data-lucide="arrow-left" aria-hidden="true"></i>{{ t('navigation.backToExplore') }}</button>
          <div class="home-identity"><div class="profile-avatar home-avatar author-avatar" id="authorAvatar" :aria-label="t('profile.authorAvatar')"></div><div class="home-name"><span class="home-eyebrow">{{ t('profile.creatorProfile') }}</span><h1 id="authorName" tabindex="-1" v-once><span data-message="profile.creator">{{ t('profile.creator') }}</span></h1></div></div>
          <p class="home-biography" id="authorBiography" v-once></p>
          <div class="author-summary"><strong id="authorPublishedCount" v-once>—</strong><span>{{ t('profile.publishedWorks') }}</span><strong id="authorFollowerCount" v-once>—</strong><span>{{ t('social.followers') }}</span><strong id="authorFollowingCount" v-once>—</strong><span>{{ t('profile.following') }}</span></div>
          <button class="action-btn author-follow-button" id="authorFollowButton" type="button" v-once><i data-lucide="user-plus" aria-hidden="true"></i><span data-message="social.follow">{{ t('social.follow') }}</span></button>
          <p class="author-privacy-note">{{ t('profile.publicOnly') }}</p>
        </aside>
        <section class="home-content" aria-labelledby="authorWorksTitle">
          <header class="home-content-header"><div><span class="home-eyebrow">PUBLISHED WORKS</span><h2 id="authorWorksTitle">{{ t('profile.publishedWorks') }}<span id="authorCount" v-once></span></h2></div><button class="action-btn" id="authorRefresh" type="button" :aria-label="t('profile.refreshAuthor')"><i data-lucide="refresh-cw" aria-hidden="true"></i>{{ t('common.refresh') }}</button></header>
          <div class="home-gallery-toolbar"><span>{{ t('explore.public') }}</span><span>{{ t('explore.newestFirst') }}</span></div>
          <div class="home-gallery" id="authorGallery" :aria-label="t('profile.authorWorks')" aria-busy="false"></div>
          <section class="home-gallery-state" id="authorState" role="status" aria-live="polite"><h3 id="authorStateTitle" v-once><span data-message="profile.loadingAuthor">{{ t('profile.loadingAuthor') }}</span></h3><p id="authorStateCopy" v-once><span data-message="common.pleaseWait">{{ t('common.pleaseWait') }}</span></p><button class="action-btn hidden" id="authorRetry" type="button">{{ t('common.reload') }}</button></section>
          <div class="home-gallery-footer"><button class="action-btn hidden" id="authorMore" type="button" v-once><span data-message="common.loadMore">{{ t('common.loadMore') }}</span></button><p class="hidden" id="authorEnd">{{ t('profile.authorEnd') }}</p></div>
        </section>
      </div>
    </main>

    <main class="page hidden" id="detailPage">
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
          <div class="author-line">
            <a class="author-identity-link" id="detailAuthorLink" href="#inspiration" :aria-label="t('profile.viewAuthor')"><span class="avatar" id="detailAvatar"></span><strong id="detailAuthor" v-once><span data-message="profile.creator">{{ t('profile.creator') }}</span></strong><i data-lucide="chevron-right" aria-hidden="true"></i></a><button class="follow-btn" id="detailFollow" type="button" v-once><i data-lucide="user-plus" aria-hidden="true"></i><span><span data-message="social.follow">{{ t('social.follow') }}</span></span></button>
            <div class="panel-actions">
              <button class="icon-btn" id="likeButton" type="button" :aria-label="t('social.like')"><i data-lucide="heart" aria-hidden="true"></i></button><span id="likeCount" v-once>0</span>
              <button class="icon-btn" id="favoriteButton" type="button" :aria-label="t('social.favorite')"><i data-lucide="bookmark" aria-hidden="true"></i></button><span id="favoriteCount" v-once>0</span>
            </div>
          </div>
          <p class="detail-copy" id="detailTitle">{{ t('explore.initialWorkTitle') }}</p>
          <p class="detail-date" id="detailDate" v-once><span data-message="explore.initialPublished">{{ t('explore.initialPublished') }}</span></p>
          <div class="prompt-label">{{ t('generation.imagePrompt') }}</div>
          <p class="prompt-text prompt-text-collapsed" id="detailPrompt"></p><button class="prompt-toggle hidden" id="detailPromptToggle" type="button" aria-expanded="false" v-once><span data-message="generation.expandPrompt">{{ t('generation.expandPrompt') }}</span></button>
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
          <div class="generation-search-control" id="generationSearchControl"><div class="generation-search-panel hidden" id="generationSearchPanel"><i data-lucide="search" aria-hidden="true"></i><input id="generationSearchInput" type="search" :placeholder="t('generation.searchConversation')" autocomplete="off"><button class="icon-btn generation-search-clear" id="generationSearchClear" type="button" :aria-label="t('explore.clearSearch')"><i data-lucide="x" aria-hidden="true"></i></button></div><button class="field-btn" id="generationSearch" type="button"><i data-lucide="search" aria-hidden="true"></i><span>{{ t('common.search') }}</span></button></div>
          <div id="generationTimeFilter" class="generation-time-filter" :aria-label="t('common.time')"></div>
          <!-- 模型由后台自动路由，用户端不提供模型筛选。 -->
          <button class="field-btn generation-filter" type="button" data-filter-name="操作类型"><span class="filter-label">{{ t('generation.status') }}</span><i data-lucide="chevron-down" aria-hidden="true"></i></button>
        </header>
        <div class="timeline" id="timeline"></div>
        <section class="composer composer-shell" id="generateComposer" :aria-label="t('generation.generator')">
          <p id="draftPrivacyHint" class="draft-privacy-hint hidden" role="status"></p>
          <input id="referenceFileInput" hidden type="file" accept="image/png,image/jpeg,image/webp,.png,.jpg,.jpeg,.webp">
          <div class="prompt-row">
            <button class="upload-btn" id="referenceUploadButton" type="button" aria-disabled="true" v-once>
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true"><path d="M12 5v14M5 12h14"/></svg>
            </button>
            <div class="ref-strip hidden" id="generateRefStrip"></div>
            <textarea id="generatePrompt" :aria-label="t('generation.prompt')" rows="1" maxlength="8000" :placeholder="t('generation.promptPlaceholder')"></textarea>
          </div>
          <div class="prompt-length-hint" id="promptLengthHint" aria-live="polite"></div>
          <div class="reference-upload-status hidden" id="referenceUploadStatus" role="status" aria-live="polite">
            <span id="referenceUploadMessage"></span>
            <progress id="referenceUploadProgress" max="100" value="0" class="hidden"></progress>
            <button id="referenceUploadRetry" class="action-btn hidden" type="button">{{ t('common.retry') }}</button>
            <button id="referenceUploadCancel" class="action-btn hidden" type="button">{{ t('common.cancel') }}</button>
          </div>
          <div id="referenceImportError" role="alert" class="reference-upload-status hidden">
            <span>{{ t('errors.referenceUpload') }}</span>
            <button id="importRetry" class="action-btn" type="button">{{ t('common.retry') }}</button>
            <button id="importCancel" class="action-btn" type="button">{{ t('common.cancel') }}</button>
          </div>
          <div class="composer-footer">
            <div class="parameter-bar" id="parameterBar" role="group" :aria-label="t('generation.parameters')"></div>
            <div class="composer-actions">
              <span class="cost-label" id="costLabel" aria-live="polite" v-once>{{ t('generation.pricingLoading') }}</span>
              <button id="pricingRetry" class="hidden" type="button">{{ t('common.retry') }}</button>
              <button class="submit-btn" id="generateSubmit" type="button" v-once :aria-label="t('generation.submit')" disabled>
                <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 20V4m-7 7 7-7 7 7"/></svg>
              </button>
            </div>
          </div>
        </section>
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
          <div class="auth-mode-switch" role="tablist" :aria-label="t('auth.tabs')"><button class="auth-mode-btn active" id="loginModeButton" type="button" role="tab" aria-selected="true">{{ t('auth.signIn') }}</button><button class="auth-mode-btn" id="registerModeButton" type="button" role="tab" aria-selected="false">{{ t('auth.registerTab') }}</button></div>
          <label class="form-label" for="usernameInput" id="usernameLabel" v-once><span data-message="auth.emailOrAccount">{{ t('auth.emailOrAccount') }}</span></label>
          <input class="form-input" id="usernameInput" type="text" autocomplete="username">
          <div class="register-only hidden" id="verificationCodeRow"><label class="form-label" for="verificationCodeInput">{{ t('auth.emailCode') }}</label><div class="code-row"><input class="form-input" id="verificationCodeInput" inputmode="numeric" autocomplete="one-time-code" maxlength="6"><button class="action-btn code-btn" id="sendVerificationButton" type="button" v-once><span data-message="auth.sendCode">{{ t('auth.sendCode') }}</span></button></div></div>
          <label class="form-label" for="passwordInput" id="passwordLabel" v-once><span data-message="auth.password">{{ t('auth.password') }}</span></label>
          <input class="form-input" id="passwordInput" type="password" autocomplete="current-password">
          <p class="password-help register-only hidden" id="passwordHelp">{{ t('auth.passwordHintPeriod') }}</p>
          <label class="agreement register-only hidden">
            <input id="agreement" type="checkbox" autocomplete="off" disabled>
            <span>{{ t('legal.acceptPrefix') }}<button class="agreement-link" type="button" data-legal="legal.terms">{{ t('legal.terms') }}</button>{{ t('legal.comma') }}<button class="agreement-link" type="button" data-legal="legal.privacy">{{ t('legal.privacy') }}</button>{{ t('common.and') }}<button class="agreement-link" type="button" data-legal="legal.aiTerms">{{ t('legal.aiTerms') }}</button>{{ t('legal.period') }}</span>
          </label>
          <div class="login-error" id="loginError"></div>
          <button class="action-btn primary login-submit" id="loginSubmit" type="submit" v-once><span data-message="auth.loginContinue">{{ t('auth.loginContinue') }}</span></button>
        </form>
      </section>
    </main>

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
