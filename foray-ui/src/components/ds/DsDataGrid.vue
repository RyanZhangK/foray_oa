<script setup lang="ts" generic="T extends Record<string, unknown> = Record<string, unknown>">
/**
 * DsDataGrid —— 表格封装（基于 el-table，视觉完全由本组件接管）
 *
 * 数据网格的规则（design-brief.md §4 / R4 / R7）：
 *   - 行高 44px（--density-row-height），表头 36px；表头文字 11px 弱字，正文 13px；
 *   - 分隔靠明度差：无竖向分隔线、无斑马纹；只在行之间用 1px 白 8% 线；
 *   - 数字列右对齐 + SF Mono（text-num），标签列左对齐；
 *   - 行悬停用 --color-hover 叠加层（只改背景色）；
 *   - 空态由 DsEmptyState 承担（"空态给方向"），这里只负责把 el-table 的空位收干净。
 *
 * 声明的是列描述数组而不是 el-table-column 子节点：页面批量渲染时不用写 v-for + template 的样板，
 * 也不会因为 slot 透传把 el-table 的 scope 类型弄丢。
 */
import { computed } from 'vue'
import DsEmptyState from './DsEmptyState.vue'
import DsStatusTag from './DsStatusTag.vue'
import { genericToneOf, type StatusTone } from './status'
import { formatAmount, formatDate, formatDateTime, formatDurationMinutes } from '@/utils/format'

export interface DsGridColumn<T extends Record<string, unknown> = Record<string, unknown>> {
  prop: string
  label: string
  /** 列宽；不传则弹性分配 */
  width?: number | string
  minWidth?: number | string
  /** 对齐；align='right' 时自动套 SF Mono（R7：等宽只给数值） */
  align?: 'left' | 'right' | 'center'
  /** 渲染器 */
  format?: 'text' | 'amount' | 'date' | 'datetime' | 'hours' | 'status' | 'mono'
  /** format='status' 时：直接用映射表（业务页也可用 #cell-<prop> 自行渲染） */
  toneMap?: (row: T) => { tone: StatusTone; label: string }
  /** 数值列强制等宽字体 */
  numeric?: boolean
  /** 固定列 */
  fixed?: 'left' | 'right'
  /** 行内次要说明（12px 弱字，跟在主值后面） */
  hint?: (row: T) => string
  /** 是否可换行（默认单行省略） */
  wrap?: boolean
}

const props = withDefaults(
  defineProps<{
    columns: DsGridColumn[]
    rows: T[]
    rowKey?: string
    loading?: boolean
    /** 空态文案与动作（R10） */
    emptyTitle?: string
    emptyDescription?: string
    emptyActionText?: string
    /** 行是否可点击（游标 + 键盘可聚焦） */
    clickable?: boolean
  }>(),
  {
    rowKey: 'id',
    loading: false,
    emptyTitle: '这里还没有数据。',
    emptyDescription: '',
    emptyActionText: '',
    clickable: false,
  },
)

const emit = defineEmits<{
  'row-click': [row: T]
  'empty-action': []
}>()

function resolveValue(row: T, column: DsGridColumn): unknown {
  return column.prop.split('.').reduce<unknown>((acc, key) => {
    if (acc && typeof acc === 'object') return (acc as Record<string, unknown>)[key]
    return undefined
  }, row)
}

function renderText(row: T, column: DsGridColumn): string {
  const value = resolveValue(row, column)
  if (value === null || value === undefined || value === '') return '—'
  switch (column.format) {
    case 'amount':
      return formatAmount(Number(value))
    case 'date':
      return formatDate(String(value))
    case 'datetime':
      return formatDateTime(String(value))
    case 'hours':
      return formatDurationMinutes(Number(value))
    default:
      return String(value)
  }
}

function statusOf(row: T, column: DsGridColumn) {
  if (column.toneMap) return column.toneMap(row)
  return genericToneOf(resolveValue(row, column) as number | string | undefined)
}

function isNumericColumn(column: DsGridColumn): boolean {
  return (
    column.numeric === true ||
    column.format === 'amount' ||
    column.format === 'hours' ||
    column.format === 'mono'
  )
}

/**
 * el-table 会给每个单元格既有内置类，也会把这里返回的类挂上去：
 *   - 数值列多一个 ds-grid__td--num（等宽右对齐），文字列 ds-grid__td--text；
 *   - 状态列 ds-grid__td--status：允许两行（标签 + 驳回原因），行高仍是 44px。
 */
function cellName(column: DsGridColumn) {
  const base = isNumericColumn(column) ? 'ds-grid__td--num' : 'ds-grid__td--text'
  return column.format === 'status' || column.toneMap ? `${base} ds-grid__td--status` : base
}

const tableRowClassName = () => 'ds-grid__row'

function onRowClick(row: T) {
  if (props.clickable) emit('row-click', row)
}

/** el-table 的行点击事件签名比业务行宽，收一下类型 */
function onRowClickWrapped(row: T) {
  onRowClick(row)
}

