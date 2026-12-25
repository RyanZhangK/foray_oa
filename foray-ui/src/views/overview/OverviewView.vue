<script setup lang="ts">
/**
 * 概览页 —— Bento 首页（可拖拽、可隐藏、布局持久化）
 *
 * 这一页只回答三件事：这周还差多少工时、今天/这周要做什么、哪些单子卡在我这里。
 * 亮点（design-brief §3 / §12）：页首一句话概览——「第 49 周，还剩 3 天补齐 3.5h」，
 * 衬线 17px，数字本体用 SF Mono、单位用 12px 次白；下面一行系统色状态。全站只此处用衬线大字。
 *
 * 布局（4 列栅格，gap 12，卡片高为 44px 的整数倍；断点 4 → 2 → 1 列）：
 *   工时 2，待办 1，在途 1 ／ 值日 1，提醒 1，动态 2
 *   - 拖拽：只从卡片标题左侧的手柄发起（HTML5 DnD），拖拽中格子只换底色、目标格只加虚线 outline；
 *   - 键盘：手柄聚焦后 **Alt + 方向键** 与相邻格交换位置（焦点跟到原卡片）；Space/Enter 抓住也可再挪；
 *   - 持久化：localStorage `foray.overview.layout`（版本号 + 未知 id 容错，见 ./layout.ts）；
 *   - 隐藏/显示：卡片右上角「⋯」或页头「布局」；顺序与隐藏都持久化；「重置布局」需点两次确认。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useViewportWidth, VIEWPORT } from '@/utils/responsive'
import { toUserMessage } from '@/utils/error'
import TodayActions from './TodayActions.vue'
import { RouterLink, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  DsBentoCard,
  DsDragHandle,
  DsEmptyState,
  DsPageHeader,
  DsSegmentedControl,
  DsStatBlock,
  DsStatusTag,
  attendanceDayToneOf,
  procurementToneOf,
  scheduleToneOf,
  type StatSegment,
  type StatusDescriptor,
  type StatusTone,
} from '@/components/ds'
import {
  getAnnouncementsApi,
  getInFlightProcurementsApi,
  getMyTodoCountApi,
  getOverviewSchedulesApi,
  getOverviewWeekApi,
  getUserNameMapApi,
  type InFlightProcurement,
  type OverviewSchedule,
  type SystemNoticeVO,
} from '@/api/overview'
import { getProcurementStatisticsApi, type ProcurementStatisticsVO } from '@/api/procurement'
import { getMyAdvanceSummaryApi, type MyAdvanceSummary } from '@/api/finance'
import {
  getMyHeatmapApi,
  type AttendanceWeekVO,
  type HeatmapDayItem,
  type HeatmapRespVO,
  type HeatmapStatus,
} from '@/api/attendance'
import { notifyDataChanged, subscribeRefresh } from '@/utils/refreshBus'
import { useUserStore } from '@/stores/user'
import { dayMinutes, weekProgress } from '@/views/attendance/helpers'
import {
  addDays,
  formatAmount,
  formatPublished,
  formatSpan,
  formatDays,
  formatWeekday,
  isoWeekNumber,
  startOfDay,
  startOfWeek,
  toDate,
  toISODate,
  toLocalDateTime,
} from '@/utils/format'
import { normalizeDateTime, userPlaceholder } from '@/utils/normalize-time'
import OverviewMenu from './OverviewMenu.vue'
import {
  CARD_META,
  CARD_TITLE,
  STACKED_ORDER,
  clearLayout,
  defaultLayout,
  moveCard,
  moveCardToIndex,
  readLayout,
  writeLayout,
  type OverviewCardKey,
  type OverviewLayout,
} from './layout'

/* ── 布局状态 ─────────────────────────────────────────────────────────── */
const layout = ref<OverviewLayout>(readLayout())

/** 当前生效的顺序：单列档用固定的 STACKED_ORDER（§12.4），其余用用户排过的 order */
const activeOrder = computed<OverviewCardKey[]>(() =>
  gridColumns.value === 1 ? STACKED_ORDER : layout.value.order,
)

/**
 * 隐藏不丢顺序：可见卡片按生效顺序排。
 * 唯一的例外是工时卡：它是全站唯一的亮点（门槛进度），单列档即使被隐藏也保留 ——
 * 否则手机上这块核心信息会连带消失。
 */
const visibleKeys = computed(() =>
  activeOrder.value.filter(
    (key) => !layout.value.hidden.includes(key) || (gridColumns.value === 1 && key === 'hours'),
  ),
)

function persist() {
  const ok = writeLayout(layout.value)
  if (!ok) {
    ElMessage({
      type: 'warning',
      message: '这台浏览器不允许保存布局，本次改动只在当前页面有效。',
      duration: 2400,
    })
  }
}

function toggleCard(key: OverviewCardKey) {
  if (cardMeta(key)?.locked) return
  const hidden = layout.value.hidden.includes(key)
  layout.value = {
    ...layout.value,
    hidden: hidden ? layout.value.hidden.filter((k) => k !== key) : [...layout.value.hidden, key],
  }
  persist()
  ElMessage({
    type: 'info',
    message: hidden
      ? `已显示「${CARD_TITLE[key]}」，位置还是原来的。`
      : `已隐藏「${CARD_TITLE[key]}」，在页头「布局」里能再打开。`,
    duration: 2000,
  })
}

function resetLayout() {
  layout.value = defaultLayout()
  clearLayout()
  persist()
  ElMessage({ type: 'success', message: '布局已恢复默认：顺序和隐藏都回来了。', duration: 2000 })
}

/* ── 拖拽（HTML5 DnD；只从手柄发起） ──────────────────────────────────── */
const draggingKey = ref<OverviewCardKey | null>(null)
const dropTargetKey = ref<OverviewCardKey | null>(null)
/** 键盘“抓住后移动”的启动位置，Esc 放回用 */
const keyboardOrigin = ref<OverviewCardKey[] | null>(null)
/**
 * 手柄的 ref：绑的是 <DsDragHandle> 组件实例（不是 DOM 元素），
 * 它通过 defineExpose({ focus }) 把内部按钮的焦点交出来。
 * 上一版按 `el instanceof HTMLElement` 判断，组件实例一律被丢掉，
 * 于是 focusHandle() 永远是空操作，Alt+← 之后焦点掉到 BODY。
 */
type HandleExposed = { focus: () => void }
const handleRefs = new Map<OverviewCardKey, HandleExposed>()

function setHandleRef(key: OverviewCardKey, el: unknown) {
  if (el && typeof (el as HandleExposed).focus === 'function') handleRefs.set(key, el as HandleExposed)
  else handleRefs.delete(key)
}

function focusHandle(key: OverviewCardKey) {
  handleRefs.get(key)?.focus()
}

function onDragStart(key: OverviewCardKey, e: DragEvent) {
  if (gridColumns.value === 1) {
    // 单列顺序是固定的（§12.4），拖了也不会变 —— 直接不给拖
    e.preventDefault()
    return
  }
  draggingKey.value = key
  if (e.dataTransfer) {
    e.dataTransfer.effectAllowed = 'move'
    e.dataTransfer.setData('text/plain', key)
  }
}

/**
 * 拖拽落点在栅格容器上统一判定（事件委托）：
 *   从事件目标往上找最近的 [data-card] —— 卡里还有手柄、链接、状态标签，逐个绑事件既啰嗦又容易漏。
 * 落点只看"放在哪张卡上"，不看坐标，4 列 / 2 列共用一套判定。
 */
function cardKeyOf(target: EventTarget | null): OverviewCardKey | null {
  const el = target instanceof Element ? target.closest('[data-card]') : null
  const key = el?.getAttribute('data-card')
  return key && key !== 'none' ? (key as OverviewCardKey) : null
}

function onGridDragOver(e: DragEvent) {
  if (!draggingKey.value) return
  const key = cardKeyOf(e.target)
  if (!key || key === draggingKey.value) {
    dropTargetKey.value = null
    return
  }
  e.preventDefault()
  if (e.dataTransfer) e.dataTransfer.dropEffect = 'move'
  dropTargetKey.value = key
}

function onGridDragLeave(e: DragEvent) {
  const key = cardKeyOf(e.target)
  if (key && dropTargetKey.value === key) dropTargetKey.value = null
}

/**
 * 落位（§12.6）：插入顺延，和键盘走同一个 moveCard。
 * 原位放开（或放到自己身上）不写存储、不提示。
 */
function onGridDrop(e: DragEvent) {
  const from = draggingKey.value
  const key = cardKeyOf(e.target)
  draggingKey.value = null
  dropTargetKey.value = null
  if (!from || !key || from === key) return
  e.preventDefault()
  commitOrder(moveCard(layout.value.order, from, key), from)
}

function onDragEnd() {
  draggingKey.value = null
  dropTargetKey.value = null
}

/** 同一张卡、同一个位置才算"没变"：不算变化就不写存储、不提示（§12.6） */
/**
 * 提交新顺序。
 * 注意 DOM 生命周期：重排后卡片会被挪到新位置，原先聚焦的手柄节点会被移除再插入，
 * 浏览器随即把焦点丢给 <body> —— 所以焦点必须等 DOM 补丁跑完之后再给，见 focusHandleSoon。
 */
function commitOrder(next: OverviewCardKey[], key: OverviewCardKey): boolean {
  if (next.join(',') === layout.value.order.join(',')) return false
  layout.value = { ...layout.value, order: next }
  persist()
  announce(key)
  focusHandleSoon(key)
  return true
}

/**
 * 等 Vue 把新的顺序补到 DOM 之后再聚焦同一张卡的手柄。
 * 这里用 requestAnimationFrame 而不是 nextTick：实测 nextTick 的回调仍可能早于
 * 浏览器完成"移除旧节点"这一步，焦点会在十几毫秒后被 <body> 接管。
 */
function focusHandleSoon(key: OverviewCardKey) {
  requestAnimationFrame(() => requestAnimationFrame(() => focusHandle(key)))
}

const liveMessage = ref('')

/** 读屏播报：每次重排后播一次「本周待办 移到第 3 个，共 6 个」 */
function announce(key: OverviewCardKey) {
  const index = visibleKeys.value.indexOf(key)
  if (index < 0) return
  liveMessage.value = `${CARD_TITLE[key]} 移到第 ${index + 1} 个，共 ${visibleKeys.value.length} 个`
}

/**
 * 方向键重排（§12.6）。一次按键 = 顺序里的一个位置（插入顺延，不交换）。
 *
 * 这里只按序号挪一步，不按"视觉上的下一行"挪两格：卡片跨列时（工时 2 格、动态 2 格），
 * 两列档下一行在序号上并不固定是 +2 —— 序号 +1 才是"下一个位置"，跟指针落点同一套语义。
 *   4 列 / 2 列：←/↑ 前一个位置，→/↓ 后一个位置；
 *   1 列：顺序固定，方向键不生效。
 * （上一版注释写「2 列 ↑/↓ 走两格」，与实现不符 —— 以实现为准改成这句。）
 */
function moveByKey(key: OverviewCardKey, direction: 'up' | 'down' | 'left' | 'right') {
  if (gridColumns.value === 1 || layout.value.hidden.includes(key)) return false
  const delta = direction === 'left' || direction === 'up' ? -1 : 1
  const index = layout.value.order.indexOf(key)
  const target = index + delta
  if (index < 0 || target < 0 || target >= layout.value.order.length) return false
  return commitOrder(moveCardToIndex(layout.value.order, key, target), key)
}

/**
 * 当前栅格列数：与 CSS 断点同源（design-tokens.css 的
 * --layout-bento-breakpoint-wide 1440px / -mid 768px，A3 §3.3）。改断点只改 token 与共享常量。
 */
const BP_WIDE = VIEWPORT.wideMin
const BP_MID = VIEWPORT.tabletMin
const viewportWidth = useViewportWidth()
const gridColumns = computed(() =>
  viewportWidth.value >= BP_WIDE ? 4 : viewportWidth.value >= BP_MID ? 2 : 1,
)

/**
 * 手柄键盘事件（§12.6 插入顺延语义）。
 *
 * 实测：headless 的合成键盘事件里，同一个按钮上的多个自定义 emit 只有第一个能兑现
 * （@move / @release / @cancel 都收不到，只有 @grab 生效），自动化没法验"抓住 → 挪 → 回车"。
 * 所以改成「页面在 .bento-grid 上捕获 keydown」：按 data-handle 找焦点所在的卡，
 * 行为集中在这一个函数里，既好读也能被探针覆盖。
 */
