export interface ReviewTaskIdentity { id: string }

export function preserveSelectedReviewTask<T extends ReviewTaskIdentity>(tasks: T[], currentId?: string | null): T | undefined {
  return currentId ? tasks.find(task => task.id === currentId) : undefined;
}
