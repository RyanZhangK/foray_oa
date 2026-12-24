<script setup lang="ts">
/**
 * 考勤页 /attendance —— 周工时
 *
 * 一屏回答三个问题：
 *   1. 现在能不能打卡、今天记了多少        → 左上「本周打卡」
 *   2. 这一周逐天记了多少、离本周要求还差多少 → 右「周工时表」（含合计进度条；要求值来自档位，不在前端写死）
 *   3. 这一周的结论是怎么来的、谁请假谁值日 → 左下「周结算历史」、右侧栏
 *
 * 数据：useMockMode() 打开时（显式 VITE_USE_MOCK=true 的演示构建）直接读 src/mock/attendance.ts；
 * 关掉就走 /foray/attendance/* 的查询（周视图、打卡、周版本、请假、按天值日）+ /system/user/simple-list，
 * 失败只提示错误并保留空态 —— 绝不用样例数据顶替。
 * 补卡：周表点某天 / 点「补卡」都开同一个 AttendancePunchDialog（新增补录走 /punch，更正走 /punch/{id}/correction）。
 * 布局：宽屏（≥1440，A3 公共断点）两列（主栏 + 288px 侧栏），<1440 一列，断点由 JS 算（scoped 媒体查询在本工程里不稳定）。
 *
 * 规则落点：数值一律 SF Mono tabular；**时长**「Xh Ym」（formatSpan）；**阈值**「X 小时 Y 分钟」
 * （helpers.formatRequiredMinutes，与档位说明同一口径）；状态色只出现在结论上。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  DsEmptyState,
  DsPageHeader,
  DsSegmentedControl,
  DsStatusTag,
  type SegmentOption,
} from '@/components/ds'
import {
  getDutyOfDayApi,
  getMyLeavePageApi,
  getMyPunchPageApi,
  getMyWeekApi,
  getWeekVersionsApi,
  type AttendanceDutyVO,
  type AttendanceLeaveVO,
  type AttendancePunchVO,
  type AttendanceWeekVO,
} from '@/api/attendance'
import { getUserSimpleListApi } from '@/api/user'
import { useUserStore } from '@/stores/user'
import { VIEWPORT } from '@/utils/responsive'
import {
  mockDutyRows,
  mockLastWeek,
  mockLeaves,
  mockMyWeek,
  mockPunches,
  mockTodayIso,
  mockWeekVersions,
} from '@/mock'
import { useMockMode } from '@/mock/mode'
import { addDays, formatSpan, startOfWeek, toISODate } from '@/utils/format'
import AttendanceToday from './AttendanceToday.vue'
import AttendanceWeekTable from './AttendanceWeekTable.vue'
import AttendanceHistory from './AttendanceHistory.vue'
import AttendanceSide from './AttendanceSide.vue'
import AttendancePunchDialog from './AttendancePunchDialog.vue'
import AttendanceHeatmap from './AttendanceHeatmap.vue'
import {
  formatRequiredMinutes,
  isMet,
  minutesBetween,
  nextPunchAction,
  weekGradeNote,
  weekMinutes,
  weekProgress,
} from './helpers'

const { mockMode } = useMockMode()
const userStore = useUserStore()
/** 当前登录用户：周版本查询与补卡幂等键都按它来，不再写死 1 */
const currentUserId = computed(() => userStore.user?.id ?? null)

const viewportWidth = ref(window.innerWidth)
function onResize() {
  viewportWidth.value = window.innerWidth
}