function onHandleKeydown(e: KeyboardEvent) {
  const target = e.target instanceof HTMLElement ? e.target.closest('[data-handle]') : null
  if (!(target instanceof HTMLElement)) return
  const key = target.getAttribute('data-handle') as OverviewCardKey | null
  if (!key) return
  const direction = ARROW_KEYS[e.key]
  if (direction) e.preventDefault()

  if (direction && e.altKey) {
    // 不必先抓住：Alt + 方向键直接挪一格并落位
    keyboardOrigin.value = null
    moveByKey(key, direction)
    return
  }

  switch (e.key) {
    case ' ':
    case 'Enter':
      e.preventDefault()
      if (keyboardOrigin.value) {
        onHandleDrop()
        ElMessage({ message: '已放下，顺序已经存好。', duration: 1200 })
      } else {
        keyboardOrigin.value = [...layout.value.order]
        ElMessage({
          message: `已抓稳「${CARD_TITLE[key]}」：方向键换位置，回车放下，Esc 取消。`,
          duration: 1800,
        })
      }
      break
    case 'Escape':
      e.preventDefault()
      onHandleCancel()
      break
    case 'Tab':
      // Tab 视同放下：焦点要走，先把顺序落定
      if (keyboardOrigin.value) onHandleDrop()
      break
    default:
      // 抓住态下方向键逐格挪（不落位）
      if (direction && keyboardOrigin.value) moveByKey(key, direction)
      break
  }
}

const ARROW_KEYS: Partial<Record<string, 'up' | 'down' | 'left' | 'right'>> = {
  ArrowUp: 'up',
  ArrowDown: 'down',
  ArrowLeft: 'left',
  ArrowRight: 'right',
}

function onHandleCancel() {
  if (keyboardOrigin.value) layout.value = { ...layout.value, order: keyboardOrigin.value }
  keyboardOrigin.value = null
}

function onHandleDrop() {
  if (!keyboardOrigin.value) return
  const changed = keyboardOrigin.value.join(',') !== layout.value.order.join(',')
  keyboardOrigin.value = null
  if (changed) ElMessage({ type: 'success', message: '布局已保存，下次打开还是这个顺序。', duration: 1600 })
}

/* ── 卡内交互 ─────────────────────────────────────────────────────────── */
const router = useRouter()
const userStore = useUserStore()

const todoRange = ref<'week' | 'today'>('today')
const todoOptions = [
  { label: '本周', value: 'week' },
  { label: '今天', value: 'today' },
]

/*
 * 「新建日程」：首页只负责把意图交给日程页（?create=1），表单是日程页的事。
 * 日程页接收 create=1 是交接项（见报告），首页这边保证按钮一定有去处、不会静默。
 */
function goTodoCreate() {
  void router.push({ path: '/schedule', query: { create: '1' } })
  ElMessage({ type: 'info', message: '打开日程页新建节点。', duration: 1600 })
}

/**
 * 「审批在途」：去采购页。计数来自统计接口的 inFlightCount（businessStatus=1|2，契约 §6.3），
 * query 里同时带上两个值，采购页按同一口径过滤，两边数字才能对上。
 */
function goApprovalCenter() {
  void router.push({ path: '/procurement', query: { businessStatus: '1,2' } })
}

/**
 * 上海时钟：刷新协调器（显式事件 / 可见 / 周期 / 午夜）触发时推进一次。
 * 日期与周窗口都从它派生，跨午夜后「今日考勤」和热力图 13 周窗口自动跟着换日期。
 */
function shanghaiNow(): Date {
  return new Date(
    new Date().toLocaleString('sv-SE', { timeZone: 'Asia/Shanghai' }).replace(' ', 'T'),
  )
}
const clock = ref(shanghaiNow())
const now = computed(() => clock.value)
const todayIso = computed(() => toISODate(now.value))
const weekStart = computed(() => startOfWeek(now.value))
const weekEnd = computed(() => addDays(weekStart.value, 6))

/* ── 真实数据加载 ─────────────────────────────────────────────────────── */
/*
 * 六块数据各走各的请求，并发加载：任何一块失败只影响它自己那张卡
 * （该卡显示「暂未取到」+ 重试），绝不回落到 src/mock（真实模式下 mock 是零引用）。
 *
 *   工时 / 值日 / 请假  ← /foray/attendance/week/my      同一周口径，一次请求
 *   本周待办            ← /foray/schedule/list-by-user-and-period，完整自然周 [周一 00:00, 下周一 00:00)
 *   今天                ← 同接口，独立窗口 [今天 00:00, 明天 00:00)；跨天日程在覆盖到的每天都会出现
 *   最近提醒            ← 同接口，rangeStart=当前时刻、rangeEnd=远端上限；前端再按 start >= 当前时刻筛（不截断到本周）
 *   采购在途           ← /foray/procurement/application/page（businessStatuses=1&2 一次请求，不拼页）
 *   采购统计/审批在途   ← /foray/procurement/application/statistics（一次聚合；金额是服务端字符串，前端不求和）
 *   待我审批（仅采购）  ← /bpm/task/todo-page?processDefinitionKey=foray_procurement（失败显示「—」，不是 0）
 *   战队动态           ← /system/notice/page
 *   昵称               ← /system/user/simple-list
 *
 * 每条加载都有递增序号：只有最新一次请求能写数据/错误/loading（乱序返回不会污染，契约 §6.4）。
 * 失败不保留上一次的值——「未知」就是未知，不拿旧数或 0 冒充。
 */
const REMINDER_RANGE_END = '9999-12-31 23:59:59'
const PROCUREMENT_PROCESS_KEY = 'foray_procurement'

const week = ref<AttendanceWeekVO | null>(null)
const weekSchedules = ref<OverviewSchedule[]>([])
const todaySchedules = ref<OverviewSchedule[]>([])
const reminderSchedules = ref<OverviewSchedule[]>([])
const reminderCutoffMs = ref(Date.now())
const procurements = ref<InFlightProcurement[]>([])
const procurementStats = ref<ProcurementStatisticsVO | null>(null)
const procurementTodoCount = ref<number | null>(null)
const procurementTodoError = ref('')
const announcements = ref<SystemNoticeVO[]>([])
const userNameMap = ref<Map<number, string>>(new Map())

const loading = ref({ week: true, procurement: true, announcement: true, approval: true, todo: true })
const scheduleLoading = ref({ week: true, today: true, reminder: true })

const scheduleError = ref({ week: '', today: '', reminder: '' })
const weekError = ref('')
const procurementError = ref('')
const statsError = ref('')

/* 新增三卡：我的待归还（仅本人） / 13 周热力图 + 今日考勤（同一次 /heatmap/my） */
const advance = ref<MyAdvanceSummary | null>(null)
const advanceError = ref('')
const advanceLoading = ref(true)
const heatmap = ref<HeatmapRespVO | null>(null)
const heatmapError = ref('')
const heatmapLoading = ref(true)

const requestSeq = {
  week: 0,
  scheduleWeek: 0,
  scheduleToday: 0,
  scheduleReminder: 0,
  procurement: 0,
  stats: 0,
  todo: 0,
  announcement: 0,
  names: 0,
  advance: 0,
  heatmap: 0,
}

function begin(key: keyof typeof requestSeq): number {
  requestSeq[key] += 1
  return requestSeq[key]
}

function errorText(reason: unknown): string {
  return toUserMessage(reason, '网络异常，请检查网络后重试')
}

function failed(what: string, reason: unknown) {
  ElMessage.error(`${what}加载失败：${errorText(reason)}`)
}

/** 昵称：真实用户表；没拉到就显示 `用户#id`（绝不显示 mock 假名） */
function displayNameOf(id: number | null | undefined): string {
  if (id === null || id === undefined) return '未知成员'
  return userNameMap.value.get(id) ?? userPlaceholder(id)
}

/** 登录用户（页首「某某的账号」）：store 里有就用，没有就等昵称表；都没有则只说「当前账号」 */
const accountName = computed(() => {
  const id = userStore.user?.id
  if (id !== undefined) return userNameMap.value.get(id) ?? userStore.user?.nickname ?? userPlaceholder(id)
  return '当前账号'
})

async function loadWeek() {
  const token = begin('week')
  loading.value.week = true
  weekError.value = ''
  try {
    const data = await getOverviewWeekApi(toISODate(weekStart.value))
    if (token !== requestSeq.week) return
    week.value = data
  } catch (reason) {
    if (token !== requestSeq.week) return
    // 失败保留旧值（顶部失败条 + 重试）；只有首次就失败才弹提示，避免每次刷新都吵
    weekError.value = errorText(reason)
    if (week.value === null) failed('本周工时', reason)
  } finally {
    if (token === requestSeq.week) loading.value.week = false
  }
}

type ScheduleBlock = 'week' | 'today' | 'reminder'

/** 三个日程窗口各自取数、各自保存错误与 loading（互不覆盖） */
async function loadScheduleBlock(block: ScheduleBlock) {
  const seqKey =
    block === 'week' ? 'scheduleWeek' : block === 'today' ? 'scheduleToday' : 'scheduleReminder'
  const target =
    block === 'week' ? weekSchedules : block === 'today' ? todaySchedules : reminderSchedules
  const token = begin(seqKey)
  scheduleLoading.value[block] = true
  scheduleError.value[block] = ''
  try {
    let data: OverviewSchedule[]
    if (block === 'reminder') {
      const clock = new Date()
      reminderCutoffMs.value = clock.getTime()
      data = await getOverviewSchedulesApi({
        rangeStart: toLocalDateTime(clock),
        rangeEnd: REMINDER_RANGE_END,
      })
    } else {
      const winStart = block === 'week' ? weekStart.value : startOfDay(now.value)
      const winEnd = block === 'week' ? addDays(weekStart.value, 7) : addDays(startOfDay(now.value), 1)
      data = await getOverviewSchedulesApi({
        rangeStart: toLocalDateTime(winStart),
        rangeEnd: toLocalDateTime(winEnd),
      })
    }
    if (token !== requestSeq[seqKey]) return
    target.value = data
  } catch (reason) {
    if (token !== requestSeq[seqKey]) return
    // 保留上一次成功的数据；空态文案由 scheduleError 决定（没取到不等于没有）
    scheduleError.value[block] = errorText(reason)
  } finally {
    if (token === requestSeq[seqKey]) scheduleLoading.value[block] = false
  }
}

async function loadProcurements() {
  const token = begin('procurement')
  loading.value.procurement = true
  procurementError.value = ''
  try {
    const data = await getInFlightProcurementsApi(5)
    if (token !== requestSeq.procurement) return
    procurements.value = data
  } catch (reason) {
    if (token !== requestSeq.procurement) return
    procurementError.value = errorText(reason)
  } finally {
    if (token === requestSeq.procurement) loading.value.procurement = false
  }
}

async function loadProcurementStats() {
  const token = begin('stats')
  loading.value.approval = true
  statsError.value = ''
  try {
    const data = await getProcurementStatisticsApi()
    if (token !== requestSeq.stats) return
    procurementStats.value = data
  } catch (reason) {
    if (token !== requestSeq.stats) return
    statsError.value = errorText(reason)
  } finally {
    if (token === requestSeq.stats) loading.value.approval = false
  }
}

async function loadProcurementTodo() {
  const token = begin('todo')
  loading.value.todo = true
  procurementTodoError.value = ''
  try {
    const count = await getMyTodoCountApi(PROCUREMENT_PROCESS_KEY)
    if (token !== requestSeq.todo) return
    procurementTodoCount.value = count
  } catch (reason) {
    if (token !== requestSeq.todo) return
    // 保留上一次的计数（顶部失败条提示是旧值）；没取到不等于 0
    procurementTodoError.value = errorText(reason)
  } finally {
    if (token === requestSeq.todo) loading.value.todo = false
  }
}

const newsError = ref(false)
async function loadAnnouncements() {
  const token = begin('announcement')
  loading.value.announcement = true
  newsError.value = false
  try {
    const data = await getAnnouncementsApi(3)
    if (token !== requestSeq.announcement) return
    announcements.value = data
  } catch (reason) {
    if (token !== requestSeq.announcement) return
    newsError.value = true
    if (!announcements.value.length) failed('战队动态', reason)
  } finally {
    if (token === requestSeq.announcement) loading.value.announcement = false
  }
}

async function loadUserNames() {
  const token = begin('names')
  try {
    const map = await getUserNameMapApi()
    if (token !== requestSeq.names) return
    userNameMap.value = map
  } catch (reason) {
    if (token !== requestSeq.names) return
    userNameMap.value = new Map()
    failed('成员昵称', reason)
  }
}

/** 我的待归还（A3 §5.3）：所有登录用户仅本人，不传 userId，不做权限门控 */
async function loadAdvance() {
  const token = begin('advance')
  advanceLoading.value = true
  advanceError.value = ''
  try {
    const data = await getMyAdvanceSummaryApi()
    if (token !== requestSeq.advance) return
    advance.value = data
  } catch (reason) {
    if (token !== requestSeq.advance) return
    advanceError.value = errorText(reason)
    if (advance.value === null) failed('我的待归还', reason)
  } finally {
    if (token === requestSeq.advance) advanceLoading.value = false
  }
}

