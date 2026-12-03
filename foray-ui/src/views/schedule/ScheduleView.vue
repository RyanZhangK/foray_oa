<script setup lang="ts">
/**
 * 日程页 —— 月历 / 周历 / 看板 三视图
 *
 * 三视图共用同一份区间数据：月历看月度分布，周历看时间轴上的冲突，看板看优先级。
 * 数据来源只有一个：后端 /foray/schedule/list-by-time-range（区间查询，参数发 ISO）。
 * 接口失败就是失败 —— 报错 + 空态，**绝不回落到演示数据**，演示构建（VITE_USE_MOCK）也只换数据源，
 * 页面上会挂一枚「演示数据」标记。
 *
 * 几何上的两个约定：
 *   - 行高 44px、栅格 4px（月历格、周历每小时 44px、看板列最小高 264px = 6 行）；
 *   - 视口相关的列数由 JS 算好传下去（SFC 里的媒体查询不稳，t4 踩过）。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  getScheduleApi,
  getScheduleSummaryApi,
  getSchedulesInRangeApi,
  type ScheduleSummaryVO,
  type ScheduleVO,
} from '@/api/schedule'
import { DsEmptyState, DsPageHeader, DsSegmentedControl, type SegmentOption } from '@/components/ds'
import {
  addDays,
  addMonths,
  formatDate,
  startOfMonth,
  startOfWeek,
  toDate,
  toIsoDateTime,
  toISODate,
} from '@/utils/format'
import { resolveScheduleMoment } from '@/utils/schedule-time'
import { mockSchedules } from '@/mock'
import { useMockMode } from '@/mock/mode'
import ScheduleMonth from './ScheduleMonth.vue'
import ScheduleWeek from './ScheduleWeek.vue'
import ScheduleBoard from './ScheduleBoard.vue'
import ScheduleDetail from './ScheduleDetail.vue'
import ScheduleCreateForm from './ScheduleCreateForm.vue'

type ViewMode = 'month' | 'week' | 'board'

/** 后端 list-by-time-range 的上限：一次拉太多会拖慢查询，前后预告就取这么多条 */
const NEARBY_LIMIT = 5

const VIEW_OPTIONS: SegmentOption[] = [
  { value: 'month', label: '月' },
  { value: 'week', label: '周' },
  { value: 'board', label: '看板' },
]

const view = ref<ViewMode>('month')
const anchor = ref<Date>(startOfMonth(new Date()))
const weekStart = ref<Date>(startOfWeek(new Date()))
const todayIso = toISODate(new Date())
const selected = ref<ScheduleVO | null>(null)
const loading = ref(false)
const schedules = ref<ScheduleVO[]>([])
/** 取数失败的后端原文；非空时页面顶部显示错误条，空态文案也换成「没取到」（不留任何假数据） */
const loadError = ref('')
/** 区间汇总（后端 /summary：时间点 / 时间段 / 未结束）。失败时留 null，页头退回本地计数 */
const summaryData = ref<ScheduleSummaryVO | null>(null)
/** 前后预告：只在当前区间空的时候才拉，免得每次翻月都多打两个请求 */
const nearby = ref<{ past: ScheduleVO[]; next: ScheduleVO[] }>({ past: [], next: [] })
const createVisible = ref(false)
const { mockMode } = useMockMode()

/** 视口宽度只在这里量一次，往下传的是算好的数字 */
const viewportWidth = ref(typeof window === 'undefined' ? 1440 : window.innerWidth)
function onResize() {
  viewportWidth.value = window.innerWidth
}
onMounted(() => window.addEventListener('resize', onResize, { passive: true }))
onBeforeUnmount(() => window.removeEventListener('resize', onResize))

const compact = computed(() => viewportWidth.value < 1280)
const boardColumns = computed(() => (viewportWidth.value >= 1280 ? 4 : viewportWidth.value >= 768 ? 2 : 1))

/** 月历覆盖 6 行 42 天：前一个月末的几天也在网格里，取整月前后放宽即可 */
const monthRange = computed(() => {
  const first = startOfMonth(anchor.value)
  return {
    start: addDays(first, -7),
    end: addDays(addMonths(first, 1), 7),
  }
})

