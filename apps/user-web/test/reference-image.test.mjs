import test from 'node:test';
import assert from 'node:assert/strict';
import { pastedImages, referenceFileError, referenceDimensions, prepareReferenceImage } from '../src/reference-image.js';

const image = new File([new Uint8Array([255, 216, 255, 224]), 'test'], 'photo.jpg', { type: 'image/jpeg' });
const heic = new File(['1234ftypheic'], 'IMG_0100.HEIC', { type: 'image/heic' });

test('clipboard image extraction leaves text and HTML alone and avoids duplicate file representations', () => {
  const item = {kind:'file', getAsFile:() => image};
  assert.deepEqual(pastedImages(null), []);
  assert.deepEqual(pastedImages({items:[{kind:'string', type:'text/html'}]}), []);
  assert.deepEqual(pastedImages({files:[new File(['plain'], 'notes.txt')]}), []);
  assert.deepEqual(pastedImages({files:[image],items:[item]}), [image]);
  assert.deepEqual(pastedImages({files:[],items:[item]}), [image]);
  assert.deepEqual(pastedImages({files:[image,heic]}), [image,heic]);
});

test('allow mobile MIME omissions only for photo names, retain the 49 MB boundary', () => {
  for (const file of [image,heic,new File(['x'], 'photo.JPEG'),new File(['x'], 'photo.HEIF', {type:'application/octet-stream'})]) {
    assert.equal(referenceFileError(file), null);
  }
  assert.equal(referenceFileError({size:49_000_000,type:'image/webp'}), null);
  assert.equal(referenceFileError({size:49_000_001,type:'image/jpeg'}), 'generation.refUploadTooLarge');
  assert.equal(referenceFileError({size:0,type:'image/png'}), 'errors.referenceUnreadable');
  assert.equal(referenceFileError(new File(['x'],'photo.gif',{type:'image/gif'})), 'errors.referenceFormat');
});

test('leave compliant originals alone, bound both axes of oversized and rotated phone photos', () => {
  assert.equal(referenceDimensions(4096,4096), null);
  assert.equal(referenceDimensions(4032,3024), null);
  assert.equal(referenceDimensions(9000,1000), null);
  assert.deepEqual(referenceDimensions(6000,4000), [4096,2731]);
  assert.deepEqual(referenceDimensions(4000,6000), [2731,4096]);
  assert.deepEqual(referenceDimensions(8000,6000), [4096,3072]);
  assert.deepEqual(referenceDimensions(4097,4096), [4096,4095]);
  assert.deepEqual(referenceDimensions(640,480,true), [640,480]);
  assert.throws(() => referenceDimensions(0,1), {messageKey:'errors.referenceUnreadable'});
});

function photoBrowser(t, options = {}) {
  const draws = [], encoded = [];
  const previousImage = globalThis.Image, previousDocument = globalThis.document;
  globalThis.Image = class {
    naturalWidth = options.width || 6000;
    naturalHeight = options.height || 4000;
    async decode() { if (options.failed) throw new Error('private codec error'); }
    removeAttribute() {}
  };
  const canvas = {
    getContext: () => ({drawImage(_img,x,y,width,height){draws.push([width,height]);}}),
    toBlob(callback,type) {
      encoded.push(type);
      callback(options.retry && encoded.length === 1 ? null : new Blob(['pixels'], {type:options.fallback || type}));
    }
  };
  globalThis.document = {createElement(name) {assert.equal(name,'canvas');return canvas;}};
  t.after(() => {globalThis.Image=previousImage;globalThis.document=previousDocument;});
  return {draws,encoded,canvas};
}

const prepare = file => prepareReferenceImage(file,new AbortController().signal);
test('compliant original bytes pass through unchanged without a canvas', async t => {
  const {draws} = photoBrowser(t,{width:4032,height:3024});
  assert.equal(await prepare(image),image);
  const unnamedType = new File([image], 'phone.jpg');
  const source = await prepare(unnamedType);
  assert.equal(source.type, 'image/jpeg');
  assert.deepEqual(await source.arrayBuffer(), await image.arrayBuffer());
  assert.deepEqual(draws,[]);
});
test('reduce large photos locally, release the canvas and recover from an allocation failure', async t => {
  const {draws,encoded,canvas} = photoBrowser(t,{retry:true});
  const result = await prepare(image);
  assert.deepEqual(draws,[[4096,2731],[3072,2048]]);
  assert.deepEqual(encoded,['image/jpeg','image/jpeg']);
  assert.equal(result.name,'reference.jpg');
  assert.equal(canvas.width,0);
  assert.equal(canvas.height,0);
});
test('convert readable HEIC to JPEG without upscaling', async t => {
  const first = photoBrowser(t,{width:640,height:480});
  assert.equal((await prepare(heic)).type,'image/jpeg');
  assert.deepEqual(first.draws,[[640,480]]);
  assert.deepEqual(first.encoded,['image/jpeg']);
});
test('a PNG returned by the browser for WebP keeps its true MIME and extension', async t => {
  const {encoded} = photoBrowser(t,{fallback:'image/png'});
  const result = await prepare(new File(['RIFF1234WEBP'], 'input.webp', {type:'image/webp'}));
  assert.deepEqual(encoded,['image/webp']);
  assert.equal(result.name, 'reference.png');
  assert.equal(result.type, 'image/png');
});
test('reject corrupt, unsupported, unreadable HEIC and cancelled images before uploading', async t => {
  const {draws} = photoBrowser(t,{failed:true});
  await assert.rejects(prepare(heic), {messageKey:'generation.refHeicUnavailable'});
  await assert.rejects(prepare(image), {messageKey:'errors.referenceUnreadable'});
  await assert.rejects(prepare(new File(['not an image'],'pretend.jpg',{type:'image/jpeg'})), {messageKey:'errors.referenceFormat'});
  const controller = new AbortController();
  controller.abort();
  await assert.rejects(prepareReferenceImage(image,controller.signal), {name:'AbortError'});
  assert.deepEqual(draws,[]);
});
