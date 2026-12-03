/**
 * 考勤域的纯函数：时长换算、进度、打卡配对、今日时间轴。
 *
 * 为什么单独一个文件：这些判断同时在周表、本周打卡卡、侧栏里用到，
 * 分散在三个 <script setup> 里迟早分叉（比如一处按小时、一处按分钟）。
 */
import type { AttendanceWeekVO, PunchStatus, PunchType } from '@/api/attendance'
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
  if (typeof week.workedMinutes === 'number') return Math.max(week.workedMinutes, 0)
  return Math.max(Math.round(toNumber(week.workedHours) * 60), 0)
}

export function requiredMinutes(week: AttendanceWeekVO): number {
  return week.requiredMinutesPerWeek || Math.round(toNumber(week.requiredHours) * 60) || 1800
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
  const remaining = Math.max(required - minutes, 0)
  const ratio = required ? minutes / required : 0
  return { minutes, required, remaining, ratio, percent: Math.round(ratio * 100) }
}

/** 达标口径：后端 metRequired 优先；缺省时按「严格大于」算（backend.md：>30h 才达标） */
export function isMet(week: AttendanceWeekVO, minutes = weekMinutes(week)): boolean {
  if (typeof week.metRequired === 'boolean') return week.metRequired
  return minutes > requiredMinutes(week)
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
