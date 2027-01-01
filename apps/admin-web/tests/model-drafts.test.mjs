import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { validModelId, adjustmentFor, draftFrom, referenceMode, referenceLimit, simulatedSize, selectionFor, beijingTime, localTime } from '../.test-dist/model-drafts.js';
import { axesFor, specsFor, syncGrid, batchChanges, referenceFill, pricingFor } from '../.test-dist/draft-pricing.js';
import { createAdminApi } from '../.test-dist/admin-api.js';

test('vendor IDs preserve Chinese, case and spaces, with single-segment Gemini paths',()=>{
  for(const value of ['无限制-Seedream-5.5-2K','Muse Video 2.0','中文 2.1','厂'.repeat(128)])
    assert.ok(validModelId(value,true),value);
  for(const value of ['',' 中文','末尾 ','a\n','id\tv','a/../b','a/./b','a//b','a/','a#b','a?b','a%20b',
    'https://host','a:/b','厂'.repeat(129)]) assert.equal(validModelId(value),false,value);
  assert.ok(validModelId('厂商/模型:v2'));
  assert.equal(validModelId('厂商/模型:v2',true),false);
});

// Exercise the actual shipped v1 inventory instead of maintaining a second copy of the presets.
const sql = await readFile(new URL('../../../database/migrations/V59__model_preset_drafts.sql',import.meta.url),'utf8');
const presets = [...sql.matchAll(/\('([IV]\d{2})',1,'(image|video)','([^']+)',\s*'(.+?)'::jsonb\)/g)]
  .map(([,code,media,sourceName,raw])=>({code,version:1,media,sourceName,definition:JSON.parse(raw.replaceAll("''","'"))}));
for(const preset of presets) {
  const qwen = ['I25','I26'].includes(preset.code);
  if(qwen || ['I01','I03'].includes(preset.code)) preset.capability = {
    maxReferences:qwen?3:10, maxTotalMb:qwen?30:40, timeoutMs:qwen?600000:300000,
    sizes:{'1K':{'1:1':'1024x1024','3:2':'1056x704'}}
  };
}
const from = code => draftFrom(presets.find(p=>p.code===code),true);

test('all presets start unpriced, keep separate tiers and generate mode-aware rows',()=>{
  assert.equal(new Set(presets.map(v=>v.code)).size,44);
  const totals={image:0,video:0};
  for (const p of presets) {
    const {config,pricing,keys}=draftFrom(p,true);
    assert.deepEqual(keys,{primary:false,backup:false});
    assert.equal(config.primary.url,'');
    assert.equal(pricing.rows.length,0);
    const specs=specsFor(config,pricing.dimensions);
    assert.ok(specs.length>0);
    totals[p.media]+=specs.length;
    for (const m of config.modes) assert.equal(selectionFor(config,m.id).mode,m.id);
  }
  assert.deepEqual(totals,{image:147,video:208});
  const first=from('I01'),second=from('I02');
  assert.equal(first.config.modelId,second.config.modelId);
  assert.deepEqual(first.config.fields.format,['PNG']);
  assert.deepEqual(second.config.fields.format,['PNG','JPEG','WebP']);
  assert.equal(second.config.fields.quality.length,6);
  assert.equal(second.config.fields.complexity.length,3);
  assert.equal(second.config.name.includes('官方'),false);
  assert.equal(from('I21').config.protocol,'');
  assert.equal(from('I24').preset.definition.state,'已退役');
});

test('V11 changes material and ratio together; V07 durations are mode-specific',()=>{
  const {config,pricing}=from('V11');
  assert.equal(config.modes[0].inputs.first.min,1);
  assert.equal(config.modes[0].fields.ratio.length,1);
  assert.equal(config.modes[1].inputs.image.max,15);
  assert.equal(config.modes[1].fields.ratio.length,5);
  assert.equal(specsFor(config,pricing.dimensions).length,40);
  const omni=from('V07');
  const rows=specsFor(omni.config,omni.pricing.dimensions).filter(spec=>spec.endsWith('duration=15'));
  assert.equal(rows.length,8);
  assert.ok(rows.every(spec=>/mode=(multi|edit)\|/.test(spec)));
});

test('changing I25 capabilities prunes inactive prices; fill blanks preserves exceptions',()=>{
  const {config,pricing}=from('I25');
  const keys=specsFor(config,pricing.dimensions);
  const grid={};
  syncGrid(grid,keys,'image');
  grid['resolution=1K'].points=12;
  const entries=Object.values(grid);
  assert.deepEqual(batchChanges(entries,19,'image',false).map(c=>c.row.spec),['resolution=2K']);
  assert.equal(batchChanges(entries,19,'image',true)[0].before,'12 点/张');
  assert.throws(()=>batchChanges(entries,0,'image',true));
  grid['resolution=2K'].points=19;
  config.fields.resolution=['1K'];
  assert.deepEqual(pricingFor(pricing,grid,specsFor(config,pricing.dimensions)).rows,
    [{spec:'resolution=1K',unit:'image',points:12,promo:null}]);
  assert.deepEqual(specsFor(config,['references']),['references=0','references=1','references=2','references=3']);
  const old=config.modes[1];
  old.total=old.inputs.image.max=1;
  old.totalMb=10;
  assert.deepEqual(specsFor(config,['references']),['references=0','references=1']);
  const expanded=referenceMode(old,from('I25').preset);
  assert.equal(referenceLimit(expanded),3);
  assert.equal(expanded.totalMb,10);
  assert.equal(referenceLimit(old),1);
  config.modes.splice(1);
  assert.equal(axesFor(config,false).includes('references'),false);
  grid['resolution=1K'].points=4.5;
  assert.throws(()=>pricingFor(pricing,grid,keys));
  assert.equal(localTime(beijingTime('2027-01-01T00:15')),'2027-01-01T00:15');
});

test('combined material cap never offers an impossible audio plus video price',()=>{
  const {config}=from('V01');
  config.modes[0].total=1;
  assert.deepEqual(specsFor(config,['audio','source']),['audio=0|source=0','audio=0|source=1','audio=1|source=0']);
});

test('preview and independent price saves use scoped routes and handle conflicts',async()=>{
  const calls=[];
  const api=createAdminApi({token:()=> 'test',unauthorized:assert.fail,fetch:async(url,options)=>{
    calls.push([url,options.method]);
    return calls.length===2 ? Response.json({code:'MODEL_CONFIGURATION_ERROR',message:'版本冲突'},{status:409}) : Response.json({});
  }});
  await api.previewDraft({selection:{},newPrimary:true});
  await assert.rejects(api.saveDraft('id',{expectedVersion:1},true),error=>error.status===409&&error.message==='版本冲突');
  assert.deepEqual(calls,[['/api/admin/models/drafts/preview','POST'],['/api/admin/models/drafts/id/pricing','PUT']]);
});

test('priced reference tiers fill unambiguous gaps and leave exceptions intact',()=>{
  for(const code of ['I01','I03','I25','I26']){
    const {config,preset}=from(code);
    const gpt=code.startsWith('I0');
    assert.equal(config.primary.timeoutMs,gpt?300000:600000);
    assert.equal(referenceLimit(config.modes[1]),gpt?10:3);
    const keys=specsFor(config,['resolution','references']);
    assert.equal(keys.length,gpt?33:8);
    const grid={'resolution=1K':{points:6,promo:4},'resolution=2K':{points:12,promo:''}};
    syncGrid(grid,keys,'image');
    const entries=keys.map(k=>grid[k]);
    const copies=referenceFill(entries,grid);
    assert.equal(copies.length,gpt?22:8);
    assert.equal(copies[0].promo,4);
    grid['resolution=1K|references=0'].points=8;
    grid['resolution=1K|references=1'].points=10;
    assert.ok(referenceFill(entries,grid).every(c=>c.points===12));
    if(gpt) assert.equal(simulatedSize(preset,config.fields,{values:{resolution:'1K',ratio:'自动'},inputs:{image:1}},'3:2'),'提示词优先，未指定时由模型决定画幅');
  }
});

test('I02 adjusts a source copy explicitly and never collapses complexity prices into a supported tier',()=>{
  const {config,preset}=from('I02');
  const {complexity,...options}=structuredClone(config.fields);
  options.quality=options.quality.slice(0,4);
  const enabled={...preset,capability:{maxReferences:10,maxTotalMb:40,timeoutMs:300000,options}};
  const clean=draftFrom(enabled,true);
  assert.equal(adjustmentFor(clean.config,enabled),null);
  assert.equal(specsFor(clean.config,clean.pricing.dimensions).length,12);
  const proposal=adjustmentFor(config,enabled);
  assert.deepEqual(proposal.fields,options);
  assert.deepEqual(config.fields.complexity,complexity);
  config.fields.quality=['极致'];
  assert.deepEqual(adjustmentFor(config,enabled).choose.quality,options.quality);
  const grid={};
  const rows=specsFor(clean.config,['resolution','quality','format']);
  syncGrid(grid,rows,'image');
  const entries=rows.map(k=>grid[k]);
  grid['resolution=2K|quality=低|complexity=低']={points:10,promo:''};
  grid['resolution=2K|quality=高']={points:18,promo:14};
  assert.equal(entries.length,36);
  assert.equal(referenceFill(entries,grid,'format').length,3);
  grid['resolution=2K|quality=高|format=PNG'].points=12;
  grid['resolution=2K|quality=高|format=JPEG'].points=13;
  assert.deepEqual(referenceFill(entries,grid,'format'),[]);
});

test('V12 requires new text and single prices; shrinking an old combined draft only changes its preview',()=>{
  const {config,preset}=from('V12');
  const original=structuredClone(config);
  const fields={ratio:['16:9','9:16'],duration:['5','10']};
  const enabled={...preset,videoCapability:{protocol:'bailian_video',model:'gateway',
    options:{resolution:['720p','1080p'],count:['1']},
    modes:[{id:'text',label:'文字',fields,inputs:{},total:null},
      {id:'single',label:'单图',fields,inputs:{image:{min:1,max:1}},total:1}]}};
  const proposal=adjustmentFor(config,enabled);
  assert.deepEqual(config,original);
  assert.match(proposal.differences.join(' '),/分别重新定价/);
  const fresh=draftFrom(enabled,true);
  assert.equal(adjustmentFor(fresh.config,enabled),null);
  const specs=specsFor(fresh.config,fresh.pricing.dimensions);
  const grid={'mode=image|resolution=720p|duration=5':{points:23,unit:'clip'}};
  syncGrid(grid,specs,'second');
  assert.equal(specs.length,8);
  assert.ok(specs.every(spec=>grid[spec].points===''));
  const text=specs.filter(spec=>spec.startsWith('mode=text|')).map(spec=>grid[spec]);
  for (const {row,points,unit} of batchChanges(text,7,'second',false)) Object.assign(row,{points,unit});
  assert.equal(text.length,4);
  assert.equal(specs.filter(spec=>grid[spec].points==='').length,4);
  assert.equal(fresh.config.modes[1].inputs.image.max,1);
  assert.equal(fresh.config.modes[1].totalMb,10);
});

test('a new provider uses its pinned parameter subset, defaults and file limits without sharing keys or prices',()=>{
  const {config,preset}=from('I01');
  const p=structuredClone(preset);
  p.code='Pcustom';p.version=2;
  p.capability.options=p.definition.fields;
  const fields={...config.fields,resolution:['2K','1K'],count:['1']};
  const ref=config.modes[1];
  ref.inputs.image={...ref.inputs.image,max:2,fileMb:4,formats:['JPEG']};
  ref.totalMb=6;
  p.definition={...p.definition,displayName:'新版本',candidate:'new-v2',fields,dimensions:['resolution','references']};
  p.binding={template:'I01',provider:'新供应商',models:{image:'new-v2'},choices:[ref]};
  const draft=draftFrom(p,true);
  assert.deepEqual(draft.config.fields.resolution,['2K','1K']);
  assert.equal(draft.config.provider,'新供应商');
  assert.equal(draft.config.modelId,'new-v2');
  assert.equal(draft.config.name,'新版本');
  assert.equal(draft.config.primary.url,'');
  assert.deepEqual(draft.keys,{primary:false,backup:false});
  assert.deepEqual(draft.pricing.rows,[]);
  assert.equal(specsFor(draft.config,draft.pricing.dimensions).length,4);
  draft.config.modes[0].inputs.image.formats.push('PNG');
  draft.config.fields.count.push('2');
  assert.deepEqual(draftFrom(p,false).config.modes[0].inputs.image.formats,['JPEG']);
  assert.deepEqual(p.definition.fields.count,['1']);
});
