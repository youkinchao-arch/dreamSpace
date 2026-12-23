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
export function keyRequired(form: ModelForm, role: 'primary' | 'backup', existing?: ModelGroup): boolean {
  const previous = existing?.[role];
  return !previous?.credential_configured || existing?.model.provider_code !== form.providerCode
    || previous.protocol !== form[role].protocol || normalizeUrl(previous.base_url || '') !== normalizeUrl(form[role].baseUrl);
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
    if (!['https:', 'http:'].includes(url.protocol))
      throw new Error('API 地址须为合法的 HTTP 或 HTTPS 地址。');
    if (keyRequired(form, role, existing) && !n.apiKey.trim()) throw new Error(`${role === 'primary' ? '主' : '备用'}节点需要填写 API Key。`);
    return { nodeName: n.nodeName.trim(), protocol: n.protocol, baseUrl,
      ...(n.apiKey.trim() ? { apiKey: n.apiKey.trim() } : {}), timeoutMs: milliseconds, maxRetries: retries };
  };
  return { code: form.code.trim(), provider: { code: form.providerCode, name, protocol: form.primary.protocol }, displayName: form.displayName.trim(),
    providerModelId: form.providerModelId.trim(), referenceImage: form.referenceImage, enabled: form.enabled,
    primary: node('primary'), backup: node('backup') };
}
export function nodeStatus(node?: AdminModelRow): { text: string; class: string } {
  if (!node?.endpoint_id || !node.credential_configured) return { text: '未配置', class: 'wait' };
  if (!node.enabled) return { text: '已配置 · 停用', class: 'wait' };
  if (node.health_status === 'healthy') return { text: '已配置 · 正常', class: 'ok' };
  if (node.health_status === 'unhealthy') return { text: '已配置 · 异常', class: 'fail' };
  return { text: '已配置 · 未检测', class: 'info' };
}
