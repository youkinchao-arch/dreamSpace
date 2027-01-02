import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {setLocale,t} from '../src/i18n.js';
import {authorizationTarget,mountWechatLogin,rememberWechat,takeWechat,wechatChannel,wechatOutcome} from '../src/wechat-login.js';

const attempt = 'a'.repeat(32);
const website = 'https://open.weixin.qq.com/connect/qrconnect?state='+attempt+'#wechat_redirect';
const service = 'https://open.weixin.qq.com/connect/oauth2/authorize?state='+attempt+'#wechat_redirect';
const both = {website:true,service:true};
const validSession = {
  token:'fixture',userId:'597866c1-8e31-445d-a0e0-7bd5d427f523',email:'qa@example.test',
  expiresAt:'2030-12-31T10:00:00.000Z',creditsRemaining:0,creditsTotal:0
};

function storage() {
  const saved = new Map();
  return {saved,getItem:k=>saved.get(k),setItem:(k,v)=>saved.set(k,v),removeItem:k=>saved.delete(k)};
}

test('mobile WeChat forms and feedback release the hidden bottom navigation space without clipping tall forms',()=>{
  const css=readFileSync(new URL('../src/style.css',import.meta.url),'utf8');
  const rule=css.match(/\.login-page:has\(([^{}]+)\)\s*\{([^}]*)\}/);
  assert.ok(rule);
  assert.match(rule[2],/padding-bottom:\s*0;/);
  for(const name of ['access','pending','feedback']) assert.ok(rule[1].includes('.wechat-'+name));
  assert.ok(rule[1].includes(':not(.hidden)'));
  assert.doesNotMatch(rule[2],/overflow(?:-y)?:\s*(hidden|clip)/);
});

test('desktop, WeChat and ordinary phones expose only a configured entry',()=>{
  for (const [userAgent,maxTouchPoints,channel] of [
    ['Chrome/140',0,'website'],['iPhone Mobile MicroMessenger/8',5,'service'],['MicroMessenger',0,'service'],
    ['iPad',5,'guide'],['Mobile',1,'guide'],['Android',5,'guide'],['Macintosh',5,'guide'],['Macintosh',0,'website']
  ]) {
    const browser={userAgent,maxTouchPoints};
    assert.equal(wechatChannel(both,browser),channel);
    assert.equal(wechatChannel({},browser),'');
    assert.equal(wechatChannel({website:'true',service:1},browser),'');
    assert.equal(wechatChannel({website:channel!=='website',service:channel==='website'},browser),'');
  }
});

test('only a known return outcome and exact provider URL with a matching request are usable',()=>{
  for(const outcome of ['complete','cancelled','expired','failed']) assert.equal(wechatOutcome('#wechat/'+outcome),outcome);
  for(const bad of ['#wechat','#wechat/success','#wechat/complete?token=value','#wechat/complete/other'])
    assert.equal(wechatOutcome(bad),'');
  assert.equal(authorizationTarget({attempt,authorizationUrl:website},'website'),website);
  assert.equal(authorizationTarget({attempt,authorizationUrl:service},'service'),service);
  for (const authorizationUrl of [null,service,website.replace('https','http'),website.replace('.com/','.com.example.test/'),
    website.replace('open.','id:pass@open.'),website.replace(attempt,'b'.repeat(32)),website.replace('wechat_redirect','')])
    assert.throws(()=>authorizationTarget({attempt,authorizationUrl},'website'));
});

test('a tab stores a single public request id with allowlisted navigation data only',()=>{
  const store=storage();
  const internal={page:'billing',token:'reject',password:'reject',email:'reject',next:'https://other.test'};
  rememberWechat(store,attempt,internal);
  assert.equal([...store.saved.values()][0].includes('reject'),false);
  assert.deepEqual(takeWechat(store),{attempt,page:'billing'});
  assert.equal(takeWechat(store),null);
  rememberWechat(store,attempt,{page:'https://example.test'});
  assert.deepEqual(takeWechat(store),{attempt});
  assert.throws(()=>rememberWechat(store,'malformed',{}));
  assert.throws(()=>rememberWechat({setItem(){},getItem(){}},attempt,{}));
  assert.equal(takeWechat({getItem:()=>'{bad json',removeItem(){}}),null);
});

