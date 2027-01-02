export type Media = 'image' | 'video';
export type Fields = Record<string, string[]>;
export type Unit = 'image' | 'clip' | 'second';
export interface Limit { min:number; max:number|null; seconds:number|null }
export interface Input extends Limit { formats:string[]; fileMb:number|null }
export interface Mode {
  id:string; label:string; note:string; fields:Fields; inputs:Record<string,Limit>; total:number|null;
}
export interface Choice {
  id:string; fields:Fields; inputs:Record<string,Input>; total:number|null; totalMb:number|null;
}
export interface Capability {
  adapter:string; protocol:string; model:string; maxReferences:number; maxTotalMb:number; timeoutMs:number;
  options?:Fields; fixedFormat?:string|null;
  paths:string[]; sizes:Record<string,Record<string,string>>;
}
export interface VideoCapability {
  protocol:string; model:string; submitPath:string; queryPath:string;
  models:Record<string,string>; options:Fields; modes:Mode[];
  materials?:{maxImages:number;maxVideos:number}|null;
}
// Keep upstream IDs verbatim. Internal catalog codes have a separate ASCII-only contract.
export function validModelId(value:string, gemini=false):boolean {
  return /^[a-zA-Z0-9㐀-䶿一-鿿][a-zA-Z0-9㐀-䶿一-鿿 ._:/-]{0,127}$/u.test(value)
    && !/([ /]$|\.\.|\/\/|\/\.(\/|$)|:\/)/.test(value) && !(gemini && /[/:]/.test(value));
}

