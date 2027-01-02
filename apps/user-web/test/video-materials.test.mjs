import { test } from 'node:test';
import assert from 'node:assert/strict';
import { videoDraft, videoInput, videoOrder, materialIssue, withoutMaterial, publicMaterial } from '../src/video-selection.js';

const options={model:{id:'test',version:'1:1'}};
const mode={id:'text',materials:{maxImages:20,maxVideos:2},uploadEnabled:true,
  durations:[5],resolutions:['720p'],aspectRatios:['16:9']};
function ready() {
  return {...videoDraft(),mode:'text',duration:5,resolution:'720p',ratio:'16:9',prompt:'@图片2 @视频1',
    materials:[{kind:'image',url:'https://cdn.example.com/one.jpg?signature=secret'},
      {kind:'video',uploadId:'private',name:'source.mp4',expiresAt:'2099-01-01'},
      {kind:'image',url:'https://cdn.example.com/two.jpg'}]};
}
test('keep private links only in quote requests; replays carry the opaque selection',()=>{
  const draft=ready();
  const input=videoInput(draft,options,mode);
  assert.equal(input.materials.length,3);
  assert.deepEqual(input.materials[1],{kind:'video',uploadId:'private'});
  assert.equal(videoOrder(input,{}),null);
  const body=videoOrder(input,{materialKey:'ticket'});
  assert.equal(body.materialKey,'ticket');
  assert.doesNotMatch(JSON.stringify(body),/secret|private|https|source.mp4/);
  for(const change of [{materials:null},{uploadEnabled:false},{materials:{maxImages:1,maxVideos:2}}])
    assert.equal(videoInput(draft,options,{...mode,...change}),null);
  assert.equal(draft.materials.length,3);
  assert.equal(videoInput(draft,options,mode).materials[0].url,draft.materials[0].url);
});
test('failures, expiry and missing references block a new order',()=>{
  const draft=ready();
  for (const change of [{materialFailed:true},{materialPending:true},{prompt:'@图片3'},{prompt:'@视频0'},
      {prompt:'@视频02'},{previousMaterials:{images:1}}])
    assert.equal(videoInput({...draft,...change},options,mode),null);
  draft.materials[1].expiresAt='2020-01-01';
  assert.equal(materialIssue(draft,mode),'errors.videoMaterialExpired');
  const history=videoDraft({videoParameters:{mode:'text',materials:{images:1,videos:1}}});
  assert.equal(materialIssue(history,mode),'refs.previous');
  assert.deepEqual(history.materials,[]);
  const copy=videoDraft({videoParameters:{mode:'materials',durationSeconds:5}});
  assert.equal(copy.mode,'text');
  assert.equal(materialIssue(copy,mode),'refs.previous');
});
test('renumber only the affected kind and whole reference number',()=>{
  assert.equal(withoutMaterial('@图片1+@图片10 @视频1 @图片2','image',1),'+@图片9 @视频1 @图片1');
  assert.equal(withoutMaterial('@图片10 @视频3 @视频1','video',2),'@图片10 @视频2 @视频1');
});
test('reject credentials, local addresses and fragments before requesting a quote',()=>{
  for (const url of ['http://cdn.example.com/file','https://127.0.0.1/file','https://host.local/x',
    'https://name@cdn.example.com/x','https://cdn.example.com/#file','https://cdn.example.com:8080/one',
    'https://[::1]/file','https://0x7f000001/file','https://cdn.example.com/%0a']) assert.equal(publicMaterial(url),false,url);
  assert.equal(publicMaterial('https://cdn.example.com/image.png?signature=opaque'),true);
});
