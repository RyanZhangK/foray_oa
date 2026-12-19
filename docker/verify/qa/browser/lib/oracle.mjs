/**
 * 独立 oracle：按契约把真实接口返回换算成页面应显示的文案/条数。
 * 复刻的是「契约口径」（§6.1 日程区间与提醒、§6.3 统计聚合、§6.4 分页与待办），
 * 不复用页面代码；断言用 UI 值 == 这里的期望值。
 */

const WEEKDAY = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']

const pad = (n) => String(n).padStart(2, '0')

function isoDateOf(d) {
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

function parseRaw(value) {
  if (value === null || value === undefined || value === '') return null
  if (value instanceof Date) return Number.isNaN(value.getTime()) ? null : value
  if (typeof value === 'number') {
    const ms = value < 1e12 ? value * 1000 : value
    const d = new Date(ms)
    return Number.isNaN(d.getTime()) ? null : d
  }
  const trimmed = String(value).trim()
  if (/^\d+$/.test(trimmed)) return parseRaw(Number(trimmed))
  const d = new Date(trimmed.replace(' ', 'T'))
  return Number.isNaN(d.getTime()) ? null : d
}

export function normalizeDateTime(value) {
  const d = parseRaw(value)
  if (!d) return ''
  return `${isoDateOf(d)}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

export function normalizeDate(value) {
  if (typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value.trim())) return value.trim()
  const d = parseRaw(value)
  return d ? isoDateOf(d) : ''
}

/** 本地时间 `YYYY-MM-DD HH:mm:ss`（与前端 toLocalDateTime 同格式） */
export function toLocalDateTime(date) {
  return `${isoDateOf(date)} ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

export function startOfDay(date) {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate())
}

/** 周一为一周之始（本地时区） */
export function startOfWeek(date) {
  const d = new Date(date.getFullYear(), date.getMonth(), date.getDate())
  const day = d.getDay()
  const diff = day === 0 ? -6 : 1 - day
  d.setDate(d.getDate() + diff)
  return d
}

export function addDays(date, days) {
  const d = new Date(date)
  d.setDate(d.getDate() + days)
  return d
}

export function formatWeekday(value) {
  if (value === null || value === undefined || value === '') return ''
  const d = parseRaw(value)
  return d ? WEEKDAY[d.getDay()] : ''
}

export function formatAmount(value) {
  if (value === null || value === undefined || value === '') return '—'
  const n = typeof value === 'string' ? Number(value) : value
  if (Number.isNaN(n)) return '—'
  return `¥${n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`
}

function dayMsOf(value) {
  if (!value) return null
  const ms = new Date(value.replace(' ', 'T')).getTime()
  return Number.isNaN(ms) ? null : ms
}

/** 与页面 overview.ts 的 toOverviewSchedule 同口径（只看后端 VO 字段） */
export function toOverviewSchedule(vo) {
  const fromStartDate = normalizeDate(vo.startDate)
  const startAt = normalizeDateTime(vo.startAt)
  const startTime = normalizeDateTime(vo.startTime)
  const date = fromStartDate || startAt.slice(0, 10) || startTime.slice(0, 10) || ''
  const allDay = Boolean(vo.allDay) || vo.precision === 1
  const clock = (startAt || startTime).slice(11, 16)
  const endRaw = normalizeDateTime(vo.endTime || vo.endAt)
  const endClock = endRaw.slice(11, 16)
  const sortAt = date ? new Date(`${date}T${clock || '00:00'}`).getTime() : Number.NaN
  const endDate = normalizeDate(vo.endDate)
  const startMs = Number.isNaN(sortAt) ? null : sortAt
  const endMs = dayMsOf(endRaw) ?? (endDate ? dayMsOf(`${endDate} 23:59:59`) : null) ?? startMs
  return {
    id: vo.id,
    name: vo.name || '未命名日程',
    date: date || null,
    time: allDay ? '' : clock,
    endTime: allDay || endClock === clock ? '' : endClock,
    sortAt: Number.isNaN(sortAt) ? null : sortAt,
    startMs,
    endMs,
    status: vo.status,
    displayStatus: vo.displayStatus,
    allDay,
  }
}

const isFinished = (item) => item.displayStatus === '已完成' || item.displayStatus === '已结束'

/** 区间相交（含结束边界）：start < windowEnd && end >= windowStart */
export function overlaps(item, winStart, winEnd) {
  if (item.startMs === null || item.endMs === null) return false
  return item.startMs < winEnd && item.endMs >= winStart
}

export function scheduleWhen(item) {
  if (!item.date) return '日期未定'
  const day = formatWeekday(item.date)
  if (!item.time) return `${day}（全天）`
  return `${day} ${item.time}${item.endTime ? `–${item.endTime}` : ''}`
}

/** 提醒条目的时间文案：`{{day}} {{when}}` */
export function reminderText(item) {
  if (!item.date) return '日期未定'
  const day = formatWeekday(item.date)
  const when = item.time ? `${item.time} 开始` : '全天'
  return `${day} ${when}`
}

/**
 * 按契约算三个窗口（now 用调用时时刻；页面在挂载时取 now，允许秒级偏差）。
 * 返回 {weekItems, todayItems, futureItems}，均为展示前已过滤、已排序的完整集合。
 */
export function expectedScheduleBuckets(rawList, now = new Date()) {
  const schedule = (Array.isArray(rawList) ? rawList : [])
    .filter((vo) => vo.status !== 2 && vo.status !== 0)
    .map(toOverviewSchedule)
  const weekStart = startOfWeek(now)
  const todayStart = startOfDay(now)
  const weekWindow = { start: weekStart.getTime(), end: addDays(weekStart, 7).getTime() }
  const todayWindow = { start: todayStart.getTime(), end: addDays(todayStart, 1).getTime() }
  const cutoff = now.getTime()
  const weekItems = schedule
    .filter((item) => !isFinished(item) && overlaps(item, weekWindow.start, weekWindow.end))
    .sort((a, b) => (a.sortAt ?? Infinity) - (b.sortAt ?? Infinity))
  const todayItems = schedule
    .filter((item) => !isFinished(item) && overlaps(item, todayWindow.start, todayWindow.end))
    .sort((a, b) => (a.sortAt ?? Infinity) - (b.sortAt ?? Infinity))
  const futureItems = schedule
    .filter((item) => !isFinished(item) && item.startMs !== null && item.startMs >= cutoff)
    .sort((a, b) => (a.sortAt ?? Infinity) - (b.sortAt ?? Infinity))
  return { weekItems, todayItems, futureItems }
}

/** 待办卡片默认上限：本周 3 条、今天 5 条（窗口较窄时首页另外收窄采购卡片条数） */
export const TODO_LIMIT = { week: 3, today: 5 }

export function todoMetaText(items, { error = '', loading = false } = {}) {
  if (error) return '— 个未完成'
  if (loading && !items.length) return '— 个未完成'
  return `${items.length} 个未完成`
}

/** 采购卡片 meta（统计成功时） */
export function procurementMeta(stats) {
  return `在途 ${stats.inFlightCount} 张 · 已审批及以后 ${stats.approvedCount} 张 · 合计 ${formatAmount(stats.approvedAmount)}`
}

/** 采购统计 → 页面顶部四项（契约 §6.3：一次聚合，不拿当前页加总） */
export function procurementSummary(stats, todoTotal) {
  const countOf = (code) => {
    if (!stats) return null
    const hit = (stats.statusCounts || []).find((item) => Number(item.status) === code)
    return hit ? Number(hit.count) : null
  }
  const str = (n) => (n === null || n === undefined ? '—' : String(n))
  const rejected = countOf(4)
  const draft = countOf(0)
  const approved = stats ? stats.approvedCount : null
  const amount = stats ? stats.approvedAmount : null
  return {
    todo: str(todoTotal),
    inFlight: str(stats ? stats.inFlightCount : null),
    inFlightHint: `已提交 ${str(countOf(1))} · 审批中 ${str(countOf(2))}`,
    change: rejected === null || draft === null ? '—' : String(rejected + draft),
    changeHint: rejected === null || draft === null ? '统计没取到' : `${rejected} 张被驳回，${draft} 张草稿`,
    approved: str(approved),
    approvedHint: `合计 ${formatAmount(amount)}`,
  }
}

/** 多状态说明（采购页筛选为「在途」等组合时显示） */
export function multiStatusNote(count) {
  return count > 1 ? `合计 ${count} 个状态，按单号倒序分页` : ''
}
