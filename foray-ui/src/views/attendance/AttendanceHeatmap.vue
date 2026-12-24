<script setup lang="ts">
/**
 * 考勤热力图 /attendance?view=heatmap —— 个人 / 成员视图（A2 契约 v1.5 §2–§6，A3 §5.2/§5.4/§6.5/§8）
 *
 * 数据只来自四个只读接口：/heatmap/my、/heatmap/user、/day/detail、/heatmap/members。
 * 不调用 getMyWeek（读时写），不调用结算入口，不在前端重算有效工时/达标周/连续/月统计。
 * 权限与组织范围全部由后端决定：成员选择器只按 /heatmap/members 返回对象显示；
 * 403/服务异常显示空态且不回退显示本人或他人数据；不提供排名/排行榜/重算。
 *
 * 刷新：统一经 refreshBus（subscribeRefresh，domain=attendance）——写后事件/跨标签、
 *   可见/聚焦（≥30s）、60s 低频、上海午夜都走同一个协调器，本页不再自建定时器或监听。
 *   同条件刷新保留旧值并显示「更新中」，失败保留旧值 + 可重试提示；显式 date 深链跨午夜不重置。
 *   同条件请求允许并发，旧 token 的结果一律丢弃（防乱序覆盖）。
 *
 * 降级：membership.source=UNAVAILABLE 或 status=UNKNOWN 时，不把「无数据」呈现为权威的零出勤：
 *   无数据日标「?」、汇总零值显示「—」、非零显示「≥」；悬浮/聚焦摘要与日详情同步给出说明。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  DsEmptyState,
  DsMetric,
  DsPageHeader,
  DsSegmentedControl,
  DsStateBlock,
  DsStatusTag,
  type SegmentOption,
  type StatusTone,
} from '@/components/ds'
import {
  getHeatmapDayApi,
  getHeatmapMembersApi,
  getMyHeatmapApi,
  getUserHeatmapApi,
  LEAVE_KIND_LABEL,
  PUNCH_SOURCE_LABEL,
  PUNCH_TYPE_LABEL,
  type HeatmapDataSource,
  type HeatmapDayItem,
  type HeatmapDayRespVO,
  type HeatmapExceptionEntry,
  type HeatmapMember,
  type HeatmapMembership,
  type HeatmapRespVO,
  type HeatmapSession,
  type HeatmapStatus,
} from '@/api/attendance'
import { ApiError } from '@/api/request'
import { useMockMode } from '@/mock/mode'
import { toUserMessage } from '@/utils/error'
import { formatSpan } from '@/utils/format'
import { subscribeRefresh, todayShanghai } from '@/utils/refreshBus'

const TIMEZONE = 'Asia/Shanghai'
/** 热力图默认近 13 周：today-84 .. today（Asia/Shanghai） */
const RECENT_WEEKS = 13
const RECENT_SPAN_DAYS = RECENT_WEEKS * 7 - 1

const { mockMode } = useMockMode()
const route = useRoute()
const router = useRouter()

/* ------------------------------- 日期工具 ------------------------------- */

function isValidIsoDate(value: unknown): value is string {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return false
  const parsed = new Date(`${value}T00:00:00Z`)
  return !Number.isNaN(parsed.getTime()) && parsed.toISOString().slice(0, 10) === value
}

function shiftIso(iso: string, days: number): string {
  const [year, month, day] = iso.split('-').map(Number)
  const date = new Date(Date.UTC(year ?? 1970, (month ?? 1) - 1, day ?? 1))
  date.setUTCDate(date.getUTCDate() + days)
  return date.toISOString().slice(0, 10)
}

function mondayOf(iso: string): string {
  const [year, month, day] = iso.split('-').map(Number)
  const date = new Date(Date.UTC(year ?? 1970, (month ?? 1) - 1, day ?? 1))
  const offset = (date.getUTCDay() + 6) % 7
  date.setUTCDate(date.getUTCDate() - offset)
  return date.toISOString().slice(0, 10)
}

function lastDayOfMonth(month: string): string {
  const [year, mon] = month.split('-').map(Number)
  const date = new Date(Date.UTC(year ?? 1970, mon ?? 1, 0))
  return date.toISOString().slice(0, 10)
}

function formatMonthDay(iso: string | null | undefined): string {
  if (!iso) return '—'
  return `${Number(iso.slice(5, 7))}月${Number(iso.slice(8, 10))}日`
}

function formatTime(iso: string | null | undefined): string {
  if (!iso) return '—'
  return iso.slice(11, 16)
}

function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '—'
  return iso.slice(0, 16).replace('T', ' ')
}

function weekdayText(weekday: number): string {
  return '一二三四五六日'[weekday - 1] ?? ''
}

function weekdayLabel(weekday: number): string {
  return `周${weekdayText(weekday)}`
}

/* ----------------------------- 状态/文案映射 ----------------------------- */

const STATUS_META: Record<HeatmapStatus, { label: string; tone: StatusTone }> = {
  PRESENT: { label: '出勤', tone: 'ok' },
  LEAVE: { label: '请假', tone: 'progress' },
  EXCEPTION: { label: '异常', tone: 'attention' },
  REST_DAY: { label: '休息日', tone: 'neutral' },
  NO_DATA: { label: '无数据', tone: 'neutral' },
  NOT_JOINED: { label: '未加入', tone: 'neutral' },
  LEFT: { label: '已离队', tone: 'neutral' },
  FUTURE: { label: '未来', tone: 'neutral' },
}

const DATA_SOURCE_LABEL: Record<HeatmapDataSource, string> = {
  SETTLED: '已结算快照',
  REALTIME: '实时计算',
  NONE: '无数据',
}

const CORRECTION_STATUS_LABEL: Record<string, string> = {
  PENDING: '待审批',
  APPROVED: '已通过',
  REJECTED: '已驳回',
  CANCELED: '已撤回',
}

const DEGRADED_REASON_LABEL: Record<string, string> = {
  DAY_ROWS_INCOMPLETE: '每日行不完整',
  DAY_ROW_INVALID: '每日行数据无效',
  MINUTES_MISMATCH: '周合计分钟不一致',
  WEEK_META_INVALID: '周快照元数据无效',
}

function statusLabel(status: HeatmapStatus): string {
  return STATUS_META[status]?.label ?? status
}

function statusTone(status: HeatmapStatus): StatusTone {
  return STATUS_META[status]?.tone ?? 'neutral'
}

function isMasked(day: Pick<HeatmapDayItem, 'status'>): boolean {
  return day.status === 'FUTURE' || day.status === 'NOT_JOINED' || day.status === 'LEFT'
}

/** 成员关系读取失败/未知：日级与汇总都可能是本地降级值，不能当权威零展示 */
function membershipDegraded(membership: Pick<HeatmapMembership, 'source' | 'status'> | null | undefined): boolean {
  return membership?.source === 'UNAVAILABLE' || membership?.status === 'UNKNOWN'
}

/** 只有签退缺失的异常日：首签存在、末签为空 —— 用独立「未」标记，不混在普通异常里 */
function isOpenCheckout(dayItem: Pick<HeatmapDayItem, 'hasException' | 'firstCheckInAt' | 'lastCheckOutAt'>): boolean {
  return dayItem.hasException && !!dayItem.firstCheckInAt && !dayItem.lastCheckOutAt
}

function leaveKindLabel(kind: number): string {
  return LEAVE_KIND_LABEL[kind as 1 | 2 | 3 | 4] ?? '其他'
}

function correctionStatusLabel(status: string): string {
  return CORRECTION_STATUS_LABEL[status] ?? status
}

function isForbidden(error: unknown): boolean {
  return error instanceof ApiError && (error.code === 403 || error.status === 403)
}

function errorText(error: unknown): string {
  return toUserMessage(error)
}

/* ------------------------------ 路由/范围 ------------------------------ */

