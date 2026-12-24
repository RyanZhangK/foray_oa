/**
 * 采购单据的页面级派生逻辑（纯函数，无 Vue）
 *
 * 状态 → 看板分栏、单据 → 时间线文案、可执行动作，都从这里出，
 * 页面上不再散写 `if (status === 2)`。
 */
import {
  PROCUREMENT_STATUS_LABEL,
  isEditableStatus,
  type ProcurementApplicationVO,
  type ProcurementItemVO,
  type ProcurementStatus,
} from '@/api/procurement'
import { formatAmount, formatDays, formatDateTime, formatWaited, toDate } from '@/utils/format'

/** 看板四栏：草稿 → 审批中 → 已审批 → 归档（已采购 + 已关闭） */
export interface BoardColumn {
  key: string
  title: string
  /** 栏头那句"这一栏在等谁" */
  hint: string
  /** 落在这一栏的业务状态 */
  statuses: ProcurementStatus[]
}

export const BOARD_COLUMNS: BoardColumn[] = [
  { key: 'draft', title: '草稿 / 已驳回', hint: '没进流程，或在等申请人改', statuses: [0, 4] },
  { key: 'approving', title: '审批中', hint: '等申请人所在部门的负责人审批', statuses: [1, 2] },
  { key: 'approved', title: '已审批', hint: '等登记采购', statuses: [3] },
  { key: 'archived', title: '已采购或已关闭', hint: '发票和归档在这里', statuses: [6, 7, 5] },
]

export function boardKeyOf(status: ProcurementStatus): string {
  return BOARD_COLUMNS.find((col) => col.statuses.includes(status))?.key ?? 'approved'
}

/**
 * 列表筛选顺序：先回答"要动手的"，再看全部。
 *
 * 名字按后端枚举取：2 = APPROVING「审批中」，3 = APPROVED「已审批」，
 * 原来的「已通过」既与后端不符、又和「审批中」字面撞车。
 *
 * filter 的取值形态（决定 page 请求的 status 参数，始终一次请求）：
 *   - 'all'         → 不带状态参数；
 *   - '1'           → 单值 `?businessStatus=1`（或 businessStatuses=[1]）；
 *   - 'in-flight'   → 多值组合(1 已提交 + 2 审批中) → `?businessStatuses=1&businessStatuses=2`
 *                     （重复 key，服务端按 IN 过滤并分页，见 MULTI_STATUS_FILTERS 与 api/procurement.ts）。
 * 逗号拼串后端 Integer 转换会 400；多值必须走 businessStatuses 重复 key，不能拆成多次请求再前端拼页。
 */
export const STATUS_FILTERS: { label: string; value: string }[] = [
  { label: '全部', value: 'all' },
  { label: '在途', value: 'in-flight' },
  { label: '草稿', value: '0' },
  { label: '已提交', value: '1' },
  { label: '审批中', value: '2' },
  { label: '已审批', value: '3' },
  { label: '已驳回', value: '4' },
  { label: '已取消', value: '5' },
  { label: '已采购', value: '6' },
  { label: '已关闭', value: '7' },
]

/**
 * 多值筛选（一个筛选项 = 多个 businessStatus）。调用方把数组放进
 * `businessStatuses` 一次 page 请求交给服务端 IN 过滤 + 分页，前端不合并、不相加 total。
 * 首页「审批在途」深链 `?businessStatus=1,2` 落到这里（见 normalizeStatusFilter）。
 */
export const MULTI_STATUS_FILTERS: Record<string, ProcurementStatus[]> = {
  'in-flight': [1, 2],
}

/** 筛选值 → 该筛选包含的业务状态数组；'all' → []（表示不加 businessStatus 条件） */
export function statusesOfFilter(filter: string): ProcurementStatus[] {
  if (filter === 'all') return []
  const multi = MULTI_STATUS_FILTERS[filter]
  if (multi) return multi
  const code = Number(filter)
  return (PROCUREMENT_STATUS_LABEL as Record<number, string>)[code] !== undefined ? [code as ProcurementStatus] : []
}

/**
 * 路由 query / 外部传入 → 规范化的 filter：
 *   'all' → 'all'；'1' → '1'；'1,2' / '2,1' → 'in-flight'（已知组合），未知组合 → undefined（不套用）。
 */
