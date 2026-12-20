export function messageTarget(type?: string, id?: string) {
  if (!id) return
  if (type === 'PROCESS_INSTANCE' && /^[\w-]{1,128}$/.test(id))
    return { path: '/approvals', query: { box: 'todo', processInstanceId: id } }
  if (!/^[1-9]\d{0,18}$/.test(id)) return
  if (type === 'NOTICE') return { path: '/notices', query: { id } }
  if (type === 'REQUEST') return { path: '/requests', query: { id } }
}
