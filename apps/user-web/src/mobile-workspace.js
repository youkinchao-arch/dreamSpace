export const phoneLayout = '(max-width: 767px), (pointer: coarse) and (max-width: 1060px) and (max-height: 520px)';

// Keep the live editor mounted. Folding it must not cancel an upload, replace a
// draft, switch conversations, or affect the editor when it moves to a detail.
export function mountMobileWorkspace(signal, view = window) {
  const { document, visualViewport: viewport } = view;
  const phone = view.matchMedia(phoneLayout);
  const app = document.querySelector('.app');
  const studio = document.querySelector('.generation-main');
  const editor = document.getElementById('generateComposer');
  const prompt = document.getElementById('generatePrompt');
  const opener = document.getElementById('composerOpen');
  const collapse = document.getElementById('composerCollapse');
  const conversation = document.getElementById('conversationTrigger');
  const search = document.getElementById('generationSearchInput');
  let revision = 0;

  function fitKeyboard() {
    if (!phone.matches || !viewport || viewport.scale !== 1 || !studio.classList.contains('is-composing')) {
      studio.style.removeProperty('--keyboard-inset');
      studio.style.removeProperty('--visual-top');
      return;
    }
    // iOS can pan the visual viewport while leaving the layout viewport intact.
    const inset = Math.max(0, view.innerHeight - viewport.height - viewport.offsetTop);
    studio.style.setProperty('--keyboard-inset', inset + 'px');
    studio.style.setProperty('--visual-top', Math.max(0, viewport.offsetTop) + 'px');
  }

  function setOpen(value) {
    revision++;
    studio.classList.toggle('is-composing', value);
    opener.setAttribute('aria-expanded', String(value));
    fitKeyboard();
  }

  function open(focus = true) {
    if (phone.matches) {
      setOpen(true);
      editor.scrollTop = 0;
    }
    if (focus) prompt.focus({ preventScroll: phone.matches });
  }

  function close(restoreFocus = false) {
    setOpen(false);
    if (restoreFocus && phone.matches) opener.focus({ preventScroll: true });
  }

  function syncLayout() {
    const editing = studio.contains(editor) && editor.contains(document.activeElement);
    app.classList.toggle('phone-workspace', phone.matches);
    if (phone.matches && document.activeElement === search) conversation.focus({ preventScroll: true });
    if (!phone.matches && (search.value || document.activeElement === search)) {
      document.getElementById('generationSearchControl').classList.add('expanded');
    }
    if (!phone.matches && document.activeElement === conversation) {
      (search.value ? search : document.getElementById('generationSearch')).focus({ preventScroll: true });
    }
    if (phone.matches && editing) setOpen(true);
    else fitKeyboard();
  }

  // Keep touch targets in place until WebKit delivers the click. Leaving the
  // search group otherwise hides the history and restores the other tools.
  for (const id of ['searchClear', 'searchHistoryPanel']) {
    document.getElementById(id).addEventListener('mousedown', event => {
      if (phone.matches) event.preventDefault();
    }, { signal });
  }

  opener.addEventListener('click', () => open(), { signal });
  // Keep the button under the finger while the keyboard is still visible.
  collapse.addEventListener('mousedown', event => event.preventDefault(), { signal });
  collapse.addEventListener('click', () => close(true), { signal });
  editor.addEventListener('keydown', event => {
    if (event.key !== 'Escape' || event.defaultPrevented || event.isComposing ||
        !phone.matches || !studio.contains(editor)) return;
    event.preventDefault();
    close(true);
  }, { signal });
  phone.addEventListener('change', syncLayout, { signal });
  viewport?.addEventListener('resize', fitKeyboard, { signal });
  viewport?.addEventListener('scroll', fitKeyboard, { signal });
  syncLayout();

  return {
    get compact() { return phone.matches; },
    onLayoutChange(listener) { phone.addEventListener('change', listener, { signal }); },
    open, close,
    // A late acknowledgement must not dismiss an editor reopened in the meantime.
    onAccepted() {
      const submitted = revision;
      return () => {
        if (phone.matches && submitted === revision && studio.classList.contains('is-composing')) {
          close(editor.contains(document.activeElement));
        }
      };
    }
  };
}
