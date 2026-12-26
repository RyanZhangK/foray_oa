<script setup lang="ts">
/**
 * 采购资金页（/procurement?tab=advances|finance|stats）
 * 资金写全部经 api/finance.ts 注入 Idempotency-Key；成功后重取列表/详情/统计。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { DsSegmentedControl, type SegmentOption } from '@/components/ds'
import {
  cancelPurchaseApi,
  confirmReceivableReturnApi,
  confirmRepaymentApi,
  createReceivableReturnApi,
  createRefundApi,
  createRepaymentApi,
  getAdvancePageApi,
  getMyAdvancePageApi,
  getMyAdvanceSummaryApi,
  getReceivableReturnApi,
  getPurchaserDesignationListApi,
  designatePurchaserApi,
  revokePurchaserDesignationApi,
  getReceivableReturnMyPageApi,
  getRepaymentApi,
  getReceivableReturnPageApi,
  getReconcilePageApi,
  getRepaymentPageApi,
  getStatsAgingApi,
  getStatsBreakdownApi,
  getStatsExportApi,
  getStatsSummaryApi,
  getStatsTrendApi,
  getMyAdvanceExportApi,
  getAdvanceExportApi,
  objectRepaymentApi,
  resolveReconcileApi,
  uploadFinanceAttachmentApi,
  voidReceivableReturnApi,
  withdrawRepaymentApi,
  type FinanceRow,
  type MyAdvanceSummary,
} from '@/api/finance'
import { formatAmount } from '@/utils/format'
import { toUserMessage } from '@/utils/error'
import { subscribeRefresh, todayShanghai } from '@/utils/refreshBus'
import { useUserStore } from '@/stores/user'

type TabKey = 'advances' | 'finance' | 'stats'
const tabOptions: SegmentOption[] = [
  { label: '垫付与归还', value: 'advances' },
  { label: '资金台账', value: 'finance' },
  { label: '统计', value: 'stats' },
]
const STATUS_FILTERS: SegmentOption[] = [
  { label: '全部', value: 'all' },
  { label: '待归还', value: 'pending_return' },
  { label: '部分归还', value: 'partial' },
  { label: '待确认', value: 'pending_confirm' },
  { label: '已结清', value: 'settled' },
  { label: '有异议', value: 'objected' },
  { label: '应退', value: 'receivable' },
  { label: '已冲销', value: 'reversed' },
]
const VALID_TABS: TabKey[] = ['advances', 'finance', 'stats']
const VALID_STATUS = new Set(STATUS_FILTERS.map((o) => String(o.value)))

const route = useRoute()
const userStore = useUserStore()
const printTitle = computed(() => (tab.value === 'advances' ? '我的垫付' : tab.value === 'finance' ? '资金台账' : '资金统计'))
const printStatus = computed(
  () => String(STATUS_FILTERS.find((option) => String(option.value) === status.value)?.label ?? '全部'),
)
const can = (perm: string) => userStore.hasPermission(perm)
const emit = defineEmits<{ 'open-purchase': [] }>()
const isFinanceRole = computed(() => userStore.roles.includes('foray_finance'))
const purchaseEntryLabel = computed(() => (isFinanceRole.value ? '登记支付' : '登记采购'))
const purchaseEntryTestid = computed(() => (isFinanceRole.value ? 'payment-register-entry' : 'purchase-register-entry'))
const tab = ref<TabKey>('advances')
const status = ref('all')
const returnId = ref<number | null>(null)
const pageNo = ref(1)
const pageSize = 10
const loading = ref(false)
const error = ref('')
const total = ref(0)
const rows = ref<FinanceRow[]>([])
const repayments = ref<FinanceRow[]>([])
const returns = ref<FinanceRow[]>([])
const reconciles = ref<FinanceRow[]>([])
const summary = ref<MyAdvanceSummary | null>(null)
const stats = ref<FinanceRow | null>(null)
const trend = ref<FinanceRow[]>([])
const breakdown = ref<FinanceRow[]>([])
const aging = ref<FinanceRow[]>([])
const returnDetail = ref<FinanceRow | null>(null)
const returnDetailId = ref<number | null>(null)
const repaymentDetail = ref<FinanceRow | null>(null)
const repaymentDetailOpen = ref(false)
const repaymentDetailError = ref('')
const returnDialogOpen = ref(false)
const designationAppId = ref<number | null>(null)
const designationRows = ref<FinanceRow[]>([])
const designationCurrent = ref<FinanceRow | null>(null)
const designationUserId = ref<number | null>(null)
const designationReason = ref('')
const designationLoaded = ref(false)
const designationError = ref('')
const returnFile = ref<File | null>(null)
const returnAmount = ref('')
const returnRemark = ref('')
const returnTarget = ref<FinanceRow | null>(null)
const upload = ref<HTMLInputElement | null>(null)

const isRepaymentList = computed(() => tab.value === 'advances' && ['pending_confirm', 'objected'].includes(status.value))
const returnPage = ref(1)
const returnTotal = ref(0)
const reconcilePage = ref(1)
const reconcileTotal = ref(0)
const keyword = ref('')
const advanceDates = ref<string[]>([])
const statDates = ref<string[]>([])
const dimensions = { member: '成员', dept: '组别', category: '物料类别', fundSource: '资金来源', settleStatus: '结算状态' }
const statDefaults = {
  dimension: 'member', granularity: 'month', memberId: '', deptId: '', season: '', category: '',
  fundSource: '', settleStatus: '', agingBucket: '',
}
const filters = ref({ ...statDefaults })
/** 统一错误文案：不把接口/堆栈/英文错误码直接透给用户（OA-17）。 */
const errText = (e: unknown) => toUserMessage(e)