/** 近 13 周热力图窗口：今天-84 天 ~ 今天（按上海日期，随午夜重算） */
const heatmapRange = computed(() => ({
  startDate: toISODate(addDays(toDate(todayIso.value), -84)),
  endDate: todayIso.value,
}))

/** 本人热力图（工作台只调 getMyHeatmapApi，不传 userId）；今日考勤卡复用同一次响应 */
async function loadHeatmap() {
  const token = begin('heatmap')
  heatmapLoading.value = true
  heatmapError.value = ''
  try {
    const data = await getMyHeatmapApi(heatmapRange.value)
    if (token !== requestSeq.heatmap) return
    heatmap.value = data
  } catch (reason) {
    if (token !== requestSeq.heatmap) return
    heatmapError.value = errorText(reason)
    if (heatmap.value === null) failed('出勤热力图', reason)
  } finally {
    if (token === requestSeq.heatmap) heatmapLoading.value = false
  }
}

async function loadOverview() {
  await Promise.allSettled([
    loadWeek(),
    loadScheduleBlock('week'),
    loadScheduleBlock('today'),
    loadScheduleBlock('reminder'),
    loadProcurements(),
    loadProcurementStats(),
    loadProcurementTodo(),
    loadAnnouncements(),
    loadUserNames(),
    loadAdvance(),
    loadHeatmap(),
  ])
}

/** 重试整块采购加载（列表 + 统计 + 采购待办）：只重拉当前口径，不叠加状态 */
function retryProcurementBlock() {
  void Promise.allSettled([loadProcurements(), loadProcurementStats(), loadProcurementTodo()])
}

/** 签到/签退成功后派发数据变更事件：工作台统一协调器立即重取（请求中则标 dirty 补取） */
function onPunched() {
  notifyDataChanged('attendance', { reason: 'mutation', source: 'overview' })
}

/* ── 统一刷新协调器（A3 §5.4） ────────────────────────────────────────── */
/*
 * 首屏、显式数据变更事件（同页 CustomEvent + 跨标签 storage）、可见/聚焦（≥30s 被动节流）、
 * 可见期 60s 周期、上海午夜，都归口到这里 → 整页 9 卡一起重取。
 * - 请求在途又收到触发：只标 dirty，本次结束后补取一次（不并发、不丢事件）；
 * - 重取期间保留旧值，页头显示「更新中…」；每张卡失败各自保留旧值并由顶部失败条统一提示；
 * - 每块仍有递增序号，晚到的旧响应不会覆盖新响应。
 */
const overviewRefreshing = ref(false)
const overviewLoaded = ref(false)
let overviewInFlight = false
let overviewDirty = false

async function refreshOverview() {
  if (overviewInFlight) {
    overviewDirty = true
    return
  }
  overviewInFlight = true
  if (overviewLoaded.value) overviewRefreshing.value = true
  try {
    await loadOverview()
    overviewLoaded.value = true
  } finally {
    overviewInFlight = false
    overviewRefreshing.value = false
    if (overviewDirty) {
      overviewDirty = false
      void refreshOverview()
    }
  }
}

let unsubscribeRefresh: (() => void) | null = null

onMounted(() => {
  unsubscribeRefresh = subscribeRefresh({
    domain: 'all',
    onRefresh: () => {
      // 每次总线触发（含上海午夜）都重算一次日期；今日考勤/热力图窗口随之更新
      clock.value = shanghaiNow()
      void refreshOverview()
    },
  })
  void refreshOverview()
})

onBeforeUnmount(() => {
  unsubscribeRefresh?.()
  unsubscribeRefresh = null
})

/* ── 本周工时（唯一亮点所在的卡） ─────────────────────────────────────── */
/*
 * 这一卡的三个数字与 /attendance 周表合计必须是同一口径（captain 会在两页之间对数字）：
 * 同样走 helpers.ts 的 weekMinutes / weekProgress / dayMinutes —— 分钟 → 「Xh Ym」，
 * 只差最后一步排版（首页把 h 与 m 拆成两个字节，单位用 12px 次白、不留空格）。
 */
const hasWeek = computed(() => week.value !== null)
/** 接口没回来时用一份零值占位：卡片显示 0h 而不是 NaN，`hasWeek` 决定文案说「未取到」 */
const EMPTY_WEEK: AttendanceWeekVO = {
  userId: 0,
  weekStartDate: '',
  weekEndDate: '',
  settled: false,
  workedHours: 0,
  workedMinutes: 0,
  requiredMinutesPerWeek: 0,
  requiredHours: 0,
  metRequired: false,
  onLeave: false,
  leaveDays: 0,
  anomalyDays: 0,
  days: [],
  leaveDates: [],
  dutyUserIds: [],
}
const progress = computed(() =>
  hasWeek.value ? weekProgress(week.value as AttendanceWeekVO) : weekProgress(EMPTY_WEEK),
)
const workedMinutes = computed(() => progress.value.minutes)
const requiredMinutes = computed(() => progress.value.required)
const remainingMinutes = computed(() => progress.value.remaining)
const weekDaysRaw = computed(() => week.value?.days ?? [])
/** 打卡异常天数（请假不算异常，异常是 anomalySessions > 0） */
const anomalyDayCount = computed(() => weekDaysRaw.value.filter((d) => (d.anomalySessions ?? 0) > 0).length)
const todayMinutes = computed(() => {
  const today = weekDaysRaw.value.find((d) => d.workDate === todayIso.value)
  return today ? dayMinutes(today) : 0
})

const weekTone = computed<StatusTone>(() => {
  if (!hasWeek.value) return 'neutral'
  if (week.value?.metRequired) return 'ok'
  return week.value?.settled ? 'fault' : 'attention'
})

const weekDayGaps = computed(() => Math.max(7 - (now.value.getDay() || 7), 0))

const weekStatusLabel = computed(() => {
  if (!hasWeek.value) return loading.value.week ? '加载中' : '未取到'
  if (week.value?.metRequired) return week.value.settled ? '已达标，本周已结算' : '已达标'
  if (week.value?.settled) return '未达标'
  return `还差 ${formatSpan(remainingMinutes.value)}`
})

const weekHint = computed(() => `核账日 ${formatWeekday(weekEnd.value)} 23:59`)
const weekStatusText = computed(() => {
  if (week.value?.metRequired) return weekStatusLabel.value
  return week.value?.settled ? `${weekStatusLabel.value}，已核账` : weekStatusLabel.value
})

/** ≥1440 断点：卡里排得下完整的状态行，窄屏只留状态词（行内折行，不省略） */
const isWide = computed(() => viewportWidth.value >= BP_WIDE)
const heroHint = computed(() => (isWide.value ? weekHint.value : ''))
const heroStatus = computed(() => (isWide.value ? weekStatusText.value : weekStatusLabel.value))

/** 「第 N 周，还剩 X 天补齐 3h30m」——数字走衬线 tabular，单位 12px 次白 */
const headline = computed(() => {
  const weekNo = String(isoWeekNumber(now.value))
  const [gapH, gapM] = hoursMinutesParts(remainingMinutes.value)
  // 本周接口没拉到时只说这一句，不编数字
  if (!hasWeek.value) return [{ text: `第 ${weekNo} 周，本周工时暂未取到` }]
  if (week.value?.metRequired) {
    const [requiredH] = hoursMinutesParts(requiredMinutes.value)
    return [{ text: `第 ${weekNo} 周已记满 ` }, { value: requiredH, unit: 'h' }, { text: '，本周核账已清' }]
  }
  if (week.value?.settled) {
    const parts: StatSegment[] = [{ text: `第 ${weekNo} 周已核账，差 ` }, { value: gapH, unit: 'h' }]
    if (gapM) parts.push({ value: gapM, unit: 'm' })
    return parts
  }
  const parts: StatSegment[] = [
    { text: `第 ${weekNo} 周，` },
    { br: true },
    { text: '还剩 ' },
    { value: String(weekDayGaps.value) },
    { text: ' 天补齐 ' },
    { value: gapH, unit: 'h' },
  ]
  if (gapM) parts.push({ value: gapM, unit: 'm' })
  return parts
})

/** 分钟 → 小时整数 + 余分钟（与 formatSpan 同样的取整，只是拆成两段好排版） */
function hoursMinutesParts(total: number): [string, string] {
  const minutes = Math.max(Math.round(total), 0)
  const h = Math.floor(minutes / 60)
  const m = minutes % 60
  return [String(h), m ? String(m) : '']
}

/** 「已记录 / 门槛 / 今日」三格：数值 + 12px 单位，不留空格 */
const weekStats = computed(() => {
  const [workedH, workedM] = hoursMinutesParts(workedMinutes.value)
  const [requiredH] = hoursMinutesParts(requiredMinutes.value)
  const [todayH, todayM] = hoursMinutesParts(todayMinutes.value)
  return { workedH, workedM, requiredH, todayH, todayM }
})

const weekDays = computed(() =>
  weekDaysRaw.value.map((day) => ({
    iso: day.workDate,
    label: formatWeekday(day.workDate).replace('周', ''),
    minutes: dayMinutes(day),
    today: day.workDate === todayIso.value,
    future: day.workDate > todayIso.value,
  })),
)

/**
 * 值日卡下方的两枚小标签：本周请假 / 本周打卡异常，都来自 /attendance/week/my，
 * 没有就不占行（避免一排空标签）。用完即弃，只是「本周有什么要注意的」。
 */
const weekFlags = computed(() => {
  const flags: { key: string; tone: StatusTone; label: string }[] = []
  const abnormal = weekDaysRaw.value.find((d) => (d.anomalySessions ?? 0) > 0)
  if (abnormal) {
    const tone = attendanceDayToneOf(abnormal)
    flags.push({ key: 'anomaly', tone: tone.tone, label: `${formatWeekday(abnormal.workDate)} ${tone.label}` })
  }
  if (leaveDates.value.length) {
    flags.push({ key: 'leave', tone: 'attention', label: `本周请假 ${leaveDates.value.length} 天` })
  }
  return flags
})

/** 整周零工时：柱区没有一根柱子时给一条参照线，别让那块变成一块空黑板 */
const weekHasMinutes = computed(() => weekDays.value.some((d) => d.minutes > 0))

/* 柱高基准：取「日门槛的一半」与「本周最忙一天」的较大者。
   团队在场时间通常每天 2–6 小时，用 6h 作分母会把柱子全压成一条线 */
const maxDayMinutes = computed(() => {
  const busiest = Math.max(...weekDays.value.map((d) => d.minutes))
  /* 末尾的 60 = 一小时：只打过 10 分钟卡时，柱子也还有 ≥2px，不至于读成 0 */
  return Math.max(busiest, requiredMinutes.value / 5 / 2, 60)
})

function barPercent(minutes: number): string {
  if (!minutes) return '0%'
  return `${Math.max((minutes / maxDayMinutes.value) * 100, 4)}%`
}

/* ── 本周待办 / 今天 / 最近提醒（日程） ───────────────────────────────── */
/** 已取消（status=2）不进待办；已完成由 displayStatus 判断 */
const openSchedules = computed(() => {
  const seen = new Map<string, OverviewSchedule>()
  ;[...weekSchedules.value, ...todaySchedules.value, ...reminderSchedules.value].forEach((s) => {
    if (s.status !== 2) seen.set(String(s.id), s)
  })
  return [...seen.values()]
})

/** 没有开始时间的排到最后（后端会回填 startTime，这里只是兜底） */
function sortAtMs(item: OverviewSchedule): number {
  return item.sortAt ?? Number.POSITIVE_INFINITY
}

/** 后端 displayStatus 的终态词（api/schedule.ts: 待进行 / 进行中 / 已结束 / 已取消）：已结束的不算待办 */
const isFinished = (item: OverviewSchedule) =>
  item.displayStatus === '已完成' || item.displayStatus === '已结束'

/**
 * 半开窗口相交（契约 §6.1）：日程覆盖到窗口 [winStart, winEnd) 的判定是
 * start < winEnd && end >= winStart；跨天日程在覆盖到的每一天都出现。时间不可用的不参与。
 */
function overlaps(item: OverviewSchedule, winStart: number, winEnd: number): boolean {
  return item.startMs !== null && item.endMs !== null && item.startMs < winEnd && item.endMs >= winStart
}

const weekWindow = computed(() => ({
  start: weekStart.value.getTime(),
  end: addDays(weekStart.value, 7).getTime(),
}))
const todayWindow = computed(() => {
  const start = startOfDay(now.value)
  return { start: start.getTime(), end: addDays(start, 1).getTime() }
})

const scheduleById = computed(() => {
  const map = new Map<string, OverviewSchedule>()
  openSchedules.value.forEach((s) => map.set(String(s.id), s))
  return map
})

