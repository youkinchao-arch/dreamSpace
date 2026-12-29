const validCode = value => typeof value === 'string' && /^[A-Z0-9]{12}$/.test(value);
const points = value => Number.isInteger(value) && value >= 0 && value <= 100000;

export function invitationFromHash(hash) {
  return /^#?register\/invite\/([A-Za-z0-9]{12})$/.exec(hash)?.[1].toUpperCase() || '';
}

export function invitationLink(origin, code) {
  return validCode(code) ? new URL('/#register/invite/' + code, origin).href : '';
}

// A tab suspended across midnight refreshes again on visibility change.
// The server's business date, never the browser's date, decides eligibility.
export function nextBeijingDay(now = Date.now()) {
  const day = 86400000;
  return day - ((now + 8 * 3600000) % day) + 500;
}

// A new day matters even when neither day has an award. Explicit history filters
// are kept by the ledger. This also catches other tabs claiming today's award.
export function rewardStatusChanged(previous, current) {
  return !!previous && (previous.businessDate !== current.businessDate || previous.receivedToday !== current.receivedToday
    || previous.creditsRemaining !== current.creditsRemaining);
}

export function rewardClient({ state, onUnauthorized, refreshBalance }, request = window.fetch.bind(window)) {
  const token = state.authToken;
  let pending, reading = false, closed = false;
  const current = () => !closed && state.loggedIn && token && token === state.authToken;
  function close() {
    closed = true;
    pending?.abort();
  }
  async function run(action = 'status') {
    if (!current() || !['status','checkin','invitation'].includes(action)) return;
    const read = action === 'status';
    // A periodic read must never steal focus or swallow a deliberate click.
    // Only a read can be superseded. A write remains single-flight until it settles.
    if (pending && (read || !reading)) return;
    pending?.abort();
    const controller = pending = new AbortController();
    reading = read;
    const active = () => current() && pending === controller;
    const timeout = setTimeout(() => controller.abort(), 15000);
    try {
      const response = await request('/api/user/rewards' + (read ? '' : '/' + action), {
        method: read ? 'GET' : 'POST', cache: 'no-store', signal: controller.signal,
        headers: { Authorization: 'Bearer ' + token }
      });
      if (!active()) return;
      if (response.status === 401 || response.status === 403) {
        close();
        onUnauthorized();
        return;
      }
      if (!response.ok) throw new Error();
      const value = await response.json();
      if (!active()) return;
      if (!points(value?.invitePoints)) throw new Error();
      if (action === 'invitation') {
        if (!validCode(value.code)) throw new Error();
      } else {
        if (!/^\d{4}-\d{2}-\d{2}$/.test(value.businessDate)
          || !Number.isSafeInteger(value.creditsRemaining) || value.creditsRemaining < 0
          || !points(value.checkinPoints) || !points(value.receivedToday)
          || (action === 'checkin' && value.checkinPoints && !value.receivedToday)) throw new Error();
        if (action === 'checkin' && value.receivedToday) void refreshBalance();
      }
      return value;
    } catch {
      if (active()) throw new Error(action === 'checkin' ? 'rewards.uncertain' : 'rewards.failed');
    } finally {
      clearTimeout(timeout);
      if (pending === controller) pending = null;
    }
  }
  return { run, close };
}
