// Only task IDs without a server conversation still need the legacy grouping.
// The restore endpoint limits the migration input, not the returned history.
export async function legacyGroups(saved, readTasks) {
  if (!Array.isArray(saved)) return [];
  const groups = [];
  for (const item of saved) {
    if (typeof item?.html !== 'string') continue;
    const matches = item.html.matchAll(/data-task-id="([0-9a-f-]{36})"/g);
    const taskIds = [...new Set([...matches].map(match => match[1]))];
    if (taskIds.length) groups.push({ name: item.name, taskIds });
  }
  if (groups.length <= 1000 && groups.every(group => group.taskIds.length <= 1000)) return groups;

  // Do not truncate groups or split the migration into separate requests. Restore
  // also assigns ungrouped tasks, so all original membership evidence must agree.
  const tasks = await readTasks();
  const unassigned = new Set(tasks.filter(task => !task.sessionId).map(task => task.id));
  return groups.map(({ name, taskIds }) => ({ name, taskIds: taskIds.filter(id => unassigned.has(id)) }))
    .filter(group => group.taskIds.length);
}

// Build one index for the whole response, independent of its order.
export function tasksByConversation(tasks) {
  const groups = new Map();
  for (const task of tasks) {
    if (!groups.has(task.sessionId)) groups.set(task.sessionId, []);
    groups.get(task.sessionId).push(task);
  }
  for (const group of groups.values()) {
    group.sort((a, b) => (Date.parse(a.createdAt) || 0) - (Date.parse(b.createdAt) || 0)
      || String(a.id).localeCompare(String(b.id)));
  }
  return groups;
}