/** 完整自然周 [周一 00:00, 下周一 00:00)：本周已过去的日期也在内（按既有 displayStatus 规则） */
const weekItems = computed(() =>
  weekSchedules.value
    .filter(
      (s) =>
        s.status !== 2 &&
        !isFinished(s) &&
        overlaps(s, weekWindow.value.start, weekWindow.value.end),
    )
    .sort((a, b) => sortAtMs(a) - sortAtMs(b)),
)

/** 今天 [今天 00:00, 明天 00:00)：独立窗口，跨天日程按覆盖到的天判定 */
const todayItems = computed(() =>
  todaySchedules.value
    .filter(
      (s) =>
        s.status !== 2 &&
        !isFinished(s) &&
        overlaps(s, todayWindow.value.start, todayWindow.value.end),
    )
    .sort((a, b) => sortAtMs(a) - sortAtMs(b)),
)

const todoErrorText = computed(() => scheduleError.value[todoRange.value])
const todoLoadingNow = computed(() => scheduleLoading.value[todoRange.value])
const todoItems = computed(() => (todoRange.value === 'today' ? todayItems.value : weekItems.value))

/** 一条日程的「周几 时刻」；只有日期时只给日期，完全没有时如实说未定 */
function scheduleWhen(item: OverviewSchedule): string {
  if (!item.date) return '日期未定'
  const day = formatWeekday(item.date)
  if (!item.time) return `${day}（全天）`
  return `${day} ${item.time}${item.endTime ? `–${item.endTime}` : ''}`
}

function scheduleStatus(scheduleId: string | number): StatusDescriptor {
  const item = scheduleById.value.get(String(scheduleId))
  return item ? scheduleToneOf(item) : { tone: 'neutral', label: '—' }
}

/** 详情在日程页：首页只负责把用户送过去（日程页接收 ?focus=<id> 是交接项） */
function toSchedule(scheduleId: string | number) {
  const item = scheduleById.value.get(String(scheduleId))
  if (!item) return
  void router.push({ path: '/schedule', query: { focus: String(item.id) } })
  ElMessage({ type: 'info', message: `${item.name}：${scheduleWhen(item)}，去日程页查看。`, duration: 1800 })
}

/**
 * 格子固定 5×44px，头 ~56px（标题 + meta + 分段控件那一行），内容区 ≈ 160px：
 * 「本周」一条两行（名称 + 时间）≈ 50px → 3 条；「今天」一条一行 ≈ 34px → 5 条。
 * 数值按实测的溢出线取整，宁可少一条也不让最后一行被裁。
 */
const todoLimit = computed(() => (todoRange.value === 'week' ? 3 : 5))

const todoEmptyTitle = computed(() => (todoRange.value === 'today' ? '今天没有待办。' : '本周没有待办。'))
const todoEmptyDescription = computed(() =>
  todoRange.value === 'today' ? '切到「本周」看看后面几天。' : '排一个节点，队员会收到提醒。',
)

/** 失败 = 未知（不是 0、也不是「没有待办」），给原因和重试；重试开始即清错（契约 §6.1/§6.4） */
const todoMetaText = computed(() => {
  if (!todoItems.value.length && (todoErrorText.value || todoLoadingNow.value)) return '— 个未完成'
  return `${todoItems.value.length} 个未完成`
})
const todoEmptyTitleText = computed(() => {
  if (todoErrorText.value) return todoRange.value === 'today' ? '今天待办暂未取到。' : '本周待办暂未取到。'
  if (todoLoadingNow.value) return '读取日程中…'
  return todoEmptyTitle.value
})
const todoEmptyDescriptionText = computed(() =>
  todoErrorText.value ? `${todoErrorText.value}（没取到不等于没有待办）` : todoEmptyDescription.value,
)
const todoEmptyActionText = computed(() => (todoErrorText.value ? '重试' : '新建日程'))

function onTodoEmptyAction() {
  if (todoErrorText.value) {
    void loadScheduleBlock(todoRange.value === 'today' ? 'today' : 'week')
    return
  }
  goTodoCreate()
}

const hiddenTodoCount = computed(() => Math.max(0, todoItems.value.length - todoLimit.value))

/* ── 采购在途 ─────────────────────────────────────────────────────────── */
/** 在途 = 已提交(1) + 审批中(2)（与统计接口 inFlightCount 同口径）；api 层已单次请求 + 过滤，这里只兜底 */
const PENDING_STATUS = [1, 2]
const procurementInFlight = computed(() => procurements.value.filter((p) => PENDING_STATUS.includes(p.businessStatus)))
/** 采购卡只有 5 行高（168px 内容区）：meta 一行 + 4 条紧凑行，再多就顶穿卡底 */
const procurementLimit = computed(() => (viewportWidth.value < BP_WIDE ? 3 : 4))

/** 卡片 meta 用服务端统计（一次聚合，契约 §6.3）：条数/金额都是「已审批及以后 3/6/7」口径 */
const procurementMeta = computed(() => {
  const stats = procurementStats.value
  if (!stats) {
    if (procurementError.value || statsError.value) return '采购在途暂未取到'
    return loading.value.approval ? '读取采购概览中…' : '采购概览暂未取到'
  }
  return `在途 ${stats.inFlightCount} 张 · 已审批及以后 ${stats.approvedCount} 张 · 合计 ${formatAmount(stats.approvedAmount)}`
})

/** 还有多少张在途没排进卡片：按统计接口的 inFlightCount 算（不能拿只取了 5 条的本页长度算） */
const hiddenProcurementCount = computed(() => {
  const stats = procurementStats.value
  if (!stats) return 0
  return Math.max(0, stats.inFlightCount - Math.min(procurementInFlight.value.length, procurementLimit.value))
})

const procurementEmpty = computed(() => {
  if (procurementError.value && !procurementInFlight.value.length) {
    return {
      title: '采购在途暂未取到。',
      description: `${procurementError.value}（没取到不等于没有在途单据）`,
      actionText: '重试',
    }
  }
  if (loading.value.procurement) {
    return { title: '读取采购单中…', description: '', actionText: '' }
  }
  return { title: '没有在途的采购单。', description: '发起一张，组长会收到审批提醒。', actionText: '发起采购' }
})

function onProcurementEmptyAction() {
  if (procurementError.value) {
    retryProcurementBlock()
    return
  }
  if (!loading.value.procurement) goProcurementCreate()
}

/** 审批在途条数：统计失败/未回来显示「—」，不显示 0（契约 §6.3） */
const approvalCountText = computed(() =>
  procurementStats.value ? String(procurementStats.value.inFlightCount) : '—',
)

/** 我的采购待办（仅本人、仅采购流程的 BPM 待办）：失败/未回来显示「—」 */
const procurementTodoText = computed(() =>
  procurementTodoCount.value === null ? '—' : String(procurementTodoCount.value),
)

/** 「发起采购」：同一条最小侵入路线，交给采购页的发起入口 */
function goProcurementCreate() {
  void router.push({ path: '/procurement', query: { create: '1' } })
  ElMessage({ type: 'info', message: '打开采购页发起申请。', duration: 1600 })
}

/** 详情在采购页：最小侵入地带 ?id=<单据 id>（采购页接收 query 是交接项） */
function openProcurement(item: InFlightProcurement) {
  void router.push({ path: '/procurement', query: { id: String(item.id) } })
  ElMessage({ type: 'info', message: `${item.applicationNo}：在采购页查看详情。`, duration: 1600 })
}

/* ── 今日值日 ─────────────────────────────────────────────────────────── */
/** 值日来自本周接口的 dutyUserIds；请假来自 leaveDates（同一次请求） */
const dutyUserIds = computed(() => week.value?.dutyUserIds ?? [])
/** 本周请假日期（后端 leaveDates）：值日卡下方「本周请假 N 天」用 */
const leaveDates = computed(() => week.value?.leaveDates ?? [])
const dutyLabel = computed(() => {
  if (!hasWeek.value) return loading.value.week ? '加载中' : '值日安排暂未取到'
  if (!dutyUserIds.value.length) return '今天没人轮值'
  return dutyUserIds.value.map((id) => displayNameOf(id)).join('、')
})

/* ── 最近提醒（日程里未来的节点） ─────────────────────────────────────── */
/** 全部未来节点：start >= 当前时刻（不是今天零点），升序；取消/已结束不算 */
const futureItems = computed(() =>
  reminderSchedules.value
    .filter(
      (s) =>
        s.status !== 2 &&
        !isFinished(s) &&
        s.startMs !== null &&
        s.startMs >= reminderCutoffMs.value,
    )
    .sort((a, b) => sortAtMs(a) - sortAtMs(b)),
)

const reminderErrorText = computed(() => scheduleError.value.reminder)

const reminders = computed(() =>
  futureItems.value.slice(0, 2).map((s) => ({
    id: s.id,
    name: s.name,
    day: s.date ? formatWeekday(s.date) : '',
    // 没日期的只说「日期未定」；有日期没时刻（全天）只说「全天」——不拼空串，也不填今天的时刻
    when: !s.date ? '日期未定' : s.time ? `${s.time} 开始` : '全天',
    status: scheduleToneOf(s),
  })),
)

/** 「后面还有 N 个节点」= 全部未来节点里没显示的（独立于本周窗口，不截断） */
const futureScheduleCount = computed(() => futureItems.value.length)

/* ── 战队动态（只有发布时间） ─────────────────────────────────────────── */
/** 公告时间是毫秒时间戳（yudao），统一 normalize 成页面口径再交给 formatPublished */
const newsItems = computed(() =>
  announcements.value.map((item) => ({
    id: item.id,
    title: item.title || '未命名公告',
    time: normalizeDateTime(item.createTime),
  })),
)

/* ── 今日考勤 / 我的待归还 / 个人出勤热力图（A3 §5.3，A1 v3.4 / A2 v1.5） ── */
const TODAY_STATUS: Record<HeatmapStatus, { tone: StatusTone; label: string }> = {
  PRESENT: { tone: 'ok', label: '已签到' },
  LEAVE: { tone: 'progress', label: '请假' },
  EXCEPTION: { tone: 'attention', label: '打卡异常' },
  REST_DAY: { tone: 'neutral', label: '休息日' },
  NO_DATA: { tone: 'neutral', label: '未签到' },
  NOT_JOINED: { tone: 'neutral', label: '未加入' },
  LEFT: { tone: 'neutral', label: '已离队' },
  FUTURE: { tone: 'neutral', label: '未到日期' },
}

/** 今日考勤：数据取本人热力图（/heatmap/my）里的今日日项，不单独发请求 */
const todayDay = computed<HeatmapDayItem | null>(() => {
  const days = heatmap.value?.days ?? []
  return days.find((d) => d.date === todayIso.value) ?? null
})
const todayAttendanceLabel = computed(() => {
  const day = todayDay.value
  if (!day) return '未签到'
  if (day.status === 'PRESENT') return day.lastCheckOutAt ? '已签退' : '已签到'
  return TODAY_STATUS[day.status]?.label ?? '未签到'
})
const todayAttendanceTone = computed<StatusTone>(() => {
  const day = todayDay.value
  return day ? (TODAY_STATUS[day.status]?.tone ?? 'neutral') : 'neutral'
})
const todayAttendanceMinutes = computed(() => {
  const day = todayDay.value
  if (!day) return ''
  return `有效 ${formatSpan(day.effectiveMinutes)} · 实际 ${formatSpan(day.actualMinutes)}`
})
const todayAttendanceHint = computed(() => {
  const day = todayDay.value
  if (!day) return ''
  if (day.firstCheckInAt) return `首次签到 ${day.firstCheckInAt.slice(11, 16)}`
  return day.status === 'LEAVE' ? '今日已登记请假' : '还没有签到记录'
})

/* 我的待归还（advance 卡）：金额是服务端两位小数字符串，只展示不做浮点运算 */
const ADVANCE_ZERO = /^0+(\.0+)?$/
function advanceIsZero(amount: string | null | undefined): boolean {
  return amount !== null && amount !== undefined && ADVANCE_ZERO.test(String(amount).trim())
}
const advanceHasPending = computed(() => {
  const a = advance.value
  if (!a) return false
  return (
    !advanceIsZero(a.pendingReturnAmount) ||
    (a.unsettledCount ?? 0) > 0 ||
    (a.pendingConfirmCount ?? 0) > 0 ||
    !advanceIsZero(a.pendingConfirmAmount)
  )
})
const advancePendingReturnLink = {
  path: '/procurement',
  query: { tab: 'advances', status: 'pending_return' },
}
const advancePendingConfirmLink = computed(() => {
  const query: Record<string, string> = { tab: 'advances', status: 'pending_confirm' }
  const returnId = advance.value?.pendingConfirmReturnId
  if (returnId !== null && returnId !== undefined) query.returnId = String(returnId)
  return { path: '/procurement', query }
})
/** 异议冻结计入 pendingConfirm 计数/金额；异议项单独给出 objected 筛选入口（A3 §5.2） */
const advanceObjectedLink = {
  path: '/procurement',
  query: { tab: 'advances', status: 'objected' },
}
const advanceDisputedText = computed(() => {
  const a = advance.value
  if (!a || !a.disputedAmount || advanceIsZero(a.disputedAmount)) return ''
  return formatAmount(a.disputedAmount)
})