function queryFirst(raw: unknown): string {
  if (Array.isArray(raw)) return typeof raw[0] === 'string' ? raw[0] : ''
  return typeof raw === 'string' ? raw : ''
}

type RangeMode = 'recent' | 'days365' | 'month' | 'thisYear' | 'pickYear' | 'custom'

const today = ref(todayShanghai())
const mode = ref<RangeMode>('recent')
const month = ref(today.value.slice(0, 7))
const year = ref(today.value.slice(0, 4))
const customStart = ref('')
const customEnd = ref('')
const customClamped = ref(false)

const modeOptions: SegmentOption[] = [
  { label: '近 13 周', value: 'recent' },
  { label: '近 365 天', value: 'days365' },
  { label: '按月', value: 'month' },
  { label: '本年', value: 'thisYear' },
  { label: '指定年', value: 'pickYear' },
  { label: '自定义', value: 'custom' },
]

/** 后端热力图单次最长 366 天（ForayAttendanceHeatmapServiceImpl MAX_RANGE_DAYS） */
const MAX_RANGE_DAYS = 366

function daysBetween(start: string, end: string): number {
  const toUtc = (iso: string) => {
    const [y, m, d] = iso.split('-').map(Number)
    return Date.UTC(y ?? 1970, (m ?? 1) - 1, d ?? 1)
  }
  return Math.round((toUtc(end) - toUtc(start)) / 86_400_000)
}

const targetUserId = computed<number | null>(() => {
  const raw = queryFirst(route.query.userId)
  if (!raw) return null
  const parsed = Number(raw)
  return Number.isInteger(parsed) && parsed > 0 ? parsed : null
})

const selectedDate = computed<string | null>(() => {
  const raw = queryFirst(route.query.date)
  return isValidIsoDate(raw) ? raw : null
})

const customRange = computed(() => {
  if (isValidIsoDate(customStart.value) && isValidIsoDate(customEnd.value) && customStart.value <= customEnd.value) {
    return { start: customStart.value, end: customEnd.value }
  }
  return { start: shiftIso(today.value, -6), end: today.value }
})

const range = computed(() => {
  switch (mode.value) {
    case 'days365':
      return { startDate: shiftIso(today.value, -(MAX_RANGE_DAYS - 1)), endDate: today.value }
    case 'month': {
      const firstDay = `${month.value}-01`
      const lastDay = lastDayOfMonth(month.value)
      return { startDate: mondayOf(firstDay), endDate: shiftIso(mondayOf(lastDay), 6) }
    }
    case 'thisYear':
      return { startDate: `${today.value.slice(0, 4)}-01-01`, endDate: `${today.value.slice(0, 4)}-12-31` }
    case 'pickYear':
      return { startDate: `${year.value}-01-01`, endDate: `${year.value}-12-31` }
    case 'custom':
      return { startDate: customRange.value.start, endDate: customRange.value.end }
    default:
      return {
        startDate: shiftIso(today.value, -RECENT_SPAN_DAYS),
        endDate: today.value,
      }
  }
})

/** 显式 date 不在当前窗口时：切到能包含该日的范围，保证深链不静默丢日期 */
function ensureDateInRange(date: string) {
  if (date >= range.value.startDate && date <= range.value.endDate) return
  if (mode.value === 'month') {
    month.value = date.slice(0, 7)
    return
  }
  if (mode.value === 'thisYear') {
    // 本年只覆盖当前自然年；越界日期必须切到指定年并把年份设为该日期所在年，
    // 否则 range 仍按 today 年份计算，日期会被静默丢在窗口外。
    year.value = date.slice(0, 4)
    mode.value = 'pickYear'
    return
  }
  if (mode.value === 'pickYear') {
    year.value = date.slice(0, 4)
    return
  }
  if (mode.value === 'custom') {
    customStart.value = mondayOf(date)
    customEnd.value = shiftIso(mondayOf(date), 6)
    return
  }
  mode.value = 'month'
  month.value = date.slice(0, 7)
}

if (selectedDate.value) ensureDateInRange(selectedDate.value)

/* ------------------------------- 成员选择器 ------------------------------ */

const members = ref<HeatmapMember[]>([])
const selfId = computed(() => members.value.find(member => member.self)?.userId ?? null)

const memberGroups = computed(() => {
  const groups: { label: string; options: HeatmapMember[] }[] = []
  const index = new Map<string, number>()
  for (const member of members.value) {
    const label = member.deptName || '未分组'
    let position = index.get(label)
    if (position === undefined) {
      position = groups.length
      index.set(label, position)
      groups.push({ label, options: [] })
    }
    groups[position]!.options.push(member)
  }
  return groups
})

const memberSelectValue = computed<number | ''>(() => targetUserId.value ?? selfId.value ?? '')
const showMemberSelect = computed(() => members.value.length > 1)

function memberLabel(member: HeatmapMember): string {
  const suffix = `${member.self ? '（我）' : ''}${member.userStatus === 1 ? ' · 已停用' : ''}`
  return `${member.nickname}${suffix}`
}

function onSelectMember(value: unknown) {
  const id = Number(value)
  if (!Number.isFinite(id) || id <= 0) return
  const query: Record<string, string> = {}
  for (const [key, raw] of Object.entries(route.query)) {
    const text = queryFirst(raw)
    if (text) query[key] = text
  }
  query.view = 'heatmap'
  if (id === selfId.value) delete query.userId
  else query.userId = String(id)
  void router.replace({ path: '/attendance', query })
}

async function loadMembers() {
  if (mockMode.value) return
  try {
    const list = await getHeatmapMembersApi()
    members.value = Array.isArray(list) ? list : []
  } catch {
    // 成员列表失败：不显示选择器，本人热力图仍可用
    members.value = []
  }
}

/* -------------------------------- 热力图 -------------------------------- */

const data = ref<HeatmapRespVO | null>(null)
const loading = ref(false)
const refreshing = ref(false)
const loadError = ref('')
const forbidden = ref(false)
let loadedKey = ''
const refreshFailed = ref(false)
const lastRefreshError = ref('')
/** 每次调用递增；只允许最新一次请求落盘，旧响应（含同条件刷新）一律丢弃 */
let heatToken = 0

function heatKey(): string {
  return `${targetUserId.value ?? 'me'}|${range.value.startDate}|${range.value.endDate}`
}

async function loadHeatmap() {
  if (mockMode.value) {
    loadError.value = '演示构建不提供热力图数据。'
    return
  }
  const key = heatKey()
  const token = ++heatToken
  const same = data.value !== null && loadedKey === key
  if (same) {
    refreshing.value = true
  } else {
    loading.value = true
    data.value = null
    loadedKey = ''
    loadError.value = ''
  }
  try {
    const params = { startDate: range.value.startDate, endDate: range.value.endDate }
    const response = targetUserId.value
      ? await getUserHeatmapApi({ userId: targetUserId.value, ...params })
      : await getMyHeatmapApi(params)
    if (token !== heatToken || heatKey() !== key) return
    data.value = response
    loadedKey = key
    forbidden.value = false
    loadError.value = ''
    refreshFailed.value = false
    lastRefreshError.value = ''
  } catch (error) {
    if (token !== heatToken || heatKey() !== key) return
    if (isForbidden(error)) {
      data.value = null
      loadedKey = ''
      forbidden.value = true
      loadError.value = ''
      refreshFailed.value = false
    } else if (same) {
      // 同条件刷新失败：保留旧值 + 可重试提示（A3 §5.4/§7）
      refreshFailed.value = true
      lastRefreshError.value = errorText(error)
    } else {
      data.value = null
      loadedKey = ''
      forbidden.value = false
      loadError.value = errorText(error)
    }
  } finally {
    if (token === heatToken) {
      if (same) refreshing.value = false
      loading.value = false
    }
  }
}

