<script setup lang="ts">
/**
 * 采购单据详情抽屉
 *
 * 顺序按"读完就能决定下一步"排：
 *   抬头（单号 / 状态 / 一句话现况 / 金额）
 *   → 下一步动作（只列当前状态允许的那几个，按钮名 = 结果名）
 *   → 明细（数量 × 单价 = 金额，合计与抬头一致）
 *   → 发票（已上传的 + 未上传的空态）
 *   → 审批轨迹（每步谁、什么时候、什么意见）
 *
 * 浮层视觉沿用主题层对 el-drawer 的定义（毛玻璃 + 一线描边），这里只管内容。
 */
import { computed, onBeforeUnmount } from 'vue'
import { DsStatusTag, procurementToneOf } from '@/components/ds'
import type { ProcurementInvoiceType, ProcurementInvoiceVO } from '@/api/procurement'
import { formatAmount, formatDateTime, toDate } from '@/utils/format'
import { categoryAbbr } from '@/api/procurement-rules'
import { actionsOf, itemsTotal, leaderTextOf, statusSentence, totalOf, type ProcurementAction } from './helpers'
import type { ApprovalStep } from './approval'
import type { ProcurementApplicationVO } from '@/api/procurement'

const props = withDefaults(
  defineProps<{
    open: boolean
    record: ProcurementApplicationVO | null
    /** 真实审批轨迹（由父组件从 BPM 拉取）；空 = 未进入审批或加载中 */
    trail?: ApprovalStep[]
    trailLoading?: boolean
    trailError?: string
    nickname?: (id?: number) => string
    /** 动作进行中（按钮禁用，防重复提交） */
    busy?: boolean
    /** 是否有实际采购登记权限；没有权限时不显示采购入口 */
    purchaseAllowed?: boolean
  }>(),
  { trail: () => [], trailLoading: false, trailError: '', nickname: () => () => '—', busy: false, purchaseAllowed: true },
)

const emit = defineEmits<{
  'update:open': [value: boolean]
  action: [key: ProcurementAction['key']]
}>()

const INVOICE_TYPE_LABEL: Record<ProcurementInvoiceType, string> = {
  1: '增值税专用发票',
  2: '增值税普通发票',
  3: '电子发票',
  9: '其他',
}

/** 发票日期：后端是 LocalDate（yyyy-MM-dd），也兼容带时间的串，避免同一天显示出 — */
function invoiceDateText(value: string): string {
  const text = String(value).trim()
  if (!text) return ''
  const date = toDate(text)
  if (Number.isNaN(date.getTime())) return text
  // 后端 invoiceDate 是 LocalDate（yyyy-MM-dd）；万一带了时间，也只显示到日
  return text.length > 10
    ? text.slice(5, 10).replace('-', '月') + '日'
    : `${date.getMonth() + 1}月${date.getDate()}日`
}

const visible = computed({
  get: () => props.open,
  set: (value: boolean) => emit('update:open', value),
})

const tone = computed(() => procurementToneOf(props.record?.businessStatus))
const statusText = computed(() => (props.record ? statusSentence(props.record) : ''))
const actions = computed(() => {
  if (!props.record) return []
  return actionsOf(props.record).filter((action) => action.key !== 'purchase' || props.purchaseAllowed)
})
const items = computed(() => props.record?.items ?? [])
const invoices = computed<ProcurementInvoiceVO[]>(() => props.record?.invoices ?? [])
const detailTotal = computed(() => (props.record ? totalOf(props.record) : 0))
const itemsSum = computed(() => itemsTotal(items.value))
const totalMismatch = computed(
  () => items.value.length > 0 && Math.abs(itemsSum.value - detailTotal.value) > 0.005,
)

/** 抬头字段：id → 昵称、季节 → 前缀 + 分类缩写 */
const headerRows = computed(() => {
  const record = props.record
  if (!record) return []
  return [
    { label: '单据号', value: record.applicationNo, mono: true },
    { label: '季节', value: record.season || '—', mono: false },
    {
      label: '分类',
      value: record.category1 ? `${record.category1}（${categoryAbbr(record.category1)}）` : '—',
      mono: false,
    },
    { label: '发起人', value: props.nickname(record.startUserId), mono: false },
    // 审批人由后端按「申请人所在部门负责人」派生（deptLeaderUserId），这里显示真实昵称
    { label: '审批人', value: leaderTextOf(record, props.nickname), mono: false },
    { label: '发起时间', value: formatDateTime(record.createTime) || '—', mono: true },
    { label: '流程实例', value: record.processInstanceId || '还没起流程', mono: true },
  ]
})

