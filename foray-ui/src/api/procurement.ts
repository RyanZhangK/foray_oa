/**
 * 采购（foray-procurement）数据访问层
 *
 * 路径与字段逐条对齐后端：
 *   - ProcurementApplicationController（/foray/procurement/application）
 *   - ProcurementApplicationRespVO / ProcurementItemRespVO / ProcurementInvoiceRespVO
 *   - ProcurementBusinessStatusEnum（后端枚举原文，前端必须一一对应）：
 *     0 草稿 DRAFT / 1 已提交 SUBMITTED / 2 审批中 APPROVING / 3 已审批 APPROVED /
 *     4 已驳回 REJECTED / 5 已取消 CANCELLED / 6 已采购 PURCHASED / 7 已关闭 CLOSED
 *     （BPM 流程状态只经由后端 ProcurementProcessStatusListener 回写业务状态，前端绝不直写）
 *   - ProcurementInvoiceTypeEnum：1 增值税专用发票 / 2 增值税普通发票 / 3 电子发票 / 9 其他
 *   - 单据号规则见 ./procurement-rules.ts（季节-分类缩写-流水）
 *
 * 金额一律按「元」传数字；服务端用 BigDecimal 汇总 totalAmount / 明细 amount，
 * 所以 page/get 返回的是快照，create/update 只传明细行（数量和单价），合计由服务端算。
 */
import { del, get, post, put } from './request'
import type { PageResult } from './schedule'

export type ProcurementStatus = 0 | 1 | 2 | 3 | 4 | 5 | 6 | 7
export type ProcurementInvoiceType = 1 | 2 | 3 | 9

/**
 * 状态文案：逐个对齐后端 ProcurementBusinessStatusEnum 的 desc
 * （0 草稿 / 1 已提交 / 2 审批中 / 3 已审批 / 4 已驳回 / 5 已取消 / 6 已采购 / 7 已关闭）。
 * 颜色在 components/ds/status.ts 的 procurementToneOf，两处文案必须同词。
 */
export const PROCUREMENT_STATUS_LABEL: Record<ProcurementStatus, string> = {
  0: '草稿',
  1: '已提交',
  2: '审批中',
  3: '已审批',
  4: '已驳回',
  5: '已取消',
  6: '已采购',
  7: '已关闭',
}

/**
 * 后端允许改单据的两个状态：草稿（0）和已驳回（4）。
 * 其余状态下 update 会被服务端拒掉，前端据此隐藏「编辑」入口。
 */
export function isEditableStatus(status?: number): boolean {
  return status === 0 || status === 4
}

/** 在途 = 已提交或审批中（ProcurementBusinessStatusEnum.isInProcess） */
export function isInProcessStatus(status?: number): boolean {
  return status === 1 || status === 2
}

export interface ProcurementItemVO {
  id?: number
  applicationId?: number
  materialName: string
  spec?: string
  unit?: string
  quantity: number
  unitPrice: number
  /** 明细金额（元，后端按 数量 × 单价 计算） */
  amount?: number
  remark?: string
  sort?: number
}

export interface ProcurementInvoiceVO {
  id: number
  applicationId?: number
  invoiceType: ProcurementInvoiceType
  invoiceNo?: string
  /** yyyy-MM-dd */
  invoiceDate?: string
  /** 元 */
  amount?: number
  fileName?: string
  fileSize?: number
  contentType?: string
  remark?: string
  createTime?: string
}

export interface ProcurementApplicationVO {
  id: number
  /** 单据号（服务端生成、唯一；展示用 SF Mono） */
  applicationNo: string
  /** 季节：如「2027赛季」 */
  season?: string
  /** 一级分类：电机 / 标准件 / 加工件 / 电子元器件 / 线材接插件 / 工具耗材 / 其他 */
  category1?: string
  remark?: string
  /** 合计（元，BigDecimal）；后端可能序列化成数字或字符串，展示前统一过 Number() */
  totalAmount: number | string
  /**
   * 创建时间。当前后端 @JsonFormat 输出 "yyyy-MM-dd HH:mm:ss" 字符串，
   * 但序列化配置修复期间也可能是毫秒数字 —— 读/比较前一律过 @/utils/epoch。
   */
  createTime?: string | number
  businessStatus: ProcurementStatus
  startUserId?: number
  deptId?: number
  deptLeaderUserId?: number
  processInstanceId?: string
  /** 驳回原因 / 关闭原因（终结原因） */
  reason?: string
  items?: ProcurementItemVO[]
  /**
   * 发票：后端 application 的 get/page 都不返回这一字段，只有演示模式才带上。
   * 真实接口的发票列表走 `GET /foray/procurement/invoice/page`（见本文件下方 invoice 接口）。
   */
  invoices?: ProcurementInvoiceVO[]
}

/**
 * 新建/编辑用的明细行（ProcurementItemSaveVO）。
 * 数量/单价按「元」传数字；金额（amount）与单据合计（totalAmount）由服务端算，不在此列。
 */
export interface ProcurementItemSaveVO {
  id?: number
  materialName: string
  spec?: string
  unit?: string
  quantity: number
  unitPrice: number
  remark?: string
  sort?: number
}

/**
 * ProcurementApplicationSaveVO（与后端同名 VO 逐字段对齐）。
 * 注意：这里**没有** applicationNo / businessStatus / totalAmount / processInstanceId ——
 * 后端 VO 里也没有，它们全部由服务端维护；前端传了也会被忽略（且是在伪造事实）。
 */
export interface ProcurementApplicationSaveVO {
  id?: number
  season?: string
  category1?: string
  remark?: string
  items: ProcurementItemSaveVO[]
}