test('a WeChat round trip retains only the two safe artwork actions and never attaches an invitation to art',()=>{
  const store=storage();
  const id='00845c18-b815-46dd-b8fc-b55c61c5aa11';
  for(const mode of ['register','login']) for(const action of ['recreate','reference']) {
    const artwork=mode+'/detail/'+id+'/'+action;
    rememberWechat(store,attempt,{artwork,page:'profile',invitationCode:'ABCDEFGH2345',prompt:'private',url:'https://other.test'});
    assert.deepEqual(takeWechat(store),{attempt,artwork});
    assert.equal(takeWechat(store),null);
  }
  const valid='login/detail/'+id+'/reference';
  for (const artwork of [valid+'?next=other',valid+'#login',valid+'/more',valid.replace('reference','download'),
      valid.replace('login','https://other.test'),[valid],{},true,null]) {
    rememberWechat(store,attempt,{artwork});
    assert.deepEqual(takeWechat(store),{attempt});
    store.setItem('dream-space-wechat-attempt',JSON.stringify({attempt,artwork}));
    assert.deepEqual(takeWechat(store),{attempt});
  }
});

test('an invitation remains editable in this tab only, never in a provider request or arbitrary return URL',async()=>{
  const code='ABCDEFGH2345';
  const store=storage();
  for(const value of [code,code.toLowerCase(),' '+code+' ']) {
    rememberWechat(store,attempt,{mode:'register',invitationCode:value,email:'hidden',verificationCode:'345678'});
    assert.deepEqual(takeWechat(store),{attempt,mode:'register',invitationCode:code});
  }
  for(const value of [123456789012,[],[code],{},code+'/profile',code+'?x',null,'']) {
    rememberWechat(store,attempt,{invitationCode:value});
    assert.deepEqual(takeWechat(store),{attempt});
  }
  await mount(async({ui,store,click,requests,destinations})=>{
    await ui.enter();
    await click('wechatStart');
    assert.deepEqual(requests[1],['start',{channel:'website',language:'en'}]);
    assert.deepEqual(destinations,[website]);
    assert.deepEqual(takeWechat(store),{attempt,mode:'register',invitationCode:code});
  },{context:()=>({mode:'register',invitationCode:code})});
  await mount(async({ui,click,requests,destinations})=>{
    await ui.enter();
    await click('wechatStart');
    assert.equal(requests.length,1);
    assert.deepEqual(destinations,[]);
  },{context:()=>null});
});

test('only the originating tab can restore the work while handling refusal, late sign-in or direct sign-in',async()=>{
  const artwork='register/detail/00845c18-b815-46dd-b8fc-b55c61c5aa11/recreate';
  for (const outcome of ['cancelled','expired','failed','complete','late']) {
    await mount(async({ui,store,requests,restored,sessions})=>{
      rememberWechat(store,attempt,{artwork});
      if (outcome==='late') {
        assert.equal(ui.discard(),artwork);
        assert.equal(ui.discard(),undefined);
        assert.deepEqual(restored,[]);
      } else {
        await ui.enter(outcome);
        assert.deepEqual(restored,[{attempt,artwork}]);
      }
      assert.deepEqual(requests[0],[outcome==='complete'?'complete':'cancel',{attempt}]);
      assert.equal(store.saved.size,0);
      assert.deepEqual(sessions,outcome==='complete'?[validSession]:[]);
    },{result:{bindingRequired:false,bindingExpiresInMs:0,session:validSession}});
  }
});