/* ------------------------------- 日详情抽屉 ------------------------------ */

const day = ref<HeatmapDayRespVO | null>(null)
const dayLoading = ref(false)
const dayRefreshing = ref(false)
const dayError = ref('')
const dayForbidden = ref(false)
const dayRefreshFailed = ref(false)
const dayRefreshError = ref('')
let dayKey = ''
let dayToken = 0

async function loadDay() {
  const date = selectedDate.value
  if (mockMode.value) return
  if (!date) {
    day.value = null
    return
  }
  const userId = targetUserId.value ?? undefined
  const key = `${date}|${userId ?? 'me'}`
  const token = ++dayToken
  const same = day.value !== null && dayKey === key
  if (same) {
    dayRefreshing.value = true
  } else {
    dayLoading.value = true
    day.value = null
    dayKey = ''
    dayError.value = ''
  }
  try {
    const response = userId
      ? await getHeatmapDayApi({ date, userId })
      : await getHeatmapDayApi({ date })
    if (token !== dayToken || selectedDate.value !== date || (targetUserId.value ?? undefined) !== userId) return
    day.value = response
    dayKey = key
    dayForbidden.value = false
    dayError.value = ''
    dayRefreshFailed.value = false
    dayRefreshError.value = ''
  } catch (error) {
    if (token !== dayToken || selectedDate.value !== date || (targetUserId.value ?? undefined) !== userId) return
    if (isForbidden(error)) {
      day.value = null
      dayKey = ''
      dayForbidden.value = true
      dayError.value = ''
      dayRefreshFailed.value = false
    } else if (same) {
      dayRefreshFailed.value = true
      dayRefreshError.value = errorText(error)
    } else {
      day.value = null
      dayKey = ''
      dayForbidden.value = false
      dayError.value = errorText(error)
    }
  } finally {
    if (token === dayToken) {
      if (same) dayRefreshing.value = false
      dayLoading.value = false
    }
  }
}

function clearDay() {
  dayToken++
  day.value = null
  dayKey = ''
  dayLoading.value = false
  dayRefreshing.value = false
  dayError.value = ''
  dayForbidden.value = false
  dayRefreshFailed.value = false
  dayRefreshError.value = ''
}

function openDay(date: string) {
  const query: Record<string, string> = {}
  for (const [key, raw] of Object.entries(route.query)) {
    const text = queryFirst(raw)
    if (text) query[key] = text
  }
  query.view = 'heatmap'
  query.date = date
  void router.replace({ path: '/attendance', query })
}

function closeDay() {
  const query: Record<string, string> = {}
  for (const [key, raw] of Object.entries(route.query)) {
    const text = queryFirst(raw)
    if (text && key !== 'date') query[key] = text
  }
  query.view = 'heatmap'
  void router.replace({ path: '/attendance', query })
}

function goFix() {
  const current = day.value
  if (!current) return
  const refId = current.exception?.refId
  if (refId != null) {
    void router.push({ path: '/requests', query: { id: String(refId) } })
  } else {
    void router.push({ path: '/requests', query: { date: current.date, weekStart: current.week.weekStartDate } })
  }
}

/* ------------------------------ 刷新协调 -------------------------------- */

async function refreshAllNow() {
  await Promise.all([loadHeatmap(), selectedDate.value ? loadDay() : Promise.resolve()])
}

function retryHeatmap() {
  void loadHeatmap()
}

function retryDay() {
  void loadDay()
}

/** refreshBus 回调：午夜/轮询等可能跨日，先同步业务日期；范围变化由 watch 重取热力图 */
function onRefresh(reason: string) {
  if (mockMode.value) return
  const before = `${range.value.startDate}|${range.value.endDate}`
  if (reason === 'midnight' || reason === 'rollover' || reason === 'poll' || reason === 'visible' || reason === 'focus') {
    const local = todayShanghai()
    if (local !== today.value) today.value = local
  }
  const after = `${range.value.startDate}|${range.value.endDate}`
  if (before !== after) {
    // 范围随跨日变化：热力图由 watch([targetUserId, range]) 重取；日详情独立刷新
    if (selectedDate.value) void loadDay()
    return
  }
  void refreshAllNow()
}

/* ------------------------------ 视图派生 -------------------------------- */

const displayToday = computed(() => data.value?.today ?? day.value?.today ?? today.value)

const rangeLabel = computed(() => {
  const start = data.value?.startDate ?? range.value.startDate
  const end = data.value?.endDate ?? range.value.endDate
  return `${formatMonthDay(start)} — ${formatMonthDay(end)}`
})

const headerDescription = computed(() =>
  '每天的有效工时地图：颜色越深，工时越长。点某一天查看打卡、异常和补卡入口。',
)

const requestWeekStart = computed(() => {
  const date = selectedDate.value
  if (date && day.value?.date === date) return day.value.week.weekStartDate
  return mondayOf(date ?? today.value)
})

const degradedMembership = computed(() => membershipDegraded(data.value?.membership))
const dayDegraded = computed(() => membershipDegraded(day.value?.membership ?? data.value?.membership))

/** 降级时不确定的零/汇总：不显示为权威 0，用「—」；非零用「≥」表示下界 */
function uncertainCount(value: number): string {
  if (!degradedMembership.value) return String(value)
  return value > 0 ? `≥${value}` : '—'
}

function uncertainSpan(minutes: number): string {
  if (!degradedMembership.value) return formatSpan(minutes)
  return minutes > 0 ? `≥${formatSpan(minutes)}` : '—'
}

const membershipNotice = computed(() => {
  const membership = data.value?.membership
  if (!membership) return ''
  if (membership.source === 'UNAVAILABLE') {
    return '成员身份信息暂不可用，以下统计可能不完整：标「?」的日期不是确定的无出勤记录，带「≥」或「—」的汇总不能当作最终结果。'
  }
  if (membership.status === 'UNKNOWN') {
    return '未能确认成员当前状态，以下统计可能不完整：标「?」的日期不是确定的无出勤记录，带「≥」或「—」的汇总不能当作最终结果。'
  }
  if (membership.status === 'NOT_JOINED') return '该成员在所选日期范围内尚未加入。'
  if (membership.status === 'LEFT') {
    return membership.leftAt ? `该成员已于 ${membership.leftAt} 离队，离队后的日期不参与统计。` : '该成员已离队，离队后的日期不参与统计。'
  }
  return ''
})

const qualityNotice = computed(() => {
  const current = data.value
  if (!current) return ''
  const parts: string[] = []
  const quality = current.dataQuality
  if (current.summary.unsettledWeeks > 0) {
    parts.push(`有 ${current.summary.unsettledWeeks} 个已结束的周尚未结算，按实时计算展示`)
  }
  if (quality?.degradedWeeks?.length) {
    const items = quality.degradedWeeks
      .map((week) => `${formatMonthDay(week.weekStartDate)}那周（${DEGRADED_REASON_LABEL[week.reason] ?? '快照不可用'}）`)
      .join('、')
    parts.push(`${items}的快照不可用，按实时计算展示`)
  }
  if (quality?.realtimeDiffDates?.length) {
    parts.push(`有 ${quality.realtimeDiffDates.length} 天实时结果与结算快照不一致，以右上角小点标出`)
  }
  return parts.length ? `${parts.join('；')}。` : ''
})

const currentStreakHint = computed(() => {
  const current = data.value
  const summary = current?.summary
  const membership = current?.membership
  const degraded =
    !summary ||
    membership?.source === 'UNAVAILABLE' ||
    membership?.status === 'UNKNOWN' ||
    Boolean(current?.dataQuality?.degradedWeeks?.length)
  if (degraded) return '数据不完整，连续天数暂不确定'
  if (summary.currentStreak <= 0) return '暂无连续出勤'
  return summary.currentStreakEndDate ? `截至 ${formatMonthDay(summary.currentStreakEndDate)}` : '连续出勤中'
})