function stepTone(result: ApprovalStep['result']) {
  switch (result) {
    case 'approved':
      return 'ok' as const
    case 'rejected':
      return 'fault' as const
    case 'pending':
      return 'progress' as const
    case 'cancelled':
      return 'neutral' as const
    default:
      return 'neutral' as const
  }
}

const STEP_LABEL: Record<ApprovalStep['result'], string> = {
  started: '已提交',
  pending: '待处理',
  approved: '已同意',
  rejected: '已驳回',
  closed: '已完成',
  cancelled: '已撤回',
}

/** 轨迹空态：有流程实例但还没任务 ≠ 没进流程，两句话要分开 */
const trailEmptyText = computed(() => {
  if (props.trailError) return ''
  return props.record?.processInstanceId ? '流程已发起，还没有产生审批任务。' : '未进入审批：这张单还没有提交。'
})

function onAction(action: ProcurementAction) {
  emit('action', action.key)
}

/**
 * 打印采购申请单：抽屉挂在 body 的 .el-overlay 下，print.css 默认隐藏所有浮层；
 * 这里仅在本次打印期间给 html 加标记，让打印稿只留下当前单据。
 */
function printDetail() {
  if (!props.record) return
  document.documentElement.classList.add('print-detail')
  const cleanup = () => {
    document.documentElement.classList.remove('print-detail')
    window.removeEventListener('afterprint', cleanup)
  }
  window.addEventListener('afterprint', cleanup)
  try {
    window.print()
  } finally {
    cleanup()
  }
}

onBeforeUnmount(() => {
  document.documentElement.classList.remove('print-detail')
})
</script>