export interface PresetParameters {
  template:string; name:string; provider:string; models:Record<string,string>;
  fields:Fields; modes:Choice[]; dimensions:string[];
}
export interface PresetOperation {
  requestId:string; action:'create'|'version'|'archive'|'restore';
  code?:string; expectedRevision:number; parameters?:PresetParameters;
}
export interface PresetReceipt { code:string; version:number; revision:number; archived:boolean }
export interface Preset {
  binding?:{template:string;provider:string;models:Record<string,string>;choices:Choice[]}|null;
  revision:number; archived:boolean; onSale:number;
  videoCapability?:VideoCapability|null;
  capability?:Capability|null;
  code:string; version:number; media:Media; sourceName:string; configured:number;
  definition:{
    displayName:string; protocol:string; protocolLabel:string; candidate:string; state:string; note:string;
    fields:Fields; modes:Mode[]; dimensions:string[];
  };
}
export interface Endpoint { url:string; timeoutMs:number; maxRetries:number }
export interface Config {
  name:string; englishName:string; description:string; englishDescription:string; sortOrder:number;
  preferred:boolean; provider:string; protocol:string; modelId:string; primary:Endpoint; backup:Endpoint|null;
  fields:Fields; modes:Choice[];
}
export interface Price { spec:string; unit:Unit; points:number; promo:number|null }
export interface Pricing { dimensions:string[]; rows:Price[]; promoStart:string|null; promoEnd:string|null }
export interface Keys { primary:boolean; backup:boolean }
export interface Draft {
  id:string|null; version:number; preset:Preset; config:Config; keys:Keys; pricing:Pricing|null;
}
export interface Saved { id:string; version:number }
export interface Page<T> { items:T[]; total:number }
export interface Summary extends Saved {
  publishable:boolean; priceConfirmed:boolean|null; adjustments?:string[];
  presetCode:string; presetVersion:number; name:string; modelId:string; modes:string[]; modeLabels?:string[];
  keys:Keys; backup:boolean; missing:string[]; missingPrices:number|null; priceCount:number|null;
  startingPoints:number|null; startingUnit:Unit|null; updatedAt:string;
}
export interface Change extends Saved {
  presetCode:string; name:string; actor:string; createdAt:string; changes:string[];
}
export interface Selection { mode:string; values:Record<string,string>; inputs:Record<string,number> }
interface Base {
  expectedVersion:number; presetCode:string; presetVersion:number; config?:Config; pricing?:Pricing;
}
export interface Save extends Base { requestId:string; primaryKey?:string; backupKey?:string }
export interface Preview extends Base { id:string|null; newPrimary:boolean; newBackup:boolean; selection:Selection }
export interface Assessment {
  missing:string[]; missingPrices:number|null; priceCount:number|null; changes:string[];
  selectedSpec:string|null; missingInputs:string[];
  quote:{ spec:string; unit:Unit; points:number; count:number; seconds:number; promotional:boolean; single:number; total:number }|null;
}
export interface Rights { edit:boolean; prices:boolean; priceEdit:boolean; revoke?:boolean; transfer?:boolean }
export interface Publication {
  pendingChanges:boolean; maxReferences:number; materials?:VideoCapability['materials'];
  id:string; modelId:string; draftId:string|null; draftVersion:number|null; draftHead:number|null;
  name:string; version:number; enabled:boolean; available:boolean; reference:boolean; backup:boolean;
  inFlight:number; priceSource:'system'|'independent'; minimum:number|null; resolutions:string[]; modes:string[];
}
export interface PublicationDirectory { mediaReady?:boolean; revision:number; defaultId:string|null; items:Publication[] }
export interface PriceDifference { beforeUnit?:Unit|null; afterUnit?:Unit|null; spec:string; before:number|null; after:number|null; beforePromo:number|null; afterPromo:number|null }
export interface Readiness {
  revision:number; defaultId:string|null; version:number; draftVersion:number; approved:boolean;
  missing:string[]; changes:string[]; requestPath:string|null; priceDifferences:PriceDifference[]; minimum?:number|null;
}
export interface PublicationChange {
  requestId:string; expectedRevision:number; expectedVersion:number; action:'publish'|'enable'|'disable'|'default'|'revoke'|'archive';
  draftVersion?:number; makeDefault?:boolean; replacementId?:string; role?:'primary'|'backup';
}
export interface PublicationReceipt { id:string; version:number; enabled:boolean; revision:number; defaultId:string|null; inFlight:number }
export interface PublicationAudit {
  publication_id:string; display_name:string; actor:string; operation:PublicationChange['action']; created_at:string;
  previous_version:string|null; version:string; before_default:string|null; after_default:string|null; role:string|null;
}
export function operationId() {
  if (crypto.randomUUID) return crypto.randomUUID();
  // Private-network HTTP deployments may not expose randomUUID.
  const data=crypto.getRandomValues(new Uint8Array(16));
  data[6]=(data[6]&15)|64; data[8]=(data[8]&63)|128;
  const hex=Array.from(data,v=>v.toString(16).padStart(2,'0')).join('');
  return [hex.slice(0,8),hex.slice(8,12),hex.slice(12,16),hex.slice(16,20),hex.slice(20)].join('-');
}
export const publishablePreset = (p:Preset) => Boolean(p.media==='video'?p.videoCapability:p.capability);
export const saleModes=(p:Preset)=>p.videoCapability?.modes??p.definition.modes;
export const modeName=(p:Preset,id:string)=>saleModes(p).find(m=>m.id===id)?.label
  ??p.definition.modes.find(m=>m.id===id)?.label??id;
