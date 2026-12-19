<script setup lang="ts">
import { ref, computed, onMounted, onBeforeUnmount, nextTick } from 'vue';
import { useI18n } from 'vue-i18n';
import { setLocale, supportedLocales } from './i18n.js';
const props=withDefaults(defineProps<{compact?:boolean}>(),{compact:false});
const {t,locale}=useI18n({useScope:'global'});const open=ref(false),host=ref<HTMLElement>();
const selected=computed(()=>supportedLocales.find(item=>item.id===locale.value)||supportedLocales[0]);
async function show(){open.value=!open.value;if(open.value){await nextTick();host.value?.querySelector<HTMLButtonElement>('[aria-checked="true"]')?.focus();}}
async function choose(value:string){await setLocale(value);open.value=false;host.value?.querySelector<HTMLButtonElement>('.language-trigger')?.focus();}
function key(event:KeyboardEvent){if(event.key==='Escape'){event.preventDefault();open.value=false;host.value?.querySelector<HTMLButtonElement>('.language-trigger')?.focus();return;}const options=[...host.value?.querySelectorAll<HTMLButtonElement>('[role="menuitemradio"]')||[]],index=options.indexOf(document.activeElement as HTMLButtonElement);let next=index;if(event.key==='ArrowDown')next=(index+1)%options.length;else if(event.key==='ArrowUp')next=(index+options.length-1)%options.length;else if(event.key==='Home')next=0;else if(event.key==='End')next=options.length-1;else return;event.preventDefault();options[next]?.focus();}
const outside=(event:Event)=>{if(!host.value?.contains(event.target as Node))open.value=false;};
onMounted(()=>document.addEventListener('pointerdown',outside));onBeforeUnmount(()=>document.removeEventListener('pointerdown',outside));
</script>
<template>
<div ref="host" class="language-control" :class="{'language-account':!compact}">
 <button type="button" class="utility-button language-trigger" :aria-label="t('language.choose')" aria-haspopup="menu" :aria-expanded="open" @click="show"><span class="language-flag" aria-hidden="true">{{selected.flag}}</span><span>{{compact?selected.short:t('language.title')}}</span><span v-if="!compact" class="language-current">{{selected.name}}</span><span aria-hidden="true">⌄</span></button>
 <div v-if="open" class="language-menu" role="menu" :aria-label="t('language.choose')" @keydown="key"><button v-for="item in supportedLocales" :key="item.id" class="language-option" :class="{active:item.id===locale}" type="button" role="menuitemradio" :aria-checked="item.id===locale" :lang="item.id" @click="choose(item.id)"><span class="language-flag" aria-hidden="true">{{item.flag}}</span><span>{{item.name}}</span><span aria-hidden="true">{{item.id===locale?'✓':''}}</span></button></div>
</div>
</template>