async function mount(check,override={}) {
  const prevWindow=globalThis.window,prevDocument=globalThis.document;
  const store=storage(),elements=new Map(),events={},requests=[],destinations=[],sessions=[],restored=[];
  let binding=0,cancelled=0;
  const controller = new AbortController();
  const node=id=>{
    if (!elements.has(id)) elements.set(id,{
      textContent:'',disabled:false,listeners:{},attributes:{},focused:false,
      addEventListener(event,handler){this.listeners[event]=handler;},
      classList:{hidden:true,add(k){this[k]=true;},remove(k){this[k]=false;},toggle(k,v){this[k]=v;}},
      setAttribute(k,v){this.attributes[k]=v;},removeAttribute(k){delete this.attributes[k];},
      getAttribute(k){return this.attributes[k];},focus(){this.focused=true;},scrollIntoView(){this.scrolled=true;}
    });
    return elements.get(id);
  };
  globalThis.document={getElementById:node};
  globalThis.window={
    navigator:{userAgent:override.userAgent || 'desktop'},sessionStorage:store,
    addEventListener:(type,listener)=>events[type]=listener,
    location:{assign:url=>destinations.push(url)},
    fetch:async(path,init)=>{
      assert.equal(init.credentials,'same-origin');
      assert.equal(init.redirect,'error');
      const action=path.split('/').pop();
      requests.push([action,init.body && JSON.parse(init.body)]);
      if (override.request) return override.request(action,init);
      const body={options:both,start:{attempt,authorizationUrl:website},complete:override.result};
      return {ok:true,json:async()=>body[action]};
    }
  };
  const ui=mountWechatLogin({signal:controller.signal,context:override.context||(()=>({page:'profile'})),focus:override.focus,
    restore:data=>restored.push(data),onSession:data=>sessions.push(data),onBinding:()=>binding++,onCancel:()=>cancelled++});
  try {
    await check({ui,store,events,node,requests,destinations,sessions,restored,
      click:id=>node(id).listeners.click(),binding:()=>binding,cancelled:()=>cancelled});
  } finally {controller.abort();globalThis.window=prevWindow;globalThis.document=prevDocument;}
}

test('guide stays on the phone and is keyboard-toggleable, launching no authorization',async()=>{
  await mount(async({ui,click,node,requests,destinations})=>{
    await ui.enter();await click('wechatStart');
    assert.equal(node('wechatStartLabel').textContent,t('auth.wechatHowTo'));
    assert.equal(node('wechatHint').textContent,t('auth.wechatGuide'));
    assert.ok(node('wechatHint').scrolled);
    assert.equal(node('emailFields').disabled,false);
    await click('wechatStart');assert.ok(node('wechatHint').classList.hidden);
    assert.deepEqual(requests,[['options',undefined]]);assert.deepEqual(destinations,[]);
  },{userAgent:'Mobile'});
});

test('changing email tabs clears earlier feedback and collapses the mobile guide without starting OAuth',async()=>{
  await mount(async({ui,click,node,requests})=>{
    await ui.enter('failed');
    assert.equal(node('wechatFeedback').textContent,t('errors.wechatUnavailable'));
    await click('wechatStart');
    assert.equal(node('wechatStart').attributes['aria-expanded'],'true');
    ui.clearNotices();
    assert.ok(node('wechatFeedback').classList.hidden);
    assert.ok(node('wechatHint').classList.hidden);
    assert.equal(node('wechatStart').attributes['aria-expanded'],'false');
    assert.deepEqual(requests,[['options',undefined]]);
  },{userAgent:'Mobile'});
});

test('expiry defers feedback focus to the agreement dialog while it is still open',async()=>{
  const original=Date.now;
  let now=original(),target;
  try {
    Date.now=()=>now;
    await mount(async({ui,store,node,events})=>{
      rememberWechat(store,attempt,{});
      await ui.enter('complete');
      now+=3000;
      events.focus();
      assert.equal(ui.binding(),'');
      assert.equal(node('wechatFeedback').textContent,t('errors.wechatExpired'));
      assert.equal(node('wechatFeedback').focused,false);
      assert.ok(target===node('wechatFeedback'));
    },{focus:element=>{target=element;},result:{bindingRequired:true,session:null,bindingExpiresInMs:3000}});
  } finally {Date.now=original;}
});