import { useRouter, useRoute } from 'vue-router'
const router = useRouter()
const route = useRoute()
/** 热力图是 /attendance 内视图（A2/A3）：view=heatmap 时渲染 AttendanceHeatmap，其余保持周视图 */
const isHeatmap = computed(() => {
  const raw = route.query.view
  return (Array.isArray(raw) ? raw[0] : raw) === 'heatmap'
})
function queryDate(raw: unknown): string {
  const value = Array.isArray(raw) ? raw[0] : raw
  return typeof value === 'string' ? value : ''
}
function weekOffsetFromQuery(raw: string): number {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(raw)) return 0
  const monday = new Date(`${raw}T00:00:00`)
  if (monday.getDay() !== 1) return 0
  const diff = Math.round((monday.getTime() - startOfWeek(new Date()).getTime()) / 604800000)
  return Number.isFinite(diff) ? diff : 0
}
const weekOffset = ref(weekOffsetFromQuery(queryDate(route.query.weekStart) || queryDate(route.query.week)))
const loading = ref(false)
const week = ref<AttendanceWeekVO | null>(null)
/** 周数据加载失败过：区分"还没加载 / 真的没有"两种空态文案 */
const weekFailed = ref(false)
const punches = ref<AttendancePunchVO[]>([])
/** 请求序号：后发的请求赢（打卡后重拉与切周并发时，旧结果不许覆盖新结果） */
let weekSeq = 0
let punchSeq = 0
const versions = ref<AttendanceWeekVO[]>([])
const demo = ref(mockMode.value)
/** 值日 / 请假：真实接口的 7 天值日合成行 + 本人请假；失败时置空 + 置标记（空态说「没取到」） */
const dutyRows = ref<AttendanceDutyVO[]>([])
const dutyFailed = ref(false)
const leaves = ref<AttendanceLeaveVO[]>([])
const leaveFailed = ref(false)
/** userId → 昵称（/system/user/simple-list 查一次） */
const nicknames = ref<Record<number, string>>({})
/** 补卡对话框 */
const punchDialogOpen = ref(false)
const punchTarget = reactive({ workDate: '', punches: [] as AttendancePunchVO[] })

const weekOptions: SegmentOption[] = [
  { label: '上周', value: -1 },
  { label: '本周', value: 0 },
]

const weekStart = computed(() => addDays(startOfWeek(new Date()), weekOffset.value * 7))
const weekStartIso = computed(() => toISODate(weekStart.value))
const rangeLabel = computed(() => {
  const end = addDays(weekStart.value, 6)
  return `${weekStart.value.getMonth() + 1}月${weekStart.value.getDate()}日 — ${end.getMonth() + 1}月${end.getDate()}日`
})

/**
 * 还没拿到周数据时给空态和页头共用：门槛不编数（required = 0），页面据此显示「—」。
 * 阈值按档位 + 请假折算，前端猜不出来，猜了就是给用户一条假门槛。
 */
const progress = computed(() =>
  week.value ? weekProgress(week.value) : { minutes: 0, required: 0, remaining: 0, ratio: 0, percent: 0 },
)
/**
 * 页头里「每周 X 应出勤」。
 * 取档位原值（baseRequiredMinutes，请假前的阈值），不取折算后的值 —— 页头说「这周按什么标准」，
 * 折算后的差额由下面的档位说明交代，两处不打架。0 是合法阈值（长期请假档），照常显示。
 * 拿不到数（负数 / 非数字 / 接口没给档位字段）时退回中性措辞。
 *
 * 单位口径：页头这行与紧挨着的 gradeNote（「本周要求 X（你属于「Y」档……）」）说的都是**阈值**，
 * 必须同一种写法 —— 旧代码这里用 formatSpan 出「30h 0m」、下一行出「30 小时」，同一屏两种单位。
 * 所以改成 weekGradeNote 用的那个 formatRequiredMinutes（「X 小时 Y 分钟」）。
 * window 越大越要一致：页头下方的「还差 Xh Ym」是**工作时长**，那是 formatSpan 的地盘，两者不该混。
 */
const requiredText = computed(() => {
  if (!week.value) return null
  const base =
    typeof week.value.baseRequiredMinutes === 'number'
      ? week.value.baseRequiredMinutes
      : progress.value.required
  return Number.isFinite(base) && base >= 0 ? formatRequiredMinutes(base) : null
})
/** 档位说明：本周要求 X（你属于「Y」档，本周请假 N 天，折算为 Z） */
const gradeNote = computed(() => weekGradeNote(week.value))
const met = computed(() => Boolean(week.value) && isMet(week.value!, weekMinutes(week.value!)))
const isCurrentWeek = computed(() => weekOffset.value === 0)

/** 状态词：达标 / 还差 Xh Ym / 已结算未达标 */
const weekStatus = computed(() => {
  if (!week.value) return { tone: 'neutral' as const, label: '暂无数据' }
  if (met.value) return { tone: 'ok' as const, label: '已达标' }
  if (week.value.settled) return { tone: 'fault' as const, label: '未达标' }
  return { tone: 'attention' as const, label: `还差 ${formatSpan(progress.value.remaining)}` }
})

/** 今天该点哪个按钮（只有本周才判断） */
/** 真实模式永远是本机今天；演示构建才用 mock 的「今天」 */
const todayIso = computed(() => (mockMode.value ? mockTodayIso : toISODate(new Date())))