export function normalizeStatusFilter(raw: string): string | undefined {
  const text = raw.trim()
  if (!text) return undefined
  if (text === 'all') return 'all'
  const codes = text
    .split(/[,\s]+/)
    .filter(Boolean)
    .map(Number)
  if (codes.length === 0 || codes.some((code) => !Number.isFinite(code))) return undefined
  const valid = codes.filter((code) => (PROCUREMENT_STATUS_LABEL as Record<number, string>)[code] !== undefined)
  if (valid.length === 0) return undefined
  if (valid.length === 1) return String(valid[0])
  const key = Object.keys(MULTI_STATUS_FILTERS).find((name) => {
    const set = MULTI_STATUS_FILTERS[name]
    return set.length === valid.length && set.every((code) => valid.includes(code))
  })
  return key
}

export function amountOf(value: number | string | undefined | null): number {
  const n = typeof value === 'string' ? Number(value) : (value ?? 0)
  return Number.isFinite(n) ? n : 0
}

/** 单据合计：优先用后端 totalAmount，字段缺失时按明细自己加一遍 */
export function totalOf(record: ProcurementApplicationVO): number {
  if (record.totalAmount !== undefined && record.totalAmount !== null && record.totalAmount !== '') {
    return amountOf(record.totalAmount)
  }
  return Math.round((record.items ?? []).reduce((sum, it) => sum + amountOf(it.amount), 0) * 100) / 100
}

export function itemsTotal(items: ProcurementItemVO[]): number {
  return (
    Math.round(items.reduce((sum, it) => sum + Math.round(it.quantity * it.unitPrice * 100) / 100, 0) * 100) /
    100
  )
}

export type ProcurementActionKey = 'edit' | 'delete' | 'submit' | 'cancel' | 'purchase' | 'close'

export interface ProcurementAction {
  key: ProcurementActionKey
  label: string
  /** 需要二次确认时的确认句（按钮名 = 结果名，见 R11） */
  confirm?: string
  /** 需要填一句说明才提交（撤回 / 提交会写进流程说明） */
  prompt?: string
  /** danger 用红色按钮（删除这类不可逆动作） */
  danger?: boolean
}

/**
 * 动作 → 后端接口（全部真实调用，没有"点了只弹 toast"的按钮）：
 *   - edit     打开编辑抽屉（PUT update，仅草稿/已驳回）
 *   - delete   DELETE delete?id=       （仅草稿/已驳回）
 *   - submit   POST submit  {id, reason} → 返回 processInstanceId
 *   - cancel   POST cancel  {id, reason} （已提交/审批中）
 *   - purchase POST purchase {id}        （已审批）
 *   - close    POST close    {id}        （已审批/已采购）
 * 当前状态能做的动作（与后端 ProcurementApplicationServiceImpl 的状态机一致）：
 *   0 草稿   → 编辑 / 删除 / 提交
 *   1 已提交 → 撤回
 *   2 审批中 → 撤回
 *   3 已审批 → 登记采购 / 关闭
 *   4 已驳回 → 编辑（改完再提交） / 删除
 *   6 已采购 → 登记采购（同单可多次）/ 关闭
 *   5/7      → 无（终态）
 */
export function actionsOf(
  record: Pick<ProcurementApplicationVO, 'businessStatus' | 'applicationNo'>,
): ProcurementAction[] {
  const close: ProcurementAction = {
    key: 'close',
    label: '关闭单据',
    confirm: '关闭后这一单不再改动，归档在「归档」一栏。',
  }
  switch (record.businessStatus) {
    case 0:
      return [
        { key: 'edit', label: '编辑草稿' },
        {
          key: 'submit',
          label: '提交审批',
          confirm: `提交后由申请人所在部门的负责人审批，审批期间不能改金额。确认提交 ${record.applicationNo}？`,
          prompt: '审批说明（可选，会展示在审批轨迹里）',
        },
        {
          key: 'delete',
          label: '删除草稿',
          confirm: `删除后 ${record.applicationNo} 不可恢复。确认删除？`,
          danger: true,
        },
      ]
    case 4:
      return [
        { key: 'edit', label: '修改后重新提交' },
        {
          key: 'delete',
          label: '删除单据',
          confirm: `删除后 ${record.applicationNo} 不可恢复。确认删除？`,
          danger: true,
        },
      ]
    case 1:
    case 2:
      return [
        {
          key: 'cancel',
          label: '撤回申请',
          confirm: '撤回后单据变成「已取消」，要重新走一遍审批。',
          prompt: '撤回原因（会写进流程取消原因）',
        },
      ]
    case 3:
      return [{ key: 'purchase', label: '登记采购' }, close]
    case 6:
      return [{ key: 'purchase', label: '登记采购' }, close]
    default:
      return []
  }
}

