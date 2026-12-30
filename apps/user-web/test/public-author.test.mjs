import assert from 'node:assert/strict';
import { test } from 'node:test';
import { publicInspiration, authorRouteId, isOwnAuthor, escapePublicText, pixelDimensions } from '../src/public-author.js';

test('public author route accepts exact UUID links and rejects malformed paths', () => {
  const id = '00000000-0000-0000-0000-000000000001';
  assert.equal(authorRouteId(`#author/${id}`), id); assert.equal(authorRouteId(`author/${id}`), id);
  for (const hash of ['author/x', '#profile', `#author/${id}/avatar`, '#author/<script>', '#author/../profile']) assert.equal(authorRouteId(hash), null);
});
test('author ownership uses the authenticated user id and is case-insensitive', () => {
  const id = '00000000-0000-0000-0000-000000000001';
  assert.equal(isOwnAuthor(id, id), true);
  assert.equal(isOwnAuthor(id.toUpperCase(), id), true);
  assert.equal(isOwnAuthor(id, '00000000-0000-0000-0000-000000000002'), false);
  assert.equal(isOwnAuthor(id, null), false);
  assert.equal(isOwnAuthor(null, id), false);
});
test('public feed and public author work use actual author and public prompt only', () => {
  const feed = publicInspiration({ id:'work', title:'公开标题', image_url:'/image', public_prompt:'PUBLIC', prompt:'SECRET', aspect_ratio:'16:9', resolution:'4K', image_count:4, author_id:'owner', author_nickname:'原作者' });
  assert.equal(feed.authorId,'owner');assert.equal(feed.author,'原作者');assert.equal(feed.prompt,'PUBLIC');assert.equal(feed.ratio,'16:9');assert.equal(feed.imageCount,4);assert.equal(feed.likes,undefined);
  assert.equal(feed.category,undefined);
  const author = publicInspiration({ id:'work',title:'公开标题',imageUrl:'/image',publicPrompt:'PUBLIC',aspectRatio:'9:16',resolution:'2K',imageCount:2 }, {id:'owner',nickname:'原作者',avatarUrl:'/avatar'});
  assert.equal(author.prompt,'PUBLIC');assert.equal(author.authorAvatar,'/avatar');assert.equal(author.imageCount,2);assert.equal(author.ratio,'9:16');
});
test('the public author and feed expose the same settings, distinct from the returned file', () => {
  const feed=publicInspiration({quality:'high',output_format:'jpeg',pixel_width:1672,pixel_height:941,
    content_type:'image/webp',aspect_ratio:'智能',resolution:'2K',image_count:3,public_prompt:'ok'});
  const page=publicInspiration({quality:'high',outputFormat:'jpeg',pixelWidth:1672,pixelHeight:941,
    contentType:'image/webp',aspectRatio:'智能',resolution:'2K',imageCount:3,publicPrompt:'ok'});
  assert.deepEqual(feed,page);
  assert.equal(page.pixelSize,'1672 × 941');
  assert.equal(page.resolution,'2K');
  assert.equal(page.imageCount,3);
  assert.equal(page.quality,'high');
  assert.equal(page.outputFormat,'jpeg');
  assert.equal(page.contentType,'image/webp');
});
test('user supplied display names and titles cannot inject attributes or markup', () => {
  assert.equal(escapePublicText('<img src=x onerror="x">&\''),'&lt;img src=x onerror=&quot;x&quot;&gt;&amp;&#39;');
});
test('pixel dimensions use real integer image dimensions and never infer from generation ratio', () => {
  assert.equal(pixelDimensions(1024,1536),'1024 × 1536');
  assert.equal(pixelDimensions(0,1536),'—');
  assert.equal(pixelDimensions(1024.5,1536),'—');
});

test('only resolved titles are rendered, with no invented fallback or prompt changes', () => {
  for (const title of [undefined, null, '', ' 　', 4, {}, ['untrusted']]) {
    const item = publicInspiration({ title, public_prompt: 'Public', ai_title: 'Hidden', prompt: 'Private' });
    assert.equal(item.title, '');
    assert.equal(item.prompt, 'Public');
  }
  for (const title of ['桥畔春日', '历史题名'.repeat(50), '<b>作品</b>']) {
    const item = publicInspiration({ title: ' ' + title + ' ', publicPrompt: 'Original', aiTags:['花朵','晴空','河流'] });
    assert.equal(item.title, title);
    assert.equal(item.prompt, 'Original');
    assert.deepEqual(item.aiTags, ['花朵','晴空','河流']);
  }
});