const todayAction = computed(() =>
  isCurrentWeek.value ? nextPunchAction(punches.value, todayIso.value) : 'NONE',
)
const onDuty = computed(() => todayAction.value === 'OUT')

/** 今天已闭合的段之和（签到→签退） */
const closedTodayMinutes = computed(() => {
  const today = punches.value
    .filter((p) => p.status === 0 && p.punchTime.slice(0, 10) === todayIso.value)
    .sort((a, b) => a.punchTime.localeCompare(b.punchTime))
  let open: string | null = null
  let sum = 0
  for (const punch of today) {
    if (punch.punchType === 1) open = punch.punchTime
    else if (open) {
      sum += minutesBetween(open, punch.punchTime)
      open = null
    }
  }
  return sum
})

/** 今天的合计：只按当前页拿到的打卡算；一条都没有就是 0（不拿样例值兜底） */
const todayMinutes = computed(() => {
  if (!isCurrentWeek.value) return 0
  return closedTodayMinutes.value
})

const nameOf = (userId: number) => nicknames.value[userId] ?? ''

const layout = computed(() => {
  const width = viewportWidth.value
  // 公共断点（A3 §3.3）：手机 <768、平板 768–1023、桌面 1024–1439、宽屏 ≥1440。
  if (width >= VIEWPORT.wideMin) return { columns: 'minmax(0, 1.55fr) minmax(0, 1fr)', compact: false, sticky: true }
  return { columns: 'minmax(0, 1fr)', compact: width < VIEWPORT.tabletMin, sticky: false }
})

const noticeText = computed(() => {
  if (demo.value) return '演示数据：VITE_USE_MOCK=true 的演示构建，打卡、请假、结算都是本地样例。'
  if (week.value?.settled) return '这一周是快照，打卡不会改它。'
  return undefined
})

async function loadWeek(showLoading = true) {
  // 并发守卫：「打卡后立刻重拉」与「首次挂载」可能重叠，慢的那个回来不能把新数字盖回去
  const seq = ++weekSeq
  if (mockMode.value) {
    week.value = weekOffset.value === 0 ? mockMyWeek : mockLastWeek
    versions.value = mockWeekVersions
    return
  }
  if (showLoading) loading.value = true
  try {
    const userId = currentUserId.value
    // 周版本是「追溯用」的附加信息（还要 week:manage 权限）：失败不阻塞主视图，
    // 但错误必须可见 —— 静默吞掉会让「没有历史版本」和「没权限看」长得一样。
    const [nextWeek, nextVersions] = await Promise.all([
      getMyWeekApi(weekStartIso.value),
      userId
        ? getWeekVersionsApi(userId, weekStartIso.value).catch((error: unknown) => {
            ElMessage({
              type: 'warning',
              message: `周结算历史没取到：${error instanceof Error ? error.message : '请求没有完成。'}`,
              duration: 4000,
            })
            return [] as AttendanceWeekVO[]
          })
        : Promise.resolve([] as AttendanceWeekVO[]),
    ])
    if (seq !== weekSeq) return
    week.value = nextWeek ?? null
    // 后端按版本号倒序（新的在前），与 AttendanceHistory 的「最新在最上」一致
    versions.value = Array.isArray(nextVersions) ? [...nextVersions] : []
    weekFailed.value = false
  } catch (error) {
    if (seq !== weekSeq) return
    // 不再回落 mock：错误可见、页面空态
    week.value = null
    versions.value = []
    weekFailed.value = true
    ElMessage({
      type: 'error',
      message: `周工时加载失败：${error instanceof Error ? error.message : '网络不通'}`,
      duration: 4000,
    })
  } finally {
    if (seq === weekSeq) loading.value = false
  }
}

/**
 * 本周（含本周之前的一周）的打卡记录。
 * 只信接口返回：没有今天的就是没打卡（合计为 0），失败则清空 + 提示错误。
 */
async function loadPunches() {
  const seq = ++punchSeq
  if (mockMode.value) {
    // 本周 mock 里已经含今天那几条（见 src/mock/attendance.ts 的 todayPunches）
    punches.value = mockPunches
    return
  }
  try {
    const page = await getMyPunchPageApi({
      pageNo: 1,
      pageSize: 50,
      punchTime: [`${weekStartIso.value}T00:00:00`, `${toISODate(addDays(weekStart.value, 6))}T23:59:59`],
    })
    if (seq !== punchSeq) return
    punches.value = page.list ?? []
  } catch (error) {
    if (seq !== punchSeq) return
    punches.value = []
    ElMessage({
      type: 'error',
      message: `打卡记录加载失败：${error instanceof Error ? error.message : '网络不通'}`,
      duration: 4000,
    })
  }
}

