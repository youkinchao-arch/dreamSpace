import { t, apiError, bindText, errorText, UiError } from './i18n.js';
import { prepareReferenceImage, referenceFileError } from './reference-image.js';

export function referenceUploadHint({ loaded, failed, generation, reference, submitting, busy }) {
  if (submitting) return 'generation.submitting';
  if (busy) return 'generation.referenceUploadInProgress';
  if (!loaded) return failed ? 'generation.referenceLoadFailed' : 'generation.referenceLoading';
  if (!generation) return 'generation.noModelRoute';
  return reference ? 'generation.addReference' : 'generation.referenceOff';
}

function uploadError(status, result) {
  if (status === 413) return new UiError('generation.refTransferTooLarge');
  if (status === 408 || status === 504) return new UiError('generation.refUploadTimeout');
  if (status === 403) return new UiError('generation.refUploadDenied');
  if (status === 429) return new UiError('errors.rateLimited');
  if (status >= 500) return new UiError('generation.refSaveFailed');
  const error = apiError(result, 'generation.refUploadFailed', { status });
  if ([400, 415, 422].includes(status) && !error.messageKey.startsWith('errors.reference') && result?.code !== 'REFERENCE_INCOMPATIBLE') {
    return new UiError('errors.referenceUnreadable');
  }
  return error;
}

// A local preview is never a task key. Only the server-issued key can enter a draft.
export function createReferenceUpload({ session, canUpload, selection, limits, describeLimits, unavailableHint, refresh, accept, notify,
  prepare = prepareReferenceImage, observe, preparedSize }) {
  const status = observe || uploadStatus({
    cancel: () => { reset(); refresh(); notify(() => t('generation.referenceUploadCanceled')); },
    retry: () => upload(file),
  });
  let file = null;
  let preview = null;
  let active = null;

  function reset() {
    active?.abort();
    active = null;
    if (preview) URL.revokeObjectURL(preview);
    preview = null;
    file = null;
    status({phase:'idle'});
  }

  async function upload(selected) {
    const token = session();
    if (!selected || !token || active) return;
    if (!canUpload()) return notify(() => t(unavailableHint?.() || 'generation.referenceOff'));
    const uploadModel = selection?.();
    const constraint = limits?.();
    if (constraint && selected.size > constraint.maxBytes) return notify(() => describeLimits(constraint));
    const problem = referenceFileError(selected);
    if (problem) return notify(() => t(problem));
    if (selected !== file) {
      reset();
      file = selected;
    }
    const controller = new AbortController();
    const current = () => active === controller && !controller.signal.aborted && session() === token;
    active = controller;
    let processing = false;
    function showProgress(value) {
      if (!current() || processing) return;
      if (value >= 100) {
        processing = true;
        status({phase:'processing', message: () => t('generation.refProcessing')});
        return;
      }
      status({phase:'uploading',progress:value,message: () => t('generation.refUploadProgress', { p0: value })});
    }
    function fail(error, action = 'retry') {
      if (!current()) return;
      active = null;
      status({phase:'failed', action, message: () => errorText(error, 'generation.refUploadFailed')});
      refresh();
    }
    // Mark this draft as pending before the first await. A cancelled conversion
    // or a late response from a previous account must never alter another draft.
    if (!preview) {
      status({phase:'preparing',message: () => t('generation.refPreparing')});
      refresh();
      try {
        const prepared = await prepare(file, controller.signal);
        if (!current()) return;
        if (constraint && (prepared.size > constraint.maxBytes || !constraint.formats.includes(prepared.type))) {
          return fail(new UiError('errors.modelReferenceLimits'), 'choose');
        }
        if (preparedSize && !preparedSize(prepared.size)) return fail(new UiError('errors.referencesTotal'), 'choose');
        file = prepared;
        preview = URL.createObjectURL(file);
      } catch (error) {
        return fail(error instanceof UiError ? error : new UiError('errors.referenceUnreadable'), 'choose');
      }
    }
    showProgress(0);
    refresh();
    const xhr = new XMLHttpRequest();
    controller.signal.addEventListener('abort', () => xhr.abort(), { once: true });
    xhr.upload.onprogress = event => {
      if (event.lengthComputable && event.total) showProgress(Math.floor(event.loaded / event.total * 100));
    };
    xhr.upload.onload = () => showProgress(100);
    xhr.onerror = xhr.onabort = () => fail(new UiError('generation.refNetworkFailed'));
    xhr.ontimeout = () => fail(new UiError('generation.refUploadTimeout'));
    xhr.onload = () => {
      if (!current()) return;
      let result;
      try { result = JSON.parse(xhr.responseText); } catch { /* a gateway can return an HTML error */ }
      if (xhr.status < 200 || xhr.status >= 300) {
        const action = [400, 413, 415, 422].includes(xhr.status) ? 'choose'
          : [401, 403, 409].includes(xhr.status) ? null : 'retry';
        return fail(uploadError(xhr.status, result), action);
      }
      const key = result?.referenceObjectKey;
      if (typeof key !== 'string' || !/^reference\/[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(key)) {
        return fail(new UiError('generation.refSaveFailed'));
      }
      const url = preview;
      preview = null;
      active = null;
      reset();
      accept(key, url, result);
    };
    try {
      xhr.open('POST', '/api/user/generation/reference-images');
      xhr.setRequestHeader('Authorization', 'Bearer ' + token);
      xhr.timeout = 120000;
      const body = new FormData();
      body.append('file', file, file.name);
      for (const [field, value] of Object.entries(uploadModel || {})) body.append(field, value);
      xhr.send(body);
    } catch {
      fail(new UiError('generation.refNetworkFailed'));
    }
  }

  return { upload, reset, retry: () => upload(file), get preview() { return preview; },
    get busy() { return Boolean(active); }, get pending() { return Boolean(file); } };
}

// Shared compact upload status for a single transfer or an ordered batch.
export function uploadStatus({cancel, retry, choose}) {
  const el = id => document.getElementById('referenceUpload' + id);
  const status = el('Status'), progress = el('Progress');
  el('Cancel').onclick = cancel;
  el('Retry').onclick = retry;
  el('Choose').onclick = choose || (() => document.getElementById('referenceUploadButton').click());
  return value => {
    if (value.phase === 'idle') { status.classList.add('hidden'); return; }
    status.classList.remove('hidden', 'failed');
    if (value.phase === 'failed') status.classList.add('failed');
    el('Retry').classList.add('hidden');
    el('Choose').classList.add('hidden');
    if (value.action) el(value.action === 'retry' ? 'Retry' : 'Choose').classList.remove('hidden');
    progress.classList.add('hidden');
    if (value.progress != null) { progress.value = value.progress; progress.classList.remove('hidden'); }
    bindText(el('Message'), value.message);
  };
}