function s(row: FinanceRow, key: string): string {
  const v = row[key]
  return v == null ? '' : String(v)
}
const STATUS_LABELS: Record<string, string> = {
  pending_return: '待归还',
  partial: '部分归还',
  pending_confirm: '待确认到账',
  settled: '已结清',
  objected: '已提出异议',
  receivable: '应退未退',
  reversed: '已冲销',
  PENDING_RETURN: '待归还',
  PENDING_CONFIRM: '待确认',
  PARTIAL_CONFIRM: '部分确认',
  OBJECTED: '已提出异议',
  VOIDED: '已作废',
  CONFIRMED: '已确认',
  REVERSED: '已冲销',
  OPEN: '待核对',
  CONFIRMED_HEADER: '已确认',
}
function statusLabel(v: unknown): string {
  const key = v == null ? '' : String(v)
  return STATUS_LABELS[key] || '处理中'
}
function n(row: FinanceRow, key: string): number {
  const v = Number(row[key])
  return Number.isFinite(v) ? v : 0
}

function readRoute() {
  const q = route.query
  const rawTab = Array.isArray(q.tab) ? q.tab[0] : q.tab
  tab.value = rawTab && (VALID_TABS as string[]).includes(String(rawTab)) ? (String(rawTab) as TabKey) : 'advances'
  const rawStatus = Array.isArray(q.status) ? q.status[0] : q.status
  status.value = rawStatus && VALID_STATUS.has(String(rawStatus)) ? String(rawStatus) : 'all'
  const rawReturn = Array.isArray(q.returnId) ? q.returnId[0] : q.returnId
  const rid = rawReturn ? Number(rawReturn) : NaN
  returnId.value = Number.isFinite(rid) && rid > 0 ? rid : null
}

function applyRange(value: string[] | null) {
  if (tab.value === 'stats') statDates.value = value ?? []
  else advanceDates.value = value ?? []
  onStatus()
}
function dates(range: string[] | null) {
  return range?.length === 2 ? { startDate: range[0], endDate: range[1] } : {}
}
function advanceQuery() {
  return {
    ...dates(advanceDates.value),
    ...(keyword.value.trim() ? { keyword: keyword.value.trim() } : {}),
    ...(status.value === 'all' ? {} : { settleStatus: status.value }),
  }
}
function statsQuery() {
  const values = Object.entries(filters.value).filter(([, value]) => value?.trim())
  return { ...Object.fromEntries(values), ...dates(statDates.value) }
}
function resetFilters() {
  if (tab.value === 'stats') {
    filters.value = { ...statDefaults }
    statDates.value = []
  } else {
    keyword.value = ''
    status.value = 'all'
    advanceDates.value = []
  }
  onStatus()
}
function clampPage(page: number, count: number) {
  return Math.min(page, Math.max(1, Math.ceil(count / pageSize)))
}

/**
 * 请求序号：写后刷新、显式事件、跨标签、轮询可能同时触发，只允许最后一次请求写入页面，
 * 较早返回的过期响应直接丢弃（防乱序覆盖新数据）。
 */
let reloadSeq = 0
let unsubscribeRefresh: (() => void) | null = null

async function reload(options: { silent?: boolean } = {}) {
  const seq = ++reloadSeq
  const activeTab = tab.value
  const listQuery = { ...advanceQuery(), pageNo: pageNo.value, pageSize }
  const returnQuery = { pageNo: returnPage.value, pageSize }
  const repaymentQuery = { status: status.value, pageNo: pageNo.value, pageSize }
  const repaymentList = isRepaymentList.value
  if (!options.silent) loading.value = true
  error.value = ''
  try {
    if (activeTab === 'advances') {
      const nextSummary = await getMyAdvanceSummaryApi()
      let nextRows = rows.value
      let nextRepayments = repayments.value
      let nextTotal = total.value
      if (repaymentList) {
        const p = await getRepaymentPageApi(repaymentQuery)
        nextRepayments = p.list ?? []
        nextTotal = p.total ?? 0
      } else {
        const p = await getMyAdvancePageApi(listQuery)
        nextRows = p.list ?? []
        nextTotal = p.total ?? 0
      }
      const rp = can('foray:procurement:receivable:return:query')
        ? await getReceivableReturnPageApi(returnQuery)
        : await getReceivableReturnMyPageApi(returnQuery)
      let nextDetail = repaymentDetail.value
      let nextDetailError = ''
      let detailFailed = false
      if (returnId.value) {
        try {
          nextDetail = await getRepaymentApi(returnId.value)
        } catch (e) {
          nextDetail = null
          nextDetailError = errText(e)
          detailFailed = true
        }
      }
      if (seq !== reloadSeq) return
      summary.value = nextSummary
      rows.value = nextRows
      repayments.value = nextRepayments
      total.value = nextTotal
      returns.value = rp.list ?? []
      returnTotal.value = rp.total ?? 0
      if (returnId.value) {
        repaymentDetail.value = nextDetail
        repaymentDetailError.value = nextDetailError
        if (!detailFailed) repaymentDetailOpen.value = true
      }
    } else if (activeTab === 'finance') {
      const p = await getAdvancePageApi(listQuery)
      const rec = await getReconcilePageApi({ status: 'OPEN', pageNo: reconcilePage.value, pageSize })
      if (seq !== reloadSeq) return
      rows.value = p.list ?? []
      total.value = p.total ?? 0
      reconciles.value = rec.list ?? []
      reconcileTotal.value = rec.total ?? 0
    } else {
      const params = statsQuery()
      const nextStats = await getStatsSummaryApi(params)
      const nextTrend = await getStatsTrendApi(params)
      const nextBreakdown = await getStatsBreakdownApi(params)
      const nextAging = await getStatsAgingApi({ ...params, asOfDate: params.endDate })
      if (seq !== reloadSeq) return
      stats.value = nextStats
      trend.value = nextTrend
      breakdown.value = nextBreakdown
      aging.value = nextAging
    }
    if (activeTab !== 'stats') {
      const last = clampPage(pageNo.value, total.value)
      const lastReturn = clampPage(returnPage.value, returnTotal.value)
      const lastRec = clampPage(reconcilePage.value, reconcileTotal.value)
      if (last !== pageNo.value || lastReturn !== returnPage.value || lastRec !== reconcilePage.value) {
        pageNo.value = last
        returnPage.value = lastReturn
        reconcilePage.value = lastRec
        await reload(options)
      }
    }
  } catch (e) {
    if (seq === reloadSeq) error.value = errText(e)
  } finally {
    if (seq === reloadSeq) loading.value = false
  }
}

