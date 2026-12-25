<script setup lang="ts">
/**
 * 采购页 /procurement —— 单据流（真实接口版）
 *
 * 首屏回答：哪些单在等我动手、钱花在哪、每张单走到哪一步了。
 *   - 列表：单据号（等宽）+ 合计（右对齐等宽）+ 状态标签 + 等待时长；
 *   - 看板：草稿/已驳回 → 审批中 → 已审批 → 归档 四栏流水，栏头写"这一栏在等谁"；
 *   - 详情抽屉：抬头 + 明细 + 发票 + 真实审批轨迹（BPM 流程实例 + 审批任务）；
 *   - 新建表单：明细行 + 自动合计 + 预估单号（真号由服务端生成）。
 *
 * 数据口径（全部来自后端，前端不编造任何状态）：
 *   - 列表 GET /foray/procurement/application/page：单次请求 + 服务端分页（pageNo/pageSize），
 *     多状态用 `businessStatuses=1&businessStatuses=2` 重复 key；前端不拼页；
 *   - 概览统计 GET /foray/procurement/application/statistics：一次聚合，金额为服务端字符串；
 *   - 动作 submit/cancel/purchase/close/delete 走真实接口，成功一律 `await reload()` 以服务端为准，
 *     不在本地猜状态（patchLocal）；
 *   - 新建并提交 = create → submit（提交返回流程实例 ID），两步都成功才算成功；
 *   - 审批轨迹 = 流程实例 + 任务列表；人名 = /system/user/simple-list；
 *   - 「待我审批」= /bpm/task/todo-page 的 total（限采购流程 processDefinitionKey）。
 * 状态色只来自 status.ts 的 procurementToneOf（蓝=在走流程、绿=通过/已采购、红=驳回、中性=草稿/归档）。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  DsPageHeader,
  DsSegmentedControl,
  DsStatusTag,
  type SegmentOption,
} from '@/components/ds'
import {
  cancelProcurementApi,
  closeProcurementApi,
  createProcurementApi,
  deleteProcurementApi,
  getProcurementApi,
  getProcurementPageApi,
  getProcurementStatisticsApi,
  submitProcurementApi,
  updateProcurementApi,
  type ProcurementApplicationSaveVO,
  type ProcurementApplicationVO,
  type ProcurementPageParams,
  type ProcurementStatisticsVO,
  type ProcurementUpdateStatusReqVO,
} from '@/api/procurement'
import { getTodoTaskPageApi } from '@/api/bpm'
import { getUserSimpleListApi } from '@/api/user'
import { useUserStore } from '@/stores/user'
import { toUserMessage } from '@/utils/error'
import { nextSeqFrom } from '@/api/procurement-rules'
import { formatAmount } from '@/utils/format'
import { VIEWPORT } from '@/utils/responsive'
import ProcurementList from './ProcurementList.vue'
import ProcurementBoard from './ProcurementBoard.vue'
import ProcurementDetail from './ProcurementDetail.vue'
import ProcurementCreate from './ProcurementCreate.vue'
import ProcurementFinance from './ProcurementFinance.vue'
import PurchaseRegisterDialog from './PurchaseRegisterDialog.vue'
import {
  STATUS_FILTERS,
  actionsOf,
  leaderTextOf,
  normalizeStatusFilter,
  statusesOfFilter,
  type ProcurementActionKey,
} from './helpers'
import type { ProcurementStatus } from '@/api/procurement'
import { loadApprovalSteps, type ApprovalStep } from './approval'

/** 每页条数：服务端分页（后端 page 上限 100），前端不拼页 */
const PAGE_SIZE = 20
/** 采购流程的 BPM 流程定义 key（待我审批只统计本人、仅采购流程的待办） */
const PROCUREMENT_PROCESS_KEY = 'foray_procurement'

const viewportWidth = ref(window.innerWidth)
function onResize() {
  viewportWidth.value = window.innerWidth
}

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const view = ref<'list' | 'board' | 'finance'>('list')
/**
 * 状态筛选。这是**服务端过滤**：值直接进 `application/page?businessStatus=X`，
 * 列表内容与「N 张」计数都来自同一个查询的 total，和首页「审批在途 N 张」同口径。
 */