const activeRange = computed(() => {
  if (view.value === 'month') return monthRange.value
  if (view.value === 'week') return { start: weekStart.value, end: addDays(weekStart.value, 7) }
  // 看板看整个月
  const first = startOfMonth(anchor.value)
  return { start: first, end: addMonths(first, 1) }
})

/** 演示构建的数据源（只在 mockMode 时被选中，真实模式永远走接口） */
function demoInRange(from: string, to: string): ScheduleVO[] {
  return mockSchedules.filter((s) => {
    const moment = resolveScheduleMoment(s)
    if (!moment) return false
    const start = toISODate(moment.start)
    return start >= from && start < to
  })
}

/** 一次性的 ISO 区间参数：后端只认 "yyyy-MM-ddTHH:mm:ss"，空格格式会 400 */
function isoRange(start: Date, end: Date) {
  return { rangeStart: toIsoDateTime(start), rangeEnd: toIsoDateTime(end) }
}

/** 递增令牌：配合下面的比较，丢弃过期响应（快速连点上一月/下一月时先发后到） */
let loadToken = 0

/**
 * 当前视图的数据：区间查询 + 区间汇总。
 * 两个请求并行发，谁也不阻塞谁；**任何一个失败都不回落到演示数据**，
 * 只是这一块显示不出来（列表空态 / 页头数字退回本地计数），错误由 load() 统一提示。
 */
async function load() {
  const { start, end } = activeRange.value
  const from = toISODate(start)
  const to = toISODate(end)
  loading.value = true
  if (mockMode.value) {
    schedules.value = demoInRange(from, to)
    summaryData.value = null
    loading.value = false
    void loadNearby(from, to)
    return
  }
  const range = isoRange(start, end)
  const requestToken = loadToken
  const [listResult, summaryResult] = await Promise.allSettled([
    getSchedulesInRangeApi(range),
    getScheduleSummaryApi(range),
  ])
  // 快速连点「上一月 / 下一月」时，先发的请求可能后到：只认最新一次 load 的结果
  if (requestToken !== loadToken) return
  if (listResult.status === 'fulfilled') {
    schedules.value = listResult.value
    loadError.value = ''
  } else {
    // 失败必须是可见的：toast + 页面内联错误条一起给，空态文案也换成「没取到」而不是「这周没有日程」
    schedules.value = []
    loadError.value =
      listResult.reason instanceof Error ? listResult.reason.message : '日程没取到，稍后再试。'
    ElMessage.error(loadError.value)
  }
  summaryData.value = summaryResult.status === 'fulfilled' ? summaryResult.value : null
  loading.value = false
  void loadNearby(from, to)
  settleFocus()
}

/**
 * 前后最近的日程：当前区间为空时，用两次区间查询（往前 NEARBY_LIMIT*10 天 / 往后 30 天）各取最近几条。
 * 为什么不用 /page：page 不带区间，按创建时间翻页，「最近」会变成「最近建的」，语义不对。
 */
async function loadNearby(from: string, to: string) {
  if (schedules.value.length) {
    nearby.value = { past: [], next: [] }
    return
  }
  const day = 86_400_000
  const rangeStart = new Date(toDate(from).getTime() - NEARBY_LIMIT * 10 * day)
  const rangeEnd = addDays(toDate(to), 30)
  if (mockMode.value) {
    nearby.value = demoNearby(toISODate(rangeStart), from, to, toISODate(rangeEnd))
    return
  }
  const requestToken = loadToken
  const [pastResult, nextResult] = await Promise.allSettled([
    getSchedulesInRangeApi(isoRange(rangeStart, toDate(from))),
    getSchedulesInRangeApi(isoRange(toDate(to), rangeEnd)),
  ])
  if (requestToken !== loadToken || schedules.value.length) return
  nearby.value = {
    past: pickNearest(pastResult.status === 'fulfilled' ? pastResult.value : [], 'past', NEARBY_LIMIT),
    next: pickNearest(nextResult.status === 'fulfilled' ? nextResult.value : [], 'next', NEARBY_LIMIT),
  }
}