interface HeatCell {
  day: HeatmapDayItem | null
}

interface HeatWeek {
  key: string
  monthLabel: string
  cells: HeatCell[]
}

const weekColumns = computed<HeatWeek[]>(() => {
  const days = data.value?.days ?? []
  if (!days.length) return []
  const first = days[0]!
  const last = days[days.length - 1]!
  const byDate = new Map(days.map(day => [day.date, day]))
  const columns: HeatWeek[] = []
  let cursor = mondayOf(first.date)
  const lastMonday = mondayOf(last.date)
  let guard = 0
  while (cursor <= lastMonday && guard < 600) {
    guard++
    const cells: HeatCell[] = []
    let monthLabel = ''
    for (let offset = 0; offset < 7; offset++) {
      const date = shiftIso(cursor, offset)
      const dayItem = byDate.get(date) ?? null
      cells.push({ day: dayItem })
      if (dayItem && date.endsWith('-01')) monthLabel = `${Number(date.slice(5, 7))}月`
    }
    if (!monthLabel && columns.length === 0) monthLabel = `${Number(cursor.slice(5, 7))}月`
    columns.push({ key: cursor, monthLabel, cells })
    cursor = shiftIso(cursor, 7)
  }
  return columns
})

function cellClass(dayItem: HeatmapDayItem) {
  return [
    `hcell--l${dayItem.level}`,
    `hcell--tone-${statusTone(dayItem.status)}`,
    {
      'hcell--masked': isMasked(dayItem),
      'hcell--rest': dayItem.restDay && !isMasked(dayItem),
      'hcell--open': isOpenCheckout(dayItem),
      'hcell--unknown': degradedMembership.value && dayItem.status === 'NO_DATA',
      'hcell--today': dayItem.date === displayToday.value,
      'hcell--selected': dayItem.date === selectedDate.value,
      'hcell--diff': dayItem.reconciled === false,
    },
  ]
}

function cellMark(dayItem: HeatmapDayItem): string {
  if (isMasked(dayItem)) return ''
  if (degradedMembership.value && dayItem.status === 'NO_DATA') return '?'
  if (isOpenCheckout(dayItem)) return '未'
  if (dayItem.hasException) return '!'
  if (dayItem.hasLeave) return '假'
  if (dayItem.hasCorrection) return '补'
  return ''
}

function printMark(dayItem: HeatmapDayItem): string {
  const mark = cellMark(dayItem)
  if (!mark) return '—'
  if (mark === '未') return '未签退'
  if (mark === '!') return '异常'
  if (mark === '假') return '请假'
  if (mark === '补') return '补卡记录'
  return '身份不可用（不确定）'
}

const gridRef = ref<HTMLElement | null>(null)

function dayAria(dayItem: HeatmapDayItem): string {
  const parts = [
    `${dayItem.date} ${weekdayLabel(dayItem.weekday)}`,
  ]
  if (degradedMembership.value && dayItem.status === 'NO_DATA') parts.push('数据可能不完整')
  parts.push(
    `实际 ${formatSpan(dayItem.actualMinutes)}`,
    `有效 ${formatSpan(dayItem.effectiveMinutes)}`,
    statusLabel(dayItem.status),
  )
  if (!isMasked(dayItem)) {
    parts.push(`打卡 ${dayItem.punchCount} 次`)
    parts.push(
      dayItem.firstCheckInAt ? `首次签到 ${formatTime(dayItem.firstCheckInAt)}` : '无首次签到',
      dayItem.lastCheckOutAt ? `最后签退 ${formatTime(dayItem.lastCheckOutAt)}` : '无最后签退',
    )
    if (dayItem.restDay) parts.push('休息日')
    if (isOpenCheckout(dayItem)) parts.push('未签退')
    else if (dayItem.hasException) parts.push('有异常')
    if (dayItem.hasLeave) parts.push('有请假')
    if (dayItem.hasCorrection) parts.push('有补卡记录')
    if (dayItem.reconciled === false) parts.push('与结算快照不一致')
  }
  return parts.join('，')
}

/* ------------------------------ 悬停/聚焦摘要 ------------------------------ */

const hoverDay = ref<HeatmapDayItem | null>(null)
const tipStyle = ref<Record<string, string>>({})

function showHover(event: Event, dayItem: HeatmapDayItem) {
  const current = event.currentTarget as HTMLElement | null
  if (!current) return
  const rect = current.getBoundingClientRect()
  const width = Math.min(280, (typeof window !== 'undefined' ? window.innerWidth : 360) - 16)
  const below = rect.bottom + 12
  const top = below + 160 > (typeof window !== 'undefined' ? window.innerHeight : 800) ? Math.max(8, rect.top - 12) : below
  const left = Math.max(8, Math.min(rect.left, (typeof window !== 'undefined' ? window.innerWidth : 360) - width - 8))
  tipStyle.value = { left: `${left}px`, top: `${top}px`, width: `${width}px` }
  hoverDay.value = dayItem
}

function hideHover() {
  hoverDay.value = null
}

function onGridKeydown(event: KeyboardEvent) {
  const target = event.target as HTMLElement | null
  if (!target || !target.dataset || !target.dataset.date) return
  const buttons = Array.from(gridRef.value?.querySelectorAll<HTMLButtonElement>('button[data-date]') ?? [])
  const index = buttons.indexOf(target as HTMLButtonElement)
  if (index < 0) return
  let nextIndex = index
  switch (event.key) {
    case 'ArrowRight':
      nextIndex = index + 7
      break
    case 'ArrowLeft':
      nextIndex = index - 7
      break
    case 'ArrowDown':
      nextIndex = index + 1
      break
    case 'ArrowUp':
      nextIndex = index - 1
      break
    case 'Home':
      nextIndex = 0
      break
    case 'End':
      nextIndex = buttons.length - 1
      break
    default:
      return
  }
  event.preventDefault()
  const clamped = Math.max(0, Math.min(buttons.length - 1, nextIndex))
  buttons[clamped]?.focus()
}

const drawerTitle = computed(() => {
  const date = selectedDate.value
  if (!date) return '日详情'
  return `${formatMonthDay(date)} ${weekdayLabel(day.value?.weekday ?? weekdayFromIso(date))} · 日详情`
})

function weekdayFromIso(iso: string): number {
  const [year, month, day] = iso.split('-').map(Number)
  const date = new Date(Date.UTC(year ?? 1970, (month ?? 1) - 1, day ?? 1))
  return date.getUTCDay() === 0 ? 7 : date.getUTCDay()
}

const dayTone = computed<StatusTone>(() => (day.value ? statusTone(day.value.status) : 'neutral'))

const daySourceText = computed(() => {
  const current = day.value
  if (!current) return ''
  if (!current.week.settled) return '本周尚未结算，显示实时计算值。'
  const parts = ['本周已结算']
  if (current.week.calculationVersion != null) parts.push(`版本 ${current.week.calculationVersion}`)
  if (current.week.settledAt) parts.push(`结算于 ${formatDateTime(current.week.settledAt)}`)
  return `${parts.join(' · ')}。`
})

function exceptionText(entry: HeatmapExceptionEntry): string {
  if (entry.type === 'MISSING_CHECKOUT') {
    return `未签退：${formatTime(entry.checkInAt)} 签到后没有签退`
  }
  return `未签到：${formatTime(entry.checkOutAt)} 有一条签退`
}

function sessionStateLabel(state: HeatmapSession['state']): string {
  switch (state) {
    case 'VALID':
      return '有效'
    case 'OPEN':
      return '未签退'
    case 'ORPHAN':
      return '未签到'
    default:
      return '无效'
  }
}

