<script setup lang="ts">
import {computed, reactive, ref} from 'vue';
import {Check, ChevronDown} from 'lucide-vue-next';
import DraftFields from './DraftFields.vue';
import {copy,relayImage,videoChoice,modeChoice, referenceMode, referenceLimit, roleNames, roles, type Choice, type Config, type Input, type Mode, type Preset} from '../model-drafts';

const props=defineProps<{config:Config;preset:Preset;locked:boolean;original?:boolean}>();
const video=computed(()=>props.original?null:props.preset.videoCapability);
const source=computed(()=>video.value?{fields:video.value.options,modes:video.value.modes}:props.preset.definition);
const stored=reactive<Record<string,Choice>>({});
const selected=ref(props.config.modes[0].id);
const cap=props.preset.capability;
const relay=relayImage(props.preset);
const constraints=computed(()=>props.preset.binding?.choices.find(m=>m.id===current.value.id));
const current=computed(()=>props.config.modes.find(m=>m.id===selected.value) ?? props.config.modes[0]);
const definition=computed(()=>source.value.modes.find(m=>m.id===current.value.id)!);
const hasInputs=computed(()=>Object.keys(current.value.inputs).length>0);
const modeLabel=(id:string)=>source.value.modes.find(m=>m.id===id)?.label;
function enabled(id:string){return props.config.modes.some(m=>m.id===id);}
function toggle(m:Mode) {
  const active=props.config.modes;
  const i=active.findIndex(v=>v.id===m.id);
  if(i>=0 && active.length>1) {
    stored[m.id]=active.splice(i,1)[0];
    if(selected.value===m.id) selected.value=active[0].id;
  } else if(i<0) {
    active.push(stored[m.id]||(props.preset.binding && copy(props.preset.binding.choices.find(c=>c.id===m.id)!))||(video.value?videoChoice(m):referenceMode(modeChoice(m),props.preset)));
    selected.value=m.id;
  }
}
function primary(event:Event) {
  const id=(event.target as HTMLSelectElement).value;
  const modes=props.config.modes;
  modes.unshift(...modes.splice(modes.findIndex(m=>m.id===id),1));
  selected.value=id;
}
function formats(key:string) {
  const available=constraints.value?.inputs[key]?.formats;
  if(available?.length) return available;
  if(video.value || relay) return ['PNG','JPEG'];
  return (key==='video'||key==='source')?['MP4','MOV','WebM']:key==='audio'?['MP3','WAV','M4A']:['PNG','JPEG','WebP'];
}
function number(e:Event) {
  const el=e.target as HTMLInputElement;
  return el.value==='' ? null : el.valueAsNumber;
}
function choose(input:Input,fmt:string) {
  const i=input.formats.indexOf(fmt);
  if(i===-1) input.formats.push(fmt);
  else input.formats.splice(i,1);
}
</script>

