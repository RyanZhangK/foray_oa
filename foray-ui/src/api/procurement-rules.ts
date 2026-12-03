/**
 * 采购单据的编码规则（纯前端镜像，不改后端）
 *
 * 后端真源：
 *   yudao-module-foray-procurement/util/ForayProcurementCategoryEnum
 *   yudao-module-foray-procurement/util/ForayProcurementCode#format(season, category1, seq)
 *
 * 规则：单据号 = 季节-分类缩写-流水，例 2027-BZJ-0001
 *   - 季节去掉末尾「赛季」两个字（2027赛季 → 2027）；
 *   - 分类缩写见下表；没登记的类别落回 QT（与后端 FALLBACK_ABBR 一致）；
 *   - 流水从 0001 起、4 位补零（后端最多 6 位）。
 *
 * 页面用法：新建表单里实时预览"预计单号"，并明确标注「提交后由服务端生成」——
 * 本地算的只是流水当前值，真正落库的号避免两张单撞号由后端加锁决定。
 */

export interface ProcurementCategory {
  /** 与后端 category1 的字符串完全一致（落库值） */
  value: string
  /** 下拉/看板里显示的中文名（与落库值相同，保留字段以便以后加说明） */
  label: string
  /** 单据号里的分类缩写 */
  abbr: string
}

/** 顺序即后端枚举声明顺序（= 下拉联动顺序） */
export const PROCUREMENT_CATEGORIES: ProcurementCategory[] = [
  { value: '电机', label: '电机', abbr: 'DJ' },
  { value: '标准件', label: '标准件', abbr: 'BZJ' },
  { value: '加工件', label: '加工件', abbr: 'JGJ' },
  { value: '电子元器件', label: '电子元器件', abbr: 'DZ' },
  { value: '线材接插件', label: '线材接插件', abbr: 'XC' },
  { value: '工具耗材', label: '工具耗材', abbr: 'GJ' },
  { value: '其他', label: '其他', abbr: 'QT' },
]

export const FALLBACK_ABBR = 'QT'

export function categoryAbbr(category1?: string): string {
  if (!category1) return FALLBACK_ABBR
  return PROCUREMENT_CATEGORIES.find((item) => item.value === category1)?.abbr ?? FALLBACK_ABBR
}

/** 季节 → 单据号前缀（去掉「赛季」两字）；空值返回空串 */
export function seasonPart(season?: string): string {
  const text = (season ?? '').trim()
  if (!text) return ''
  // 先剥掉「赛季」前可能夹着的空白/连接符（「2026 赛季」「2026-赛季」），再去掉「赛季」两字
  const match = /^(.*?)[\s\-_]*赛季$/.exec(text)
  return (match ? match[1] : text).trim()
}

/** 与后端 ForayProcurementCode#format 等价：2027 + 标准件 + 1 → 2027-BZJ-0001 */
export function formatApplicationNo(season: string, category1: string, seq: number): string {
  const prefix = seasonPart(season)
  const digits = String(Math.max(Math.trunc(seq), 0)).padStart(4, '0')
  return [prefix, categoryAbbr(category1), digits].filter(Boolean).join('-')
}

/** 从已有单号里取最大流水（同季节同分类），给新建表单估一个号 */
export function nextSeqFrom(existingNos: string[], season: string, category1: string): number {
  const prefix = `${seasonPart(season)}-${categoryAbbr(category1)}-`
  let max = 0
  for (const no of existingNos) {
    if (!no?.startsWith(prefix)) continue
    const seq = Number(no.slice(prefix.length))
    if (Number.isFinite(seq) && seq > max) max = seq
  }
  return max + 1
}

/** 明细金额：数量 × 单价，保留两位（后端 BigDecimal 按此算，前端预览同口径） */
export function lineAmount(quantity: number, unitPrice: number): number {
  const q = Number(quantity)
  const p = Number(unitPrice)
  if (!Number.isFinite(q) || !Number.isFinite(p)) return 0
  return Math.round(q * p * 100) / 100
}
