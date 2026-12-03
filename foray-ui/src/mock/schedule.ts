/**
 * 日程 mock（日程页 + 首页待办共用）
 *
 * 字段与后端 ForayScheduleRespVO / ForayScheduleSummaryRespVO 对齐，不另造字段：
 *   type 1 时间点 / 2 时间段；precision 1 纯日期 / 2 精确时刻；all_day；status 1 有效 / 2 已取消；
 *   priority LOW | NORMAL | HIGH | URGENT；owner_user_id；参与者 role 1 负责人 / 2 参与人 / 3 关注者。
 *
 * 时间一律「相对今天」生成：上个月有已完成的历史、本周有进行中的、下个月有截止节点，
 * 月历左翻右翻都不是空的，也不会出现"整月挤在同一天"这种只为截图拼的数据。
 *
 * 覆盖到的形态（改 mock 时别把这些形态删没，日历的渲染分支全靠它们）：
 *   - 时间点 + 纯日期（全天节点）：月历画成标记，周历放"全天"行
 *   - 时间点 + 精确时刻：月历画成带时刻的标记，周历按分钟落在时间轴
 *   - 单日时间段：月历穿过当日格，周历有起止高度
 *   - 跨天时间段：月历逐日断成"贯穿条"（首段圆左、末段圆右、跨周末折行），周历逐日切片
 *   - 已取消（status 2）、已完成、高/普通/低优先级，保证看板四列都有牌
 */
import type { ScheduleSummaryVO, ScheduleVO } from '@/api/schedule'
import { addDays, startOfDay, startOfWeek, toISODate, toLocalDateTime } from '@/utils/format'

const today = startOfDay(new Date())
const monday = startOfWeek(today)

/** 今天 + offset 天、hour 点 */
function at(offset: number, hour: number, minute = 0): Date {
  const d = addDays(today, offset)
  d.setHours(hour, minute, 0, 0)
  return d
}

/** 只给日期、不带时刻（precision = 1） */
function onDay(offset: number): Date {
  return at(offset, 0, 0)
}

/** 已过去的某一天（历史节点，写完就是「已完成」或被取消） */
const createdEarlier = toLocalDateTime(addDays(monday, -16))