test('double start sends one request without email credentials and back restores email',async()=>{
  await mount(async({ui,click,requests,destinations,node,events,store})=>{
    await ui.enter();await Promise.all([click('wechatStart'),click('wechatStart')]);
    assert.deepEqual(destinations,[website]);
    assert.equal(requests.length,2);
    assert.deepEqual(requests[1],['start',{channel:'website',language:'en'}]);
    assert.ok(node('emailFields').disabled);
    events.pageshow({persisted:true});
    assert.equal(store.saved.size,0);
    assert.equal(node('emailFields').disabled,false);
    assert.equal(node('wechatFeedback').textContent,t('auth.wechatCancelled'));
    assert.equal(node('wechatFeedback').classList.notice,true);
    assert.deepEqual(requests[2],['cancel',{attempt}]);
  });
});

test('an unavailable provider and a failed storage write never block normal login or force a redirect',async()=>{
  await mount(async({ui,node})=>{
    await ui.enter();assert.ok(node('wechatAccess').classList.hidden);assert.equal(node('emailFields').disabled,false);
  },{request:async()=>{throw Error('unavailable');}});
  await mount(async({ui,node,click,destinations,store,requests})=>{
    store.setItem=()=>{throw Error('denied');};
    await ui.enter();await click('wechatStart');
    assert.equal(node('emailFields').disabled,false);
    assert.equal(node('wechatFeedback').textContent,t('errors.wechatUnavailable'));
    assert.deepEqual(destinations,[]);
    assert.deepEqual(requests.at(-1),['cancel',{attempt}]);
  });
});

test('a stale WeChat button disappears if the administrator switches off that channel',async()=>{
  let reads=0;
  await mount(async({ui,node,click,requests,destinations})=>{
    await ui.enter();
    assert.equal(node('wechatAccess').classList.hidden,false);
    await click('wechatStart');
    assert.deepEqual(requests.map(entry=>entry[0]),['options','start','options']);
    assert.equal(node('wechatAccess').classList.hidden,true);
    assert.equal(node('emailFields').disabled,false);
    assert.equal(node('wechatFeedback').textContent,t('errors.wechatUnavailable'));
    node('emailFields').listeners.input();
    assert.equal(node('wechatFeedback').textContent,'');
    assert.deepEqual(destinations,[]);
  },{request:async action=> action==='options'
    ? {ok:true,json:async()=>++reads===1?both:{website:false,service:false}}
    : {ok:false,json:async()=>({messageKey:'errors.wechatUnavailable'})}});
});

test('email verification and submission keep the optional login button inactive until done',async()=>{
  await mount(async({ui,node,click,requests,destinations})=>{
    const ready = ui.enter();
    ui.setEmailBusy(true);
    await ready;
    assert.equal(node('wechatStart').disabled,true);
    await click('wechatStart');
    assert.equal(requests.length,1);
    assert.deepEqual(destinations,[]);
    ui.setEmailBusy(false);
    assert.equal(node('wechatStart').disabled,false);
    await click('wechatStart');
    assert.deepEqual(destinations,[website]);
  });
});

test('only same-tab success restores the selected page, and the attempt is spent once',async()=>{
  const session={...validSession,email:null,creditsRemaining:12,creditsTotal:50};
  await mount(async({ui,store,restored,sessions,requests,node})=>{
    rememberWechat(store,attempt,{page:'profile'});
    await ui.enter('complete');
    assert.deepEqual(requests,[['complete',{attempt}]]);
    assert.deepEqual(restored,[{attempt,page:'profile'}]);assert.deepEqual(sessions,[session]);
    assert.equal(store.saved.size,0);
    await ui.enter('complete');
    assert.equal(node('wechatFeedback').textContent,t('errors.wechatExpired'));
    assert.equal(sessions.length,1);
  },{result:{bindingRequired:false,session,bindingExpiresInMs:0}});
});