/* 个人出勤热力图：近 13 周，周一~周日成列；level 0/1–119/120–239/240–359/≥360 分钟（A2 v1.5） */
const HEATMAP_LEGEND: { level: 0 | 1 | 2 | 3 | 4; label: string }[] = [
  { level: 0, label: '0' },
  { level: 1, label: '1–119' },
  { level: 2, label: '120–239' },
  { level: 3, label: '240–359' },
  { level: 4, label: '≥360' },
]
const heatmapNotJoined = computed(() => heatmap.value?.membership?.status === 'NOT_JOINED')
const heatmapDegraded = computed(
  () => heatmap.value?.membership?.source === 'UNAVAILABLE' || heatmap.value?.membership?.status === 'UNKNOWN',
)
const heatmapSummary = computed(() => {
  const summary = heatmap.value?.summary
  if (!summary) return null
  if (
    typeof summary.monthAttendanceDays !== 'number' ||
    typeof summary.monthEffectiveMinutes !== 'number'
  ) {
    return null
  }
  return {
    attendanceDays: summary.monthAttendanceDays,
    effectiveHours: (summary.monthEffectiveMinutes / 60).toFixed(1),
  }
})
const heatmapMetaText = computed(() => {
  const summary = heatmapSummary.value
  if (!summary) return ''
  if (heatmapDegraded.value) {
    const days = summary.attendanceDays > 0 ? `≥${summary.attendanceDays}` : '—'
    const hours = Number(summary.effectiveHours) > 0 ? `≥${summary.effectiveHours}` : '—'
    return `本月出勤 ${days} 天 · 有效工时 ${hours}h（身份信息暂不可用）`
  }
  return `本月出勤 ${summary.attendanceDays} 天 · 有效工时 ${summary.effectiveHours}h`
})

interface HeatmapCell {
  date: string
  level?: 0 | 1 | 2 | 3 | 4
  label?: string
  today?: boolean
  /** 在 13 周窗口内才给日期深链；窗口外的空白格只占位 */
  linkable: boolean
  uncertain?: boolean
}
const heatmapColumns = computed<HeatmapCell[][]>(() => {
  const days = heatmap.value?.days ?? []
  if (!days.length) return []
  const byDate = new Map(days.map((d) => [d.date, d]))
  const start = startOfWeek(toDate(days[0].date))
  const cols: HeatmapCell[][] = []
  for (let week = 0; week < 13; week += 1) {
    const col: HeatmapCell[] = []
    for (let weekday = 0; weekday < 7; weekday += 1) {
      const date = toISODate(addDays(start, week * 7 + weekday))
      const item = byDate.get(date)
      const linkable = date <= todayIso.value && date >= days[0].date
      const uncertain = !!item && heatmapDegraded.value && item.status === 'NO_DATA'
      const cellLabel = item
        ? uncertain
          ? `${date} ${formatWeekday(date)} 数据可能不完整（身份信息暂不可用）`
          : `${date} ${formatWeekday(date)} ${formatSpan(item.effectiveMinutes)}`
        : linkable
          ? `${date} 无出勤数据`
          : undefined
      col.push({
        date,
        level: item?.level ?? 0,
        label: cellLabel,
        today: date === todayIso.value,
        linkable,
        uncertain,
      })
    }
    cols.push(col)
  }
  return cols
})

/* 刷新失败时仍保留旧值的卡片（顶部提示 + 重试；首次失败/无数据由各卡自己的空态负责） */
const retainedFailures = computed(() => {
  const out: string[] = []
  if (weekError.value && week.value) out.push('本周工时')
  if (scheduleError.value.week && weekSchedules.value.length) out.push('本周待办')
  if (scheduleError.value.today && todaySchedules.value.length) out.push('今天待办')
  if (scheduleError.value.reminder && reminderSchedules.value.length) out.push('最近提醒')
  if (procurementError.value && procurements.value.length) out.push('采购在途')
  if (statsError.value && procurementStats.value) out.push('采购概览')
  if (procurementTodoError.value && procurementTodoCount.value !== null) out.push('采购待办')
  if (newsError.value && announcements.value.length) out.push('战队动态')
  if (advanceError.value && advance.value) out.push('我的待归还')
  if (heatmapError.value && heatmap.value) out.push('今日考勤与热力图')
  return out
})

/* ── 布局渲染辅助 ─────────────────────────────────────────────────────── */
function cardMeta(key: OverviewCardKey) {
  return CARD_META.find((card) => card.key === key)
}

/** 列跨度按“当前栅格列数”换算：4 列用原值，2 列最多 2，1 列一律 1 */
const cellSpan = (key: OverviewCardKey) => {
  if (layout.value.hidden.includes(key)) return 1
  const span = cardMeta(key)?.span ?? 1
  return gridColumns.value >= 4 ? span : Math.min(span, gridColumns.value)
}
const cellRows = (key: OverviewCardKey) => (gridColumns.value >= 4 ? cardMeta(key)?.rowSpan : undefined)
/** <768px：整页单列，卡片回到文档流 */
const stacked = computed(() => gridColumns.value === 1)

/**
 * 「第 N 个，共 M 个」：顺序变了它就变，所以它会让 <template v-for> 里重组卡片 ——
 * 卡片是普通 DOM、不带输入框和滚动位置，重建代价可以忽略；换来的是读屏每次重排都能念准位置。
 */
const cardLabel = (key: OverviewCardKey) =>
  `第 ${visibleKeys.value.indexOf(key) + 1} 个，共 ${visibleKeys.value.length} 个`

/**
 * 栅格几何（design-brief §12.1）。全部写内联：媒体查询里的 scoped 规则在这个构建组合下
 * 不生效（实测：产物里有语句，浏览器却不应用），所以列数与行高由 JS 按断点算好。
 *   4 列：repeat(4,minmax(0,1fr))、行高 44px、同行等高
 *   2 / 1 列：行高 auto，各卡按内容高
 */
const gridStyle = computed(() => {
  const cols = gridColumns.value
  return {
    gridTemplateColumns: `repeat(${cols}, minmax(0, 1fr))`,
    gridAutoRows: cols === 4 ? 'var(--density-row-height)' : 'auto',
    gap: 'var(--density-gap)',
    alignItems: cols === 4 ? 'stretch' : 'start',
  }
})
</script>