export const mockSchedules: ScheduleVO[] = [
  /* ── 上个月：已完成的历史 ──────────────────────────────────────────── */
  {
    id: 89,
    name: '新生入队面试',
    description: '分两组面，各 20 分钟，面完当场给结论。',
    type: 2,
    startAt: toLocalDateTime(at(-24, 14, 0)),
    endAt: toLocalDateTime(at(-24, 17, 0)),
    status: 1,
    displayStatus: '已完成',
    priority: 'NORMAL',
    ownerUserId: 2,
    participants: [
      { userId: 2, role: 1, roleName: '负责人' },
      { userId: 4, role: 2, roleName: '参与人' },
      { userId: 6, role: 3, roleName: '关注者' },
    ],
    reminders: [{ id: 8901, advanceMinutes: 30, triggerTime: toLocalDateTime(at(-24, 13, 30)), status: 1 }],
    createTime: createdEarlier,
  },
  {
    id: 90,
    name: '赛季器材盘点',
    type: 1,
    startAt: toLocalDateTime(onDay(-19)),
    allDay: true,
    precision: 1,
    status: 1,
    displayStatus: '已完成',
    priority: 'HIGH',
    ownerUserId: 4,
    participants: [{ userId: 4, role: 1, roleName: '负责人' }],
    createTime: createdEarlier,
  },

  /* ── 本周早些时候 ────────────────────────────────────────────────── */
  {
    id: 101,
    name: '电控组例会',
    description: '过一遍上周遗留问题，排本周的调试窗口。',
    type: 2,
    startAt: toLocalDateTime(at(-1, 19, 30)),
    endAt: toLocalDateTime(at(-1, 21, 0)),
    status: 1,
    displayStatus: '已完成',
    priority: 'NORMAL',
    ownerUserId: 2,
    participants: [
      { userId: 2, role: 1, roleName: '负责人' },
      { userId: 1, role: 2, roleName: '参与人' },
    ],
    reminders: [{ id: 10101, advanceMinutes: 30, triggerTime: toLocalDateTime(at(-1, 19, 0)), status: 1 }],
    createTime: toLocalDateTime(at(-6, 10, 0)),
  },

  /* ── 今天 ────────────────────────────────────────────────────────── */
  {
    id: 102,
    name: '底盘联调',
    description: '和机械组一起过转向标定，先看低速段。',
    type: 2,
    startAt: toLocalDateTime(at(0, 14, 0)),
    endAt: toLocalDateTime(at(0, 18, 0)),
    status: 1,
    displayStatus: '进行中',
    priority: 'HIGH',
    ownerUserId: 5,
    participants: [
      { userId: 5, role: 1, roleName: '负责人' },
      { userId: 1, role: 2, roleName: '参与人' },
      { userId: 7, role: 3, roleName: '关注者' },
    ],
    reminders: [
      { id: 10201, advanceMinutes: 60, triggerTime: toLocalDateTime(at(0, 13, 0)), status: 1 },
      { id: 10202, advanceMinutes: 15, triggerTime: toLocalDateTime(at(0, 13, 45)), status: 1 },
    ],
    createTime: toLocalDateTime(at(-3, 9, 0)),
  },
  {
    id: 110,
    name: '预选赛赛程发布',
    description: '组委会在官网公布分组与上半程赛程。',
    type: 1,
    startAt: toLocalDateTime(at(0, 9, 0)),
    precision: 2,
    status: 1,
    displayStatus: '已完成',
    priority: 'URGENT',
    ownerUserId: 1,
    participants: [{ userId: 1, role: 1, roleName: '负责人' }],
    createTime: toLocalDateTime(at(-12, 15, 0)),
  },

  /* ── 接下来几天 ──────────────────────────────────────────────────── */
  {
    id: 104,
    name: '视觉标定',
    description: '改完镜头后重跑一遍，重点看边缘畸变。',
    type: 2,
    startAt: toLocalDateTime(at(1, 9, 0)),
    endAt: toLocalDateTime(at(1, 12, 0)),
    status: 1,
    displayStatus: '未开始',
    priority: 'NORMAL',
    ownerUserId: 7,
    participants: [
      { userId: 7, role: 1, roleName: '负责人' },
      { userId: 2, role: 3, roleName: '关注者' },
    ],
    reminders: [{ id: 10401, advanceMinutes: 30, triggerTime: toLocalDateTime(at(1, 8, 30)), status: 0 }],
  },
  {
    id: 103,
    name: '校赛报名截止',
    type: 1,
    startAt: toLocalDateTime(at(2, 23, 59)),
    precision: 2,
    status: 1,
    displayStatus: '将到期',
    priority: 'URGENT',
    ownerUserId: 1,
    participants: [
      { userId: 1, role: 1, roleName: '负责人' },
      { userId: 2, role: 3, roleName: '关注者' },
    ],
    reminders: [{ id: 10301, advanceMinutes: 1440, triggerTime: toLocalDateTime(at(1, 23, 59)), status: 0 }],
    createTime: toLocalDateTime(at(-10, 16, 0)),
  },
  {
    id: 105,
    name: '周结算复盘',
    type: 2,
    startAt: toLocalDateTime(at(3, 20, 0)),
    endAt: toLocalDateTime(at(3, 21, 30)),
    status: 1,
    displayStatus: '未开始',
    priority: 'LOW',
    ownerUserId: 1,
    participants: [{ userId: 1, role: 1, roleName: '负责人' }],
  },
  {
    id: 106,
    name: '旧版器材清点',
    type: 1,
    startAt: toLocalDateTime(at(4, 15, 0)),
    status: 2,
    displayStatus: '已取消',
    priority: 'LOW',
    ownerUserId: 3,
    participants: [{ userId: 3, role: 1, roleName: '负责人' }],
    createTime: toLocalDateTime(at(-2, 11, 0)),
  },

  /* ── 跨天：周三到周五的驻场调试（月历要断成三段贯穿条） ──────────── */
  {
    id: 120,
    name: '外场适应性调试',
    description: '搬到室外场地，按早中晚三段时间跑耐久。',
    type: 2,
    startAt: toLocalDateTime(at(1, 8, 0)),
    endAt: toLocalDateTime(at(3, 18, 0)),
    status: 1,
    displayStatus: '未开始',
    priority: 'HIGH',
    ownerUserId: 5,
    participants: [
      { userId: 5, role: 1, roleName: '负责人' },
      { userId: 1, role: 2, roleName: '参与人' },
      { userId: 4, role: 2, roleName: '参与人' },
      { userId: 7, role: 3, roleName: '关注者' },
    ],
    reminders: [{ id: 12001, advanceMinutes: 120, triggerTime: toLocalDateTime(at(1, 6, 0)), status: 0 }],
    createTime: toLocalDateTime(at(-5, 10, 30)),
  },

  /* ── 下周：跨周 + 周末的长时段（月历要从周六折到周日） ──────────── */
  {
    id: 121,
    name: '省赛集训营',
    description: '连续四天封闭集训，吃住都在场地。',
    type: 2,
    startAt: toLocalDateTime(at(9, 8, 0)),
    endAt: toLocalDateTime(at(12, 17, 0)),
    status: 1,
    displayStatus: '未开始',
    priority: 'URGENT',
    ownerUserId: 1,
    participants: [
      { userId: 1, role: 1, roleName: '负责人' },
      { userId: 2, role: 2, roleName: '参与人' },
      { userId: 4, role: 2, roleName: '参与人' },
      { userId: 5, role: 2, roleName: '参与人' },
      { userId: 7, role: 3, roleName: '关注者' },
    ],
    reminders: [{ id: 12101, advanceMinutes: 1440, triggerTime: toLocalDateTime(at(8, 8, 0)), status: 0 }],
    createTime: toLocalDateTime(at(-1, 17, 0)),
  },

  /* ── 下个月：给右翻的月历留内容 ───────────────────────────────────── */
  {
    id: 130,
    name: '赛前检查清单确认',
    description: '电控、机械、视觉三方各自勾完，负责人汇总。',
    type: 1,
    startAt: toLocalDateTime(onDay(24)),
    allDay: true,
    precision: 1,
    status: 1,
    displayStatus: '未开始',
    priority: 'HIGH',
    ownerUserId: 2,
    participants: [
      { userId: 2, role: 1, roleName: '负责人' },
      { userId: 5, role: 2, roleName: '参与人' },
      { userId: 7, role: 2, roleName: '参与人' },
    ],
    createTime: createdEarlier,
  },
  {
    id: 131,
    name: '区域赛路演',
    type: 2,
    startAt: toLocalDateTime(at(31, 10, 0)),
    endAt: toLocalDateTime(at(31, 16, 0)),
    status: 1,
    displayStatus: '未开始',
    priority: 'URGENT',
    ownerUserId: 1,
    participants: [
      { userId: 1, role: 1, roleName: '负责人' },
      { userId: 2, role: 2, roleName: '参与人' },
    ],
    createTime: createdEarlier,
  },

  /* ── 跨年：保证 12 月左翻能看到明年的排期（项目跨年度，月历常年有内容） ── */
  {
    id: 140,
    name: '新赛季动员与分组',
    description: '按方向重新分组，公布赛季目标与考核节点。',
    type: 2,
    startAt: toLocalDateTime(new Date(today.getFullYear() + 1, 0, 9, 19, 0, 0, 0)),
    endAt: toLocalDateTime(new Date(today.getFullYear() + 1, 0, 9, 21, 0, 0, 0)),
    status: 1,
    displayStatus: '未开始',
    priority: 'NORMAL',
    ownerUserId: 1,
    participants: [
      { userId: 1, role: 1, roleName: '负责人' },
      { userId: 3, role: 2, roleName: '参与人' },
      { userId: 6, role: 3, roleName: '关注者' },
    ],
    createTime: createdEarlier,
  },
  {
    id: 141,
    name: '寒假集训排期确认',
    type: 1,
    startAt: toLocalDateTime(new Date(today.getFullYear() + 1, 0, 16, 23, 59, 0, 0)),
    endAt: toLocalDateTime(new Date(today.getFullYear() + 1, 0, 16, 23, 59, 0, 0)),
    allDay: true,
    precision: 2,
    status: 1,
    displayStatus: '将到期',
    priority: 'URGENT',
    ownerUserId: 2,
    participants: [
      { userId: 2, role: 1, roleName: '负责人' },
      { userId: 4, role: 2, roleName: '参与人' },
    ],
    reminders: [
      {
        id: 14101,
        advanceMinutes: 2880,
        triggerTime: toLocalDateTime(new Date(today.getFullYear() + 1, 0, 14, 23, 59, 0, 0)),
        status: 0,
      },
    ],
    createTime: createdEarlier,
  },
]

