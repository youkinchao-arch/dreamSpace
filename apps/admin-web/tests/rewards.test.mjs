import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createAdminApi } from '../.test-dist/admin-api.js';
import Card from '../.test-dist/components/RewardSettingsCard.js';
import { content,element,flush,nodes,renderer } from './support/vue-renderer.mjs';

const initial={version:5,checkinPoints:20,invitePoints:50};
async function mount(api,run,canWrite=true) {
  const previous=globalThis.window;
  globalThis.window=Object.assign(new EventTarget(),{confirm:()=>false});
  const root=element('root'),app=renderer.createApp(Card,{api:{rewardSettings:async()=>initial,...api},canWrite});
  try {
    const card=app.mount(root);
    await flush();
    const fields=nodes(root,n=>n.tag==='input');
    const change=(i,value)=>{ fields[i].value=value; fields[i].dispatchEvent(new Event('input')); };
    const save=()=>nodes(root,n=>n.tag==='form')[0].props.onSubmit({preventDefault(){}});
    const disabled=()=>nodes(root,n=>n.tag==='button'&&n.props.type==='submit')[0].props.disabled;
    await run({root,card,change,save,disabled});
  } finally { app.unmount();globalThis.window=previous; }
}

test('reward settings reject invalid values and keep zero distinct from blank',async()=>{
  const requests=[];
  await mount({saveRewardSettings:async body=>{requests.push(body);return {...body,version:6};}},async({root,card,change,save,disabled})=>{
    assert.ok(disabled());assert.ok(card.canLeave());
    for(const bad of ['','-1','1.2','0.5','1e2','100001','ABC']) {
      change(0,bad);await flush();assert.ok(disabled());await save();
    }
    assert.deepEqual(requests,[]);
    change(0,'0');change(1,'100000');await flush();
    assert.equal(card.canLeave(),false);assert.equal(disabled(),false);
    await save();await flush();
    assert.deepEqual(requests,[{version:5,checkinPoints:0,invitePoints:100000}]);
    assert.match(content(root),/已暂停/);assert.match(content(root),/配置版本 6/);assert.ok(card.canLeave());
  });
});
test('duplicate submit and rejected settings retain the draft and block navigation',async()=>{
  let calls=0,finish;
  await mount({saveRewardSettings:async()=>{calls++;await new Promise(resolve=>finish=resolve);throw new Error();}},
    async({root,card,change,save,disabled})=>{
      change(1,'0');await flush();
      const first=save(),second=save();await flush();
      assert.equal(calls,1);assert.ok(disabled());assert.equal(card.canLeave(),false);
      finish();await Promise.all([first,second]);await flush();
      assert.match(content(root),/保存失败/);assert.match(content(root),/有未保存修改/);
      assert.equal(card.canLeave(),false);
      globalThis.window.confirm=()=>true;assert.ok(card.canLeave());
    });
});
test('a stale reward write is recognizable and only the approved error message is displayed',async()=>{
  const message='奖励点数已由其他管理员修改，请刷新后再保存';
  const api = createAdminApi({ token:()=> 'test', unauthorized:assert.fail, fetch: async(path,options)=>{
    assert.equal(path,'/api/admin/system-settings/rewards');
    assert.equal(options.method,'PUT');
    return new Response(JSON.stringify({code:'SYSTEM_SETTINGS_ERROR',message}),{status:409});
  }});
  await assert.rejects(api.saveRewardSettings({...initial,checkinPoints:30}),{status:409,message});
});

test('read-only users cannot save rewards',async()=>{
  await mount({saveRewardSettings:assert.fail},async({root,disabled,change,save})=>{
    assert.ok(nodes(root,n=>n.tag==='fieldset')[0].props.disabled);
    assert.match(content(root),/仅可查看/);change(0,'30');await flush();assert.ok(disabled());await save();
  },false);
});
test('a failed read shows retry without initialising phantom defaults',async()=>{
  await mount({rewardSettings:async()=>{throw new Error();}},async({root})=>{
    assert.match(content(root),/读取失败/);assert.equal(nodes(root,n=>n.tag==='input').length,0);
  });
});
