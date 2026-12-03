/**
 * 考勤演示数据
 *
 * 一条原则：**所有日子都相对「今天」推**。
 * 原来的写法是「周一 + N 天」，可今天不一定是周一 —— 周四打开页面时，落在周一的「今天」签到
 * 会出现在周表的第一行，周六、周日那两格却挂着还没发生的签到。所以这里：
 *   - 今天 → `todayAt(h, m)`（基于 `now`）
 *   - 本周第 N 天 → `dayOf(N)` / `weekDayAt(N, h, m)`（以今天为基准反推周一，再加减）
 *   - 上周 → `dayOf(-7 + N)`
 * 这样周表、打卡卡、时间轴、侧栏的值日永远指向同一天，改 mock 时按这个规则改。
 */
import type {
  AttendanceDutyDayVO,
  AttendanceDutyVO,
  AttendanceLeaveVO,
  AttendancePunchVO,
  AttendanceWeekVO,
} from '@/api/attendance'
import { addDays, startOfDay, startOfWeek, toISODate, toLocalDateTime } from '@/utils/format'

const now = new Date()

/** 今天零点 */
const today = startOfDay(now)

/** 本周第 offset 天（周一 = 0）的零点，以今天为基准反推 */
function dayOfDate(offset: number): Date {
  const jsDay = now.getDay() || 7
  const d = new Date(today)
  d.setDate(d.getDate() + offset - (jsDay - 1))
  return d
}

/** 本周第 offset 天的日期串（yyyy-MM-dd） */
function dayOf(offset: number): string {
  return toISODate(dayOfDate(offset))
}

/** 今天几点 */
function todayAt(hour: number, minute = 0): Date {
  const d = new Date(today)
  d.setHours(hour, minute, 0, 0)
  return d
}

/** 本周第 offset 天的某一刻 */
function weekDayAt(offset: number, hour: number, minute = 0): Date {
  const d = dayOfDate(offset)
  d.setHours(hour, minute, 0, 0)
  return d
}

/** 「今天」在本周里的偏移（周一 = 0） */
const todayOffset = (now.getDay() || 7) - 1

function minutes(value: number): number {
  return Math.round(value * 60)
}

type PunchSeed = { id: number; at: Date; punchType: 1 | 2; status?: 0 | 1 }

function punch({ id, at, punchType, status = 0 }: PunchSeed): AttendancePunchVO {
  return {
    id,
    userId: 1,
    punchTime: toLocalDateTime(at),
    punchType,
    status,
    source: 1,
    clientRequestId: `seed-${id}`,
    createTime: toLocalDateTime(at),
  }
}

export const mockTodayIso = toISODate(now)

const REQUIRED_MINUTES_PER_WEEK = 1800
const WORKED_MINUTES = 1590

/**
 * 本周打卡记录：周一、周二各进出一对；周四多一条作废的签退（状态 1，不算工时）。
 * 只放「已经过完、有完整进出」的日子 —— 今天的那几条在下面 todayPunches 里，
 * 周日之前不该出现「还没到」那天的签到。
 */
export const mockPunches: AttendancePunchVO[] = [
  punch({ id: 8901, at: weekDayAt(0, 9, 2), punchType: 1 }),
  punch({ id: 8902, at: weekDayAt(0, 21, 10), punchType: 2 }),
  punch({ id: 8903, at: weekDayAt(1, 9, 10), punchType: 1 }),
  punch({ id: 8904, at: weekDayAt(1, 18, 50), punchType: 2 }),
  punch({ id: 8908, at: weekDayAt(3, 23, 18), punchType: 2, status: 1 }),
]

/**
 * 「今天」的打卡 —— 只在下面组装 mockMyWeek 之前用一次，不再单独导出：
 * 同一天有两份写法时，页面上一会儿 2 条一会儿 5 条（改 mock 时踩过）。
 */
const todayPunches: AttendancePunchVO[] = [
  punch({ id: 9001, at: todayAt(9, 2), punchType: 1 }),
  punch({ id: 9002, at: todayAt(12, 10), punchType: 2 }),
  punch({ id: 9003, at: todayAt(13, 20), punchType: 1 }),
]

/** 今天已闭合的分钟（09:02→12:10） */
const todayClosedMinutes = 188

/** 今天的打卡 = 本周记录里 todayIso 那几条（打卡卡与时间轴都读它） */
export const mockTodayPunches: AttendancePunchVO[] = [...mockPunches, ...todayPunches]
  .filter((item) => item.punchTime.slice(0, 10) === mockTodayIso)
  .sort((a, b) => a.punchTime.localeCompare(b.punchTime))

export interface TodayTimelineEntry {
  punchTime: string
  punchType: 1 | 2
  /** 0 = 已记入工时，1 = 作废，2 = 进行中（还没签退） */
  status: 0 | 1 | 2
  /** 这一段到下一段之间的分钟数 */
  minutes: number
}