const filter = ref<string>('all')
/** 当前筛选下的真实条数（后端 total），不是本地数组长度 */
const filterTotal = ref(0)
/** 列表取数失败的后端原文；非空时空态换成「没取到」并显示错误条，计数显示「—」而不是 0 */
const loadError = ref('')
/** 本次挂载是否由路由 query 指定了筛选（决定 onMounted 里还要不要兜底 load） */
let routeTouchedFilter = false
/** 初值为空，等 load() 从后端拉 —— 不拿样例单据占位 */
const records = ref<ProcurementApplicationVO[]>([])
const loading = ref(false)
const submitting = ref(false)
/** 详情页动作进行中（防重复点击提交 / 撤回） */
const actionBusy = ref(false)

const viewOptions: SegmentOption[] = [
  { label: '列表', value: 'list' },
  { label: '看板', value: 'board' },
  { label: '资金', value: 'finance' },
]

const layout = computed(() => {
  const width = viewportWidth.value
  // 公共断点（A3 §3.3）：手机 <768 收紧触控，桌面 1024–1439 为窄栏，宽屏 ≥1440 才启用宽屏布局。
  return { compact: width < VIEWPORT.tabletMin, narrow: width < VIEWPORT.wideMin }
})

const filteredRows = computed(() => records.value)

/** 多值筛选（如「在途」= 已提交 + 审批中）说明：一次 page 请求带 businessStatuses 重复 key，服务端分页 */
const multiStatusNote = computed(() => {
  const statuses = statusesOfFilter(filter.value)
  return statuses.length > 1 ? `合计 ${statuses.length} 个状态，按单号倒序分页` : ''
})

/**
 * 顶部统计（一次聚合请求，契约 §6.3）：
 *   - 「在途」「待我改」「已审批及以后」及金额全部来自 GET /foray/procurement/application/statistics；
 *     在途 = 1 已提交 + 2 审批中，已审批及以后 = 3/6/7，金额是服务端 BigDecimal 合计的字符串；
 *   - 不再对 8 个状态各发一次 page?pageSize=1，也不在前端把当前页金额相加；
 *   - 取不到 = 未知：显示「—」+ 重试，不拿 0 冒充真实值。
 */
const procurementStats = ref<ProcurementStatisticsVO | null>(null)
const statsError = ref('')
let statsToken = 0

async function loadStats() {
  const token = ++statsToken
  statsError.value = ''
  try {
    const data = await getProcurementStatisticsApi()
    if (token !== statsToken) return
    procurementStats.value = data
  } catch (error) {
    if (token !== statsToken) return
    procurementStats.value = null
    statsError.value = errorText(error)
  }
}

/** 某个业务状态的条数；枚举缺失/统计未取到返回 null（未知），不回落 0 */
function statCount(code: ProcurementStatus): number | null {
  const item = procurementStats.value?.statusCounts.find((entry) => entry.status === code)
  return item ? item.count : null
}

const countText = (value: number | null) => (value === null ? '—' : String(value))
/** 在途 = 已提交(1) + 审批中(2)，直接取服务端聚合字段，与首页「审批在途」同口径 */
const inFlightCount = computed(() => procurementStats.value?.inFlightCount ?? null)
const rejectedCount = computed(() => statCount(4))
const draftCount = computed(() => statCount(0))
const changeCount = computed(() =>
  rejectedCount.value === null || draftCount.value === null ? null : rejectedCount.value + draftCount.value,
)
/** 已审批及以后（3 已审批 / 6 已采购 / 7 已关闭）的条数与金额（金额为服务端字符串） */
const approvedCount = computed(() => procurementStats.value?.approvedCount ?? null)
const approvedAmount = computed(() => procurementStats.value?.approvedAmount ?? null)

/** 统计或待办没取到：显示「—」并在工具栏给一条重试（重试会重触发列表+统计+待办） */
const summaryFailed = computed(() => Boolean(statsError.value || todoError.value))

/** 待我审批：本人、仅采购流程的 BPM 待办（/bpm/task/todo-page，processDefinitionKey 限定）；取不到显示「—」 */
const todoTotal = ref<number | null>(null)
const todoError = ref('')
let todoToken = 0
async function loadTodo() {
  const token = ++todoToken
  todoError.value = ''
  try {
    const page = await getTodoTaskPageApi({
      pageNo: 1,
      pageSize: 1,
      processDefinitionKey: PROCUREMENT_PROCESS_KEY,
    })
    if (token !== todoToken) return
    if (typeof page?.total !== 'number') throw new Error('待办总数缺失')
    todoTotal.value = page.total
  } catch (error) {
    if (token !== todoToken) return
    todoTotal.value = null
    todoError.value = errorText(error)
  }
}