function sessionText(session: HeatmapSession): string {
  switch (session.state) {
    case 'VALID':
      return `${formatTime(session.checkInAt)} 签到 – ${formatTime(session.checkOutAt)} 签退；归属本日 ${formatSpan(Math.floor(session.attributedSeconds / 60))}（整段 ${formatSpan(Math.floor(session.durationSeconds / 60))}）`
    case 'OPEN':
      return `${formatTime(session.checkInAt)} 签到，尚未签退（不计工时）`
    case 'ORPHAN':
      return `${formatTime(session.checkOutAt)} 签退，没有对应的签到`
    default:
      return `签到与签退时间无效（${formatTime(session.checkInAt)} – ${formatTime(session.checkOutAt)}）`
  }
}

const printTime = ref('')

function printPage() {
  printTime.value = new Date().toLocaleString('zh-CN', { timeZone: TIMEZONE, hour12: false })
  window.print()
}

/* ----------------------------- 生命周期/监听 ----------------------------- */

function onModeChange(value: string | number) {
  const next = value as RangeMode
  if (next === mode.value) return
  if (next === 'month') month.value = (selectedDate.value ?? today.value).slice(0, 7)
  if (next === 'pickYear') year.value = (selectedDate.value ?? today.value).slice(0, 4)
  if (next === 'custom') {
    customStart.value = shiftIso(today.value, -29)
    customEnd.value = today.value
    customClamped.value = false
  }
  mode.value = next
}

function onMonthChange(value: string | null) {
  if (!value) return
  month.value = value
  mode.value = 'month'
}

function onYearChange(value: string | null) {
  if (!value) return
  year.value = String(value).slice(0, 4)
  mode.value = 'pickYear'
}

function onCustomChange(value: unknown) {
  if (!Array.isArray(value) || value.length !== 2) return
  const [rawStart, rawEnd] = value as [string | null, string | null]
  if (!isValidIsoDate(rawStart) || !isValidIsoDate(rawEnd)) return
  let start = rawStart
  let end = rawEnd
  if (start > end) [start, end] = [end, start]
  if (daysBetween(start, end) > MAX_RANGE_DAYS - 1) {
    end = shiftIso(start, MAX_RANGE_DAYS - 1)
    customClamped.value = true
  } else {
    customClamped.value = false
  }
  customStart.value = start
  customEnd.value = end
  mode.value = 'custom'
}

watch([targetUserId, range], () => {
  heatToken++
  void loadHeatmap()
})

watch(targetUserId, () => {
  if (selectedDate.value) {
    dayToken++
    void loadDay()
  }
})

watch(selectedDate, (date) => {
  if (!date) {
    clearDay()
    return
  }
  ensureDateInRange(date)
  void loadDay()
})

let unsubscribeRefresh: (() => void) | null = null

onMounted(() => {
  printTime.value = new Date().toLocaleString('zh-CN', { timeZone: TIMEZONE, hour12: false })
  if (mockMode.value) {
    loadError.value = '演示构建不提供热力图数据。'
    return
  }
  void loadMembers()
  void loadHeatmap()
  if (selectedDate.value) void loadDay()
  // 写后刷新/跨标签/可见聚焦/60s 低频/上海午夜统一走 refreshBus
  unsubscribeRefresh = subscribeRefresh({
    domain: 'attendance',
    onRefresh: (payload) => onRefresh(payload.reason),
  })
})

onBeforeUnmount(() => {
  unsubscribeRefresh?.()
  unsubscribeRefresh = null
  heatToken++
  dayToken++
})

/* ------------------------------- 模板用计算 ------------------------------ */

const showForbidden = computed(() => forbidden.value && !loading.value)
const showLoadError = computed(() => !!loadError.value && !data.value && !loading.value && !forbidden.value)
const showLoading = computed(() => loading.value && !data.value && !forbidden.value && !loadError.value)

const dayShowForbidden = computed(() => dayForbidden.value && !dayLoading.value)
const dayShowLoading = computed(() => dayLoading.value && !day.value && !dayForbidden.value)
const dayShowError = computed(() => !!dayError.value && !day.value && !dayLoading.value && !dayForbidden.value)

const monthMetricsLabel = computed(() => `本月出勤 · ${data.value?.summary.month ?? month.value}`)
</script>

