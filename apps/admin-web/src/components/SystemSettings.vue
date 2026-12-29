<script setup lang="ts">
import { nextTick, ref } from 'vue';
import { CreditCard, Mail, SlidersHorizontal } from 'lucide-vue-next';
import type { createAdminApi } from '../admin-api';
import SystemMailSettings from './SystemMailSettings.vue';
import SystemPricingSettings from './SystemPricingSettings.vue';
import RewardSettingsCard from './RewardSettingsCard.vue';
import SystemPaymentSettings from './SystemPaymentSettings.vue';
import TagAnalysisSettings from './TagAnalysisSettings.vue';
const props=defineProps<{api:ReturnType<typeof createAdminApi>;canWrite:boolean;onNavigateModels:()=>void}>();
const active=ref<'basic'|'mail'|'payment'>('basic');
const mail=ref<InstanceType<typeof SystemMailSettings>>();
const pricing=ref<InstanceType<typeof SystemPricingSettings>>();
const rewards=ref<InstanceType<typeof RewardSettingsCard>>();
const payment=ref<InstanceType<typeof SystemPaymentSettings>>();
function canLeave() { return active.value==='basic' ? pricing.value?.canLeave()!==false && rewards.value?.canLeave()!==false : active.value==='mail' ? mail.value?.canLeave()!==false : payment.value?.canLeave()!==false; }
function select(tab:'basic'|'mail'|'payment') { if(tab!==active.value&&canLeave()) active.value=tab; }
async function key(event:KeyboardEvent) {
  if(!['ArrowLeft','ArrowRight','Home','End'].includes(event.key)) return;
  event.preventDefault(); select(event.key==='Home'?'basic':event.key==='End'?'payment':active.value==='basic'?'mail':active.value==='mail'?'payment':'basic');
  await nextTick(); document.getElementById(`settings-tab-${active.value}`)?.focus();
}
defineExpose({canLeave});
</script>
<template>
  <div class="system-settings">
    <nav class="settings-tabs" role="tablist" aria-label="系统设置分类">
      <button id="settings-tab-basic" class="settings-tab" :class="{active:active==='basic'}" role="tab" :aria-selected="active==='basic'" aria-controls="settings-basic" :tabindex="active==='basic'?0:-1" @click="select('basic')" @keydown="key"><SlidersHorizontal aria-hidden="true"/>基础设置</button>
      <button id="settings-tab-mail" class="settings-tab" :class="{active:active==='mail'}" role="tab" :aria-selected="active==='mail'" aria-controls="settings-mail" :tabindex="active==='mail'?0:-1" @click="select('mail')" @keydown="key"><Mail aria-hidden="true"/>邮件设置</button>
      <button id="settings-tab-payment" class="settings-tab" :class="{active:active==='payment'}" role="tab" :aria-selected="active==='payment'" aria-controls="settings-payment" :tabindex="active==='payment'?0:-1" @click="select('payment')" @keydown="key"><CreditCard aria-hidden="true"/>支付设置</button>
    </nav>
    <div v-if="active==='basic'" id="settings-basic" role="tabpanel" aria-labelledby="settings-tab-basic"><SystemPricingSettings ref="pricing" :api="api" :can-write="canWrite"/><TagAnalysisSettings :api="api" :can-write="canWrite" :on-navigate-models="onNavigateModels"/><RewardSettingsCard ref="rewards" :api="api" :can-write="canWrite"/></div>
    <div v-else-if="active==='mail'" id="settings-mail" role="tabpanel" aria-labelledby="settings-tab-mail"><SystemMailSettings ref="mail" :api="api" :can-write="canWrite"/></div>
    <div v-else id="settings-payment" role="tabpanel" aria-labelledby="settings-tab-payment"><SystemPaymentSettings ref="payment" :api="api" :can-write="canWrite"/></div>
  </div>
</template>
