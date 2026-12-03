/**
 * 考勤（foray-attendance）
 * 路径与字段对齐 ForayAttendanceWeekController / ForayAttendanceWeekRespVO / ForayAttendanceDutyController。
 *
 * 周结算是"严格大于 30h 才达标"（backend.md），门槛来自 requiredMinutesPerWeek；
 * 前端不写死 30，只把 80% 当作"将近"的视觉阈值（ATTENTION_RATIO，见 design-brief.md §3）。
 *
 * 时间入参一律发 ISO（`YYYY-MM-DD` / `YYYY-MM-DDTHH:mm:ss`）：
 * 后端 `@JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)` 只认空格分隔，
 * 数组参数（`LocalDateTime[]`）上的 `@JsonFormat` 不生效、走 ISO 解析，所以 ISO 是唯一两边都安全的口径。
 * 不要用 utils/format.ts 的 toLocalDateTime()（空格格式）拼查询参数。
 */
import { get, post } from './request'
import type { PageResult } from './schedule'

export interface AttendanceDayVO {
  workDate: string
  /** 1–7 = 周一…周日 */
  weekday: number
  /** 后端 BigDecimal；JSON 里实测是 number（"1.5000" 这种字符串在类型层也放行） */
  workedHours: number
  /** 只存在于前端演示数据（src/mock/attendance.ts）：mock 用分钟表达当日时长 */
  workedMinutes?: number
  /** 未闭合的打卡段数（异常日） */
  anomalySessions?: number
  firstCheckInAt?: string | null
  lastCheckOutAt?: string | null
  onLeave?: boolean
}

/** 打卡类型：1 签到 / 2 签退（foray_attendance_punch.punch_type） */
export type PunchType = 1 | 2
/** 打卡状态：0 正常 / 1 已作废（更正后原记录不再参与核算） */
export type PunchStatus = 0 | 1
/** 打卡来源：1 Web / 2 移动端 / 3 更正 / 4 导入 */
export type PunchSource = 1 | 2 | 3 | 4
/** 请假类型：1 事假 / 2 病假 / 3 公假 / 4 其他（foray_attendance_leave.leave_kind） */
export type LeaveKind = 1 | 2 | 3 | 4
/** 结算来源：1 定时任务 / 2 手动（weekly_summary.settlement_source） */
export type SettlementSource = 1 | 2

export const LEAVE_KIND_LABEL: Record<LeaveKind, string> = {
  1: '事假',
  2: '病假',
  3: '公假',
  4: '其他',
}

export const SETTLEMENT_SOURCE_LABEL: Record<SettlementSource, string> = {
  1: '定时任务',
  2: '手动结算',
}

export const PUNCH_TYPE_LABEL: Record<PunchType, string> = {
  1: '签到',
  2: '签退',
}

/** 打卡来源说明：更正记录要能看出来「这条是补的，原来那条已被替换」 */
export const PUNCH_SOURCE_LABEL: Record<PunchSource, string> = {
  1: '网页打卡',
  2: '移动端',
  3: '更正记录',
  4: '导入',
}

export interface AttendanceWeekVO {
  userId: number
  weekStartDate: string
  weekEndDate: string
  /** settled=false 表示实时预览（结算失败降级），不是快照；/versions 的历史元素里是 null */
  settled: boolean | null
  /** 结算快照编号（weekly_summary.id）；/versions 的历史元素里是 null */
  summaryId?: number | null
  calculationVersion?: number
  workedHours: number
  workedMinutes?: number
  requiredMinutesPerWeek?: number
  requiredHours?: number | null
  /** 是否达标（整周请假记为达标） */
  metRequired: boolean
  onLeave?: boolean
  leaveDays?: number
  anomalyDays?: number
  /** 打卡集合指纹：变了才会有新版本 */
  punchFingerprint?: string
  settledAt?: string | null
  /** 1 定时任务 / 2 手动 */
  settlementSource?: SettlementSource
  days?: AttendanceDayVO[] | null
  leaveDates?: string[] | null
  dutyUserIds?: number[] | null
}

/** `/duty/list`：某天的值日结果（按日期优先，没有才回落同星期的长期规则） */
export interface AttendanceDutyDayVO {
  dutyDate: string
  /** 1 按日期排班 / 2 按星期长期规则 / null 这天没人值日 */
  mode?: number | null
  userIds: number[]
}

/** `/duty/page` 的一行（按日期或按星期登记，一人一行，foray_attendance_duty） */
export interface AttendanceDutyVO {
  id: number
  dutyDate?: string | null
  /** 1–7 = 周一…周日 */
  weekday?: number | null
  userId: number
  nickname?: string | null
  sort?: number | null
  remark?: string | null
  createTime?: string
}