/**
 * 侧栏：值日按 7 天各查一次 /duty/list（天与天之间互相独立，并发；后端已处理「按日期优先、回落按星期」），
 * 请假按查看的周窗口（1 或 2 周）查一次 /leave/my-page。失败一律空态 + 可见错误，不回落 mock。
 */
let sideSeq = 0

async function loadRequests() {
  if (mockMode.value) {
    dutyRows.value = mockDutyRows
    leaves.value = mockLeaves
    dutyFailed.value = false
    leaveFailed.value = false
    return
  }
  const seq = ++sideSeq
  const days = Array.from({ length: 7 }, (_, i) => toISODate(addDays(weekStart.value, i)))
  const windowDays = layout.value.sticky ? 14 : 7
  const leaveEnd = toISODate(addDays(weekStart.value, windowDays - 1))

  const [dutyResult, leaveResult] = await Promise.allSettled([
    Promise.all(days.map((day) => getDutyOfDayApi(day))),
    getMyLeavePageApi({
      pageNo: 1,
      pageSize: 50,
      leaveDate: [weekStartIso.value, leaveEnd],
    }),
  ])
  // 切周很快时，旧请求晚到不能覆盖新结果
  if (seq !== sideSeq) return

  if (dutyResult.status === 'fulfilled') {
    const rows: AttendanceDutyVO[] = []
    let id = 0
    for (const day of dutyResult.value) {
      const userIds = day?.userIds ?? []
      userIds.forEach((userId, index) => {
        id += 1
        rows.push({
          id,
          dutyDate: day.dutyDate,
          weekday: null,
          userId,
          nickname: null,
          sort: index,
          remark: null,
        })
      })
    }
    dutyRows.value = rows
    dutyFailed.value = false
  } else {
    dutyRows.value = []
    dutyFailed.value = true
    ElMessage({
      type: 'error',
      message: `值日安排加载失败：${errText(dutyResult.reason)}`,
      duration: 4000,
    })
  }

  if (leaveResult.status === 'fulfilled') {
    leaves.value = leaveResult.value.list ?? []
    leaveFailed.value = false
  } else {
    leaves.value = []
    leaveFailed.value = true
    ElMessage({
      type: 'error',
      message: `请假记录加载失败：${errText(leaveResult.reason)}`,
      duration: 4000,
    })
  }
}

/** 值日人名：用户表查一次（失败就退回「用户 N」，不编造名字） */
async function loadNicknames() {
  if (mockMode.value) return
  try {
    const users = await getUserSimpleListApi()
    const map: Record<number, string> = {}
    for (const user of users ?? []) map[user.id] = user.nickname
    nicknames.value = map
  } catch {
    // 昵称只是展示增强：失败不影响值日行本身，按编号显示
    nicknames.value = {}
  }
}

function errText(error: unknown): string {
  return error instanceof Error && error.message ? error.message : '请求没有完成，稍后再试。'
}

onMounted(() => {
  window.addEventListener('resize', onResize)
  if (!isHeatmap.value) loadWeekData()
})

/** 周视图三块数据 + 昵称一次拉齐（从热力图切回周视图时同样调用） */
function loadWeekData() {
  void loadWeek()
  void loadPunches()
  void loadRequests()
  void loadNicknames()
}

// 同页 query 变化：view 进出热力图时按需加载周视图；weekStart/week 变化时跟随切周（A3 §5.2）
watch(isHeatmap, (heatmap, wasHeatmap) => {
  if (!heatmap && wasHeatmap) {
    weekOffset.value = weekOffsetFromQuery(queryDate(route.query.weekStart) || queryDate(route.query.week))
    loadWeekData()
  }
})
watch(
  () => [queryDate(route.query.weekStart), queryDate(route.query.week), isHeatmap.value] as const,
  ([weekStartQuery, weekQuery, heatmap]) => {
    if (heatmap) return
    const target = weekOffsetFromQuery(weekStartQuery || weekQuery)
    if (target === weekOffset.value) return
    weekOffset.value = target
    void loadWeek()
    void loadPunches()
    void loadRequests()
  },
)

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
})

function switchWeek(value: string | number) {
  const next = Number(value)
  if (next === weekOffset.value) return
  weekOffset.value = next
  void loadWeek()
  void loadPunches()
  void loadRequests()
}