/** 用户表：id → 昵称（一次拉 /system/user/simple-list，失败时回退「用户 #id」而不是编造名字） */
const userNames = ref<Map<number, string>>(new Map())
const payerOptions = ref<Array<{ id: number; nickname: string }>>([])
async function loadUsers() {
  try {
    const users = await getUserSimpleListApi()
    userNames.value = new Map(users.map((user) => [user.id, user.nickname]))
    payerOptions.value = users
      .map((user) => ({ id: user.id, nickname: user.nickname || `用户 #${user.id}` }))
      .sort((a, b) => a.id - b.id)
  } catch {
    // 静默：名字缺失不影响单据本身，下面 nickname() 会回退
  }
}
function nickname(id?: number): string {
  if (id === null || id === undefined) return '—'
  return userNames.value.get(id) ?? `用户 #${id}`
}

/** 当前登录用户（表单里的「发起人」用它，而不是写死的 id=1） */
const currentUser = ref<{ id: number; nickname: string } | null>(null)
function resolveCurrentUser() {
  try {
    const raw = localStorage.getItem('foray:user')
    const parsed = raw ? (JSON.parse(raw) as { id?: number; nickname?: string }) : null
    if (parsed?.id) currentUser.value = { id: parsed.id, nickname: parsed.nickname || nickname(parsed.id) }
  } catch {
    // localStorage 被改坏时不管：发起人显示「—」，不影响建单
  }
}

const detailOpen = ref(false)
const active = ref<ProcurementApplicationVO | null>(null)

/** 真实审批轨迹：active 有 processInstanceId 时拉流程实例 + 任务列表组装；没有就不造步骤 */
const trail = ref<ApprovalStep[]>([])
const trailLoading = ref(false)
const trailError = ref('')
let trailToken = 0

async function loadTrail(record: ProcurementApplicationVO | null) {
  const token = ++trailToken
  trail.value = []
  trailError.value = ''
  if (!record?.processInstanceId) {
    trailLoading.value = false
    return
  }
  trailLoading.value = true
  try {
    const steps = await loadApprovalSteps(record.processInstanceId)
    if (token !== trailToken) return
    trail.value = steps
  } catch (error) {
    if (token !== trailToken) return
    trailError.value = error instanceof Error ? error.message : '网络不通'
  } finally {
    if (token === trailToken) trailLoading.value = false
  }
}

const createOpen = ref(false)
const editingRecord = ref<ProcurementApplicationVO | null>(null)

const createInitial = computed(() => {
  const record = editingRecord.value
  if (!record) return null
  return {
    id: record.id,
    season: record.season,
    category1: record.category1,
    remark: record.remark,
    businessStatus: record.businessStatus,
    items: (record.items ?? []).map((item) => ({
      materialName: item.materialName,
      spec: item.spec,
      unit: item.unit,
      quantity: item.quantity,
      unitPrice: item.unitPrice,
      remark: item.remark,
      sort: item.sort,
    })),
  }
})

/** 新建时的预估流水：同季节同分类已有最大号 + 1（仅预览，不传给后端） */
const nextSeq = ref(1)
const draftSeason = ref(`${new Date().getFullYear() + 1}赛季`)
const draftCategory = ref('标准件')
function recomputeNextSeq() {
  nextSeq.value = nextSeqFrom(
    records.value.map((r) => r.applicationNo),
    draftSeason.value,
    draftCategory.value,
  )
}

function errorText(error: unknown): string {
  return error instanceof Error ? error.message : '网络不通'
}

/** 当前页（从 1 开始）；筛选变化一律回第 1 页 */
const pageNo = ref(1)
const pageCount = computed(() => (filterTotal.value > 0 ? Math.ceil(filterTotal.value / PAGE_SIZE) : 0))
/** 列表请求序号：只有最新一次请求能写 records/total/错误/loading（契约 §6.4 最新响应保护） */
let listToken = 0

/**
 * 拉当前筛选 + 当前页的列表（契约 §6.2/§6.4）：
 *   - 一次 page 请求：多状态走 `businessStatuses=1&businessStatuses=2`（重复 key，axios indexes:null），
 *     单值与「全部」同样只发一次；服务端按 id 倒序分页，前端不拼页、不合并去重、不相加 total；
 *   - 只有最新一次请求能写 records / filterTotal / 错误 / loading：旧请求晚到不污染新状态；
 *   - 失败显示后端原文 + 重试；请求开始即清错，重试成功后（含空列表）清错并展示结果。
 */
