import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import ts from 'typescript';
import { videoDraft, selectVideo, videoOptions, videoRatio, videoInput } from '../src/video-selection.js';

const source=await readFile(new URL('../../../packages/ui/private-video.ts',import.meta.url),'utf8');
const js=ts.transpileModule(source,{compilerOptions:{module:ts.ModuleKind.ESNext,target:ts.ScriptTarget.ES2022}}).outputText;
const { privateClip }=await import('data:text/javascript;base64,'+Buffer.from(js).toString('base64'));

test('switching a referenced task follows the display direction and never sends image fields or an old price',()=>{
  const options=videoOptions({model:{id:'new',version:'5'},modes:[
    {id:'first',durations:[5],aspectRatios:['16:9','9:16'],resolutions:['720p'],
      reference:{formats:['JPEG'],maxBytes:1000,maxPixels:2000000,ratios:['16:9','9:16']}}
  ]});
  const draft=videoDraft({prompt:' scene ',referenceObjectKey:'private',modelId:'old',
    aspectRatio:'16:9',resolution:'1080p',videoParameters:{mode:'single',durationSeconds:10,points:42}});
  const image={contentType:'image/jpeg',byteSize:999,width:720,height:1280};
  const {mode,choices}=selectVideo(draft,options,image);
  assert.deepEqual(choices.ratio,['9:16']);
  for (const changed of [{width:1000},{contentType:'image/png'},{byteSize:1001}])
    assert.equal(videoRatio({...image,...changed},mode.reference),null);
  assert.deepEqual(videoInput({...draft,imageCount:2,quality:'auto',price:42},options,mode),{
    mediaType:'video',modelId:'new',modelVersion:'5',mode:'first',prompt:'scene',aspectRatio:'9:16',
    resolution:'720p',durationSeconds:5,referenceObjectKey:'private'});
  assert.equal(videoInput({...draft,duration:10},options,mode),null);
  assert.equal(videoInput(draft,options,{...mode,reference:null}),null);
});

const part=(body,span)=>new Response(body,{status:206,headers:{'Content-Range':'bytes '+span,'Content-Type':'video/mp4'}});
test('an interrupted video retries only its missing range, with no duplicate bytes',async()=>{
  const block=4*1024*1024;
  const ranges=[],progress=[];
  const clip=await privateClip(async range=>{
    ranges.push(range);
    if(ranges.length===1)return part(new Uint8Array(block),'0-4194303/4194306');
    return part(ranges.length===2?'x':'yz','4194304-4194305/4194306');
  },new AbortController().signal,undefined,offset=>progress.push(offset));
  assert.deepEqual(ranges,['bytes=0-4194303','bytes=4194304-4194305','bytes=4194304-4194305']);
  assert.deepEqual(progress,[block,block+2]);
  assert.equal(await clip.slice(block).text(),'yz');
  assert.equal(clip.type,'video/mp4');
});

test('the player stops on access changes, mismatched ranges, excessive length and abort',async()=>{
  for (const response of [new Response(null,{status:403}), part('ab','1-2/3'),part('ab','0-1/100000001'),part('ab','0-1/2')]) {
    let calls=0;
    await assert.rejects(privateClip(async()=>{calls++;return response;},new AbortController().signal,3));
    assert.equal(calls,1);
  }
  const controller=new AbortController();
  controller.abort();
  await assert.rejects(privateClip(()=>assert.fail(),controller.signal),{name:'AbortError'});
});
