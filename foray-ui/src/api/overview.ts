/**
 * 概览页（/overview）的数据聚合层
 *
 * 首页自己要的几个数，后端没有"一个接口全给"，这里负责：
 *   1. 复用已有 api 模块（schedule / attendance / procurement / user）的函数，不另写路径；
 *   2. 只内联两种本模块没有独立文件、且首页只要一个数的请求（BPM 待办 total、系统公告），
 *      避免和其它模块抢 api/bpm.ts、api/notice.ts 的文件所有权；
 *   3. 把"毫秒数字 / 空格时间 / ISO 时间"这几种时间形态统一成页面的展示口径（见 utils/normalize-time）。
 *
 * 页面用 Promise.allSettled 并发调用这里的函数，单个失败不影响其它卡片。
 */
import { get } from './request'
import { getMyWeekApi, type AttendanceWeekVO } from './attendance'
import { getProcurementPageApi } from './procurement'
import { getSchedulePageApi, type PageResult, type ScheduleVO } from './schedule'
import { getUserSimpleListApi, type UserSimpleVO } from './user'
import { normalizeDate, normalizeDateTime } from '@/utils/normalize-time'

/* ── BPM：待我审批 ───────────────────────────────────────────────────── ─ */

/** yudao BPM 待办分页（/bpm/task/todo-page）只声明首页用到的字段 */
export interface BpmTodoTaskVO {
  id: string
  name: string
  processInstanceId?: string
  processDefinitionKey?: string
  createTime?: string | number | Date
  assigneeUser?: { id: number; nickname?: string }
}

export function getTodoPageApi(params: { pageNo: number; pageSize: number }) {
  return get<PageResult<BpmTodoTaskVO>>('/bpm/task/todo-page', { ...params })
}

/**
 * 当前登录用户自己的 BPM 待办数（/bpm/task/todo-page 的 total）。
 *
 * 实测这个数对 admin 恒为 0：采购起流程后待办派给「部门负责人」（本期是 104 测试号），
 * 而 admin 是超管不走审批。所以它**不适合**单独当「待我审批」展示（显示 0 是真实但无用的），
 * 首页用下面的 getApprovalInFlightApi（审批中单据数）作为对外口径，
 * 这里保留函数供「我的待办」这类以登录人身份为准的入口使用。
 */
export async function getMyTodoCountApi(): Promise<number> {
  const page = await getTodoPageApi({ pageNo: 1, pageSize: 1 })
  return typeof page?.total === 'number' ? page.total : 0
}

/**
 * 采购「在途」单据数：businessStatus=1（已提交）+ businessStatus=2（审批中）。
 *
 * 口径与首页「采购在途」卡片一致（两者都显示在途单据，点进去是同一批）。
 * 为什么 businessStatus=2 实测恒为 0：yudao 的 BPM 只在流程**结束**时才投递
 * BpmProcessInstanceStatusEvent（BpmProcessInstanceServiceImpl#processProcessInstanceCompleted），
 * 发起后停在「部门负责人审批」这类用户任务上时不会有 RUNNING 事件，所以采购单会一直停在
 * SUBMITTED(1)，直到 APPROVE/REJECT/CANCEL 一次写到底。这是后端已知行为，不是前端 bug；
 * 连 2 一起数，等后端补上 RUNNING 事件（或改成按 bpm/process-instance 查）时数字会自动正确。
 */
export async function getApprovalInFlightApi(): Promise<number> {
  const [submitted, approving] = await Promise.all([
    getProcurementPageApi({ pageNo: 1, pageSize: 1, businessStatus: 1 }),
    getProcurementPageApi({ pageNo: 1, pageSize: 1, businessStatus: 2 }),
  ])
  const total = (page: { total?: number } | null | undefined) => (typeof page?.total === 'number' ? page.total : 0)
  return total(submitted) + total(approving)
}

/* ── 系统公告（战队动态卡片） ─────────────────────────────────────────── ─ */

/**
 * yudao 的 SystemNoticeController：
 *   - `/system/notice/page`        → 管理端全量公告（含草稿），返回 CommonResult<PageResult>
 *   - `/system/notice/my-page`     → **本后端没有**（实测 404「请求地址不存在」）
 *   - `/system/notice/get-unread-list` → 也没有（404）
 * 所以这里用 page，并在前端按 status=已发布（0）过滤。若后端某天补上 my-page，改这一处即可。
 */
export interface SystemNoticeVO {
  id: number
  title: string
  /** 1 通知 / 2 公告 */
  type?: number
  content?: string
  /** 0 已发布 / 1 草稿（SystemNoticeRespVO.status） */
  status?: number
  createTime?: string | number | Date
}

/** 公告发布态（yudao StatusEnum）：0 已发布 */
const NOTICE_STATUS_PUBLISHED = 0

export function getNoticePageApi(params: { pageNo: number; pageSize: number }) {
  return get<PageResult<SystemNoticeVO>>('/system/notice/page', { ...params })
}

export async function getAnnouncementsApi(limit: number): Promise<SystemNoticeVO[]> {
  // 多取一些再按状态过滤：草稿不该出现在概览里
  const page = await getNoticePageApi({ pageNo: 1, pageSize: Math.max(limit * 2, 10) })
  return (page?.list ?? [])
    .filter((item) => item.status === undefined || item.status === NOTICE_STATUS_PUBLISHED)
    .slice(0, limit)
}

/* ── 日程（本周待办 / 最近提醒） ──────────────────────────────────────── ─ */

