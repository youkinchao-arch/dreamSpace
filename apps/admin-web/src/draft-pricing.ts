import { modeName, labels, unitNames, type Config, type Preset, type Price, type Pricing, type Unit } from './model-drafts';

const axes = ['mode','resolution','quality','complexity','format','ratio','duration','references','audio','source'];
export type Entry = { spec:string; unit:Unit; points:number|''; promo:number|'' };
export type Grid = Record<string,Entry>;

export function axesFor(c:Config, video:boolean) {
  const options = new Set(['mode',...Object.keys(c.fields)]);
  for (const m of c.modes) {
    for (const f of Object.keys(m.fields)) options.add(f);
    if (!video && m.inputs.image) options.add('references');
    if (m.inputs.audio) options.add('audio');
    if (m.inputs.video || m.inputs.source) options.add('source');
  }
  return axes.filter(k=>options.has(k));
}

export function specsFor(c:Config, dimensions:string[]) {
  const specs = new Set<string>();
  for (const m of c.modes) {
    const values:Record<string,string[]> = {...c.fields,...m.fields,mode:[m.id]};
    if (dimensions.includes('references')) {
      const min = Number(m.inputs.image?.min ?? 0);
      const max = Math.min(Number(m.inputs.image?.max ?? 0),m.total??64,64);
      if (min<0 || min>max || !Number.isInteger(min) || !Number.isInteger(max)) return [];
      values.references = Array.from({length:max-min+1},(_,i)=>String(i+min));
    }
    const source = m.inputs.source ? 'source' : 'video';
    const flags = (key:string,axis:string) => {
      const input = m.inputs[key];
      return !input || input.max===0 ? [0] : input.min>0 ? [1] : dimensions.includes(axis) ? [0,1] : [0];
    };
    for (const a of flags('audio','audio')) for (const s of flags(source,'source')) {
      const count = Object.entries(m.inputs).reduce((sum,[role,v])=>sum+Math.max(v.min,role==='audio'?a:role===source?s:0),0);
      if (m.total!=null && count>m.total) continue;
      values.audio=[String(a)];
      values.source=[String(s)];
      const expand = (index:number, prefix:string) => {
        if (specs.size>2048) return;
        if (index===dimensions.length) { specs.add(prefix||'base'); return; }
        const key=dimensions[index];
        for (const v of values[key]||[]) expand(index+1,prefix+(prefix?'|':'')+key+'='+v);
      };
      expand(0,'');
    }
  }
  return [...specs];
}

export function specTitle(spec:string, preset:Preset) {
  if (spec==='base') return '统一规格';
  return spec.split('|').map(pair=>{
    const [k,v] = pair.split('=');
    if (k==='mode') return modeName(preset,v);
    if (k==='duration') return v+' 秒';
    if (k==='references') return v+' 张参考图';
    if (k==='audio') return v==='1'?'含音频':'无音频';
    if (k==='source') return v==='1'?'含视频':'无视频';
    return k==='quality'||k==='complexity' ? labels[k]+' '+v : v;
  }).join(' · ');
}

export function syncGrid(grid:Grid, keys:string[], unit:Unit) {
  for (const spec of keys) grid[spec] ??= {spec,unit,points:'',promo:''};
}
const valid = (v:number|'') => Number.isInteger(v) && Number(v)>0 && Number(v)<=1_000_000;
export function pricingFor(pricing:Pricing, grid:Grid, keys:string[]):Pricing {
  if (!keys.length) throw Error('没有可计价的组合，请检查素材限制和模式。');
  if (keys.length>2048) throw Error('价格表超过 2048 行，请减少计价维度。');
  const rows:Price[]=[];
  for (const key of keys) {
    const row = grid[key];
    if (!row || (row.points==='' && row.promo==='')) continue;
    if (!valid(row.points) || (row.promo!=='' && !valid(row.promo)))
      throw Error('标准价和活动价须为 1 至 1,000,000 的整数点数。有活动价时请先填标准价。');
    rows.push({spec:key,unit:row.unit,points:Number(row.points),promo:row.promo===''?null:row.promo});
  }
  return {...pricing,rows};
}

export function batchChanges(entries:Entry[], next:number|'', unit:Unit, overwrite:boolean) {
  if (!valid(next)) throw Error('请先输入 1 至 1,000,000 的整数点数。');
  const changes = entries.filter(row=>row.points==='' || overwrite && (row.points!==next || row.unit!==unit));
  return changes.map(row=>({row,before:row.points===''?'未定价':row.points+' 点/'+unitNames[row.unit],
    after:next+' 点/'+unitNames[unit],points:next as number,unit}));
}

/** Only expand one axis, never collapse conflicting or unrelated prices. */
export function referenceFill(entries:Entry[],grid:Grid,axis:'references'|'format'='references') {
  const key=(row:Entry)=>row.spec.split('|').filter(k=>!k.startsWith(axis+'=')).join('|')||'base';
  const known=new Map<string,Entry|null>();
  for(const row of entries) {
    if(!valid(row.points)) continue;
    const previous=known.get(key(row));
    known.set(key(row),previous===undefined || (previous && previous.points===row.points && previous.promo===row.promo) ? row:null);
  }
  return entries.flatMap(row=>{
    if(row.points!=='' || row.promo!=='' || !row.spec.includes(axis+'=')) return [];
    const base=key(row);
    const source=known.has(base)?known.get(base):grid[base];
    return source && valid(source.points) && (source.promo==='' || valid(source.promo))?[{row,points:source.points,promo:source.promo}]:[];
  });
}
