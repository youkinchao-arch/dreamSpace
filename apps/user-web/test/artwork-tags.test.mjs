import { test } from 'node:test';
import assert from 'node:assert/strict';
import { artworkTags,renderArtworkTags } from '../src/artwork-tags.js';
import { publicInspiration } from '../src/public-author.js';

const tag = { id:'portrait', name:'人像', slug:'portrait' };
test('system tags come first, AI labels keep their order and the visible total never exceeds five',()=>{
  const item = {tags:[tag],aiTags:['人像',' Film ','film','古风','白衣','日落','额外']};
  const visible = artworkTags(item);
  assert.deepEqual(visible.map(t=>t.label),['人像','Film','古风','白衣','日落']);
  assert.equal(visible[0].tag,tag);
  assert.ok(visible.slice(1).every(t=>!t.tag));
  assert.equal(item.aiTags.length,7);
  assert.deepEqual(artworkTags({tags:[tag]}),[{label:'人像',tag}]);
  assert.deepEqual(artworkTags({aiTags:[null,'  ',{name:'bad'}]}),[]);
});

test('both public response formats preserve free labels without converting them to system tags',()=>{
  for (const field of ['ai_tags','aiTags']) {
    const work = publicInspiration({[field]:['日落','公路','电影感'], tags:[tag],private_prompt:'secret'});
    assert.deepEqual(artworkTags(work).map(t=>t.label),['人像','日落','公路','电影感']);
    assert.deepEqual(work.tags,[tag]);
    assert.equal(work.prompt,'');
  }
});

test('labels use the system ID or an explicit AI search, empty and switching pictures clear old labels',()=>{
  const original = globalThis.document;
  const chips = [];
  const host = {replaceChildren(){chips.length=0;},append(chip){chips.push(chip);},get childElementCount(){return chips.length;}};
  let hidden, selected;
  const section = {querySelector:()=>host,classList:{toggle(_,value){hidden=value;}}};
  globalThis.document = {createElement:type=>Object.assign(new EventTarget(),{tagName:type})};
  try {
    renderArtworkTags(section,{tags:[tag],aiTags:['<svg>']},chosen=>{selected=chosen;});
    assert.equal(hidden,false);
    assert.deepEqual(chips.map(c=>c.tagName),['button','button']);
    assert.equal(chips[1].textContent,'#<svg>');
    chips[1].dispatchEvent(new Event('click'));
    assert.deepEqual(selected,{source:'ai',name:'<svg>'});
    chips[0].dispatchEvent(new Event('click'));
    assert.equal(selected,tag);
    renderArtworkTags(section,{aiTags:['私密'],privateContent:true},()=>assert.fail('private label'));
    assert.deepEqual(chips.map(c=>c.tagName),['span']);
    renderArtworkTags(section,{aiTags:['深秋']});
    assert.deepEqual(chips.map(c=>c.tagName),['span']);
    renderArtworkTags(section,{});
    assert.equal(hidden,true);
    assert.equal(chips.length,0);
  } finally { globalThis.document = original; }
});
