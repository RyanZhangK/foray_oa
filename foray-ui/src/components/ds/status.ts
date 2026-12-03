/**
 * 状态 → 系统色语义映射（唯一映射表）
 *
 * 设计规则（design-brief.md §4.2 / R2）：
 *   色相只来自状态，全站只用四种：蓝=进行中，绿=满足或已完成，橙=将到期或待处理，红=失败、驳回、超期。
 *   状态词是中文短词，跟色点一起出现；颜色只是加速识别，不单独承载语义。
 *
 * 用法：StatusDot / StatusTag 传 `tone`；业务页从 VO 字段转出 tone 时用 `scheduleToneOf` 等函数，
 * 不要在页面里散写 `if (status === 4) 'fault'` —— 新增状态统一改这里。
 */
export type StatusTone = 'progress' | 'ok' | 'attention' | 'fault' | 'neutral'

export interface StatusDescriptor {
  tone: StatusTone
  /** 中文状态词（11/12px 小号字），sentence case，不带标点 */
  label: string
}

/** 小号状态文字用的安全字色（合同色在卡片底上 <4.5:1 时的替身，见 design-brief.md §10） */
export const TONE_TEXT_VAR: Record<StatusTone, string> = {
  progress: 'var(--color-on-surface-progress)',
  ok: 'var(--color-on-surface-ok)',
  attention: 'var(--color-on-surface-attention)',
  fault: 'var(--color-on-surface-fault)',
  neutral: 'var(--color-fg-secondary)',
}

/** 状态点用的系统色（大色块/点用合同值本身） */
export const TONE_SIGNAL_VAR: Record<StatusTone, string> = {
  progress: 'var(--color-state-progress)',
  ok: 'var(--color-state-ok)',
  attention: 'var(--color-state-attention)',
  fault: 'var(--color-state-fault)',
  neutral: 'var(--color-fg-disabled)',
}

/** 小标签底色（--foray-fill-*-7，由主题层定义；neutral 用通用填充） */
export const TONE_FILL_VAR: Record<StatusTone, string> = {
  progress: 'var(--foray-fill-primary-7)',
  ok: 'var(--foray-fill-success-7)',
  attention: 'var(--foray-fill-warning-7)',
  fault: 'var(--foray-fill-danger-7)',
  neutral: 'var(--color-surface-raised)',
}

/**
 * 日程显示态
 * 后端 ForayScheduleRespVO.displayStatus 是中文派生态字符串；status=2 是落库的"已取消"。
 * 措辞（语义分家，见 utils/format.ts 头注释）：日程用「将到期 / 已超期」，不用"已过期"。
 */
export function scheduleToneOf(input: { status?: number; displayStatus?: string }): StatusDescriptor {
  if (input.status === 2 || input.displayStatus?.includes('取消')) return { tone: 'neutral', label: '已取消' }
  const d = input.displayStatus ?? ''
  if (d.includes('进行')) return { tone: 'progress', label: '进行中' }
  if (d.includes('将到期') || d.includes('即将') || d.includes('到期'))
    return { tone: 'attention', label: '将到期' }
  if (d.includes('完成')) return { tone: 'ok', label: '已完成' }
  if (d.includes('超期') || d.includes('逾期') || d.includes('过期'))
    return { tone: 'fault', label: '已超期' }
  if (d.includes('未开始') || d.includes('待')) return { tone: 'progress', label: '未开始' }
  return { tone: 'neutral', label: d || '未开始' }
}

/**
 * 周工时（首页工时格 / 考勤页共用）
 *
 * 门槛来自后端 requiredMinutesPerWeek（默认 30h）；"未达标"分两种：
 *   - 距门槛还有 ≤20% 的余量 → 橙「还差 xh」，属于"本周还有机会"
 *   - 差得更多但周还没结束 → 照样橙（本周可补），已结算且未达标 → 红
 * 这些分支只决定颜色，文案统一为「还差 3.5h」由调用方拼日期。
 */
export const ATTENTION_RATIO = 0.8

export function weekToneOf(input: {
  workedMinutes: number
  requiredMinutes: number
  /** 是否已结算（closed=true 且未达标 → 红） */
  settled?: boolean
  metRequired?: boolean
}): StatusDescriptor {
  const { workedMinutes, requiredMinutes } = input
  const met = input.metRequired ?? workedMinutes > requiredMinutes
  if (met) return { tone: 'ok', label: '已达标' }
  const remaining = Math.max(requiredMinutes - workedMinutes, 0)
  if (input.settled) return { tone: 'fault', label: '未达标' }
  return { tone: 'attention', label: remaining > 0 ? `还差 ${roundHours(remaining)}h` : '未达标' }
}

/** 分钟 → 0.5h 进位的好看显示（3.25h → 3.3h，1.01h → 1h） */
export function roundHours(minutes: number): string {
  const hours = minutes / 60
  if (hours >= 10) return hours.toFixed(0)
  const rounded = Math.round(hours * 10) / 10
  return Number.isInteger(rounded) ? String(rounded) : rounded.toFixed(1)
}

/** 采购业务状态（ProcurementBusinessStatusEnum 0–7） */
const PROCUREMENT_STATUS: Record<number, StatusDescriptor> = {
  0: { tone: 'neutral', label: '草稿' },
  1: { tone: 'progress', label: '已提交' },
  2: { tone: 'progress', label: '审批中' },
  3: { tone: 'ok', label: '已审批' }, // 后端 ProcurementBusinessStatusEnum.APPROVED
  4: { tone: 'fault', label: '已驳回' },
  5: { tone: 'neutral', label: '已取消' },
  6: { tone: 'ok', label: '已采购' },
  7: { tone: 'neutral', label: '已关闭' },
}

export function procurementToneOf(businessStatus?: number): StatusDescriptor {
  return PROCUREMENT_STATUS[businessStatus ?? -1] ?? { tone: 'neutral', label: '未知状态' }
}

/** 考勤日：正常 / 异常（未闭合打卡）/ 请假 / 缺勤 */
export function attendanceDayToneOf(day: {
  anomalySessions?: number
  onLeave?: boolean
  workedHours?: number
}): StatusDescriptor {
  if (day.onLeave) return { tone: 'neutral', label: '请假' }
  if ((day.anomalySessions ?? 0) > 0) return { tone: 'attention', label: '打卡异常' }
  if (!day.workedHours) return { tone: 'neutral', label: '未打卡' }
  return { tone: 'ok', label: '正常' }
}

/** 通用：把后端给的数字状态或字符串状态收敛成 descriptor（页面骨架阶段的兜底） */
export function genericToneOf(value: number | string | undefined, fallbackLabel = '—'): StatusDescriptor {
  if (typeof value === 'number') return procurementToneOf(value)
  if (!value) return { tone: 'neutral', label: fallbackLabel }
  if (value.includes('驳回') || value.includes('失败')) return { tone: 'fault', label: value }
  if (value.includes('通过') || value.includes('完成') || value.includes('达标'))
    return { tone: 'ok', label: value }
  if (value.includes('进行') || value.includes('审批中')) return { tone: 'progress', label: value }
  if (value.includes('到') || value.includes('待')) return { tone: 'attention', label: value }
  return { tone: 'neutral', label: value }
}
