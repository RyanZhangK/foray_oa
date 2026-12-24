export function messageTarget(type?: string, id?: string) {
  if (!id) return
  if (type === 'PROCESS_INSTANCE' && /^[\w-]{1,128}$/.test(id))
    return { path: '/approvals', query: { box: 'todo', processInstanceId: id } }
  if (!/^[1-9]\d{0,18}$/.test(id)) return
  if (type === 'NOTICE') return { path: '/notices', query: { id } }
  if (type === 'REQUEST') return { path: '/requests', query: { id } }
  // 归还登记通知（A1 v3.4）：直达采购「待确认归还」，returnId 用于详情定位
  if (type === 'FINANCE_REPAYMENT')
    return {
      path: '/procurement',
      query: { tab: 'advances', status: 'pending_confirm', returnId: id },
    }
}