export const videoAxes=['mode','resolution','duration'];
export function videoChoice(m:Mode):Choice {
  const c=modeChoice(m);
  for(const input of Object.values(c.inputs)) Object.assign(input,{formats:['PNG','JPEG'],fileMb:10});
  if(c.total) c.totalMb=10;
  return c;
}
export const relayImage=(p:Preset)=>p.capability?.adapter?.startsWith('relay_image')??false;
export const taskVideo=(p:Preset)=>p.videoCapability?.submitPath==='/v1/videos';
export function referenceMode(c:Choice,p:Preset):Choice {
  const image=c.inputs.image, cap=p.capability;
  if(c.id!=='reference' || !image || !cap) return c;
  const max=Math.min(cap.maxReferences,p.definition.modes.find(m=>m.id===c.id)?.inputs.image.max??cap.maxReferences);
  return {...c, total:max, totalMb:c.totalMb??cap.maxTotalMb, inputs:{...c.inputs,
    image:{...image,min:1,max,fileMb:image.fileMb??10,formats:relayImage(p)?['PNG','JPEG']:image.formats.length?image.formats:['JPEG','PNG','WebP']}}};
}
export function referenceLimit(c?:Choice) {
  return c?.inputs.image ? Math.min(c.inputs.image.max??64,c.total??64) : 0;
}
export function simulatedSize(p:Preset,_fields:Fields,selection:Selection,_example?:string) {
  const {resolution,ratio}=selection.values;
  const sizes=p.capability?.sizes?.[resolution];
  if(!sizes) return '';
  if(ratio==='自动') {
    if(relayImage(p) && resolution!=='默认' && p.capability?.adapter!=='relay_image_seedream_2k')
      return '此档位需要手选画幅或在提示词中指定比例';
    return '提示词优先，未指定时由模型决定画幅';
  }
  const selected=ratio;
  if(relayImage(p) && ratio==='默认')return (resolution==='默认'?'模型默认尺寸':resolution)+' · 以实际成图像素为准';
  if(sizes[selected]==='auto') return selected+' · '+resolution+' · 以实际成图像素为准';
  return sizes[selected]?selected+' · '+sizes[selected].replace('x',' × ')+' px':'';
}
export const unitNames = { image:'张', clip:'段', second:'秒' };
export const labels:Record<string,string> = {
  mode:'生成模式', resolution:'分辨率', quality:'质量', complexity:'复杂度', format:'输出格式',
  ratio:'画幅', duration:'时长', count:'数量', references:'参考图数量', audio:'含音频素材', source:'含源视频',
};
export const roleNames:Record<string,string> = {
  image:'参考图', video:'参考视频', audio:'参考音频', first:'首帧', last:'尾帧', middle:'中间帧', source:'源视频',
};
export const fieldOrder = ['resolution','duration','ratio','quality','complexity','format','count'];
export const roles = ['first','middle','last','image','source','video','audio'];
export function fieldText(key:string, value:string, media:Media) {
  if (key==='resolution' && value==='默认') return '自适应';
  if (key === 'duration') return value + ' 秒';
  if (key === 'count') return value + (media==='image' ? ' 张' : ' 段');
  return value;
}
export const copy = <T>(value:T):T => JSON.parse(JSON.stringify(value));
export const blocked = (field:string, option:string) => field==='format' && ['GIF','SVG'].includes(option);
export const newNode = (preset?:Preset):Endpoint => ({url:'',timeoutMs:preset?.capability?.timeoutMs??30000,maxRetries:preset?.videoCapability?0:1});
export function modeChoice(m:Mode):Choice {
  const inputs = Object.fromEntries(Object.entries(m.inputs).map(([k,v])=>[k,{ ...v, formats:[],fileMb:null }]));
  return {id:m.id, fields:copy(m.fields),inputs,total:m.total,totalMb:null};
}

function publicName(p:Preset) {
  if (p.binding) return p.definition.displayName;
  const options=p.capability?.options;
  const title=p.definition.displayName;
  if (p.capability?.protocol==='gemini_images') return title.replace(/（官方）$/,'')+' · '+p.code;
  if (!options) return title;
  if (options.quality) return title+' · 可选质量';
  return p.capability?.fixedFormat ? title+' · 标准版' : title;
}

export function durationSummary(values:string[]) {
  const all=values.map(Number).sort((a,b)=>a-b);
  if(all.length>3 && all.every((n,i)=>n===all[0]+i)) return all[0]+'–'+all.at(-1)+' 秒';
  return all.join(' / ')+' 秒';
}

export function presetSummary(p:Preset) {
  if (p.videoCapability && taskVideo(p)) return [p.videoCapability.options.resolution.join(' / '),
    durationSummary(p.videoCapability.modes[0].fields.duration),p.videoCapability.materials
      ? '文字 / 参考图 '+p.videoCapability.materials.maxImages+' 张 / 参考视频 '+p.videoCapability.materials.maxVideos+' 段'
      : '文字生视频'].join(' · ');
  if (relayImage(p)) return (p.definition.fields.resolution??[]).map(v=>fieldText('resolution',v,p.media)).join(' / ')+' · 按张制作';
  if (p.binding && p.media==='video') return [p.definition.fields.resolution?.join(' / '),
    ...new Set(p.definition.modes.map(m=>m.fields.duration?.join(' / ')).filter(Boolean).map(d=>d+' 秒'))].filter(Boolean).join(' · ');
  if (p.videoCapability) return '720p / 1080p · 5 / 10 秒 · 横屏或竖屏 · 单段';
  const fields=p.binding?p.definition.fields:p.capability?.options??p.definition.fields;
  return [fields.resolution?.join(' / ')||'基础档',
    p.capability?.protocol==='gemini_images' && '按张制作',
    fields.quality && fields.quality.length+' 档质量',
    fields.format?.join('、')||p.capability?.fixedFormat||p.definition.protocolLabel].filter(Boolean).join(' · ');
}

