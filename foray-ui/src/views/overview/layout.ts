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

export type OverviewCardKey =
  | 'todayAttendance'
  | 'hours'
  | 'advance'
  | 'heatmap'
  | 'todo'
  | 'procurement'
  | 'duty'
  | 'reminder'
  | 'announcement'

export interface OverviewCard {
  key: OverviewCardKey
  /** 4 列栅格下占几列（1–4） */
  span: number
  /** 占几行（44px 栅格单位）；不填则随内容 */
  rowSpan?: number
  /** 锁定：不可隐藏、也不参与「全部隐藏」后的清理 */
  locked?: boolean
}

/**
 * 卡片清单（顺序即默认摆放顺序，A3 §5.3）：
 *   第一带 今日考勤 1 + 本周工时 2 + 我的待归还 1
 *   第二带 个人出勤热力图 2 + 本周待办 1 + 今日值日 1
 *   第三带 最近提醒 1 + 战队动态 2 + 采购在途 1
 * 三带统一 5 行高，4 列栅格下严丝合缝，不会因行跨度错位留下空洞。
 */
export const CARD_META: readonly OverviewCard[] = [
  { key: 'todayAttendance', span: 1, rowSpan: 5 },
  { key: 'hours', span: 2, rowSpan: 5, locked: true },
  { key: 'advance', span: 1, rowSpan: 5 },
  { key: 'heatmap', span: 2, rowSpan: 5 },
  { key: 'todo', span: 1, rowSpan: 5 },
  { key: 'duty', span: 1, rowSpan: 5 },
  { key: 'reminder', span: 1, rowSpan: 5 },
  { key: 'announcement', span: 2, rowSpan: 5 },
  { key: 'procurement', span: 1, rowSpan: 5 },
]

export const CARD_TITLE: Record<OverviewCardKey, string> = {
  todayAttendance: '今日考勤',
  hours: '本周工时',
  advance: '我的待归还',
  heatmap: '个人出勤热力图',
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
  'todayAttendance',
  'hours',
  'advance',
  'heatmap',
  'todo',
  'duty',
  'reminder',
  'announcement',
  'procurement',
]

/**
 * t9 之前的默认顺序（旧 6 卡）。只有「完全等于这份默认顺序」的旧存档才会被整体
 * 迁移到新默认序；任何用户自定义过的旧顺序都保持旧卡相对次序不变（见 sanitizeLayout）。
 */
const LEGACY_DEFAULT_ORDER: OverviewCardKey[] = [
  'hours',
  'todo',
  'procurement',
  'duty',
  'reminder',
  'announcement',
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

  const hiddenRaw = Array.isArray(record.hidden) ? record.hidden : []
  const hidden = hiddenRaw.filter((item): item is OverviewCardKey => {
    if (!isCardKey(item)) return false
    return !CARD_META.find((card) => card.key === item)?.locked
  })

  // 旧存档缺新卡片：按默认顺序逐个插入到「第一个排在它后面的已存卡片」之前，
  // 找不到就追加到末尾 —— 老卡片的相对次序、隐藏状态和用户自定义摆放都保持不变。
  // 唯一例外：完全没动过的旧默认序整体升级到新默认序（t9 前所有用户都用这一序）。
  const isLegacyDefault =
    order.length === LEGACY_DEFAULT_ORDER.length &&
    LEGACY_DEFAULT_ORDER.every((key, index) => order[index] === key)
  if (isLegacyDefault) {
    return {
      version: OVERVIEW_LAYOUT_VERSION,
      order: [...DEFAULT_ORDER],
      hidden: [...new Set(hidden)],
    }
  }
  for (const key of DEFAULT_ORDER) {
    if (order.includes(key)) continue
    const rank = DEFAULT_ORDER.indexOf(key)
    const insertAt = order.findIndex((existing) => DEFAULT_ORDER.indexOf(existing) > rank)
    if (insertAt < 0) order.push(key)
    else order.splice(insertAt, 0, key)
  }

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
