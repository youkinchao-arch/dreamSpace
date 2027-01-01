<script setup lang="ts">
import {computed} from 'vue';
import {FileImage,CheckCircle2,AlertCircle} from 'lucide-vue-next';
import {modeName,simulatedSize,fieldOrder,fieldText,labels,roleNames,roles,unitNames,type Assessment,type Config,type Preset,type Selection} from '../model-drafts';
import {specTitle} from '../draft-pricing';

const props=defineProps<{preset:Preset;config:Config;selection:Selection;result?:Assessment;loading:boolean;prices:boolean}>();
const emit=defineEmits<{mode:[id:string];locate:[spec:string];configure:[]}>();
const mode=computed(()=>props.config.modes.find(m=>m.id===props.selection.mode)!);
const fields=computed(()=>({...props.config.fields,...mode.value.fields}));
const size=computed(()=>simulatedSize(props.preset,fields.value,props.selection));
const quote=computed(()=>props.result?.quote);
const inputKeys=computed(()=>roles.filter(k=>mode.value.inputs[k]&&mode.value.inputs[k].max!==0));
const label=(id:string)=>modeName(props.preset,id);
</script>

<template>
  <div class="md-section">
    <div class="md-split"><h3>用户视角预览</h3><span class="md-chip">仅试算 · 不扣点</span></div>
    <div class="md-composer">
      <strong>{{config.name}}</strong>
      <p v-if="config.description">{{config.description}}</p>
      <div class="md-chips" aria-label="预览模式">
        <button v-for="m in config.modes" :key="m.id" :aria-pressed="selection.mode===m.id" @click="emit('mode',m.id)">{{label(m.id)}}</button>
      </div>
      <div v-if="inputKeys.length" class="md-materials">
        <label v-for="k in inputKeys" :key="k">
          <FileImage/><span>{{roleNames[k]}} · {{mode.inputs[k].min?'必填':'可选'}}
            <small>{{mode.inputs[k].max===null?'上限待核':'最多 '+mode.inputs[k].max+' 份'}}{{mode.inputs[k].seconds?' · ≤ '+mode.inputs[k].seconds+' 秒':''}}</small>
          </span>
          <input v-model.number="selection.inputs[k]" type="number" min="0" :max="mode.inputs[k].max??64" placeholder="0"
            class="input" :aria-label="roleNames[k]+'试算数量'">
        </label>
      </div>

      <p v-if="inputKeys.length">用数量模拟素材，不上传文件。{{mode.total?'合计最多 '+mode.total+' 份。':''}}</p>
      <div class="md-preview-fields">
        <label v-for="key in fieldOrder.filter(k=>fields[k])" :key="key">{{labels[key]}}
          <select v-model="selection.values[key]" class="select" :disabled="fields[key].length===1">
            <option v-for="value in fields[key]" :key="value" :value="value">{{fieldText(key,value,preset.media)}}</option>
          </select>
        </label>
      </div>
      <p v-if="preset.capability?.fixedFormat">输出格式 · {{preset.capability.fixedFormat}}（固定）</p>
      <p v-if="size" class="md-preview-size" aria-live="polite">{{selection.values.ratio==='自动'?'自动 → ':''}}{{size}}</p>
      <p v-if="preset.capability">参考 {{selection.inputs.image||0}} 张 · 输出 {{selection.values.count}} 张，按输出张数计费。</p>
      <div class="md-estimate" aria-live="polite">
        <span v-if="loading">正在校验组合…</span>
        <span v-else-if="!result">等待校验</span>
        <span v-else-if="!prices">当前工号无价格查看权限</span>
        <template v-else-if="quote">
          <div><strong>预计 {{quote.total.toLocaleString('zh-CN')}} 点</strong>
            <span v-if="quote.promotional" class="status ok">活动价</span></div>
          <span>{{quote.points}} 点/{{unitNames[quote.unit]}}{{quote.unit==='second'?' × '+quote.seconds+' 秒':''}} × {{quote.count}} {{preset.media==='image'?'张':'段'}}</span>
        </template>
        <button v-else-if="result.selectedSpec" class="link" @click="emit('locate',result.selectedSpec)">
          {{specTitle(result.selectedSpec,preset)}} 待定价，查看价格行
        </button>
      </div>
      <p class="md-warning" v-if="result?.missingInputs.length">还需添加：{{result.missingInputs.map(k=>roleNames[k]).join('、')}}。当前按最低必填数量估算。</p>
    </div>
  </div>
  <div v-if="result" class="md-section">
    <h3>草稿校验</h3>
    <div class="md-checks">
      <div v-if="result.missing.length"><AlertCircle/>待配置：{{result.missing.join('、')}}<button class="link" @click="emit('configure')">去填写</button></div>
      <div v-if="result.missingPrices"><AlertCircle/>还有 {{result.missingPrices}} 个规格未定价<button class="link" @click="emit('locate','missing')">筛选缺价</button></div>
      <div v-if="preset.capability && !result.missing.length && result.missingPrices===0" class="md-good"><CheckCircle2/>配置及价格已填写</div>
      <p v-if="preset.capability">发布前还会检查型号、素材范围和价格确认状态。预览不会调用渠道。</p>
      <p v-else class="md-warning">待接入 · 暂不能发布。当前只可保存和试算。</p>
    </div>
    <template v-if="result.changes.length"><b>本次变更</b><p>{{result.changes.join('、')}}</p></template>
  </div>
</template>
