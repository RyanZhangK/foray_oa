/**
 * 考勤阈值档位页的纯函数：分钟 ↔「小时 + 分钟」两段输入、挂靠文案、删除守卫。
 *
 * 为什么单独一个文件：这些换算在列表、抽屉、效果预览三处都要用，
 * 而且它们是唯一决定「1800 怎么变成『30 小时』」的地方 —— 分散写迟早一处 30h、一处 1800。
 * 口径：界面上只出现「X 小时 Y 分钟」（和考勤页的 formatSpan 「Xh Ym」区分：这里是表单语境，写全称）。
 * 契约：docs/dev/threshold-grades-api-contract.md §2.1 / §2.2。
 */
import { RULE_GRADE_LABEL } from '@/api/attendance'
import type { RuleAppliesTo, RuleTargetVO, RuleVO } from '@/api/attendance'

/** 契约：requiredMinutesPerWeek 取值 1 ~ 10080（一分钟 ~ 一周不停） */
export const RULE_MINUTES_MIN = 1
export const RULE_MINUTES_MAX = 10080

/** 档位键 → 中文名；未知键（含空值）原样返回，不猜 */
export function gradeLabel(grade?: string | null): string {
  if (!grade) return '—'
  return RULE_GRADE_LABEL[grade] ?? grade
}

/** 分钟 → 两段输入：1800 → { hours: 30, minutes: 0 }；1830 → { hours: 30, minutes: 30 } */
export function splitMinutes(total: number | null | undefined): { hours: number; minutes: number } {
  const safe = Number.isFinite(total) ? Math.max(Math.round(total as number), 0) : 0
  return { hours: Math.floor(safe / 60), minutes: safe % 60 }
}

/** 两段输入 → 分钟（列表/抽屉共用的收口） */
export function joinMinutes(hours: number | null | undefined, minutes: number | null | undefined): number {
  const h = Number.isFinite(hours) ? Math.max(Math.floor(hours as number), 0) : 0
  const m = Number.isFinite(minutes) ? Math.max(Math.floor(minutes as number), 0) : 0
  return h * 60 + m
}

/**
 * 分钟 → 「30 小时」/「30 小时 30 分钟」/「45 分钟」/「0 分钟」；空值给「—」而不是 0。
 *
 * 为什么分钟不为 0 时单独成句：这里是表单语境，量词必须跟着数值的真实单位走。
 * 旧实现写的是 `if (!hours) return \`${minutes} 小时\``，把 1 分钟读成「1 小时」、45 分钟读成
 * 「45 小时」—— 阈值从 0 改成 1 分钟的档位一上线，这个错就成了页面上的假数字（不是排版问题，是数据错误）。
 */
export function formatRequiredMinutes(total: number | null | undefined): string {
  // 0 是合法阈值（例如长期请假档的 0 分钟），必须显示「0 分钟」，不能退化成空白 /「—」——
  // 「—」留给「真的没有值」（null / 非数字），那是加载中或老接口缺字段的语义，两者不能混。
  if (total === null || total === undefined || !Number.isFinite(total)) return '—'
  const { hours, minutes } = splitMinutes(total)
  if (!hours) return `${minutes} 分钟`
  return minutes ? `${hours} 小时 ${minutes} 分钟` : `${hours} 小时`
}

/**
 * 出勤分钟 → 「28h」「28h 30m」「45m」（预览表里跟阈值并列时更紧凑，不抢衬线标题的字号）。
 *
 * 口径判断：**故意不与 formatRequiredMinutes 合并**。
 * 一是同一行左右两格「出勤 / 阈值」必须等宽可比（28h vs 30h），用「XX 小时」会把右格撑宽；
 * 二是这个 h/m 写法与考勤页 utils/format.ts 的 formatSpan 完全一致 —— 考勤域的时长一直是
 * 「Xh Ym」（设计规则，见 AttendanceView 顶部注释），而阈值配置表单里写全称「X 小时 Y 分钟」。
 * 两条口径各有出处，强行统一反而会让其中一屏跟它的同类数字对不上。
 * 但「分钟不为 0 却写成小时」这种量词错，两边都不许有 —— 这里本来就是 `45m`，是对的。
 */
export function formatWorkedMinutes(total: number | null | undefined): string {
  if (total === null || total === undefined || !Number.isFinite(total)) return '—'
  const { hours, minutes } = splitMinutes(total)
  if (!hours) return `${minutes}m`
  return minutes ? `${hours}h ${minutes}m` : `${hours}h`
}

/** `ALL` / `USER:12` / `DEPT:103` → 人能读的命中依据；认不出的原样返回 */
export function matchedByLabel(matchedBy?: string | null, targetName?: string | null): string {
  if (!matchedBy) return '—'
  if (matchedBy === 'ALL') return '全部范围'
  const [kind, rawId] = matchedBy.split(':')
  if (kind === 'USER') return targetName ? `挂靠到你：${targetName}` : `挂靠到人（#${rawId}）`
  if (kind === 'DEPT') return targetName ? `挂靠到部门：${targetName}` : `挂靠到部门（#${rawId}）`
  return matchedBy
}

/** 挂靠若干项 → 「张三、研发部门」/「张三、李四 等 3 个」；没有挂靠对象时退回适用范围名 */
export function targetSummary(rule: Pick<RuleVO, 'appliesTo' | 'targets'>): string {
  const names = (rule.targets ?? []).map((t) => t.targetName || targetNameFallback(t))
  if (!names.length) return ruleRangeLabel(rule.appliesTo)
  if (names.length <= 2) return names.join('、')
  return `${names.slice(0, 2).join('、')} 等 ${names.length} 个`
}

function targetNameFallback(target: RuleTargetVO): string {
  return target.targetType === 'USER' ? `用户 #${target.targetId}` : `部门 #${target.targetId}`
}

/** 适用范围 → 「全部」/「指定人」/「指定部门」；出现在列表的次要行里 */
export function ruleRangeLabel(appliesTo: RuleAppliesTo | string): string {
  if (appliesTo === 'ALL') return '全部'
  if (appliesTo === 'USERS') return '指定人'
  if (appliesTo === 'DEPTS') return '指定部门'
  return String(appliesTo)
}

/** 契约 §1.1：default + ALL 的档位禁止删除。列表按钮置灰、悬停给原因都读这一个判断 */
export function isUndeletable(rule: Pick<RuleVO, 'grade' | 'appliesTo'>): boolean {
  return rule.grade === 'default' && rule.appliesTo === 'ALL'
}

/** 删除按钮悬停原因（置灰时 title 用它；不靠点了才报错） */
export const UNDELETABLE_REASON = '默认档位覆盖全部人员，删掉后没人有门槛。改阈值请编辑它。'

/** 档位键是否已被占用（前端预检，最终以聚合唯一索引为准）；excludeId = 编辑时排除自己 */
export function isGradeTaken(rules: RuleVO[], grade: string, excludeId?: number): boolean {
  const key = grade.trim()
  if (!key) return false
  return rules.some((rule) => rule.grade === key && rule.id !== excludeId)
}

/** 启用状态 → 文案；status 认不出时按「停用」显示编号，不假装启用 */
export function ruleStatusLabel(status: number): string {
  if (status === 0) return '启用'
  if (status === 1) return '停用'
  return `状态 ${status}`
}

/** 本周一（本地时区）的 `yyyy-MM-dd`，预览面板的默认周 */
export function thisWeekStartIso(now: Date = new Date()): string {
  const d = new Date(now.getFullYear(), now.getMonth(), now.getDate())
  const day = d.getDay()
  d.setDate(d.getDate() + (day === 0 ? -6 : 1 - day))
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}
