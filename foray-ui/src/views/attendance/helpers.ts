/**
 * 考勤域的纯函数：时长换算、进度、打卡配对、今日时间轴。
 *
 * 为什么单独一个文件：这些判断同时在周表、本周打卡卡、侧栏里用到，
 * 分散在三个 <script setup> 里迟早分叉（比如一处按小时、一处按分钟）。
 */
import type { AttendanceWeekVO, PunchStatus, PunchType } from '@/api/attendance'
import { RULE_GRADE_LABEL } from '@/api/attendance'
import { startOfDay, toDate, toISODate, toLocalDateTime } from '@/utils/format'

/** 后端的 BigDecimal（workedHours / requiredHours）在 JSON 里是 number，mock 与日志里可能是 "1.5000" 这种串 */
type HoursLike = number | string | null | undefined

function toNumber(hours: HoursLike): number {
  if (hours === null || hours === undefined || hours === '') return 0
  const n = typeof hours === 'string' ? Number(hours) : hours
  return Number.isFinite(n) ? n : 0
}

/**
 * 本地时刻 → ISO `YYYY-MM-DDTHH:mm:ss`（查询参数与更正/补录统一这个口径）。
 * 不用 format.ts 的 toLocalDateTime()：那是给后端 JSON body 的空格格式，数组参数上后端不认。
 */
