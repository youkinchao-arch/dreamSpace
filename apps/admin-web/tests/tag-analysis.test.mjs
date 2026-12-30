import assert from 'node:assert/strict';
import { test } from 'node:test';
import { createAdminApi } from '../.test-dist/admin-api.js';
import Settings from '../.test-dist/components/TagAnalysisSettings.js';
import Models from '../.test-dist/components/AiTagModelSettings.js';
import { content, element, flush, nodes, renderer } from './support/vue-renderer.mjs';

const initial = {enabled:false, available:true, version:3, modelConfigured:true, reason:'可开启'};
async function mount(component, api, run, canWrite=true) {
  const root = element('root');
  const app = renderer.createApp(component,{api, canWrite, ...(component===Settings ? {onNavigateModels:()=>{}} : {})});
  try {
    app.mount(root);
    await flush();
    const toggle = () => nodes(root, n=>n.props.role==='switch')[0];
    await run(root,toggle);
  } finally { app.unmount(); }
}

test('switch persists the displayed version once, waits for confirmation and can turn off',async()=>{
  const sent=[];
  let finish;
  await mount(Settings,{
    tagAnalysisSettings:async()=>initial,
    saveTagAnalysisSettings: async body=>{
      sent.push(body);
      await new Promise(resolve=>finish=resolve);
      return {...initial,enabled:body.enabled,version:body.expectedVersion+1};
    }
  },async(root,toggle)=>{
    assert.equal(toggle().props.disabled,false);
    for(const enabled of [true,false]){
      const pending=toggle().props.onClick();
      toggle().props.onClick();
      await flush();
      assert.equal(toggle().props.disabled,true);
      assert.equal(toggle().props['aria-checked'],!enabled);
      finish();
      await pending;
      await flush();
      assert.equal(toggle().props['aria-checked'],enabled);
      assert.match(content(root), enabled ? /已开启/ : /已关闭/);
    }
    assert.deepEqual(sent,[{enabled:true,expectedVersion:3},{enabled:false,expectedVersion:4}]);
  });
});

test('read-only and unavailable switches are disabled, a rejected write keeps the old state',async()=>{
  for (const canWrite of [false,true]) {
    await mount(Settings,{tagAnalysisSettings:async()=>({...initial,available:!canWrite}),saveTagAnalysisSettings:assert.fail},
      async(root,toggle)=>{assert.ok(toggle().props.disabled);await toggle().props.onClick();},canWrite);
  }
  await mount(Settings,{tagAnalysisSettings:async()=>initial,saveTagAnalysisSettings:async()=>{throw Error();}},async(root,toggle)=>{
    await toggle().props.onClick();await flush();
    assert.match(content(root),/保存失败/);
    assert.equal(toggle().props['aria-checked'],false);
    assert.equal(toggle().props.disabled,false);
  });
});

test('model test submits a saved revision only and displays the returned tags without any other action',async()=>{
  const list=[{id:'demo',displayName:'示例',version:7,configured:true,protocol:'openai_chat',timeoutMs:3000}];
  const sent=[];
  const api=createAdminApi({token:()=> 'fixture',unauthorized:assert.fail,fetch:async(path,options)=>{
    if (options.method==='GET') return Response.json(list);
    sent.push([path,options.method,JSON.parse(options.body)]);
    return Response.json({sample:'橘猫',tags:['猫咪','写实','窗台'],durationMs:128});
  }});
  await mount(Models,api,async root=>{
    const button=nodes(root,n=>n.tag==='button' && content(n).includes('测试分析'))[0];
    const pending=button.props.onClick();
    button.props.onClick();
    await pending;await flush();
    assert.deepEqual(sent,[['/api/admin/models/ai-tag-analysis/demo/test','POST',{expectedVersion:7}]]);
    assert.match(content(root),/测试成功.*128 ms.*橘猫.*#猫咪.*#窗台/);
  });
});

test('a saved Responses model can be tested without enabling it, custom and read-only rows cannot',async()=>{
  const rows = ['openai_responses','custom'].map(protocol=>({
    id:protocol,displayName:'样例',version:3,status:'disabled',protocol,configured:true
  }));
  let count=0;
  for(const allowed of [false,true]){
    await mount(Models,{
      aiTagModelSettings:async()=>rows,
      testAiTagModel:async row=>{
        assert.equal(row.id,'openai_responses');
        count++;
        return {sample:'样例',durationMs:30,tags:['书桌','窗边','灯光']};
      }
    },async root=>{
      const [responses,custom]=nodes(root,n=>n.tag==='button' && content(n).includes('测试分析'));
      assert.match(content(root),/Responses API/);
      assert.equal(responses.props.disabled,!allowed);
      assert.equal(custom.props.disabled,true);
      await custom.props.onClick();
      await responses.props.onClick();
      await flush();
      assert.equal(count,allowed?1:0);
      if(allowed) assert.match(content(root),/#书桌.*#灯光/);
    },allowed);
  }
});

test('provider errors retain safe feedback, gateway timeout warns against repeat billing',async()=>{
  for(const status of [422,504]){
    const model={id:'probe',version:2,configured:true,protocol:'openai_chat',timeoutMs:5000};
    const api=createAdminApi({token:()=> 'fixture',unauthorized:assert.fail,fetch:async(_,options)=>{
      if(options.method==='GET')return Response.json([model]);
      if(status===422)return Response.json({code:'MODEL_CONFIGURATION_ERROR',message:'模型鉴权失败（HTTP 401）'},{status});
      return new Response('untrusted diagnostic text',{status});
    }});
    await mount(Models,api,async root=>{
      const button=nodes(root,n=>n.tag==='button' && content(n).includes('测试分析'))[0];
      await button.props.onClick();await flush();
      assert.match(content(root),status===422?/模型鉴权失败（HTTP 401）/:/请勿连续重试/);
      assert.doesNotMatch(content(root),/untrusted diagnostic text/);
      assert.equal(button.props.disabled,false);
    });
  }
});
