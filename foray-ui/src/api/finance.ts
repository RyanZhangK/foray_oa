/**
 * 采购资金（OA25–29）数据访问层
 *
 * 所有资金写统一走 financePost/financeUpload：
 *   - 每个逻辑写生成一次 Idempotency-Key（UUID，1–64 字符 [A-Za-z0-9_.:-]）；
 *   - 同 payload 重试/重复点击沿用同一个键与同一个 in-flight Promise，不并发重复提交；
 *   - payload/路径变化即换新键；成功后新写换新键。
 */
import { get, post } from './request'
import { notifyDataChanged } from '@/utils/refreshBus'
import type { PageResult } from './schedule'

export type FinanceRow = Record<string, unknown>

export function newIdempotencyKey(): string {
  const c = globalThis.crypto as Crypto | undefined
  if (c && typeof c.randomUUID === 'function') return c.randomUUID()
  return 'fin-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 12)
}

interface InFlight {
  path: string
  payload: string
  key: string
  promise: Promise<unknown>
}
let inflight: InFlight | null = null

function signalChanged() {
  // 统一走 refreshBus 的事件契约 {domain, at, nonce}，同页 / 跨标签 / BroadcastChannel 一起广播。
  notifyDataChanged('finance', { reason: 'mutation', source: 'finance-api' })
}

function runIdem<T>(path: string, data: unknown, upload = false): Promise<T> {
  const payload = upload ? uploadSignature(data as FormData) : JSON.stringify(data ?? {})
  if (inflight && inflight.path === path && inflight.payload === payload) {
    return inflight.promise as Promise<T>
  }
  const key = newIdempotencyKey()
  // 实例默认 Content-Type=application/json；表单上传必须显式切 multipart，
  // 否则 axios 会把 FormData 序列化成 JSON（文件字段直接变成 {}）。
  const headers: Record<string, string> = { 'Idempotency-Key': key }
  if (upload) headers['Content-Type'] = 'multipart/form-data'
  const promise = post<T>(path, data, { headers }).then((res) => {
    signalChanged()
    return res
  })
  inflight = { path, payload, key, promise: promise as Promise<unknown> }
  // 清理 in-flight 记录时不能只接 finally：finally 派生出的新 Promise 在失败时无人消费，
  // 会把一次已由调用方处理的业务失败再变成页面级 unhandledrejection。
  const clear = () => {
    if (inflight && inflight.key === key) inflight = null
  }
  void promise.then(clear, clear)
  return promise
}

function uploadSignature(data: FormData): string {
  const parts: string[] = []
  data.forEach((v, k) => {
    if (v instanceof File) parts.push(`${k}=${v.name}:${v.size}:${v.type}`)
    else parts.push(`${k}=${String(v)}`)
  })
  return parts.sort().join('&')
}

/** 资金写（带幂等键、同 payload in-flight 复用） */
export function financePost<T = FinanceRow>(path: string, data?: unknown): Promise<T> {
  return runIdem<T>(path, data ?? {})
}

/** 上传（multipart，同样带 Idempotency-Key） */
export function financeUpload<T = FinanceRow>(path: string, form: FormData): Promise<T> {
  return runIdem<T>(path, form, true)
}

export function downloadBlob(path: string, params?: Record<string, unknown>) {
  return get<Blob>(path, params, { responseType: 'blob' })
}

// ==================== 实际采购 / 支付 ====================

export type PurchasePayMethod = 'PERSONAL' | 'PUBLIC' | 'MIXED'
export type PurchasePaymentSource = 'PERSONAL' | 'PUBLIC'

export interface PurchaseRegisterPayment {
  sourceType: PurchasePaymentSource
  /** 个人垫付必填；公费支付由服务端校验不得携带 */
  payerUserId?: number
  amount: number
}

/**
 * 实际采购登记请求体（FundPurchaseService.doRegister）。
 * 一次登记可含多笔/多付款人支付；actualAmount 必须等于 payments 金额合计。
 */
