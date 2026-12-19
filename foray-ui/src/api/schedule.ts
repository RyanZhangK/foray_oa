/**
 * 日程（foray-schedule）
 * 路径与字段对齐 ForayScheduleController / ForayScheduleCreateReqVO / ForayScheduleUpdateReqVO /
 * ForayScheduleTimeUpdateReqVO / ForayScheduleParticipantUpdateReqVO / ForayScheduleCancelReqVO /
 * ForayScheduleRespVO / ForayScheduleSummaryRespVO。
 *
 * 时间字段注意：
 *   - **响应与查询参数**里的 LocalDateTime 统一用空格格式 "yyyy-MM-dd HH:mm:ss"（@JsonFormat 定死）。
 *     区间查询参数（rangeStart / rangeEnd）按契约 §6.1 也发空格格式（toLocalDateTime()）；
 *     后端 @DateTimeFormat 同时保留了 ISO fallback，但前端不再依赖它，避免两边各发一套。
 *   - **请求体**（JSON）里的 LocalDateTime 只吃空格格式 "yyyy-MM-dd HH:mm:ss"，
 *     用 utils/format.ts 的 toLocalDateTime() 转换（实测 `2026-12-05T09:00:00` 也能进，
 *     但别依赖这个宽容度）。
 *   - LocalDate 一律 "yyyy-MM-dd"。
 *
 * 响应怪癖（实测 NAS 后端）：startDate / endDate / startAt / endAt 四个字段**恒为 null**，
 * 时间只落在 startTime / endTime 上。渲染时间一律走 utils/schedule-time.ts 的
 * resolveScheduleMoment()，不要直接读 startAt。
 */
import { del, get, post, put } from './request'

/** 类型：1 时间点 / 2 时间段（ForayScheduleTypeEnum） */
export type ScheduleType = 1 | 2
/** 落库状态：1 正常 / 2 已取消（ForayScheduleStatusEnum） */
export type ScheduleStatus = 1 | 2
/** 精度：1 纯日期 / 2 精确时刻（ForayTimePrecisionEnum） */
export type SchedulePrecision = 1 | 2
/**
 * 优先级：后端以字符串存 foray_schedule.priority（≤8 字符），四档，顺序即轻重。
 * 后端 DB 注释写的是 P0..P3，但列是 varchar 且接口只校验长度，所以前端继续用这套语义串，
 * 落库/读回都原样往返（实测 "HIGH"、"URGENT"、"P1" 都能存）。
 */
export type SchedulePriority = 'LOW' | 'NORMAL' | 'HIGH' | 'URGENT'
/** 参与人角色：1 负责人 / 2 参与人 / 3 关注者 */
export type ScheduleParticipantRole = 1 | 2 | 3

/**
 * 优先级四档，看板按它分列。
 * label 是给人看的短词（sentence case，不带等级数字）；不在界面上暴露 LOW/NORMAL 这类枚举。
 */
export const SCHEDULE_PRIORITY_ORDER: SchedulePriority[] = ['URGENT', 'HIGH', 'NORMAL', 'LOW']

export const SCHEDULE_PRIORITY_LABEL: Record<SchedulePriority, string> = {
  URGENT: '紧急',
  HIGH: '高',
  NORMAL: '普通',
  LOW: '低',
}

/**
 * 把后端返回的 priority 归一到四档。
 * 认 P0..P3（后端 DB 注释的写法）是给将来切到 P 编码留的兼容，不改变现在页面上的显示。
 */
export function toSchedulePriority(value?: string | null): SchedulePriority {
  const v = (value ?? '').toUpperCase()
  if (v === 'P0') return 'URGENT'
  if (v === 'P1') return 'HIGH'
  if (v === 'P3') return 'LOW'
  return v === 'URGENT' || v === 'HIGH' || v === 'LOW' ? v : 'NORMAL'
}

/**
 * 页面优先级 → **落库**的写法。后端 `foray_schedule.priority` 是自由字符串（库里既有
 * `LOW/HIGH/URGENT`，也有 `P0..P3`），无法按值还原「原来用的哪套记法」——所以写回去时统一用
 * P0..P3（`ForayScheduleDO` 的字段注释口径），看板拖一次不会把别的卡片从「高」误挪到「普通」。
 */
