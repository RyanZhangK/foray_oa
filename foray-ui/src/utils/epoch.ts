/**
 * 时间字段归一化（兼容「毫秒数字」与「yyyy-MM-dd HH:mm:ss 字符串」两种形态）
 *
 * 背景：同一个后端里时间序列化并不统一 ——
 *   - 采购 application 的 createTime 走 @JsonFormat，是 "2027-01-01 10:00:00" 字符串；
 *   - yudao BPM 的 task / process-instance 没加 @JsonFormat，LocalDateTime 被序列化成 **毫秒数字**（如 1796306142000）；
 *   - 后端正处于序列化修复期，同一字段在修复前后可能是两种形态中的任意一种。
 * 所以页面上任何「排序 / 计算等待时长 / 显示」都必须先过这里的 normalizeTime，
 * 绝不直接对字段做 `.localeCompare()` 或 `new Date(string)` —— 那会在数字形态下得到 NaN。
 *
 * 只做本地时间语义（与 format.ts 的 toDate 同口径）：数字按本地时间的毫秒时间戳处理，
 * 字符串 "yyyy-MM-dd HH:mm:ss" 当本地时间解析，不做 UTC 偏移。
 */

/** 可被归一化的原始值：毫秒数 / 秒数（10 位）/ 数字字符串 / 日期时间字符串 / Date */
export type RawTime = string | number | Date | null | undefined

/**
 * 归一化成毫秒时间戳；无法解析返回 null（调用方据此显示「—」，绝不产出 NaN）。
 *
 * - 数字：>= 1e11 视为毫秒，否则（10 位秒级）乘 1000；
 * - 纯数字字符串："1796306142000" / "1796306142" 按数字处理（而不是被 Date 当成年份）；
 * - 其它字符串：交给 Date 解析（兼容 "yyyy-MM-dd HH:mm:ss"、"yyyy-MM-ddTHH:mm:ssZ" 等）。
 */
export function toEpochMs(value: RawTime): number | null {
  if (value === null || value === undefined || value === '') return null
  if (value instanceof Date) {
    const t = value.getTime()
    return Number.isNaN(t) ? null : t
  }
  if (typeof value === 'number') return normalizeNumeric(value)
  const text = value.trim()
  if (!text) return null
  if (/^\d{10,13}$/.test(text)) return normalizeNumeric(Number(text))
  const ms = new Date(text.replace(' ', 'T')).getTime()
  return Number.isNaN(ms) ? null : ms
}

function normalizeNumeric(value: number): number | null {
  if (!Number.isFinite(value) || value <= 0) return null
  // 10 位是秒级时间戳（2001–2286 年之间），13 位是毫秒级
  return value < 1e11 ? Math.round(value * 1000) : Math.round(value)
}

/**
 * 排序用：两个字段「数字 vs 字符串」混排时也能得到正确先后。
 * 无法解析的一律排到后面（升序时），不会因为 NaN 比较结果随机。
 */
export function compareTime(a: RawTime, b: RawTime): number {
  const ta = toEpochMs(a)
  const tb = toEpochMs(b)
  if (ta === null && tb === null) return 0
  if (ta === null) return 1
  if (tb === null) return -1
  return ta - tb
}

const pad = (n: number) => String(n).padStart(2, '0')

/**
 * 毫秒时间戳 → "YYYY-MM-DD HH:mm:ss"（本地时间）；无法解析返回 ''。
 * 给审批轨迹这类直接在界面展示后端原始时间的地方用。
 */
export function formatEpochDateTime(ms: RawTime): string {
  const t = toEpochMs(ms)
  if (t === null) return ''
  const d = new Date(t)
  return (
    `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ` +
    `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
  )
}