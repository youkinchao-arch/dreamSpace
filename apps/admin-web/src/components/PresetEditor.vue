<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue';
import { ArrowLeft, Check } from 'lucide-vue-next';
import { axesFor, specsFor } from '../draft-pricing';
import { copy, draftFrom, labels, modeName, presetSummary, publishablePreset, saleModes, validModelId, videoAxes,
  type Preset, type PresetParameters } from '../model-drafts';
import DraftParameters from './DraftParameters.vue';

const props=defineProps<{
  templates:Preset[]; source?:Preset; version:boolean; saving:boolean; error:string; conflict:boolean;
}>();
const emit=defineEmits<{back:[]; save:[fields:PresetParameters]}>();
const original=props.source;
const template=ref(props.templates.find(p=>p.code===(original?.binding?.template??original?.code))
  ?? props.templates.find(publishablePreset) ?? props.templates[0]);
const cfg=ref(draftFrom(original??template.value,true).config);
const provider=ref(original?.binding?.provider??(original?cfg.value.provider:''));
const name=ref(original?original.sourceName.slice(0,props.version?128:123)+(props.version?'':' · 副本'):'');
const video=template.value.media==='video';
const nameField=ref<HTMLInputElement>();
const providerField=ref<HTMLInputElement>();
const modelFields=ref<HTMLElement>();
const localError=ref('');
const title=props.version?'新增版本':original?'复制预设':'新增预设';
const axes=computed(()=>axesFor(cfg.value,video));
const defaults=(p:Preset)=>p.videoCapability&&!p.binding?videoAxes:p.definition.dimensions;
const selected=ref([...defaults(original??template.value)]);
const dimensions=computed(()=>axes.value.filter(k=>selected.value.includes(k)));
const count=computed(()=>specsFor(cfg.value,dimensions.value).length);
function initialModels(p:Preset) {
  if(p.binding) return copy(p.binding.models);
  if(!video) return {image:p.capability?.model??p.definition.candidate};
  return copy(p.videoCapability?.models??Object.fromEntries(saleModes(p).map(m=>[m.id,p.definition.candidate])));
}
const names=ref<Record<string,string>>(original?{...initialModels(template.value),...initialModels(original)}:{});
const ids=computed(()=>video?cfg.value.modes.map(m=>m.id):['image']);
const mandatory=(axis:string)=>!!template.value.videoCapability && videoAxes.includes(axis);
function toggle(axis:string) {
  selected.value=selected.value.includes(axis)?selected.value.filter(x=>x!==axis):[...selected.value,axis];
}
const signature=()=>JSON.stringify([template.value.code,provider.value,name.value,names.value,cfg.value.fields,cfg.value.modes,dimensions.value]);
const baseline=signature();
function leave() {
  if(props.saving) return;
  if(signature()===baseline || confirm('放弃尚未保存的预设修改？')) emit('back');
}
function beforeUnload(e:BeforeUnloadEvent) {
  if(signature()!==baseline) {e.preventDefault();e.returnValue=true;}
}
defineExpose({leave});
onMounted(()=>{ window.addEventListener('beforeunload',beforeUnload); nextTick(()=>(original?nameField:providerField).value?.focus()); });
onBeforeUnmount(()=>window.removeEventListener('beforeunload',beforeUnload));
function changeTemplate(event:Event) {
  const el=event.target as HTMLSelectElement;
  const next=props.templates.find(p=>p.code===el.value);
  if (!next) return;
  const initial=draftFrom(template.value,true).config;
  const customized=JSON.stringify([cfg.value.fields,cfg.value.modes,dimensions.value])!==
    JSON.stringify([initial.fields,initial.modes,defaults(template.value)]);
  if ((customized || video&&Object.values(names.value).some(Boolean)) &&
      !confirm('切换模板将重置模式、参数、素材限制和计价维度'+(video?'及各模式型号':'')+'，是否继续？')) {
    el.value=template.value.code;
    return;
  }
  template.value=next;
  cfg.value=draftFrom(next,true).config;
  selected.value=[...defaults(next)];
  if(video) names.value={};
  localError.value='';
}
function save() {
  localError.value='';
  if(!provider.value.trim()) {localError.value='请填写厂商名称';providerField.value?.focus();return;}
  if(!name.value.trim()) {localError.value='请填写预设名称';nameField.value?.focus();return;}
  const models:Record<string,string>={};
  for(const [index,id] of ids.value.entries()) {
    const value=names.value[id]??'';
    const gemini=template.value.capability?.protocol==='gemini_images';
    if(!validModelId(value,gemini)) {
      const field=video?'「'+modeName(template.value,id)+'」的实际型号':'实际型号';
      localError.value=field+'须以中文、英文字母或数字开头，最多 128 字符。不能含首尾空格、网址、相对路径或查询参数。'
        +(gemini?'Gemini 型号不能含斜杠或冒号。':'');
      modelFields.value?.querySelectorAll('input')[index]?.focus();
      return;
    }
    models[id]=value;
  }
  if(count.value<1||count.value>2048){localError.value='可计价规格应为 1 至 2,048 个，请调整计价维度或素材限制。';return;}
  const invalid=document.querySelector<HTMLInputElement>('.md-preset-config input:invalid');
  if(invalid){invalid.reportValidity();return;}
  emit('save',{template:template.value.code,name:name.value.trim(),provider:provider.value.trim(),models,
    fields:cfg.value.fields,modes:cfg.value.modes,dimensions:dimensions.value});
}
</script>
<template>
  <div class="md-head">
    <div><p>{{video?'视频':'图片'}}模型 / 预设库</p><h2 id="library-title">{{title}}
      <small v-if="version && original">V{{original.version}} → V{{original.version+1}}</small></h2></div>
    <button class="btn" :disabled="saving" @click="leave"><ArrowLeft/>返回列表</button>
  </div>
  <div class="md-scroll md-preset-config" :inert="saving">
    <div class="md-section">
      <p v-if="version" class="md-alert">新版本只用于之后创建的草稿。已有草稿和已发布模型继续使用原版。</p>
      <p v-else>保存后在预设库中使用，再填写节点、密钥与实际单价。{{original?'复制会分配新的预设编号。':''}}</p>
      <div class="md-pair">
        <label>厂商名称<input ref="providerField" v-model="provider" class="input" maxlength="128" placeholder="可直接输入新厂商" required></label>
        <label>预设名称<input ref="nameField" v-model="name" class="input" maxlength="128" placeholder="例如：星河创作 3.0" required></label>
      </div>
      <label>兼容模板
        <select :value="template.code" class="select" @change="changeTemplate">
          <optgroup v-for="enabled in [true,false]" :key="String(enabled)" :label="enabled?'可配置启用':'仅试算 · 暂不能发布'">
            <option v-for="p in templates.filter(t=>publishablePreset(t)===enabled)" :key="p.code" :value="p.code">
              {{p.code}} · {{p.sourceName}} · {{p.definition.protocolLabel}}
            </option>
          </optgroup>
        </select>
      </label>
      <div class="md-brief">
        <div class="md-line"><span :class="['md-chip',{'md-supported':publishablePreset(template)}]">{{publishablePreset(template)?'可配置启用':'仅试算'}}</span>
          <b>{{template.definition.protocolLabel}}</b></div>
        <p>{{presetSummary(template)}} · {{saleModes(template).map(m=>m.label).join('、')}}</p>
        <p v-if="publishablePreset(template)">请选择与厂商请求格式、响应和计费方式一致的模板。可缩小参数范围，不能改变接口协议。</p>
        <p v-else class="md-warning">此模板尚未接入生成服务，只能保存和试算。请选择已兼容的模板后再发布。</p>
      </div>
      <div ref="modelFields" class="md-stack">
        <p id="model-id-hint" class="md-sub">按供应商提供的型号填写，保留大小写、中文和中间的空格。{{template.capability?.protocol==='gemini_images'?'Gemini 型号不能含斜杠或冒号。':''}}</p>
        <label v-for="id in ids" :key="id">实际型号{{video?' · '+modeName(template,id):''}}
          <input v-model="names[id]" class="input" aria-describedby="model-id-hint" maxlength="128" required spellcheck="false"
            :placeholder="initialModels(template)[id]?'例如：'+initialModels(template)[id]:'填写供应商接口使用的模型 ID'">
        </label>
      </div>
    </div>
    <DraftParameters :key="template.code" :config="cfg" :preset="template" :locked="false"/>
    <div class="md-section">
      <div class="md-split"><h3>默认计价维度</h3><span class="md-chip">{{count>2048?'超过 2,048':count}} 个规格</span></div>
      <p>按勾选的参数组合设置单价。{{template.videoCapability?'视频必须按模式、清晰度和时长区分。':'不勾选时为统一单价。'}}</p>
      <div class="md-chips">
        <button v-for="k in axes" :key="k" :aria-pressed="dimensions.includes(k)" :disabled="mandatory(k)" @click="toggle(k)">
          <Check v-if="dimensions.includes(k)"/>{{labels[k]}}
        </button>
      </div>
    </div>
  </div>
  <div v-if="localError||error" role="alert" class="md-failure">{{localError||error}}</div>
  <footer class="md-foot">
    <button class="btn" :disabled="saving" @click="leave">取消</button>
    <button class="btn primary" :disabled="saving||conflict" @click="save">{{saving?'正在保存…':version?'保存新版本':'保存预设'}}</button>
  </footer>
</template>
