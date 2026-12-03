import { MOCK_MEMBER_NAME, memberName } from './schedule'
/**
 * 采购 mock（采购页 + 首页"采购在途"格共用）
 *
 * 字段逐条对齐 ProcurementApplicationRespVO / ProcurementItemRespVO / ProcurementInvoiceRespVO；
 * 单据号按后端规则 季节-分类缩写-流水（2027-BZJ-0001）造，分类只取后端七类；
 * totalAmount 与明细一致（服务端是汇总值，mock 不能对不上）。
 *
 * 时间：相对今天往前推——"起草时间"越靠近今天，看板「待办」一栏才有真实密度。
 */
import type { ProcurementApplicationVO, ProcurementInvoiceVO, ProcurementItemVO } from '@/api/procurement'
import { formatApplicationNo, lineAmount } from '@/api/procurement-rules'
import { addDays, startOfDay, toISODate, toLocalDateTime } from '@/utils/format'

const today = startOfDay(new Date())

function daysAgo(days: number, hour: number, minute = 0): string {
  const d = addDays(today, -days)
  d.setHours(hour, minute, 0, 0)
  return toLocalDateTime(d)
}

/** 发票日期是 LocalDate：只到日，和 daysAgo 的时点分开算 */
function dayOnly(days: number): string {
  return toISODate(addDays(today, -days))
}

/** 明细行：amount 由数量 × 单价得出，和 totalAmount 对齐 */
function item(
  id: number,
  materialName: string,
  spec: string,
  unit: string,
  quantity: number,
  unitPrice: number,
  sort: number,
  remark?: string,
): ProcurementItemVO {
  return {
    id,
    materialName,
    spec,
    unit,
    quantity,
    unitPrice,
    amount: lineAmount(quantity, unitPrice),
    sort,
    remark,
  }
}

const SEASON = '2027赛季'

interface Draft {
  id: number
  season: string
  category1: string
  seq: number
  businessStatus: ProcurementApplicationVO['businessStatus']
  startUserId: number
  deptLeaderUserId?: number
  processInstanceId?: string
  remark?: string
  reason?: string
  createTime: string
  items: ProcurementItemVO[]
  invoices?: ProcurementInvoiceVO[]
}