function onTab() {
  pageNo.value = 1
  returnPage.value = reconcilePage.value = 1
  void reload()
}
function onStatus() {
  pageNo.value = 1
  void reload()
}
function goPage(p: number) {
  pageNo.value = p
  void reload()
}
async function confirmHeader(row: FinanceRow) {
  try {
    await confirmRepaymentApi({ repaymentId: n(row, 'id') })
    ElMessage({ type: 'success', message: '已确认到账。' })
    await reload()
  } catch (e) {
    ElMessage({ type: 'error', message: errText(e), duration: 4000 })
  }
}
async function objectHeader(row: FinanceRow) {
  try {
    const { value } = await ElMessageBox.prompt('请填写异议原因', '提出异议', { inputPlaceholder: '原因' })
    await objectRepaymentApi({ repaymentId: n(row, 'id'), reason: value })
    ElMessage({ type: 'success', message: '已提出异议，待财务核对。' })
    await reload()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage({ type: 'error', message: errText(e), duration: 4000 })
  }
}
async function withdrawHeader(row: FinanceRow) {
  try {
    await withdrawRepaymentApi({ repaymentId: n(row, 'id') })
    ElMessage({ type: 'success', message: '异议已撤回。' })
    await reload()
  } catch (e) {
    ElMessage({ type: 'error', message: errText(e), duration: 4000 })
  }
}

async function cancelPurchase(row: FinanceRow) {
  try {
    await ElMessageBox.confirm(
      '取消采购批次不改变实际支付；如实际付款需退款请走退款流程；错误支付由财务冲销。',
      '取消采购批次',
      { type: 'warning', confirmButtonText: '确认取消', cancelButtonText: '再想想' },
    )
    const { value } = await ElMessageBox.prompt('取消原因（必填）', '取消采购批次', { inputPlaceholder: '原因' })
    await cancelPurchaseApi({ purchaseId: n(row, 'purchaseId'), reason: value })
    ElMessage({ type: 'success', message: '采购批次已取消（不释放额度、不生成退款）。' })
    await reload()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage({ type: 'error', message: errText(e), duration: 4000 })
  }
}

async function registerRepayment(row: FinanceRow) {
  try {
    const { value } = await ElMessageBox.prompt('本次归还金额（不超过待归还金额）', '登记归还', {
      appendTo: document.body,
      customClass: 'finance-repayment-prompt',
      inputPlaceholder: `可用 ${s(row, 'outstandingAmount')}`,
    })
    const amt = Number(value)
    if (!Number.isFinite(amt) || amt <= 0) throw new Error('金额不合法')
    await createRepaymentApi({
      payerUserId: n(row, 'payerUserId'),
      repaymentDate: todayShanghai(),
      totalAmount: amt,
      items: [{ paymentId: n(row, 'paymentId'), amount: amt }],
    })
    ElMessage({ type: 'success', message: '已登记，待付款人确认到账。' })
    await reload()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage({ type: 'error', message: errText(e), duration: 4000 })
  }
}

async function refund(row: FinanceRow) {
  try {
    const { value: amountText } = await ElMessageBox.prompt('退款金额（不超过可退净额）', '登记退款', {
      inputPlaceholder: `净额 ${s(row, 'netAmount')}`,
    })
    const amount = Number(amountText)
    if (!Number.isFinite(amount) || amount <= 0) throw new Error('金额不合法')
    const { value: reason } = await ElMessageBox.prompt('退款原因（必填）', '登记退款', { inputPlaceholder: '原因' })
    await createRefundApi({
      applicationId: n(row, 'applicationId'),
      refundDate: todayShanghai(),
      totalAmount: amount,
      reason,
      allocations: [{ paymentId: n(row, 'paymentId'), amount, sourceType: s(row, 'sourceType') }],
    })
    ElMessage({ type: 'success', message: '退款已登记，应收/冲突已按规则重算。' })
    await reload()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage({ type: 'error', message: errText(e), duration: 4000 })
  }
}

async function resolveRec(row: FinanceRow, action: 'CONFIRM' | 'CANCEL') {
  try {
    const { value } = await ElMessageBox.prompt('处理说明（必填）', action === 'CONFIRM' ? '确认对账' : '取消对账', {
      inputPlaceholder: '原因/说明',
    })
    await resolveReconcileApi({ id: n(row, 'id'), action, reason: value })
    ElMessage({ type: 'success', message: '对账项已处理。' })
    await reload()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage({ type: 'error', message: errText(e), duration: 4000 })
  }
}