<template>
  <div class="page heatmap-page print-area">
    <DsPageHeader
      title="考勤热力图"
      :description="headerDescription"
      :notice="membershipNotice || qualityNotice || undefined"
    >
      <template #actions>
        <div class="hm-actions no-print">
          <RouterLink :to="{ path: '/requests', query: { weekStart: requestWeekStart } }">
            请假与补卡申请
          </RouterLink>
          <DsSegmentedControl
            :model-value="mode"
            :options="modeOptions"
            aria-label="时间范围"
            @update:model-value="onModeChange"
          />
          <el-date-picker
            v-if="mode === 'month'"
            :model-value="month"
            type="month"
            value-format="YYYY-MM"
            aria-label="选择月份"
            :clearable="false"
            class="hm-month"
            @update:model-value="onMonthChange"
          />
          <el-date-picker
            v-if="mode === 'pickYear'"
            :model-value="year"
            type="year"
            value-format="YYYY"
            aria-label="选择年份"
            :clearable="false"
            class="hm-month"
            @update:model-value="onYearChange"
          />
          <el-date-picker
            v-if="mode === 'custom'"
            :model-value="[customStart, customEnd]"
            type="daterange"
            value-format="YYYY-MM-DD"
            range-separator="至"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            aria-label="选择自定义日期范围"
            class="hm-daterange"
            @update:model-value="onCustomChange"
          />
          <el-button class="no-print" size="small" @click="printPage">打印</el-button>
          <DsStatusTag
            v-if="data"
            :tone="data.dataSource === 'SETTLED' ? 'ok' : data.dataSource === 'REALTIME' ? 'progress' : 'neutral'"
            :label="DATA_SOURCE_LABEL[data.dataSource]"
          />
        </div>
      </template>
      <template #below>
        <div class="hm-meta">
          <p class="hm-range">{{ rangeLabel }}</p>
          <p v-if="mode === 'custom' && customClamped" class="hm-muted no-print">
            自定义范围最长 366 天，已截到 {{ formatMonthDay(customRange.end) }}。
          </p>
          <el-select
            v-if="showMemberSelect"
            :model-value="memberSelectValue"
            class="hm-member no-print"
            aria-label="选择成员"
            @update:model-value="onSelectMember"
          >
            <el-option-group v-for="group in memberGroups" :key="group.label" :label="group.label">
              <el-option
                v-for="member in group.options"
                :key="member.userId"
                :label="memberLabel(member)"
                :value="member.userId"
              />
            </el-option-group>
          </el-select>
        </div>
      </template>
    </DsPageHeader>

    <DsStateBlock v-if="showLoading" state="loading" title="正在加载热力图…" />
    <DsEmptyState
      v-else-if="showForbidden"
      variant="block"
      title="无权查看该成员考勤"
      description="你不在该成员的授权查看范围内。请选择其他成员，或返回查看自己的考勤。"
      role="status"
    />
    <DsStateBlock
      v-else-if="showLoadError"
      state="error"
      title="热力图加载失败"
      :description="loadError"
      @retry="retryHeatmap"
    />
    <DsEmptyState
      v-else-if="data && data.days.length === 0"
      variant="block"
      title="这段时间没有可显示的日期"
      description="换一个月份，或稍后再看。"
    />

    <template v-else-if="data">
      <div v-if="refreshing" class="hm-refreshing" role="status">更新中…</div>
      <div v-if="refreshFailed" class="hm-banner no-print" role="alert" :title="lastRefreshError">
        <span>更新失败，当前显示的是上次数据。</span>
        <el-button link @click="retryHeatmap">重试</el-button>
      </div>
      <p v-if="degradedMembership" class="hm-banner hm-banner--warn no-print" role="note">
        <span>成员身份信息暂不可用：标「?」的日期不是确定的「无记录」，带「≥」或「—」的汇总可能不完整，请稍后刷新再确认。</span>
      </p>

      <section class="hm-stats" aria-label="区间统计">
        <div class="hm-stat">
          <DsMetric label="出勤天数" :value="uncertainCount(data.summary.attendanceDays)" unit="天" />
        </div>
        <div class="hm-stat">
          <DsMetric label="累计有效工时" :value="uncertainSpan(data.summary.effectiveMinutes)" />
        </div>
        <div class="hm-stat">
          <DsMetric
            label="日均有效工时"
            :value="uncertainSpan(data.summary.averageDailyMinutes)"
            hint="按出勤天数折算"
          />
        </div>
        <div class="hm-stat">
          <DsMetric label="当前连续出勤" :value="uncertainCount(data.summary.currentStreak)" unit="天" :hint="currentStreakHint" />
        </div>
        <div class="hm-stat">
          <DsMetric label="最长连续" :value="uncertainCount(data.summary.longestStreak)" unit="天" />
        </div>
        <div class="hm-stat">
          <DsMetric
            label="达标周"
            :value="uncertainCount(data.summary.qualifiedWeeks)"
            unit="周"
            :hint="`已结算 ${data.summary.settledWeeks} 周 · 未结算 ${data.summary.unsettledWeeks} 周`"
          />
        </div>
        <div class="hm-stat">
          <DsMetric
            :label="monthMetricsLabel"
            :value="uncertainCount(data.summary.monthAttendanceDays)"
            unit="天"
            :hint="`有效 ${uncertainSpan(data.summary.monthEffectiveMinutes)}`"
          />
        </div>
      </section>

      <section class="hm-card" aria-labelledby="hm-title">
        <div class="hm-card__head">
          <h2 id="hm-title" class="hm-card__title">每日有效工时</h2>
          <span class="hm-muted">每格一天；颜色越深，有效工时越长。</span>
        </div>

        <div class="hm-legend" aria-label="图例">
          <span class="hm-legend__item"><span class="hcell hcell--l0 hm-legend__swatch" aria-hidden="true"></span>0</span>
          <span class="hm-legend__item"><span class="hcell hcell--l1 hm-legend__swatch" aria-hidden="true"></span>1–119 分钟</span>
          <span class="hm-legend__item"><span class="hcell hcell--l2 hm-legend__swatch" aria-hidden="true"></span>120–239 分钟</span>
          <span class="hm-legend__item"><span class="hcell hcell--l3 hm-legend__swatch" aria-hidden="true"></span>240–359 分钟</span>
          <span class="hm-legend__item"><span class="hcell hcell--l4 hm-legend__swatch" aria-hidden="true"></span>≥360 分钟</span>
          <span class="hm-legend__sep" aria-hidden="true">·</span>
          <span class="hm-legend__item"><span class="hm-mark" aria-hidden="true">!</span>异常</span>
          <span class="hm-legend__item"><span class="hm-mark" aria-hidden="true">假</span>请假</span>
          <span class="hm-legend__item"><span class="hm-mark" aria-hidden="true">补</span>补卡</span>
          <span class="hm-legend__item"><span class="hm-mark" aria-hidden="true">未</span>未签退</span>
          <span class="hm-legend__item"><span class="hm-mark" aria-hidden="true">?</span>身份不可用（不确定）</span>
          <span class="hm-legend__item"><span class="hcell hcell--rest hm-legend__swatch" aria-hidden="true"></span>休息日</span>
          <span class="hm-legend__item"><span class="hm-dot" aria-hidden="true"></span>与快照不一致</span>
        </div>

        <div class="hgrid">
          <div class="hgrid__weekdays" aria-hidden="true">
            <span class="hgrid__monthspace"></span>
            <span v-for="label in ['一', '二', '三', '四', '五', '六', '日']" :key="label" class="hgrid__weekday">
              {{ label }}
            </span>
          </div>
          <div
            ref="gridRef"
            class="hgrid__scroll"
            role="group"
            aria-label="每日出勤热力图，使用方向键在日期间移动，回车或空格打开日详情"
            @keydown="onGridKeydown"
          >
            <div class="hgrid__inner">
              <div class="hgrid__months" aria-hidden="true">
                <span v-for="column in weekColumns" :key="`m-${column.key}`" class="hgrid__month">
                  {{ column.monthLabel }}
                </span>
              </div>
              <div class="hgrid__weeks">
                <div
                  v-for="(column, columnIndex) in weekColumns"
                  :key="column.key"
                  class="hgrid__week"
                  role="group"
                  :aria-label="`第 ${columnIndex + 1} 周`"
                >
                  <template v-for="(cell, cellIndex) in column.cells" :key="cellIndex">
                    <button
                      v-if="cell.day"
                      type="button"
                      class="hcell"
                      :class="cellClass(cell.day)"
                      :data-date="cell.day.date"
                      :aria-label="dayAria(cell.day)"
                      :aria-pressed="cell.day.date === selectedDate"
                      :aria-current="cell.day.date === displayToday ? 'date' : undefined"
                      :aria-describedby="hoverDay && hoverDay.date === cell.day.date ? 'hm-hover-tip' : undefined"
                      @click="openDay(cell.day.date)"
                      @mouseenter="showHover($event, cell.day)"
                      @mouseleave="hideHover"
                      @focus="showHover($event, cell.day)"
                      @blur="hideHover"
                    >
                      <span v-if="cellMark(cell.day)" class="hcell__mark" aria-hidden="true">
                        {{ cellMark(cell.day) }}
                      </span>
                    </button>
                    <span v-else class="hcell hcell--empty" aria-hidden="true"></span>
                  </template>
                </div>
              </div>
            </div>
          </div>
        </div>

        <div v-if="hoverDay" id="hm-hover-tip" class="hm-tip" role="tooltip" :style="tipStyle">
          <p class="hm-tip__title">{{ hoverDay.date }} {{ weekdayLabel(hoverDay.weekday) }} · {{ statusLabel(hoverDay.status) }}</p>
          <p class="hm-tip__row">有效 {{ formatSpan(hoverDay.effectiveMinutes) }} · 实际 {{ formatSpan(hoverDay.actualMinutes) }}</p>
          <p v-if="!isMasked(hoverDay)" class="hm-tip__row">
            首签 {{ hoverDay.firstCheckInAt ? formatTime(hoverDay.firstCheckInAt) : '—' }} ·
            末签 {{ hoverDay.lastCheckOutAt ? formatTime(hoverDay.lastCheckOutAt) : '—' }} ·
            打卡 {{ hoverDay.punchCount }} 次
          </p>
          <p v-if="hoverDay && degradedMembership && hoverDay.status === 'NO_DATA'" class="hm-tip__warn">
            身份信息暂不可用，这一天不是确定的无记录。
          </p>
          <p v-if="!isMasked(hoverDay) && cellMark(hoverDay)" class="hm-tip__row">
            标记：{{ cellMark(hoverDay) === '未' ? '未签退' : cellMark(hoverDay) === '!' ? '异常' : cellMark(hoverDay) === '假' ? '请假' : cellMark(hoverDay) === '补' ? '补卡' : '身份不可用（不确定）' }}
          </p>
        </div>

        <p class="hm-hint">
          用方向键在日期间移动，回车或空格打开日详情。{{ displayToday === today ? '' : `业务日期 ${displayToday}。` }}
        </p>
      </section>

      <section class="hm-print print-only" aria-label="每日明细（打印）">
        <h2 class="hm-print__title">每日明细</h2>
        <p class="hm-print__meta">
          统计范围 {{ data.startDate }} 至 {{ data.endDate }}；打印时间：{{ printTime }}
          <template v-if="degradedMembership">；成员身份信息暂不可用，标「?」的日期不是确定的无记录，带「≥」或「—」的汇总可能不完整</template>
        </p>
        <table class="hm-print__table">
          <thead>
            <tr>
              <th scope="col">日期</th>
              <th scope="col">星期</th>
              <th scope="col">实际工时</th>
              <th scope="col">有效工时</th>
              <th scope="col">状态</th>
              <th scope="col">标记</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in data.days" :key="`print-${item.date}`">
              <td>{{ item.date }}</td>
              <td>{{ weekdayLabel(item.weekday) }}</td>
              <td>{{ formatSpan(item.actualMinutes) }}</td>
              <td>{{ formatSpan(item.effectiveMinutes) }}</td>
              <td>{{ statusLabel(item.status) }}</td>
              <td>{{ printMark(item) }}</td>
            </tr>
          </tbody>
        </table>
      </section>
    </template>

    <el-drawer
      :model-value="selectedDate !== null"
      :title="drawerTitle"
      size="min(96%, 640px)"
      class="hm-drawer"
      @close="closeDay"
    >
      <div class="day">
        <DsStateBlock v-if="dayShowLoading" state="loading" title="正在加载日详情…" />
        <DsEmptyState
          v-else-if="dayShowForbidden"
          variant="block"
          title="无权查看该成员考勤"
          description="你不在该成员的授权查看范围内。"
          role="status"
        />
        <DsStateBlock
          v-else-if="dayShowError"
          state="error"
          title="日详情加载失败"
          :description="dayError"
          @retry="retryDay"
        />

        <template v-else-if="day">
          <div v-if="dayRefreshing" class="hm-refreshing" role="status">更新中…</div>
          <div v-if="dayRefreshFailed" class="hm-banner no-print" role="alert" :title="dayRefreshError">
            <span>更新失败，当前显示的是上次数据。</span>
            <el-button link @click="retryDay">重试</el-button>
          </div>

          <div class="day__head">
            <h3 class="day__date">{{ day.date }} {{ weekdayLabel(day.weekday) }}</h3>
            <DsStatusTag :tone="dayTone" :label="statusLabel(day.status)" />
          </div>

          <p v-if="dayDegraded" class="hm-banner hm-banner--warn" role="note">
            成员身份信息暂不可用：这一天的「无数据」不代表确定没有出勤，请稍后刷新再确认。
          </p>

          <p v-if="isMasked(day)" class="hm-banner hm-banner--info" role="note">
            该日期为「{{ statusLabel(day.status) }}」，不参与统计；下面保留可能的原始记录。
          </p>

          <dl class="day__facts">
            <div class="day__fact">
              <dt>有效工时</dt>
              <dd>{{ formatSpan(day.effectiveMinutes) }}</dd>
            </div>
            <div class="day__fact">
              <dt>实际工时</dt>
              <dd>{{ formatSpan(day.actualMinutes) }}</dd>
            </div>
            <div class="day__fact">
              <dt>打卡次数</dt>
              <dd>{{ day.punchCount }} 次</dd>
            </div>
            <div class="day__fact">
              <dt>有效档位</dt>
              <dd>{{ day.level }} 档（{{ day.level === 0 ? '0' : day.level === 1 ? '1–119' : day.level === 2 ? '120–239' : day.level === 3 ? '240–359' : '≥360' }} 分钟）</dd>
            </div>
          </dl>

          <p class="hm-muted">{{ daySourceText }}</p>
          <p v-if="day.reconciled === false" class="hm-banner hm-banner--info" role="status">
            当前实时有效工时与结算快照不一致（实时 {{ formatSpan(Math.floor((day.realtimeEffectiveSeconds ?? 0) / 60)) }}），已按结算快照显示。
          </p>

          <section v-if="day.exceptions.length" class="day__section" aria-labelledby="day-exceptions">
            <h4 id="day-exceptions" class="day__section-title">异常</h4>
            <ul class="day__list">
              <li v-for="(entry, index) in day.exceptions" :key="`${entry.type}-${index}`" class="day__item">
                <span>{{ exceptionText(entry) }}</span>
                <span v-if="!entry.counted" class="hm-muted">（当日请假，不计异常）</span>
              </li>
            </ul>
            <p v-if="day.exception" class="day__actions no-print">
              <el-button type="primary" @click="goFix">去补卡</el-button>
            </p>
            <p v-else-if="day.exceptions.some(entry => entry.counted)" class="hm-muted">当前没有可用的异常处理入口，请稍后重试或到申请页查看。</p>
          </section>

          <section class="day__section" aria-labelledby="day-punches">
            <h4 id="day-punches" class="day__section-title">打卡时间线</h4>
            <ul v-if="day.punches.length" class="day__list">
              <li v-for="punch in day.punches" :key="punch.id" class="day__item">
                <span class="day__time">{{ formatDateTime(punch.punchTime) }}</span>
                <span>{{ PUNCH_TYPE_LABEL[punch.punchType] ?? '打卡' }}</span>
                <span class="hm-muted">· {{ PUNCH_SOURCE_LABEL[punch.source] ?? '其他' }}</span>
                <span v-if="punch.status === 1" class="day__tag">已作废</span>
                <span v-if="punch.correctionNote" class="hm-muted">（{{ punch.correctionNote }}）</span>
              </li>
            </ul>
            <p v-else class="hm-muted">当天没有打卡记录。</p>
          </section>

          <section v-if="day.sessions.length" class="day__section" aria-labelledby="day-sessions">
            <h4 id="day-sessions" class="day__section-title">有效时段</h4>
            <ul class="day__list">
              <li v-for="(session, index) in day.sessions" :key="`${session.state}-${index}`" class="day__item">
                <span class="day__tag">{{ sessionStateLabel(session.state) }}</span>
                <span>{{ sessionText(session) }}</span>
              </li>
            </ul>
          </section>

          <section v-if="day.leaves.length" class="day__section" aria-labelledby="day-leaves">
            <h4 id="day-leaves" class="day__section-title">请假</h4>
            <ul class="day__list">
              <li v-for="leave in day.leaves" :key="leave.id" class="day__item">
                <span>{{ leaveKindLabel(leave.leaveKind) }}</span>
                <span v-if="leave.reason" class="hm-muted">：{{ leave.reason }}</span>
              </li>
            </ul>
          </section>

          <section v-if="day.corrections.length" class="day__section" aria-labelledby="day-corrections">
            <h4 id="day-corrections" class="day__section-title">补卡记录</h4>
            <ul class="day__list">
              <li v-for="correction in day.corrections" :key="correction.id" class="day__item">
                <span class="day__time">{{ formatDateTime(correction.punchTime) }}</span>
                <span>{{ PUNCH_TYPE_LABEL[correction.punchType] ?? '补卡' }}</span>
                <span class="hm-muted">· {{ correctionStatusLabel(correction.status) }}</span>
                <span v-if="correction.reason" class="hm-muted">· {{ correction.reason }}</span>
                <RouterLink
                  v-if="correction.status === 'PENDING'"
                  :to="{ path: '/requests', query: { id: String(correction.id) } }"
                >
                  查看申请
                </RouterLink>
              </li>
            </ul>
          </section>

          <div class="day__links">
            <RouterLink :to="{ path: '/requests', query: { weekStart: day.week.weekStartDate } }">
              请假与补卡申请
            </RouterLink>
            <RouterLink :to="{ path: '/attendance', query: { week: day.week.weekStartDate } }">
              查看该周结算
            </RouterLink>
          </div>
        </template>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped lang="scss">