/**
 * 一句话说清这张单现在卡在哪 —— 详情抽屉顶部用。
 * 事实口径：审批链只有一个节点「部门负责人审批」（BPM 流程 foray_procurement 的 deptLeaderApprove），
 * 不要写成「组长 → 队长」这种后端并不存在的多级审批。
 */
export function statusSentence(record: ProcurementApplicationVO): string {
  const { businessStatus } = record
  if (businessStatus === 0) return '草稿，还没提交，只有发起人看得到。'
  if (businessStatus === 1) return '已提交，等待部门负责人审批。'
  if (businessStatus === 2) return '审批中，等待部门负责人审批。'
  if (businessStatus === 3) return '已审批通过，等登记采购。'
  if (businessStatus === 4) return '已驳回，改完可以重新提交。'
  if (businessStatus === 5) return '已取消，重新提交要另起流程。'
  if (businessStatus === 6) return '已采购，发票可以陆续上传。'
  return '已关闭，不再改动。'
}

export function statusLabelOf(status: ProcurementStatus): string {
  return PROCUREMENT_STATUS_LABEL[status] ?? '未知状态'
}

export function editable(record: ProcurementApplicationVO): boolean {
  return isEditableStatus(record.businessStatus)
}

/** 看板栏头金额汇总 */
export function columnSummary(records: ProcurementApplicationVO[]): string {
  const count = records.length
  if (!count) return '没有单据'
  const total = records.reduce((sum, r) => sum + totalOf(r), 0)
  return `${count} 张，合计 ${formatAmount(total)}`
}

/** 列表副行：谁发起的 + 哪一类（列表第一列下面那行弱字） */
export function subtitleOf(record: ProcurementApplicationVO, nickname: (id?: number) => string): string {
  const parts = [nickname(record.startUserId)]
  if (record.category1) parts.push(record.category1)
  return parts.join('，')
}

/** createTime 是有效时间吗（毫秒数字 / 字符串都算）—— 决定要不要显示「已等 N 天」 */
export function hasValidTime(record: ProcurementApplicationVO): boolean {
  const t = record.createTime
  if (t === null || t === undefined || t === '') return false
  return !Number.isNaN(toDate(t).getTime())
}

/** 列表状态列右侧短句：「已等 2 天」；终态写「等登记采购 / 已归档」 */
export function settleTextOf(record: ProcurementApplicationVO): string {
  if (record.businessStatus === 1 || record.businessStatus === 2) {
    // formatDays 已经带量词（「2 天」「3 小时」「刚提交」），这里不要再加「已等」前缀
    return hasValidTime(record) ? formatDays(record.createTime as string | number) : ''
  }
  if (record.businessStatus === 0) return '未提交'
  if (record.businessStatus === 4) return '改了再提'
  if (record.businessStatus === 3) return '等登记采购'
  if (record.businessStatus === 6 || record.businessStatus === 7) return '已归档'
  return ''
}

/** 看板卡片上的「已等 N 天 / 等待中 N 分钟」（仅在途单） */
export function waitedTextOf(record: ProcurementApplicationVO): string {
  if (record.businessStatus !== 1 && record.businessStatus !== 2) return ''
  if (!hasValidTime(record)) return ''
  return formatWaited(record.createTime as string | number)
}

/** 时间显示：毫秒数字与字符串都吃，解析不了给「—」 */
export function timeTextOf(value: ProcurementApplicationVO['createTime']): string {
  return formatDateTime(value) || '—'
}

/** 审批人（部门负责人）的真实昵称；后端没派人的话如实说「未配置部门负责人」 */
export function leaderTextOf(record: ProcurementApplicationVO, nickname: (id?: number) => string): string {
  return record.deptLeaderUserId ? nickname(record.deptLeaderUserId) : '未配置部门负责人'
}