export interface PurchaseRegisterPayload {
  applicationId: number
  actualAmount: number
  purchaseDate: string
  payMethod: PurchasePayMethod
  payments: PurchaseRegisterPayment[]
  remark?: string
  /** 关联发票（只能引用该申请下的发票） */
  invoiceIds?: number[]
  /** 采购凭证（先上传 attachment/upload，bizType=PURCHASE，再随登记挂接） */
  voucherFileIds?: number[]
}

export function registerPurchaseApi(data: PurchaseRegisterPayload) {
  return financePost<FinanceRow>('/foray/procurement/purchase/register', data)
}
export function getPurchaseApi(id: number) {
  return get<FinanceRow>('/foray/procurement/purchase/get', { id })
}
export function getPurchasePageApi(params: Record<string, unknown>) {
  return get<PageResult<FinanceRow>>('/foray/procurement/purchase/page', params)
}
export function cancelPurchaseApi(data: FinanceRow) {
  return financePost('/foray/procurement/purchase/cancel', data)
}
export function designatePurchaserApi(data: FinanceRow) {
  return financePost('/foray/procurement/purchaser/designation', data)
}
export function revokePurchaserDesignationApi(data: FinanceRow) {
  return financePost('/foray/procurement/purchaser/designation/revoke', data)
}
export function getPurchaserDesignationListApi(applicationId: number) {
  return get<FinanceRow>('/foray/procurement/purchaser/designation/list', { applicationId })
}

// ==================== 归还 ====================

export function createRepaymentApi(data: FinanceRow) {
  return financePost('/foray/procurement/repayment/create', data)
}
export function getRepaymentApi(id: number) {
  return get<FinanceRow>('/foray/procurement/repayment/get', { id })
}
export function getRepaymentPageApi(params: Record<string, unknown>) {
  return get<PageResult<FinanceRow>>('/foray/procurement/repayment/page', params)
}
/** 付款人确认到账请求体（FundRepaymentService.confirm 读取 repaymentId） */
export interface RepaymentConfirmPayload {
  repaymentId: number
}

/** 付款人提出异议请求体（reason 必填；evidenceFileIds 为可选凭证） */
export interface RepaymentObjectPayload {
  repaymentId: number
  reason: string
  evidenceFileIds?: number[]
}

/** 付款人撤回异议请求体 */
export interface RepaymentWithdrawPayload {
  repaymentId: number
  reason?: string
}

export function confirmRepaymentApi(data: RepaymentConfirmPayload) {
  return financePost('/foray/procurement/repayment/confirm', data)
}
export function objectRepaymentApi(data: RepaymentObjectPayload) {
  return financePost('/foray/procurement/repayment/object', data)
}
export function withdrawRepaymentApi(data: RepaymentWithdrawPayload) {
  return financePost('/foray/procurement/repayment/objection/withdraw', data)
}
export function voidRepaymentApi(data: FinanceRow) {
  return financePost('/foray/procurement/repayment/void', data)
}

// ==================== 退款 / 对账 / 台账 ====================

export function createRefundApi(data: FinanceRow) {
  return financePost('/foray/procurement/refund/create', data)
}
export function getRefundApi(id: number) {
  return get<FinanceRow>('/foray/procurement/refund/get', { id })
}
export function getRefundPageApi(params: Record<string, unknown>) {
  return get<PageResult<FinanceRow>>('/foray/procurement/refund/page', params)
}
export function getReconcilePageApi(params: Record<string, unknown>) {
  return get<PageResult<FinanceRow>>('/foray/procurement/reconciliation/page', params)
}
export function resolveReconcileApi(data: FinanceRow) {
  return financePost('/foray/procurement/reconcile/resolve', data)
}
export function checkReconcileApi(applicationId: number) {
  return get<FinanceRow>('/foray/procurement/reconcile/check', { applicationId })
}
export function getLedgerPageApi(params: Record<string, unknown>) {
  return get<PageResult<FinanceRow>>('/foray/procurement/ledger/page', params)
}
export function reverseLedgerApi(data: FinanceRow) {
  return financePost('/foray/procurement/ledger/reverse', data)
}

