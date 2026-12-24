<script setup lang="ts">
/**
 * 实际采购登记弹窗（FundPurchaseService.register）。
 *
 * - 顶部入口未带单据时先选一张已审批/已采购的申请；详情入口直接带当前单。
 * - 支持同单多次采购、一次多付款人/多笔支付（个人垫付/公费支付/混付）。
 * - 实际金额与支付金额合计由本表单校验一致；成功/失败都以服务端为准，失败保留弹窗和原因。
 * - 发票取自当前申请已有的发票；凭证先上传 PURCHASE 附件，再随登记写入 voucherFileIds。
 */
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { getProcurementInvoicePageApi, type ProcurementApplicationVO, type ProcurementInvoiceVO } from '@/api/procurement'
import {
  registerPurchaseApi,
  uploadFinanceAttachmentApi,
  type FinanceRow,
  type PurchasePayMethod,
  type PurchasePaymentSource,
  type PurchaseRegisterPayload,
  type PurchaseRegisterPayment,
} from '@/api/finance'
import { formatAmount } from '@/utils/format'
import { toUserMessage } from '@/utils/error'
import { todayShanghai } from '@/utils/refreshBus'

interface PayerOption {
  id: number
  nickname: string
}

interface PaymentRow {
  sourceType: PurchasePaymentSource
  payerUserId: number | null
  amount: string
}

const props = withDefaults(
  defineProps<{
    open: boolean
    /** 详情入口带入的当前单；顶部入口为 null，需要用户先选申请 */
    application: ProcurementApplicationVO | null
    candidates: ProcurementApplicationVO[]
    candidatesLoading?: boolean
    candidatesError?: string
    payers: PayerOption[]
    currentUserId?: number | null
  }>(),
  { candidatesLoading: false, candidatesError: '', currentUserId: null },
)

const emit = defineEmits<{
  'update:open': [value: boolean]
  submitted: [payload: PurchaseRegisterPayload, result: FinanceRow]
  'retry-candidates': []
}>()

const visible = computed({
  get: () => props.open,
  set: (value: boolean) => emit('update:open', value),
})

const selectedId = ref<number | null>(null)
const submitting = ref(false)
const actualAmount = ref('')
const actualAmountTouched = ref(false)
const purchaseDate = ref(todayShanghai())
const payMethod = ref<PurchasePayMethod>('PERSONAL')
const payments = ref<PaymentRow[]>([{ sourceType: 'PERSONAL', payerUserId: null, amount: '' }])
const remark = ref('')
const invoiceIds = ref<number[]>([])
const invoiceList = ref<ProcurementInvoiceVO[]>([])
const invoiceLoading = ref(false)
const invoiceError = ref('')
let invoiceToken = 0
const voucherFiles = ref<Array<{ id: number; name: string }>>([])
const uploading = ref(false)
const uploadError = ref('')
const submitError = ref('')
const remainingOverride = ref<string | null>(null)
let uploadToken = 0

const sourceOptions: Array<{ value: PurchasePaymentSource; label: string }> = [
  { value: 'PERSONAL', label: '个人垫付' },
  { value: 'PUBLIC', label: '公费支付' },
]
const payMethodOptions: Array<{ value: PurchasePayMethod; label: string }> = [
  { value: 'PERSONAL', label: '个人垫付' },
  { value: 'PUBLIC', label: '公费支付' },
  { value: 'MIXED', label: '混付' },
]

const showApplicationSelect = computed(() => !props.application)

const currentApplication = computed<ProcurementApplicationVO | null>(() => {
  if (props.application) return props.application
  if (selectedId.value === null) return null
  return props.candidates.find((item) => item.id === selectedId.value) ?? null
})

const errorText = computed(() => submitError.value || uploadError.value)

const approvedText = computed(() =>
  currentApplication.value ? formatAmount(currentApplication.value.totalAmount) : '—',
)

