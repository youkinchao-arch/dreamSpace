import { test } from 'node:test';
import assert from 'node:assert/strict';
import { AdminApiError,createAdminApi } from '../.test-dist/admin-api.js';
import Card from '../.test-dist/components/WechatLoginSettings.js';
import { content,element,flush,nodes,renderer } from './support/vue-renderer.mjs';

const websiteAppId='wx1111111111111111';
const serviceAppId='wx2222222222222222';
const fixture='test-only-credential';
const initial={version:1,enabled:false,websiteAppId:'',serviceAppId:'',
  websiteSecretConfigured:false,serviceSecretConfigured:false,
  callbackUrl:'https://example.test/api/user/auth/wechat/callback'};
const configured={...initial,websiteAppId,websiteSecretConfigured:true,enabled:true,version:2};

async function mount(api,check,canWrite=true) {
  const previous=globalThis.window,previousDocument=globalThis.Document;
  // Vue checks the owning document before wiping a previously edited input.
  globalThis.Document=class Document {};
  globalThis.window=Object.assign(new EventTarget(),{confirm:()=>false});
  const root=element('root');
  const app=renderer.createApp(Card,{api:{wechatLoginSettings:async()=>initial,
    saveWechatLoginSettings:assert.fail,...api},canWrite});
  try {
    const card=app.mount(root);
    await flush();
    const field=id=>nodes(root,n=>n.props.id===id)[0];
    const change=(id,value)=>{const input=field(id);input.getRootNode=()=>new Document();input.value=value;input.dispatchEvent(new Event('input'));};
    const toggle=()=>nodes(root,n=>n.props.role==='switch')[0].props.onClick();
    const reload=()=>nodes(root,n=>n.tag==='button')[0].props.onClick();
    const save=()=>nodes(root,n=>n.tag==='form')[0].props.onSubmit({preventDefault(){}});
    const disabled=()=>nodes(root,n=>n.tag==='button'&&n.props.type==='submit')[0].props.disabled;
    await check({root,card,field,change,reload,toggle,save,disabled});
  } finally { app.unmount();globalThis.window=previous;globalThis.Document=previousDocument; }
}

test('inactive by default, accepts a complete channel, wipes submitted secrets and reuses unchanged credentials',async()=>{
  const requests=[];
  await mount({saveWechatLoginSettings:async body=>{
    requests.push(body);
    return requests.length===1 ? configured : {...configured,version:3,serviceAppId,serviceSecretConfigured:true};
  }},async({root,card,field,change,toggle,save,disabled})=>{
    assert.ok(disabled());assert.ok(card.canLeave());assert.match(content(root),/关闭/);
    toggle();await flush();assert.match(content(root),/至少配置/);assert.ok(disabled());
    for (const [key,value] of [['websiteAppId','invalid'],['websiteAppId',websiteAppId],
      ['websiteSecret','short'],['websiteSecret',fixture+' ']]) {
      change(key,value);await flush();assert.ok(disabled());await save();
    }
    change('websiteSecret',fixture);await flush();
    assert.equal(disabled(),false);assert.equal(card.canLeave(),false);
    await save();await flush();
    assert.deepEqual(requests,[{version:1,enabled:true,websiteAppId,serviceAppId:'',websiteSecret:fixture}]);
    assert.equal(field('websiteSecret').props.type,'password');assert.equal(field('websiteSecret').value,'');
    assert.ok(card.canLeave());assert.match(field('websiteSecret').props.placeholder,/留空沿用/);
    change('serviceAppId',websiteAppId);change('serviceSecret',fixture);
    await flush();assert.ok(disabled());assert.match(content(root),/不同的 AppID/);
    change('serviceAppId',serviceAppId);await flush();assert.equal(disabled(),false);
    await save();await flush();
    assert.deepEqual(requests[1],{version:2,enabled:true,websiteAppId,serviceAppId,serviceSecret:fixture});
    assert.equal(field('serviceSecret').value,'');assert.ok(!content(root).includes(fixture));
  });
});

test('new application needs its own secret, missing site blocks activation but never switch-off',async()=>{
  const requests=[];
  const noSite={...configured,callbackUrl:''};
  await mount({wechatLoginSettings:async()=>noSite,saveWechatLoginSettings:async input=>{
    requests.push(input);return {...noSite,enabled:false,version:3};
  }},async({root,change,toggle,save,disabled})=>{
    assert.match(content(root),/USER_PUBLIC_URL/);
    change('websiteAppId',serviceAppId);await flush();assert.match(content(root),/对应的密钥/);assert.ok(disabled());
    toggle();await flush();assert.ok(disabled());
    assert.match(content(root),/仅使用微信登录的用户将无法再次登录/);
    change('websiteAppId',websiteAppId);await flush();assert.equal(disabled(),false);
    await save();await flush();toggle();await flush();assert.ok(disabled());await save();
    assert.deepEqual(requests,[{version:2,enabled:false,websiteAppId,serviceAppId:''}]);
  });
});

