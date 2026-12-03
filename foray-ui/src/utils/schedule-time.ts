/**
 * 日程时间解析（月历 / 周历 / 看板 / 详情共用，纯函数）
 *
 * 为什么单独一份：后端 ForayScheduleRespVO 上「日期」和「时刻」是两套字段，而且**并不都可信**。
 * 实测（NAS 192.168.15.163:18080，2026-12 联调）：
 *   - 落库只有 start_time / end_time 两个 LocalDateTime 列，DO→VO 用 BeanUtils 平拷，
 *     所以 startDate / endDate / startAt / endAt 四个字段**永远是 null**；
 *   - startTime / endTime 一定有值，格式是 "yyyy-MM-dd HH:mm:ss"（@JsonFormat 定死的空格格式）；
 *   - type 1 时间点：endTime === startTime；type 2 时间段：endTime > startTime（跨天时日期也往后）；
 *   - precision 1 纯日期：startTime 落在当日 00:00，endTime 落在结束日 23:59（时间点则同为当日 00:00）。
 * 但字段契约里 startDate / startAt 本来是被声明为可用的，后端修好之后它们又会出现。
 * 因此这里只做一件事：**按固定回退顺序解析出两个 Date**，页面各视图永远走这一个入口，
 * 后端哪天开始回填日期，页面不用改一行。
 *
 * 回退顺序（单个时间点）：
 *   1. 带日期的 ISO 串（startAt / endAt）—— 含 "HH:mm" 就是绝对时刻，直接用；
 *   2. 只有日期（VO.startDate / VO.endDate 或 ISO 串的前 10 位）
 *      + 当日时刻（VO.startTime / VO.endTime 的时分，没有就 00:00）；
 *   3. 实在没有日期（VO.startDate 为 null、startAt 为 null 或不是日期）：**返回 null，不猜**。
 *      —— 猜「今天」会让一条没日期的日程凭空出现在某一天，比看不见更糟；
 *      调用方负责把它列进「未定日期」清单（页面底部会说明还有几条没排进来）。
 */
import type { ScheduleVO } from '@/api/schedule'

/** "2026-12-05 09:00:00" / "2026-12-05T09:00:00" / "2026-12-05" → { date, time } */
const DATE_TIME = /^(\d{4}-\d{2}-\d{2})(?:[T ](\d{2}):(\d{2})(?::(\d{2}))?)?$/

export interface Parts {
  /** "yyyy-MM-dd"，已校验过是日历上真实存在的日期 */
  date: string
  /** 当日分钟数，自 0 点起 */
  minute: number
}

/**
 * 把后端的时间串拆成「日期 + 当日分钟」。
 * 接受 `yyyy-MM-dd`、`yyyy-MM-dd HH:mm[:ss]`、`yyyy-MM-ddTHH:mm[:ss]`；
 * 日期必须是日历上真实存在的（2026-02-31 直接判 null，不让 Date 进位）。
 */
export function parseParts(value?: string | null): Parts | null {
  if (!value) return null
  const match = DATE_TIME.exec(value.trim())
  if (!match) return null
  const [, date, hh, mm] = match
  const [year, month, day] = date.split('-').map(Number)
  const probe = new Date(year, month - 1, day)
  // "2026-02-31" 这种会被 Date 悄悄进位到 3 月，必须先挡掉
  if (probe.getMonth() !== month - 1 || probe.getDate() !== day) return null
  const minute = hh === undefined ? 0 : Number(hh) * 60 + Number(mm)
  if (!Number.isFinite(minute) || minute < 0 || minute >= 24 * 60) return null
  return { date, minute }
}

/** 把 "yyyy-MM-dd" + 当日分钟数拼成本地 Date */
function toLocalDate(parts: Parts): Date {
  const [year, month, day] = parts.date.split('-').map(Number)
  return new Date(year, month - 1, day, Math.floor(parts.minute / 60), parts.minute % 60, 0, 0)
}