async function load() {
  const token = ++listToken
  loading.value = true
  loadError.value = ''
  const statuses = statusesOfFilter(filter.value)
  const params: ProcurementPageParams = { pageNo: pageNo.value, pageSize: PAGE_SIZE }
  if (statuses.length) params.businessStatuses = statuses
  try {
    const page = await getProcurementPageApi(params)
    if (token !== listToken) return
    if (typeof page?.total !== 'number') throw new Error('单据总数缺失')
    records.value = page.list ?? []
    filterTotal.value = page.total
    // 删除/筛选后当前页可能已越过末页：退回最后一页重新取（仍受 token 保护）
    if (records.value.length === 0 && filterTotal.value > 0 && pageNo.value > 1) {
      pageNo.value = Math.max(1, Math.ceil(filterTotal.value / PAGE_SIZE))
      void load()
      return
    }
  } catch (error) {
    if (token !== listToken) return
    // 不回落 mock：错误可见、页面空态
    records.value = []
    filterTotal.value = 0
    loadError.value = errorText(error)
    ElMessage({
      type: 'error',
      message: `采购单据加载失败：${errorText(error)}`,
      duration: 4000,
    })
  } finally {
    if (token === listToken) loading.value = false
  }
}

/** 翻页：只对当前筛选重新取服务端一页（不起并发叠加，旧请求由 token 丢弃） */
function goPage(next: number) {
  const target = Math.min(Math.max(1, Math.trunc(next)), Math.max(1, pageCount.value))
  if (target === pageNo.value) return
  pageNo.value = target
  void load()
  document.querySelector('.procurement__list-top')?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

/** 重试：重触发当前筛选的全部加载（列表 + 统计 + 待办），不叠加并发请求（旧响应被 token 丢弃） */
function retryAll() {
  void reload()
}

/** 重新拉列表 + 统计 + 待办；详情抽屉打开时同步刷新当前单据（状态以服务端为准） */
async function reload() {
  await Promise.all([load(), loadStats(), loadTodo()])
  const id = active.value?.id
  if (id === undefined) return
  await refreshActive(id)
}

/** 重新取单条（含明细）并刷新轨迹 —— 动作完成后界面状态一定来自服务端 */
async function refreshActive(id: number) {
  try {
    const fresh = await getProcurementApi(id)
    active.value = fresh
    records.value = records.value.map((record) => (record.id === id ? fresh : record))
    await loadTrail(fresh)
  } catch (error) {
    ElMessage({ type: 'error', message: `刷新单据失败：${errorText(error)}`, duration: 4000 })
  }
}

onMounted(async () => {
  window.addEventListener('resize', onResize)
  resolveCurrentUser()
  void loadUsers()
  void loadTodo()
  void loadStats()
  // 先套 query（可能改 filter 并自己 load 一次），再兜底拉一次"当前筛选"的列表：
  // 请求序号只认最新一次，先发后到的旧响应不会盖掉 ?businessStatus=1 的结果
  await applyRouteQuery()
  if (!routeTouchedFilter) await load()
})

/**
 * 路由 query 接入（首页跳过来时带）：
 *   ?id=<id>           打开该单详情抽屉
 *   ?create=1          打开发起表单
 *   ?businessStatus=1  套用状态筛选（服务端过滤，与首页计数同口径）
 *   ?businessStatus=1,2 多值筛选（首页「审批在途 N 张」跳过来时带）
 * query 用完即从地址栏摘掉，避免刷新/返回时反复弹同一个抽屉。
 */
async function applyRouteQuery() {
  const query = route.query
  const rawTab = query.tab
  const tabValue = Array.isArray(rawTab) ? rawTab[0] : rawTab
  if (tabValue === 'advances' || tabValue === 'finance' || tabValue === 'stats') {
    view.value = 'finance'
  }
  const rawStatus = query.businessStatus
  const statusValue = Array.isArray(rawStatus) ? rawStatus[0] : rawStatus
  if (statusValue !== undefined && statusValue !== '') {
    // 支持 'all' / '1' / '1,2'（首页「审批在途」深链）：多值组合映射到已知筛选项，
    // 由 load 一次 page 请求带 businessStatuses 重复 key 交给服务端分页
    const normalized = normalizeStatusFilter(String(statusValue))
    if (normalized) {
      filter.value = normalized
      pageNo.value = 1
      routeTouchedFilter = true
      await load()
    }
  }

  const rawId = query.id
  const idValue = Array.isArray(rawId) ? rawId[0] : rawId
  if (idValue) {
    const id = Number(idValue)
    if (Number.isFinite(id)) {
      await openDetail({ id } as ProcurementApplicationVO)
    }
  }

  const rawCreate = query.create
  const createValue = Array.isArray(rawCreate) ? rawCreate[0] : rawCreate
  if (createValue === '1' || createValue === 'true') openCreate()

  if (Object.keys(query).length) {
    const next = { ...query }
    delete next.id
    delete next.create
    delete next.businessStatus
    void router.replace({ query: next })
  }
}

// 同一页面内再次带 query 跳转（例如首页再点另一张单）也要响应
watch(
  () => route.fullPath,
  () => {
    if (route.path.startsWith('/procurement')) void applyRouteQuery()
  },
)

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
})