/** 从一批日程里挑「离当前区间最近的」几条；已取消的不进预告 */
function pickNearest(list: ScheduleVO[], side: 'past' | 'next', limit: number): ScheduleVO[] {
  const items = list
    .filter((s) => s.status !== 2)
    .map((s) => ({ s, moment: resolveScheduleMoment(s) }))
    .filter((item): item is { s: ScheduleVO; moment: NonNullable<ReturnType<typeof resolveScheduleMoment>> } =>
      item.moment !== null,
    )
    .sort((a, b) => a.moment.start.getTime() - b.moment.start.getTime())
  return (side === 'past' ? items.slice(-limit).reverse() : items.slice(0, limit)).map((item) => item.s)
}

function demoNearby(fromIso: string, from: string, to: string, toIso: string): { past: ScheduleVO[]; next: ScheduleVO[] } {
  const sorted = mockSchedules.filter((s) => s.status !== 2 && resolveScheduleMoment(s))
  const startIso = (s: ScheduleVO) => toISODate(resolveScheduleMoment(s)!.start)
  return {
    past: sorted
      .filter((s) => startIso(s) >= fromIso && startIso(s) < from)
      .sort((a, b) => startIso(a).localeCompare(startIso(b)))
      .slice(-NEARBY_LIMIT)
      .reverse(),
    next: sorted
      .filter((s) => startIso(s) >= to && startIso(s) <= toIso)
      .sort((a, b) => startIso(a).localeCompare(startIso(b)))
      .slice(0, NEARBY_LIMIT),
  }
}

watch(
  [view, anchor, weekStart],
  () => {
    loadToken += 1
    void load()
  },
  { immediate: true },
)

/** 新建 / 取消 / 删除之后重新取数（不依赖返回值，直接按当前区间重拉） */
function reload() {
  loadToken += 1
  void load()
}

/** 新建成功：弹窗自己会提示并关掉，页面只管把新数据拉回来 */
function onCreated() {
  reload()
}


function onCreate() {
  createVisible.value = true
}


const rangeLabel = computed(() => {
  if (view.value === 'week') {
    const end = addDays(weekStart.value, 6)
    return `${formatDate(weekStart.value)} — ${formatDate(end)}`
  }
  const first = startOfMonth(anchor.value)
  return `${first.getFullYear()} 年 ${first.getMonth() + 1} 月`
})

/**
 * 页头三个数字。
 * 有 /summary 就用后端给的（它按「与窗口重叠」统计，翻月翻周口径和后端一致）；
 * 拿不到（接口挂了）才退回本地按已加载数据数一遍 —— 这时只是少一块汇总，不影响列表。
 */
const summary = computed(() => {
  if (summaryData.value) {
    const { pointCount, periodCount, openCount } = summaryData.value
    return { total: pointCount + periodCount, points: pointCount, periods: periodCount, open: openCount }
  }
  const list = schedules.value.filter((s) => s.status !== 2)
  const now = Date.now()
  let points = 0
  let periods = 0
  let open = 0
  for (const s of list) {
    const moment = resolveScheduleMoment(s)
    if (moment?.point) points += 1
    else periods += 1
    if (!moment || moment.end.getTime() >= now) open += 1
  }
  return { total: list.length, points, periods, open }
})

/**
 * 区间内的冲突数（时间段之间时间上重叠了几处）。
 * 后端没有这个字段：/summary 只给计数，直接加一个 conflictCount 要改后端接口契约，
 * 而口径（算不算时间点、算不算已取消）后端也得重新定义一遍。这里用已经拉回来的真实日程在
 * 前端算：只看未取消的时间段，按开始时刻排序后扫一遍，重叠才计数 —— 和用户眼睛在周历上看到的一致。
 */
const overlapCount = computed(() => {
  const periods = schedules.value
    .filter((s) => s.status !== 2)
    .map((s) => resolveScheduleMoment(s))
    .filter((m): m is NonNullable<typeof m> => m !== null && !m.point)
    .map((m) => [m.start.getTime(), m.end.getTime()] as const)
    .sort((a, b) => a[0] - b[0])
  let count = 0
  let activeEnd = -Infinity
  for (const [start, end] of periods) {
    if (start < activeEnd) count += 1
    activeEnd = Math.max(activeEnd, end)
  }
  return count
})

