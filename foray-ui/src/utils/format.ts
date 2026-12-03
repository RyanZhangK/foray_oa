/**
 * 显示格式化（纯函数，无 i18n 依赖）
 *
 * 约定：
 *   - 金额：后端 ProcurementApplication.totalAmount 是 **元**（BigDecimal），这里只负责千分位与两位小数；
 *   - 工时：后端 workedHours 是 BigDecimal 小时、workedMinutes 是分钟；页面统一用分钟算，展示时转小时；
 *   - 日期：后端 LocalDate "yyyy-MM-dd"、LocalDateTime "yyyy-MM-dd HH:mm:ss"（timezone 已配置）。
 */

const MONTH_DAY = (d: Date) => `${d.getMonth() + 1}月${d.getDate()}日`
const WEEKDAY = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']

/** 把后端日期串解析成本地时间（"2026-03-02" 当作本地零点，不做 UTC 偏移） */
export function toDate(value: string | number | Date): Date {
  if (value instanceof Date) return value
  if (typeof value === 'number') return new Date(value)
  const trimmed = value.trim()
  // 纯数字串（后端某些 VO 没加 @JsonFormat 时 LocalDateTime 会被序列化成毫秒）按时间戳处理，
  // 秒级（< 1e12）自动 ×1000；"20261203" 这类 8 位日期串不在此列，走下面的日期分支
  if (/^\d{10,13}$/.test(trimmed)) {
    const ts = Number(trimmed)
    return new Date(ts < 1e12 ? ts * 1000 : ts)
  }
  if (/^\d{4}-\d{2}-\d{2}$/.test(trimmed)) {
    const [y, m, d] = trimmed.split('-').map(Number)
    return new Date(y, m - 1, d)
  }
  // "2026-03-02 09:30:00" → "2026-03-02T09:30:00"（Safari 不吃空格分隔）
  return new Date(trimmed.replace(' ', 'T'))
}