const remainingText = computed(() => {
  if (remainingOverride.value !== null) return formatAmount(remainingOverride.value)
  const app = currentApplication.value as (ProcurementApplicationVO & { remainingApprovableAmount?: unknown }) | null
  const value = app?.remainingApprovableAmount
  return value === null || value === undefined ? '未知（以服务端登记额度校验为准）' : formatAmount(String(value))
})

const invoices = computed(() => invoiceList.value)

function centsOf(raw: string): number | null {
  const text = String(raw ?? '').trim()
  if (!/^\d+(\.\d{1,2})?$/.test(text)) return null
  const value = Number(text)
  if (!Number.isFinite(value) || value <= 0) return null
  return Math.round(value * 100)
}

function money(cents: number): string {
  return (cents / 100).toFixed(2)
}

const paymentSumCents = computed(() =>
  payments.value.reduce((total, row) => total + (centsOf(row.amount) ?? 0), 0),
)
const hasAnyPaymentAmount = computed(() => payments.value.some((row) => centsOf(row.amount) !== null))

function selectedApplication(): ProcurementApplicationVO | null {
  return currentApplication.value
}

function resetForm() {
  const app = selectedApplication()
  const total = Number(app?.totalAmount)
  const initial = Number.isFinite(total) && total > 0 ? total.toFixed(2) : ''
  actualAmount.value = initial
  actualAmountTouched.value = false
  purchaseDate.value = todayShanghai()
  payMethod.value = 'PERSONAL'
  payments.value = [
    {
      sourceType: 'PERSONAL',
      payerUserId: props.currentUserId ?? null,
      amount: initial,
    },
  ]
  remark.value = ''
  invoiceIds.value = []
  voucherFiles.value = []
  uploading.value = false
  uploadError.value = ''
  submitError.value = ''
  remainingOverride.value = null
  uploadToken += 1
  void loadInvoices(app)
}

async function loadInvoices(app: ProcurementApplicationVO | null) {
  const token = ++invoiceToken
  invoiceError.value = ''
  invoiceList.value = app?.invoices ?? []
  invoiceLoading.value = false
  if (!app || invoiceList.value.length) return
  invoiceLoading.value = true
  try {
    const page = await getProcurementInvoicePageApi({ pageNo: 1, pageSize: 100, applicationId: app.id })
    if (token !== invoiceToken) return
    invoiceList.value = page.list ?? []
  } catch (error) {
    if (token !== invoiceToken) return
    invoiceError.value = toUserMessage(error)
  } finally {
    if (token === invoiceToken) invoiceLoading.value = false
  }
}

function resetAll() {
  selectedId.value = props.application?.id ?? null
  resetForm()
}

watch(
  () => props.open,
  (open) => {
    if (open) resetAll()
  },
  { immediate: true },
)

watch(
  () => props.application?.id,
  () => {
    if (!props.open) return
    selectedId.value = props.application?.id ?? null
    resetForm()
  },
)

watch(selectedId, () => {
  if (!props.open) return
  resetForm()
})

watch(paymentSumCents, (sum) => {
  if (actualAmountTouched.value || !hasAnyPaymentAmount.value) return
  actualAmount.value = money(sum)
})

watch(
  payments,
  (rows) => {
    for (const row of rows) {
      if (row.sourceType === 'PUBLIC' && row.payerUserId !== null) row.payerUserId = null
    }
  },
  { deep: true },
)

watch(payMethod, (method) => {
  if (payments.value.length !== 1) return
  const row = payments.value[0]
  if (method === 'PUBLIC') {
    row.sourceType = 'PUBLIC'
    row.payerUserId = null
  } else if (method === 'PERSONAL' && row.sourceType === 'PUBLIC') {
    row.sourceType = 'PERSONAL'
    row.payerUserId = props.currentUserId ?? null
  }
})

function addPayment() {
  payments.value.push({
    sourceType: payMethod.value === 'PUBLIC' ? 'PUBLIC' : 'PERSONAL',
    payerUserId: payMethod.value === 'PUBLIC' ? null : (props.currentUserId ?? null),
    amount: '',
  })
}

