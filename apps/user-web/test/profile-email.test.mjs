import test from 'node:test';
import assert from 'node:assert/strict';
import {mountProfileEmail} from '../src/profile-email.js';
import {setLocale,t} from '../src/i18n.js';

const recipient='writer@example.test';
const session={userId:'user',token:'new',email:recipient,expiresAt:'2036-01-01T00:00:00Z'};
const proof={sliderChallengeId:'puzzle',sliderX:111};

async function mount(check) {
  const saved={document:globalThis.document,window:globalThis.window};
  const controller=new AbortController();
  const state={userId:'user',loggedIn:true,authToken:'first'};
  const elements={}, calls=[], sent=[], linked=[];
  let focus, expired=0, cancelled=0;
  function node(id) {
    const classes=new Set(), listeners={};
    return elements[id] ??= {
      id,value:'',classList:{contains:key=>classes.has(key),add:key=>classes.add(key),
        remove:key=>classes.delete(key),toggle:(key,on)=>on?classes.add(key):classes.delete(key)},
      focus(){focus=id;}, scrollIntoView(){}, setAttribute(key,value){this[key]=value;},
      reset(){for(const element of Object.values(elements)) element.value='';},
      addEventListener(key,fn){listeners[key]=fn;},
      fire(key='click',target=this){return listeners[key]({preventDefault(){},target});}
    };
  }
  const field=name=>node('emailLink'+name);
  const slider={cancel(){cancelled++;},async run(purpose,email,send){
    sent.push([purpose,email]);
    return send(proof,controller.signal);
  }};
  globalThis.document={getElementById:node};
  const network={respond:assert.fail};
  globalThis.window={fetch:async(path,init)=>{
    calls.push([path,JSON.parse(init.body),init.headers.Authorization]);
    assert.equal(init.redirect,'error');assert.equal(init.cache,'no-store');assert.equal(init.method,'POST');
    return network.respond();
  }};
  const ui=mountProfileEmail({signal:controller.signal,state,slider,onLinked:r=>linked.push(r),onUnauthorized:()=>expired++});
  function fill() {
    field('Address').value=' WRITER@example.test ';
    field('Code').value='123456';
    field('Password').value=field('Confirm').value='test-pass';
  }
  try {
    ui.show(null);
    await check({node,field,ui,calls,sent,linked,state,slider,network,fill,focus:()=>focus,expired:()=>expired,
      cancelled:()=>cancelled,submit:()=>field('Form').fire('submit')});
  } finally { controller.abort(); Object.assign(globalThis,saved); }
}

test('optional email setup stays inside Edit profile, requires a dedicated puzzle and clears the proof on edits',async()=>{
  for (const locale of ['zh-CN','en']) {
    await setLocale(locale);
    await mount(async({node,field,ui,calls,sent,network,focus})=>{
      assert.equal(node('profileEmail').textContent,t('profile.emailUnlinked'));
      assert.ok(node('profilePasswordForm').classList.contains('hidden'));
      await field('Send').fire();
      assert.deepEqual(sent,[]);
      await field('Open').fire();
      assert.equal(focus(),'emailLinkAddress');
      await field('Send').fire();
      assert.equal(field('Message').textContent,t('errors.emailInvalid'));
      assert.deepEqual(calls,[]);
      field('Address').value=' WRITER@example.test ';
      network.respond=()=>({status:204});
      await field('Send').fire();await field('Send').fire();
      assert.deepEqual(sent,[['email_link',recipient]]);
      assert.deepEqual(calls,[['/api/user/auth/profile/email/verification-codes',{email:recipient,...proof},'Bearer first']]);
      assert.ok(field('Send').disabled);
      assert.equal(focus(),'emailLinkCode');
      field('Code').value='123456';field('Address').value='other@example.test';
      await field('Form').fire('input',field('Address'));
      assert.equal(field('Code').value,'');assert.equal(field('Send').disabled,false);
      await field('Cancel').fire();
      assert.equal(focus(),'emailLinkOpen');assert.equal(field('Address').value,'');
      assert.equal(field('Open')['aria-expanded'],'false');
      ui.show(recipient);ui.open();await field('Send').fire();
      assert.equal(calls.length,1);assert.ok(field('Panel').classList.contains('hidden'));
      assert.equal(node('profilePasswordForm').classList.contains('hidden'),false);
      assert.equal(node('profileEmail').textContent,recipient);
    });
  }
});

test('link requires a matching password, never sends confirmation and rotates the session exactly once',async()=>{
  await mount(async({ui,submit,fill,field,focus,network,calls,node,linked})=>{
    ui.open();
    for (const [key,value] of [['Code','12345'],['Password','short'],['Password','长'.repeat(25)],['Confirm','different']]){
      fill();field(key).value=value;await submit();
      assert.equal(focus(),'emailLink'+key);assert.equal(calls.length,0);
    }
    let finish;
    network.respond=()=>new Promise(resolve=>finish=resolve);
    fill();
    const pending=submit();
    await submit();
    assert.ok(ui.saving());assert.ok(node('profileClose').disabled);
    assert.deepEqual(calls,[['/api/user/auth/profile/email',{email:recipient,verificationCode:'123456',password:'test-pass'},'Bearer first']]);
    finish({status:200,ok:true,json:async()=>session});await pending;
    assert.deepEqual(linked,[session]);assert.equal(ui.saving(),false);
    assert.equal(node('profileClose').disabled,false);
    assert.equal(field('Password').value,'');assert.equal(field('Code').value,'');
    assert.equal(node('profilePasswordForm').classList.contains('hidden'),false);
  });
});

test('closing, switching accounts, interrupted and inconsistent replies cannot publish stale credentials',async()=>{
  for(const option of ['reset','switch','interrupted','expired','missing','other','old','occupied','invalid']) {
    await mount(async({ui,field,network,state,submit,fill,expired,linked,focus})=>{
      ui.open();fill();
      network.respond=async()=>{
        if(option==='reset') ui.reset();
        if(option==='switch') state.authToken='second';
        if(option==='interrupted') throw new Error('upstream details');
        if(option==='expired') return {status:401};
        if(option==='occupied'||option==='invalid') return {ok:false,status:400,json:async()=>({
          messageKey:option==='occupied'?'errors.emailExists':'errors.verificationExpired'})};
        return {ok:true,status:200,json:async()=>option==='missing'?{}:
          option==='other'?{...session,userId:'other'}:option==='old'?{...session,token:'first'}:session};
      };
      await submit();assert.deepEqual(linked,[]);assert.equal(expired(),option==='expired'?1:0);
      if(option==='occupied') assert.equal(focus(),'emailLinkAddress');
      if(option==='invalid') assert.equal(focus(),'emailLinkCode');
      if(['missing','other','old','interrupted'].includes(option))
        assert.equal(field('Message').textContent,t('errors.emailLinkUncertain'));
    });
  }
});

test('a cancelled slider releases inputs, and closing while it is open cancels pending delivery',async()=>{
  await mount(async({ui,field,slider,calls,fill,cancelled,focus})=>{
    ui.open();fill();
    slider.run=async()=>null;
    await field('Send').fire();
    assert.equal(focus(),'emailLinkSend');assert.equal(field('Address').disabled,false);
    let finish;
    slider.run=()=>new Promise(resolve=>finish=resolve);
    const pending=field('Send').fire();
    ui.reset();finish({status:204});await pending;
    assert.equal(cancelled(),1);assert.deepEqual(calls,[]);
    assert.equal(field('Message').textContent,'');assert.equal(field('Password').value,'');
  });
});