const emptyCopy = computed(() => {
  if (loadError.value) {
    return {
      title: '这一段的日程没取到。',
      description: `后端返回：${loadError.value}。修好后点「重试」，页面不会自动降级或顶替数据。`,
    }
  }
  if (view.value === 'week') {
    return {
      title: '本周还没有安排。',
      description: '排一个节点或一段联调，参与人会收到提醒。',
    }
  }
  if (view.value === 'board') {
    return {
      title: '这个月还没有可排的日程。',
      description: '先建一条，看板才会按优先级分列。',
    }
  }
  return {
    title: '这个月还没有日程。',
    description: '从新建开始：填时间、挂参与人，提醒会自动跟上。',
  }
})

/**
 * 空区间：把页面收起成「空态 + 前后预告」。
 * 只留一个空盒子会让人以为页面坏了，所以列出前后最近的几条（真实数据，见 loadNearby）。
 */
const upcoming = computed(() => {
  const items = [...nearby.value.past, ...nearby.value.next]
  return {
    past: nearby.value.past,
    next: nearby.value.next,
    /** 预告里最近的一条，用来给「回到有内容的位置」定位 */
    nearest: items[0] ?? null,
  }
})

/** 预告里那条日程的落点：拿不到日期就退化成字符串前 10 位，永远不猜今天 */
function dayOf(schedule: ScheduleVO): string {
  const moment = resolveScheduleMoment(schedule)
  return moment ? toISODate(moment.start) : (schedule.startTime ?? '').slice(0, 10)
}

function goToDate(value: string) {
  const d = toDate(value)
  anchor.value = startOfMonth(d)
  weekStart.value = startOfWeek(d)
}

function shift(delta: number) {
  if (view.value === 'week') weekStart.value = addDays(weekStart.value, delta * 7)
  else anchor.value = addMonths(anchor.value, delta)
}

function goToday() {
  const now = new Date()
  anchor.value = startOfMonth(now)
  weekStart.value = startOfWeek(now)
}

const atToday = computed(() =>
  view.value === 'week'
    ? toISODate(weekStart.value) === todayIso
    : `${anchor.value.getFullYear()}-${anchor.value.getMonth() + 1}` === todayIso.slice(0, 7),
)

/**
 * 「回今天」按钮上的字同时承担信息：已在本周/本月时它是灰的、写着「已在本周」，
 * 而不是一个说不清状态的灰「本周」。金额、日期都在同一行，所以这里不额外占位。
 */
const todayLabel = computed(() => {
  const unit = view.value === 'week' ? '周' : '月'
  return atToday.value ? `已在${unit === '周' ? '本周' : '本月'}` : `回到${unit === '周' ? '本周' : '本月'}`
})

function openDetail(schedule: ScheduleVO) {
  selected.value = schedule
}

/* ── 深链：?create=1 直接开新建，?focus=<id> 定位某条（首页的「新建日程」「日程行」都走这里） ── */
const route = useRoute()
const router = useRouter()
/** focus 指向的日程若不在当前视图，翻到它所在的那一天（只翻一次，避免和用户的手动翻页打架） */
const pendingFocusId = ref<number | null>(null)

function parseId(raw: unknown): number | null {
  const value = Number(Array.isArray(raw) ? raw[0] : raw)
  return Number.isInteger(value) && value > 0 ? value : null
}

/** 把 query 里的指令消费掉：读完就从地址栏抹去，刷新不会重复弹窗 */
function consumeQuery() {
  const { create, focus, ...rest } = route.query
  if (create === undefined && focus === undefined) return
  void router.replace({ path: route.path, query: rest })
  if (create !== undefined) createVisible.value = true
  const id = parseId(focus)
  if (id !== null) void focusSchedule(id)
}

async function focusSchedule(id: number) {
  const loaded = schedules.value.find((s) => s.id === id)
  if (loaded) {
    selected.value = loaded
    return
  }
  // 当前区间里没有（可能在后端没回填日期——见 B-1），按 id 直接取一次
  try {
    const schedule = await getScheduleApi(id)
    const moment = resolveScheduleMoment(schedule)
    if (moment) {
      anchor.value = startOfMonth(moment.start)
      weekStart.value = startOfWeek(moment.start)
      pendingFocusId.value = id
    }
    selected.value = schedule
  } catch (err) {
    // 后端对不存在的 id 会说「日程不存在」；统一换成用户能照着做的一句话
    console.warn('[schedule] 定位日程失败', id, err)
    ElMessage.warning('没找到这条日程，可能已经被删掉了。')
  }
}