test('an incomplete linked sign-in never opens the account or replaces its balance with a default',async()=>{
  const linked={bindingRequired:false,bindingExpiresInMs:0,session:validSession};
  for(const result of [{...linked,bindingExpiresInMs:undefined},{...linked,bindingExpiresInMs:1000},
    ...[{token:'  '},{userId:'incomplete'},{email:undefined},{email:''},{email:123},{expiresAt:'unknown'},{creditsRemaining:undefined},
        {creditsRemaining:'25'},{creditsTotal:null},{creditsTotal:1.5}].map(fields=>({
      ...linked,session:{...validSession,...fields}
    }))]) {
    await mount(async({ui,store,sessions,node,requests})=>{
      rememberWechat(store,attempt,{});
      await ui.enter('complete');
      assert.deepEqual(sessions,[]);
      assert.equal(node('emailFields').disabled,false);
      assert.equal(node('wechatFeedback').textContent,t('errors.wechatUnavailable'));
      assert.deepEqual(requests.map(r=>r[0]),['complete','cancel','options']);
    },{result});
  }
});

test('a first-time authorization requires an explicit choice, and cancel clears the pending proof',async()=>{
  await mount(async({ui,store,requests,click,binding,cancelled,sessions,node})=>{
    rememberWechat(store,attempt,{});
    await ui.enter('complete');
    assert.equal(binding(),1);assert.equal(ui.binding(),attempt);assert.equal(sessions.length,0);
    assert.equal(node('wechatPending').classList.hidden,false);
    await click('wechatCancel');
    assert.equal(cancelled(),1);assert.equal(ui.binding(),'');assert.ok(node('wechatPending').classList.hidden);
    assert.deepEqual(requests[1],['cancel',{attempt}]);
  },{result:{bindingRequired:true,session:null,bindingExpiresInMs:592000}});
});

test('a pending link expires on resume, before asking for another code or submitting the form',async()=>{
  const original=Date.now;
  let now=original();
  try {
    Date.now=()=>now;
    for (const resume of ['pageshow','focus','action']) {
      await mount(async({ui,store,events,node,cancelled,requests})=>{
        rememberWechat(store,attempt,{});
        await ui.enter('complete');
        now+=2999;
        assert.equal(ui.canUseEmail(),true);
        now++;
        if (resume==='action') assert.equal(ui.canUseEmail(),false);
        else events[resume]({persisted:true});
        assert.equal(ui.binding(),'');
        assert.equal(cancelled(),1);
        assert.equal(node('wechatFeedback').textContent,t('errors.wechatExpired'));
        assert.equal(node('wechatFeedback').focused,true);
        assert.equal(node('wechatPending').classList.hidden,true);
        assert.equal(ui.canUseEmail(),true);
        assert.deepEqual(requests.map(r=>r[0]),['complete','cancel','options']);
      },{result:{bindingRequired:true,session:null,bindingExpiresInMs:3000}});
    }
  } finally { Date.now=original; }
});

test('a pending form accepts only the bounded lifetime returned by the server',async()=>{
  for (const bindingExpiresInMs of [undefined,null,0,-1,600001,'600000',4.5]) {
    await mount(async({ui,store,binding,node})=>{
      rememberWechat(store,attempt,{});
      await ui.enter('complete');
      assert.equal(binding(),0);
      assert.equal(node('wechatFeedback').textContent,t('errors.wechatExpired'));
      assert.equal(node('emailFields').disabled,false);
    },{result:{bindingRequired:true,session:null,bindingExpiresInMs}});
  }
});

test('an in-flight binding locks inputs and respects the server result at the deadline',async()=>{
  const original=Date.now;
  let now=original();
  try {
    Date.now=()=>now;
    for(const success of [true,false]) {
      await mount(async({ui,store,events,node,cancelled,requests})=>{
        rememberWechat(store,attempt,{});
        await ui.enter('complete');
        ui.setEmailBusy(true,true);
        now+=1001;
        events.focus();
        assert.equal(ui.canUseEmail(),false);
        assert.equal(node('emailFields').disabled,true);
        assert.equal(node('wechatCancel').disabled,true);
        assert.equal(cancelled(),0);
        assert.equal(ui.binding(),attempt);
        ui.setEmailBusy(false);
        if (success) ui.completeBinding();
        await Promise.resolve();
        assert.equal(node('emailFields').disabled,false);
        assert.equal(cancelled(),success?0:1);
        assert.equal(ui.binding(),'');
        assert.equal(requests.filter(r=>r[0]==='cancel').length,success?0:1);
      },{result:{bindingRequired:true,session:null,bindingExpiresInMs:1000}});
    }
  } finally { Date.now=original; }
});