<template>
  <el-drawer
    v-model="visible"
    size="560px"
    :with-header="false"
    :append-to-body="true"
    class="pdetail"
    direction="rtl"
  >
    <div v-if="record" class="pdetail__body print-area">
      <div class="print-only pdetail__print-head">
        <h1>采购申请单</h1>
        <p>打印时间：{{ formatDateTime(new Date()) }}；金额单位：元</p>
      </div>
      <header class="pdetail__head">
        <div class="pdetail__row">
          <DsStatusTag :tone="tone.tone" :label="tone.label" size="sm" />
          <span class="pdetail__season">{{ record.season || '未填季节' }}</span>
          <el-button class="pdetail__print-btn no-print" size="small" @click="printDetail">打印申请单</el-button>
        </div>
        <h2 class="pdetail__title">{{ record.applicationNo }}</h2>
        <p class="pdetail__sentence">{{ statusText }}</p>
        <p class="pdetail__amount-line">
          <span class="pdetail__amount-label">合计</span>
          <span class="pdetail__amount">{{ formatAmount(detailTotal) }}</span>
        </p>
      </header>

      <section v-if="actions.length" class="pdetail__section" aria-label="下一步">
        <h3 class="pdetail__label">下一步</h3>
        <div class="pdetail__actions">
          <el-button
            v-for="(action, index) in actions"
            :key="action.key"
            size="small"
            :class="{ 'ds-btn--signal': index === 0 && !action.danger }"
            :type="action.danger ? 'danger' : index === 0 ? 'primary' : undefined"
            :disabled="busy"
            :data-testid="action.key === 'purchase' ? 'purchase-register-action' : undefined"
            @click="onAction(action)"
          >
            {{ action.label }}
          </el-button>
        </div>
      </section>

      <section class="pdetail__section">
        <h3 class="pdetail__label">抬头</h3>
        <dl class="pdetail__grid">
          <template v-for="row in headerRows" :key="row.label">
            <dt class="pdetail__key">{{ row.label }}</dt>
            <dd class="pdetail__val" :class="{ 'is-mono': row.mono }">{{ row.value }}</dd>
          </template>
        </dl>
      </section>

      <section class="pdetail__section">
        <h3 class="pdetail__label">明细</h3>
        <table v-if="items.length" class="lines">
          <thead>
            <tr>
              <th scope="col" class="lines__name">品名</th>
              <th scope="col" class="lines__qty">数量</th>
              <th scope="col" class="lines__price">单价</th>
              <th scope="col" class="lines__amount">金额</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(line, index) in items" :key="line.id ?? index">
              <td class="lines__name">
                <span class="lines__material">{{ line.materialName }}</span>
                <span v-if="line.spec" class="lines__spec">{{ line.spec }}</span>
              </td>
              <td class="lines__qty">
                <span class="lines__num">{{ line.quantity }}</span>
                <span v-if="line.unit" class="lines__unit">{{ line.unit }}</span>
              </td>
              <td class="lines__price">
                <span class="lines__num">{{ formatAmount(line.unitPrice) }}</span>
              </td>
              <td class="lines__amount">
                <span class="lines__num lines__num--strong">{{ formatAmount(line.amount) }}</span>
              </td>
            </tr>
          </tbody>
          <tfoot>
            <tr>
              <td colspan="3" class="lines__sum-label">合计</td>
              <td class="lines__amount">
                <span class="lines__num lines__num--strong">{{ formatAmount(detailTotal) }}</span>
              </td>
            </tr>
          </tfoot>
        </table>
        <p v-else class="pdetail__muted">这张单据还没有明细行。</p>
        <p v-if="totalMismatch" class="pdetail__warn">
          明细相加是
          {{ formatAmount(itemsSum) }}，和单据合计对不上。以服务端汇总的合计为准，请联系管理员核对。
        </p>
        <p v-if="record.remark" class="pdetail__remark">{{ record.remark }}</p>
      </section>

      <section class="pdetail__section">
        <h3 class="pdetail__label">发票</h3>
        <ul v-if="invoices.length" class="invoices">
          <li v-for="invoice in invoices" :key="invoice.id" class="invoices__row">
            <div class="invoices__main">
              <span class="invoices__no">{{ invoice.invoiceNo || '号码未填' }}</span>
              <span class="invoices__meta">
                {{ INVOICE_TYPE_LABEL[invoice.invoiceType] }}
                <template v-if="invoice.invoiceDate">，{{ invoiceDateText(invoice.invoiceDate) }}</template>
                <template v-if="invoice.fileName">，{{ invoice.fileName }}</template>
              </span>
            </div>
            <span class="invoices__amount">{{ formatAmount(invoice.amount) }}</span>
          </li>
        </ul>
        <p v-else class="pdetail__muted">
          {{
            record.businessStatus === 6
              ? '还没有上传发票。买回来后在这里补上。'
              : '登记采购之后才需要上传发票。'
          }}
        </p>
      </section>

      <section class="pdetail__section">
        <h3 class="pdetail__label">审批轨迹</h3>
        <p v-if="trailLoading" class="pdetail__muted">正在读取审批流程…</p>
        <template v-else>
          <ol v-if="trail.length" class="trail">
            <li v-for="(step, index) in trail" :key="`${step.name}-${index}`" class="trail__row">
              <span class="trail__index" aria-hidden="true">{{ index + 1 }}</span>
              <span class="trail__main">
                <span class="trail__name">{{ step.name }}，{{ step.who }}</span>
                <span v-if="step.opinion" class="trail__opinion">意见：{{ step.opinion }}</span>
              </span>
              <span class="trail__side">
                <DsStatusTag
                  :tone="stepTone(step.result)"
                  :label="STEP_LABEL[step.result]"
                  size="sm"
                  :with-dot="false"
                />
                <span class="trail__at">{{ step.at || '未到' }}</span>
              </span>
            </li>
          </ol>
          <p v-else class="pdetail__muted">{{ trailEmptyText }}</p>
          <p v-if="trailError" class="pdetail__warn">审批流程读取失败：{{ trailError }}</p>
          <p class="pdetail__note">
            轨迹读自工作流引擎（流程实例 + 审批任务），时间精确到秒；无流程实例的单据没有审批记录。
          </p>
        </template>
      </section>

      <footer class="pdetail__footer">
        <el-button size="small" @click="visible = false">关闭</el-button>
      </footer>
    </div>
  </el-drawer>
</template>

<style scoped lang="scss">
.pdetail__print-head {
  margin-bottom: var(--space-3);
}

.pdetail__print-head h1 {
  margin: 0 0 4px;
  font-size: 18px;
}

.pdetail__print-head p {
  margin: 0;
  font-size: 11px;
  color: #333;
}

.pdetail__print-btn {
  margin-left: auto;
}

.pdetail__body {
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
  padding: var(--space-6);
  min-width: 0;
}

.pdetail__head {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  padding-bottom: var(--space-4);
  border-bottom: 1px solid var(--color-line);
}

.pdetail__row {
  display: flex;
  align-items: center;
  gap: var(--space-2);
}

