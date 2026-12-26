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
import { del, get, post, put } from './request'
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
/** 请假类型：1 事假 / 2 病假 / 3 公出 / 4 其他（foray_attendance_leave.leave_kind） */
export type LeaveKind = 1 | 2 | 3 | 4
/** 结算来源：1 定时任务 / 2 手动（weekly_summary.settlement_source） */
export type SettlementSource = 1 | 2

export const LEAVE_KIND_LABEL: Record<LeaveKind, string> = {
  1: '事假',
  2: '病假',
  3: '公出',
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
  actualMinutes?: number
  effectiveMinutes?: number
  targetMinutes?: number
  gapMinutes?: number
  qualified?: boolean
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
  /** 已折算的实际阈值（分钟）；请假折算之后的值 */
  requiredMinutesPerWeek?: number
  requiredHours?: number | null
  /* ── 阈值档位的附加字段（契约 §3）。老后端 / 历史版本里没有这些字段，一律可选； */
  /*    没有就不猜档位名，只显示「本周要求 X」。 */
  /** 本周命中档位键：default / rookie / manager / long_leave，未知键原样显示 */
  grade?: string | null
  /** 命中依据：`ALL` / `USER:12` / `DEPT:103`；迁移前的历史行为 null（未记录，不猜） */
  matchedBy?: string | null
  /** 达标判定口径：`gte`（大于等于，当前）/ `gt`（严格大于，已废弃）；未记录为 null */
  caliber?: string | null
  /** 口径的展示文案，与 caliber 成对出现（`大于等于` / `严格大于（已废弃）`）；未记录为 null */
  caliberDesc?: string | null
  /** 档位原值（未按请假折算，分钟） */
  baseRequiredMinutes?: number | null
  /** 本周落在周一~周五的请假天数 */
  leaveWorkdays?: number | null
  /** 命中的档位编号，兜底时为 0 */
  ruleId?: number | null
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
/* ── 考勤阈值档位（foray:attendance:rule） ───────────────────────────────
 * 契约：docs/dev/threshold-grades-api-contract.md（冻结版，字段名逐字对齐）。
 * 阈值一律以「分钟」进出：界面上给的是「小时 + 分钟」两个输入框，折算成分钟发给后端，
 * 不让用户自己算 1800。计算函数见 views/attendance/rule/helpers.ts。
 * 接口尚未上线时，request.ts 会把「请求地址不存在 / 无权限」原样抛出来；
 * 页面负责显示错误态 —— 这里不做任何假数据兜底。
 */

/** 档位键：稳定英文标识。未知键（后端以后新增）原样显示，不猜中文名 */
export type RuleGrade = string
/** 适用范围：全部 / 指定人 / 指定部门 */
export type RuleAppliesTo = 'ALL' | 'USERS' | 'DEPTS'
/** 挂靠对象类型 */
export type RuleTargetType = 'USER' | 'DEPT'

/** 档位键 → 中文名（未知键回落到原始值） */
export const RULE_GRADE_LABEL: Record<string, string> = {
  default: '默认档',
  rookie: '新队员',
  manager: '管理',
  long_leave: '长期请假',
}

export const RULE_APPLIES_TO_LABEL: Record<RuleAppliesTo, string> = {
  ALL: '全部',
  USERS: '指定人',
  DEPTS: '指定部门',
}

/** RuleRespVO.targets 的元素：targetName 由后端查好，前端直接显示，不再二次查人 */
export interface RuleTargetVO {
  targetType: RuleTargetType
  targetId: number
  /** 仅回显用；保存时不传（传了后端也忽略） */
  targetName?: string
}

/** GET /foray/attendance/rule/list 的数组元素 */
export interface RuleVO {
  id: number
  name: string
  grade: RuleGrade
  /** 分钟，1 ~ 10080 */
  requiredMinutesPerWeek: number
  /** 仅回显用 = 分钟 / 60，保留 4 位小数 */
  requiredHours: number
  appliesTo: RuleAppliesTo
  /** 大者优先 */
  priority: number
  /** 0 启用 / 1 停用 */
  status: number
  remark?: string | null
  createTime: string
  /** appliesTo='ALL' 时为空数组（契约要求，不是 null） */
  targets: RuleTargetVO[]
}

/**
 * POST / PUT 的请求体；id 只在 PUT 时填。
 *
 * `remark` 用 `string | null` 与 `RuleVO.remark` 对齐：PUT 是全量覆盖，后端 `updateRule`
 * 直接把 `reqVO.getRemark()` 写进 DO，而 MyBatis-Plus 默认的 NOT_NULL 更新策略会**跳过 null 字段**——
 * 也就是说「省略 remark」并不会把备注清空，只会让库里那句旧备注悄悄留着。
 * 「清空备注」只能靠显式传 `null` 表达（空串也能落库，但 null 与 RuleVO 的「没有备注」语义一致），
 * 所以调用方不能因为值是 falsy 就把这个键丢掉，见 RuleDrawer.buildPayload。
 */
export interface RuleSaveVO {
  id?: number
  name: string
  grade: RuleGrade
  requiredMinutesPerWeek: number
  appliesTo: RuleAppliesTo
  priority: number
  status: number
  remark?: string | null
  /** 只传 targetType + targetId；appliesTo='ALL' 时必须为空数组 */
  targets: Array<Pick<RuleTargetVO, 'targetType' | 'targetId'>>
}

/** 效果预览的一行（某人在某周按当前档位算出来的结论） */
export interface EffectPreviewRowVO {
  userId: number
  nickname: string
  deptId?: number | null
  deptName?: string | null
  /** 命中档位键 */
  grade: RuleGrade
  /** `ALL` / `USER:12` / `DEPT:103` —— 如实反映命中依据 */
  matchedBy: string
  /** 折算后的实际阈值 */
  requiredMinutes: number
  /** 档位原值（未折算） */
  baseRequiredMinutes: number
  /** 本周落在周一~周五的请假天数 */
  leaveWorkdays: number
  /** 本周已出勤分钟 */
  workedMinutes: number
  /** 按库里**现在**的档位配置（含请假折算）算出来的结论 */
  metRequired: boolean
  /**
   * 这一周**已结算快照**里的结论，用来和 metRequired 对照。
   * **未结算时为 null —— 不是 false**（false 表示快照里「未达标」，与「没有快照」是两回事）。
   * 后端字段仍在调整中（可能改名），前端所有读取都做了类型收窄，字段缺席时按「无快照」处理。
   */
  metRequiredBefore?: boolean | null
}

/** GET /foray/attendance/rule/effect-preview 的响应 */
export interface EffectPreviewVO {
  /** 归一化后的周一（传进来的日期会被归到当周周一） */
  weekStartDate: string
  rows: EffectPreviewRowVO[]
  summary: {
    /** 参与预览的人数 */
    total: number
    /** 出勤分钟 >= 1800 的人数（参照数字，不是「按档位达标的人数」） */
    metAbove1800: number
    /**
     * 「现配置结论」与「已结算快照结论」不同的人数。
     * **不含「改前 vs 改后」的语义**：预览接口读的就是库里现有配置，它并不知道用户还没保存的改动。
     * 没有对照基准时这个数字没有意义，页面据此不渲染它（见 baselineAvailable）。
     */
    changedFromCurrent: number
    /**
     * 这一周有没有对照基准（已结算快照）。
     *
     * 后端正在补这个字段（并行进行）。**在前端看来它的缺席本身就是信息**：
     * 老版本接口不返回它 → 页面回落到「逐行 metRequiredBefore 是否为布尔值」推导，并且
     * 绝不用 `changedFromCurrent > 0` 反推「有没有基准」——那会把「有基准、只是没人变」误判成没有基准。
     */
    baselineAvailable?: boolean
  }
}

export function getRuleListApi() {
  return get<RuleVO[]>('/foray/attendance/rule/list')
}

/** 新建档位：返回新 id */
export function createRuleApi(data: RuleSaveVO) {
  return post<number>('/foray/attendance/rule', data)
}

/** 修改档位：全量覆盖，targets 传空数组 = 清空挂靠 */
export function updateRuleApi(data: RuleSaveVO) {
  return put<boolean>('/foray/attendance/rule', data)
}

/** 删除档位：grade='default' && appliesTo='ALL' 的档位后端拒绝删除，前端要提前置灰 */
export function deleteRuleApi(id: number) {
  return del<boolean>('/foray/attendance/rule', { id })
}

/** 效果预览：weekStart `yyyy-MM-dd`，不传 = 本周；返回的是归一化到周一的周 */
export function getRuleEffectPreviewApi(weekStart: string) {
  return get<EffectPreviewVO>('/foray/attendance/rule/effect-preview', { weekStart })
}

/* -------------------------------------------------------------------------- */
/* 热力图与日详情（A2 契约 §6 / §2 / §4）                                      */
/* -------------------------------------------------------------------------- */

/** 日状态：与后端 ForayAttendanceHeatmapService.dayMetrics 的枚举一致 */
export type HeatmapStatus =
  | 'PRESENT'
  | 'LEAVE'
  | 'EXCEPTION'
  | 'REST_DAY'
  | 'NO_DATA'
  | 'NOT_JOINED'
  | 'LEFT'
  | 'FUTURE'

/** 日数据来源：SETTLED=可用周快照，REALTIME=实时计算，NONE=掩码日/无数据 */
export type HeatmapDataSource = 'SETTLED' | 'REALTIME' | 'NONE'

/** 成员身份（契约 §3.3）：status 按 today 判定；joinedAt/leftAt 为成员业务日期 */
export interface HeatmapMembership {
  status: 'ACTIVE' | 'LEFT' | 'NOT_JOINED' | 'UNKNOWN'
  joinedAt: string | null
  leftAt: string | null
  source: 'AUDIT' | 'CURRENT_ONLY' | 'UNAVAILABLE'
}

/** 因快照不可用而降级的已结束周（契约 §2.4） */
export interface HeatmapDegradedWeek {
  weekStartDate: string
  reason: string
  calculationVersion?: number | null
  settledWorkedMinutes?: number | null
  realtimeEffectiveSeconds?: number | null
}

/** 数据质量：降级周 + 当前实时值与已结算快照不一致的日期（契约 §2.4） */
export interface HeatmapDataQuality {
  degradedWeeks: HeatmapDegradedWeek[]
  realtimeDiffDates: string[]
}

export interface HeatmapSummary {
  attendanceDays: number
  effectiveSeconds: number
  effectiveMinutes: number
  actualMinutes: number
  currentStreak: number
  currentStreakEndDate: string | null
  longestStreak: number
  averageDailyMinutes: number
  qualifiedWeeks: number
  settledWeeks: number
  unsettledWeeks: number
  unfinishedWeeks: number
  leaveDays: number
  /** 今天所在自然月 yyyy-MM；月统计基于 [本月1日, today]，与所选范围无关 */
  month: string
  monthAttendanceDays: number
  monthEffectiveSeconds: number
  monthEffectiveMinutes: number
}

export interface HeatmapDayItem {
  date: string
  /** 1–7 = 周一…周日 */
  weekday: number
  actualMinutes: number
  effectiveMinutes: number
  effectiveSeconds: number
  /** 0=0 分钟，1=1–119，2=120–239，3=240–359，4=≥360 */
  level: 0 | 1 | 2 | 3 | 4
  punchCount: number
  status: HeatmapStatus
  hasLeave: boolean
  hasCorrection: boolean
  hasException: boolean
  restDay: boolean
  settled: boolean
  dataSource: HeatmapDataSource
  firstCheckInAt: string | null
  lastCheckOutAt: string | null
  realtimeEffectiveSeconds: number | null
  /** 仅 SETTLED 日有值：当前实时计算结果是否等于快照 */
  reconciled: boolean | null
}

export interface HeatmapRespVO {
  startDate: string
  endDate: string
  today: string
  timezone: string
  userId: number
  dataSource: HeatmapDataSource
  membership: HeatmapMembership
  dataQuality: HeatmapDataQuality
  summary: HeatmapSummary
  days: HeatmapDayItem[]
}

/** 日详情里目标周的信息（契约 §4.2） */
export interface HeatmapWeekInfo {
  weekStartDate: string
  weekEndDate: string
  settled: boolean
  dataSource: 'SETTLED' | 'REALTIME'
  calculationVersion: number | null
  settledAt: string | null
}

export interface HeatmapPunch {
  id: number
  punchTime: string
  punchType: PunchType
  source: PunchSource
  /** 0 正常 / 1 已作废（日详情返回全部状态） */
  status: PunchStatus
  correctedFromId: number | null
  correctionNote: string | null
}

export interface HeatmapSession {
  checkInAt: string | null
  checkOutAt: string | null
  state: 'VALID' | 'OPEN' | 'ORPHAN' | 'INVALID'
  durationSeconds: number
  startAt: string | null
  endAt: string | null
  attributedSeconds: number
}

export interface HeatmapLeave {
  id: number
  leaveDate: string
  leaveKind: number
  reason: string | null
}

export interface HeatmapCorrection {
  id: number
  punchTime: string
  punchType: PunchType
  /** PENDING / APPROVED / REJECTED / CANCELED（后端为字符串） */
  status: string
  reason: string | null
  originalPunchId: number | null
  createdAt: string | null
}

export interface HeatmapExceptionEntry {
  type: 'MISSING_CHECKOUT' | 'ORPHAN_CHECK_OUT'
  counted: boolean
  checkInAt?: string | null
  checkOutAt?: string | null
}

export interface HeatmapExceptionRef {
  type: string
  handleType: 'CORRECTION'
  refId: number | null
}

export interface HeatmapDayRespVO {
  userId: number
  date: string
  weekday: number
  today: string
  timezone: string
  status: HeatmapStatus
  dataSource: HeatmapDataSource
  level: 0 | 1 | 2 | 3 | 4
  calculationVersion: number | null
  actualMinutes: number
  effectiveMinutes: number
  effectiveSeconds: number
  realtimeEffectiveSeconds: number | null
  reconciled: boolean | null
  punchCount: number
  hasLeave: boolean
  hasCorrection: boolean
  hasException: boolean
  restDay: boolean
  settled: boolean
  firstCheckInAt: string | null
  lastCheckOutAt: string | null
  week: HeatmapWeekInfo
  membership: HeatmapMembership
  punches: HeatmapPunch[]
  sessions: HeatmapSession[]
  leaves: HeatmapLeave[]
  corrections: HeatmapCorrection[]
  exceptions: HeatmapExceptionEntry[]
  /** 异常处理入口：refId 为当日 PENDING 补卡的 id；无计入异常时为 null */
  exception: HeatmapExceptionRef | null
}

/** 成员选择器项（仅身份/组织，不含任何工时字段；不提供排名） */
export interface HeatmapMember {
  userId: number
  nickname: string
  deptId: number | null
  deptName: string | null
  /** 0 启用 / 1 停用（含已离队，供查看历史） */
  userStatus: number
  self: boolean
}

/** 本人热力图；不传日期 = 后端默认近 365 天；startDate/endDate 必须成对 */
export function getMyHeatmapApi(params: { startDate?: string; endDate?: string } = {}) {
  return get<HeatmapRespVO>('/foray/attendance/heatmap/my', params)
}

/** 指定成员热力图（本人视图同样可用，但服务端仍按权限与组织范围校验） */
export function getUserHeatmapApi(params: { userId: number; startDate?: string; endDate?: string }) {
  return get<HeatmapRespVO>('/foray/attendance/heatmap/user', params)
}

/** 日详情：userId 缺省 = 当前登录人 */
export function getHeatmapDayApi(params: { date: string; userId?: number }) {
  return get<HeatmapDayRespVO>('/foray/attendance/day/detail', params)
}

/** 成员选择器可选对象：服务端已按「考勤能力 ∩ 组织范围」过滤，仅本人时只返回自己 */
export function getHeatmapMembersApi() {
  return get<HeatmapMember[]>('/foray/attendance/heatmap/members')
}