const purchaseOpen = ref(false)
const purchaseTarget = ref<ProcurementApplicationVO | null>(null)
const purchaseCandidates = ref<ProcurementApplicationVO[]>([])
const purchaseCandidatesLoading = ref(false)
const purchaseCandidatesError = ref('')
let purchaseCandidatesToken = 0

const canRegisterPurchase = computed(() => userStore.hasPermission('foray:procurement:payment:register'))
const purchaseAllowed = computed(
  () =>
    canRegisterPurchase.value &&
    !!active.value &&
    (active.value.businessStatus === 3 || active.value.businessStatus === 6),
)

/** 顶部入口：不带当前单，重新拉取 status=3/6 的可登记申请 */
async function loadPurchaseCandidates() {
  const token = ++purchaseCandidatesToken
  purchaseCandidatesLoading.value = true
  purchaseCandidatesError.value = ''
  try {
    const all: ProcurementApplicationVO[] = []
    let pageNo = 1
    for (;;) {
      const page = await getProcurementPageApi({
        pageNo,
        pageSize: 100,
        businessStatuses: [3, 6],
      })
      if (token !== purchaseCandidatesToken) return
      if (typeof page?.total !== 'number') throw new Error('单据总数缺失')
      all.push(...(page.list ?? []))
      if (all.length >= page.total || !page.list?.length || pageNo >= 20) break
      pageNo += 1
    }
    purchaseCandidates.value = all
  } catch (error) {
    if (token !== purchaseCandidatesToken) return
    purchaseCandidates.value = []
    purchaseCandidatesError.value = toUserMessage(error)
  } finally {
    if (token === purchaseCandidatesToken) purchaseCandidatesLoading.value = false
  }
}

function openPurchaseEntry() {
  if (!canRegisterPurchase.value) {
    ElMessage({ type: 'error', message: '当前账号没有采购登记权限。' })
    return
  }
  purchaseTarget.value = null
  purchaseOpen.value = true
  void loadPurchaseCandidates()
}

async function openPurchaseFromDetail(record: ProcurementApplicationVO) {
  if (!canRegisterPurchase.value) {
    ElMessage({ type: 'error', message: '当前账号没有采购登记权限。' })
    return
  }
  if (record.businessStatus !== 3 && record.businessStatus !== 6) {
    ElMessage({ type: 'error', message: '只有已审批或已采购的申请可以登记采购。' })
    return
  }
  purchaseTarget.value = active.value?.id === record.id ? active.value : record
  purchaseOpen.value = true
}

async function onPurchaseSubmitted() {
  await reload()
  if (purchaseTarget.value) {
    const id = purchaseTarget.value.id
    const fresh = active.value?.id === id ? active.value : records.value.find((record) => record.id === id)
    if (fresh) purchaseTarget.value = fresh
  } else {
    await loadPurchaseCandidates()
  }
}

async function openDetail(record: ProcurementApplicationVO) {
  active.value = record
  detailOpen.value = true
  // 列表行不带 items：先拿详情（明细 + 最新状态），再并行拉轨迹
  await refreshActive(record.id)
}

function openCreate() {
  editingRecord.value = null
  recomputeNextSeq()
  createOpen.value = true
}

function onHeaderChange(payload: { season: string; category1: string }) {
  draftSeason.value = payload.season
  draftCategory.value = payload.category1
  recomputeNextSeq()
}

function openEdit() {
  if (!active.value) return
  editingRecord.value = active.value
  createOpen.value = true
}