/** 今天的时间轴：由今天的打卡推出来（签到 → 签退 → 签到…），最后一段没闭合就是「在岗中」 */
export const mockTodayTimeline: TodayTimelineEntry[] = mockTodayPunches.map((item, index) => {
  const next = mockTodayPunches[index + 1]
  const from = new Date(item.punchTime.replace(' ', 'T')).getTime()
  const to = next ? new Date(next.punchTime.replace(' ', 'T')).getTime() : 0
  return {
    punchTime: item.punchTime,
    punchType: item.punchType,
    status: item.status === 1 ? 1 : next ? 0 : 2,
    minutes: next && item.punchType === 1 ? Math.round((to - from) / 60_000) : 0,
  }
})

/** 今天到目前为止算进去的分钟（= todayClosedMinutes） */
export const mockTodayMinutes = todayClosedMinutes

/** 今天已经闭合的分钟，给「今天」那格直接用 */
export const mockTodayClosedMinutes = todayClosedMinutes

/** 本周里「已过完的那几天」的日行：周一到周四，最后几格按今天停在哪儿截断 */
type DaySeed = {
  workedHours: number
  anomaly?: number
  onLeave?: boolean
  in: [number, number]
  out?: [number, number]
}

const DAY_SEEDS: DaySeed[] = [
  { workedHours: 5.5, in: [9, 2], out: [21, 10] },
  { workedHours: 4.0, in: [9, 10], out: [18, 50] },
  { workedHours: 0, onLeave: true, in: [0, 0] },
  { workedHours: 7.0, in: [9, 30], out: [23, 15] },
  { workedHours: 0, anomaly: 1, in: [11, 0] },
]

/**
 * 本周我的考勤：26.5h 记账 / 30h 门槛 → 橙。
 * 今天落在哪一天，就把那天换成今天的打卡（09:02 / 12:10 / 13:20）并标成「未闭合」，
 * 这样周表与打卡卡说的是同一件事。
 */
export const mockMyWeek: AttendanceWeekVO = {
  userId: 1,
  weekStartDate: dayOf(0),
  weekEndDate: dayOf(6),
  settled: false,
  workedHours: 26.5,
  workedMinutes: WORKED_MINUTES,
  requiredMinutesPerWeek: REQUIRED_MINUTES_PER_WEEK,
  requiredHours: 30,
  metRequired: false,
  onLeave: false,
  leaveDays: 1,
  anomalyDays: 1,
  dutyUserIds: [4],
  days: [0, 1, 2, 3, 4, 5, 6].map((offset) => {
    if (offset === todayOffset) {
      return {
        workDate: dayOf(offset),
        weekday: offset + 1,
        workedHours: 3.13,
        workedMinutes: todayClosedMinutes,
        anomalySessions: 1,
        firstCheckInAt: toLocalDateTime(todayAt(9, 2)),
      }
    }
    const seed = offset < todayOffset ? DAY_SEEDS[offset] : undefined
    if (!seed) {
      return {
        workDate: dayOf(offset),
        weekday: offset + 1,
        workedHours: 0,
        workedMinutes: 0,
        anomalySessions: 0,
      }
    }
    return {
      workDate: dayOf(offset),
      weekday: offset + 1,
      workedHours: seed.workedHours,
      workedMinutes: minutes(seed.workedHours),
      anomalySessions: seed.anomaly ?? 0,
      onLeave: seed.onLeave,
      firstCheckInAt: seed.onLeave ? undefined : toLocalDateTime(weekDayAt(offset, seed.in[0], seed.in[1])),
      lastCheckOutAt: seed.out ? toLocalDateTime(weekDayAt(offset, seed.out[0], seed.out[1])) : undefined,
    }
  }),
  leaveDates: [dayOf(2)],
}

