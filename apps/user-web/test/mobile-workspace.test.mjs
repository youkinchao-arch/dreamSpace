import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mountMobileWorkspace } from '../src/mobile-workspace.js';

function fixture(compact = true) {
  const controller = new AbortController();
  const phone = Object.assign(new EventTarget(), { matches: compact });
  const viewport = Object.assign(new EventTarget(), { scale: 1, height: 844, offsetTop: 0 });
  const nodes = new Map();
  const document = { activeElement: null, getElementById: element, querySelector: element };
  function element(id) {
    if (nodes.has(id)) return nodes.get(id);
    const classes = new Set(), attributes = new Map(), properties = new Map();
    const node = Object.assign(new EventTarget(), {
      value: '', parent: null,
      focus() { document.activeElement = node; },
      contains(target) { return target === node || target?.parent === node; },
      classList: {
        contains: name => classes.has(name), add: name => classes.add(name),
        toggle: (name, active) => active ? classes.add(name) : classes.delete(name)
      },
      style: { setProperty: (key, value) => properties.set(key, value),
        removeProperty: key => properties.delete(key), getPropertyValue: key => properties.get(key) },
      setAttribute: (key, value) => attributes.set(key, value),
      getAttribute: key => attributes.get(key)
    });
    nodes.set(id, node);
    return node;
  }
  const studio = element('.generation-main'), prompt = element('generatePrompt');
  const editor = element('generateComposer'), opener = element('composerOpen');
  prompt.parent = editor;
  editor.parent = studio;
  const workspace = mountMobileWorkspace(controller.signal, {
    document, innerHeight: 844, visualViewport: viewport, matchMedia: () => phone
  });
  const expanded = () => studio.classList.contains('is-composing');
  const click = id => element(id).dispatchEvent(new Event('click'));
  const escape = composing => editor.dispatchEvent(Object.assign(new Event('keydown', { cancelable: true }),
    { key: 'Escape', isComposing: composing }));
  return { workspace, studio, editor, opener, prompt, phone, viewport, document, element, expanded, click, escape, controller };
}

test('the pencil opens the same draft, Escape respects IME and returns focus, and disposal removes listeners', () => {
  const f = fixture();
  assert.equal(f.expanded(), false);
  f.click('composerOpen');
  assert.equal(f.opener.getAttribute('aria-expanded'), 'true');
  assert.equal(f.document.activeElement, f.prompt);
  f.prompt.value = '日出后，远山有薄雾。';
  f.escape(true);
  assert.equal(f.expanded(), true);
  f.escape(false);
  assert.equal(f.document.activeElement, f.opener);
  assert.equal(f.opener.getAttribute('aria-expanded'), 'false');
  f.click('composerOpen');
  assert.equal(f.prompt.value, '日出后，远山有薄雾。');
  f.click('composerCollapse');
  f.controller.abort();
  f.click('composerOpen');
  assert.equal(f.expanded(), false);
});

test('an acknowledgement for a previous edit cannot close a reopened editor or steal focus from search', () => {
  const f = fixture();
  f.workspace.open();
  const stale = f.workspace.onAccepted();
  f.workspace.close();
  f.workspace.open();
  stale();
  assert.equal(f.expanded(), true);
  const current = f.workspace.onAccepted();
  const search = f.element('generationSearchInput');
  search.focus();
  current();
  assert.equal(f.expanded(), false);
  assert.equal(f.document.activeElement, search);
});

test('panned keyboards constrain both edges, zoom and folding release the constraints', () => {
  const f = fixture();
  f.workspace.open();
  Object.assign(f.viewport, { height: 204, offsetTop: 130 });
  f.viewport.dispatchEvent(new Event('scroll'));
  const style = f.studio.style;
  assert.equal(style.getPropertyValue('--keyboard-inset'), '510px');
  assert.equal(style.getPropertyValue('--visual-top'), '130px');
  f.viewport.scale = 2;
  f.viewport.dispatchEvent(new Event('resize'));
  assert.equal(style.getPropertyValue('--keyboard-inset'), undefined);
  f.viewport.scale = 1;
  f.viewport.dispatchEvent(new Event('resize'));
  f.workspace.close();
  assert.equal(style.getPropertyValue('--visual-top'), undefined);
  assert.equal(style.getPropertyValue('--keyboard-inset'), undefined);
});

test('resizing keeps focused drafts and searches accessible without folding the detail or desktop editor', () => {
  const f = fixture(false);
  f.workspace.open();
  assert.equal(f.workspace.compact, false);
  assert.equal(f.document.activeElement, f.prompt);
  f.phone.matches = true;
  f.phone.dispatchEvent(new Event('change'));
  assert.equal(f.expanded(), true);
  f.editor.parent = null;
  f.escape(false);
  assert.equal(f.expanded(), true);
  f.element('generationSearchInput').value = 'clouds';
  f.phone.matches = false;
  f.phone.dispatchEvent(new Event('change'));
  assert.ok(f.element('generationSearchControl').classList.contains('expanded'));
  assert.equal(f.element('generationSearchInput').value, 'clouds');
  assert.equal(f.element('.app').classList.contains('phone-workspace'), false);
});

test('pressing clear or a history item on a phone preserves focus until the click is delivered', () => {
  for (const mobile of [true, false]) {
    const f = fixture(mobile);
    for (const id of ['searchClear', 'searchHistoryPanel']) {
      const down = new Event('mousedown', { cancelable: true });
      f.element(id).dispatchEvent(down);
      assert.equal(down.defaultPrevented, mobile);
    }
  }
});

test('the phone trigger receives focus from a hidden desktop search without discarding its value', () => {
  const f = fixture(false);
  const search = f.element('generationSearchInput');
  search.value = 'Aurora';
  search.focus();
  const modes = [];
  f.workspace.onLayoutChange(() => modes.push(f.workspace.compact));
  for (const matches of [true, false]) {
    f.phone.matches = matches;
    f.phone.dispatchEvent(new Event('change'));
    assert.equal(f.document.activeElement, matches ? f.element('conversationTrigger') : search);
    assert.equal(search.value, 'Aurora');
  }
  f.controller.abort();
  f.phone.dispatchEvent(new Event('change'));
  assert.deepEqual(modes, [true, false]);
});

test('a press on Collapse keeps keyboard focus until click and reopening resets editor scroll', () => {
  const f = fixture();
  f.workspace.open();
  f.editor.scrollTop = 102;
  const down = new Event('mousedown', { cancelable: true });
  f.element('composerCollapse').dispatchEvent(down);
  assert.equal(down.defaultPrevented, true);
  assert.equal(f.document.activeElement, f.prompt);
  f.click('composerCollapse');
  assert.equal(f.document.activeElement, f.opener);
  f.click('composerOpen');
  assert.equal(f.editor.scrollTop, 0);
});