test('read-only roles cannot mutate either channel or the switch',async()=>{
  await mount({},async({root,change,toggle,save,disabled})=>{
    assert.match(content(root),/仅可查看/);
    const channels=nodes(root,n=>n.tag==='fieldset');
    assert.equal(channels.length,2);assert.ok(channels.every(field=>field.props.disabled));
    toggle();change('websiteAppId',websiteAppId);change('websiteSecret',fixture);
    await flush();assert.ok(disabled());await save();
    assert.equal(nodes(root,n=>n.props.role==='switch')[0].props['aria-checked'],false);
  },false);
});

test('retry after unavailable configuration never pre-fills a secret or a fictitious version',async()=>{
  let reads=0;
  await mount({wechatLoginSettings:async()=>{
    if(++reads===1) throw new Error(fixture);
    return configured;
  }},async({root,field,reload})=>{
    assert.match(content(root),/读取失败/);assert.ok(!content(root).includes(fixture));
    assert.equal(field('websiteAppId'),undefined);
    await reload();await flush();
    assert.equal(field('websiteAppId').value,websiteAppId);assert.equal(field('websiteSecret').value,'');
  });
});

test('a failed refresh cannot restore a discarded draft or submit a stale switch',async()=>{
  let reads=0,writes=0;
  await mount({wechatLoginSettings:async()=>{
    if (++reads===2) throw new Error('offline');
    return configured;
  },saveWechatLoginSettings:async()=>{writes++;return configured;}},async({card,root,change,reload,field,toggle,save})=>{
    toggle();change('websiteSecret',fixture);await flush();
    globalThis.window.confirm=()=>true;
    await reload();await flush();
    assert.match(content(root),/读取失败/);
    globalThis.window.confirm=()=>false;
    assert.equal(card.canLeave(),true);
    assert.ok(!field('websiteAppId'));
    assert.equal(nodes(root,n=>n.props.role==='switch').length,0);
    await save();assert.equal(writes,0);
    await reload();await flush();
    assert.equal(field('websiteSecret').value,'');
    assert.equal(nodes(root,n=>n.props.role==='switch')[0].props['aria-checked'],true);
  });
});

test('an incomplete save response cannot claim success or erase the unsaved configuration',async()=>{
  for(const response of [undefined,{}, initial, {...configured,version:0}, {...configured,version:1},
    {...configured,enabled:'true'}, {...configured,enabled:false}, {...configured,websiteAppId:serviceAppId},
    {...configured,websiteSecretConfigured:false}, {...configured,serviceAppId:undefined}]) {
    await mount({saveWechatLoginSettings:async()=>response},async({root,card,field,change,toggle,save})=>{
      change('websiteAppId',websiteAppId);change('websiteSecret',fixture);toggle();await flush();
      await save();await flush();
      assert.match(content(root),/无法确认保存结果，请刷新核对/);
      assert.doesNotMatch(content(root),/设置已保存/);
      assert.equal(card.canLeave(),false);
      assert.equal(field('websiteAppId').value,websiteAppId);
      assert.equal(field('websiteSecret').value,fixture);
    });
  }
});

test('concurrent submit blocked, stale writes keep draft until reload is explicitly confirmed',async()=>{
  let finish,writes=0,reads=0;
  await mount({wechatLoginSettings:async()=>{reads++;return configured;},saveWechatLoginSettings:async()=>{
    writes++;await new Promise(resolve=>finish=resolve);throw new AdminApiError(409,'微信登录配置已更新，请刷新后再保存。');
  }},async({root,card,field,change,reload,save,disabled})=>{
    change('websiteSecret',fixture);await flush();
    const first=save();await save();await flush();
    assert.equal(writes,1);assert.equal(card.canLeave(),false);assert.ok(disabled());
    finish();await first;await flush();
    assert.match(content(root),/请刷新后再保存/);assert.equal(card.canLeave(),false);
    await reload();assert.equal(reads,1);assert.equal(field('websiteSecret').value,fixture);
    globalThis.window.confirm=()=>true;await reload();await flush();
    assert.equal(reads,2);assert.ok(card.canLeave());assert.equal(field('websiteSecret').value,'');
  });
});

test('settings use the authenticated isolated endpoint and never show proxy bodies on failure',async()=>{
  const api=createAdminApi({token:()=>'test',unauthorized:assert.fail,fetch:async (url,options)=>{
    assert.equal(url,'/api/admin/system-settings/wechat-login');
    assert.equal(options.headers.Authorization,'Bearer test');
    assert.equal(options.cache,'no-store');assert.equal(options.redirect,'error');
    if (options.method==='GET') return new Response(JSON.stringify(initial));
    assert.equal(options.method,'PUT');assert.equal(JSON.parse(options.body).websiteSecret,fixture);
    return new Response('<html>'+fixture+'</html>',{status:502});
  }});
  assert.deepEqual(await api.wechatLoginSettings(),initial);
  await assert.rejects(api.saveWechatLoginSettings({version:1,enabled:false,websiteAppId,serviceAppId:'',websiteSecret:fixture}),
    e=>e.status===502&&!e.message.includes(fixture));
});