export interface ProcurementPageParams {
  pageNo: number
  pageSize: number
  /**
   * 旧客户端兼容的单值参数：`businessStatus=1`。
   * 与 businessStatuses 同时出现且集合不一致时后端返回 400（见契约 §6.2）。
   */
  businessStatus?: ProcurementStatus | ProcurementStatus[]
  /**
   * 多状态参数：`businessStatuses=1&businessStatuses=2`（重复 key，**不带 `[]`**）。
   * 后端 `List<Integer>` 绑定并按 IN 过滤，单次请求即拿到 `{ list, total }`，前端不再分状态拼页。
   */
  businessStatuses?: ProcurementStatus[]
  /** 单据号模糊（yudao 约定） */
  applicationNo?: string
  season?: string
  category1?: string
  startUserId?: number
  /** [开始, 结束]，格式 yyyy-MM-dd HH:mm:ss */
  createTime?: [string, string]
}

export interface ProcurementStatisticsVO {
  /** 全量单据数（与 /page 同样的权限 + 数据范围） */
  totalCount: number
  /** 固定返回 0..7 全部状态，缺省状态也要给 0 */
  statusCounts: { status: ProcurementStatus; count: number }[]
  /** 在途 = 已提交(1) + 审批中(2) */
  inFlightCount: number
  /** 已审批及以后 = 已审批(3) + 已采购(6) + 已关闭(7) */
  approvedCount: number
  /** 3/6/7 的 total_amount 服务端 BigDecimal 合计，字符串两位小数（如 "0.00"） */
  approvedAmount: number | string
}

/**
 * 分页参数序列化：axios 默认把数组写成 `businessStatuses[]=1`，Spring 的
 * `@RequestParam("businessStatuses") List<Integer>` 收不到；`indexes: null`
 * 输出重复 key（`businessStatuses=1&businessStatuses=2`），与契约一致。
 * 对单值参数无影响，createTime 数组也按重复 key 发送（后端同样按数组绑定）。
 */
const REPEATED_KEY_SERIALIZER = { indexes: null }

export function getProcurementPageApi(params: ProcurementPageParams) {
  return get<PageResult<ProcurementApplicationVO>>(
    '/foray/procurement/application/page',
    { ...params },
    { paramsSerializer: REPEATED_KEY_SERIALIZER },
  )
}

/**
 * 顶部统计（一次聚合请求）：全状态条数、在途数、已审批及以后条数与服务端金额合计。
 * 首页概览与采购页共用这一个函数，口径一致。任何字段缺失都抛错（由页面显示「—」），不回落 0。
 */
export async function getProcurementStatisticsApi(params?: { startUserId?: number }): Promise<ProcurementStatisticsVO> {
  const stats = await get<ProcurementStatisticsVO>('/foray/procurement/application/statistics', {
    ...(params ?? {}),
  })
  if (
    !stats ||
    typeof stats.totalCount !== 'number' ||
    typeof stats.inFlightCount !== 'number' ||
    typeof stats.approvedCount !== 'number' ||
    stats.approvedAmount === undefined ||
    stats.approvedAmount === null ||
    !Array.isArray(stats.statusCounts)
  ) {
    throw new Error('采购统计结果不完整')
  }
  return stats
}

export function getProcurementApi(id: number) {
  return get<ProcurementApplicationVO>('/foray/procurement/application/get', { id })
}

/** 新建（服务端生成单据号，返回新建单据的 id） */
export function createProcurementApi(data: ProcurementApplicationSaveVO) {
  return post<number>('/foray/procurement/application/create', data)
}

/** 改单据：只有草稿/已驳回能改 */
export function updateProcurementApi(data: ProcurementApplicationSaveVO) {
  return put<boolean>('/foray/procurement/application/update', data)
}

export function deleteProcurementApi(id: number) {
  return del<boolean>('/foray/procurement/application/delete', { id })
}

/**
 * 提交审批的请求体（ProcurementApplicationSubmitReqVO）：{ id, reason? }
 * 审批人由服务端按「申请人所在部门负责人」推导，前端不传。
 */
export interface ProcurementSubmitReqVO {
  id: number
  /** 审批说明（可选） */
  reason?: string
}

/**
 * 进阶状态流转请求体（ProcurementApplicationUpdateStatusReqVO）：{ id, reason?, itemIds? }
 * cancel / purchase / close 共用；itemIds 只在需要裁剪明细时用，前端目前的动作都不传。
 */
export interface ProcurementUpdateStatusReqVO {
  id: number
  reason?: string
  itemIds?: number[]
}

/**
 * 草稿 → 已提交（服务端起 BPM 流程）。
 * 返回 **流程实例 ID 字符串**（后端 CommonResult<String>），不是 boolean。
 * 提交后业务状态由 BPM 回调推进（通常已是 1 已提交 / 2 审批中），前端要重新拉数据确认。
 */
export function submitProcurementApi(data: ProcurementSubmitReqVO) {
  return post<string>('/foray/procurement/application/submit', data)
}

/** 撤回：已提交 / 审批中 → 已取消（BPM 流程同步取消）；reason 会写进流程取消原因 */
export function cancelProcurementApi(data: ProcurementUpdateStatusReqVO) {
  return post<boolean>('/foray/procurement/application/cancel', data)
}

/** 登记采购：已审批 → 已采购 */
export function purchaseProcurementApi(data: ProcurementUpdateStatusReqVO) {
  return post<boolean>('/foray/procurement/application/purchase', data)
}

/** 关闭：已审批或已采购 → 已关闭 */
export function closeProcurementApi(data: ProcurementUpdateStatusReqVO) {
  return post<boolean>('/foray/procurement/application/close', data)
}

export function getProcurementInvoicePageApi(params: {
  pageNo: number
  pageSize: number
  applicationId?: number
}) {
  return get<PageResult<ProcurementInvoiceVO>>('/foray/procurement/invoice/page', { ...params })
}