/** 二次确认 + 可选的"填一句说明"（撤回 / 提交会写进流程说明）；取消返回 null */
async function askAction(action: ReturnType<typeof actionsOf>[number]): Promise<string | undefined | null> {
  try {
    if (action.prompt) {
      const { value } = await ElMessageBox.prompt(action.prompt, action.label, {
        confirmButtonText: action.label,
        cancelButtonText: '不做了',
        inputPlaceholder: '不填也可以',
        inputType: 'textarea',
        distinguishCancelAndClose: true,
      })
      return value?.trim() || undefined
    }
    if (action.confirm) {
      await ElMessageBox.confirm(action.confirm, action.label, {
        confirmButtonText: action.label,
        cancelButtonText: '不做了',
        type: action.danger ? 'warning' : 'info',
        distinguishCancelAndClose: true,
      })
    }
    return undefined
  } catch {
    return null
  }
}

/**
 * 详情页动作：submit / cancel / purchase / close / delete 全部走真实接口；
 * 成功后**不猜状态**，await reload()（+ 刷新当前单条）让界面读服务端。
 */
async function runAction(key: ProcurementActionKey) {
  const record = active.value
  if (!record || actionBusy.value) return
  if (key === 'edit') {
    detailOpen.value = false
    openEdit()
    return
  }
  const action = actionsOf(record).find((item) => item.key === key)
  if (!action) return
  if (key === 'purchase') {
    await openPurchaseFromDetail(record)
    return
  }

  const reason = await askAction(action)
  if (reason === null) return

  const lead = leaderTextOf(record, nickname)
  const request: ProcurementUpdateStatusReqVO = { id: record.id, reason }
  actionBusy.value = true
  try {
    switch (key) {
      case 'submit':
        await submitProcurementApi(request)
        ElMessage({
          type: 'success',
          message: `已提交，等待部门负责人审批（审批人：${lead}）。`,
          duration: 3200,
        })
        break
      case 'cancel':
        await cancelProcurementApi(request)
        ElMessage({ type: 'success', message: `${record.applicationNo} 已撤回。`, duration: 2400 })
        break
      case 'close':
        await closeProcurementApi(request)
        ElMessage({ type: 'success', message: `${record.applicationNo} 已关闭。`, duration: 2400 })
        break
      case 'delete':
        await deleteProcurementApi(record.id)
        ElMessage({ type: 'success', message: `${record.applicationNo} 已删除。`, duration: 2400 })
        detailOpen.value = false
        active.value = null
        await reload()
        return
    }
    await reload()
  } catch (error) {
    ElMessage({
      type: 'error',
      message: `${action.label}失败：${errorText(error)}。改好后重新试一次。`,
      duration: 4000,
    })
  } finally {
    actionBusy.value = false
  }
}

function onDetailAction(key: ProcurementActionKey) {
  void runAction(key)
}

/**
 * 新建/编辑提交（真实链路）：
 *   - action = 'submit'：create（返回新 id）→ submit({ id, reason })（返回 processInstanceId）→ reload；
 *     编辑已有单据时先 update 再 submit；
 *   - action = 'draft' ：create 或 update 后 reload（状态由服务端给，不在前端写 businessStatus）。
 * 任何一步失败 → 错误 toast，抽屉保持打开（表单内容不丢），绝不本地把状态改成"已提交"。
 */
async function onCreateSubmit(payload: ProcurementApplicationSaveVO, action: 'draft' | 'submit') {
  if (submitting.value) return
  submitting.value = true
  try {
    const id = payload.id ?? (await createProcurementApi(payload))
    if (payload.id) await updateProcurementApi(payload)

    if (action === 'submit') {
      // 提交只带 id：后端不向提交方收集审批说明（提交说明走 BPM 的 startUser reason，前端无入口），
      // 也不把东西写进单据备注
      await submitProcurementApi({ id })
      createOpen.value = false
      ElMessage({
        type: 'success',
        message: '已提交，等待部门负责人审批。',
        duration: 3200,
      })
      await reload()
      return
    }

    createOpen.value = false
    ElMessage({ type: 'success', message: '已存成草稿，只有你自己看得到。', duration: 2600 })
    await reload()
  } catch (error) {
    ElMessage({
      type: 'error',
      message: `保存失败：${errorText(error)}。改好后重新提交。`,
      duration: 4000,
    })
  } finally {
    submitting.value = false
  }
}