.heatmap-page {
  display: flex;
  flex-direction: column;
  gap: var(--density-gap);
  min-width: 0;
}

.hm-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
}

.hm-month {
  width: 140px;
  max-width: 100%;
}

.hm-daterange {
  width: min(260px, 100%);
  max-width: 100%;
}

.hm-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2) var(--space-4);
  min-width: 0;
}

.hm-range {
  margin: 0;
  font-family: var(--font-mono);
  font-size: var(--font-size-12);
  font-variant-numeric: var(--font-number, tabular-nums);
  color: var(--color-fg-secondary);
}

.hm-member {
  width: min(240px, 100%);
}

.hm-muted {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.hm-refreshing {
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

.hm-banner {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-md);
  border: 1px solid var(--color-line);
  background: var(--color-surface-raised);
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg);
}

.hm-banner--info {
  border-color: var(--color-line-strong);
}

.hm-banner--warn {
  border-color: var(--color-state-attention);
  background: var(--color-state-attention-soft, var(--color-surface-raised));
  color: var(--color-fg);
}

.hm-stats {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: var(--space-3);
}

.hm-stat {
  min-width: 0;
  padding: var(--space-4);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
}

.hm-card {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  min-width: 0;
  padding: var(--space-4);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
}

.hm-card__head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: var(--space-2) var(--space-3);
}

