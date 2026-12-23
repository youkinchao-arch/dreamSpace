<script setup lang="ts">
import { useI18n } from 'vue-i18n';
import LanguagePicker from './LanguagePicker.vue';

const { t } = useI18n({ useScope: 'global' });
const sections = [
  { route: 'profile', icon: 'layout-grid', title: 'account.activity', short: 'account.activityShort' },
  { route: 'recharge', icon: 'wallet-cards', title: 'payment.topUpAndRedeem', short: 'account.walletShort' },
  { route: 'billing', icon: 'receipt-text', title: 'account.billing', short: 'account.billingShort' }
];
const collections = [
  ['creations', 'profile.myCreations'], ['liked', 'profile.liked'], ['favorites', 'profile.favorites'],
  ['published', 'profile.publishedInspiration'], ['following', 'profile.following']
];
</script>

<template>
  <main class="page personal-home hidden" id="profilePage" :aria-label="t('profile.title')">
    <div class="home-layout profile-home-layout">
      <aside class="home-sidebar" :aria-label="t('profile.accountLabel')">
        <div class="account-identity">
          <button class="profile-avatar home-avatar" id="homeAvatar" type="button" :aria-label="t('profile.editAvatar')" :title="t('profile.editAvatar')" disabled>
            <i data-lucide="user-round" aria-hidden="true"></i>
            <span class="home-avatar-edit"><i data-lucide="camera" aria-hidden="true"></i></span>
          </button>
          <div class="account-bio">
            <h2 id="homeNickname" v-once>{{ t('profile.title') }}</h2>
            <p id="homeJoinedAt" v-once>{{ t('profile.loadingIdentity') }}</p>
            <p id="homeBiography" v-once></p>
          </div>
          <button class="action-btn home-edit" id="homeEditProfile" type="button" disabled>
            <i data-lucide="square-pen" aria-hidden="true"></i>{{ t('profile.edit') }}
          </button>
        </div>
        <div class="home-profile-notice hidden" id="homeProfileNotice" role="status">
          <p v-once>{{ t('profile.unavailable') }}</p>
          <button class="action-btn" id="homeProfileRetry" type="button">{{ t('profile.reload') }}</button>
        </div>
        <section class="quota-panel" id="quotaDisplay" :aria-label="t('credits.title')">
          <div class="quota-heading">
            <i data-lucide="sparkles" aria-hidden="true"></i>
            <div class="quota-title">
              <strong>{{ t('credits.title') }}</strong>
              <span>{{ t('account.available') }}</span>
              <button id="quotaHelp" type="button" :aria-label="t('account.quotaHelp')" aria-expanded="false" aria-controls="quotaDescription">
                <i data-lucide="info" aria-hidden="true"></i>
              </button>
            </div>
            <strong id="quotaValue" aria-live="polite" v-once>—</strong>
          </div>
          <div class="quota-track" aria-hidden="true"><span id="quotaProgress"></span></div>
          <div class="quota-meta">
            <span id="quotaPercent" v-once></span>
            <span id="homeFrozenPoints" v-once></span>
            <button id="quotaRetry" class="text-link hidden" type="button">{{ t('common.retry') }}</button>
          </div>
          <p class="hidden" id="quotaDescription">{{ t('account.quotaDescription') }} {{ t('credits.reservationHelp') }}</p>
        </section>
        <nav class="account-sections" :aria-label="t('account.menu')">
          <button v-for="item in sections" :key="item.route" type="button" :data-route="item.route" :aria-label="t(item.title)">
            <i :data-lucide="item.icon" aria-hidden="true"></i>
            <span class="section-full">{{ t(item.title) }}</span>
            <span class="section-short">{{ t(item.short) }}</span>
          </button>
        </nav>
        <div class="account-tools">
          <label class="account-tool dark-mode">
            <i data-lucide="moon" aria-hidden="true"></i>{{ t('account.dark') }}
            <input class="theme-switch" type="checkbox" role="switch" data-dark-mode>
          </label>
          <LanguagePicker compact />
          <button class="account-tool" type="button" data-legal="legal.platformTerms" :aria-label="t('legal.platformTerms')">
            <span class="section-full">{{ t('legal.platformTerms') }}</span><span class="section-short">{{ t('account.termsShort') }}</span>
          </button>
          <button class="account-tool" id="accountAction" type="button">
            <i data-lucide="log-out" aria-hidden="true"></i>{{ t('auth.signOut') }}
          </button>
        </div>
      </aside>

      <section class="home-content" aria-labelledby="accountTitle">
        <header class="account-heading">
          <h1 id="accountTitle" tabindex="-1" v-once>{{ t('account.activity') }}</h1>
          <div class="home-time-filter" id="homeTimeFilter" :aria-label="t('profile.timeFilter')"></div>
          <div class="home-time-filter hidden" id="creditHistoryDateFilter" :aria-label="t('account.creditFilter')"></div>
          <button class="text-link hidden" id="paymentOrdersLink" type="button" data-route="orders">
            <i data-lucide="receipt-text" aria-hidden="true"></i>{{ t('billing.paymentOrders') }}<i data-lucide="chevron-right" aria-hidden="true"></i>
          </button>
          <button class="text-link hidden" id="ordersRefresh" type="button">
            <i data-lucide="refresh-cw" aria-hidden="true"></i>{{ t('common.refresh') }}
          </button>
        </header>

        <div id="activityPanel">
          <div class="account-tabs-row">
            <div class="account-tabs" role="tablist" :aria-label="t('profile.contentList')">
              <button v-for="[key, name] in collections" :key="key" :id="'gallery-' + key" class="home-social-tab" type="button"
                      role="tab" :data-home-view="key" aria-controls="galleryPanel" :aria-selected="key === 'creations'" :tabindex="key === 'creations' ? 0 : -1">
                <span>{{ t(name) }}</span><span class="view-count"></span>
              </button>
            </div>
            <span class="home-gallery-toolbar-note" id="homeGalleryToolbarNote" v-once>
              <i data-lucide="lock-keyhole" aria-hidden="true"></i><span data-message="account.activityHint">{{ t('account.activityHint') }}</span>
            </span>
          </div>
          <section id="galleryPanel" role="tabpanel" aria-labelledby="gallery-creations">
            <div class="home-gallery" id="homeGallery" :aria-label="t('profile.creationsLabel')" aria-busy="false"></div>
            <section class="home-gallery-state" id="homeGalleryState" role="status" aria-live="polite">
              <i data-lucide="images" aria-hidden="true"></i>
              <h3 id="homeGalleryStateTitle" v-once>
                <span data-message="profile.loadingCreations">{{ t('profile.loadingCreations') }}</span>
              </h3>
              <p id="homeGalleryStateCopy" v-once>
                <span data-message="common.pleaseWait">{{ t('common.pleaseWait') }}</span>
              </p>
              <button class="action-btn hidden" id="homeGalleryRetry" type="button">{{ t('common.reload') }}</button>
              <button class="action-btn primary hidden" id="homeStartCreating" type="button" data-route="generate">
                {{ t('generation.start') }}<i data-lucide="arrow-up-right" aria-hidden="true"></i>
              </button>
            </section>
            <div class="home-gallery-footer">
              <button class="action-btn hidden" id="homeLoadMore" type="button" v-once>
                <span data-message="common.loadMore">{{ t('common.loadMore') }}</span>
              </button>
              <p class="hidden" id="homeGalleryEnd">{{ t('profile.end') }}</p>
            </div>
          </section>
        </div>

        <div id="walletPanel" class="hidden">
          <div class="account-tabs" role="tablist" :aria-label="t('payment.topUpAndRedeem')">
            <button id="rechargeTab" type="button" role="tab" aria-controls="rechargePage" data-route="recharge">{{ t('account.online') }}</button>
            <button id="redeemTab" type="button" role="tab" aria-controls="redeemPage" data-route="redeem">{{ t('payment.redemptionCode') }}</button>
          </div>
          <section id="rechargePage" role="tabpanel" aria-labelledby="rechargeTab" class="hidden">
            <section class="recharge-order hidden" id="rechargeOrder">
              <h2>{{ t('payment.orderStatus') }}</h2>
              <div id="rechargeOrderCopy" v-once></div>
              <button class="action-btn" id="rechargeBack" type="button">{{ t('payment.backToPlans') }}</button>
              <button class="action-btn" id="rechargeRetry" type="button">{{ t('payment.checkAgain') }}</button>
              <button class="action-btn primary hidden" id="rechargeContinue" type="button" data-route="generate">{{ t('generation.continue') }}</button>
            </section>
            <div id="rechargeState" class="account-empty" role="status" v-once></div>
            <div id="checkoutChoices" class="hidden">
              <h2 id="plansLabel">{{ t('account.plans') }}</h2>
              <div id="rechargePlans" class="recharge-plans" role="group" aria-labelledby="plansLabel" v-once></div>
              <h2 id="methodsLabel">{{ t('payment.method') }}</h2>
              <div id="paymentMethodPicker" class="payment-method-picker" role="group" aria-labelledby="methodsLabel" v-once></div>
              <div class="checkout-summary">
                <div><span>{{ t('account.receive') }}</span><strong id="checkoutPoints" aria-live="polite" v-once>—</strong></div>
                <button class="action-btn primary" type="button" id="checkoutSubmit" disabled v-once>{{ t('payment.proceed') }}</button>
              </div>
              <p class="checkout-hint"><i data-lucide="info" aria-hidden="true"></i>{{ t('account.checkOrder') }}</p>
            </div>
          </section>
          <section id="redeemPage" role="tabpanel" aria-labelledby="redeemTab" class="hidden">
            <form novalidate class="redeem-card" id="redeemPanel">
              <span class="redeem-icon"><i data-lucide="ticket-check" aria-hidden="true"></i></span>
              <label for="redeemCode">{{ t('account.redeemTitle') }}</label>
              <p>{{ t('account.redeemHint') }}</p>
              <input class="input" id="redeemCode" maxlength="128" :placeholder="t('payment.enterCode')" autocomplete="off" autocapitalize="none" spellcheck="false" aria-describedby="redeemError" required>
              <p id="redeemError" role="status" aria-live="polite" v-once></p>
              <button class="action-btn primary" type="submit" id="redeemSubmit" disabled>{{ t('payment.redeem') }}</button>
            </form>
            <button type="button" class="text-link" data-route="billing"><i data-lucide="receipt-text" aria-hidden="true"></i>{{ t('credits.viewHistory') }}<i data-lucide="chevron-right" aria-hidden="true"></i></button>
          </section>
        </div>

        <div id="billingPage" class="hidden">
          <div class="account-tabs" role="tablist" :aria-label="t('billing.tabs')">
            <button id="creditsTab" type="button" role="tab" aria-controls="creditHistoryContent" data-route="billing">{{ t('billing.creditHistory') }}</button>
            <button id="ordersTab" type="button" role="tab" aria-controls="billingPageContent" data-route="orders">{{ t('billing.paymentOrders') }}</button>
          </div>
          <div id="creditHistoryContent" role="tabpanel" aria-labelledby="creditsTab" class="hidden" v-once></div>
          <div id="billingPageContent" role="tabpanel" aria-labelledby="ordersTab" class="hidden" v-once></div>
        </div>
      </section>
    </div>
  </main>
</template>
