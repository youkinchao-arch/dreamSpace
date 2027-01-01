import type { AdminModelRow, ModelConfigurationRequest, ModelNodeRequest, ModelProtocol } from '../../../packages/api-contract/src/index';

export interface ModelGroup {
  model: AdminModelRow;
  primary?: AdminModelRow;
  backup?: AdminModelRow;
}
export interface NodeForm {
  nodeName: string;
  protocol: ModelProtocol;
  baseUrl: string;
  apiKey: string;
  timeoutSeconds: number | string;
  maxRetries: number | string;
}
export interface ModelForm {
  code: string;
  displayName: string;
  providerCode: string;
  providerModelId: string;
  referenceImage: boolean;
  enabled: boolean;
  primary: NodeForm;
  backup: NodeForm;
}
export const PROVIDERS = [{ code: 'openai', name: 'OpenAI' }, { code: 'xai', name: 'xAI / Grok' }];
export function groupModels(rows: AdminModelRow[]): ModelGroup[] {
  const groups = new Map<string, ModelGroup>();
  for (const row of rows) {
    let group = groups.get(row.model_id);
    if (!group) { group = { model: row }; groups.set(row.model_id, group); }
    if (row.role === 'primary') group.primary = row;
    if (row.role === 'backup') group.backup = row;
  }
  return [...groups.values()];
}
function nodeForm(name: string, row?: AdminModelRow): NodeForm {
  return { nodeName: row?.node_name || name, protocol: row?.protocol || 'openai_images', baseUrl: row?.base_url || '',
    apiKey: '', timeoutSeconds: (row?.timeout_ms ?? 30000) / 1000, maxRetries: row?.max_retries ?? 1 };
}
export function supportsReferenceImage(model?: AdminModelRow): boolean {
  try { return JSON.parse(model?.capabilities || '{}')?.referenceImage === true; }
  catch { return false; } // Older records may lack a capability declaration.
}
export function formFor(group?: ModelGroup): ModelForm {
  const m = group?.model;
  const referenceImage = supportsReferenceImage(m);
  return { code: m?.model_code || '', displayName: m?.display_name || '', providerCode: m?.provider_code || 'openai',
    providerModelId: m?.provider_model_id || '', referenceImage, enabled: m ? m.model_status === 'active' : true,
    primary: nodeForm('主节点', group?.primary), backup: nodeForm('备用节点', group?.backup) };
}
export function clearKeys(form: ModelForm): void { form.primary.apiKey = ''; form.backup.apiKey = ''; }
function normalizeUrl(value: string): string { return value.trim().replace(/\/+$/, ''); }
export const imageAddressHelp = '填写基础地址，无需填写 /v1，系统会自动补齐。';
export function imageBase(value: string): string {
  const base = normalizeUrl(value);
  if (!base) return '';
  try {
    const url = new URL(base);
    if (!/^https?:\/\/[^/\\?#@\s]+(?:\/|$)/i.test(base) || url.username || url.password || url.port==='0'
        || /[?#\\\s]/.test(base) || /\/{2}|\/\.{1,2}(?:\/|$)/.test(base.slice(base.indexOf('://')+3))
        || /\/(?:images\/(?:generations|edits)|[^/]*:generateContent|v1\/v1)(?:\/.*)?$/i.test(decodeURIComponent(url.pathname))) return '';
    const path = url.pathname === '/' ? '' : url.pathname;
    return url.origin + path + (/\/v\d+(?:\.\d+)?(?:(?:alpha|beta)\d*)?$/i.test(path) ? '' : '/v1');
  } catch { return ''; }
}
export function keyRequired(form: ModelForm, role: 'primary' | 'backup', existing?: ModelGroup): boolean {
  const previous = existing?.[role];
  return !previous?.credential_configured || existing?.model.provider_code !== form.providerCode
    || previous.protocol !== form[role].protocol || imageBase(previous.base_url || '') !== imageBase(form[role].baseUrl);
}
export function requestFor(form: ModelForm, existing?: ModelGroup): ModelConfigurationRequest {
  const name = PROVIDERS.find(p => p.code === form.providerCode)?.name
    || (existing?.model.provider_code === form.providerCode ? existing.model.provider_name : undefined);
  if (!name) throw new Error('其他厂商的命名配置尚未接入，不能自动创建未知厂商。');
  if (!/^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$/.test(form.code.trim())) throw new Error('内部模型编码须为 1～64 位字母、数字、下划线或连字符。');
  if (!form.displayName.trim() || !form.providerModelId.trim()) throw new Error('请填写模型显示名称和厂商模型名称。');
  if (form.primary.protocol === 'custom' || form.backup.protocol === 'custom') {
    throw new Error('自定义图片协议尚未接入，请使用 OpenAI Images API 或 xAI Imagine API。');
  }
  const node = (role: 'primary' | 'backup'): ModelNodeRequest => {
    const n = form[role];
    const seconds = Number(n.timeoutSeconds), retries = Number(n.maxRetries);
    const milliseconds = seconds * 1000;
    if (n.timeoutSeconds === '' || !Number.isInteger(milliseconds) || milliseconds < 1000 || milliseconds > 300000)
      throw new Error('超时时间须为 1～300 秒，最多三位小数。');
    if (n.maxRetries === '' || !Number.isInteger(retries) || retries < 0 || retries > 5) throw new Error('最大重试次数须为 0～5 的整数。');
    if (!n.nodeName.trim()) throw new Error('请填写节点名称。');
    const baseUrl = normalizeUrl(n.baseUrl);
    let url: URL;
    try { url = new URL(baseUrl); } catch { throw new Error('请填写有效的 API Base URL。'); }
    if (!['https:', 'http:'].includes(url.protocol) || url.username || url.password || url.search || url.hash)
      throw new Error('API 地址须为 HTTP 或 HTTPS 基础地址，不能包含凭据、查询参数或片段。');
    if (!imageBase(baseUrl)) throw new Error('请填写图片 API 基础地址，勿包含完整接口路径或重复版本号。');
    if (keyRequired(form, role, existing) && !n.apiKey.trim()) throw new Error(`${role === 'primary' ? '主' : '备用'}节点需要填写 API Key。`);
    return { nodeName: n.nodeName.trim(), protocol: n.protocol, baseUrl,
      ...(n.apiKey.trim() ? { apiKey: n.apiKey.trim() } : {}), timeoutMs: milliseconds, maxRetries: retries };
  };
  const primary=node('primary'), backup=node('backup');
  if (imageBase(primary.baseUrl)===imageBase(backup.baseUrl)) throw new Error('主备地址不能相同。');
  return { code: form.code.trim(), provider: { code: form.providerCode, name, protocol: form.primary.protocol }, displayName: form.displayName.trim(),
    providerModelId: form.providerModelId.trim(), referenceImage: form.referenceImage, enabled: form.enabled,
    primary, backup };
}
export function configurationChanges(next: ModelConfigurationRequest, group?: ModelGroup): string[] {
  if (!group) return ['创建「'+next.displayName+'」', '配置主、备节点及凭据', next.referenceImage?'开放文生图与参考图':'开放文生图'];
  const before=formFor(group), changes:string[]=[];
  for(const [label,old,value] of [
    ['显示名称',before.displayName,next.displayName], ['模型编码',before.code,next.code],
    ['厂商',before.providerCode,next.provider.code], ['厂商型号',before.providerModelId,next.providerModelId],
    ['参考图能力',before.referenceImage?'可用':'关闭',next.referenceImage?'可用':'关闭'],
  ]) if(old!==value) changes.push(label+'：'+old+' → '+value);
  for (const role of ['primary','backup'] as const) {
    const label=role==='primary'?'主节点':'备用节点', old=before[role], node=next[role];
    if(node.nodeName!==old.nodeName) changes.push(label+'名称：'+old.nodeName+' → '+node.nodeName);
    if(node.protocol!==old.protocol) changes.push(label+'协议：'+old.protocol+' → '+node.protocol);
    if(node.baseUrl!==normalizeUrl(old.baseUrl)) changes.push(label+'地址已调整');
    if(node.apiKey) changes.push(label+'密钥已填写（确认时写入）');
    if(node.timeoutMs!==Number(old.timeoutSeconds)*1000) changes.push(label+'超时：'+old.timeoutSeconds+' 秒 → '+Number(node.timeoutMs)/1000+' 秒');
    if(node.maxRetries!==Number(old.maxRetries)) changes.push(label+'重试：'+old.maxRetries+' → '+node.maxRetries);
  }
  return changes;
}
export function nodeStatus(node?: AdminModelRow): { text: string; class: string } {
  if (!node?.endpoint_id || !node.credential_configured) return { text: '未配置', class: 'wait' };
  if (!node.enabled) return { text: '已配置 · 停用', class: 'wait' };
  if (node.health_status === 'healthy') return { text: '已配置 · 正常', class: 'ok' };
  if (node.health_status === 'unhealthy') return { text: '已配置 · 异常', class: 'fail' };
  return { text: '已配置 · 未检测', class: 'info' };
}
