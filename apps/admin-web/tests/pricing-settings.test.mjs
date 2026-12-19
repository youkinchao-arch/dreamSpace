import { test } from 'node:test';
import assert from 'node:assert/strict';
import Panel from '../.test-dist/components/SystemPricingSettings.js';
import { content,element,flush,nodes,renderer } from './support/vue-renderer.mjs';

const image={type:'image',unit:'image',billingAvailable:true,version:4,standard2k:10,standard4k:20,promo2k:null,promo4k:null,
  standardPerSecond:null,promoPerSecond:null,promoStartsAt:null,promoEndsAt:null,effectivePoints:{'2K':10,'4K':20},status:'standard',updatedBy:'staff',updatedAt:'2026-11-26T04:00:00Z'};
const video={...image,type:'video',unit:'second',billingAvailable:false,version:0,standard2k:null,standard4k:null,standardPerSecond:null,effectivePoints:{},status:'unconfigured',updatedAt:null};
const button=(root,label)=>nodes(root,n=>n.tag==='button'&&content(n).trim()===label)[0];
async function mount(api,run,canWrite=true) {
  const previousWindow=globalThis.window,previousDocument=globalThis.document;
  globalThis.window=Object.assign(new EventTarget(),{confirm:()=>false});globalThis.document={hidden:false};
  const root=element('root'),app=renderer.createApp(Panel,{api,canWrite});
  try {app.mount(root);await flush();await run(root);} finally {app.unmount();globalThis.window=previousWindow;globalThis.document=previousDocument;}
}
test('pricing save keeps the displayed version and rate, prevents double save, and preserves rejected drafts',async()=>{
  let calls=0,body,finish;
  const api={pricing:async()=>image,savePricing:async(type,input)=>{calls++;body=input;await new Promise(resolve=>finish=resolve);throw new Error('conflict');}};
  await mount(api,async root=>{
    const input=nodes(root,n=>n.tag==='input'&&n.props.type==='number')[0];input.value=13;input.props['onUpdate:modelValue'](13);await flush();
    const submit=nodes(root,n=>n.tag==='form')[0].props.onSubmit;
    const first=submit({preventDefault(){}}),second=submit({preventDefault(){}});await flush();
    assert.equal(calls,1);assert.equal(body.version,4);assert.equal(body.standard2k,13);assert.equal(body.standardPerSecond,null);
    assert.equal(button(root,'保存中…').props.disabled,true);
    finish();await Promise.all([first,second]);await flush();
    assert.equal(nodes(root,n=>n.tag==='input'&&n.props.type==='number')[0].value,13);
    assert.match(content(root),/有未保存修改/);assert.match(content(root),/资费保存失败/);
  });
});
test('unsaved pricing cannot be discarded by changing media type without confirmation',async()=>{
  const calls=[];
  await mount({pricing:async type=>{calls.push(type);return type==='image'?image:video;}},async root=>{
    const input=nodes(root,n=>n.tag==='input'&&n.props.type==='number')[0];input.value=13;input.props['onUpdate:modelValue'](13);await flush();
    await button(root,'视频').props.onClick();await flush();assert.deepEqual(calls,['image']);
    window.confirm=()=>true;await button(root,'视频').props.onClick();await flush();
    assert.deepEqual(calls,['image','video']);assert.match(content(root),/尚未配置/);assert.match(content(root),/点\/秒/);assert.match(content(root),/暂未用于任务扣点/);
  });
});
test('read-only pricing never enables the save control',async()=>{
  await mount({pricing:async()=>image},async root=>{
    assert.equal(button(root,'保存资费').props.disabled,true);assert.match(content(root),/仅可查看/);
    assert.equal(nodes(root,n=>n.tag==='fieldset')[0].props.disabled,true);
  },false);
});
