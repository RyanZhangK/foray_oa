/**
 * 首页卡片布局的元数据与持久化 —— 唯一真源。
 *
 * 持久化键：foray.overview.layout（与 t4 合同一致；旧键 foray:overviewLayout 的 t3 版本在读取时被丢弃）。
 * 存的是三件事：版本号、卡片顺序（order）、隐藏列表（hidden）。
 *
 * 容错原则：宁可回到默认布局，也不让一条脏数据把首页搞成白屏 ——
 *   - JSON 坏了 / 不是对象 / 版本号对不上 → 默认布局；
 *   - order 里的未知 id、重复 id、非字符串 → 丢掉；缺失的卡片按默认顺序补到末尾（新版本加卡片时旧存档也能升级）；
 *   - hidden 里的未知 id / 锁定卡片（工时是锚点）→ 丢掉。
 */
import { storageGet, storageRemove, storageSet } from '@/utils/storage'

/**
 * 完整键名由 storage 工具加 `foray:` 前缀，这里只登记键名本体
 * （登记成 'foray.overview.layout' 会被再拼一次前缀，变成 foray:foray.overview.layout —— 踩过）。
 */
export const OVERVIEW_LAYOUT_KEY = 'overview.layout'
export const OVERVIEW_LAYOUT_VERSION = 2

export type OverviewCardKey = 'hours' | 'todo' | 'procurement' | 'duty' | 'reminder' | 'announcement'

export interface OverviewCard {
  key: OverviewCardKey
  /** 4 列栅格下占几列（1–4） */
  span: number
  /** 占几行（44px 栅格单位）；不填则随内容 */
  rowSpan?: number
  /** 锁定：不可隐藏、也不参与「全部隐藏」后的清理 */
  locked?: boolean
}

/** 卡片清单（顺序即默认摆放顺序） */
export const CARD_META: readonly OverviewCard[] = [
  { key: 'hours', span: 2, rowSpan: 5, locked: true },
  { key: 'todo', span: 1, rowSpan: 5 },
  { key: 'procurement', span: 1, rowSpan: 5 },
  { key: 'duty', span: 1, rowSpan: 4 },
  { key: 'reminder', span: 1, rowSpan: 4 },
  { key: 'announcement', span: 2, rowSpan: 4 },
]

export const CARD_TITLE: Record<OverviewCardKey, string> = {
  hours: '本周工时',
  todo: '本周待办',
  procurement: '采购在途',
  duty: '今日值日',
  reminder: '最近提醒',
  announcement: '战队动态',
}

const ALL_KEYS = CARD_META.map((card) => card.key)

function isCardKey(value: unknown): value is OverviewCardKey {
  return typeof value === 'string' && (ALL_KEYS as string[]).includes(value)
}

export const DEFAULT_ORDER: OverviewCardKey[] = [...ALL_KEYS]

/**
 * 单列顺序（design-brief §12.4）：队员在手机上一眼要看的先后，和桌面矩阵的
 * 「先左后右、先上后下」刻意不同 —— 值日（谁值班，决定今天能不能开工）提到采购前面。
 * 单列档只用这一份顺序，拖拽在单列档禁用。
 */
export const STACKED_ORDER: OverviewCardKey[] = [
  'hours',
  'todo',
  'duty',
  'reminder',
  'announcement',
  'procurement',
]

export interface OverviewLayout {
  version: number
  order: OverviewCardKey[]
  hidden: OverviewCardKey[]
}

export function defaultLayout(): OverviewLayout {
  return { version: OVERVIEW_LAYOUT_VERSION, order: [...DEFAULT_ORDER], hidden: [] }
}

/** 把任意存档洗干净；坏到无法理解时返回默认布局 */
export function sanitizeLayout(raw: unknown): OverviewLayout {
  const base = defaultLayout()
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return base
  const record = raw as Record<string, unknown>
  if (record.version !== OVERVIEW_LAYOUT_VERSION) return base
  if (!Array.isArray(record.order)) return base

  const order: OverviewCardKey[] = []
  for (const item of record.order) {
    if (isCardKey(item) && !order.includes(item)) order.push(item)
  }
  // 旧存档缺新卡片：按默认顺序补到末尾，用户原有的相对顺序保持不变
  for (const key of DEFAULT_ORDER) {
    if (!order.includes(key)) order.push(key)
  }

  const hiddenRaw = Array.isArray(record.hidden) ? record.hidden : []
  const hidden = hiddenRaw.filter((item): item is OverviewCardKey => {
    if (!isCardKey(item)) return false
    return !CARD_META.find((card) => card.key === item)?.locked
  })

  return { version: OVERVIEW_LAYOUT_VERSION, order, hidden: [...new Set(hidden)] }
}

export function readLayout(): OverviewLayout {
  const stored = storageGet<unknown>(OVERVIEW_LAYOUT_KEY, null)
  if (stored === null) return defaultLayout()
  return sanitizeLayout(stored)
}

/** 写入成功返回 true；隐私模式/配额满返回 false（调用方给用户提示，不静默失败） */
export function writeLayout(layout: OverviewLayout): boolean {
  return storageSet(OVERVIEW_LAYOUT_KEY, {
    version: OVERVIEW_LAYOUT_VERSION,
    order: layout.order,
    hidden: layout.hidden,
  })
}

export function clearLayout(): void {
  storageRemove(OVERVIEW_LAYOUT_KEY)
}

/**
 * 插入顺延（design-brief §12.6）：把 from 插到 to 的位置，其余卡片顺延。
 * 指针拖放与键盘重排共用这一个函数 —— 只有一种心智模型。
 */
export function moveCard(
  order: OverviewCardKey[],
  from: OverviewCardKey,
  to: OverviewCardKey,
): OverviewCardKey[] {
  const next = [...order]
  const fromIndex = next.indexOf(from)
  const toIndex = next.indexOf(to)
  if (fromIndex < 0 || toIndex < 0 || fromIndex === toIndex) return next
  next.splice(fromIndex, 1)
  next.splice(toIndex, 0, from)
  return next
}

/** 按序号插入：把 from 挪到第 index 个位置，其余顺延（指针与键盘共用） */
export function moveCardToIndex(
  order: OverviewCardKey[],
  from: OverviewCardKey,
  index: number,
): OverviewCardKey[] {
  const fromIndex = order.indexOf(from)
  const target = Math.min(Math.max(index, 0), order.length - 1)
  if (fromIndex < 0 || fromIndex === target) return [...order]
  const next = [...order]
  next.splice(fromIndex, 1)
  next.splice(target, 0, from)
  return next
}
