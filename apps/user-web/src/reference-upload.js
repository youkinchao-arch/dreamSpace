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
  if ([400, 415, 422].includes(status) && !error.messageKey.startsWith('errors.reference')) {
    return new UiError('errors.referenceUnreadable');
  }
  return error;
}

// A local preview is never a task key. Only the server-issued key can enter a draft.
export function createReferenceUpload({ session, canUpload, unavailableHint, refresh, accept, notify,
  prepare = prepareReferenceImage }) {
  const status = document.getElementById('referenceUploadStatus');
  const message = document.getElementById('referenceUploadMessage');
  const progress = document.getElementById('referenceUploadProgress');
  const cancel = document.getElementById('referenceUploadCancel');
  const retry = document.getElementById('referenceUploadRetry');
  const choose = document.getElementById('referenceUploadChoose');
  let file = null;
  let preview = null;
  let active = null;

  function reset() {
    active?.abort();
    active = null;
    if (preview) URL.revokeObjectURL(preview);
    preview = null;
    file = null;
    status.classList.add('hidden');
  }

  async function upload(selected) {
    const token = session();
    if (!selected || !token || active) return;
    if (!canUpload()) return notify(() => t(unavailableHint?.() || 'generation.referenceOff'));
    const problem = referenceFileError(selected);
    if (problem) return notify(() => t(problem));
    if (selected !== file) {
      reset();
      file = selected;
    }
    const controller = new AbortController();
    const current = () => active === controller && !controller.signal.aborted && session() === token;
    active = controller;
    status.classList.remove('hidden', 'failed');
    retry.classList.add('hidden');
    choose.classList.add('hidden');
    progress.classList.add('hidden');
    let processing = false;
    function showProgress(value) {
      if (!current() || processing) return;
      if (value >= 100) {
        processing = true;
        progress.classList.add('hidden');
        bindText(message, () => t('generation.refProcessing'));
        return;
      }
      progress.classList.remove('hidden');
      progress.value = value;
      bindText(message, () => t('generation.refUploadProgress', { p0: value }));
    }
    function fail(error, action = retry) {
      if (!current()) return;
      active = null;
      status.classList.add('failed');
      progress.classList.add('hidden');
      action?.classList.remove('hidden');
      bindText(message, () => errorText(error, 'generation.refUploadFailed'));
      refresh();
    }
    // Mark this draft as pending before the first await. A cancelled conversion
    // or a late response from a previous account must never alter another draft.
    if (!preview) {
      bindText(message, () => t('generation.refPreparing'));
      refresh();
      try {
        const prepared = await prepare(file, controller.signal);
        if (!current()) return;
        file = prepared;
        preview = URL.createObjectURL(file);
      } catch (error) {
        return fail(error instanceof UiError ? error : new UiError('errors.referenceUnreadable'), choose);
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
        const action = [400, 413, 415, 422].includes(xhr.status) ? choose
          : [401, 403, 409].includes(xhr.status) ? null : retry;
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
      accept(key, url);
    };
    try {
      xhr.open('POST', '/api/user/generation/reference-images');
      xhr.setRequestHeader('Authorization', 'Bearer ' + token);
      xhr.timeout = 120000;
      const body = new FormData();
      body.append('file', file, file.name);
      xhr.send(body);
    } catch {
      fail(new UiError('generation.refNetworkFailed'));
    }
  }

  cancel.onclick = () => { reset(); refresh(); notify(() => t('generation.referenceUploadCanceled')); };
  retry.onclick = () => upload(file);
  choose.onclick = () => document.getElementById('referenceUploadButton').click();
  return { upload, reset, get preview() { return preview; },
    get busy() { return Boolean(active); }, get pending() { return Boolean(file); } };
}
