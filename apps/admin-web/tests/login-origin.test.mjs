import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createAdminApi, AdminApiError } from '../.test-dist/admin-api.js';

test('login safely distinguishes origin rejection, denied permission and non-API errors', async () => {
  for (const [status, content, message] of [
    [403, 'Invalid CORS request\n', /反向代理和 ADMIN_PUBLIC_URL/],
    [403, '{"code":"FORBIDDEN","message":"private-detail"}', /工号没有此操作权限/],
    [403, '<html>private-detail</html>', /站点访问限制/],
    [401, 'private-detail', /工号或密码错误/],
    [502, 'private-detail', /服务请求失败/],
  ]) {
    const api = createAdminApi({
      token: () => '', unauthorized: () => assert.fail('login is not a session expiry'),
      fetch: async () => new Response(content, { status }),
    });
    await assert.rejects(api.login('qa', 'fixture'), error =>
      error instanceof AdminApiError && error.status === status && message.test(error.message)
        && !error.message.includes('private-detail'));
  }
});
