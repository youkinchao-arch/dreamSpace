<script setup lang="ts">
import { nextTick, ref } from 'vue';
import { CreditCard, Mail, MessageCircle, SlidersHorizontal } from 'lucide-vue-next';
import type { createAdminApi } from '../admin-api';
import SystemMailSettings from './SystemMailSettings.vue';
import SystemPricingSettings from './SystemPricingSettings.vue';
import RewardSettingsCard from './RewardSettingsCard.vue';
import SystemPaymentSettings from './SystemPaymentSettings.vue';
import WechatLoginSettings from './WechatLoginSettings.vue';
import TagAnalysisSettings from './TagAnalysisSettings.vue';
const props=defineProps<{api:ReturnType<typeof createAdminApi>;canWrite:boolean;onNavigateModels:()=>void}>();
const tabs = [
  { id:'basic', label:'基础设置', icon:SlidersHorizontal },
  { id:'mail', label:'邮件设置', icon:Mail },
  { id:'payment', label:'支付设置', icon:CreditCard },
  { id:'wechat', label:'微信登录', icon:MessageCircle }
] as const;
type Tab = typeof tabs[number]['id'];
const active=ref<Tab>('basic');
const mail=ref<InstanceType<typeof SystemMailSettings>>();
const pricing=ref<InstanceType<typeof SystemPricingSettings>>();
const rewards=ref<InstanceType<typeof RewardSettingsCard>>();
const payment=ref<InstanceType<typeof SystemPaymentSettings>>();
const wechat=ref<InstanceType<typeof WechatLoginSettings>>();
function canLeave() {
  switch (active.value) {
    case 'basic': return pricing.value?.canLeave()!==false && rewards.value?.canLeave()!==false;
    case 'mail': return mail.value?.canLeave()!==false;
    case 'payment': return payment.value?.canLeave()!==false;
    case 'wechat': return wechat.value?.canLeave()!==false;
  }
}
function select(tab:Tab) { if(tab!==active.value && canLeave()) active.value=tab; }
async function key(event:KeyboardEvent) {
  if (!['ArrowLeft','ArrowRight','Home','End'].includes(event.key)) return;
  event.preventDefault();
  const previous = tabs.findIndex(t => active.value===t.id);
  const offset = event.key==='ArrowLeft' ? -1 : 1;
  const index = event.key==='Home' ? 0 : event.key==='End' ? tabs.length-1 : (previous+offset+tabs.length)%tabs.length;
  select(tabs[index].id);
  await nextTick();
  document.getElementById(`settings-tab-${active.value}`)?.focus();
}
defineExpose({canLeave});
</script>
<template>
  <div class="system-settings">
    <nav class="settings-tabs settings-sections" role="tablist" aria-label="系统设置分类">
      <button v-for="tab in tabs" :id="'settings-tab-'+tab.id" :key="tab.id" class="settings-tab"
              type="button" role="tab" :class="{active:active===tab.id}" :aria-selected="active===tab.id"
              :aria-controls="'settings-'+tab.id" :tabindex="active===tab.id?0:-1"
              @click="select(tab.id)" @keydown="key"><component :is="tab.icon" aria-hidden="true"/>{{ tab.label }}</button>
    </nav>
    <div v-if="active==='basic'" id="settings-basic" role="tabpanel" aria-labelledby="settings-tab-basic"><SystemPricingSettings ref="pricing" :api="api" :can-write="canWrite"/><TagAnalysisSettings :api="api" :can-write="canWrite" :on-navigate-models="onNavigateModels"/><RewardSettingsCard ref="rewards" :api="api" :can-write="canWrite"/></div>
    <div v-else-if="active==='mail'" id="settings-mail" role="tabpanel" aria-labelledby="settings-tab-mail"><SystemMailSettings ref="mail" :api="api" :can-write="canWrite"/></div>
    <div v-else-if="active==='payment'" id="settings-payment" role="tabpanel" aria-labelledby="settings-tab-payment"><SystemPaymentSettings ref="payment" :api="api" :can-write="canWrite"/></div>
    <div v-else id="settings-wechat" role="tabpanel" aria-labelledby="settings-tab-wechat">
      <WechatLoginSettings ref="wechat" :api="api" :can-write="canWrite"/>
    </div>
  </div>
</template>
