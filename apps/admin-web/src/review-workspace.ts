import type { VideoEvent } from '../../../packages/api-contract/src/index';

export interface ReviewTaskIdentity { id: string }

export function preserveSelectedReviewTask<T extends ReviewTaskIdentity>(tasks: T[], currentId?: string | null): T | undefined {
  return currentId ? tasks.find(task => task.id === currentId) : undefined;
}

// Keep the API order and every event, including partial pairs at the history boundary.
export function groupVideoEvents(events: VideoEvent[]) {
  const groups: VideoEvent[][] = [];
  const routine = (e: VideoEvent) => e.stage === 'polling' && (e.action === 'claim' || e.action === 'wait')
    && !e.reason && !e.evidence;
  for (const row of events) {
    const last = groups.at(-1);
    const prev = last?.[0];
    if (last && prev && routine(row) && routine(prev) && row.role === prev.role
        && row.version === prev.version && row.actor === prev.actor) last.push(row);
    else groups.push([row]);
  }
  return groups;
}