function openReturn(row: FinanceRow) {
  returnDetailId.value = n(row, 'id')
  returnDetail.value = null
  void getReceivableReturnApi(n(row, 'id')).then((v) => { returnDetail.value = v }).catch((e) => ElMessage({ type: 'error', message: errText(e) }))
}
async function confirmReturn(row: FinanceRow) {
  try {
    await confirmReceivableReturnApi({ returnId: n(row, 'id') })
    ElMessage({ type: 'success', message: '已确认实际归还，应收减少。' })
    returnDetailId.value = n(row, 'id')
    await reload()
  } catch (e) {
    ElMessage({ type: 'error', message: errText(e), duration: 4000 })
  }
}
async function voidReturn(row: FinanceRow) {
  try {
    const { value } = await ElMessageBox.prompt('作废原因（必填）', '作废返还', { inputPlaceholder: '原因' })
    await voidReceivableReturnApi({ returnId: n(row, 'id'), reason: value })
    ElMessage({ type: 'success', message: '返还单已作废。' })
    await reload()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage({ type: 'error', message: errText(e), duration: 4000 })
  }
}
function openReturnCreate(row: FinanceRow) {
  returnTarget.value = row
  returnAmount.value = s(row, 'receivableAmount')
  returnRemark.value = ''
  returnFile.value = null
  returnDialogOpen.value = true
}
function onReturnFile(ev: Event) {
  const input = ev.target as HTMLInputElement
  returnFile.value = input.files && input.files[0] ? input.files[0] : null
}
async function submitReturnCreate() {
  const row = returnTarget.value
  if (!row) return
  try {
    const amount = Number(returnAmount.value)
    if (!Number.isFinite(amount) || amount <= 0) throw new Error('金额不合法')
    if (!returnFile.value) throw new Error('请上传凭证文件')
    const v = await uploadFinanceAttachmentApi(n(row, 'applicationId'), 'RECEIVABLE_RETURN', returnFile.value)
    const fileId = Number(v.fileId)
    await createReceivableReturnApi({
      payerUserId: n(row, 'payerUserId'),
      returnDate: todayShanghai(),
      totalAmount: amount,
      items: [{ paymentId: n(row, 'paymentId'), amount }],
      voucherFileIds: [fileId],
      remark: returnRemark.value || undefined,
    })
    ElMessage({ type: 'success', message: '已登记实际归还，待财务确认（登记不减应收）。' })
    returnDialogOpen.value = false
    await reload()
  } catch (e) {
    ElMessage({ type: 'error', message: errText(e), duration: 4000 })
  }
}

function printPage() {
  window.print()
}

async function exportCsv(kind: 'my' | 'all' | 'stats') {
  try {
    const blob = kind === 'my'
      ? await getMyAdvanceExportApi(advanceQuery())
      : kind === 'all'
        ? await getAdvanceExportApi(advanceQuery())
        : await getStatsExportApi(statsQuery())
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = kind === 'stats' ? 'finance-stats.csv' : kind === 'my' ? 'advance-my.csv' : 'advances.csv'
    a.click()
    URL.revokeObjectURL(url)
  } catch (e) {
    ElMessage({ type: 'error', message: errText(e), duration: 4000 })
  }
}

watch(
  () => route.query,
  () => {
    readRoute()
    onTab()
  },
  { immediate: true },
)

readRoute()
void reload()

onMounted(() => {
  // 资金写（api/finance.ts）成功后统一走 refreshBus；同页事件可能与本页 reload 并发，靠序号防乱序。
  unsubscribeRefresh = subscribeRefresh({
    domain: 'finance',
    onRefresh: () => {
      void reload({ silent: true })
    },
  })
})

onBeforeUnmount(() => {
  unsubscribeRefresh?.()
  unsubscribeRefresh = null
  // 卸载后让所有未返回的请求都过期，避免回写已销毁页面状态。
  reloadSeq += 1
})

defineExpose({ reload, exportCsv })
async function loadDesignation() {
  if (!designationAppId.value) {
    ElMessage({ type: 'warning', message: '请输入采购申请 ID。' })
    return
  }
  designationError.value = ''
  designationLoaded.value = false
  try {
    const r = await getPurchaserDesignationListApi(designationAppId.value)
    designationCurrent.value = (r.current as FinanceRow | null) ?? null
    designationRows.value = (r.history as FinanceRow[]) ?? []
    designationLoaded.value = true
  } catch (e) {
    designationError.value = errText(e)
  }
}
async function designate() {
  if (!designationAppId.value || !designationUserId.value) {
    ElMessage({ type: 'warning', message: '请填写申请 ID 与被指定人 ID。' })
    return
  }
  try {
    await designatePurchaserApi({
      applicationId: designationAppId.value,
      purchaserUserId: designationUserId.value,
      reason: designationReason.value || undefined,
    })
    ElMessage({ type: 'success', message: '已保存采购人指定。' })
    await loadDesignation()
  } catch (e) {
    ElMessage({ type: 'error', message: errText(e), duration: 4000 })
  }
}
async function revokeDesignation(row: FinanceRow) {
  if (!designationAppId.value) return
  let value: string
  try {
    value = (await ElMessageBox.prompt('撤销原因必填。', '撤销采购人指定', {
      inputPattern: /^[\s\S]{1,200}$/,
      inputErrorMessage: '请填写撤销原因（1–200 字）。',
    })).value
  } catch { return }
  try {
    await revokePurchaserDesignationApi({
      applicationId: designationAppId.value,
      id: n(row, 'id'),
      reason: value,
    })
    ElMessage({ type: 'success', message: '已撤销采购人指定。' })
    await loadDesignation()
  } catch (e) {
    ElMessage({ type: 'error', message: errText(e), duration: 4000 })
  }
}

</script>

