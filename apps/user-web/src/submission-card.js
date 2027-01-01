import { apiError, bindText, errorHtml, h, UiError } from './i18n.js';

// Only creation errors that establish a refusal can make a claim about credits.
// A generic conflict can refer to an already accepted idempotent request.
export function rejection(status, body) {
  if (body?.id) return null;
  const code = body?.code;
  if (status === 400 && code === 'REFERENCE_INCOMPATIBLE') return new UiError('errors.modelReferenceLimits');
  if (status === 400 && code === 'INVALID_REQUEST') {
    return new UiError(body.messageKey === 'errors.conversationUnavailable'
      ? 'errors.conversationUnavailable' : 'errors.invalidRequest');
  }
  if (status === 400 && code === 'PROMPT_TOO_LONG') {
    return apiError({ code, params: body.params });
  }
  if (status === 401 && code === 'UNAUTHORIZED') return new UiError('errors.sessionExpired');
  if (status === 403 && code === 'FORBIDDEN') return new UiError('errors.accessDenied');
  if (status === 404 && code === 'REFERENCE_NOT_FOUND') return new UiError('errors.modelReferenceExpired');
  if (status === 404 && code === 'NOT_FOUND') {
    return new UiError(body.messageKey === 'errors.taskNotFound' ? 'errors.taskNotFound' : 'errors.notFound');
  }
  if (status === 409) {
    if (code === 'PRICING_CHANGED') return new UiError('errors.pricingChanged');
    const selections = {
      MODEL_CHANGED: 'imageModelChanged', MODEL_UNAVAILABLE: 'imageModelUnavailable',
      QUOTE_EXPIRED: 'quoteExpired', QUOTE_MISMATCH: 'quoteMismatch', QUOTE_USED: 'quoteUsed',
    };
    if (Object.hasOwn(selections, code)) return new UiError('errors.' + selections[code]);
    if (code === 'REFERENCE_IMAGE_UNAVAILABLE') return new UiError('errors.referenceUnavailable');
    if (code === 'CONFLICT' && ['errors.insufficientCredits', 'errors.creditAccountUnavailable'].includes(body.messageKey)) {
      return new UiError(body.messageKey);
    }
  }
  if (status === 429 && code === 'RATE_LIMITED') return new UiError('errors.rateLimited');
  return null;
}

// A restored conversation is a fresh DOM tree. Rebind only display settings,
// without retaining another copy of the prompt or the reference object key.
export function bindSettings(article, describe) {
  const params = article.querySelector('.task-params');
  const { ratio, resolution, count, quality, outputFormat, modelName, quotedPoints, mediaType, mode, duration } = params.dataset;
  bindText(params, () => describe({ aspectRatio: ratio, resolution, mediaType, videoParameters:{mode,durationSeconds:Number(duration)}, imageCount: Number(count), quality, outputFormat, modelName,
    ...(quotedPoints ? {reservedPoints: Number(quotedPoints), status: 'submitting'} : {}) }));
}

export function showIssue(article, draft, reason, describe) {
  const { ratio, resolution, count, quality, outputFormat, modelName } = draft;
  delete article.querySelector('.task-params').dataset.quotedPoints;
  const fields = { ratio, resolution, count, quality, outputFormat, modelName, mediaType:draft.mediaType, mode:draft.mode, duration:draft.duration };
  Object.assign(article.querySelector('.task-params').dataset, Object.fromEntries(Object.entries(fields).filter(([, value]) => value != null)));
  bindSettings(article, describe);
  article.dataset.submission = reason ? 'declined' : 'uncertain';
  article.dataset.operation = reason ? '失败' : '待核对';
  article.querySelector('.progress-bar')?.remove();
  article.querySelector('.task-actions')?.remove();
  const line = article.querySelector('.status-line');
  line.className = reason ? 'status-line error' : 'status-line uncertain';
  line.setAttribute('role', 'status');
  if (!reason) {
    const actions = article.ownerDocument.createElement('div');
    actions.className = 'task-actions';
    const check = article.ownerDocument.createElement('button');
    check.type = 'button';
    check.dataset.submissionAction = 'check';
    check.innerHTML = h('generation.checkSubmission');
    actions.append(check);
    article.append(actions);
    line.innerHTML = `<i data-lucide="info" aria-hidden="true"></i>${h('errors.submissionUncertain')}`;
    return;
  }
  line.innerHTML = `<i data-lucide="circle-x" aria-hidden="true"></i><span>${h('generation.noReservation')} ${errorHtml(reason)}</span>`;
  const actions = article.ownerDocument.createElement('div');
  actions.className = 'task-actions';
  actions.innerHTML = `<button type="button" data-submission-action="copy"><i data-lucide="copy" aria-hidden="true"></i>${h('generation.copyPrompt')}</button>
    <button type="button" data-submission-action="remove"><i data-lucide="trash-2" aria-hidden="true"></i>${h('generation.removeCard')}</button>`;
  article.append(actions);
}

export async function copyPrompt(node, browser = navigator) {
  try {
    await browser.clipboard.writeText(node.textContent);
    return 'generation.promptCopied';
  } catch {
    // LAN HTTP and browsers with clipboard access disabled still allow manual copying.
    if (node.isConnected) {
      node.classList.add('manual-copy');
      node.tabIndex = -1;
      node.focus({ preventScroll: true });
      const selection = node.ownerDocument.getSelection();
      selection?.selectAllChildren(node);
      if (selection && !selection.isCollapsed) return 'generation.promptSelected';
    }
    return 'errors.copyPrompt';
  }
}
