export function uniqueRows<T extends { id: string | number; taskId?: string }>(rows: T[], byTask = false) {
  return Array.from(new Map(rows.map((row) => [byTask && row.taskId ? row.taskId : row.id, row])).values())
}
