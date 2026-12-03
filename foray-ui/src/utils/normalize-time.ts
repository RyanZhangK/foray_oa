/**
 * 后端时间字段的统一样式（首页概览用）
 *
 * 为什么单独一份：同一个字段在不同接口 / 不同版本里可能是三种形态 ——
 *   - "2026-12-02 11:32:48"（LocalDateTime + @JsonFormat，foray 模块的默认形态）
 *   - "2026-12-04T09:00:00"（ISO，数组参数与部分 yudao 接口）
 *   - 1796306142000（毫秒数字；yudao 的 Jackson 把 Date 写成时间戳，如 procurement.createTime）
 * 页面拿到的任何日期都先过 normalize*，再交给 format.ts 的 toDate/format*，
 * 这样「NaN / Invalid Date / 空白」只可能出现在后端真没给值时，且一律显示「时间未知」而不是乱填。
 */

/** 后端时间原值：串、数字（毫秒）、Date、空 */
export type RawTime = string | number | Date | null | undefined

/** 规范化后：`YYYY-MM-DDTHH:mm:ss`（本地时区、无毫秒）；无法解析返回空串 */
export function normalizeDateTime(value: RawTime): string {
  const d = parseRaw(value)
  if (!d) return ''
  return `${isoDateOf(d)}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

/** 规范化后：`YYYY-MM-DD`（本地时区）；无法解析返回空串 */
export function normalizeDate(value: RawTime): string {
  if (typeof value === 'string') {
    const trimmed = value.trim()
    // 纯日期直接回填：不经过 Date，免得被时区推成前一天
    if (/^\d{4}-\d{2}-\d{2}$/.test(trimmed)) return trimmed
  }
  const d = parseRaw(value)
  return d ? isoDateOf(d) : ''
}

/** 用户名兜底：后端没给昵称时显示 `用户#id`，绝不显示假名 */
export function userPlaceholder(id: number | string | null | undefined): string {
  return id === null || id === undefined || id === '' ? '未知成员' : `用户#${id}`
}

function parseRaw(value: RawTime): Date | null {
  if (value === null || value === undefined || value === '') return null
  if (value instanceof Date) return Number.isNaN(value.getTime()) ? null : value
  if (typeof value === 'number') {
    // 秒级时间戳（10 位）也吃下：yudao 默认是毫秒，但别让一个 /1000 的差异变成 1970 年
    const ms = value < 1e12 ? value * 1000 : value
    const d = new Date(ms)
    return Number.isNaN(d.getTime()) ? null : d
  }
  const trimmed = value.trim()
  if (/^\d+$/.test(trimmed)) return parseRaw(Number(trimmed))
  // "2026-12-02 11:32:48" 当作本地时刻；"…Z" / "…+08:00" 交给 Date 自己按偏移解析
  const isoish = trimmed.replace(' ', 'T')
  const d = new Date(isoish)
  return Number.isNaN(d.getTime()) ? null : d
}

function isoDateOf(d: Date): string {
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

function pad(n: number): string {
  return String(n).padStart(2, '0')
}