test('first registration sends the pending attempt only to the same-origin endpoint and never retries silently',async()=>{
  const fields={agreementAccepted:true,agreementVersions:['terms:2027-01-02','privacy:2027-01-02','ai:2027-01-02'],invitationCode:'ABCDABCDABCD'};
  for(const result of ['created','bad-invite','no-body','interrupted','server-error','malformed','partial']) {
    await mount(async({ui,store,requests})=>{
      await assert.rejects(ui.register(fields),e=>e.messageKey==='errors.wechatExpired');
      rememberWechat(store,attempt,{});
      await ui.enter('complete');
      ui.setEmailBusy(true,true);
      if (result==='created') assert.deepEqual(await ui.register(fields),validSession);
      else await assert.rejects(ui.register(fields),e=>e.messageKey===(result==='bad-invite'?'errors.invalidInvitation':'errors.wechatUncertain'));
      assert.deepEqual(requests,[['complete',{attempt}],['register',{...fields,attempt}]]);
    },{request:async (action,init)=>{
      if (action==='complete') return {ok:true,json:async()=>({bindingRequired:true,session:null,bindingExpiresInMs:10000})};
      if (action!=='register') return {ok:true};
      assert.equal(init.method,'POST');
      assert.equal(init.credentials,'same-origin');
      assert.equal(init.redirect,'error');
      assert.equal(init.cache,'no-store');
      if (result==='interrupted') throw new Error('network');
      if (result==='server-error') return {status:502,ok:false,json:async()=>({messageKey:'errors.serviceUnavailable'})};
      if (result==='bad-invite') return {status:400,ok:false,json:async()=>({messageKey:'errors.invalidInvitation'})};
      if (result==='no-body') return {ok:true,json:async()=>{throw new Error('empty');}};
      if (result==='partial') return {ok:true,json:async()=>({...validSession,creditsTotal:undefined})};
      return {ok:true,json:async()=>result==='created'?validSession:{}};
    }});
  }
});

test('leaving the pending form aborts an outgoing registration and cancels its authorization',async()=>{
  await mount(async({ui,store,requests})=>{
    rememberWechat(store,attempt,{});
    await ui.enter('complete');
    ui.setEmailBusy(true,true);
    const registration=ui.register({agreementAccepted:true});
    ui.leave();
    await assert.rejects(registration,e=>e.messageKey==='errors.wechatUncertain');
    assert.deepEqual(requests.map(r=>r[0]),['complete','register','cancel']);
    assert.equal(ui.binding(),'');
  },{request:async(action,init)=>{
    if (action==='complete') return {ok:true,json:async()=>({bindingRequired:true,session:null,bindingExpiresInMs:10000})};
    if (action==='register') return new Promise((resolve,reject)=>init.signal.addEventListener('abort',()=>reject(new Error('aborted'))));
    return {ok:true};
  }});
});

test('binding only includes confirmed credentials, never forwards an invitation and never retries a lost response',async()=>{
  for(const outcome of ['ok','network','missing','wrong-password']) {
    await mount(async({ui,store,requests})=>{
      const fields={email:'qa@example.test',password:'test-only'};
      const proof={sliderChallengeId:'challenge',sliderX:89};
      const slider={run:async(purpose,email,send)=>{
        assert.equal(purpose,'wechat_binding');
        assert.equal(email,fields.email);
        return send(proof,new AbortController().signal);
      }};
      await assert.rejects(ui.bind(fields),e=>e.messageKey==='errors.wechatExpired');
      rememberWechat(store,attempt,{});
      await ui.enter('complete');
      ui.setEmailBusy(true,true);
      const result=ui.bind({...fields,invitationCode:'ABCDABCDABCD',agreementAccepted:true,verificationCode:'123456',attempt:'wrong'},slider);
      if (outcome==='ok') assert.deepEqual(await result,validSession);
      else await assert.rejects(result,e=>e.messageKey===(outcome==='wrong-password'?'errors.invalidCredentials':'errors.wechatUncertain'));
      assert.deepEqual(requests,[['complete',{attempt}],['bind',{...fields,...proof,confirmed:true,attempt}]]);
    },{request:async(action)=>{
      if(action==='complete') return {ok:true,json:async()=>({bindingRequired:true,session:null,bindingExpiresInMs:540000})};
      if(outcome==='network') throw new Error();
      if(outcome==='wrong-password') return {ok:false,status:400,json:async()=>({messageKey:'errors.invalidCredentials'})};
      return {ok:true,json:async()=>outcome==='ok'?validSession:{token:'only'}};
    }});
  }
});