<template>
  <div class="page">
    <DsPageHeader
      title="概览"
      description="这周还差多少工时、今天该做什么、哪些单子卡在审批，一屏看完。"
      :notice="`${accountName}的账号，${formatWeekday(weekStart)}到${formatWeekday(weekEnd)}`"
    >
      <template #actions>
        <span v-if="overviewRefreshing" class="overview__refreshing" aria-hidden="true">更新中…</span>
        <TodayActions :today="todayIso" @punched="onPunched" />
        <RouterLink :to="{path:'/attendance',query:{weekStart:toISODate(weekStart)}}" class="overview__link">看本周缺口</RouterLink>
        <RouterLink to="/procurement" class="overview__link">看采购</RouterLink>
        <OverviewMenu scope="page" :hidden="layout.hidden" @toggle="toggleCard" @reset="resetLayout" />
      </template>
    </DsPageHeader>

    <p v-if="retainedFailures.length" class="overview__stale" role="status">
      更新失败，当前显示的是上次数据（{{ retainedFailures.join('、') }}）。
      <button type="button" class="overview__link overview__retry" aria-label="重新加载工作台数据" @click="refreshOverview">重试</button>
    </p>

    <div
      class="bento-grid"
      :style="gridStyle"
      :aria-busy="overviewRefreshing"
      @dragover="onGridDragOver"
      @dragleave="onGridDragLeave"
      @drop="onGridDrop"
      @keydown.capture="onHandleKeydown"
    >
      <template v-for="key in visibleKeys" :key="key">
        <!-- 今日考勤（本人）：取本人热力图的今日日项，整卡/标题去考勤 -->
        <DsBentoCard
          v-if="key === 'todayAttendance'"
          card-key="todayAttendance"
          :key="`todayAttendance-${gridColumns}`"
          :span="cellSpan('todayAttendance')"
          :row-span="gridColumns >= 4 ? cellRows('todayAttendance') : undefined"
          :draggable="!stacked"
          :dragging="draggingKey === 'todayAttendance'"
          :drop-target="dropTargetKey === 'todayAttendance'"
          :position-label="cardLabel('todayAttendance')"
        >
          <template #handle>
            <span
              draggable="true"
              class="handle-wrap"
              @dragstart="onDragStart('todayAttendance', $event)"
              @dragend="onDragEnd"
            >
              <DsDragHandle
                :ref="(el: unknown) => setHandleRef('todayAttendance', el)"
                label="今日考勤"
                :position="cardLabel('todayAttendance')"
                :data-key="'todayAttendance'"
                :active="Boolean(keyboardOrigin)"
              />
            </span>
          </template>
          <template #title>
            <h2 class="bento__title">
              <RouterLink to="/attendance" class="overview__title-link">今日考勤</RouterLink>
            </h2>
          </template>
          <template #actions>
            <RouterLink to="/attendance" class="overview__link">去考勤</RouterLink>
          </template>

          <div v-if="heatmapError && !heatmap" class="today-att">
            <p class="today-att__state">{{ heatmapError }}</p>
            <button type="button" class="overview__link overview__retry" aria-label="重新加载考勤热力图" @click="loadHeatmap">
              重试
            </button>
          </div>
          <p v-else-if="!heatmap" class="today-att__state">读取今日考勤中…</p>
          <div v-else class="today-att">
            <DsStatusTag :tone="todayAttendanceTone" :label="todayAttendanceLabel" />
            <p v-if="todayAttendanceMinutes" class="today-att__minutes">
              {{ todayAttendanceMinutes }}
            </p>
            <p v-if="todayAttendanceHint" class="today-att__hint">{{ todayAttendanceHint }}</p>
          </div>
        </DsBentoCard>

        <!-- 本周工时（唯一亮点）：跨 2 列 -->
        <DsBentoCard
          v-if="key === 'hours'"
          card-key="hours"
          :key="`hours-${gridColumns}`"
          :span="cellSpan('hours')"
          :row-span="gridColumns >= 4 ? cellRows('hours') : undefined"
          :draggable="!stacked"
          :dragging="draggingKey === 'hours'"
          :drop-target="dropTargetKey === 'hours'"
          :position-label="cardLabel('hours')"
        >
          <template #handle>
            <span
              draggable="true"
              class="handle-wrap"
              @dragstart="onDragStart('hours', $event)"
              @dragend="onDragEnd"
            >
              <DsDragHandle
                :ref="(el: unknown) => setHandleRef('hours', el)"
                label="本周工时"
                :position="cardLabel('hours')"
                :data-key="'hours'"
                :active="Boolean(keyboardOrigin)"
              />
            </span>
          </template>
          <template #head>
            <DsStatBlock :segments="headline" :tone="weekTone" :status-label="heroStatus" :hint="heroHint" />
          </template>
          <template #actions>
            <OverviewMenu
              scope="card"
              card-key="hours"
              :hidden="layout.hidden"
              @toggle="toggleCard"
              @reset="resetLayout"
            />
          </template>

          <div class="hours">
            <div class="hours__body">
              <div class="hours__week">
                <div class="hours__bars">
                  <div class="hours__track" :class="{ 'is-blank': !weekHasMinutes }">
                    <span class="hours__baseline" aria-hidden="true" />
                    <ol class="days" aria-label="图例：本周每日工时">
                      <li
                        v-for="day in weekDays"
                        :key="day.iso"
                        class="days__item"
                        :class="{ 'is-today': day.today, 'is-empty': !day.minutes }"
                        :title="`${day.label} ${formatSpan(day.minutes)}`"
                      >
                        <span class="days__bar-wrap">
                          <span class="days__bar" :style="{ height: barPercent(day.minutes) }" />
                        </span>
                      </li>
                    </ol>
                    <ol class="days__labels" aria-hidden="true">
                      <li v-for="day in weekDays" :key="day.iso" class="days__label">{{ day.label }}</li>
                    </ol>
                  </div>
                </div>

                <!-- 异常提示落在七天柱正下方（与柱子同宽、居中），不和进度条抢行高 -->
                <p class="hours__foot">
                  <template v-if="!hasWeek">
                    {{ loading.week ? '本周考勤读取中…' : '本周考勤暂未取到，数字留空。' }}
                  </template>
                  <template v-else>
                    {{ anomalyDayCount }} 天有打卡异常
                    <RouterLink to="/attendance" class="overview__link">去补卡</RouterLink>
                  </template>
                </p>
              </div>

              <dl v-if="hasWeek" class="hours__stats">
                <div class="hours__stat">
                  <dt>已记录</dt>
                  <dd>
                    <span class="num">{{ weekStats.workedH }}</span>
                    <span class="unit">h</span>
                    <template v-if="weekStats.workedM">
                      <span class="num">{{ weekStats.workedM }}</span>
                      <span class="unit">m</span>
                    </template>
                  </dd>
                </div>
                <div class="hours__stat">
                  <dt>门槛</dt>
                  <dd>
                    <span class="num">{{ weekStats.requiredH }}</span>
                    <span class="unit">h</span>
                  </dd>
                </div>
                <div class="hours__stat">
                  <dt>今日</dt>
                  <dd>
                    <span class="num">{{ weekStats.todayH }}</span>
                    <span class="unit">h</span>
                    <template v-if="weekStats.todayM">
                      <span class="num">{{ weekStats.todayM }}</span>
                      <span class="unit">m</span>
                    </template>
                  </dd>
                </div>
              </dl>
              <!-- 接口没回来：只说明「没取到」，不拿 0h 冒充真实值 -->
              <p v-else class="hours__stats hours__stats--empty">
                {{ loading.week ? '本周工时读取中…' : '本周工时暂未取到，稍后重试。' }}
              </p>

              <!-- 进度条占满整宽，放在七天柱下方：76 是刻度（两个数字同基线），不是装饰 -->
              <div v-if="hasWeek" class="hours__progress">
                <p class="hours__progress-line">
                  <span
                    >距门槛还差 <span class="num">{{ formatSpan(remainingMinutes) }}</span></span
                  >
                  <span class="hours__percent">{{ progress.percent }}%</span>
                </p>
                <div
                  class="hours__bar"
                  role="progressbar"
                  :aria-valuenow="progress.percent"
                  aria-valuemin="0"
                  aria-valuemax="100"
                  :aria-valuetext="`${formatSpan(workedMinutes)}，要求 ${formatSpan(requiredMinutes)}`"
                >
                  <span class="hours__fill" :style="{ width: `${Math.min(progress.percent, 100)}%` }" />
                </div>
              </div>
            </div>
          </div>
        </DsBentoCard>

        <!-- 我的待归还（本人）：所有登录用户可用 -->
        <DsBentoCard
          v-else-if="key === 'advance'"
          card-key="advance"
          :key="`advance-${gridColumns}`"
          :span="cellSpan('advance')"
          :row-span="gridColumns >= 4 ? cellRows('advance') : undefined"
          title="我的待归还"
          :draggable="!stacked"
          :dragging="draggingKey === 'advance'"
          :drop-target="dropTargetKey === 'advance'"
          :position-label="cardLabel('advance')"
        >
          <template #handle>
            <span
              class="handle-wrap"
              draggable="true"
              @dragstart="onDragStart('advance', $event)"
              @dragend="onDragEnd"
            >
              <DsDragHandle
                :ref="(el: unknown) => setHandleRef('advance', el)"
                label="我的待归还"
                :position="cardLabel('advance')"
                :data-key="'advance'"
                :active="Boolean(keyboardOrigin)"
              />
            </span>
          </template>

          <div v-if="advanceError && !advance" class="advance">
            <p class="advance__state">{{ advanceError }}</p>
            <button type="button" class="overview__link overview__retry" aria-label="重新加载待归还数据" @click="loadAdvance">
              重试
            </button>
          </div>
          <p v-else-if="!advance" class="advance__state">读取我的待归还中…</p>
          <div v-else-if="advanceHasPending" class="advance">
            <p class="advance__label">待归还金额</p>
            <RouterLink :to="advancePendingReturnLink" class="advance__amount">
              {{ formatAmount(advance.pendingReturnAmount) }}
            </RouterLink>
            <p class="advance__line">
              <RouterLink :to="advancePendingReturnLink" class="overview__link">
                未结垫付 {{ advance.unsettledCount }} 笔
              </RouterLink>
            </p>
            <p
              v-if="advance.pendingConfirmCount > 0 || !advanceIsZero(advance.pendingConfirmAmount)"
              class="advance__line"
            >
              <RouterLink :to="advancePendingConfirmLink" class="overview__link">
                待确认到账 {{ advance.pendingConfirmCount }} 笔 · {{ formatAmount(advance.pendingConfirmAmount) }}
              </RouterLink>
            </p>
          </div>
          <div v-else class="advance">
            <p class="advance__state">当前没有待归还。</p>
            <p class="advance__line">
              <RouterLink :to="advancePendingConfirmLink" class="overview__link">
                待确认到账 0 笔 · ¥0.00
              </RouterLink>
            </p>
          </div>
          <p v-if="advance && advanceDisputedText" class="advance__line advance__objection">
            <RouterLink :to="advanceObjectedLink" class="overview__link">
              有异议金额 {{ advanceDisputedText }} · 异议项另见 objected 筛选
            </RouterLink>
          </p>
        </DsBentoCard>

        <!-- 个人出勤热力图（本人，近 13 周）：标题/完整统计去本人热力图 -->
        <DsBentoCard
          v-else-if="key === 'heatmap'"
          card-key="heatmap"
          :key="`heatmap-${gridColumns}`"
          :span="cellSpan('heatmap')"
          :row-span="gridColumns >= 4 ? cellRows('heatmap') : undefined"
          :draggable="!stacked"
          :dragging="draggingKey === 'heatmap'"
          :drop-target="dropTargetKey === 'heatmap'"
          :position-label="cardLabel('heatmap')"
        >
          <template #handle>
            <span
              class="handle-wrap"
              draggable="true"
              @dragstart="onDragStart('heatmap', $event)"
              @dragend="onDragEnd"
            >
              <DsDragHandle
                :ref="(el: unknown) => setHandleRef('heatmap', el)"
                label="个人出勤热力图"
                :position="cardLabel('heatmap')"
                :data-key="'heatmap'"
                :active="Boolean(keyboardOrigin)"
              />
            </span>
          </template>
          <template #title>
            <h2 class="bento__title">
              <RouterLink to="/attendance?view=heatmap" class="overview__title-link">
                个人出勤热力图
              </RouterLink>
            </h2>
          </template>
          <template #meta>{{ heatmapMetaText }}</template>
          <template #actions>
            <RouterLink to="/attendance?view=heatmap" class="overview__link">
              完整考勤统计
            </RouterLink>
          </template>

          <div v-if="heatmapError && !heatmap" class="hm hm--state">
            <p class="hm__state">{{ heatmapError }}</p>
            <button type="button" class="overview__link overview__retry" aria-label="重新加载考勤热力图" @click="loadHeatmap">
              重试
            </button>
          </div>
          <p v-else-if="!heatmap" class="hm__state">读取热力图中…</p>
          <p v-else-if="heatmapNotJoined" class="hm__state">
            还没有加入考勤范围，加入后这里会出现每日出勤。
          </p>
          <p v-else-if="!heatmapColumns.length" class="hm__state">暂无出勤数据。</p>
          <div v-else class="hm">
            <p v-if="heatmapDegraded" class="hm__state" role="note">
              成员身份信息暂不可用：汇总可能不完整，「?」日期不是确定的无记录。
            </p>
            <div class="hm__chart" role="group" aria-label="近 13 周每日有效工时">
              <div v-for="(col, ci) in heatmapColumns" :key="ci" class="hm__col">
                <template v-for="cell in col" :key="cell.date">
                  <RouterLink
                    v-if="cell.linkable"
                    :to="{ path: '/attendance', query: { view: 'heatmap', date: cell.date } }"
                    class="hm__cell"
                    :class="[`hm__cell--l${cell.level ?? 0}`, { 'is-today': cell.today, 'is-uncertain': cell.uncertain }]"
                    :title="cell.label"
                    :aria-label="cell.label"
                    :aria-current="cell.today ? 'date' : undefined"
                  />
                  <span v-else class="hm__cell hm__cell--blank" aria-hidden="true" />
                </template>
              </div>
            </div>
            <ul class="hm__legend" aria-label="图例：有效工时（分钟）">
              <li v-for="item in HEATMAP_LEGEND" :key="item.level" class="hm__legend-item">
                <span class="hm__cell" :class="`hm__cell--l${item.level}`" aria-hidden="true" />
                <span>{{ item.label }}</span>
              </li>
            </ul>
          </div>
        </DsBentoCard>

        <!-- 本周待办 -->
        <DsBentoCard
          v-else-if="key === 'todo'"
          card-key="todo"
          :key="`todo-${gridColumns}`"
          :span="cellSpan('todo')"
          :row-span="gridColumns >= 4 ? cellRows('todo') : undefined"
          title="本周待办"
          :draggable="!stacked"
          :dragging="draggingKey === 'todo'"
          :drop-target="dropTargetKey === 'todo'"
          :position-label="cardLabel('todo')"
        >
          <template #handle>
            <span
              class="handle-wrap"
              draggable="true"
              @dragstart="onDragStart('todo', $event)"
              @dragend="onDragEnd"
            >
              <DsDragHandle
                :ref="(el: unknown) => setHandleRef('todo', el)"
                label="本周待办"
                :position="cardLabel('todo')"
                :data-key="'todo'"
                :active="Boolean(keyboardOrigin)"
              />
            </span>
          </template>
          <template #meta>{{ todoMetaText }}</template>
          <template #actions>
            <DsSegmentedControl v-model="todoRange" :options="todoOptions" aria-label="待办范围" />
          </template>

          <DsEmptyState
            v-if="!todoItems.length"
            icon="calendar"
            :title="todoEmptyTitleText"
            :description="todoEmptyDescriptionText"
            :action-text="todoEmptyActionText"
            @action="onTodoEmptyAction"
          />
          <ul v-else class="list list--tight">
            <li v-for="item in todoItems.slice(0, todoLimit)" :key="item.id" class="list__row">
              <button type="button" class="list__main list__main--line" @click="toSchedule(item.id)">
                <span class="list__title">{{ item.name }}</span>
                <span class="list__meta">{{ scheduleWhen(item) }}</span>
              </button>
              <DsStatusTag
                :tone="scheduleStatus(item.id).tone"
                :label="scheduleStatus(item.id).label"
                size="sm"
              />
            </li>
          </ul>
          <template v-if="hiddenTodoCount" #footer>
            <RouterLink to="/schedule" class="overview__link">
              还有 {{ hiddenTodoCount }} 个，去日程看
            </RouterLink>
          </template>
        </DsBentoCard>

        <!-- 采购在途 -->
        <DsBentoCard
          v-else-if="key === 'procurement'"
          card-key="procurement"
          :key="`procurement-${gridColumns}`"
          :span="cellSpan('procurement')"
          :row-span="gridColumns >= 4 ? cellRows('procurement') : undefined"
          title="采购在途"
          :draggable="!stacked"
          :dragging="draggingKey === 'procurement'"
          :drop-target="dropTargetKey === 'procurement'"
          :position-label="cardLabel('procurement')"
        >
          <template #handle>
            <span
              class="handle-wrap"
              draggable="true"
              @dragstart="onDragStart('procurement', $event)"
              @dragend="onDragEnd"
            >
              <DsDragHandle
                :ref="(el: unknown) => setHandleRef('procurement', el)"
                label="采购在途"
                :position="cardLabel('procurement')"
                :data-key="'procurement'"
                :active="Boolean(keyboardOrigin)"
              />
            </span>
          </template>
          <template #meta>{{ procurementMeta }}</template>
          <template #actions>
            <RouterLink to="/procurement" class="overview__link">全部采购</RouterLink>
          </template>

          <DsEmptyState
            v-if="!procurementInFlight.length"
            icon="document"
            :title="procurementEmpty.title"
            :description="procurementEmpty.description"
            :action-text="procurementEmpty.actionText"
            @action="onProcurementEmptyAction"
          />
          <ul v-else class="list">
            <li
              v-for="item in procurementInFlight.slice(0, procurementLimit)"
              :key="item.id"
              class="list__row list__tag-row"
            >
              <!-- 两行：单号 + 状态标签在上，金额 + 已等多久在下。
                   一行的写法在 268px 高的卡里放不下 4 条（单号 11 字符就被迫折行）。
                   整块是按钮：点进采购页看详情（?id=<单据 id>，采购页接收 query 见交接项）。 -->
              <button type="button" class="list__main list__main--line list__main--stack" @click="openProcurement(item)">
                <span class="list__no">{{ item.applicationNo }}</span>
                <span class="list__sum"
                  ><span class="list__meta">{{ formatAmount(item.totalAmount) }}</span>
                  <span class="list__extra">{{
                    item.createTime ? `已等 ${formatDays(item.createTime)}` : '提交时间未知'
                  }}</span></span
                >
              </button>
              <DsStatusTag
                :tone="procurementToneOf(item.businessStatus).tone"
                :label="procurementToneOf(item.businessStatus).label"
                size="sm"
              />
            </li>
          </ul>
          <!-- 列表成功但统计失败：条数/金额未知，但给一条重试的路 -->
          <template v-if="!procurementError && statsError" #footer>
            <button
              type="button"
              class="overview__link overview__retry"
              aria-label="重新加载采购概览"
              :title="statsError"
              @click="retryProcurementBlock"
            >
              采购概览暂未取到，重试
            </button>
          </template>
          <template v-else-if="!procurementError && hiddenProcurementCount > 0" #footer>
            <RouterLink to="/procurement" class="overview__link">
              还有 {{ hiddenProcurementCount }} 张，去采购看
            </RouterLink>
          </template>
        </DsBentoCard>

        <!-- 今日值日 -->
        <DsBentoCard
          v-else-if="key === 'duty'"
          card-key="duty"
          :key="`duty-${gridColumns}`"
          :span="cellSpan('duty')"
          :row-span="gridColumns >= 4 ? cellRows('duty') : undefined"
          title="今日值日"
          :draggable="!stacked"
          :dragging="draggingKey === 'duty'"
          :drop-target="dropTargetKey === 'duty'"
          :position-label="cardLabel('duty')"
        >
          <template #handle>
            <span
              class="handle-wrap"
              draggable="true"
              @dragstart="onDragStart('duty', $event)"
              @dragend="onDragEnd"
            >
              <DsDragHandle
                :ref="(el: unknown) => setHandleRef('duty', el)"
                label="今日值日"
                :position="cardLabel('duty')"
                :data-key="'duty'"
                :active="Boolean(keyboardOrigin)"
              />
            </span>
          </template>
          <div class="duty">
            <p class="duty__who">{{ dutyLabel }}</p>
            <p class="duty__meta">{{ formatWeekday(now) }}，收工前检查门禁与器材归位。</p>
            <ul v-if="weekFlags.length" class="duty__check">
              <li v-for="flag in weekFlags" :key="flag.key">
                <DsStatusTag :tone="flag.tone" :label="flag.label" size="sm" />
              </li>
            </ul>
            <p v-else class="duty__meta">
              {{ hasWeek ? '本周没有请假，也没有打卡异常。' : '本周考勤暂未取到。' }}
            </p>
          </div>
        </DsBentoCard>

        <!-- 最近提醒 -->
        <DsBentoCard
          v-else-if="key === 'reminder'"
          card-key="reminder"
          :key="`reminder-${gridColumns}`"
          :span="cellSpan('reminder')"
          :row-span="gridColumns >= 4 ? cellRows('reminder') : undefined"
          title="最近提醒"
          :draggable="!stacked"
          :dragging="draggingKey === 'reminder'"
          :drop-target="dropTargetKey === 'reminder'"
          :position-label="cardLabel('reminder')"
        >
          <template #handle>
            <span
              class="handle-wrap"
              draggable="true"
              @dragstart="onDragStart('reminder', $event)"
              @dragend="onDragEnd"
            >
              <DsDragHandle
                :ref="(el: unknown) => setHandleRef('reminder', el)"
                label="最近提醒"
                :position="cardLabel('reminder')"
                :data-key="'reminder'"
                :active="Boolean(keyboardOrigin)"
              />
            </span>
          </template>
          <template #actions>
            <RouterLink to="/schedule" class="overview__link">全部日程</RouterLink>
          </template>
          <DsEmptyState
            v-if="!reminders.length"
            icon="clock"
            :title="reminderErrorText ? '最近提醒暂未取到。' : scheduleLoading.reminder ? '读取日程中…' : '这几天没有节点。'"
            :description="reminderErrorText ? `${reminderErrorText}（没取到不等于没有节点）` : '新节点会自动出现在这里。'"
            :action-text="reminderErrorText ? '重试' : ''"
            @action="loadScheduleBlock('reminder')"
          />
          <ul v-else class="list">
            <li v-for="item in reminders" :key="item.id" class="list__row">
              <span class="list__main list__main--static">
                <span class="list__title">{{ item.name }}</span>
                <span class="list__meta">{{ item.day }} {{ item.when }}</span>
              </span>
              <DsStatusTag :tone="item.status.tone" :label="item.status.label" size="sm" />
            </li>
          </ul>
          <template v-if="!reminderErrorText && futureScheduleCount > reminders.length" #footer>
            <RouterLink to="/schedule" class="overview__link">
              后面还有 {{ futureScheduleCount - reminders.length }} 个节点
            </RouterLink>
          </template>
        </DsBentoCard>

        <!-- 战队动态：只有发布时间 -->
        <DsBentoCard
          v-else-if="key === 'announcement'"
          card-key="announcement"
          :key="`announcement-${gridColumns}`"
          :span="cellSpan('announcement')"
          :row-span="gridColumns >= 4 ? cellRows('announcement') : undefined"
          title="战队动态"
          :draggable="!stacked"
          :dragging="draggingKey === 'announcement'"
          :drop-target="dropTargetKey === 'announcement'"
          :position-label="cardLabel('announcement')"
        >
          <template #handle>
            <span
              class="handle-wrap"
              draggable="true"
              @dragstart="onDragStart('announcement', $event)"
              @dragend="onDragEnd"
            >
              <DsDragHandle
                :ref="(el: unknown) => setHandleRef('announcement', el)"
                label="战队动态"
                :position="cardLabel('announcement')"
                :data-key="'announcement'"
                :active="Boolean(keyboardOrigin)"
              />
            </span>
          </template>
          <el-button v-if="newsError && !newsItems.length" @click="loadAnnouncements">公告加载失败 · 重试</el-button>
          <DsEmptyState
            v-else-if="!newsItems.length"
            icon="document"
            :title="loading.announcement ? '读取公告中…' : '暂无公告。'"
            description="系统公告发布后会出现在这里。"
          />
          <ul v-else class="news">
            <li v-for="item in newsItems" :key="item.id" class="news__item">
              <span class="news__time">{{ item.time ? formatPublished(item.time) : '时间未知' }}</span>
              <RouterLink class="news__text" :to="{path:'/notices',query:{id:item.id}}">{{ item.title }}</RouterLink>
            </li>
          </ul>
        </DsBentoCard>
      </template>

      <!-- 全部隐藏时：不留一片空白，给一条回到默认的路 -->
      <DsBentoCard
        v-if="!visibleKeys.length"
        :key="`all-${gridColumns}`"
        :span="gridColumns"
        title="卡片都收起来了"
      >
        <DsEmptyState
          icon="none"
          title="现在一屏是空的。"
          description="在页头「布局」里勾回需要的卡片，或者直接重置。"
          action-text="恢复默认布局"
          @action="resetLayout"
        />
      </DsBentoCard>
    </div>

    <!-- 读屏播报（§12.6）：重排后播一次位置，视觉上不可见 -->
    <p class="overview__live" role="status" aria-live="polite">{{ liveMessage }}</p>

    <p class="overview__foot">
      拖标题左侧的手柄可以换格子位置；键盘用户：手柄聚焦后 Alt + 方向键换位置。顺序和隐藏都记在这台电脑上。
      <button type="button" class="overview__count" @click="goApprovalCenter">
        审批在途 {{ approvalCountText }} 张
      </button>
      <span class="overview__count" :title="procurementTodoError || undefined">
        我的采购待办 {{ procurementTodoText }} 个
      </span>
    </p>
  </div>
