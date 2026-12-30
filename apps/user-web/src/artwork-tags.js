import { MAX_GENERATION_TAGS } from './generation-tags.js';

// System filters retain their IDs. AI labels are text searches only.
export function artworkTags(item) {
  const result = [];
  const seen = new Set();
  const add = (name, tag) => {
    if (typeof name !== 'string' || result.length >= MAX_GENERATION_TAGS) return;
    const label = name.trim();
    const key = label.toLowerCase();
    if (!label || seen.has(key)) return;
    seen.add(key);
    result.push({ label, tag });
  };
  for (const tag of Array.isArray(item.tags) ? item.tags : []) {
    if (tag?.id) add(tag.name || tag.slug, tag);
  }
  for (const label of Array.isArray(item.aiTags) ? item.aiTags : []) add(label, null);
  return result;
}

export function renderArtworkTags(section, item, onSelect) {
  const host = section.querySelector('.detail-tags-list');
  host.replaceChildren();
  for (const { label, tag } of artworkTags(item)) {
    const interactive = onSelect && (tag || !item.privateContent);
    const chip = document.createElement(interactive ? 'button' : 'span');
    chip.className = 'detail-tag-chip';
    chip.textContent = '#' + label;
    chip.title = chip.textContent;
    if (interactive) {
      chip.type = 'button';
      chip.addEventListener('click', () => onSelect(tag || { source: 'ai', name: label }));
    }
    host.append(chip);
  }
  section.classList.toggle('hidden', !host.childElementCount);
}