/**
 * 解析一段时刻。
 *
 * @param absolute 带日期的完整时间串（VO.startAt / VO.endAt），可为 null
 * @param dateOnly 只有日期的串（VO.startDate / VO.endDate），可为 null
 * @param timeOnly 带着日期的时刻串（VO.startTime / VO.endTime），用它取「时分」
 */
function resolve(absolute?: string | null, dateOnly?: string | null, timeOnly?: string | null): Date | null {
  const absoluteParts = parseParts(absolute)
  // ① 绝对时刻：串里带时分，说明它是完整的 "日期 + 时刻"
  if (absoluteParts && /\d{2}:\d{2}/.test(absolute ?? '')) return toLocalDate(absoluteParts)

  // ② 日期来自 startDate / endDate；没有就退回 absolute 串前 10 位（后端若只回了 "yyyy-MM-dd"）；
  //    再没有就用时间栏自带的那段日期（startTime 常见形态 "yyyy-MM-dd HH:mm:ss"）——
  //    实测后端 create 之后 startDate/startAt 恒为 null，日期只活在这一栏里。
  const dayPart = parseParts(dateOnly) ?? absoluteParts ?? parseParts(timeOnly)
  if (!dayPart) return null

  const timeParts = parseParts(timeOnly)
  return toLocalDate({ date: dayPart.date, minute: timeParts ? timeParts.minute : 0 })
}

export interface ScheduleMoment {
  start: Date
  end: Date
  /** 是否落库成纯日期（后端 precision 1 / all_day），此时时刻无意义 */
  allDay: boolean
  /** 是否时间点（type 1）——结束等于开始 */
  point: boolean
}

/**
 * 日程在页面上的真实起止。
 *
 * 回退顺序（后端 create 后 startDate / startAt / endAt 均可能为 null，只有 startTime / endTime 有值）：
 *   ① startAt 是完整时刻 → 直接用它；
 *   ② 否则日期依次取 startDate → startAt 的前 10 位 → startTime 的日期段；
 *   ③ 时刻取 startTime 的时分，没有就 00:00；
 *   ④ 三层都拿不到日期 → 返回 null，调用方显示「未定日期」，绝不猜今天。
 */
export function resolveScheduleMoment(schedule: ScheduleVO): ScheduleMoment | null {
  const start = resolve(schedule.startAt, schedule.startDate, schedule.startTime)
  if (!start) return null
  const point = schedule.type === 1
  const end = point ? start : (resolve(schedule.endAt, schedule.endDate, schedule.endTime) ?? start)
  return {
    start,
    end: end > start ? end : start,
    // 后端的 allDay / precision 是权威字段；两者都没给时才按「日期串 + 00:00」这条线索兜底
    allDay: schedule.allDay === true || schedule.precision === 1,
    point,
  }
}

/**
 * 「未定日期」：后端返回了记录，但没有任何可用的日期线索。
 * 只 console.warn 一次，不静默丢掉 —— 丢掉会让「共 N 条」和列表对不上。
 */
const warned = new Set<number>()

export function warnUndated(schedule: ScheduleVO): void {
  if (warned.has(schedule.id)) return
  warned.add(schedule.id)
  console.warn(
    `[schedule] 日程 #${schedule.id}「${schedule.name}」缺少日期线索（startDate / startAt 均为空），已列入「未定日期」，不猜测日期。`,
  )
}

/** 纯日期日程横跨几天（至少 1），用于月历贯穿条与「还有几天」这类文案 */
export function scheduleDayCount(schedule: ScheduleVO): number {
  const moment = resolveScheduleMoment(schedule)
  if (!moment) return 0
  const startDay = new Date(moment.start.getFullYear(), moment.start.getMonth(), moment.start.getDate())
  const endDay = new Date(moment.end.getFullYear(), moment.end.getMonth(), moment.end.getDate())
  return Math.round((endDay.getTime() - startDay.getTime()) / 86_400_000) + 1
}