</template>

<style scoped lang="scss">
.overview__link {
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);

  &:hover {
    color: var(--color-fg);
  }
}

/* 栅格几何一律内联：这个组合里写在 @media 里的 scoped 规则会被丢掉（构建产物里在、浏览器不应用），
   所以列数/行高/间距都从 token 读进 JS，再由 :style 落到元素上（见 gridStyle）。 */
.bento-grid {
  display: grid;
  min-width: 0;
}

.handle-wrap {
  display: inline-flex;
}

/* ---------- 工时卡 ---------- */
.hours {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  margin-top: var(--space-4);
  min-width: 0;
  height: 100%;
}

/*
 * 左右两栏：左边是「已记录 / 门槛 / 今日」三格 + 门槛进度条，右边是七天柱。
 * 上一版把三格挤在左边 1/3、右边 2/3 空着，卡里看着是歪的（captain 指出的失衡）。
 */
/*
 * 卡片里是三层，从上到下：三格指标 | 七天柱（同一行，顶边对齐）→ 异常提示 → 进度条。
 * 用 grid 两列而不是 flex + space-between：flex 在多行里会把各行拆开分布，
 * 结果日期栏和三格指标挤在一条线上、柱子飘在空白里（t10 返工修的就是这个）。
 * 行高留 1fr：宽卡（1440 以上）卡高 266 而内容只有 128，多出来的高度全给第一行，
 * 于是柱槽被拉长、日期行与异常提示各自贴住上下边——否则进度条贴着底、上方空出 60px（t12 M8）。
 * 1024 以下（卡宽不够并排）把七天柱和进度条并到第 1 列、落到第二行。
 */
.hours__body {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  /* 第一行吃掉多出来的高度（<div> 的行盒能保住 1fr，百分比高度保不住）；对齐靠两条基线 */
  grid-template-rows: minmax(0, 1fr) auto auto;
  /* 只有第一行被拉高；左栏三格整体贴行底（align-self:end），七柱落在自身上沿 */
  align-items: start;
  /* 卡片给的高度全部用在栅格内部：被行框多出来的部分不再漏到卡片外 */
  flex: 1 1 auto;
  min-height: 0;
  justify-content: center;
  /* 行距 12（--space-3）＝ 七天柱 → 脚注 → 进度条三道缝，与卡内其它间隔一致 */
  gap: var(--space-3);
}

.days {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: var(--space-2);
  text-align: center;
  list-style: none;
  margin: 0;
  padding: 0;
  /* 柱槽固定 40px 顶在柱区上沿，日期行用绝对定位钉在柱区底部（16.8px） */
  flex: none;
  height: 40px;
  align-items: end;
  margin-bottom: 16.8px;
}

.hours__week {
  display: grid;
  /* 多出来的高度全给柱区（M8）：1fr 收在柱区那一行上 */
  grid-template-rows: minmax(0, 1fr) auto;
  row-gap: var(--space-2);
  min-width: 0;
  max-width: 100%;
  align-self: stretch;
}

.hours__stats {
  display: grid;
  grid-template-columns: repeat(3, auto);
  /* 两行：数字行与日期行对齐（subgrid 跨进这一行组），行距与柱区→日期行一致 */
  grid-template-rows: auto auto;
  column-gap: var(--space-6);
  row-gap: var(--space-2);
  align-items: start;
  align-content: end;
  justify-self: start;
  /* 与七天柱同占第 1 行；三格是 subgrid，数字行的基线 = 日期行基线 */
  grid-row: 1;
  align-self: stretch;
  margin: 0;
}

@media (max-width: 1023px) {
  .hours__body {
    /* 窄卡没有富余高度可分，回到按内容排列 */
    grid-template-rows: none;
    grid-template-columns: minmax(0, 1fr);
    align-items: start;
    /* 单列时不贴底：留出 12px 行距，让进度条与底部按钮隔开 */
    row-gap: var(--space-3);
    padding-bottom: var(--space-3);
  }

  .hours__week,
  .hours__progress {
    grid-column: 1;
  }

  .hours__week {
    display: flex;
    flex-direction: column;
    gap: var(--space-2);
    /* 只保底、不分配：多出来的高度不摊给子项，否则柱槽与日期行之间会漏出一道缝 */
    justify-content: flex-start;
    min-height: 72px;
  }

  /* 窄卡的柱区不参与 flex 分配：柱槽保持 40px（与 .days__bar-wrap 一致，
     否则 wrap 40px 会溢出 32px 的容器把柱子盖进日期行 —— t15 R1），
     日期行绝对定位钉在底部 16.8px */
  .hours__track {
    flex: none;
  }

  .hours__stats {
    /* 窄卡换行后不再贴底：三格在上，柱区在下面 */
    align-self: auto;
    padding-bottom: 0;
  }

  .hours__stat + .hours__stat {
    margin-left: var(--space-5);
  }
}

.hours__stat {
  display: grid;
  grid-template-rows: subgrid;
  min-width: 0;

  /* 数字跨到上一行（柱区所在），小标题落回日期行：三格的 max 行因此与日期行同基线（M8） */
  grid-row: 1 / span 2;

  dt {
    grid-row: 2;
    font-size: var(--font-size-12);
    line-height: 16.8px;
    color: var(--color-fg-secondary);
  }

  dd {
    margin: 0;
    min-width: 0;
    display: flex;
    align-items: baseline;
    white-space: nowrap;
    font-variant-numeric: var(--font-numeric);
  }

  /* 两格之间（「30m」→「门槛」）留出明显的栏距，格内（「26h30m」）保持紧贴 */
  & + & {
    margin-left: var(--space-6);
  }
}