/** 打卡 / 补卡成功：周工时与打卡列表都重拉（周视图接口会按最新打卡重新结算） */
function refreshAttendance() {
  void loadWeek(false)
  void loadPunches()
  void loadRequests()
  notifyAttendanceChanged()
}

/**
 * 考勤写操作（打卡/补卡）完成后广播变更（A3 §5.4 / A5 §5.4 事件契约）：
 * 同页 CustomEvent（domain=attendance）+ localStorage（跨标签 storage 监听）；失败不影响已成功的写操作。
 */
function notifyAttendanceChanged() {
  if (mockMode.value) return
  try {
    const detail = { domain: 'attendance', at: Date.now(), reason: 'mutation' }
    window.dispatchEvent(new CustomEvent('foray:data-changed', { detail }))
    localStorage.setItem(
      'foray:data-changed',
      JSON.stringify({ ...detail, nonce: `${Date.now()}-${Math.random().toString(36).slice(2)}` }),
    )
  } catch {
    // 广播失败不影响本页刷新
  }
}

function onPunched() {
  ElMessage({ type: 'info', message: '正在刷新今天的打卡和周工时…', duration: 1200 })
  refreshAttendance()
}

/**
 * 点周表某一天 → 打开补卡对话框（与「补卡」按钮同一个组件）。
 * 那天有可更正的记录就默认停在「更正已有记录」，否则（今天）走「新增补录」。
 */
function onSelectDay(payload: { workDate: string; punches: AttendancePunchVO[] }) {
  const { workDate, punches: dayPunches } = payload
  const outside = workDate < weekStartIso.value || workDate > toISODate(addDays(weekStart.value, 6))
  if (outside) {
    ElMessage({ type: 'info', message: '那天不在本周里。切到对应的一周再补。', duration: 3000 })
    return
  }
  if (!['manage', 'correct'].every(action => userStore.permissions.includes(`foray:attendance:punch:${action}`))) {
    void router.push({path:'/requests', query:{date:workDate,weekStart:weekStartIso.value}})
    return
  }
  punchTarget.workDate = workDate
  punchTarget.punches = dayPunches
  punchDialogOpen.value = true
}
</script>