function onSaveDraft(payload: ProcurementApplicationSaveVO) {
  void onCreateSubmit(payload, 'draft')
}

function onCreateFromEmpty() {
  openCreate()
}

function onFilter(value: string | number) {
  const next = String(value)
  if (next === filter.value) return
  filter.value = next
  pageNo.value = 1
  void load()
}
</script>

<template>
  <div class="page">
    <DsPageHeader
      title="采购"
      description="用钱买料的单子都从这里发起，经组长审批后登记采购，最后归档。"
    >
      <template #actions>
        <DsSegmentedControl v-model="view" :options="viewOptions" aria-label="视图" />
        <el-button size="small" type="primary" class="ds-btn--signal procurement__create" aria-label="新建采购单据" @click="openCreate">新建单据</el-button>
      </template>
    </DsPageHeader>

    <div class="procurement" :class="{ 'is-narrow': layout.narrow, 'is-compact': layout.compact }">
      <ul class="summary" aria-label="采购概览">
        <li class="summary__item">
          <span class="summary__label">待我审批</span>
          <span class="summary__value">{{ countText(todoTotal) }}</span>
          <span class="summary__hint">{{ todoError ? '待办没取到' : '本人采购待办（仅采购流程）' }}</span>
        </li>
        <li class="summary__item">
          <span class="summary__label">在途</span>
          <span class="summary__value">{{ countText(inFlightCount) }}</span>
          <span class="summary__hint">已提交 {{ countText(statCount(1)) }} · 审批中 {{ countText(statCount(2)) }}</span>
        </li>
        <li class="summary__item">
          <span class="summary__label">待我改</span>
          <span class="summary__value">{{ countText(changeCount) }}</span>
          <span class="summary__hint">
            {{ rejectedCount === null || draftCount === null ? '统计没取到' : `${rejectedCount} 张被驳回，${draftCount} 张草稿` }}
          </span>
        </li>
        <li class="summary__item">
          <span class="summary__label">已审批及以后</span>
          <span class="summary__value">{{ countText(approvedCount) }}</span>
          <span class="summary__hint">合计 {{ formatAmount(approvedAmount) }}</span>
        </li>
      </ul>

      <div v-if="view !== 'finance'" class="toolbar">
        <DsSegmentedControl
          :model-value="filter"
          :options="STATUS_FILTERS"
          aria-label="状态筛选"
          @update:model-value="onFilter"
        />
        <span class="toolbar__count">{{ loadError || loading ? '—' : `${filterTotal} 张` }}</span>
        <span v-if="multiStatusNote" class="toolbar__note">{{ multiStatusNote }}</span>
        <DsStatusTag
          v-if="rejectedCount && filter !== '4'"
          tone="fault"
          :label="`${rejectedCount} 张被驳回`"
          @click="onFilter('4')"
        />
        <el-button
          v-if="summaryFailed"
          size="small"
          link
          :title="statsError || todoError"
          @click="retryAll"
        >
          统计没取到，重试
        </el-button>
      </div>

      <section v-if="view === 'list'" class="panel procurement__list-top" aria-label="单据列表">
        <!-- 列表取数失败：错误条 + 「没取到」空态，绝不拿本地假数据顶（见 §4.4 验收） -->
        <div v-if="loadError" class="load-error" role="alert">
          <span class="load-error__text">单据没取到：{{ loadError }}</span>
          <el-button size="small" @click="retryAll">重试</el-button>
        </div>
        <ProcurementList
          v-else
          :records="filteredRows"
          :loading="loading"
          :nickname="nickname"
          :filtered="filter !== 'all'"
          @open="openDetail"
          @create="onCreateFromEmpty"
        />
      </section>

      <section v-else-if="view === 'board'" class="panel panel--board" aria-label="单据看板">
        <ProcurementBoard :records="records" :nickname="nickname" @open="openDetail" />
      </section>

      <ProcurementFinance v-else @open-purchase="openPurchaseEntry" />

      <!-- 服务端分页：当前筛选 + 当前页；列表与看板共用（看板只展示当前页记录） -->
      <el-pagination
        v-if="view !== 'finance' && !loadError && filterTotal > 0"
        class="pager"
        aria-label="采购单据分页"
        background
        layout="total, prev, pager, next"
        :total="filterTotal"
        :page-size="PAGE_SIZE"
        :current-page="pageNo"
        @current-change="goPage"
      />

      <p class="procurement__foot">
        合计由服务端按明细汇总；被驳回的单改完可以直接重新提交，不用另开一张。
        单据号由服务端生成，新建表单里看到的是按现有流水估的预览。
      </p>
    </div>

    <ProcurementDetail
      v-model:open="detailOpen"
      :record="active"
      :trail="trail"
      :trail-loading="trailLoading"
      :trail-error="trailError"
      :nickname="nickname"
      :busy="actionBusy"
      :purchase-allowed="purchaseAllowed"
      @action="onDetailAction"
    />

    <ProcurementCreate
      v-model:open="createOpen"
      :initial="createInitial"
      :next-seq="nextSeq"
      :current-user-name="currentUser?.nickname ?? '—'"
      :submitting="submitting"
      @submit="onCreateSubmit"
      @save-draft="onSaveDraft"
      @change-header="onHeaderChange"
    />

    <PurchaseRegisterDialog
      v-model:open="purchaseOpen"
      :application="purchaseTarget"
      :candidates="purchaseCandidates"
      :candidates-loading="purchaseCandidatesLoading"
      :candidates-error="purchaseCandidatesError"
      :payers="payerOptions"
      :current-user-id="currentUser?.id ?? userStore.user?.id ?? null"
      @submitted="onPurchaseSubmitted"
      @retry-candidates="loadPurchaseCandidates"
    />
  </div>