// ==================== 应退返还 ====================

export function createReceivableReturnApi(data: FinanceRow) {
  return financePost('/foray/procurement/receivable/return/create', data)
}
export function getReceivableReturnApi(id: number) {
  return get<FinanceRow>('/foray/procurement/receivable/return/get', { id })
}
export function confirmReceivableReturnApi(data: FinanceRow) {
  return financePost('/foray/procurement/receivable/return/confirm', data)
}
export function voidReceivableReturnApi(data: FinanceRow) {
  return financePost('/foray/procurement/receivable/return/void', data)
}
export function getReceivableReturnMyPageApi(params: Record<string, unknown>) {
  return get<PageResult<FinanceRow>>('/foray/procurement/receivable/return/my-page', params)
}
export function getReceivableReturnPageApi(params: Record<string, unknown>) {
  return get<PageResult<FinanceRow>>('/foray/procurement/receivable/return/page', params)
}

// ==================== 垫付 / 统计 ====================

export interface MyAdvanceSummary {
  pendingReturnAmount: string
  unsettledCount: number
  pendingConfirmCount: number
  pendingConfirmAmount: string
  pendingConfirmReturnId: number | null
  totalPaid: string
  refundTotal: string
  netAdvance: string
  confirmedReturnedAmount: string
  disputedAmount: string
}
export function getMyAdvanceSummaryApi() {
  return get<MyAdvanceSummary>('/foray/procurement/advance/my-summary')
}
export function getMyAdvancePageApi(params: Record<string, unknown>) {
  return get<PageResult<FinanceRow>>('/foray/procurement/advance/my-page', params)
}
export function getMyAdvanceExportApi(params: Record<string, unknown>) {
  return downloadBlob('/foray/procurement/advance/my-export', params)
}
export function getAdvanceApi(paymentId: number) {
  return get<FinanceRow>('/foray/procurement/advance/get', { paymentId })
}
export function getAdvancePageApi(params: Record<string, unknown>) {
  return get<PageResult<FinanceRow>>('/foray/procurement/advance/page', params)
}
export function getAdvanceExportApi(params: Record<string, unknown>) {
  return downloadBlob('/foray/procurement/advance/export', params)
}
export function getStatsSummaryApi(params: Record<string, unknown>) {
  return get<FinanceRow>('/foray/procurement/stats/summary', params)
}
export function getStatsTrendApi(params: Record<string, unknown>) {
  return get<FinanceRow[]>('/foray/procurement/stats/trend', params)
}
export function getStatsBreakdownApi(params: Record<string, unknown>) {
  return get<FinanceRow[]>('/foray/procurement/stats/breakdown', params)
}
export function getStatsAgingApi(params: Record<string, unknown>) {
  return get<FinanceRow[]>('/foray/procurement/stats/aging', params)
}
export function getStatsExportApi(params: Record<string, unknown>) {
  return downloadBlob('/foray/procurement/stats/export', params)
}

// ==================== 附件 ====================

export function uploadFinanceAttachmentApi(applicationId: number | undefined, bizType: string, file: File) {
  const form = new FormData()
  if (applicationId != null) form.append('applicationId', String(applicationId))
  form.append('bizType', bizType)
  form.append('file', file)
  return financeUpload('/foray/procurement/attachment/upload', form)
}
export function downloadFinanceAttachmentApi(id: number) {
  return downloadBlob('/foray/procurement/attachment/download', { id })
}

/** 兼容别名（A3 §5.3 约定名称为 getPurchaserDesignationListApi / revokePurchaserDesignationApi） */
export const getDesignationListApi = getPurchaserDesignationListApi
export const revokePurchaserApi = revokePurchaserDesignationApi
