import test from 'node:test';
import assert from 'node:assert/strict';
import { newGenerationDraft, draftFromTask } from '../src/generation-parameters.js';
import { reconcileSelection, settingsForModel, quoteInput } from '../src/generation-selection.js';
import { draftFromWork } from '../src/work-image.js';

const options = { model:{id:'draft-publication',version:'v4'} };
const mode = {id:'text',aspectRatios:['自动','9:21','5:4'],resolutions:['1K','2K','4K'],imageCounts:[1,2,3,4],
  qualities:['auto','low','medium','high'],outputFormats:['png','jpeg','webp'],backgrounds:[],compressionFormats:[]};

test('an independent default uses the first published choices without legacy defaults',()=>{
  const draft = newGenerationDraft();
  const custom = {...mode,qualities:['high','medium'],outputFormats:['webp','jpeg']};
  Object.assign(draft,reconcileSelection(draft,custom,null,true).settings);
  assert.deepEqual(quoteInput(draft,options,custom),{prompt:'',mode:'text',modelId:'draft-publication',
    modelVersion:'v4',aspectRatio:'自动',resolution:'1K',imageCount:1,quality:'high',outputFormat:'webp',referenceObjectKey:null});
});
test('changing a format never changes the tier or the extended ratio; one quality still travels',()=>{
  const draft = {...newGenerationDraft(),resolution:'1K',ratio:'9:21',count:3,quality:'high',prompt:'night'};
  for (const format of mode.outputFormats) {
    draft.outputFormat=format;
    const input=quoteInput(draft,options,mode);
    assert.deepEqual([input.outputFormat,input.quality,input.aspectRatio,input.resolution,input.imageCount],[format,'high','9:21','1K',3]);
    assert.ok(!('outputCompression' in input || 'background' in input));
  }
  const fixed={...mode,outputFormats:['png'],qualities:['low']};
  Object.assign(draft,reconcileSelection(draft,fixed).settings);
  assert.equal(quoteInput(draft,options,fixed).quality,'low');
  assert.ok(!('outputFormat' in quoteInput(draft,options,fixed)));
  const two = {...fixed,resolutions:['2K','4K'],aspectRatios:['自动','1:1'],qualities:[]};
  Object.assign(draft,reconcileSelection(draft,two).settings);
  assert.equal(quoteInput(draft,options,two),null);
  draft.resolution='2K';
  assert.ok(!('quality' in quoteInput(draft,options,two)));
});
test('personal retry and public recreation keep the chosen format and ratio without copying private settings',()=>{
  const item={modelId:'i02',prompt:'hello',ratio:'5:4',resolution:'1K',quality:'high',outputFormat:'webp',imageCount:2,
    referenceObjectKey:'private-key',privateContent:true};
  const {draft,missing}=draftFromWork(item,{ratio:['智能'],resolution:['2K'],count:mode.imageCounts,quality:mode.qualities,outputFormat:mode.outputFormats});
  assert.deepEqual(missing,[]);
  assert.equal(draft.reference,null);
  assert.deepEqual([draft.ratio,draft.resolution,draft.quality,draft.outputFormat],['5:4','1K','high','webp']);
  const retry=draftFromTask({...item,imageParameters:{selectedAspectRatio:'自动',quality:'medium',outputFormat:'jpeg'}});
  assert.deepEqual([retry.ratio,retry.quality,retry.outputFormat,retry.reference],['自动','medium','jpeg','private-key']);
});

test('a deliberate switch retains compatible choices and order; conflicts block a quote without dropping images',()=>{
  const draft={...newGenerationDraft(),prompt:'keep both',count:3,resolution:'1K',ratio:'5:4',
    references:['second','first'],reference:'second',quality:'high'};
  const target={...mode,id:'reference',reference:{max:1},imageCounts:[2,1],resolutions:['4K','2K']};
  Object.assign(draft,settingsForModel(draft,target).settings);
  assert.deepEqual([draft.resolution,draft.count,draft.ratio,draft.quality],['4K',2,'5:4','high']);
  assert.equal(quoteInput(draft,options,target),null);
  const restored=quoteInput(draft,options,{...target,reference:{max:2}});
  assert.deepEqual(restored.referenceObjectKeys,['second','first']);
  assert.equal(restored.prompt,'keep both');
});