</template>

<style scoped lang="scss">
.procurement {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
  min-width: 0;
}

.summary {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--density-gap);
  margin: 0;
  padding: 0;
  list-style: none;
}

.procurement.is-compact .summary {
  grid-template-columns: minmax(0, 1fr);
}

.summary__item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  padding: var(--space-3) var(--space-4);
  border-radius: var(--radius-md);
  border: 1px solid var(--color-line);
  background: var(--color-surface);
}

.summary__label {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.summary__value {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.toolbar__note {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.summary__hint {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.procurement__create {
  min-height: 44px;
}

.toolbar {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  flex-wrap: wrap;
  min-width: 0;
}

/*
 * 手机：状态筛选共 10 项，横排 min-content 约 544px，会把 390 视口页面撑到 561px。
 * compact 下让细分段在自身范围内换行（不横向滚动页面、不删选项），保证 A3 §6 全页无横向溢出。
 */
.procurement.is-compact .toolbar :deep(.seg) {
  flex-wrap: wrap;
  row-gap: 2px;
  border-radius: var(--radius-md);
}

.toolbar__count {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.load-error {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin: 12px;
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

.panel {
  min-width: 0;
  padding: var(--space-4);
  border-radius: var(--radius-lg);
  border: 1px solid var(--color-line);
  background: var(--color-surface);
}

.pager {
  display: flex;
  justify-content: center;
  width: 100%;
  min-width: 0;
  padding: 8px 0;
}

.pager :deep(.el-pagination__total) {
  margin-right: auto;
}

.pager :deep(.el-pager) {
  flex-wrap: wrap;
  justify-content: center;
  min-width: 0;
}

.pager :deep(button),
.pager :deep(.el-pager li) {
  min-width: 44px;
  min-height: 44px;
}

/* 看板四栏在窄屏换成两栏、手机一栏（scoped 媒体查询在本工程里不稳，用父类判断） */
.procurement.is-narrow .panel--board :deep(.board) {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}

/* compact 不改栏数：两栏并排比一栏叠四屏好用（流水方向仍是左收口、右归档） */
.procurement.is-compact .panel--board :deep(.board) {
  gap: var(--space-3);
}

.procurement.is-compact .panel--board :deep(.board__col) {
  padding: var(--space-3);
}

.procurement.is-compact .panel--board :deep(.board__hint),
.procurement.is-compact .panel--board :deep(.board__summary) {
  display: none;
}

/* 手机两栏并排：卡片内部改成一列（单号 / 金额 / 状态 / 谁在等），标签缩小一档 */
.procurement.is-compact .panel--board :deep(.card__row) {
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
}

.procurement.is-compact .panel--board :deep(.card__no) {
  letter-spacing: 0;
  font-size: var(--font-size-11);
}

.procurement.is-compact .panel--board :deep(.card__meta) {
  display: none;
}

.procurement.is-compact .panel--board :deep(.ds-tag) {
  padding: 1px var(--space-1);
  font-size: var(--font-size-11);
}

.procurement.is-compact .panel {
  padding: var(--space-3);
}

.procurement__foot {
  margin: 0;
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}
</style>