export function toIsoDateTime(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${toISODate(d)}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

/** 后端给的 "2026-12-02 11:32:48" 或 ISO 串统一成 `YYYY-MM-DDTHH:mm:ss`（date-picker / time-picker 要这个） */
export function toIsoDateTimeString(value: string): string {
  return value.replace(' ', 'T').slice(0, 19)
}

export interface PunchLike {
  punchTime: string
  punchType: PunchType
  status: PunchStatus
}

export interface PunchSession {
  inAt?: string
  outAt?: string
  /** 已闭合段才有的时长（分钟） */
  minutes: number
  /** 最后一次签到没签退 */
  open: boolean
  /** 段里的打卡被作废过（更正后要看得到痕迹） */
  voided: boolean
}

/** 后端日行只给小时（4 位小数）；有分钟字段就用分钟，避免 4.35h 折出 260.9999 这类毛刺 */
export function dayMinutes(day: {
  workedHours?: HoursLike
  workedMinutes?: number | null
}): number {
  if (typeof day.workedMinutes === 'number') return Math.max(day.workedMinutes, 0)
  return Math.max(Math.round(toNumber(day.workedHours) * 60), 0)
}

export function weekMinutes(week: AttendanceWeekVO): number {
  if (typeof week.effectiveMinutes === 'number') return week.effectiveMinutes
  if (typeof week.workedMinutes === 'number') return Math.max(week.workedMinutes, 0)
  return Math.max(Math.round(toNumber(week.workedHours) * 60), 0)
}

/**
 * 本周要求的分钟数：优先 requiredMinutesPerWeek，其次 requiredHours。
 *
 * 不再兜底成 1800：阈值现在按档位 + 请假折算，写死一个数会在「后端没给」时编出一个
 * 看起来很像真的门槛。确实没有数就返回 0，调用方据此显示「—」，而不是拿假门槛去算达标。
 */
export function requiredMinutes(week: AttendanceWeekVO): number {
  if (typeof week.targetMinutes === 'number') return week.targetMinutes
  if (typeof week.requiredMinutesPerWeek === 'number') return Math.max(week.requiredMinutesPerWeek, 0)
  return Math.max(Math.round(toNumber(week.requiredHours) * 60), 0)
}

/** 档位键 → 中文名；未知键原样显示，不猜（映射表与档位页共用 api 层常量） */
export function gradeLabel(grade?: string | null): string {
  if (!grade) return ''
  return RULE_GRADE_LABEL[grade] ?? grade
}

/** 分钟 → 「30h」/「24h 30m」；拿不到数时给「—」，不写死默认门槛 */
export function formatRequiredMinutes(total: number | null | undefined): string {
  if (total === null || total === undefined || !Number.isFinite(total)) return '—'
  const safe = Math.max(Math.round(total), 0)
  const hours = Math.floor(safe / 60)
  const minutes = safe % 60
  if (!hours) return `${minutes}m`
  return minutes ? `${hours}h ${minutes}m` : `${hours}h`
}

export interface WeekProgress {
  minutes: number
  required: number
  /** 距离门槛还差多少（已达标为 0） */
  remaining: number
  ratio: number
  percent: number
}

export function weekProgress(week: AttendanceWeekVO): WeekProgress {
  const minutes = weekMinutes(week)
  const required = requiredMinutes(week)
  const remaining = week.gapMinutes ?? Math.max(required - minutes, 0)
  const ratio = required ? minutes / required : 0
  return { minutes, required, remaining, ratio, percent: Math.round(ratio * 100) }
}

/**
 * 达标口径：后端 metRequired 优先；缺省时按「达到即达标」（>=）算。
 *
 * 与后端 ForayAttendanceCalculator 对齐：阈值会按档位 + 请假折算，算出来的就是「本周该干的活」，
 * 干满却判未达标用户无法理解。门槛取不到（<=0）时不判未达标。
 */
export function isMet(week: AttendanceWeekVO, minutes = weekMinutes(week)): boolean {
  if (typeof week.qualified === 'boolean') return week.qualified
  if (typeof week.metRequired === 'boolean') return week.metRequired
  const required = requiredMinutes(week)
  if (required <= 0) return true
  return minutes >= required
}

/**
 * 周视图的档位说明（契约 §3）：
 *   本周要求 30h（你属于「正式队员」档，本周请假 1 天，折算为 24h）
 *
 * 「本周要求」说的是档位原值（baseRequiredMinutes），括号里再说请了几天、实际折算到多少 ——
 * 这样用户既知道自己属于哪档，也知道请假后这周到底要干多久。
 * 信息不全就只说能确定的部分：没有档位名就只画「本周要求 X」，不编档位。
 * 返回 null 表示连阈值都拿不到：调用方显示「—」，不猜默认值。
 */
export function weekGradeNote(week: AttendanceWeekVO | null): string | null {
  if (!week) return null
  const base = typeof week.baseRequiredMinutes === 'number' ? week.baseRequiredMinutes : week.requiredMinutesPerWeek
  const actual = typeof week.requiredMinutesPerWeek === 'number' ? week.requiredMinutesPerWeek : base
  if (typeof actual !== 'number') return null

  const leaveDays = typeof week.leaveWorkdays === 'number' ? week.leaveWorkdays : 0
  const converted = typeof base === 'number' && typeof actual === 'number' && base !== actual
  const requiredText = formatRequiredMinutes(converted ? base : actual)
  const leaveText = leaveDays > 0 ? `本周请假 ${leaveDays} 天` : ''

  if (!week.grade) {
    // 没有档位信息时只陈述事实（本周要求多少），不猜「你属于哪一档」
    if (!converted) return `本周要求 ${requiredText}`
    return leaveText
      ? `本周要求 ${requiredText}（${leaveText}，折算为 ${formatRequiredMinutes(actual)}）`
      : `本周要求 ${requiredText}（折算为 ${formatRequiredMinutes(actual)}）`
  }

  const parts = [`你属于「${gradeLabel(week.grade)}」档`]
  if (leaveText) parts.push(leaveText)
  // 折算后没有变（例如请假没落在工作日）就不报折算；leaveWorkdays 为 null 时不显示 0 天
  if (converted) parts.push(`折算为 ${formatRequiredMinutes(actual)}`)
  return `本周要求 ${requiredText}（${parts.join('，')}）`
}

/**
 * 点「签到」「签退」该写哪一条。
 * 还有一段没签退 → 只能签退；否则签到。互斥按钮要真的互斥，别让两个都亮着。
 */
export type PunchAction = 'IN' | 'OUT' | 'NONE'

export function nextPunchAction(punches: PunchLike[], weekIso: string): PunchAction {
  const today = punches
    .filter((p) => p.status === 0 && p.punchTime.slice(0, 10) === weekIso)
    .sort((a, b) => a.punchTime.localeCompare(b.punchTime))
  if (!today.length) return 'IN'
  return today[today.length - 1].punchType === 1 ? 'OUT' : 'IN'
}

/** 把一天的打卡按「签进 → 签出」配对成段；作废的打卡不参与计时，但会在段上留痕 */
export function pairPunches(punches: PunchLike[]): PunchSession[] {
  const sorted = [...punches].sort((a, b) => a.punchTime.localeCompare(b.punchTime))
  const sessions: PunchSession[] = []
  let current: PunchSession | null = null
  for (const punch of sorted) {
    if (punch.status === 1) {
      if (current) current.voided = true
      continue
    }
    if (punch.punchType === 1) {
      if (current) sessions.push(current)
      current = { inAt: punch.punchTime, minutes: 0, open: true, voided: false }
      continue
    }
    if (current) {
      current.outAt = punch.punchTime
      current.minutes = minutesBetween(current.inAt!, punch.punchTime)
      current.open = false
      sessions.push(current)
      current = null
    }
  }
  if (current) sessions.push(current)
  return sessions
}

export function minutesBetween(from: string, to: string): number {
  const diff = toDate(to).getTime() - toDate(from).getTime()
  return diff > 0 ? Math.round(diff / 60_000) : 0
}

/** 现在几点（"HH:mm"，给「在岗 2h 05m，从 13:20 算起」这类话用） */
export function clockOf(date: Date = new Date()): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${pad(date.getHours())}:${pad(date.getMinutes())}`
}

/** 某天是否是今天 */
export function isToday(iso: string, now: Date = new Date()): boolean {
  return iso === toISODate(now)
}

/** 找某天的打卡（按日期串） */
export function punchesOfDay<T extends PunchLike>(punches: T[], iso: string): T[] {
  return punches.filter((p) => p.punchTime.slice(0, 10) === iso)
}

/** 今天的打卡时间轴：签到行 + 签退行（签退带段时长），最后一段没签退就标「在岗中」 */
export interface TimelineEntry<T extends PunchLike = PunchLike> {
  punch: T
  /** 签退行的段时长 */
  minutes: number
  /** 这一段是否还开着 */
  open: boolean
  /** 这一段被更正过 */
  voided: boolean
}

export function todayTimeline<T extends PunchLike>(punches: T[], now: Date = new Date()): TimelineEntry<T>[] {
  const today = toISODate(now)
  const sorted = punchesOfDay(punches, today)
    .filter((p) => p.status === 0)
    .sort((a, b) => a.punchTime.localeCompare(b.punchTime))
  const entries: TimelineEntry<T>[] = []
  let openAt: string | null = null
  for (const punch of sorted) {
    if (punch.punchType === 1) {
      entries.push({ punch, minutes: 0, open: false, voided: false })
      openAt = punch.punchTime
      continue
    }
    const span = openAt ? minutesBetween(openAt, punch.punchTime) : 0
    entries.push({ punch, minutes: span, open: false, voided: false })
    openAt = null
  }
  if (openAt) {
    const last = entries[entries.length - 1]
    if (last && last.punch.punchType === 1) {
      last.open = true
      last.minutes = minutesBetween(openAt, toLocalDateTime(now))
    }
  }
  return entries
}

/** 本周周一到今天的天数（结算只可能落到这些天上） */
export function elapsedDaysOfWeek(weekStartIso: string, now: Date = new Date()): number {
  const start = startOfDay(toDate(weekStartIso)).getTime()
  const today = startOfDay(now).getTime()
  const diff = Math.round((today - start) / 86_400_000) + 1
  return Math.min(Math.max(diff, 0), 7)
}