function removePayment(index: number) {
  if (payments.value.length <= 1) return
  payments.value.splice(index, 1)
}

function onSourceChange(row: PaymentRow) {
  if (row.sourceType === 'PUBLIC') {
    row.payerUserId = null
  } else if (row.payerUserId === null) {
    row.payerUserId = props.currentUserId ?? null
  }
}

function onVoucherFiles(event: Event) {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  input.value = ''
  if (!files.length) return
  const app = currentApplication.value
  if (!app) {
    uploadError.value = '请先选择采购申请，再上传凭证。'
    return
  }
  const token = ++uploadToken
  uploadError.value = ''
  uploading.value = true
  void (async () => {
    try {
      for (const file of files) {
        const result = await uploadFinanceAttachmentApi(app.id, 'PURCHASE', file)
        if (token !== uploadToken) return
        const fileId = Number((result as { fileId?: unknown }).fileId)
        if (!Number.isFinite(fileId) || fileId <= 0) throw new Error('凭证上传结果缺少文件编号')
        voucherFiles.value.push({ id: fileId, name: file.name })
      }
    } catch (error) {
      if (token === uploadToken) uploadError.value = `凭证上传失败：${toUserMessage(error)}`
    } finally {
      if (token === uploadToken) uploading.value = false
    }
  })()
}

function removeVoucher(id: number) {
  voucherFiles.value = voucherFiles.value.filter((file) => file.id !== id)
}

function validatePayments(app: ProcurementApplicationVO): { payments: PurchaseRegisterPayment[]; sumCents: number } | null {
  if (payments.value.length === 0) {
    submitError.value = '至少需要一条支付记录。'
    return null
  }
  const rows: PurchaseRegisterPayment[] = []
  let hasPersonal = false
  let hasPublic = false
  for (let index = 0; index < payments.value.length; index += 1) {
    const row = payments.value[index]
    const cents = centsOf(row.amount)
    if (cents === null) {
      submitError.value = `第 ${index + 1} 笔支付金额不合法（必须大于 0，最多两位小数）。`
      return null
    }
    if (row.sourceType === 'PUBLIC') {
      hasPublic = true
      rows.push({ sourceType: 'PUBLIC', amount: cents / 100 })
      continue
    }
    if (row.payerUserId === null || !Number.isFinite(row.payerUserId)) {
      submitError.value = `第 ${index + 1} 笔个人垫付必须选择付款人。`
      return null
    }
    hasPersonal = true
    rows.push({ sourceType: 'PERSONAL', payerUserId: row.payerUserId, amount: cents / 100 })
  }
  if (payMethod.value === 'PERSONAL' && hasPublic) {
    submitError.value = '支付方式与支付组成不一致：个人垫付不能包含公费支付。'
    return null
  }
  if (payMethod.value === 'PUBLIC' && hasPersonal) {
    submitError.value = '支付方式与支付组成不一致：公费支付不能包含个人垫付。'
    return null
  }
  if (payMethod.value === 'MIXED' && !(hasPersonal && hasPublic)) {
    submitError.value = '支付方式与支付组成不一致：混付需同时包含个人垫付和公费支付。'
    return null
  }
  const sumCents = rows.reduce((total, row) => total + Math.round(row.amount * 100), 0)
  const actualCents = centsOf(actualAmount.value)
  if (actualCents === null) {
    submitError.value = '实际采购金额不合法（必须大于 0，最多两位小数）。'
    return null
  }
  if (actualCents !== sumCents) {
    submitError.value = `实际金额与支付金额合计不一致（支付合计 ${money(sumCents)}）。`
    return null
  }
  if (!purchaseDate.value) {
    submitError.value = '请选择采购日期。'
    return null
  }
  if (purchaseDate.value > todayShanghai()) {
    submitError.value = '采购日期不能晚于今天。'
    return null
  }
  if (app.businessStatus !== 3 && app.businessStatus !== 6) {
    submitError.value = '只有已审批或已采购的申请可以登记采购。'
    return null
  }
  return { payments: rows, sumCents }
}

