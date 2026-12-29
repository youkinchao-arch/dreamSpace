<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { Gift, RefreshCw, Save, ShieldCheck } from 'lucide-vue-next';
import { AdminApiError, type RewardSettings, type createAdminApi } from '../admin-api';

const props = defineProps<{api:ReturnType<typeof createAdminApi>; canWrite:boolean}>();
const saved = ref<RewardSettings>();
const draft = reactive({ checkinPoints:'', invitePoints:'' });
const loading = ref(false), saving = ref(false), error = ref(''), notice = ref('');
const fields = [
  { key:'checkinPoints', label:'每日签到（点）', help:'按北京时间每天手动签到一次。' },
  { key:'invitePoints', label:'邀请新用户（点）', help:'新用户通过邮箱验证并注册后，仅奖励邀请人。' }
] as const;
const valid = (value:string) => /^\d{1,6}$/.test(value) && Number(value)<=100000;
const dirty = computed(() => !!saved.value && fields.some(f => String(saved.value![f.key]) !== draft[f.key]));
const allowed = computed(() => props.canWrite && dirty.value && !loading.value && !saving.value
  && fields.every(f => valid(draft[f.key])));
function accept(value:RewardSettings) {
  saved.value = value;
  for (const field of fields) draft[field.key] = String(value[field.key]);
}
function canLeave() {
  return !saving.value && (!dirty.value || window.confirm('奖励点数有未保存的修改，确定离开并放弃修改吗？'));
}
async function load() {
  if (loading.value || !canLeave()) return;
  loading.value=true;
  error.value=notice.value='';
  try { accept(await props.api.rewardSettings()); }
  catch (e) { error.value=e instanceof AdminApiError ? e.message : '奖励点数读取失败，请重试。'; }
  finally { loading.value=false; }
}
async function save() {
  if (!saved.value || !allowed.value) return;
  saving.value=true;
  error.value=notice.value='';
  try {
    const value=await props.api.saveRewardSettings({
      version:saved.value.version, checkinPoints:Number(draft.checkinPoints), invitePoints:Number(draft.invitePoints)
    });
    accept(value);
    notice.value='已保存。新签到与新注册按当前设置发放，已有流水不变。';
  } catch(e) { error.value=e instanceof AdminApiError ? e.message : '奖励点数保存失败，请重试。'; }
  finally { saving.value=false; }
}
function protect(event:BeforeUnloadEvent) {
  if (dirty.value || saving.value) { event.preventDefault(); event.returnValue=''; }
}
onMounted(() => { void load(); window.addEventListener('beforeunload',protect); });
onBeforeUnmount(() => window.removeEventListener('beforeunload',protect));
defineExpose({canLeave});
</script>

<template>
  <section class="settings-card reward-settings" aria-labelledby="reward-title">
    <header class="settings-card-head">
      <div class="settings-heading"><span class="settings-section-icon"><Gift aria-hidden="true"/></span>
        <div><h2 id="reward-title">奖励点数</h2><p>可分别设置 0 至 100000 的整数，填 0 暂停该项奖励。</p></div>
      </div>
      <button type="button" class="btn" :disabled="loading||saving" @click="load">
        <RefreshCw class="ui-icon" :class="{'settings-spin':loading}" aria-hidden="true"/>刷新
      </button>
    </header>
    <form @submit.prevent="save">
      <div class="pricing-body">
        <div v-if="loading" class="settings-state" role="status">正在读取奖励点数…</div>
        <div v-if="error" class="settings-inline-error" role="alert">{{error}} <button type="button" class="link" :disabled="loading||saving" @click="load">重新加载</button></div>
        <template v-if="saved&&!loading">
          <p v-if="!canWrite" class="settings-readonly"><ShieldCheck class="ui-icon" aria-hidden="true"/>当前工号仅可查看奖励点数。</p>
          <fieldset class="pricing-fields" :disabled="!canWrite||saving">
            <div class="settings-form-grid">
              <div v-for="field in fields" :key="field.key" class="reward-field">
                <label class="field" :for="field.key">{{ field.label }}</label>
                <input :id="field.key" v-model.trim="draft[field.key]" class="input" type="text" inputmode="numeric" autocomplete="off"
                  :aria-describedby="field.key+'-hint'" :aria-invalid="!valid(draft[field.key])" @input="notice=''" />
                <small :id="field.key+'-hint'" :class="{invalid:!valid(draft[field.key])}">
                  {{ !valid(draft[field.key]) ? '请输入 0 至 100000 的整数。' : Number(draft[field.key])===0 ? (dirty ? '保存后暂停此项奖励。' : '此项奖励已暂停。') : field.help }}
                </small>
              </div>
            </div>
          </fieldset>
          <p v-if="notice&&!dirty" class="pricing-notice" role="status">{{ notice }}</p>
        </template>
      </div>
      <footer v-if="saved&&!loading" class="settings-card-foot">
        <span>{{ dirty ? '有未保存修改' : '配置版本 ' + saved.version }} · 仅影响后续发放</span>
        <button type="submit" class="btn primary" :disabled="!allowed"><Save class="ui-icon" aria-hidden="true"/>{{ saving ? '保存中…' : '保存奖励点数' }}</button>
      </footer>
    </form>
  </section>
</template>
<style scoped>
.reward-field { display:grid; gap:8px; min-width:0; }
.reward-field .input { width:100%; min-width:0; }
.reward-field small { color:var(--muted); font-size:12px; line-height:1.65; }
.reward-field small.invalid { color:var(--danger,#c43c3c); }
</style>