/** 加载完成后如果还在等某条日程：它出现在当前区间就选中，否则如实报「这条不在本区间」 */
function settleFocus() {
  const id = pendingFocusId.value
  if (id === null) return
  pendingFocusId.value = null
  const hit = schedules.value.find((s) => s.id === id)
  if (hit) selected.value = hit
  else ElMessage.warning('这条日程不在当前区间里。')
}

watch(
  () => route.query,
  (q) => {
    if (q.create !== undefined || q.focus !== undefined) consumeQuery()
  },
)

onMounted(() => {
  consumeQuery()
})

</script>

<template>
  <div class="page">
    <DsPageHeader
      title="日程"
      description="一个月、一周、按优先级三种看法，同一份数据。点开任意一条看详情。"
      :eyebrow="`${rangeLabel}，共 ${summary.total} 条`"
    >
      <template #actions>
        <DsSegmentedControl v-model="view" :options="VIEW_OPTIONS" aria-label="切换视图" size="sm" />
        <el-button @click="onCreate">新建日程</el-button>
      </template>
      <template #below>
        <div class="summary">
          <span class="summary__item">
            <span class="summary__label">时间点</span>
            <span class="summary__value">{{ summary.points }}</span>
          </span>
          <span class="summary__item">
            <span class="summary__label">时间段</span>
            <span class="summary__value">{{ summary.periods }}</span>
          </span>
          <span class="summary__item">
            <span class="summary__label">冲突</span>
            <span class="summary__value">{{ overlapCount }}</span>
          </span>
          <span v-if="mockMode" class="summary__mock">演示数据</span>
        </div>
      </template>
    </DsPageHeader>

    <div class="toolbar">
      <div class="toolbar__nav">
        <el-button size="small" :aria-label="view === 'week' ? '上一周' : '上个月'" @click="shift(-1)">
          {{ view === 'week' ? '上一周' : '上个月' }}
        </el-button>
        <el-button
          size="small"
          :disabled="atToday"
          :aria-current="atToday ? 'date' : undefined"
          @click="goToday"
        >
          {{ todayLabel }}
        </el-button>
        <el-button size="small" :aria-label="view === 'week' ? '下一周' : '下个月'" @click="shift(1)">
          {{ view === 'week' ? '下一周' : '下个月' }}
        </el-button>
      </div>
      <span class="toolbar__range">{{ rangeLabel }}</span>
      <span class="toolbar__hint">
        {{
          view === 'week'
            ? '同名时段的块宽按重叠分列，一眼看到冲突'
            : view === 'month'
              ? '时间画成标记，时间段穿过日期格'
              : '拖到别的列就是改优先级，松手即保存；键盘用 Alt + 上下键'
        }}
      </span>
    </div>

    <div v-if="loadError && !loading" class="load-error" role="alert">
      <span class="load-error__text">日程没取到：{{ loadError }}</span>
      <el-button size="small" @click="reload">重试</el-button>
    </div>

    <div v-if="loading" class="skeleton" aria-live="polite">正在取日程…</div>

    <ScheduleMonth
      v-else-if="view === 'month' && schedules.length"
      :month="anchor"
      :schedules="schedules"
      :today-iso="todayIso"
      :selected-id="selected?.id ?? null"
      :viewport-width="viewportWidth"
      @open="openDetail"
    />

    <ScheduleWeek
      v-else-if="view === 'week' && schedules.length"
      :week-start="weekStart"
      :schedules="schedules"
      :today-iso="todayIso"
      :selected-id="selected?.id ?? null"
      :viewport-width="viewportWidth"
      @open="openDetail"
    />

    <ScheduleBoard
      v-else-if="view === 'board' && schedules.length"
      :schedules="schedules"
      :selected-id="selected?.id ?? null"
      :columns-count="boardColumns"
      @open="openDetail"
      @changed="reload"
    />

    <DsEmptyState
      v-else
      variant="block"
      icon="calendar"
      :title="emptyCopy.title"
      :description="emptyCopy.description"
      action-text="新建日程"
      @action="onCreate"
    />

    <section v-if="!loading && !schedules.length" class="nearby" aria-label="前后最近的日程">
      <div class="nearby__group">
        <h2 class="nearby__title">之前</h2>
        <ul v-if="upcoming.past.length" class="nearby__list">
          <li v-for="item in upcoming.past" :key="item.id" class="nearby__row">
            <button
              v-if="dayOf(item)"
              type="button"
              class="nearby__link"
              @click="goToDate(dayOf(item))"
            >
              {{ formatDate(dayOf(item)) }}
            </button>
            <span v-else class="nearby__link is-plain">日期未定</span>
            <span class="nearby__name">{{ item.name }}</span>
          </li>
        </ul>
        <p v-else class="nearby__none">没有更早的记录。</p>
      </div>
      <div class="nearby__group">
        <h2 class="nearby__title">之后</h2>
        <ul v-if="upcoming.next.length" class="nearby__list">
          <li v-for="item in upcoming.next" :key="item.id" class="nearby__row">
            <button
              v-if="dayOf(item)"
              type="button"
              class="nearby__link"
              @click="goToDate(dayOf(item))"
            >
              {{ formatDate(dayOf(item)) }}
            </button>
            <span v-else class="nearby__link is-plain">日期未定</span>
            <span class="nearby__name">{{ item.name }}</span>
          </li>
        </ul>
        <p v-else class="nearby__none">再往后也没有排期。</p>
      </div>
    </section>

    <p v-if="compact && view === 'week'" class="footnote">
      手机上周历横向放不下七列，往右划看后几天，点条目看详情。
    </p>

    <ScheduleDetail v-model:schedule="selected" @changed="reload" />

    <ScheduleCreateForm v-model="createVisible" @created="onCreated" />
  </div>