.hm-card__title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  color: var(--color-fg);
}

.hm-legend {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-1) var(--space-3);
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

.hm-legend__item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  white-space: nowrap;
}

.hm-legend__swatch {
  width: 16px;
  height: 16px;
  pointer-events: none;
  border-radius: 4px;
}

.hm-legend__sep {
  color: var(--color-line-strong);
}

.hm-mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border-radius: 4px;
  border: 1px solid var(--color-line-strong);
  font-size: 11px;
  font-weight: 600;
  color: var(--color-fg);
}

.hm-dot {
  display: inline-block;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--color-state-attention);
}

.hgrid {
  display: flex;
  gap: var(--space-2);
  min-width: 0;
}

.hgrid__weekdays {
  display: flex;
  flex-direction: column;
  flex: 0 0 auto;
  gap: 4px;
  font-size: var(--font-size-11, 11px);
  color: var(--color-fg-secondary);
}

.hgrid__monthspace {
  height: 18px;
}

.hgrid__weekday {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 44px;
  line-height: 1;
}

.hgrid__scroll {
  flex: 1 1 auto;
  min-width: 0;
  overflow-x: auto;
  overflow-y: hidden;
  padding-bottom: var(--space-1);
}

.hgrid__inner {
  display: inline-flex;
  flex-direction: column;
  gap: 4px;
}

.hgrid__months {
  display: flex;
  gap: 4px;
  height: 18px;
  font-size: var(--font-size-11, 11px);
  color: var(--color-fg-secondary);
}

.hgrid__month {
  flex: 0 0 44px;
  width: 44px;
  white-space: nowrap;
  overflow: visible;
}

.hgrid__weeks {
  display: flex;
  gap: 4px;
}

.hgrid__week {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.hcell {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 44px;
  height: 44px;
  padding: 0;
  border: 1px solid transparent;
  border-radius: 8px;
  font-family: var(--font-mono);
  font-size: 11px;
  font-weight: 600;
  color: var(--color-fg);
  background: var(--color-surface-raised);
  cursor: pointer;
  appearance: none;
  transition: var(--transition-color);
}

.hcell--empty {
  cursor: default;
  background: transparent;
  border-color: var(--color-line);
  opacity: 0.55;
}

.hcell--l0 {
  background: var(--color-surface-raised);
}
.hcell--l1 {
  background: var(--foray-fill-success-9);
}
.hcell--l2 {
  background: var(--foray-fill-success-7);
}
.hcell--l3 {
  background: var(--foray-fill-success-5);
}
.hcell--l4 {
  background: var(--foray-fill-success-3);
}

.hcell--tone-attention {
  border-color: var(--color-state-attention);
}
.hcell--tone-progress {
  border-color: var(--color-state-progress);
}
.hcell--tone-ok {
  border-color: transparent;
}
.hcell--tone-neutral {
  border-color: transparent;
}

.hcell--masked {
  background: transparent;
  border-color: var(--color-line-strong);
  border-style: dashed;
  color: var(--color-fg-secondary);
  cursor: pointer;
}

.hcell--rest {
  background: var(--color-surface);
  border-color: var(--color-line);
  background-image: repeating-linear-gradient(
    135deg,
    transparent 0,
    transparent 4px,
    var(--color-line) 4px,
    var(--color-line) 5px
  );
  color: var(--color-fg-secondary);
}

.hcell--open {
  border-style: solid;
  border-color: var(--color-state-attention);
}

.hcell--unknown {
  background: var(--color-surface-raised);
  border-style: dotted;
  border-color: var(--color-line-strong);
  color: var(--color-fg-secondary);
}

.hcell--today {
  box-shadow: 0 0 0 2px var(--color-fg);
}

.hcell--selected {
  outline: 2px solid var(--color-focus-ring);
  outline-offset: 1px;
}

.hcell--diff::after {
  content: '';
  position: absolute;
  top: 4px;
  right: 4px;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--color-state-attention);
}

.hcell__mark {
  position: absolute;
  top: 2px;
  left: 3px;
  font-size: 10px;
  line-height: 1;
  color: var(--color-fg);
}

.hcell:focus-visible {
  outline: 2px solid var(--color-focus-ring);
  outline-offset: 2px;
}

.hm-tip {
  position: fixed;
  z-index: 40;
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: var(--space-2) var(--space-3);
  border: 1px solid var(--color-line-strong);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  color: var(--color-fg);
  box-shadow: var(--shadow-md, 0 6px 20px rgba(0, 0, 0, 0.16));
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  pointer-events: none;
}

.hm-tip__title {
  margin: 0;
  font-weight: 600;
}

.hm-tip__row,
.hm-tip__warn {
  margin: 0;
  color: var(--color-fg-secondary);
}

.hm-tip__warn {
  color: var(--color-state-attention);
}

.hm-hint {
  margin: 0;
  font-size: var(--font-size-11, 11px);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.hm-print {
  display: none;
}

.day {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  min-width: 0;
}

.day__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
}

.day__date {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
}

.day__facts {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(130px, 1fr));
  gap: var(--space-2);
  margin: 0;
}

.day__fact {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  padding: var(--space-2) var(--space-3);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-md);
  background: var(--color-surface-raised);
}

.day__fact dt {
  font-size: var(--font-size-11, 11px);
  color: var(--color-fg-secondary);
}

.day__fact dd {
  margin: 0;
  font-family: var(--font-mono);
  font-size: var(--font-size-13, 13px);
  color: var(--color-fg);
}

.day__section {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}

.day__section-title {
  margin: 0;
  font-size: var(--font-size-13, 13px);
  font-weight: var(--font-weight-semi);
  color: var(--color-fg);
}

.day__list {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg);
}

.day__item {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 4px 6px;
  overflow-wrap: anywhere;
}

.day__time {
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
}

.day__tag {
  display: inline-flex;
  align-items: center;
  padding: 1px 6px;
  border-radius: 6px;
  border: 1px solid var(--color-line);
  font-size: var(--font-size-11, 11px);
  color: var(--color-fg-secondary);
}

.day__actions {
  margin: 0;
}

.day__links {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-3);
  font-size: var(--font-size-12);
}

.hm-print__title {
  margin: 0 0 4px;
  font-size: 14px;
}

.hm-print__meta {
  margin: 0 0 8px;
  font-size: 11px;
}

.hm-print__table {
  width: 100%;
  border-collapse: collapse;
  font-size: 11px;
}

.hm-print__table th,
.hm-print__table td {
  padding: 4px 6px;
  border: 1px solid #000;
  text-align: left;
}

.hm-print__table th {
  font-weight: 600;
}

@media (max-width: 767px) {
  .hm-stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .hm-stat {
    padding: var(--space-3);
  }
}

@media print {
  .hm-print {
    display: block;
  }

  .hm-tip {
    display: none !important;
  }
}

@media (prefers-reduced-motion: reduce) {
  .hcell {
    transition: none;
  }
}
</style>