const drafts: Draft[] = [
  {
    id: 2001,
    season: SEASON,
    category1: '加工件',
    seq: 7,
    businessStatus: 2,
    startUserId: 1,
    deptLeaderUserId: 6,
    processInstanceId: 'bpm-10231',
    remark: '底盘加固用，本周要下料',
    createTime: daysAgo(3, 15, 20),
    items: [
      item(1, '6061 铝型材', '40×40，2m', '根', 12, 120, 1),
      item(2, '碳纤维板', '2mm，300×400', '张', 6, 380, 2),
      item(3, '加工费', '铣边 + 钻孔', '工时', 8, 100, 3),
    ],
  },
  {
    id: 2002,
    season: SEASON,
    category1: '电子元器件',
    seq: 5,
    businessStatus: 4,
    startUserId: 6,
    deptLeaderUserId: 1,
    processInstanceId: 'bpm-10228',
    reason: '单价与上季度差异过大，请附上三家询价截图后再提交。',
    createTime: daysAgo(3, 10, 5),
    items: [
      item(4, 'FOC 驱动板', 'FOC-42A', '块', 4, 210, 1),
      item(5, '霍尔编码器', 'AS5600', '个', 8, 26, 2),
      item(6, '散热片', '40×40×10', '片', 8, 8, 3),
    ],
  },
  {
    id: 2003,
    season: SEASON,
    category1: '工具耗材',
    seq: 12,
    businessStatus: 6,
    startUserId: 4,
    deptLeaderUserId: 1,
    remark: '报销之后不走这里，发票已归档',
    createTime: daysAgo(6, 9, 40),
    items: [
      item(7, '焊锡丝', '0.8mm，500g', '卷', 2, 89, 1),
      item(8, '热缩管', '多规格', '包', 3, 24, 2),
      item(9, '扎带', '200mm', '包', 5, 12, 3),
    ],
    invoices: [
      {
        id: 301,
        applicationId: 2003,
        invoiceType: 3,
        invoiceNo: '0253-2027-000187',
        invoiceDate: dayOnly(1),
        amount: 342,
        fileName: '电子发票-焊锡丝.pdf',
        fileSize: 48213,
        contentType: 'application/pdf',
        createTime: daysAgo(1, 11, 2),
      },
    ],
  },
  {
    id: 2004,
    season: SEASON,
    category1: '加工件',
    seq: 8,
    businessStatus: 0,
    startUserId: 1,
    remark: '草稿还在改数量和单价',
    createTime: daysAgo(0, 8, 30),
    items: [
      item(10, '铝型材', '20×20，1m', '根', 20, 46, 1),
      item(11, '铝板', '3mm，600×1200', '张', 4, 260, 2),
    ],
  },
  {
    id: 2005,
    season: SEASON,
    category1: '电机',
    seq: 3,
    businessStatus: 3,
    startUserId: 7,
    deptLeaderUserId: 1,
    processInstanceId: 'bpm-10217',
    remark: '已批准，等采购登记',
    createTime: daysAgo(8, 14, 12),
    items: [item(12, '无刷电机', 'DJI 3508', '台', 4, 585, 1)],
  },
  {
    id: 2006,
    season: SEASON,
    category1: '标准件',
    seq: 1,
    businessStatus: 1,
    startUserId: 4,
    deptLeaderUserId: 1,
    processInstanceId: 'bpm-10235',
    remark: '刚提交，等组长',
    createTime: daysAgo(1, 11, 0),
    items: [
      item(13, '内六角螺丝', 'M4×12，100 只装', '盒', 3, 38, 1),
      item(14, '尼龙柱', 'M4×20，50 只装', '包', 2, 45, 2),
    ],
  },
  {
    id: 2007,
    season: SEASON,
    category1: '线材接插件',
    seq: 9,
    businessStatus: 7,
    startUserId: 7,
    deptLeaderUserId: 1,
    reason: '赛季结束归档',
    remark: '赛季结束归档',
    createTime: daysAgo(21, 16, 45),
    items: [
      item(15, 'XT60 插头', '公母对', '对', 10, 9, 1),
      item(16, '硅胶线', '12AWG，1m', '根', 20, 7.5, 2),
    ],
  },
  {
    id: 2008,
    season: SEASON,
    category1: '其他',
    seq: 2,
    businessStatus: 5,
    startUserId: 6,
    remark: '重复提交，已撤回',
    createTime: daysAgo(5, 17, 30),
    items: [item(17, '收纳箱', '600×400×300', '个', 3, 76, 1)],
  },
]

/** 合计口径与后端一致：明细金额相加（运费等杂费单独列一行明细，不进 totalAmount 以外的字段） */
function totalOf(items: ProcurementItemVO[]): number {
  return Math.round(items.reduce((sum, it) => sum + (it.amount ?? 0), 0) * 100) / 100
}

export const mockProcurements: ProcurementApplicationVO[] = drafts.map((draft) => ({
  id: draft.id,
  applicationNo: formatApplicationNo(draft.season, draft.category1, draft.seq),
  season: draft.season,
  category1: draft.category1,
  remark: draft.remark,
  totalAmount: totalOf(draft.items),
  businessStatus: draft.businessStatus,
  startUserId: draft.startUserId,
  deptLeaderUserId: draft.deptLeaderUserId,
  processInstanceId: draft.processInstanceId,
  reason: draft.reason,
  createTime: draft.createTime,
  items: draft.items,
  invoices: draft.invoices,
}))

/**
 * 审批轨迹（占位）：后端目前只落 businessStatus + processInstanceId，
 * BPM 的历史节点要走 flowable 的任务/历史接口拿。页面用这组 mock 展示"轨迹长什么样"。
 * 接口接上后按 businessStatus 是否已进流程决定用真实轨迹还是这组占位。
 */
