/**
 * 日程时间区间的纯函数（月历 / 周历 / 看板共用，不依赖组件）
 *
 * 后端一个日程（foray_schedule）落库时只有一个开始、一个结束：
 *   - type 1 时间点：start 即那一刻，end 等于 start
 *   - type 2 时间段：start…end，可能跨天
 *   - precision 1：只有日期（全天），时间部分无意义
 *
 * **解析一律走 utils/schedule-time.ts 的 resolveScheduleMoment()**：
 * 后端目前把日期只放在 startTime / endTime（"yyyy-MM-dd HH:mm:ss"）里，
 * startAt / startDate 恒为 null，直接读 startAt 会让整条日程从日历里消失。
 * 解析不出日期的日程（极端情况）不进日历，由调用方用 hasResolvableDate() 统计并说明。
 *
 * 这里把它摊成"每天一段"（DaySegment），日历只认这个结构：
 *   跨天的时间段在月历里逐日断成贯穿条（isStart / isEnd 决定两头圆不圆），
 *   在周历里逐日切片，按分钟落到时间轴。
 */
import type { ScheduleVO } from '@/api/schedule'
import { addDays, startOfDay, toDate, toISODate } from '@/utils/format'
import { resolveScheduleMoment } from '@/utils/schedule-time'

/** 月历里的某一格相对当天的位置 */
export type DaySegmentPosition = 'start' | 'middle' | 'end' | 'single'

export interface DaySegment {
  schedule: ScheduleVO
  date: string
  position: DaySegmentPosition
  /** 当天这一段的起止时刻（分钟，自 0 点起）；全天节点为 null */
  startMinute: number | null
  endMinute: number | null
  /** 时间点（type 1）—— 月历画标记、周历不需要高度 */
  isPoint: boolean
  /** 纯日期（precision 1 或 all_day）—— 周历放"全天"行 */
  isAllDay: boolean
  /** 时段在当天占的分钟数（时间段用来排序：长的先排） */
  spanMinutes: number
}

const DAY_MINUTES = 24 * 60

export function minuteOfDay(date: Date): number {
  return date.getHours() * 60 + date.getMinutes()
}

/** 日程落在页面上时是"时间点"还是"时间段"（endTime 等于 startTime 也算点） */
export function isPointSchedule(schedule: ScheduleVO): boolean {
  const moment = resolveScheduleMoment(schedule)
  if (moment) return moment.point || moment.start.getTime() === moment.end.getTime()
  return schedule.type === 1 || !schedule.endTime
}

export function isAllDaySchedule(schedule: ScheduleVO): boolean {
  return schedule.allDay === true || schedule.precision === 1
}

/** 这段日程能不能定到具体某一天（定不到就不进日历，见 resolveScheduleMoment 的注释） */
export function hasResolvableDate(schedule: ScheduleVO): boolean {
  return resolveScheduleMoment(schedule) !== null
}

/**
 * 一段日程的真实起止（结束缺失时按开始算）。
 * 日期线索全部缺失时返回 null —— 调用方不要猜「今天」。
 */
export function scheduleSpan(schedule: ScheduleVO): { start: Date; end: Date } | null {
  const moment = resolveScheduleMoment(schedule)
  if (!moment) return null
  return { start: moment.start, end: moment.end }
}

export function toISO(date: Date): string {
  return toISODate(date)
}

/**
 * 把一段日程摊成逐日的片段；不在 [fromISO, toISO) 里的部分丢掉。
 * 只返回有交集的日期，跨天自然得到多段。
 */
export function toDaySegments(schedule: ScheduleVO, fromISO: string, toISOEnd: string): DaySegment[] {
  const span = scheduleSpan(schedule)
  if (!span) return []
  const point = isPointSchedule(schedule)
  const allDay = isAllDaySchedule(schedule)

  const firstDay = startOfDay(span.start)
  const lastDay = startOfDay(point ? span.start : span.end)
  const firstISO = toISODate(firstDay)
  const lastISO = toISODate(lastDay)

  // 完全在区间外：快速退出
  if (lastISO < fromISO || firstISO >= toISOEnd) return []

  const segments: DaySegment[] = []
  for (let d = firstDay; toISODate(d) <= lastISO; d = addDays(d, 1)) {
    const iso = toISODate(d)
    if (iso < fromISO || iso >= toISOEnd) continue

    const isStart = iso === firstISO
    const isEnd = iso === lastISO
    const position: DaySegmentPosition =
      isStart && isEnd ? 'single' : isStart ? 'start' : isEnd ? 'end' : 'middle'

    let startMinute: number | null = null
    let endMinute: number | null = null
    if (!allDay) {
      startMinute = isStart ? minuteOfDay(span.start) : 0
      const rawEnd = isEnd ? minuteOfDay(span.end) : DAY_MINUTES
      // 结束正好落在 0 点 → 意思是从上一刻算到今天结束（24:00）
      endMinute = rawEnd === 0 && !point ? DAY_MINUTES : rawEnd
      // 时间点没有时长
      if (point) endMinute = startMinute
    }

    segments.push({
      schedule,
      date: iso,
      position,
      startMinute,
      endMinute,
      isPoint: point,
      isAllDay: allDay,
      spanMinutes: startMinute === null || endMinute === null ? 0 : Math.max(endMinute - startMinute, 0),
    })
  }
  return segments
}

/** 某一时间段（区间）内的所有片段，按日期排好 */
export function segmentsInRange(schedules: ScheduleVO[], fromISO: string, toISOEnd: string): DaySegment[] {
  return schedules
    .flatMap((s) => toDaySegments(s, fromISO, toISOEnd))
    .sort((a, b) => a.date.localeCompare(b.date))
}

/** 当天排布的先后：全天在前，其次按开始时刻，再次长的在前 */
export function compareSegments(a: DaySegment, b: DaySegment): number {
  const rank = (seg: DaySegment) => (seg.isAllDay ? 0 : 1)
  const ra = rank(a)
  const rb = rank(b)
  if (ra !== rb) return ra - rb
  const sa = a.startMinute ?? 0
  const sb = b.startMinute ?? 0
  if (sa !== sb) return sa - sb
  return b.spanMinutes - a.spanMinutes
}

/** 月历 6×7 的日期格（周一起始，前后补满整周） */
export function monthGrid(monthAnchor: Date): { iso: string; date: Date; inMonth: boolean }[] {
  const first = new Date(monthAnchor.getFullYear(), monthAnchor.getMonth(), 1)
  const weekday = (first.getDay() + 6) % 7 // 周一 = 0
  const gridStart = addDays(first, -weekday)
  const cells: { iso: string; date: Date; inMonth: boolean }[] = []
  let cursor = gridStart
  // 6 行足够容纳任何月份（31 天 + 最多 6 天前导 = 37）
  for (let i = 0; i < 42; i += 1) {
    const d = new Date(cursor.getFullYear(), cursor.getMonth(), cursor.getDate())
    cells.push({ iso: toISODate(d), date: d, inMonth: d.getMonth() === monthAnchor.getMonth() })
    cursor = addDays(cursor, 1)
  }
  return cells
}

/** 标题用的日期串：3月2日 */
export function monthDayLabel(dateIso: string): string {
  const d = toDate(dateIso)
  return `${d.getMonth() + 1}月${d.getDate()}日`
}