<template>
  <div class="md-section">
    <h3>开放参数与默认值</h3><p>每组至少保留一项。按勾选顺序展示，默认项排在首位。</p>
    <p v-if="original" class="md-warning">以下为原稿设置，请先在上方核对差异并调整规格。</p>
    <p v-else-if="locked" class="md-warning">已定价的参数范围需要有定价权限的管理员调整。</p>
    <fieldset :disabled="locked" class="md-stack">
      <DraftFields :source="original||preset.binding?source.fields:(cap?.options??source.fields)" :selected="config.fields" :media="preset.media"/>
      <p v-if="cap?.fixedFormat">输出格式 · {{cap.fixedFormat}}（固定）</p>
      <div class="md-field">
        <div class="md-split"><b>生成模式</b>
          <label v-if="config.modes.length>1" class="md-default">默认
            <select :value="config.modes[0].id" aria-label="默认生成模式" @change="primary">
              <option v-for="m in config.modes" :key="m.id" :value="m.id">{{modeLabel(m.id)}}</option>
            </select>
          </label>
        </div>
        <div class="md-chips">
          <button v-for="m in source.modes" :key="m.id" :aria-pressed="enabled(m.id)"
            :disabled="enabled(m.id)&&config.modes.length===1" @click="toggle(m)"><Check v-if="enabled(m.id)"/>{{m.label}}</button>
        </div>
      </div>
    </fieldset>
  </div>
  <div class="md-section">
    <div class="md-split">
      <h3>模式与素材</h3>
      <select v-model="selected" class="select" aria-label="查看模式要求">
        <option v-for="m in config.modes" :key="m.id" :value="m.id">{{modeLabel(m.id)}}</option>
      </select>
    </div>
    <div v-if="cap && current.id==='reference'" class="md-brief">
      <b>本次最多 {{referenceLimit(current)}} 张参考图</b>
      <p>预设 {{definition.inputs.image.max}} 张 · 渠道上限 {{cap.maxReferences}} 张 · 数量和合计上限取较小值。</p>
      <p v-if="constraints">按预设的文件格式与容量上限配置，可再缩小范围。</p>
      <p v-else>容量留空按平台上限：单张 10 MB，合计 {{cap.maxTotalMb}} MB。</p>
    </div>
    <p v-else>{{definition.note}}</p>
    <fieldset class="md-stack" :disabled="locked">
      <DraftFields :source="definition.fields" :selected="current.fields" :media="preset.media"/>

      <template v-if="hasInputs">
        <div class="md-pair">
          <label>素材合计上限（份）
            <input class="input" type="number" min="1" :max="Math.min(cap?.maxReferences??64,definition.total??64)" placeholder="待核对"  :disabled="!!video" :value="current.total"
              @input="current.total=number($event)">
          </label>
          <label>总大小上限（MB）
            <input class="input" type="number" min="1" :max="constraints?.totalMb??(video?10:cap?.maxTotalMb??10240)" :placeholder="cap?String(cap.maxTotalMb):'待核对'" :value="current.totalMb"
              @input="current.totalMb=number($event)">
          </label>
        </div>
        <details v-for="role in roles.filter(k=>current.inputs[k])" :key="current.id+role" class="md-role" open>
          <summary>{{roleNames[role]}} <small>{{current.inputs[role].min?'必填':'可选'}} · {{current.inputs[role].max===null?'上限待核':'最多 '+current.inputs[role].max+' 份'}}</small><ChevronDown/></summary>
          <div class="md-pair">
            <label>最少数量<input v-model.number="current.inputs[role].min" type="number" class="input"
                :disabled="!!video" :min="definition.inputs[role].min" :max="cap?1:current.inputs[role].max??64"></label>
            <label>最多数量<input :value="current.inputs[role].max" type="number" class="input" placeholder="待核对"
              :disabled="!!video" :min="current.inputs[role].min" :max="Math.min(cap?.maxReferences??64,definition.inputs[role].max??64)" @input="current.inputs[role].max=number($event)"></label>
            <label>单个文件（MB）<input :value="current.inputs[role].fileMb" class="input" type="number" min="1" :max="constraints?.inputs[role].fileMb??(video||cap?10:10240)"
              :placeholder="cap?'10':'待核对'" @input="current.inputs[role].fileMb=number($event)"></label>
            <label v-if="['audio','video','source'].includes(role)">最长时长（秒）
              <input :value="current.inputs[role].seconds" type="number" class="input" min="1" :max="definition.inputs[role].seconds??3600"
                placeholder="待核对" @input="current.inputs[role].seconds=number($event)">
            </label>
          </div>
          <span class="md-caption">允许的输入格式 · {{video||relay||constraints?.inputs[role].formats.length?'至少选择一种':cap?'留空允许全部三种格式':'不勾选表示待核对'}}</span>
          <div class="md-chips">
            <button v-for="fmt in formats(role)" :key="fmt" :aria-pressed="current.inputs[role].formats.includes(fmt)"
              :disabled="(!!video||relay||!!constraints?.inputs[role].formats.length) && current.inputs[role].formats.length===1 && current.inputs[role].formats.includes(fmt)" @click="choose(current.inputs[role],fmt)">{{fmt}}</button>
          </div>
        </details>
      </template>
    </fieldset>
  </div>
</template>
