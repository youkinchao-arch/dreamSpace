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
    assert.match(content(root), /一次分析生成 15 字以内的中文作品标题和 3～5 个标签/);
    assert.match(content(root), /保留已有标题和标签/);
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

test('tag model rows only offer edit and delete, with no manual probe UI or calls', async () => {
  const rows = ['openai_chat', 'openai_responses', 'custom'].map(protocol => ({
    id:protocol, displayName:'示例', version:3, status:'disabled', protocol, configured:true,
  }));
  for (const allowed of [false, true]) {
    const requests = [];
    const api = createAdminApi({token:()=> 'fixture', unauthorized:assert.fail, fetch:async (path, options) => {
      requests.push([path, options.method]);
      return Response.json(rows);
    }});
    await mount(Models, api, async root => {
      assert.match(content(root), /系统设置.*基础设置.*自动分析/);
      assert.doesNotMatch(content(root), /测试分析|测试成功|分析中|系统示例|调用费用/);
      const groups = nodes(root, n => n.props.class === 'ai-tag-model-row-actions');
      assert.equal(groups.length, rows.length);
      for (const group of groups) {
        const actions = nodes(group, n => n.tag === 'button');
        assert.deepEqual(actions.map(content), ['编辑配置', '删除']);
        assert.equal(actions[1].props.disabled, !allowed);
      }
      assert.deepEqual(requests, [['/api/admin/models/ai-tag-analysis', 'GET']]);
    }, allowed);
  }
});