export function exclusions(p:Preset) {
  if (p.binding || taskVideo(p)) return [];
  if(p.videoCapability) return p.code==='V11'
    ? ['仅单张首帧，跟随图片方向（16:9 / 9:16）。暂不支持多图参考。','移除 540p、2K、4K、8 / 15 秒和多段输出。']
    : ['原图片参考分为文字和单图，按模式单独定价。','仅 16:9 / 9:16，移除 15 秒和多段输出。'];
  const cap=p.capability;
  if (!cap?.options) return [];
  const reasons:Record<string,string>={
    quality:'渠道没有对应质量档',complexity:'当前接口没有独立的复杂度参数',
    format:'仅支持已接入的静态格式',ratio:'暂无对应像素尺寸',resolution:'当前渠道未开放此档位',
  };
  const lines:string[]=[];
  for (const [key,values] of Object.entries(p.definition.fields)) {
    const removed=values.filter(v=>!cap.options![key]?.includes(v));
    if (removed.length) lines.push(labels[key]+' '+removed.join('、')+'：'+(reasons[key]||'未开放'));
  }
  const max=p.definition.modes.find(m=>m.id==='reference')?.inputs.image?.max;
  if(max && max>cap.maxReferences) lines.push('参考图：预设上限 '+max+' 张，当前最多 '+cap.maxReferences+' 张');
  return lines;
}

/** Compute a reversible proposal. No settings, credentials or grid rows are mutated here. */
export function adjustmentFor(c:Config,p:Preset) {
  if(p.videoCapability) return videoAdjustment(c,p.videoCapability);
  const cap=p.capability;
  if (!cap?.options) return null;
  const fields:Fields={};
  const choose:Fields={};
  const differences:string[]=[];
  for (const [key,selected] of Object.entries(c.fields)) {
    const allowed=cap.options[key]||[];
    const removed=selected.filter(v=>!allowed.includes(v));
    if(removed.length) differences.push('移除'+labels[key]+'：'+removed.join('、'));
  }
  for (const [key,allowed] of Object.entries(cap.options)) {
    const kept=(c.fields[key]||[]).filter(v=>allowed.includes(v));
    fields[key]=kept;
    if(!kept.length || (key==='ratio' && kept.every(v=>v==='自动')))
      choose[key]=allowed.filter(v=>key!=='ratio'||v!=='自动');
  }
  const modes=copy(c.modes);
  const reference=modes.find(m=>m.id==='reference');
  const image=reference?.inputs.image;
  if (reference && image) {
    if (image.min!==1 || !image.max || image.max>cap.maxReferences || (reference.total??0)>cap.maxReferences) {
      image.min=1;
      image.max=Math.min(image.max??cap.maxReferences,cap.maxReferences);
      if (reference.total!==null) reference.total=Math.min(reference.total,cap.maxReferences);
      differences.push('参考图：1 至 '+referenceLimit(reference)+' 张');
    }
    if ((image.fileMb??0)>10) { image.fileMb=10; differences.push('单张上限：10 MB'); }
    if ((reference.totalMb??0)>cap.maxTotalMb) {
      reference.totalMb=cap.maxTotalMb; differences.push('总容量：'+cap.maxTotalMb+' MB');
    }
  }
  if (!differences.length && !Object.keys(choose).length) return null;
  return {fields,modes,choose,differences};
}