/* 中栏：七天柱 + 打卡异常提示，底部对齐到左侧三格的字基线附近 */
/*
 * 右栏三行对应左栏的同一条基线（不靠肉眼凑）：
 *   - 第 1 行放「一二…日」，它的 baseline 就是对比的那条线；
 *   - 中间那行是 1fr 的空槽，吃掉 12px 行距，于是柱槽底 = 行底 − 12；
 *   - 柱槽里柱子从底往上长，柱底因此与左栏三格数字的 baseline 落在同一条水平线上。
 * 宽卡多出来的高度也被这行 1fr 吃掉：柱子变高，日期与异常提示各自贴住上下边（t12 M8）。
 */
/* 柱槽单独一行：它吃满剩余高度，日期行与提示行各占一行 */
.hours__bars {
  display: flex;
  flex-direction: column;
  min-width: 0;
  /* 两行里唯一的 auto 行就是柱区：多出来的高度自动落给它（M8） */
  flex: 1 1 auto;
  min-height: 0;
}

/* 柱区里再分两层：上面是 40px 高的柱槽，下面是 16.8px 日期行。
   日期行因此紧贴柱子底部，而不是被 flex 推到底把柱子压成一条线（1440 实测修） */
.hours__track {
  display: flex;
  flex-direction: column;
  flex: 1 1 auto;
  min-height: 0;
  min-width: 0;
  position: relative;
}

/* 一天都没打卡时的参照线：让空白的柱区仍然读得出「这里是一周」 */
.hours__baseline {
  display: none;
}

.hours__track.is-blank .hours__baseline {
  display: block;
  position: absolute;
  left: 0;
  right: 0;
  bottom: 16.8px;
  height: 1px;
  background: var(--color-line);
  pointer-events: none;
}

/* 日期行钉在柱区底部：柱槽不吃 flex、日期行也不被压缩，
   于是「一格 = 一天」在任何宽度下都成立（1440 实测修） */
.hours__track .days__labels {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
}

/* 日期行 16.8px：柱槽底 = 行底 − 16.8，与左栏三格数字的 baseline 落在同一条线上（M8） */
.days__labels {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: var(--space-2);
  margin: 0;
  padding: 0;
  list-style: none;
  /* 日期行取 12px 版的整行高（默认行高时它比 11px 字高 4px，正好落在 leftbar 基线上） */
  height: 16.8px;
  text-align: center;
}

/* 数字与单位之间不留空格，靠字重、字号和颜色分开（单位 12px 次白） */
.num {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  line-height: var(--line-height-tight);
  color: var(--color-fg);
  margin-right: 2px;
}

.unit {
  font-family: var(--font-sans);
  font-size: var(--font-size-12);
  font-weight: var(--font-weight-regular);
  /* 单位要紧贴数字：先用负外边距吃掉落款字形的左侧 side bearing（等宽字体的字形比字宽窄，
     flex 又吃掉了源码里的空格，光靠 margin 0 还剩 2–3px 的缝） */
  letter-spacing: 0;
  margin-left: -2px;
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
  /* 同一格里「h」与后面的「30」之间留出一格，单位本身与数字紧贴 */
  margin-right: 4px;
}

.hours__stat dd > .unit:last-child {
  margin-right: 0;
}

.hours__progress {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  grid-column: 1 / -1;
}

.hours__progress-line {
  margin: 0;
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-3);
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

.hours__percent {
  font-variant-numeric: var(--font-numeric);
}

.hours__bar {
  height: 4px;
  border-radius: var(--radius-pill);
  background: var(--color-surface-sunken);
  overflow: hidden;
}

.hours__fill {
  display: block;
  height: 100%;
  border-radius: var(--radius-pill);
  background: var(--color-state-attention);
}

.days__item {
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
  align-items: center;
  min-width: 0;
  height: 100%;
  font-variant-numeric: var(--font-numeric);
}

.days__label {
  display: block;
  font-size: var(--font-size-11);
  line-height: 16.8px;
  color: var(--color-fg-secondary);
  /* 柱状图只是参照：用次级色，不再叠 opacity（叠了会把 11px 压到 3.5:1） */
}

.days__bar-wrap {
  display: flex;
  align-items: flex-end;
  /* 柱槽固定 40px：柱子高度因此可预测，不再随卡片拉伸被摊平 */
  height: 40px;
  flex: none;
  width: 100%;
}

.days__bar {
  width: 14px;
  /* 柱高只有 6–64px，圆角上限收到 4px，免得矮柱看着像块药片 */
  border-radius: 4px;
  flex: none;
  /* 柱是数据不是装饰：用次白（0.66），空白天直接 0 高，柱子之间靠高度说话 */
  background: var(--color-fg-secondary);
  opacity: 0.55;
}

.days__item.is-today .days__bar {
  background: var(--color-fg-secondary);
  opacity: 1;
}

.hours__foot:empty {
  display: none;
}

.hours__stats--empty {
  margin: 0;
  font-size: var(--font-size-13);
  color: var(--color-fg-tertiary);
}

.hours__foot {
  grid-row: 2;
  display: flex;
  align-items: center;
  margin: 0;
  flex-wrap: wrap;
  gap: var(--space-2);
  justify-content: center;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

/* ---------- 列表（待办 / 在途 / 提醒共用） ---------- */
.list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}

.list__row {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  min-height: 44px;
  /* 给右上角「⋯」让出位置：标签右缘与卡片右缘对齐，不贴着它 */
  padding-right: var(--space-4);
  /* 状态标签不许被压缩：挤不下就让文字列先缩（文字有省略号兜底） */
  > :last-child:not(.list__main) {
    flex: none;
  }
  min-width: 0;
  border-bottom: 1px solid var(--color-line);

  &:last-child {
    border-bottom: 0;
  }
}

.list--tight .list__main {
  padding: 5px 0;
}

/*
 * 单行一条：名称在左、「周次 时刻，期限」靠右，两端对齐。
 * 上一版时间与期限各占一行，每条 44+，五行就顶穿卡片底边。
 */
.list__main--line {
  flex-direction: row;
  align-items: baseline;
  gap: var(--space-3);
  padding: 0;
  /* 单行版要把列的纵向 gap 也清掉：否则 flex-wrap: nowrap 下 gap 不计入列宽，
     子项按 1/3 卡宽分列后仍宽出 10px，逼出第二行 */
  row-gap: 0;

  .list__title {
    flex: 1 1 auto;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .list__meta {
    flex: none;
    margin-left: auto;
    text-align: right;
    white-space: nowrap;
  }
}

/*
 * 采购行：一行装下「单号 / 金额 / 已等多久」。
 * 单号保留等宽（它是编号），金额与等待时长用正文 11px，状态标签只占标签那一格。
 */
/*
 * 标签行：文字列与状态标签同排。命名不带 .list__ 前缀，避免命中共用的行样式。
 */
.list__tag-row {
  min-height: 30px;
  gap: var(--space-3);

  /* 文字列吃掉标签之外的全部宽度；标签只占自己那一格 */
  > .list__main {
    flex: 1 1 auto;
    width: auto;
    min-width: 0;
  }

  .list__no {
    display: block;
    max-width: 100%;
    overflow: hidden;
    font-size: var(--font-size-11);
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}

/* 采购卡的「两行」排法：单号独占一行，金额与等待时长在下一行分列两端 */
.list__main--stack {
  gap: 2px;
  padding: var(--space-1) 0;

  .list__sum {
    flex-direction: row;
    align-items: baseline;
    justify-content: space-between;
    width: 100%;
    margin-left: 0;
  }
}

/* 金额与「已等多久」同属右栏：默认金额在上、等待在下，右对齐 */
.list__sum {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 0;
  flex: none;
  margin-left: auto;
  text-align: right;
}

.list__row--tight {
  min-height: 40px;
}

.list__main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: var(--space-2) 0;
  border: 0;
  background: none;
  text-align: left;
  color: inherit;
  cursor: pointer;
  border-radius: var(--radius-sm);

  &:hover .list__title {
    color: var(--color-fg);
  }
}

.list__main--static {
  cursor: default;
}

.list__title,
.list__no {
  display: block;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.list__title {
  /* 标题在窄屏放不下就折行，不截成「电控…」；一行/两行都由内容决定 */
  text-overflow: clip;
  white-space: normal;
  overflow-wrap: anywhere;
  font-size: var(--font-size-13);
  line-height: var(--line-height-ui);
  color: var(--color-fg);
}

.list__no {
  text-overflow: clip;
  white-space: normal;
  font-family: var(--font-mono);
  font-size: var(--font-size-12);
  letter-spacing: var(--letter-spacing-mono);
  color: var(--color-fg);
}

.list__meta,
.list__extra {
  display: block;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--font-size-11);
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
  /* 第二行小字放不下就折行，不截成「还有 2...」 */
  white-space: normal;
  overflow: visible;
  text-overflow: clip;
}

/* ---------- 值日 ---------- */
.duty {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  min-width: 0;
}

.duty__who {
  margin: 0;
  font-size: var(--font-size-15);
  line-height: var(--line-height-tight);
  color: var(--color-fg);
}

.duty__meta {
  margin: 0;
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.duty__check {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

/* ---------- 动态 ---------- */
.news {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--space-5);
}

.news__item {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  min-width: 0;
}

.news__time {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.news__text {
  font-size: var(--font-size-13);
  line-height: var(--line-height-body);
  color: var(--color-fg);
}

@media (max-width: 1439px) {
  .news {
    grid-template-columns: minmax(0, 1fr);
  }
}

.overview__live {
  position: absolute;
  width: 1px;
  height: 1px;
  margin: -1px;
  padding: 0;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
}

.overview__foot {
  margin: var(--space-4) 0 0;
  clear: both;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--space-2) var(--space-4);
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.overview__count {
  font-family: var(--font-mono);
  letter-spacing: var(--letter-spacing-mono);
}

/* 卡片底部的「重试」做成链接样式，和旁边的「去采购看」同权重，不抢按钮焦点 */
.overview__retry {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 44px;
  min-height: 44px;
  padding: 0 8px;
  border: 0;
  background: none;
  font: inherit;
  cursor: pointer;
}
/* ---------- C1 工作台联动（A3 §5.3/§5.4）：刷新状态、今日考勤、我的待归还、13 周热力图 ---------- */
.overview__refreshing {
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

.overview__stale {
  margin: 0 0 var(--space-3);
  padding: var(--space-2) var(--space-3);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-sm);
  background: var(--color-surface-raised);
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.overview__title-link {
  color: inherit;
  text-decoration: none;

  &:hover {
    text-decoration: underline;
  }
}

.today-att,
.advance,
.hm {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  min-width: 0;
}

.today-att__state,
.advance__state,
.hm__state {
  margin: 0;
  font-size: var(--font-size-13);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.today-att__minutes {
  margin: 0;
  font-size: var(--font-size-13);
  color: var(--color-fg);
}

.today-att__hint {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.advance__label {
  margin: 0;
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.advance__amount {
  font-family: var(--font-mono);
  font-size: var(--font-size-17);
  font-weight: 600;
  letter-spacing: var(--letter-spacing-mono);
  color: var(--color-fg);
  text-decoration: none;

  &:hover {
    text-decoration: underline;
  }
}

.advance__line {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.hm {
  gap: var(--space-3);
}

.hm__chart {
  display: flex;
  gap: 3px;
  max-width: 100%;
  overflow-x: auto;
  padding: 2px;
}

.hm__col {
  display: flex;
  flex-direction: column;
  gap: 3px;
  flex: 0 0 auto;
}

.hm__cell {
  display: block;
  width: 14px;
  height: 14px;
  flex: 0 0 auto;
  border-radius: 3px;
  background: var(--color-surface-raised);
  text-decoration: none;
}

a.hm__cell:hover {
  background: var(--color-fg-secondary);
}

.hm__cell--l0 {
  background: var(--color-surface-raised);
}

.hm__cell--l1 {
  background: var(--foray-fill-success-9);
}

.hm__cell--l2 {
  background: var(--foray-fill-success-7);
}

.hm__cell--l3 {
  background: var(--foray-fill-success-5);
}

.hm__cell--l4 {
  background: var(--foray-fill-success-3);
}

.hm__cell.is-uncertain {
  background: var(--color-surface-raised);
  border: 1px dotted var(--color-line-strong);
  color: var(--color-fg-secondary);
}

.hm__cell.is-uncertain::after {
  content: '?';
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 100%;
  font-size: 10px;
  line-height: 1;
}

.hm__cell.is-today {
  box-shadow: 0 0 0 1px var(--color-fg);
}

.hm__cell--blank {
  background: transparent;
}

.hm__legend {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-1) var(--space-3);
  margin: 0;
  padding: 0;
  list-style: none;
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.hm__legend-item {
  display: inline-flex;
  align-items: center;
  gap: var(--space-1);
}

.hm__legend-item .hm__cell {
  width: 10px;
  height: 10px;
  border-radius: 2px;
}

</style>
