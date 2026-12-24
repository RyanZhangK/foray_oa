/**
 * 设计系统组件入口
 *
 * import { DsBentoCard, DsStatBlock } from '@/components/ds'
 * import type { DsGridColumn, SegmentOption, StatusTone } from '@/components/ds'
 *
 * 组件清单（t3）：
 *   DsBentoCard        Bento 格（不透明卡、跨列、拖拽手柄槽）
 *   DsDragHandle       拖拽手柄（键盘可操作，逻辑在首页）
 *   DsStatBlock        衬线数字 + 门槛条（全站唯一亮点，只用于首页工时格）
 *   DsMetric           其它指标（SF Mono 13px）
 *   DsPageHeader       页面标题区
 *   DsDataGrid         表格封装（44px 行高、明度差分隔）
 *   DsEmptyState       空态（给方向）
 *   DsSegmentedControl 分段控件
 *   DsStatusDot / DsStatusTag  状态点 / 状态标签（系统色语义映射见 status.ts）
 *   DsStateBlock       统一异步状态块（loading / refreshing / error / empty，A3 §5.3）
 *   DsThemeSwitch      主题切换（深色 / 浅色 / 跟随系统，A3 §3.1）
 *
 * 迁移说明（t3 交付）：值统一在本文件用 defineAsyncComponent 转成组件再导出。
 * 直接 re-export 其它 SFC 时，只要本文件与那些 SFC 互相引用（组件 ↔ status.ts 的变体），
 * vue-tsc 会判定本文件的导出"无法被解析"，同一 import 语句里所有绑定一起失效 ——
 * 而不会报错，只让模板里每个 prop 都变成未知属性、脚本里每个值都变成"未使用"。
 */
import { type Component, defineAsyncComponent } from 'vue'

export const DsBentoCard: Component = defineAsyncComponent(() => import('./DsBentoCard.vue'))
export const DsDragHandle: Component = defineAsyncComponent(() => import('./DsDragHandle.vue'))
export const DsStatBlock: Component = defineAsyncComponent(() => import('./DsStatBlock.vue'))
export const DsMetric: Component = defineAsyncComponent(() => import('./DsMetric.vue'))
export const DsPageHeader: Component = defineAsyncComponent(() => import('./DsPageHeader.vue'))
export const DsDataGrid: Component = defineAsyncComponent(() => import('./DsDataGrid.vue'))
export const DsEmptyState: Component = defineAsyncComponent(() => import('./DsEmptyState.vue'))
export const DsSegmentedControl: Component = defineAsyncComponent(() => import('./DsSegmentedControl.vue'))
export const DsStatusDot: Component = defineAsyncComponent(() => import('./DsStatusDot.vue'))
export const DsStatusTag: Component = defineAsyncComponent(() => import('./DsStatusTag.vue'))
export const DsStateBlock: Component = defineAsyncComponent(() => import('./DsStateBlock.vue'))
export const DsThemeSwitch: Component = defineAsyncComponent(() => import('./DsThemeSwitch.vue'))

export type { DsGridColumn } from './DsDataGrid.vue'
export type { StatSegment } from './DsStatBlock.vue'
export type { SegmentOption } from './DsSegmentedControl.vue'
export {
  ATTENTION_RATIO,
  attendanceDayToneOf,
  genericToneOf,
  procurementToneOf,
  roundHours,
  scheduleToneOf,
  TONE_FILL_VAR,
  TONE_SIGNAL_VAR,
  TONE_TEXT_VAR,
  weekToneOf,
  type StatusDescriptor,
  type StatusTone,
} from './status'