/** 页面用的日程视图：时间字段已规范化，没有开始日期的为 null */
export interface OverviewSchedule {
  id: number
  name: string
  /** `YYYY-MM-DD`；后端与起止时间都推不出时为 null（页面显示「日期未定」） */
  date: string | null
  /** 开始时刻 `HH:mm`；只有日期没有精度的日程为空串 */
  time: string
  /** 结束时刻 `HH:mm`，同上 */
  endTime: string
  /** 开始时刻的毫秒值；为 null 表示排在最后 */
  sortAt: number | null
  startDateTime: string
  status: number
  displayStatus?: string
  allDay: boolean
}

/**
 * 把一条 ScheduleVO 的开始时间收敛成「日期 + 时刻」。
 *
 * 后端实测 list-by-time-range **不回填 startDate / startAt**（都是 null），
 * 只有 startTime（"2026-12-04 09:00:00"）有值；老数据可能只有 startDate，新格式可能给 startAt。
 * 回退顺序：startDate → startAt 的日期 → startTime 的日期；三者都没有 → null（不猜今天）。
 * 时刻：startAt → startTime；整日日程（allDay / precision=1）不显示时刻。
 */
export function toOverviewSchedule(vo: ScheduleVO): OverviewSchedule {
  const fromStartDate = normalizeDate(vo.startDate)
  const startAt = normalizeDateTime(vo.startAt)
  const startTime = normalizeDateTime(vo.startTime)
  const date = fromStartDate || startAt.slice(0, 10) || startTime.slice(0, 10) || ''
  const allDay = Boolean(vo.allDay) || vo.precision === 1
  const clock = (startAt || startTime).slice(11, 16)
  const endClock = normalizeDateTime(vo.endTime || vo.endAt).slice(11, 16)
  const sortAt = date ? new Date(`${date}T${clock || '00:00'}`).getTime() : Number.NaN
  const result: OverviewSchedule = {
    id: vo.id,
    name: vo.name || '未命名日程',
    date: date || null,
    time: allDay ? '' : clock,
    endTime: allDay || endClock === clock ? '' : endClock,
    sortAt: Number.isNaN(sortAt) ? null : sortAt,
    startDateTime: date && clock ? `${date}T${clock}:00` : '',
    status: vo.status,
    displayStatus: vo.displayStatus,
    allDay,
  }
  if (!date) {
    // 后端不回填 startDate/startAt，理论上 startTime 总有；真都没有就如实标「日期未定」，不猜今天
    console.warn('[overview] 日程缺少可用的开始日期，按「日期未定」展示', { id: vo.id, name: vo.name })
  }
  return result
}

/**
 * 首页日程的取数口径：**分页列表（/foray/schedule/page），不是 list-by-time-range**。
 *
 * 为什么换：后端 list-by-time-range 用 startDate/endDate 过滤，而 create 接口没落这两个字段
 * （实测 startDate 恒 null），于是「刚建的日程在区间查询里查不到」。这是后端现状，本期不改。
 * 分页接口实测按 createTime desc 返回全部可见日程（"最近创建的在前"），首页要的是
 * 「本周待办 / 最近提醒」这种一眼能用的列表，用它就不会被上面这个缺陷卡住。
 * 排序（按开始时间）与「本周 / 今天」筛选都在页面侧做，见 OverviewView。
 */
export async function getRecentSchedulesApi(pageSize: number): Promise<OverviewSchedule[]> {
  const page = await getSchedulePageApi({ pageNo: 1, pageSize })
  return (page?.list ?? []).map(toOverviewSchedule)
}

/* ── 采购在途 ─────────────────────────────────────────────────────────── ─ */

/** 在途 = 已提交(1) / 审批中(2)（与 procurement.ts 的 isInProcessStatus 同口径） */
export interface OverviewProcurement {
  id: number
  applicationNo: string
  totalAmount: number | string
  businessStatus: number
  /** 规范化成 `YYYY-MM-DDTHH:mm:ss`；后端没给为空串 */
  createTime: string
}

/** 页面用类型：`businessStatus` 收窄成「在途」两种，模板里才能拿到准确的标签 */
export type InFlightProcurement = OverviewProcurement & { businessStatus: 1 | 2 }

export async function getInFlightProcurementsApi(limit: number): Promise<InFlightProcurement[]> {
  // 首页最多显示 4 条，两个在途状态各取一些再合并，避免一页里全是同一状态被截掉
  const [submitted, approving] = await Promise.all([
    getProcurementPageApi({ pageNo: 1, pageSize: limit, businessStatus: 1 }),
    getProcurementPageApi({ pageNo: 1, pageSize: limit, businessStatus: 2 }),
  ])
  // createTime 后端口径：以前是毫秒数字，现在（@JsonFormat）是 "2026-12-03 22:09:33" 字符串。
  // 两种都要能吃：页面只在 normalize 之后取值，模板里不再直接碰原始字段。
  return [...(submitted?.list ?? []), ...(approving?.list ?? [])].map((item) => ({
    id: item.id,
    applicationNo: item.applicationNo,
    totalAmount: item.totalAmount,
    businessStatus: (item.businessStatus === 2 ? 2 : 1) as 1 | 2,
    createTime: normalizeDateTime(item.createTime),
  }))
}

/* ── 用户昵称 ─────────────────────────────────────────────────────────── ─ */

/** id → 昵称；失败时页面按 userIdOf 显示 `用户#id` */
export async function getUserNameMapApi(): Promise<Map<number, string>> {
  const list = await getUserSimpleListApi()
  return new Map((list ?? []).map((user: UserSimpleVO) => [user.id, user.nickname]))
}

/* ── 考勤本周 ─────────────────────────────────────────────────────────── ─ */

/** 周工时 + 今日值日 + 本周请假都来自这一个接口（同一个"周"口径） */
export async function getOverviewWeekApi(weekStart: string): Promise<AttendanceWeekVO> {
  return getMyWeekApi(weekStart)
}