<template>
  <div class="finance print-area">
    <div class="print-only finance__print-head">
      <h2>{{ printTitle }}</h2>
      <p>范围：{{ printStatus }}；第 {{ pageNo }} 页；打印日期：{{ todayShanghai() }}；金额单位：元</p>
    </div>

    <div class="finance__bar no-print">
      <DsSegmentedControl v-model="tab" :options="tabOptions" aria-label="资金视图" @update:model-value="onTab" />
      <span class="muted" role="status" aria-live="polite">{{ loading ? '加载中…' : `${total} 条` }}</span>
      <el-button
        v-if="can('foray:procurement:payment:register')"
        size="small"
        type="primary"
        class="ds-btn--signal"
        :data-testid="purchaseEntryTestid"
        @click="emit('open-purchase')"
      >
        {{ purchaseEntryLabel }}
      </el-button>
      <el-button size="small" @click="printPage">打印明细</el-button>
    </div>

    <div v-if="error" class="err no-print" role="alert">
      <span>资金信息没取到：{{ error }}</span>
      <el-button size="small" @click="reload()">重试</el-button>
    </div>

    <div v-if="tab !== 'stats' && !isRepaymentList" class="toolbar filters no-print">
      <el-input v-model="keyword" clearable placeholder="单号或物料" aria-label="单号或物料" @change="onStatus" />
      <label class="date-label" for="payment-from">支付开始日期</label>
      <label class="date-label" for="payment-to">支付结束日期</label>
      <el-date-picker :id="['payment-from', 'payment-to']" :model-value="advanceDates" type="daterange" value-format="YYYY-MM-DD" start-placeholder="支付开始日期" end-placeholder="支付结束日期" @update:model-value="applyRange" />
      <el-button size="small" @click="resetFilters">清空筛选</el-button>
    </div>
    <template v-if="tab === 'advances'">
      <ul v-if="summary" class="cards" aria-label="我的垫付概览">
        <li><span class="label">待归还</span><b>{{ formatAmount(summary.pendingReturnAmount) }}</b><span class="hint">未结 {{ summary.unsettledCount }} 笔</span></li>
        <li><span class="label">待确认到账</span><b>{{ formatAmount(summary.pendingConfirmAmount) }}</b><span class="hint">{{ summary.pendingConfirmCount }} 笔（异议项请查看“有异议”）</span></li>
        <li><span class="label">已确认归还</span><b>{{ formatAmount(summary.confirmedReturnedAmount) }}</b><span class="hint">净垫付 {{ formatAmount(summary.netAdvance) }}</span></li>
        <li><span class="label">异议冻结</span><b>{{ formatAmount(summary.disputedAmount) }}</b><span class="hint">退款 {{ formatAmount(summary.refundTotal) }}</span></li>
      </ul>

      <div class="toolbar no-print">
        <DsSegmentedControl v-model="status" :options="STATUS_FILTERS" aria-label="垫付状态" @update:model-value="onStatus" />
        <el-button v-if="!isRepaymentList" size="small" @click="exportCsv('my')">导出我的垫付</el-button>
      </div>

      <section v-if="isRepaymentList" class="panel">
        <el-table :data="repayments" size="small" empty-text="没有待确认/异议的归还单">
          <el-table-column label="归还单号" min-width="150"><template #default="{ row }">{{ s(row, 'repaymentNo') }}</template></el-table-column>
          <el-table-column label="金额" min-width="110"><template #default="{ row }">{{ formatAmount(s(row, 'totalAmount')) }}</template></el-table-column>
          <el-table-column label="状态" min-width="110"><template #default="{ row }">{{ statusLabel(row.status) }}</template></el-table-column>
          <el-table-column label="操作" min-width="200">
            <template #default="{ row }">
              <el-button v-if="s(row, 'status') === 'PENDING_CONFIRM' || s(row, 'status') === 'PARTIAL_CONFIRM'" size="small" type="primary" class="ds-btn--signal" @click="confirmHeader(row)">确认到账</el-button>
              <el-button v-if="s(row, 'status') !== 'OBJECTED'" size="small" @click="objectHeader(row)">有异议</el-button>
              <el-button v-if="s(row, 'status') === 'OBJECTED'" size="small" @click="withdrawHeader(row)">撤回异议</el-button>
            </template>
          </el-table-column>
        </el-table>
      </section>

      <section v-else class="panel">
        <el-table :data="rows" size="small" empty-text="没有符合条件的垫付支付">
          <el-table-column label="支付/采购" min-width="150"><template #default="{ row }">{{ s(row, 'purchaseNo') || s(row, 'paymentId') }}</template></el-table-column>
          <el-table-column label="材料" min-width="140"><template #default="{ row }">{{ s(row, 'materialSummary') }}</template></el-table-column>
          <el-table-column label="原支付" min-width="100"><template #default="{ row }">{{ formatAmount(s(row, 'originalAmount')) }}</template></el-table-column>
          <el-table-column label="净额" min-width="100"><template #default="{ row }">{{ formatAmount(s(row, 'netAmount')) }}</template></el-table-column>
          <el-table-column label="已确认" min-width="100"><template #default="{ row }">{{ formatAmount(s(row, 'confirmedReturnedAmount')) }}</template></el-table-column>
          <el-table-column label="待归还" min-width="100"><template #default="{ row }">{{ formatAmount(s(row, 'outstandingAmount')) }}</template></el-table-column>
          <el-table-column label="应退" min-width="100"><template #default="{ row }">{{ formatAmount(s(row, 'receivableAmount')) }}</template></el-table-column>
          <el-table-column label="状态" min-width="100"><template #default="{ row }">{{ statusLabel(row.status) }}</template></el-table-column>
          <el-table-column label="操作" min-width="130">
            <template #default="{ row }">
              <el-button v-if="n(row, 'receivableAmount') > 0 && (can('foray:procurement:receivable:return:create') || n(row, 'payerUserId') === (userStore.user?.id ?? 0))" size="small" type="primary" class="ds-btn--signal" @click="openReturnCreate(row)">登记应退返还</el-button>
            </template>
          </el-table-column>
        </el-table>
      </section>

      <el-pagination
        v-if="total > pageSize"
        class="pager no-print"
        aria-label="资金记录分页"
        background
        :pager-count="5"
        small
        layout="prev, pager, next"
        :total="total"
        :page-size="pageSize"
        :current-page="pageNo"
        @current-change="goPage"
      />

      <section class="panel">
        <h3>应退返还</h3>
        <el-table :data="returns" size="small" empty-text="没有应退返还单">
          <el-table-column label="返还单号" min-width="160"><template #default="{ row }">{{ s(row, 'returnNo') }}</template></el-table-column>
          <el-table-column label="金额" min-width="100"><template #default="{ row }">{{ formatAmount(s(row, 'totalAmount')) }}</template></el-table-column>
          <el-table-column label="状态" min-width="120"><template #default="{ row }">{{ statusLabel(row.status) }}</template></el-table-column>
          <el-table-column label="操作" min-width="160">
            <template #default="{ row }">
              <el-button size="small" @click="openReturn(row)">详情</el-button>
              <el-button v-if="can('foray:procurement:receivable:return:confirm')" size="small" type="primary" class="ds-btn--signal" @click="confirmReturn(row)">确认归还</el-button>
              <el-button v-if="can('foray:procurement:receivable:return:void')" size="small" @click="voidReturn(row)">作废</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-pagination
