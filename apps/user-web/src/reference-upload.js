import { t, apiError, bindText, errorText } from './i18n.js';

export function referenceUploadHint({ loaded, failed, generation, reference, submitting, busy }) {
  if (submitting) return 'generation.submitting';
  if (busy) return 'generation.referenceUploadInProgress';
  if (!loaded) return failed ? 'generation.referenceLoadFailed' : 'generation.referenceLoading';
  if (!generation) return 'generation.noModelRoute';
  return reference ? 'generation.addReference' : 'generation.referenceOff';
}

// A local preview is never a task key. Only the server-issued key can enter a draft.
export function createReferenceUpload({ session, canUpload, unavailableHint, refresh, accept, notify }) {
  const status = document.getElementById('referenceUploadStatus');
  const message = document.getElementById('referenceUploadMessage');
  const progress = document.getElementById('referenceUploadProgress');
  const cancel = document.getElementById('referenceUploadCancel');
  const retry = document.getElementById('referenceUploadRetry');
  let file = null;
  let preview = null;
  let request = null;

  function reset() {
    const previous = request;
    request = null;
    previous?.abort();
    if (preview) URL.revokeObjectURL(preview);
    preview = null;
    file = null;
    status.classList.add('hidden');
  }

  function upload(selected) {
    const token = session();
    if (!selected || !token || request) return;
    if (!canUpload()) return notify(() => t(unavailableHint?.() || 'generation.referenceOff'));
    if (!selected.size || !['image/png', 'image/jpeg', 'image/webp'].includes(selected.type)) {
      return notify(() => t('generation.refUploadType'));
    }
    if (selected.size > 49_000_000) return notify(() => t('generation.refUploadTooLarge'));
    if (selected !== file) {
      reset();
      file = selected;
      preview = URL.createObjectURL(file);
    }
    const xhr = new XMLHttpRequest();
    request = xhr;
    const current = () => request === xhr && session() === token;
    status.classList.remove('hidden');
    retry.classList.add('hidden');
    cancel.classList.remove('hidden');
    progress.classList.remove('hidden');
    function showProgress(value) {
      progress.value = value;
      bindText(message, () => t('generation.refUploadProgress', { p0: value }));
    }
    function fail(error) {
      if (!current()) return;
      request = null;
      progress.classList.add('hidden');
      cancel.classList.add('hidden');
      retry.classList.remove('hidden');
      bindText(message, () => errorText(error, 'generation.refUploadFailed'));
      refresh();
    }
    showProgress(0);
    refresh();
    xhr.open('POST', '/api/user/generation/reference-images');
    xhr.setRequestHeader('Authorization', 'Bearer ' + token);
    xhr.timeout = 120000;
    xhr.upload.onprogress = event => {
      if (current() && event.lengthComputable) showProgress(Math.round(event.loaded / event.total * 100));
    };
    xhr.onerror = xhr.ontimeout = fail;
    xhr.onload = () => {
      if (!current()) return;
      let result;
      try { result = JSON.parse(xhr.responseText); } catch { return fail(); }
      if (xhr.status < 200 || xhr.status >= 300) return fail(apiError(result, 'generation.refUploadFailed'));
      if (!/^reference\/[0-9a-f-]{36}$/i.test(result?.referenceObjectKey)) return fail();
      const url = preview;
      preview = null;
      request = null;
      reset();
      accept(result.referenceObjectKey, url);
    };
    const body = new FormData();
    body.append('file', file, file.name);
    xhr.send(body);
  }

  cancel.onclick = () => { reset(); refresh(); notify(() => t('generation.referenceUploadCanceled')); };
  retry.onclick = () => upload(file);
  return { upload, reset, get preview() { return preview; }, get busy() { return Boolean(request); } };
}