/** 上一周：已结算的快照，22h，未达标（版本 1，定时任务结算） */
export const mockLastWeek: AttendanceWeekVO = {
  ...mockMyWeek,
  weekStartDate: dayOf(-7),
  weekEndDate: dayOf(-1),
  settled: true,
  summaryId: 5012,
  calculationVersion: 1,
  workedHours: 22.0,
  workedMinutes: 1320,
  metRequired: false,
  onLeave: false,
  leaveDays: 0,
  anomalyDays: 0,
  dutyUserIds: [2],
  days: [
    {
      workDate: dayOf(-7),
      weekday: 1,
      workedHours: 4.0,
      workedMinutes: minutes(4.0),
      anomalySessions: 0,
      firstCheckInAt: toLocalDateTime(weekDayAt(-7, 9, 20)),
      lastCheckOutAt: toLocalDateTime(weekDayAt(-7, 13, 20)),
    },
    {
      workDate: dayOf(-6),
      weekday: 2,
      workedHours: 3.5,
      workedMinutes: minutes(3.5),
      anomalySessions: 0,
      firstCheckInAt: toLocalDateTime(weekDayAt(-6, 10, 0)),
      lastCheckOutAt: toLocalDateTime(weekDayAt(-6, 13, 30)),
    },
    {
      workDate: dayOf(-5),
      weekday: 3,
      workedHours: 5.0,
      workedMinutes: minutes(5.0),
      anomalySessions: 0,
      firstCheckInAt: toLocalDateTime(weekDayAt(-5, 9, 0)),
      lastCheckOutAt: toLocalDateTime(weekDayAt(-5, 14, 0)),
    },
    {
      workDate: dayOf(-4),
      weekday: 4,
      workedHours: 2.0,
      workedMinutes: minutes(2.0),
      anomalySessions: 0,
      firstCheckInAt: toLocalDateTime(weekDayAt(-4, 15, 0)),
      lastCheckOutAt: toLocalDateTime(weekDayAt(-4, 17, 0)),
    },
    {
      workDate: dayOf(-3),
      weekday: 5,
      workedHours: 4.5,
      workedMinutes: minutes(4.5),
      anomalySessions: 0,
      firstCheckInAt: toLocalDateTime(weekDayAt(-3, 9, 30)),
      lastCheckOutAt: toLocalDateTime(weekDayAt(-3, 14, 0)),
    },
    {
      workDate: dayOf(-2),
      weekday: 6,
      workedHours: 3.0,
      workedMinutes: minutes(3.0),
      anomalySessions: 0,
      firstCheckInAt: toLocalDateTime(weekDayAt(-2, 10, 0)),
      lastCheckOutAt: toLocalDateTime(weekDayAt(-2, 13, 0)),
    },
    { workDate: dayOf(-1), weekday: 7, workedHours: 0, workedMinutes: 0, anomalySessions: 0 },
  ],
  leaveDates: [],
}

/** 近四周的结算版本：不同周可能停在同一个版本号（指纹没变就不涨版本） */
export const mockWeekVersions: AttendanceWeekVO[] = [
  { ...mockLastWeek },
  {
    ...mockLastWeek,
    weekStartDate: dayOf(-14),
    weekEndDate: dayOf(-8),
    calculationVersion: 2,
    workedHours: 31.5,
    workedMinutes: 1890,
    metRequired: true,
    onLeave: true,
    leaveDays: 1,
  },
  {
    ...mockLastWeek,
    weekStartDate: dayOf(-21),
    weekEndDate: dayOf(-15),
    calculationVersion: 2,
    workedHours: 30.5,
    workedMinutes: 1830,
    metRequired: true,
    anomalyDays: 1,
  },
  {
    ...mockLastWeek,
    weekStartDate: dayOf(-28),
    weekEndDate: dayOf(-22),
    calculationVersion: 1,
    workedHours: 28.0,
    workedMinutes: 1680,
    metRequired: false,
    settlementSource: 2,
  },
]

/** 我这一两周的请假 */
export const mockLeaves: AttendanceLeaveVO[] = [
  {
    id: 701,
    userId: 1,
    leaveDate: dayOf(2),
    leaveKind: 1,
    reason: '家里有事，回趟家',
    createTime: toLocalDateTime(dayOfDate(-1)),
  },
  {
    id: 702,
    userId: 1,
    leaveDate: dayOf(-6),
    leaveKind: 2,
    reason: '发烧，校医院开了病假条',
    createTime: toLocalDateTime(dayOfDate(-7)),
  },
  {
    id: 703,
    userId: 1,
    leaveDate: dayOf(-13),
    leaveKind: 3,
    reason: '学院派去兄弟院校交流一天',
    createTime: toLocalDateTime(dayOfDate(-14)),
  },
]

/** 值日排班：一条按日期，一条按星期（每周重复） */
export const mockDutyRows: AttendanceDutyVO[] = [
  { id: 801, dutyDate: dayOf(2), userId: 4, nickname: '林淼', sort: 0, remark: '检查门禁与器材归位' },
  { id: 802, weekday: 1, userId: 2, nickname: '顾行', sort: 0, remark: '开窗通风、补耗材' },
  { id: 803, weekday: 4, userId: 5, nickname: '孟舟', sort: 0, remark: '每周轮值' },
]

/** 某一天谁值日（模式 1 按日期 / 2 按星期） */
export function mockDutyOf(dateIso: string): AttendanceDutyDayVO {
  const weekday = new Date(`${dateIso}T00:00:00`).getDay() || 7
  const byDate = mockDutyRows.find((row) => row.dutyDate === dateIso)
  const byWeekday = mockDutyRows.find((row) => row.weekday === weekday)
  return {
    dutyDate: dateIso,
    mode: byDate ? 1 : 2,
    userIds: byDate ? [byDate.userId] : byWeekday ? [byWeekday.userId] : [],
  }
}

export const mockTodayOnDuty = mockTodayPunches[mockTodayPunches.length - 1]?.punchType === 1

/** 本周的周一（= weekStartDate），给需要推日期的页面用 */
export const mockWeekStartIso = toISODate(addDays(startOfWeek(now), 0))