export const SCHEDULE_PRIORITY_DB: Record<SchedulePriority, string> = {
  URGENT: 'P0',
  HIGH: 'P1',
  NORMAL: 'P2',
  LOW: 'P3',
}

export interface ScheduleParticipantVO {
  userId: number
  /** 1 负责人 / 2 参与人 / 3 关注者 */
  role: ScheduleParticipantRole
  roleName?: string
}

export interface ScheduleReminderVO {
  id: number
  advanceMinutes: number
  triggerTime: string
  /** 0 待发送 / 1 发送中 / 2 已发送 / 3 发送失败 / 4 已取消 */
  status: number
  retryCount?: number
}

export interface ScheduleVO {
  id: number
  name: string
  description?: string
  type: ScheduleType
  projectId?: number
  /** 后端目前不回填（恒 null），时间见 startTime；渲染走 resolveScheduleMoment() */
  startDate?: string
  /** "yyyy-MM-dd HH:mm:ss"，恒有值 —— 唯一可信的时间来源 */
  startTime?: string
  /** 后端目前不回填（恒 null） */
  endDate?: string
  /** "yyyy-MM-dd HH:mm:ss"，恒有值；时间点时 === startTime */
  endTime?: string
  /** 后端目前不回填（恒 null）；继续声明是因为契约里有，后端修好后页面无需改动 */
  startAt?: string
  endAt?: string
  allDay?: boolean
  precision?: SchedulePrecision
  status: ScheduleStatus
  /** 后端派生的显示态（待进行 / 进行中 / 已结束 / 已取消），设计只认这一个 */
  displayStatus?: string
  /** 库里是原样字符串（可能是 LOW/HIGH/URGENT，也可能是 P0..P3），显示前走 toSchedulePriority() */
  priority?: SchedulePriority | string
  ownerUserId?: number
  sort?: number
  participants?: ScheduleParticipantVO[]
  canEdit?: boolean
  /** 当前用户在这条日程里的角色：1 负责人 / 2 参与人 / 3 关注者 / null 管理员旁观 */
  currentUserRole?: ScheduleParticipantRole | null
  reminders?: ScheduleReminderVO[]
  createTime?: string
}

/** 时间窗统计（ForayScheduleSummaryRespVO）。数字后端给 Long，前端是 number */
export interface ScheduleSummaryVO {
  rangeStart: string
  rangeEnd: string
  /** 与窗口重叠、当前登录用户可读的日程总数（含已取消） */
  overlapCount: number
  /** 时间点日程数（不含已取消） */
  pointCount: number
  /** 时间段日程数（不含已取消） */
  periodCount: number
  /** 窗口内尚未结束的日程数 */
  openCount: number
}

/** 参与人入参（Creating/Updating 共用）：负责人由 ownerUserId 表达，这里只放参与人 / 关注者 */
export interface ScheduleParticipantSaveVO {
  userId: number
  /** 只能是 2 参人 / 3 关注者，传 1 会被后端拒（validateAssignableRole） */
  role: 2 | 3
}

/**
 * 创建入参（ForayScheduleCreateReqVO）。
 *
 * startDate @NotNull 必填；精确时刻精度（precision 2）时 startTime 必填，
 * 纯日期精度（precision 1）时**不能**带 startTime / endTime（后端 @AssertTrue 会拒）。
 * 时间段（type 2）还必须给 endDate 或 endTime 之一。
 * startTime / endTime 是「日期 + 时刻」两段：日期部分会被后端用 startDate / endDate 覆盖。
 */
export interface ScheduleSaveVO {
  name: string
  description?: string
  type: ScheduleType
  projectId?: number
  /** "yyyy-MM-dd" */
  startDate: string
  /** "yyyy-MM-dd HH:mm:ss" */
  startTime?: string
  /** "yyyy-MM-dd"，时间段跨天时给 */
  endDate?: string
  /** "yyyy-MM-dd HH:mm:ss" */
  endTime?: string
  allDay?: boolean
  precision?: SchedulePrecision
  priority?: string
  /** 负责人，缺省为当前登录用户 */
  ownerUserId?: number
  sort?: number
  participants?: ScheduleParticipantSaveVO[]
}

/**
 * 更新入参（ForayScheduleUpdateReqVO）。
 * 全量覆盖语义：name / type 必填；时间四件套要么全给、要么全不给（全不给 = 沿用原值）；
 * participants 为 undefined 表示不动参与人。
 */
