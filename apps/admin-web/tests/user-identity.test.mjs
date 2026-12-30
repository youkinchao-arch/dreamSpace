import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import ts from 'typescript';
import { reactive, ref } from 'vue';
import { createAdminApi } from '../.test-dist/admin-api.js';

const source = readFileSync(new URL('../src/App.vue', import.meta.url), 'utf8');
const id = '00000000-0000-0000-0000-0000ab12cd34';

function userEditor(requests) {
  const api = createAdminApi({
    token: () => 'fixture', unauthorized: assert.fail,
    fetch: async (url, options) => {
      requests.push([url, options.method, JSON.parse(options.body)]);
      return Response.json({ id });
    }
  });
  const code = [
    source.slice(source.indexOf('const userEditing = ref'), source.indexOf('const dashboard = ref')),
    source.slice(source.indexOf('function openUser('), source.indexOf('async function removeUser(')),
    source.slice(source.indexOf('function displayAdminUser('), source.indexOf('function reviewStatusClass(')),
    '({ displayAdminUser, userForm, openUser, saveUser })'
  ].join('\n');
  return runInNewContext(ts.transpile(code, {target:ts.ScriptTarget.ES2022}), {
    ref, reactive, api, showToast() {}, loadUsers:async()=>{}
  });
}

test('account labels prefer a nickname and fall back to an available email or stable short ID',()=>{
  const {displayAdminUser:label}=userEditor([]);
  assert.equal(label(' 笔名 ',null,id),'笔名');
  assert.equal(label('',null,id),'用户ab12cd34');
  assert.equal(label('  ','mail@example.test',id),'mail@example.test');
  assert.equal(label(null,null),'未知用户');
});

test('an unlinked account only submits status, even when form credentials are stale',async()=>{
  const requests=[];
  const {openUser,userForm,saveUser}=userEditor(requests);
  openUser({id,email:null,status:'active'});
  Object.assign(userForm,{status:'disabled',email:'previous@example.test',password:'stale-value'});
  await saveUser();
  const email='linked@example.test';
  openUser({id,email,status:'active'});
  await saveUser();
  userForm.password='updated-test';
  await saveUser();
  assert.deepEqual(requests,[
    ['/api/admin/users/'+id,'PATCH',{status:'disabled'}],
    ['/api/admin/users/'+id,'PATCH',{email,status:'active'}],
    ['/api/admin/users/'+id,'PATCH',{email,password:'updated-test',status:'active'}]
  ]);
});
