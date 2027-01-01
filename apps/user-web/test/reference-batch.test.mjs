import assert from 'node:assert/strict';
import test from 'node:test';
import { referenceBatch } from '../src/reference-batch.js';
import { quoteInput } from '../src/generation-selection.js';
import { draftFromTask } from '../src/generation-parameters.js';

const file=n=>new File(['png'],n+'.png',{type:'image/png'});
const key=n=>'reference/11111111-1111-1111-1111-'+String(n).padStart(12,'0');
const tick=()=>new Promise(resolve=>setImmediate(resolve));
function fixture(t) {
  const draft={prompt:'draw'}, sent=[], released=[], previews=[], messages=[];
  const saved=globalThis.XMLHttpRequest;
  globalThis.XMLHttpRequest=class {
    upload={}; open() {} setRequestHeader() {} abort() { this.aborted=true; }
    send(body) { this.name=body.get('file').name; sent.push(this); }
    respond(n,status=201) {
      this.status=status; this.responseText=JSON.stringify({referenceObjectKey:key(n),byteSize:3}); this.onload();
    }
  };
  const batch=referenceBatch({
    draft:()=>draft, session:()=>'isolated', prepare:async f=>f, canUpload:()=>true, required:()=>false,
    limits:()=>({max:3,maxBytes:9,maxTotalBytes:10,formats:['image/png']}),metadata:()=>null,
    refresh(){ batch.sync(); }, notify:m=>messages.push(m), release:k=>released.push(k), remember:(k,url)=>previews.push(url),
  });
  t.after(()=>{batch.reset();previews.forEach(url=>URL.revokeObjectURL(url));globalThis.XMLHttpRequest=saved;});
  return {draft,batch,sent,released,messages};
}

test('ordered slots limit concurrency, retry just the failed file and commit edits atomically',async t=>{
  const {batch,draft,sent,released,messages}=fixture(t);
  assert.equal(batch.upload([1,2,3,4].map(file)),false);
  assert.equal(messages.length,1);
  assert.equal(sent.length,0);
  batch.upload([1,2,3].map(file)); await tick();
  assert.deepEqual(sent.map(r=>r.name),['1.png','2.png']);
  sent[1].respond(2,503); await tick();
  sent[2].respond(3); sent[0].respond(1);
  assert.equal(batch.pending,true);
  batch.retry(batch.rows[1].id); await tick();
  assert.equal(sent[3].name,'2.png');
  sent[3].respond(2);
  assert.deepEqual(draft.references,[1,2,3].map(key));
  batch.begin(); batch.move(0,2); batch.remove(batch.rows[0].id); batch.finish(false);
  assert.deepEqual(draft.references,[1,2,3].map(key)); assert.deepEqual(released,[]);
  batch.begin(); batch.move(0,2); batch.finish(true);
  assert.deepEqual(draft.references,[2,3,1].map(key));
  batch.begin(); batch.upload(file(4),batch.rows[0].id); await tick(); batch.finish(false);
  sent[4].respond(4);
  assert.equal(sent[4].aborted,true);
  assert.deepEqual(draft.references,[2,3,1].map(key));
  assert.deepEqual(released,[]);
});

test('editing keeps automatic ratio, private origin and exact gaps instead of using the first photo',()=>{
  const source={id:'task',modelId:'published',prompt:'sunrise',aspectRatio:'9:21',resolution:'2K',imageCount:2,
    privateContent:true,referenceObjectKeys:[key(1),null,key(3)],referenceCount:3,
    imageParameters:{selectedAspectRatio:'自动',ratioSource:'first_reference',outputFormat:'png'}};
  const draft=draftFromTask(source);
  const mode={id:'reference',reference:{max:10},aspectRatios:['自动','9:21'],resolutions:['2K'],
    imageCounts:[2],outputFormats:['png'],qualities:[]};
  const options={model:{id:'published',version:'1:1'}};
  assert.equal(draft.privateContent,true);
  assert.equal(draft.sourceTaskId,source.id);
  assert.equal(draft.ratio,'自动');
  assert.equal(draftFromTask({...source,imageParameters:{}}).ratio,'9:21');
  assert.equal(quoteInput(draft,options,mode),null);
  draft.references[1]=key(3);
  assert.equal(quoteInput(draft,options,mode),null);
  draft.references[1]=key(2);
  const before=quoteInput(draft,options,mode);
  draft.references.reverse();
  const after=quoteInput(draft,options,mode);
  assert.deepEqual(before.referenceObjectKeys,[1,2,3].map(key));
  assert.deepEqual(after.referenceObjectKeys,[3,2,1].map(key));
  assert.equal('referenceObjectKey' in after,false);
  assert.equal(after.aspectRatio,'自动');
});

test('a replacement can be restored independently and a removed upload cannot overwrite the next slot',async t=>{
  const {batch,draft,sent,released}=fixture(t);
  batch.upload([1,2].map(file)); await tick();
  batch.remove(batch.rows[0].id);
  sent[0].respond(1);
  sent[1].respond(2);
  assert.deepEqual(draft.references,[key(2)]);
  batch.begin();
  batch.upload(file(3),batch.rows[0].id); await tick();
  sent[2].respond(3);
  assert.deepEqual(draft.references,[key(2)]);
  batch.restore(batch.rows[0].id);
  batch.finish(true);
  assert.deepEqual(draft.references,[key(2)]);
  assert.deepEqual(released,[key(3)]);
});

test('finishing the last retry inside the organizer cannot reset its staged order',async t=>{
  const {batch,draft,sent}=fixture(t);
  batch.upload([1,2].map(file)); await tick();
  sent[1].respond(2,503); sent[0].respond(1);
  batch.begin(); batch.move(1,0);
  batch.retry(batch.rows[0].id); await tick(); sent[2].respond(2);
  assert.equal(batch.editing,true);
  assert.deepEqual(batch.rows.map(row=>row.key),[key(2),key(1)]);
  batch.finish(true);
  assert.deepEqual(draft.references,[key(2),key(1)]);
});
