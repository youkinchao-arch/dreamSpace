<script setup lang="ts">
import { imageAddressHelp, imageBase, type NodeForm } from '../model-configuration';
const props = defineProps<{ title: string; role: 'primary' | 'backup'; modelValue: NodeForm; required: boolean; reference: boolean }>();
const emit = defineEmits<{ (event: 'update:modelValue', value: NodeForm): void }>();
function update<K extends keyof NodeForm>(key: K, value: NodeForm[K]) {
  emit('update:modelValue', { ...props.modelValue, [key]: value });
}
</script>

<template>
  <fieldset class="node">
    <legend>{{ title }}</legend>
    <div class="grid-2">
      <label class="field">节点名称
        <input class="input" :value="modelValue.nodeName" @input="update('nodeName', ($event.target as HTMLInputElement).value)" required>
      </label>
      <label class="field">请求协议
        <select class="select" :value="modelValue.protocol" @change="update('protocol', ($event.target as HTMLSelectElement).value as NodeForm['protocol'])">
          <option value="openai_images">OpenAI Images API</option>
          <option value="xai_images">xAI Imagine API</option>
          <option value="custom" disabled>自定义适配器（尚未接入）</option>
        </select>
      </label>
    </div>
    <label class="field">API 地址 / Base URL
      <small class="field-help">{{ imageAddressHelp }}</small>
      <input class="input" type="url" :value="modelValue.baseUrl" @input="update('baseUrl', ($event.target as HTMLInputElement).value)" required placeholder="https://api.example.com">
      <template v-if="imageBase(modelValue.baseUrl)">
        <small class="field-help mono md-path">文生图 · {{imageBase(modelValue.baseUrl)}}/images/generations</small>
        <small v-if="reference && modelValue.protocol==='openai_images'" class="field-help mono md-path">参考图 · {{imageBase(modelValue.baseUrl)}}/images/edits</small>
      </template>
    </label>
    <label class="field">API Key <small>（仅新节点或地址/协议变更时必填）</small>
      <input class="input" type="password" :value="modelValue.apiKey" @input="update('apiKey', ($event.target as HTMLInputElement).value)" :required="required" autocomplete="new-password" placeholder="只写不回显">
    </label>
    <div class="grid-2">
      <label class="field">超时时间（秒）
        <input class="input" type="number" min="1" max="300" step="0.001" :value="modelValue.timeoutSeconds" @input="update('timeoutSeconds', ($event.target as HTMLInputElement).value)" required>
      </label>
      <label class="field">最大重试次数
        <input class="input" type="number" min="0" max="5" step="1" :value="modelValue.maxRetries" @input="update('maxRetries', ($event.target as HTMLInputElement).value)" required>
      </label>
    </div>
  </fieldset>
</template>