const hasAction = computed(() => Boolean(props.emptyActionText))
</script>

<template>
  <div class="ds-grid" :class="{ 'is-clickable': clickable }">
    <el-table
      :data="rows"
      :row-key="rowKey"
      :loading="loading"
      class="ds-grid__table"
      :class="{ 'ds-grid__table--empty': !rows.length }"
      :row-class-name="tableRowClassName"
      :header-cell-class-name="'ds-grid__th'"
      @row-click="onRowClickWrapped"
    >
      <el-table-column
        v-for="column in columns"
        :key="column.prop"
        :prop="column.prop"
        :label="column.label"
        :width="column.width"
        :min-width="column.minWidth"
        :align="column.align ?? (isNumericColumn(column) ? 'right' : 'left')"
        :fixed="column.fixed"
        :class-name="cellName(column)"
        :show-overflow-tooltip="!column.wrap"
      >
        <template #default="{ row, $index }">
          <slot :name="`cell-${column.prop}`" :row="row" :column="column" :index="$index">
            <span class="ds-grid__cell" :class="{ 'ds-grid__cell--num': isNumericColumn(column) }">
              <DsStatusTag
                v-if="column.format === 'status' || column.toneMap"
                :tone="statusOf(row, column).tone"
                :label="statusOf(row, column).label"
              />
              <template v-else>{{ renderText(row, column) }}</template>
              <span v-if="column.hint" class="ds-grid__hint">{{ column.hint(row) }}</span>
            </span>
          </slot>
        </template>
      </el-table-column>

      <template #empty>
        <DsEmptyState
          :title="emptyTitle"
          :description="emptyDescription"
          :action-text="emptyActionText"
          :icon="hasAction ? 'document' : 'none'"
          @action="emit('empty-action')"
        />
      </template>
    </el-table>
  </div>
</template>

<style scoped lang="scss">
.ds-grid {
  width: 100%;
  min-width: 0;
}

.ds-grid__cell {
  display: inline-flex;
  align-items: baseline;
  gap: var(--space-2);
  min-width: 0;
  max-width: 100%;
}

/* R7：等宽只给数值（工时、金额、单据号、日期数字） */
.ds-grid__cell--num {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  color: var(--color-fg);
}

.ds-grid__hint {
  font-family: var(--font-sans);
  font-size: var(--font-size-11);
  letter-spacing: var(--letter-spacing-normal);
  color: var(--color-fg-secondary);
  white-space: nowrap;
}

.ds-grid.is-clickable :deep(.ds-grid__row) {
  cursor: pointer;
}

/* 空态：让 el-table 的空位不被撑成 200px 白框 */
.ds-grid__table--empty :deep(.el-table__empty-block) {
  min-height: 88px;
}

.ds-grid__table--empty :deep(.el-table__empty-text) {
  width: 100%;
  line-height: var(--line-height-ui);
  text-align: left;
}
</style>

<style lang="scss">
/* el-table 的内部节点不在 scoped 作用域里，这里用 :deep 的等价写法（独立块 + 前缀类） */
.ds-grid .el-table {
  --el-table-bg-color: transparent;
  --el-table-tr-bg-color: transparent;
  --el-table-header-bg-color: transparent;
  --el-table-row-hover-bg-color: var(--color-hover);
  --el-table-border-color: var(--color-line);
  --el-table-text-color: var(--color-fg-secondary);
  --el-table-header-text-color: var(--color-fg-secondary);
  background: transparent;
  font-size: var(--font-size-13);
}

/* 表头：11px 弱字 + 一线分隔，不用整块深底 */
.ds-grid .el-table th.el-table__cell {
  height: 36px;
  padding: 0;
  background: transparent;
  border-bottom: 1px solid var(--color-line-strong);
  font-size: var(--font-size-11);
  font-weight: var(--font-weight-regular);
  color: var(--color-fg-secondary);
}

.ds-grid .el-table td.el-table__cell {
  height: var(--density-row-height);
  padding: 0;
  border-bottom: 1px solid var(--color-line);
}

.ds-grid .el-table .cell {
  padding: 0 var(--space-3);
  line-height: var(--line-height-ui);
  white-space: nowrap;
}

.ds-grid .el-table__body tr:last-child td.el-table__cell {
  border-bottom: 0;
}

.ds-grid .el-table__inner-wrapper::before {
  display: none;
}

/* 表头/行的小号字在深底上用次要色，比 disabled 更可读的一端留给正文 */
.ds-grid .el-table__body .el-table__cell {
  color: var(--color-fg);
}

.ds-grid .el-table__body .el-table__cell .cell {
  color: var(--color-fg);
}

.ds-grid .el-table__body .el-table__cell.ds-grid__td--text .cell {
  color: var(--color-fg-secondary);
}

/* 状态列可以两行（标签 + 原因/等待时长）：行高仍是 44px，单元格内容垂直居中、不裁切 */
.ds-grid .el-table__body .el-table__cell.ds-grid__td--status .cell {
  white-space: normal;
  overflow: visible;
  text-overflow: clip;
}
</style>
