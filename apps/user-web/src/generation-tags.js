export const MAX_GENERATION_TAGS = 5;

export function tagQueryAt(value, caret = String(value || '').length) {
  const text = String(value || '').slice(0, Math.max(0, Number(caret) || 0));
  const match = /(?:^|\s)#([^\s#]*)$/u.exec(text);
  return match ? match[1] : null;
}

export function addGenerationTag(tags, tag) {
  const current = Array.isArray(tags) ? tags.filter(item => item && typeof item.id === 'string') : [];
  if (!tag || typeof tag.id !== 'string' || !tag.id) return { tags: current, added: false, reason: 'invalid' };
  if (current.some(item => item.id === tag.id)) return { tags: current, added: false, reason: 'duplicate' };
  if (current.length >= MAX_GENERATION_TAGS) return { tags: current, added: false, reason: 'limit' };
  return { tags: [...current, { id: tag.id, name: String(tag.name || '标签'), slug: String(tag.slug || '') }], added: true, reason: '' };
}

export function generationTagIds(tags) {
  const values = Array.isArray(tags) ? tags.map(tag => tag?.id).filter(id => typeof id === 'string' && id) : [];
  return [...new Set(values)].sort();
}