export function getMyWeekApi(weekStart?: string) {
  return get<AttendanceWeekVO>('/foray/attendance/week/my', weekStart ? { weekStart } : undefined)
}

export function getWeekPageApi(params: {
  pageNo: number
  pageSize: number
  weekStartDate?: string[]
  metRequired?: boolean
}) {
  return get<PageResult<AttendanceWeekVO>>('/foray/attendance/week/page', { ...params })
}

/**
 * 某人某周的全部结算版本（追溯用，后端按版本号**倒序**返回，新的在前）。
 * 语义：结算是「追加版本」而不是覆盖 —— 指纹没变不涨版本，变了一次就留一条。
 * 后端当前返回裸数组（ForayAttendanceWeekRespVO 列表，settledAt/requiredHours 为 null）。
 */
export function getWeekVersionsApi(userId: number, weekStart: string) {
  return get<AttendanceWeekVO[]>('/foray/attendance/week/versions', { userId, weekStart })
}

/** 打卡记录（本人）：status 0 正常 / 1 已作废，作废的原记录仍会返回，靠 status 区分 */
export interface AttendancePunchVO {
  id: number
  userId: number
  punchTime: string
  punchType: PunchType
  source?: PunchSource | number
  clientRequestId?: string
  correctedFromId?: number | null
  correctionNote?: string | null
  status: PunchStatus
  createTime: string
}

export interface PunchPageParams {
  pageNo: number
  pageSize: number
  /** ISO 本地时刻，后端是 LocalDateTime[]（左闭右闭） */
  punchTime?: string[]
  punchType?: PunchType
  status?: PunchStatus
}

export function getMyPunchPageApi(params: PunchPageParams) {
  return get<PageResult<AttendancePunchVO>>('/foray/attendance/punch/my-page', { ...params })
}

/** 新增打卡（补录也走这里）：clientRequestId 幂等，重放只返回同一条记录的 id */
export interface PunchCreateReqVO {
  punchType: PunchType
  clientRequestId: string
  /** 1 Web / 2 移动端 */
  source?: 1 | 2
  deviceId?: string
}

export function punchApi(data: PunchCreateReqVO) {
  return post<number>('/foray/attendance/punch', data)
}

/** 更正已有打卡（追加一条 source=3 的记录并作废原记录），返回新记录 id */
export interface PunchCorrectReqVO {
  /** ISO 本地时刻；不能在未来，不能落到更早的一周 */
  newPunchTime: string
  /** 1 签到 / 2 签退；不传沿用原值（后端 VO 标了 @NotNull，前端一律显式传） */
  newPunchType?: PunchType
  /** 更正原因，必填 ≤255 */
  reason: string
}

export function correctPunchApi(id: number, data: PunchCorrectReqVO) {
  return post<number>(`/foray/attendance/punch/${id}/correction`, data)
}

/** 请假登记（一天一行，后端按日期区间展开） */
export interface AttendanceLeaveVO {
  id: number
  userId: number
  leaveDate: string
  leaveKind: LeaveKind
  reason?: string | null
  createTime: string
}

export interface LeavePageParams {
  pageNo: number
  pageSize: number
  /** ISO 日期 `YYYY-MM-DD`，后端是 LocalDate[] */
  leaveDate?: string[]
  leaveKind?: LeaveKind
}

export function getMyLeavePageApi(params: LeavePageParams) {
  return get<PageResult<AttendanceLeaveVO>>('/foray/attendance/leave/my-page', { ...params })
}

/** 请假申请：只能给自己请，后端把区间展开成一天一行；返回实际新增天数 */
export interface LeaveCreateReqVO {
  startDate: string
  endDate?: string
  leaveKind: LeaveKind
  reason?: string
}

export function createLeaveApi(data: LeaveCreateReqVO) {
  return post<number>('/foray/attendance/leave', data)
}

/** 某天的值日（不传 dutyDate = 后端按北京时间今天） */
export function getDutyOfDayApi(dutyDate?: string) {
  return get<AttendanceDutyDayVO>('/foray/attendance/duty/list', dutyDate ? { dutyDate } : undefined)
}

export interface DutyPageParams {
  pageNo: number
  pageSize: number
  /** ISO 日期区间 `YYYY-MM-DD`（LocalDate[]，两端都含） */
  dutyDate?: string[]
  /** 1–7 = 周一…周日 */
  weekday?: number
  userId?: number
}

export function getDutyPageApi(params: DutyPageParams) {
  return get<PageResult<AttendanceDutyVO>>('/foray/attendance/duty/page', { ...params })
}

/** 值日登记：dutyDate 与 weekday 二选一；返回实际新增人数 */
export interface DutyCreateReqVO {
  dutyDate?: string
  weekday?: number
  userIds: number[]
  remark?: string
}

export function createDutyApi(data: DutyCreateReqVO) {
  return post<number>('/foray/attendance/duty', data)
}