</template>

<style scoped lang="scss">
.summary {
  display: flex;
  align-items: baseline;
  gap: var(--space-5);
  flex-wrap: wrap;
}

.summary__item {
  display: inline-flex;
  align-items: baseline;
  gap: var(--space-2);
}

.summary__label {
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

.summary__value {
  /* 个位数不用等宽：等宽是给数字成列对位的地方（卡片里的数、表格里的金额）用的 */
  font-size: var(--font-size-13);
  font-variant-numeric: tabular-nums;
  color: var(--color-fg);
}

.summary__mock {
  padding: 2px var(--space-2);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-pill);
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.load-error {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
  padding: 10px 14px;
  border: 1px solid rgba(255, 69, 58, 0.35);
  border-radius: 10px;
  background: rgba(255, 69, 58, 0.08);
  color: var(--ds-fault, #ff453a);
  font-size: 13px;
}

.load-error__text {
  min-width: 0;
  overflow-wrap: anywhere;
}

.toolbar {
  display: flex;
  align-items: center;
  gap: var(--space-4);
  flex-wrap: wrap;
  margin: var(--space-4) 0 var(--space-3);
}

.toolbar__nav {
  display: flex;
  gap: var(--space-2);
}

.toolbar__range {
  /* 日期区间是标题辅助说明，不是数字列：正文字体 + tabular 就够 */
  font-size: var(--font-size-12);
  font-variant-numeric: tabular-nums;
  color: var(--color-fg);
}

.toolbar__hint {
  margin-left: auto;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.skeleton {
  padding: var(--space-6);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

.nearby {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--density-gap);
  margin-top: var(--space-3);
}

.nearby__group {
  padding: var(--space-4);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  border: 1px solid var(--color-line);
}

.nearby__title {
  margin: 0 0 var(--space-2);
  font-size: var(--font-size-12);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.nearby__list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}

.nearby__row {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  min-height: 32px;
  border-bottom: 1px solid var(--color-line);

  &:last-child {
    border-bottom: none;
  }
}

.nearby__link {
  padding: 0;
  border: 0;
  background: none;
  font-size: var(--font-size-12);
  font-variant-numeric: tabular-nums;
  /* 是跳转，不是编号：给下划线表明可点，别做成等宽小标签 */
  text-decoration: underline;
  text-decoration-color: var(--color-line-strong);
  text-underline-offset: 2px;
  color: var(--color-fg-secondary);
  cursor: pointer;

  &:hover {
    color: var(--color-fg);
  }
}

.nearby__name {
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-size: var(--font-size-13);
  color: var(--color-fg);
}

.nearby__link.is-plain {
  color: var(--color-fg-secondary);
  cursor: default;
}

.nearby__none {
  margin: 0;
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

.footnote {
  margin: var(--space-3) 0 0;
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}
</style>