/** 区间概要（后端 ForayScheduleSummaryRespVO） */
export const mockScheduleSummary: ScheduleSummaryVO = {
  rangeStart: toLocalDateTime(monday),
  rangeEnd: toLocalDateTime(addDays(monday, 7)),
  overlapCount: 1,
  pointCount: mockSchedules.filter((s) => s.type === 1 && s.status === 1).length,
  periodCount: mockSchedules.filter((s) => s.type === 2 && s.status === 1).length,
  openCount: mockSchedules.filter((s) => s.status === 1 && s.displayStatus !== '已完成').length,
}

/** 参与人 id → 名字（后端参与者只回 userId + role；骨架阶段用一张本地对照表补昵称） */
export const MOCK_MEMBER_NAME: Record<number, string> = {
  1: '陈屿',
  2: '顾行',
  3: '何川',
  4: '林淼',
  5: '孟舟',
  6: '秦川',
  7: '周游',
}

/**
 * 成员 id → 名字。全站唯一的姓名入口：任何地方要显示人名都走这里，
 * 不认识的 id 一律给「未登记成员」，绝不把 id 拼进句子里（「用户 5」这种读出来是错的）。
 */
export function memberName(userId?: number | null): string {
  if (userId === undefined || userId === null || !Number.isFinite(Number(userId))) return '未登记成员'
  return MOCK_MEMBER_NAME[Number(userId)] ?? '未登记成员'
}

/** 用于给日历/看板以外的页面做「今天到周末」的快速判断 */
export const MOCK_TODAY_ISO = toISODate(today)