/** 输出后端要的 LocalDateTime 字符串 "yyyy-MM-dd HH:mm:ss" */
export function toLocalDateTime(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

/** 输出后端要的 LocalDate 字符串 "yyyy-MM-dd" */
export function toISODate(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

/**
 * 输出 ISO-8601 的本地时间串（不带时区偏移）"yyyy-MM-ddTHH:mm:ss"。
 *
 * 只给**查询参数**用：日程的区间查询（list-by-time-range / summary）后端用
 * @DateTimeFormat(iso = ISO.DATE_TIME) 绑定 LocalDateTime，**联调前只吃 T 分隔的 ISO 格式**，
 * 空格格式（toLocalDateTime）当时会 400。M2 修复后后端两种都收，但前端查询参数继续统一发 ISO，
 * 避免依赖后端兜底。请求体（JSON）里的 LocalDateTime 只吃 "yyyy-MM-dd HH:mm:ss"（JsonProperty 反序列化器），
 * 两边不要混用：别拿这个函数去拼请求体。
 */
export function toIsoDateTime(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${toISODate(d)}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

/** 本周一（本地时区） */
export function startOfWeek(date: Date = new Date()): Date {
  const d = new Date(date.getFullYear(), date.getMonth(), date.getDate())
  const day = d.getDay() // 0=周日
  const diff = day === 0 ? -6 : 1 - day
  d.setDate(d.getDate() + diff)
  return d
}

/** 本月一日（本地时区） */
export function startOfMonth(date: Date = new Date()): Date {
  return new Date(date.getFullYear(), date.getMonth(), 1)
}

/** 月偏移（自动处理大小月与年跨界） */
export function addMonths(date: Date, months: number): Date {
  return new Date(date.getFullYear(), date.getMonth() + months, 1)
}

export function addDays(date: Date, days: number): Date {
  const d = new Date(date)
  d.setDate(d.getDate() + days)
  return d
}

export function formatDate(value?: string | number | Date | null): string {
  if (value === null || value === undefined || value === '') return '—'
  const d = toDate(value)
  if (Number.isNaN(d.getTime())) return '—'
  return MONTH_DAY(d)
}

export function formatDateTime(value?: string | number | Date | null): string {
  if (value === null || value === undefined || value === '') return '—'
  const d = toDate(value)
  if (Number.isNaN(d.getTime())) return '—'
  const pad = (n: number) => String(n).padStart(2, '0')
  const sameYear = d.getFullYear() === new Date().getFullYear()
  const yearPrefix = sameYear ? '' : `${d.getFullYear()}年`
  return `${yearPrefix}${MONTH_DAY(d)} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

/** 时刻（只有时间）：09:30 */
export function formatTime(value?: string | number | Date | null): string {
  if (value === null || value === undefined || value === '') return '—'
  const d = toDate(value)
  if (Number.isNaN(d.getTime())) return '—'
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`
}

export function formatWeekday(value?: string | number | Date | null): string {
  if (value === null || value === undefined || value === '') return ''
  const d = toDate(value)
  return Number.isNaN(d.getTime()) ? '' : WEEKDAY[d.getDay()]
}

/** 金额：后端给的是元（BigDecimal 转 number），千分位 + 两位小数 */
export function formatAmount(value?: number | string | null): string {
  if (value === null || value === undefined || value === '') return '—'
  const n = typeof value === 'string' ? Number(value) : value
  if (Number.isNaN(n)) return '—'
  return `¥${n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`
}

/**
 * 工时：80 分钟 → "1.3h"，1800 → "30h"。
 * 一位小数是常态（周工时按 30.2h 这种颗粒展示），整数不补 ".0"。
 */
export function formatDurationMinutes(minutes?: number | null): string {
  if (minutes === null || minutes === undefined || Number.isNaN(minutes)) return '—'
  const hours = minutes / 60
  const rounded = Math.round(hours * 10) / 10
  return `${Number.isInteger(rounded) ? rounded.toFixed(0) : rounded.toFixed(1)}h`
}

/** 小时数（后端 BigDecimal workedHours 转 number）→ "26.5h" */
export function formatHours(hours?: number | string | null): string {
  if (hours === null || hours === undefined || hours === '') return '—'
  const n = typeof hours === 'string' ? Number(hours) : hours
  if (Number.isNaN(n)) return '—'
  const rounded = Math.round(n * 10) / 10
  return `${Number.isInteger(rounded) ? rounded.toFixed(0) : rounded.toFixed(1)}h`
}

/**
 * 时长：100 分钟 → "1h 40m"，45 分钟 → "45m"，整小时 → "2h"。
 * 考勤模块统一用这个口径（t6 合同要求「Xh Ym」）；formatHours 的 "1.7h" 留给门槛/差值那些要小数的地方。
 */
export function formatSpan(minutes?: number | null): string {
  if (minutes === null || minutes === undefined || Number.isNaN(minutes)) return '—'
  const total = Math.abs(Math.round(minutes))
  const hours = Math.floor(total / 60)
  const mins = total % 60
  if (!hours) return `${mins}m`
  if (!mins) return `${hours}h`
  return `${hours}h ${mins}m`
}

/** 日期 → 「12/3」（月历/看板这种格子很窄的地方） */
export function formatShortDate(value?: string | number | Date | null): string {
  if (value === null || value === undefined || value === '') return '—'
  const d = toDate(value)
  if (Number.isNaN(d.getTime())) return '—'
  return `${d.getMonth() + 1}/${d.getDate()}`
}

/** 分钟 → 小时数（保留一位小数，给门槛条/差值算用） */
export function minutesToHours(minutes: number): number {
  return Math.round((minutes / 60) * 10) / 10
}

/**
 * 时间措辞按“东西是什么”分家（语义标签，不能混用）：
 *   - 日程（节点/截止）：formatDeadline —— 「还剩 2 天」/「今天 23:59」/「已超期 1 天」
 *   - 公告/动态：      formatPublished —— 「今天」/「3 天前」/「2月24日」（发布时间，不是过期）
 *   - 采购/审批：      formatWaited  —— 「已等 1 天」/「等待中 40 分钟」（提交后停留多久）
 * 旧版通用的 formatRelative /「已过期 N 天」已删除：它让公告显示成"过期"，语义错。
 */

const MINUTE = 60_000
const DAY = 86_400_000

function diffParts(target: string | number | Date, now: Date) {
  const t = toDate(target).getTime()
  if (Number.isNaN(t)) return null
  const diffMs = t - now.getTime()
  const absMinutes = Math.floor(Math.abs(diffMs) / MINUTE)
  return { diffMs, absMinutes }
}

/** 日程：距离截止/开始还有多久 */
export function formatDeadline(target: string | number | Date, now: Date = new Date()): string {
  const parts = diffParts(target, now)
  if (!parts) return ''
  const { diffMs, absMinutes } = parts
  if (diffMs >= 0) {
    if (absMinutes < 60) return '还有不到 1 小时'
    if (absMinutes < 24 * 60) return `还有 ${Math.round(absMinutes / 60)} 小时`
    const days = Math.round(diffMs / DAY)
    return days <= 1 ? '明天截止' : `还剩 ${days} 天`
  }
  if (absMinutes < 24 * 60) return '今天已超期'
  return `已超期 ${Math.round(Math.abs(diffMs) / DAY)} 天`
}

/** 公告/动态：发布至今的时间（永远向前看，不说"过期"） */
export function formatPublished(target: string | number | Date, now: Date = new Date()): string {
  const d = toDate(target)
  if (Number.isNaN(d.getTime())) return ''
  const days = Math.floor((now.getTime() - d.getTime()) / DAY)
  if (days <= 0) return '今天'
  if (days === 1) return '昨天'
  if (days < 7) return `${days} 天前`
  const sameYear = d.getFullYear() === now.getFullYear()
  return sameYear
    ? `${d.getMonth() + 1}月${d.getDate()}日`
    : `${d.getFullYear()}年${d.getMonth() + 1}月${d.getDate()}日`
}

/** 采购/审批：提交后已经等了多久（中性事实，不加"过期"色彩） */
export function formatWaited(since: string | number | Date, now: Date = new Date()): string {
  const parts = diffParts(since, now)
  if (!parts) return ''
  const { absMinutes } = parts
  if (absMinutes < 60) return `刚提交`
  if (absMinutes < 24 * 60) return `已等 ${Math.floor(absMinutes / 60)} 小时`
  const days = Math.floor(absMinutes / (24 * 60))
  return days === 0 ? '今天提交' : `已等 ${days} 天`
}

/** 只取"等了多久"的短形：「2 天」/「3 小时」/「刚提交」——给表格状态列右侧用 */
export function formatDays(since: string | number | Date, now: Date = new Date()): string {
  const parts = diffParts(since, now)
  if (!parts) return ''
  const { absMinutes } = parts
  if (absMinutes < 60) return '刚提交'
  if (absMinutes < 24 * 60) return `${Math.floor(absMinutes / 60)} 小时`
  return `${Math.floor(absMinutes / (24 * 60))} 天`
}

/** 周三（本地时区的星期三零点） */
export function startOfDay(date: Date = new Date()): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate())
}

/** ISO 周序号：2026-03-02 → 第 10 周 */
export function isoWeekNumber(date: Date = new Date()): number {
  const d = startOfDay(date)
  // ISO：周四所在的周属于该年；把日期挪到本周周四再算天数
  const day = d.getDay() || 7
  d.setDate(d.getDate() + 4 - day)
  const yearStart = new Date(d.getFullYear(), 0, 1)
  return Math.ceil(((d.getTime() - yearStart.getTime()) / DAY + 1) / 7)
}

/** 本周一 00:00 与 周日 23:59:59 的 LocalDateTime 串（日程区间查询用） */
export function currentWeekRange(now: Date = new Date()) {
  const start = startOfWeek(now)
  const end = addDays(start, 7)
  end.setSeconds(-1)
  return { start, end, startStr: toLocalDateTime(start), endStr: toLocalDateTime(end) }
}