async function submit() {
  if (submitting.value || uploading.value) return
  submitError.value = ''
  const app = currentApplication.value
  if (!app) {
    submitError.value = '请先选择要登记的已审批/已采购申请。'
    return
  }
  const checked = validatePayments(app)
  if (!checked) return
  const payload: PurchaseRegisterPayload = {
    applicationId: app.id,
    actualAmount: checked.sumCents / 100,
    purchaseDate: purchaseDate.value,
    payMethod: payMethod.value,
    payments: checked.payments,
  }
  if (remark.value.trim()) payload.remark = remark.value.trim()
  if (invoiceIds.value.length) payload.invoiceIds = [...invoiceIds.value]
  if (voucherFiles.value.length) payload.voucherFileIds = voucherFiles.value.map((file) => file.id)

  submitting.value = true
  try {
    const result = await registerPurchaseApi(payload)
    const resultApplication = (result as { application?: { remainingApprovableAmount?: unknown } }).application
    const remaining = resultApplication?.remainingApprovableAmount
    if (remaining !== null && remaining !== undefined) remainingOverride.value = String(remaining)
    ElMessage({ type: 'success', message: '已登记采购，支付记录已写入资金台账。', duration: 3500 })
    emit('submitted', payload, result)
  } catch (error) {
    submitError.value = toUserMessage(error)
    ElMessage({ type: 'error', message: `登记采购失败：${submitError.value}`, duration: 4000 })
  } finally {
    submitting.value = false
  }
}

function close() {
  visible.value = false
}
</script>