.pdetail__season {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.pdetail__title {
  margin: 0;
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.pdetail__sentence {
  margin: 0;
  font-size: var(--font-size-13);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.pdetail__amount-line {
  display: flex;
  align-items: baseline;
  gap: var(--space-2);
  margin: 0;
}

.pdetail__amount-label {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.pdetail__amount {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.pdetail__section {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}

.pdetail__label {
  margin: 0;
  font-size: var(--font-size-11);
  font-weight: var(--font-weight-regular);
  letter-spacing: 0.02em;
  color: var(--color-fg-secondary);
}

.pdetail__actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.pdetail__grid {
  display: grid;
  grid-template-columns: 76px minmax(0, 1fr);
  gap: var(--space-2) var(--space-3);
  margin: 0;
}

.pdetail__key {
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

.pdetail__val {
  margin: 0;
  font-size: var(--font-size-13);
  color: var(--color-fg);
  overflow-wrap: anywhere;
}

.pdetail__val.is-mono {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

.pdetail__muted {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.pdetail__warn {
  margin: 0;
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-on-surface-attention);
}

.pdetail__remark {
  margin: var(--space-1) 0 0;
  padding: var(--space-3);
  border-radius: var(--radius-sm);
  background: var(--color-surface-sunken);
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.pdetail__note {
  margin: 0;
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

/* 明细表：无竖线，行间一线；数字列右对齐等宽 */
.lines {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--font-size-12);

  th {
    height: 28px;
    padding: 0 var(--space-2);
    text-align: left;
    font-weight: var(--font-weight-regular);
    font-size: var(--font-size-11);
    color: var(--color-fg-secondary);
    border-bottom: 1px solid var(--color-line-strong);
  }

  td {
    height: 44px;
    padding: 0 var(--space-2);
    vertical-align: middle;
    border-bottom: 1px solid var(--color-line);
  }

  tbody tr:last-child td {
    border-bottom: 1px solid var(--color-line-strong);
  }

  tfoot td {
    height: 36px;
    border-bottom: 0;
  }
}

.lines__qty,
.lines__price,
.lines__amount {
  text-align: right;
  white-space: nowrap;
}

.lines__name {
  text-align: left;
}

.lines__material {
  display: block;
  color: var(--color-fg);
}

.lines__spec {
  display: block;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.lines__unit {
  margin-left: 2px;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.lines__num {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  color: var(--color-fg-secondary);
}

.lines__num--strong {
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.lines__sum-label {
  text-align: right;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

/* 发票 */
.invoices {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  margin: 0;
  padding: 0;
  list-style: none;
}

.invoices__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  min-height: 44px;
  padding: 0 var(--space-3);
  border-radius: var(--radius-sm);
  background: var(--color-surface-sunken);
}

.invoices__main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.invoices__no {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  font-size: var(--font-size-12);
  color: var(--color-fg);
}

.invoices__meta {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.invoices__amount {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  font-size: var(--font-size-13);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
  white-space: nowrap;
}

/* 审批轨迹 */
.trail {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  margin: 0;
  padding: 0;
  list-style: none;
}

.trail__row {
  display: grid;
  grid-template-columns: 20px minmax(0, 1fr) auto;
  gap: var(--space-3);
  align-items: start;
  padding: var(--space-2) 0;
  border-bottom: 1px solid var(--color-line);

  &:last-child {
    border-bottom: 0;
  }
}

.trail__index {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  border-radius: var(--radius-pill);
  background: var(--color-surface-raised);
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.trail__main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.trail__name {
  font-size: var(--font-size-12);
  color: var(--color-fg);
}

.trail__opinion {
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.trail__side {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: var(--space-1);
}

.trail__at {
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
  white-space: nowrap;
}

.pdetail__footer {
  display: flex;
  justify-content: flex-end;
  padding-top: var(--space-3);
  border-top: 1px solid var(--color-line);
}

@media print {
  /* 只打印当前申请单抽屉，而不是整页列表/看板 */
  :global(html.print-detail .shell),
  :global(html.print-detail .shell__atmos),
  :global(html.print-detail .topbar) {
    display: none !important;
  }

  :global(html.print-detail .el-overlay) {
    display: block !important;
    position: static !important;
    inset: auto !important;
    overflow: visible !important;
    background: #ffffff !important;
  }

  :global(html.print-detail .el-drawer.pdetail) {
    position: static !important;
    width: auto !important;
    max-width: none !important;
    height: auto !important;
    box-shadow: none !important;
    background: #ffffff !important;
  }

  :global(html.print-detail .el-drawer.pdetail .el-drawer__body) {
    height: auto !important;
    max-height: none !important;
    padding: 0 !important;
    overflow: visible !important;
  }

  .pdetail__body {
    gap: 10px;
    padding: 0;
    overflow: visible;
  }

  .pdetail__head {
    padding-bottom: 8px;
  }

  .pdetail__section {
    break-inside: avoid;
  }

  .pdetail__sentence,
  .pdetail__key,
  .pdetail__muted {
    color: #333 !important;
  }
}
</style>