function videoAdjustment(c:Config,cap:VideoCapability) {
  const differences:string[]=[];
  function intersect(key:string,old:string[],allowed:string[],label='') {
    const keep=old.filter(v=>allowed.includes(v));
    if(keep.length!==old.length || !keep.length)
      differences.push(label+labels[key]+'：'+old.join('、')+' → '+(keep.length?keep:allowed).join('、'));
    return keep.length?keep:[...allowed];
  }
  const fields:Fields=Object.fromEntries(Object.entries(cap.options).map(([k,vs])=>[k,intersect(k,c.fields[k]??[],vs)]));
  const legacy=c.modes.find(m=>m.id==='image');
  if(legacy) differences.push('图片参考 → 文字和单图，两个模式需分别重新定价。');
  if(c.modes.some(m=>m.id==='reference')) differences.push('移除多图参考，只开放首帧生视频。');
  const selected=cap.modes.filter(m=>c.modes.some(old=>old.id===m.id));
  const modes=(selected.length?selected:cap.modes).map(m=>{
    const prev=c.modes.find(old=>old.id===m.id)??legacy;
    const next=videoChoice(m);
    for(const [k,vs] of Object.entries(m.fields))
      next.fields[k]=intersect(k,prev?.fields[k]??[],vs,m.label+' · ');
    if(prev && !legacy) for(const [k,role] of Object.entries(next.inputs)){
      const old=prev.inputs[k];
      const supported=old?.formats.filter(f=>role.formats.includes(f))??[];
      if(!old || old.max!==1 || old.min!==1 || !old.fileMb || old.fileMb>10
          || !supported.length || supported.length!==old.formats.length || (prev.totalMb??0)>10)
        differences.push(m.label+'：1 张 PNG / JPEG，最多 10 MB。');
      if(supported.length)role.formats=supported;
      role.fileMb=Math.min(old?.fileMb??10,10);
      next.totalMb=Math.min(prev.totalMb??10,10);
    }
    return next;
  });
  if(!differences.length)return null;
  return {fields,modes,choose:{} as Fields,differences};
}

export function draftFrom(preset:Preset, prices:boolean):Draft {
  const d = preset.definition;
  const video=preset.videoCapability;
  const fields = copy(preset.binding?d.fields:video?.options??preset.capability?.options??d.fields);
  if (fields.format) fields.format = fields.format.filter(v=>!blocked('format',v));
  return {
    id:null, version:0, preset, keys:{primary:false,backup:false},
    config:{ name:publicName(preset),englishName:'',description:'',englishDescription:'',sortOrder:0,preferred:false,
      provider:preset.binding?.provider??(d.protocol ? d.protocolLabel : ''),protocol:video?.protocol??d.protocol,modelId:video?.model??d.candidate,
      primary:newNode(preset),backup:null,fields,modes:preset.binding?copy(preset.binding.choices):video?video.modes.map(videoChoice):d.modes.map(m=>referenceMode(modeChoice(m),preset)) },
    pricing:prices ? {dimensions:[...(video&&!preset.binding?videoAxes:d.dimensions)],rows:[],promoStart:null,promoEnd:null} : null,
  };
}
export function selectionFor(config:Config, modeId?:string):Selection {
  const mode = config.modes.find(m=>m.id===modeId) ?? config.modes[0];
  const values = Object.fromEntries(Object.entries({...config.fields,...mode.fields}).map(([key,vs])=>[key,vs[0]]));
  return {mode:mode.id,values,inputs:{}};
}
export function describePreset(p:Preset) {
  const d = p.definition;
  if (p.media==='image') {
    const mode=d.modes.find(m=>m.id==='reference');
    const max=mode?Math.min(mode.inputs.image.max??64,p.capability?.maxReferences??64,mode.total??64):0;
    return [d.modes.some(m=>m.id==='text')?'文生图':'',max?'参考图最多 '+max+' 张':''].filter(Boolean).join(' · ');
  }
  return saleModes(p).map(m=>m.label+(p.videoCapability && m.total?'（'+(m.total??0)+' 图）':'')).join(' · ');
}
export function timeText(ts:string) {
  return new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',
    day:'2-digit',hour:'2-digit',minute:'2-digit',hour12:false}).format(new Date(ts));
}
export const localTime = (ts:string|null) => ts ? new Date(Date.parse(ts)+8*3600000).toISOString().slice(0,16) : '';
export const beijingTime = (value:string) => value ? value + ':00+08:00' : null;