<template>
  <el-dialog
    v-model="visible"
    title="登记采购"
    width="min(720px, 94vw)"
    :close-on-click-modal="false"
    :close-on-press-escape="!submitting"
    :append-to-body="true"
    class="purchase-register-dialog"
    data-testid="purchase-register-dialog"
  >
    <div class="purchase">
      <div v-if="showApplicationSelect" class="purchase__field">
        <label class="purchase__label" for="purchase-application-select">采购申请</label>
        <select
          id="purchase-application-select"
          v-model="selectedId"
          class="purchase__select"
          data-testid="purchase-application-select"
          :disabled="candidatesLoading"
          aria-label="选择已审批或已采购的采购申请"
        >
          <option :value="null" disabled>
            {{ candidatesLoading ? '正在加载可登记的申请…' : '请选择已审批或已采购的申请' }}
          </option>
          <option
            v-for="candidate in candidates"
            :key="candidate.id"
            :value="candidate.id"
            :data-testid="`purchase-application-option-${candidate.id}`"
          >
            {{ candidate.applicationNo }} · {{ candidate.businessStatus === 3 ? '已审批' : '已采购' }} ·
            {{ formatAmount(candidate.totalAmount) }}
          </option>
        </select>
        <p v-if="candidatesError" class="purchase__error" role="alert" data-testid="purchase-candidates-error">
          采购申请没取到：{{ candidatesError }}
          <el-button size="small" @click="emit('retry-candidates')">重试</el-button>
        </p>
        <p v-else-if="!candidatesLoading && !candidates.length" class="purchase__hint">
          当前没有可登记的已审批/已采购申请。
        </p>
      </div>

      <div v-if="currentApplication" class="purchase__target" aria-live="polite">
        <span>申请单：<b>{{ currentApplication.applicationNo }}</b></span>
        <span>状态：{{ currentApplication.businessStatus === 3 ? '已审批' : '已采购' }}</span>
        <span>已审批金额：{{ approvedText }}</span>
        <span>剩余可登记金额：{{ remainingText }}</span>
      </div>

      <template v-if="currentApplication">
        <div class="purchase__grid">
          <div class="purchase__field">
            <label class="purchase__label" for="purchase-actual-amount">实际采购金额</label>
            <input
              id="purchase-actual-amount"
              v-model="actualAmount"
              class="purchase__input"
              type="text"
              inputmode="decimal"
              data-testid="purchase-actual-amount"
              aria-label="实际采购金额"
              @input="actualAmountTouched = true"
            />
          </div>
          <div class="purchase__field">
            <label class="purchase__label" for="purchase-date">采购日期</label>
            <input
              id="purchase-date"
              v-model="purchaseDate"
              class="purchase__input"
              type="date"
              :max="todayShanghai()"
              data-testid="purchase-date"
              aria-label="采购日期"
            />
          </div>
        </div>

        <fieldset class="purchase__field purchase__fieldset">
          <legend class="purchase__label">付款方式</legend>
          <div class="purchase__radios">
            <label v-for="option in payMethodOptions" :key="option.value" class="purchase__radio">
              <input
                v-model="payMethod"
                type="radio"
                name="purchase-pay-method"
                :value="option.value"
                :data-testid="`purchase-pay-method-${option.value}`"
              />
              <span>{{ option.label }}</span>
            </label>
          </div>
        </fieldset>

        <fieldset class="purchase__field purchase__fieldset">
          <legend class="purchase__label">支付记录（合计 {{ formatAmount(paymentSumCents / 100) }}）</legend>
          <div
            v-for="(row, index) in payments"
            :key="index"
            class="purchase__payment"
            :data-testid="`purchase-payment-row-${index}`"
          >
            <span class="purchase__index">{{ index + 1 }}</span>
            <select
              v-model="row.sourceType"
              class="purchase__select"
              :data-testid="`purchase-payment-source-${index}`"
              :aria-label="`第 ${index + 1} 笔支付来源`"
              @change="onSourceChange(row)"
            >
              <option v-for="source in sourceOptions" :key="source.value" :value="source.value">
                {{ source.label }}
              </option>
            </select>
            <select
              v-model="row.payerUserId"
              class="purchase__select"
              :data-testid="`purchase-payment-payer-${index}`"
              :disabled="row.sourceType === 'PUBLIC'"
              :aria-label="`第 ${index + 1} 笔付款人`"
            >
              <option :value="null" disabled>
                {{ row.sourceType === 'PUBLIC' ? '公费支付无需付款人' : '选择付款人' }}
              </option>
              <option v-for="payer in payers" :key="payer.id" :value="payer.id">
                {{ payer.nickname }}（{{ payer.id }}）
              </option>
            </select>
            <input
              v-model="row.amount"
              class="purchase__input purchase__amount"
              type="text"
              inputmode="decimal"
              placeholder="金额"
              :data-testid="`purchase-payment-amount-${index}`"
              :aria-label="`第 ${index + 1} 笔支付金额`"
            />
            <el-button
              size="small"
              :data-testid="`purchase-payment-remove-${index}`"
              :disabled="payments.length <= 1"
              @click="removePayment(index)"
            >
              移除
            </el-button>
          </div>
          <el-button size="small" data-testid="purchase-add-payment" @click="addPayment">添加支付</el-button>
        </fieldset>

        <div class="purchase__field">
          <label class="purchase__label" for="purchase-remark">备注</label>
          <textarea
            id="purchase-remark"
            v-model="remark"
            class="purchase__textarea"
            rows="2"
            data-testid="purchase-remark"
            aria-label="采购备注"
          />
        </div>

        <fieldset class="purchase__field purchase__fieldset">
          <legend class="purchase__label">关联发票（可选）</legend>
          <p v-if="invoiceLoading" class="purchase__hint">正在加载该申请的发票…</p>
          <p v-else-if="invoiceError" class="purchase__hint" role="status">
            发票列表没取到：{{ invoiceError }}（不影响登记，可不上传）
          </p>
          <p v-else-if="!invoices.length" class="purchase__hint">该申请暂无发票，可不上传。</p>
          <template v-else>
            <label v-for="invoice in invoices" :key="invoice.id" class="purchase__check">
              <input
                v-model="invoiceIds"
                type="checkbox"
                :value="invoice.id"
                :data-testid="`purchase-invoice-${invoice.id}`"
              />
              <span>
                {{ invoice.invoiceNo || `发票 #${invoice.id}` }} · {{ formatAmount(invoice.amount) }}
              </span>
            </label>
          </template>
        </fieldset>

        <div class="purchase__field">
          <label class="purchase__label" for="purchase-voucher-file">凭证文件（可选）</label>
          <input
            id="purchase-voucher-file"
            type="file"
            data-testid="purchase-voucher-file"
            accept="image/jpeg,image/png,application/pdf"
            multiple
            :disabled="uploading || submitting"
            @change="onVoucherFiles"
          />
          <p class="purchase__hint">上传成功后随本次登记写入 voucherFileIds；不上传不影响登记。</p>
          <ul v-if="voucherFiles.length" class="purchase__vouchers">
            <li v-for="file in voucherFiles" :key="file.id">
              {{ file.name }}（凭证 #{{ file.id }}）
              <el-button size="small" link @click="removeVoucher(file.id)">移除</el-button>
            </li>
          </ul>
        </div>

        <p v-if="errorText" class="purchase__error" role="alert" data-testid="purchase-register-error">
          {{ errorText }}
        </p>
      </template>
    </div>

    <template #footer>
      <el-button data-testid="purchase-cancel" :disabled="submitting" @click="close">取消</el-button>
      <el-button
        type="primary"
        data-testid="purchase-submit"
        :loading="submitting"
        :disabled="submitting || uploading || !currentApplication"
        @click="submit"
      >
        提交
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped lang="scss">
.purchase {
  display: flex;
  flex-direction: column;
  gap: var(--space-3--c, 12px);
  min-width: 0;
}