export interface ApprovalStep {
  /** 节点名 */
  name: string
  /** 处理人 */
  who: string
  /** 结论 */
  result: 'started' | 'pending' | 'approved' | 'rejected' | 'closed' | 'cancelled'
  /** 抵达时间（原文即可） */
  at?: string
  /** 意见（驳回时必填） */
  opinion?: string
}

const APPLICANT = memberName(1)
const LEADER = memberName(4)
const TREASURER = memberName(2)

export const mockApprovalTrails: Record<number, ApprovalStep[]> = {
  2001: [
    { name: '提交申请', who: APPLICANT, result: 'started', at: daysAgo(3, 15, 20) },
    { name: '组长审核', who: LEADER, result: 'approved', at: daysAgo(3, 17, 2), opinion: '同意，下周要用' },
    { name: '队长复核', who: TREASURER, result: 'pending' },
  ],
  2002: [
    { name: '提交申请', who: '周游', result: 'started', at: daysAgo(3, 10, 5) },
    {
      name: '组长审核',
      who: LEADER,
      result: 'rejected',
      at: daysAgo(3, 14, 31),
      opinion: '单价与上季度差异过大，请附上三家询价截图后再提交。',
    },
  ],
  2003: [
    { name: '提交申请', who: '秦川', result: 'started', at: daysAgo(6, 9, 40) },
    { name: '组长审核', who: LEADER, result: 'approved', at: daysAgo(6, 10, 5) },
    { name: '队长复核', who: TREASURER, result: 'approved', at: daysAgo(6, 13, 20) },
    {
      name: '登记采购',
      who: TREASURER,
      result: 'closed',
      at: daysAgo(5, 16, 0),
      opinion: '已买回，发票已上传',
    },
  ],
  2004: [{ name: '提交申请', who: APPLICANT, result: 'pending', opinion: '还是草稿，没起流程' }],
  2005: [
    { name: '提交申请', who: '周游', result: 'started', at: daysAgo(8, 14, 12) },
    { name: '组长审核', who: LEADER, result: 'approved', at: daysAgo(8, 15, 0) },
    {
      name: '队长复核',
      who: TREASURER,
      result: 'approved',
      at: daysAgo(7, 9, 30),
      opinion: '批准，按预算执行',
    },
  ],
  2006: [
    { name: '提交申请', who: '秦川', result: 'started', at: daysAgo(1, 11, 0) },
    { name: '组长审核', who: LEADER, result: 'pending' },
  ],
  2007: [
    { name: '提交申请', who: '周游', result: 'started', at: daysAgo(21, 16, 45) },
    { name: '组长审核', who: LEADER, result: 'approved', at: daysAgo(21, 17, 0) },
    { name: '队长复核', who: TREASURER, result: 'approved', at: daysAgo(20, 10, 0) },
    { name: '登记采购', who: TREASURER, result: 'closed', at: daysAgo(18, 15, 0) },
    { name: '关闭归档', who: TREASURER, result: 'closed', at: daysAgo(2, 9, 0), opinion: '赛季结束归档' },
  ],
  2008: [
    { name: '提交申请', who: '周游', result: 'started', at: daysAgo(5, 17, 30) },
    {
      name: '提交申请',
      who: '周游',
      result: 'cancelled',
      at: daysAgo(5, 18, 10),
      opinion: '和 2007 重复，撤回',
    },
  ],
}

/** 提交人 id → 昵称：直接复用日程模块的成员表，全站只有一份姓名来源 */
export const MOCK_MEMBERS: Record<number, string> = MOCK_MEMBER_NAME

export function mockNickname(userId?: number): string {
  return memberName(userId)
}

/** 新建单据表单的季节默认值（当年赛季） */
export const mockCurrentSeason = `${new Date().getFullYear()}赛季`
