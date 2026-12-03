/**
 * mock 数据（页面骨架阶段）
 *
 * 只在“后端未起”或“接口报错”时兜底展示，让骨架页有真实密度可看。
 * 数据形状与后端 RespVO 一致（字段名对齐 controller 的 VO，不另造）。
 * 文案遵守 design-brief.md §4.1：空态给方向、状态词用 §4.2 的映射表。
 */
import { mockDutyOf } from './attendance'
import { addDays, startOfWeek, toISODate, toLocalDateTime } from '@/utils/format'

const now = new Date()
const monday = startOfWeek(now)

function dayAt(offset: number, hour: number, minute = 0): Date {
  const d = addDays(monday, offset)
  d.setHours(hour, minute, 0, 0)
  return d
}

/**
 * 日程与它们的区间摘要：数据挪进 ./schedule.ts（日程页月/周/看板三视图共用），
 * 这里只做转发，首页 `import { mockSchedules } from '@/mock'` 不用改。
 */
export { mockScheduleSummary, mockSchedules, MOCK_MEMBER_NAME, MOCK_TODAY_ISO, memberName } from './schedule'

/**
 * 考勤：本周/上周的周结算、打卡、请假、值日挪进 ./attendance.ts（考勤页用得多），这里转发。
 * 首页 `import { mockMyWeek } from '@/mock'` 不用改。
 */
export {
  mockDutyOf,
  mockDutyRows,
  mockLastWeek,
  mockLeaves,
  mockMyWeek,
  mockPunches,
  mockTodayClosedMinutes,
  mockTodayIso,
  mockTodayMinutes,
  mockTodayOnDuty,
  mockTodayPunches,
  mockTodayTimeline,
  mockWeekVersions,
} from './attendance'

/** 首页值日格用：今天的值日 */
export const mockDutyToday = mockDutyOf(toISODate(now))

/**
 * 采购：单据、审批轨迹、成员昵称挪进 ./procurement.ts（采购页用得多），这里转发。
 * 首页「采购在途」格 `import { mockProcurements } from '@/mock'` 不用改。
 */
export {
  mockApprovalTrails,
  mockCurrentSeason,
  mockNickname,
  mockProcurements,
  type ApprovalStep,
} from './procurement'

/** 待我审批的摘要（首页格） */
export const mockPendingApprovals = [
  {
    id: 2001,
    title: '2027-JGJ-0007 底盘加固件',
    applicant: '陈屿',
    amount: 4820.0,
    submittedAt: toLocalDateTime(dayAt(-2, 15, 20)),
  },
  {
    id: 2006,
    title: '2027-BZJ-0021 螺丝与尼龙柱',
    applicant: '秦川',
    amount: 204.0,
    submittedAt: toLocalDateTime(dayAt(-1, 11, 0)),
  },
  {
    id: 2012,
    title: '2027-GJ-0013 3D 打印耗材',
    applicant: '林淼',
    amount: 420.0,
    submittedAt: toLocalDateTime(dayAt(0, 9, 15)),
  },
]

/**
 * 战队动态（首页公告格）—— 只有"发布时间"，没有截止时间。
 * 展示用 formatPublished：「今天 / 昨天 / 3 天前 / 2月24日」，永远不说"已过期"。
 */
function hoursAgo(hours: number): string {
  const d = new Date(now.getTime() - hours * 3_600_000)
  return toLocalDateTime(d)
}

export const mockAnnouncements = [
  { id: 1, title: '校赛报名 3 月 14 日截止，材料清单已发群里', time: hoursAgo(3) },
  { id: 2, title: '实验室周末开放时间调整为 10:00–22:00', time: hoursAgo(26) },
  { id: 3, title: '上季度采购单据归档完成，36 张已关闭', time: hoursAgo(74) },
]

/**
 * mock 总开关：只认构建时环境变量 `VITE_USE_MOCK=true`（见 .env.development）。
 * 缺省/其它值都是真实接口 —— 不提供任何"运行时自动打开"的路径（登录失败绝不进演示态）。
 */
export const USE_MOCK = import.meta.env.VITE_USE_MOCK === 'true'