.purchase__field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}

.purchase__fieldset {
  margin: 0;
  padding: 0;
  border: 0;
}

.purchase__label {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-2, #475569);
  padding: 0;
}

.purchase__grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-3, 12px);
}

.purchase__input,
.purchase__select,
.purchase__textarea {
  width: 100%;
  min-width: 0;
  min-height: 36px;
  box-sizing: border-box;
  border: 1px solid var(--border, #cbd5e1);
  border-radius: 6px;
  padding: 6px 8px;
  background: var(--surface, #fff);
  color: inherit;
  font: inherit;
}

.purchase__textarea {
  resize: vertical;
}

.purchase__select:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.purchase__target {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 16px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--surface-2, #f8fafc);
  font-size: 13px;
  line-height: 1.6;
}

.purchase__radios {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 18px;
}

.purchase__radio,
.purchase__check {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 32px;
  font-size: 13px;
}

.purchase__payment {
  display: grid;
  grid-template-columns: 22px minmax(96px, 1fr) minmax(150px, 1.4fr) minmax(90px, 0.8fr) auto;
  gap: 8px;
  align-items: center;
}

.purchase__index {
  color: var(--text-3, #64748b);
  font-size: 12px;
  text-align: center;
}

.purchase__amount {
  text-align: right;
  font-variant-numeric: tabular-nums;
}

.purchase__hint {
  margin: 0;
  color: var(--text-3, #64748b);
  font-size: 12px;
  line-height: 1.5;
}

.purchase__error {
  margin: 0;
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--danger-bg, #fef2f2);
  color: var(--danger, #b91c1c);
  font-size: 13px;
  line-height: 1.5;
}

.purchase__vouchers {
  margin: 0;
  padding-left: 18px;
  font-size: 12px;
}

@media (max-width: 767px) {
  .purchase__grid {
    grid-template-columns: 1fr;
  }

  .purchase__payment {
    grid-template-columns: 22px 1fr auto;
  }

  .purchase__payment > .purchase__select,
  .purchase__payment > .purchase__amount {
    grid-column: 2 / -1;
  }

  .purchase__input,
  .purchase__select,
  .purchase__textarea {
    min-height: 44px;
  }
}
</style>