v-if="returnTotal > pageSize" v-model:current-page="returnPage" small layout="prev, pager, next"
          :pager-count="5" :page-size="pageSize" :total="returnTotal" @current-change="reload()" />
        <div v-if="returnDetail" class="detail">
          <h4>返还详情：{{ s(returnDetail, 'returnNo') }}（{{ statusLabel(returnDetail.status) }}）</h4>
          <p>登记不减应收；财务确认实际归还后才减少应收，冲销后恢复。金额：{{ formatAmount(s(returnDetail, 'totalAmount')) }}</p>
        </div>
      </section>
    </template>

    <template v-else-if="tab === 'finance'">
      <div class="toolbar no-print">
        <DsSegmentedControl v-model="status" :options="STATUS_FILTERS" aria-label="全队垫付状态" @update:model-value="onStatus" />
        <el-button size="small" @click="exportCsv('all')">导出全队垫付</el-button>
      </div>
      <section class="panel">
        <el-table :data="rows" size="small" empty-text="没有符合条件的全队支付">
          <el-table-column label="支付人" min-width="110"><template #default="{ row }">{{ s(row, 'payerName') }}</template></el-table-column>
          <el-table-column label="采购批次" min-width="140"><template #default="{ row }">{{ s(row, 'purchaseNo') }}</template></el-table-column>
          <el-table-column label="净额" min-width="100"><template #default="{ row }">{{ formatAmount(s(row, 'netAmount')) }}</template></el-table-column>
          <el-table-column label="待归还" min-width="100"><template #default="{ row }">{{ formatAmount(s(row, 'outstandingAmount')) }}</template></el-table-column>
          <el-table-column label="状态" min-width="110"><template #default="{ row }">{{ statusLabel(row.status) }}</template></el-table-column>
          <el-table-column label="操作" min-width="240">
            <template #default="{ row }">
              <el-button v-if="n(row, 'outstandingAmount') > 0 && can('foray:procurement:repayment:create')" size="small" type="primary" class="ds-btn--signal" @click="registerRepayment(row)">登记归还</el-button>
              <el-button v-if="n(row, 'netAmount') > 0 && can('foray:procurement:refund:create')" size="small" @click="refund(row)">退款登记</el-button>
              <el-button v-if="s(row, 'purchaseId') && s(row, 'purchaseStatus') !== 'CANCELLED' && can('foray:procurement:purchase:cancel')" size="small" @click="cancelPurchase(row)">取消采购批次</el-button>
            </template>
          </el-table-column>
        </el-table>
      </section>
      <el-pagination
        v-if="total > pageSize"
        class="pager no-print"
        aria-label="资金记录分页"
        background
        :pager-count="5"
        small
        layout="prev, pager, next"
        :total="total"
        :page-size="pageSize"
        :current-page="pageNo"
        @current-change="goPage"
      />

      <section class="panel">
        <h3>采购人指定</h3>
        <p class="muted">仅申请人本人或持 25753 的财务可指定/撤销；被指定人须启用、同租户且持 25730 权限（否则提示 180）。撤销后旧指定即时失效，历史不推断未来资格。</p>
        <div class="toolbar no-print">
          <el-input v-model.number="designationAppId" placeholder="采购申请 ID" aria-label="采购申请 ID" style="width: 140px" />
          <el-button size="small" @click="loadDesignation">查询指定</el-button>
          <el-input v-model.number="designationUserId" placeholder="被指定人用户 ID" aria-label="被指定人用户 ID" style="width: 150px" />
          <el-input v-model="designationReason" placeholder="变更原因（可选）" aria-label="变更原因（可选）" style="width: 180px" />
          <el-button v-if="can('foray:procurement:purchaser:designate') || designationLoaded" size="small" type="primary" class="ds-btn--signal" @click="designate">指定采购人</el-button>
        </div>
        <p v-if="designationError" class="err no-print" role="alert">
          <span>指定信息没取到：{{ designationError }}</span>
          <el-button size="small" @click="loadDesignation">重试</el-button>
        </p>
        <p v-if="designationLoaded" class="muted">当前有效指定：{{ designationCurrent ? `${s(designationCurrent, 'purchaserName')}（用户 ${s(designationCurrent, 'purchaserUserId')}）` : '无' }}</p>
        <el-table v-if="designationRows.length" :data="designationRows" size="small" empty-text="暂无指定历史">
          <el-table-column label="被指定人" min-width="120"><template #default="{ row }">{{ s(row, 'purchaserName') }}（{{ s(row, 'purchaserUserId') }}）</template></el-table-column>
          <el-table-column label="状态" min-width="90"><template #default="{ row }">{{ s(row, 'status') }}</template></el-table-column>
          <el-table-column label="原因" min-width="140"><template #default="{ row }">{{ s(row, 'reason') || '—' }}</template></el-table-column>
          <el-table-column label="操作" min-width="90">
            <template #default="{ row }">
              <el-button v-if="s(row, 'status') === 'ACTIVE'" size="small" @click="revokeDesignation(row)">撤销</el-button>
            </template>
          </el-table-column>
        </el-table>
      </section>

      <section class="panel">
        <h3>待处理对账</h3>
        <el-table :data="reconciles" size="small" empty-text="没有待处理对账">
          <el-table-column label="类型" min-width="140"><template #default="{ row }">{{ s(row, 'type') }}</template></el-table-column>
          <el-table-column label="金额" min-width="100"><template #default="{ row }">{{ formatAmount(s(row, 'amount')) }}</template></el-table-column>
          <el-table-column label="原因" min-width="180"><template #default="{ row }">{{ s(row, 'reason') }}</template></el-table-column>
          <el-table-column label="操作" min-width="180">
            <template #default="{ row }">
              <el-button v-if="can('foray:procurement:reconcile:resolve')" size="small" type="primary" class="ds-btn--signal" @click="resolveRec(row, 'CONFIRM')">确认</el-button>
              <el-button v-if="can('foray:procurement:reconcile:resolve')" size="small" @click="resolveRec(row, 'CANCEL')">取消</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-pagination