test('failure, cancellation, expiry and inactive accounts leave email available in both languages',async()=>{
  for(const locale of ['zh-CN','en']) {
    await setLocale(locale);
    for(const [result,key] of [['failed','errors.wechatUnavailable'],['expired','errors.wechatExpired'],
        ['cancelled','auth.wechatCancelled'],['complete','errors.wechatInactive']]) {
      await mount(async({ui,store,sessions,node})=>{
        rememberWechat(store,attempt,{});
        await ui.enter(result);
        assert.equal(node('wechatFeedback').textContent,t(key));
        assert.equal(node('wechatFeedback').classList.notice,result==='cancelled');
        assert.equal(node('emailFields').disabled,false);
        assert.equal(sessions.length,0);
      },{request:async action=>({ok:action!=='complete',json:async()=>({messageKey:'errors.wechatInactive',message:'unsafe'})})});
    }
  }
});

test('leaving while the callback is in flight cannot activate a late account',async()=>{
  let finish;
  await mount(async({ui,store,sessions,requests})=>{
    rememberWechat(store,attempt,{});
    const completion=ui.enter('complete');
    await ui.enter('complete');
    assert.equal(requests.length,1);
    ui.leave();
    assert.deepEqual(requests[1],['cancel',{attempt}]);
    finish({ok:true,json:async()=>({bindingRequired:false,bindingExpiresInMs:0,session:validSession})});
    await completion;
    assert.equal(sessions.length,0);
  },{request:action=>action==='complete' ? new Promise(resolve=>finish=resolve) : Promise.resolve({ok:true})});
});

test('cancelled binding puzzle does not submit credentials and a rejected puzzle keeps the original deadline',async()=>{
  const realNow=Date.now;
  let now=realNow();
  const fields={email:'account@example.test',password:'fixture-only'};
  const challenge={sliderChallengeId:'test',sliderX:5};
  try {
    Date.now=()=>now;
    await mount(async({ui,store,requests,cancelled,node,events})=>{
      rememberWechat(store,attempt,{});
      await ui.enter('complete');
      ui.setEmailBusy(true);
      assert.equal(await ui.bind(fields,{run:async()=>null}),null);
      ui.setEmailBusy(false);
      assert.equal(ui.canUseEmail(),true);
      assert.deepEqual(requests.map(r=>r[0]),['complete']);
      ui.setEmailBusy(true);
      const slider={run:async(purpose,email,send)=>{
        const response=await send(challenge,new AbortController().signal);
        assert.equal(response.status,400);
        assert.equal((await response.clone().json()).messageKey,'errors.sliderInvalid');
        assert.equal(node('emailFields').disabled,false);
        now+=3001;
        events.focus();
        assert.equal(cancelled(),1);
        return null;
      }};
      assert.equal(await ui.bind(fields,slider),null);
      assert.equal(ui.binding(),'');
      assert.equal(node('wechatFeedback').textContent,t('errors.wechatExpired'));
      assert.deepEqual(requests.map(r=>r[0]),['complete','bind','cancel','options']);
    },{request:async action=>{
      if(action==='complete') return Response.json({bindingRequired:true,session:null,bindingExpiresInMs:3000});
      if(action==='bind') return Response.json({messageKey:'errors.sliderInvalid'},{status:400});
      return Response.json(both);
    }});
  } finally {Date.now=realNow;}
});
