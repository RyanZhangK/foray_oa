<script setup lang="ts">
/**
 * 采购单据列表
 *
 * 这张表回答"哪张单卡在哪、多少钱、我要不要动手"：
 *   - 第一列是单据号（SF Mono）+ 发起人与类别（12px 弱字），单据号是找回这张单的唯一线索；
 *   - 金额右对齐、SF Mono、两位小数（R7：等宽只给数值）；
 *   - 状态用 DsStatusTag（系统色语义映射，status.ts 的 procurementToneOf）；
 *   - 驳回原因直接跟在状态下面，不让用户点进去才知道为什么被驳；
 *   - 行高 44px（DsDataGrid 合同值），分隔只靠明度差，不画竖线。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { DsDataGrid, DsEmptyState, DsStateBlock, DsStatusTag, procurementToneOf, type DsGridColumn } from '@/components/ds'
import type { ProcurementApplicationVO } from '@/api/procurement'
import { formatAmount } from '@/utils/format'
import { settleTextOf, subtitleOf, timeTextOf, totalOf } from './helpers'

const props = withDefaults(
  defineProps<{
    records: ProcurementApplicationVO[]
    loading?: boolean
    /** startUserId → 昵称 */
    nickname?: (id?: number) => string
    /** 空态：全部为空 vs 筛选后为空，两句话不一样 */
    filtered?: boolean
  }>(),
  { loading: false, nickname: () => () => '—', filtered: false },
)

const emit = defineEmits<{ open: [record: ProcurementApplicationVO]; create: [] }>()

const rows = computed(() => props.records as unknown as Record<string, unknown>[])

/** 手机（<768）放不下四列：改成一行一张的单据清单，信息不丢、不横向滚动 */
const viewportWidth = ref(window.innerWidth)
function onResize() {
  viewportWidth.value = window.innerWidth
}
const compact = computed(() => viewportWidth.value < 768)
onMounted(() => window.addEventListener('resize', onResize))
onBeforeUnmount(() => window.removeEventListener('resize', onResize))

const emptyTitle = computed(() => (props.filtered ? '这个状态下没有单据。' : '本周还没有采购单。'))
const emptyDescription = computed(() =>
  props.filtered ? '换成「全部」看看，或者换一个状态。' : '发起一张，提交后由部门负责人审批。',
)

const columns: DsGridColumn[] = [
  { prop: 'applicationNo', label: '单据号', minWidth: 200, align: 'left', format: 'mono' },
  { prop: 'totalAmount', label: '合计', width: 120, align: 'right' },
  { prop: 'businessStatus', label: '状态', width: 168, align: 'left', format: 'status' },
  { prop: 'createTime', label: '提交时间', width: 152, align: 'right', format: 'datetime' },
]

function recordOf(row: Record<string, unknown>): ProcurementApplicationVO {
  return row as unknown as ProcurementApplicationVO
}

function statusOf(row: Record<string, unknown>) {
  return procurementToneOf(recordOf(row).businessStatus)
}

function subOf(row: Record<string, unknown>): string {
  return subtitleOf(recordOf(row), props.nickname)
}

/** 状态列右侧的短句：进度态写等了多久，终态写去哪了（createTime 数字/字符串都能算） */
function settleText(row: Record<string, unknown>): string {
  return settleTextOf(recordOf(row))
}

/** 提交时间：createTime 毫秒数字与 "yyyy-MM-dd HH:mm:ss" 字符串统一过 timeTextOf */
function timeText(row: Record<string, unknown>): string {
  return timeTextOf(recordOf(row).createTime)
}

function onRowClick(row: Record<string, unknown>) {
  emit('open', recordOf(row))
}
</script>

<template>
  <div class="plist">
    <DsStateBlock v-if="loading && rows.length" state="refreshing" title="正在更新采购单据…" />
    <DsStateBlock v-if="loading && !rows.length" state="loading" title="正在加载采购单据…" />
    <DsEmptyState
      v-else-if="compact && !rows.length"
      :title="emptyTitle"
      :description="emptyDescription"
      :action-text="filtered ? '' : '发起采购'"
      icon="none"
      @action="emit('create')"
    />
    <ul v-else-if="compact" class="rows" aria-label="采购单据">
      <li v-for="row in rows" :key="String(row.applicationNo)">
        <button type="button" class="row" @click="onRowClick(row)">
          <span class="row__line">
            <span class="row__no">{{ recordOf(row).applicationNo }}</span>
            <DsStatusTag :tone="statusOf(row).tone" :label="statusOf(row).label" size="sm" />
          </span>
          <span class="row__line">
            <span class="row__amount">{{ formatAmount(totalOf(recordOf(row))) }}</span>
            <span class="row__meta">
              {{ subOf(row) }}<template v-if="settleText(row)">，{{ settleText(row) }}</template>
            </span>
          </span>
          <span class="row__time">{{ timeText(row) }}</span>
        </button>
      </li>
    </ul>
    <DsDataGrid
      v-else
      :columns="columns"
      :rows="rows"
      :loading="loading"
      clickable
      :empty-title="emptyTitle"
      :empty-description="emptyDescription"
      :empty-action-text="filtered ? '' : '发起采购'"
      @row-click="onRowClick"
      @empty-action="emit('create')"
    >
      <template #cell-applicationNo="{ row }">
        <span class="plist__no">
          <span class="plist__no-code">{{ recordOf(row).applicationNo }}</span>
          <span class="plist__no-sub">{{ subOf(row) }}</span>
        </span>
      </template>

      <template #cell-totalAmount="{ row }">
        <span class="plist__amount">{{ formatAmount(totalOf(recordOf(row))) }}</span>
      </template>

      <template #cell-businessStatus="{ row }">
        <span class="plist__status">
          <DsStatusTag :tone="statusOf(row).tone" :label="statusOf(row).label" />
          <span v-if="settleText(row)" class="plist__settle">{{ settleText(row) }}</span>

        </span>
      </template>

      <template #cell-createTime="{ row }">
        <span class="plist__time">{{ timeText(row) }}</span>
      </template>
    </DsDataGrid>
  </div>
</template>

<style scoped lang="scss">
.plist {
  min-width: 0;
}

/* 单据号一列两行：单号等宽上浮，身份信息 12px 弱字下沉 */
.plist__no {
  display: inline-flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.plist__no-code {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-size: var(--font-size-13);
  color: var(--color-fg);
}

.plist__no-sub {
  font-family: var(--font-sans);
  font-size: var(--font-size-11);
  letter-spacing: var(--letter-spacing-normal);
  color: var(--color-fg-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.plist__amount {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.plist__status {
  display: inline-flex;
  align-items: center;
  gap: var(--space-2);
  min-width: 0;
  max-width: 100%;
}

.plist__settle {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
  white-space: nowrap;
}

.rows {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  margin: 0;
  padding: 0;
  list-style: none;
}

.row {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  width: 100%;
  min-width: 0;
  min-height: var(--density-row-height);
  padding: var(--space-3);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  text-align: left;
  cursor: pointer;
  transition: background-color var(--duration-fast) var(--ease-out);
}

.row:hover {
  background: var(--color-hover);
}

.row__line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-2);
  min-width: 0;
}

.row__no {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-size: var(--font-size-13);
  color: var(--color-fg);
}

.row__amount {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.row__meta {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.row__time {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.plist__time {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
  white-space: nowrap;
}
</style>