v-if="reconcileTotal > pageSize" v-model:current-page="reconcilePage" small layout="prev, pager, next"
          :pager-count="5" :page-size="pageSize" :total="reconcileTotal" @current-change="reload()" />
      </section>
    </template>

    <template v-else>
      <div class="toolbar filters no-print">
        <label class="date-label" for="stats-from">统计开始日期</label>
        <label class="date-label" for="stats-to">统计结束日期</label>
        <el-date-picker :id="['stats-from', 'stats-to']" :model-value="statDates" type="daterange" value-format="YYYY-MM-DD" start-placeholder="统计开始日期" end-placeholder="统计结束日期" @update:model-value="applyRange" />
        <el-select v-model="filters.granularity" aria-label="趋势粒度" @change="onStatus">
          <el-option label="按月" value="month" /><el-option label="按季" value="quarter" /><el-option label="按年" value="year" />
        </el-select>
        <el-select v-model="filters.dimension" aria-label="分类维度" @change="onStatus">
          <el-option v-for="(label, key) in dimensions" :key="key" :label="`按${label}分类`" :value="key" />
        </el-select>
        <el-input v-model.trim="filters.memberId" inputmode="numeric" placeholder="成员 ID" aria-label="成员 ID" clearable @change="onStatus" />
        <el-input v-model.trim="filters.deptId" inputmode="numeric" placeholder="组别 ID" aria-label="组别 ID" clearable @change="onStatus" />
        <el-input v-model.trim="filters.season" placeholder="赛季" aria-label="赛季" clearable @change="onStatus" />
        <el-input v-model.trim="filters.category" placeholder="物料一级类别" aria-label="物料一级类别" clearable @change="onStatus" />
        <el-select v-model="filters.fundSource" placeholder="资金来源" aria-label="资金来源" clearable @change="onStatus">
          <el-option label="个人垫付" value="PERSONAL" /><el-option label="公款" value="PUBLIC" />
        </el-select>
        <el-select v-model="filters.settleStatus" placeholder="结算状态" aria-label="结算状态" clearable @change="onStatus">
          <el-option v-for="opt in STATUS_FILTERS.slice(1)" :key="String(opt.value)" :label="String(opt.label)" :value="String(opt.value)" />
        </el-select>
        <el-select v-model="filters.agingBucket" placeholder="期末未结账龄" aria-label="期末未结账龄" clearable @change="onStatus">
          <el-option v-for="age in ['0-7', '8-30', '31-60', '60+']" :key="age" :label="age === '60+' ? '超过 60 天' : `${age} 天`" :value="age" />
        </el-select>
        <el-button size="small" @click="resetFilters">清空筛选</el-button>
        <el-button size="small" @click="exportCsv('stats')">导出统计</el-button>
      </div>
      <ul v-if="stats" class="cards">
        <li><span class="label">采购支付</span><b>{{ formatAmount(s(stats, 'purchasePaidTotal')) }}</b></li>
        <li><span class="label">退款</span><b>{{ formatAmount(s(stats, 'refundTotal')) }}</b></li>
        <li><span class="label">净支出</span><b>{{ formatAmount(s(stats, 'netSpendTotal')) }}</b></li>
        <li><span class="label">待归还</span><b>{{ formatAmount(s(stats, 'teamOutstandingTotal')) }}</b></li>
        <li><span class="label">应收</span><b>{{ formatAmount(s(stats, 'teamReceivableTotal')) }}</b></li>
        <li><span class="label">未结笔数</span><b>{{ s(stats, 'unsettledAdvanceCount') || '0' }}</b></li>
        <li><span class="label">未结人数</span><b>{{ s(stats, 'unsettledMemberCount') || '0' }}</b></li>
      </ul>
      <section class="panel">
        <h3>趋势</h3>
        <el-table :data="trend" size="small" empty-text="无趋势数据">
          <el-table-column label="期间" min-width="110"><template #default="{ row }">{{ s(row, 'period') }}</template></el-table-column>
          <el-table-column label="支付" min-width="100"><template #default="{ row }">{{ formatAmount(s(row, 'purchasePaid')) }}</template></el-table-column>
          <el-table-column label="退款" min-width="100"><template #default="{ row }">{{ formatAmount(s(row, 'refund')) }}</template></el-table-column>
          <el-table-column label="待归还" min-width="100"><template #default="{ row }">{{ formatAmount(s(row, 'outstandingEnd')) }}</template></el-table-column>
        </el-table>
      </section>
      <section class="panel">
        <h3>分类构成</h3>
        <el-table :data="breakdown" size="small" empty-text="无分类数据">
          <el-table-column label="分类" min-width="140"><template #default="{ row }">{{ s(row, 'label') || s(row, 'key') }}</template></el-table-column>
          <el-table-column label="金额" min-width="100"><template #default="{ row }">{{ formatAmount(s(row, 'amount')) }}</template></el-table-column>
          <el-table-column label="占比" min-width="90"><template #default="{ row }">{{ s(row, 'sharePercent') }}%</template></el-table-column>
          <el-table-column label="笔数" min-width="80"><template #default="{ row }">{{ s(row, 'count') }}</template></el-table-column>
          <el-table-column v-if="filters.dimension === 'member'" label="未结金额" min-width="100"><template #default="{ row }">{{ formatAmount(s(row, 'outstandingAmount')) }}</template></el-table-column>
          <el-table-column v-if="filters.dimension === 'member'" label="未结笔数" prop="unsettledCount" min-width="100" />
        </el-table>
      </section>
      <section class="panel">
        <h3>账龄</h3>
        <el-table :data="aging" size="small" empty-text="无账龄数据">
          <el-table-column label="区间" min-width="140"><template #default="{ row }">{{ s(row, 'label') || s(row, 'bucket') }}</template></el-table-column>
          <el-table-column label="金额" min-width="100"><template #default="{ row }">{{ formatAmount(s(row, 'amount')) }}</template></el-table-column>
          <el-table-column label="笔数" min-width="80"><template #default="{ row }">{{ s(row, 'count') }}</template></el-table-column>
        </el-table>
      </section>
    </template>

    <section v-if="repaymentDetailError" class="err no-print" role="alert">
      <span>归还详情没取到：{{ repaymentDetailError }}</span>
      <el-button size="small" @click="reload()">重试</el-button>
    </section>

    <el-dialog v-model="repaymentDetailOpen" title="归还详情" width="460px">
      <template v-if="repaymentDetail">
        <p class="muted">归还单号 {{ s(repaymentDetail, 'repaymentNo') }}，状态 {{ statusLabel(repaymentDetail.status) }}</p>
        <p>金额：{{ formatAmount(s(repaymentDetail, 'totalAmount')) }}；待确认：{{ formatAmount(s(repaymentDetail, 'pendingAmount')) }}</p>
        <p v-if="s(repaymentDetail, 'status') === 'OBJECTED'" class="muted">已提出异议，等待核对。</p>
        <div class="toolbar">
          <el-button v-if="s(repaymentDetail, 'status') === 'OBJECTED'" size="small" @click="withdrawHeader(repaymentDetail)">撤回异议</el-button>
          <el-button v-if="s(repaymentDetail, 'status') === 'PENDING_CONFIRM' || s(repaymentDetail, 'status') === 'PARTIAL_CONFIRM'" size="small" type="primary" class="ds-btn--signal" @click="confirmHeader(repaymentDetail)">确认到账</el-button>
        </div>
      </template>
    </el-dialog>

    <el-dialog v-model="returnDialogOpen" title="登记应退返还" width="420px">
      <p class="muted">登记后为待财务确认，不减应收；确认实际归还后才减少。</p>
      <label class="field">金额 <el-input v-model="returnAmount" placeholder="不超过可返还金额" aria-label="应退返还金额" /></label>
      <label class="field">凭证文件 <input ref="upload" type="file" accept=".pdf,.jpg,.jpeg,.png" aria-label="应退返还凭证文件" @change="onReturnFile" /></label>
      <label class="field">备注 <el-input v-model="returnRemark" aria-label="应退返还备注" /></label>
      <template #footer>
        <el-button @click="returnDialogOpen = false">取消</el-button>
        <el-button type="primary" class="ds-btn--signal" @click="submitReturnCreate">提交</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss">