export interface ScheduleUpdateVO extends Omit<ScheduleSaveVO, 'startDate' | 'precision'> {
  id: number
  // 更新时间走 /update-time，这里不重复带日期四件套
  startDate?: never
  startTime?: never
  endDate?: never
  endTime?: never
  precision?: never
}

/** 改时间入参（ForayScheduleTimeUpdateReqVO）：改期必须走它，它才会重建提醒 */
export interface ScheduleTimeUpdateVO {
  id: number
  /** "yyyy-MM-dd"，必填 */
  startDate: string
  /** "yyyy-MM-dd HH:mm:ss" */
  startTime?: string
  /** "yyyy-MM-dd"，时间段跨天时给 */
  endDate?: string
  /** "yyyy-MM-dd HH:mm:ss" */
  endTime?: string
  precision?: SchedulePrecision
  type?: ScheduleType
  allDay?: boolean
}

/** 改参与人入参（ForayScheduleParticipantUpdateReqVO）：整体替换语义 */
export interface ScheduleParticipantUpdateVO {
  scheduleId: number
  ownerUserId: number
  participants: ScheduleParticipantSaveVO[]
  role?: ScheduleParticipantRole
}

export interface PageResult<T> {
  list: T[]
  total: number
}

export interface PageParams {
  pageNo: number
  pageSize: number
}

export interface SchedulePageParams extends PageParams {
  type?: ScheduleType
  status?: ScheduleStatus
}

/**
 * 区间查询参数，格式 "yyyy-MM-dd HH:mm:ss"（toLocalDateTime()，契约 §6.1）。
 *
 * 后端 SQL 是 `start_time <= rangeEnd AND end_time >= rangeStart`（两端含边界），
 * 所以调用方要在前端按半开窗口再过滤一遍：日程 `[start, end)` 与窗口 `[winStart, winEnd)`
 * 相交的判定是 `start < winEnd && end >= winStart`（点事件 start=end 落在窗口起点时仍算命中）。
 */
export interface ScheduleRangeParams {
  rangeStart: string
  rangeEnd: string
}

// ==================== 查 ====================

export function getSchedulePageApi(params: SchedulePageParams) {
  return get<PageResult<ScheduleVO>>('/foray/schedule/page', { ...params })
}

export function getSchedulesInRangeApi(params: ScheduleRangeParams) {
  return get<ScheduleVO[]>('/foray/schedule/list-by-time-range', { ...params })
}

/** 指定用户在区间内的日程（userId 缺省 = 当前登录用户），结果同样按可读范围过滤 */
export function getSchedulesByUserApi(userId: number | undefined, params: ScheduleRangeParams) {
  return get<ScheduleVO[]>('/foray/schedule/list-by-user-and-period', { userId, ...params })
}

export function getScheduleSummaryApi(params: ScheduleRangeParams) {
  return get<ScheduleSummaryVO>('/foray/schedule/summary', { ...params })
}

export function getScheduleApi(id: number) {
  return get<ScheduleVO>('/foray/schedule/get', { id })
}

// ==================== 写 ====================

/** 创建：返回新日程 id */
export function createScheduleApi(data: ScheduleSaveVO) {
  return post<number>('/foray/schedule/create', data)
}

/** 通用更新：名称 / 描述 / 项目 / 优先级 / 负责人 / 参与人；不含时间（时间走 updateScheduleTimeApi） */
export function updateScheduleApi(data: ScheduleUpdateVO) {
  return put<boolean>('/foray/schedule/update', data)
}

/** 改时间：会作废旧提醒并按新时间重建 */
export function updateScheduleTimeApi(data: ScheduleTimeUpdateVO) {
  return put<boolean>('/foray/schedule/update-time', data)
}

/** 改参与人 / 转移负责人：整体替换 */
export function updateScheduleParticipantsApi(data: ScheduleParticipantUpdateVO) {
  return put<boolean>('/foray/schedule/update-participants', data)
}

/** 取消（软取消：status 改 2，提醒作废），不是删除 */
export function cancelScheduleApi(id: number, reason?: string) {
  return put<boolean>('/foray/schedule/cancel', { id, reason })
}

/** 删除（逻辑删除，先作废提醒与参与人） */
export function deleteScheduleApi(id: number) {
  return del<boolean>('/foray/schedule/delete', { id })
}