<template>
  <AttendanceHeatmap v-if="isHeatmap" />
  <div v-else class="page">
    <DsPageHeader
      title="考勤"
      :description="
        requiredText
          ? `每周应出勤 ${requiredText}，按七天分天记录；只签到没签退的那天会标出来。`
          : '按七天分天记录；只签到没签退的那天会标出来。'
      "
      :notice="noticeText"
    >
      <template #actions>
          <RouterLink :to="{path:'/requests',query:{weekStart:weekStartIso}}">请假与补卡申请</RouterLink>
        <DsSegmentedControl
          :model-value="weekOffset"
          :options="weekOptions"
          aria-label="周"
          @update:model-value="switchWeek"
        />
        <DsStatusTag :tone="weekStatus.tone" :label="weekStatus.label" />
      </template>
      <template #below>
        <div class="page__meta">
          <p class="page__range">{{ rangeLabel }}</p>
          <p v-if="gradeNote" class="page__grade">
            {{ gradeNote }}
          </p>
        </div>
      </template>
    </DsPageHeader>
    <el-space v-if="!loading" wrap data-testid="settlement">
      <span>实际 {{ formatRequiredMinutes(week?.actualMinutes) }}</span>
      <span>有效 {{ formatRequiredMinutes(week?.effectiveMinutes) }}</span>
      <span>目标 {{ formatRequiredMinutes(week?.targetMinutes) }}</span>
      <span>缺口 {{ formatRequiredMinutes(week?.gapMinutes) }}</span>
      <span>{{ week?.qualified == null ? '达标未知' : week.qualified ? '达标' : '未达标' }}</span>
      <el-button link @click="loadWeek()">刷新结算</el-button>
    </el-space>

    <AttendancePunchDialog
      v-model="punchDialogOpen"
      :work-date="punchTarget.workDate"
      :punches="punchTarget.punches"
      :user-id="currentUserId"
      :week-start="weekStartIso"
      @saved="refreshAttendance"
      @corrected="refreshAttendance"
    />

    <div class="attend" :style="{ gridTemplateColumns: layout.columns }" :class="{ 'is-loading': loading }">
      <div class="attend__main">
        <AttendanceToday
          v-if="isCurrentWeek"
          :punches="punches"
          :today-iso="todayIso"
          :today-minutes="todayMinutes"
          :loading="loading"
          :user-id="currentUserId"
          :week-start="weekStartIso"
          @punched="onPunched"
          @changed="refreshAttendance"
        />
        <div v-else class="attend__weekend">
          <p class="attend__weekend-title">上周已结算。</p>
          <p class="attend__weekend-hint">这一周的数据是快照，打卡不会改它。回「本周」看今天的打卡。</p>
          <DsStatusTag
            :tone="onDuty ? 'progress' : 'neutral'"
            :label="onDuty ? '现在在岗' : '现在不在岗'"
            size="sm"
          />
        </div>

        <!-- 接口失败 / 还没拿到数据时给空态，不拿样例周表顶 -->
        <DsEmptyState
          v-if="!week && !loading"
          variant="inline"
          icon="clock"
          :title="weekFailed ? '这一周的工时没取到。' : '这一周还没有工时记录。'"
          :description="
            weekFailed
              ? '接口没有返回数据，上方提示里是原因。切到「本周」或稍后重新加载再看。'
              : '周结算在周日 23:59 生成；之后每天有打卡才会出现在这张表里。'
          "
        />
        <AttendanceWeekTable
          v-else-if="week"
          :week="week"
          :today-iso="todayIso"
          :compact="layout.compact"
          :punches="punches"
          @select-day="onSelectDay"
        />

        <AttendanceHistory :versions="versions" :loading="loading" />
      </div>

      <div class="attend__side" :class="{ 'is-sticky': layout.sticky }">
        <AttendanceSide
          :leaves="leaves"
          :duty-rows="dutyRows"
          :today-iso="todayIso"
          :week-start="weekStartIso"
          :leave-weeks="layout.sticky ? 2 : 1"
          :name-of="nameOf"
          :duty-failed="dutyFailed"
          :leave-failed="leaveFailed"
        />
        <section class="tips" aria-labelledby="tips-title">
          <h2 id="tips-title" class="tips__title">工时怎么算</h2>
          <ul class="tips__list">
            <li>签到到签退算一段；一天可以有多段（比如中午离开、下午回来）。</li>
            <li>只签到没签退的那天算「未闭合」，时长不计，补上签退才进周合计。</li>
            <li>请假当天不计异常，也不计缺勤。</li>
            <li>
              周日 23:59 结算，出勤达到本周要求（{{
                requiredText ?? '按你所在档位'
              }}）就算达标；结算之后数字不再变。
            </li>
          </ul>
        </section>
      </div>
    </div>
  </div>
</template>

<style scoped lang="scss">
.page__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: var(--space-1) var(--space-4);
  min-width: 0;
}

.page__range {
  margin: 0;
  font-family: var(--font-mono);
  font-size: var(--font-size-12);
  font-variant-numeric: var(--font-numeric);
  color: var(--color-fg-secondary);
}

/* 档位说明比日期重一档：它回答的是「这周我到底要干多久」 */
.page__grade {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg);
  transition: var(--transition-color);
}

.attend {
  display: grid;
  gap: var(--density-gap);
  align-items: start;
  min-width: 0;
}

/* 两栏时侧栏跟着滚：右栏比左栏短一截也不会在页面底部留空洞（sticky 只吸在视口内，不靠 flex 拉高） */
.attend__side.is-sticky {
  position: sticky;
  top: calc(var(--layout-header-height, 44px) + var(--space-4));
}

.attend.is-loading {
  opacity: 0.72;
}

.attend__main {
  display: flex;
  flex-direction: column;
  gap: var(--density-gap);
  min-width: 0;
}

.attend__side {
  display: flex;
  flex-direction: column;
  gap: var(--density-gap);
  min-width: 0;
}

.attend__weekend {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--space-2);
  padding: var(--space-5);
  border-radius: var(--radius-lg);
  border: 1px solid var(--color-line);
  background: var(--color-surface);
}

.attend__weekend-title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  color: var(--color-fg);
}

.attend__weekend-hint {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.tips {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  padding: var(--space-5);
  border-radius: var(--radius-lg);
  border: 1px solid var(--color-line);
  background: var(--color-surface);
}

.tips__title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  line-height: var(--line-height-tight);
  letter-spacing: var(--letter-spacing-tight);
  color: var(--color-fg);
}

.tips__list {
  margin: 0;
  padding-left: var(--space-4);
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}
</style>