.finance { display: flex; flex-direction: column; gap: var(--space-3, 12px); min-width: 0; }
.finance__print-head { margin-bottom: 8px; }
.finance__print-head h2 { margin: 0 0 4px; font-size: 16px; }
.finance__print-head p { margin: 0; font-size: 11px; color: #333; }
.finance__bar { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.toolbar { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.date-label { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
.filters { margin-bottom: 12px; }
.filters :deep(.el-input), .filters :deep(.el-select) { width: 154px; max-width: 100%; }
.filters :deep(.el-range-editor) { flex: 0 1 300px; min-width: 0; max-width: 100%; }
.cards { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin: 0; padding: 0; list-style: none; }
.cards li { display: flex; flex-direction: column; gap: 2px; padding: 12px; border: 1px solid var(--el-border-color-lighter, #ebeef5); border-radius: 8px; }
.cards b { font-size: 20px; font-variant-numeric: tabular-nums; }
.label { font-size: 12px; color: var(--color-fg-secondary); }
.hint { font-size: 12px; color: var(--color-fg-secondary); }
.muted { color: var(--color-fg-secondary); font-size: 12px; }
.err { display: flex; align-items: center; gap: 8px; color: var(--el-color-danger); }
.panel { min-width: 0; overflow-x: auto; }
.panel h3 { margin: 8px 0; font-size: 14px; }
.pager { display: flex; justify-content: center; width: 100%; min-width: 0; padding: 8px 0; }
.pager :deep(.el-pager) { flex-wrap: wrap; justify-content: center; min-width: 0; }
.pager :deep(button), .pager :deep(.el-pager li) { min-width: 44px; min-height: 44px; }
.finance :deep(.el-button) { min-height: 44px; padding-top: 10px; padding-bottom: 10px; }
.finance :deep(.el-button.is-link) { min-height: 44px; }
.field :deep(.el-input__inner), .field :deep(.el-input__wrapper) { min-height: 44px; }
.detail { padding: 8px 0; }
.field { display: flex; flex-direction: column; gap: 4px; margin-bottom: 10px; font-size: 13px; }
@media (max-width: 767px) { .cards { grid-template-columns: 1fr; } }
@media print {
  .finance { gap: 10px; }
  .panel { overflow: visible; }
  .cards { grid-template-columns: repeat(4, minmax(0, 1fr)); }
  .cards li { border-color: #ccc; break-inside: avoid; }
  .detail { break-inside: avoid; }
}
</style>

<style lang="scss">
/* MessageBox 挂在 body，不能依赖 .finance 后代选择器；限定到登记归还弹窗。 */
.finance-repayment-prompt {
  max-width: calc(100vw - 32px);

  .el-button { min-width: 44px; min-height: 44px; }
  .el-button--primary {
    --el-button-text-color: #fff;
    --el-button-bg-color: #0055b3;
    --el-button-border-color: #0055b3;
    --el-button-hover-text-color: #fff;
    --el-button-hover-bg-color: #00458f;
    --el-button-hover-border-color: #00458f;
    --el-button-active-text-color: #fff;
    --el-button-active-bg-color: #003b7a;
    --el-button-active-border-color: #003b7a;
  }
}

/* 资金页嵌在采购页内：只隐藏采购页直属的统计卡与页脚，不能隐藏 .procurement 祖先本身，
   否则整个资金台账在打印媒体下为空白。此规则需全局生效（父级不在本组件作用域内）。 */
@media print {
  .procurement:has(.finance.print-area) > .summary,
  .procurement:has(.finance.print-area) > .procurement__foot {
    display: none !important;
  }
}
</style>
