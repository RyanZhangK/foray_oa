<script setup lang="ts">
/**
 * 采购状态看板（流水视图）
 *
 * 四栏 = 一张单在流程里会经过的四段：
 *   草稿（含已驳回）→ 审批中（已提交/审批中）→ 已审批 → 归档（已采购/已关闭/已取消）
 * 每栏顶部写清"这一栏在等谁"，卡片上是单号、合计、等了多少天。
 *
 * 交互：←/→ 在栏间移动焦点、↑/↓ 在同栏卡片间移动；Enter/Space 打开详情。
 * 不做拖拽改状态：后端没有「拖拽即状态流转」的接口，栏与状态是多对一映射
 * （草稿栏含已驳回、归档栏含已取消），拖过去无法唯一确定目标状态；能做的动作
 * （提交 / 撤回 / 登记采购 / 关闭）都在详情抽屉里走真实接口，成功后由父组件重新拉数据。
 * 排序：按创建时间倒序；createTime 可能是毫秒数字也可能是字符串，统一走 compareTime。
 */
import { computed, nextTick, ref } from 'vue'
import { procurementToneOf } from '@/components/ds'
import { DsStatusTag } from '@/components/ds'
import type { ProcurementApplicationVO } from '@/api/procurement'
import { compareTime } from '@/utils/epoch'
import { formatAmount } from '@/utils/format'
import { BOARD_COLUMNS, boardKeyOf, columnSummary, totalOf, waitedTextOf } from './helpers'

const props = withDefaults(
  defineProps<{
    records: ProcurementApplicationVO[]
    /** startUserId → 昵称 */
    nickname?: (id?: number) => string
  }>(),
  { nickname: () => () => '—' },
)

const emit = defineEmits<{ open: [record: ProcurementApplicationVO] }>()

interface ColumnView {
  key: string
  title: string
  hint: string
  summary: string
  records: ProcurementApplicationVO[]
}

const columns = computed<ColumnView[]>(() => {
  const buckets = new Map<string, ProcurementApplicationVO[]>()
  for (const col of BOARD_COLUMNS) buckets.set(col.key, [])
  for (const record of props.records) buckets.get(boardKeyOf(record.businessStatus))?.push(record)
  // 倒序：新的在前。compareTime 兼容毫秒数字 / 字符串，解析不了的排最后
  for (const list of buckets.values()) list.sort((a, b) => compareTime(b.createTime, a.createTime))
  return BOARD_COLUMNS.map((col) => {
    const records = buckets.get(col.key) ?? []
    return { key: col.key, title: col.title, hint: col.hint, summary: columnSummary(records), records }
  })
})

const cardRefs = new Map<string, HTMLElement>()
function setCardRef(id: number, el: unknown) {
  if (el instanceof HTMLElement) cardRefs.set(String(id), el)
  else cardRefs.delete(String(id))
}

/** 当前聚焦的卡片（栏 index + 卡 index），方向键换栏时要保住位置 */
const focusAt = ref<{ column: number; card: number }>({ column: 0, card: 0 })

async function focusCard(columnIndex: number, cardIndex: number) {
  const col = columns.value[columnIndex]
  if (!col) return
  const clamped = Math.min(cardIndex, Math.max(col.records.length - 1, 0))
  focusAt.value = { column: columnIndex, card: clamped }
  await nextTick()
  const record = col.records[clamped]
  if (!record) {
    // 空栏：焦点落在栏头，读屏也能走到
    document.getElementById(`board-head-${col.key}`)?.focus()
    return
  }
  cardRefs.get(String(record.id))?.focus()
}

function onCardKeydown(e: KeyboardEvent, columnIndex: number, cardIndex: number) {
  const col = columns.value[columnIndex]
  if (!col) return
  switch (e.key) {
    case 'ArrowDown':
      e.preventDefault()
      void focusCard(columnIndex, cardIndex + 1)
      break
    case 'ArrowUp':
      e.preventDefault()
      void focusCard(columnIndex, cardIndex - 1)
      break
    case 'ArrowRight':
    case 'ArrowLeft': {
      e.preventDefault()
      const dir = e.key === 'ArrowRight' ? 1 : -1
      let next = columnIndex + dir
      while (next >= 0 && next < columns.value.length && !columns.value[next]?.records.length) next += dir
      if (next >= 0 && next < columns.value.length) {
        const target = columns.value[next]
        const same = Math.min(cardIndex, Math.max((target?.records.length ?? 1) - 1, 0))
        void focusCard(next, same)
      }
      break
    }
    case 'Home':
      e.preventDefault()
      void focusCard(columnIndex, 0)
      break
    case 'End':
      e.preventDefault()
      void focusCard(columnIndex, col.records.length - 1)
      break
    default:
      break
  }
}

function toneOf(record: ProcurementApplicationVO) {
  return procurementToneOf(record.businessStatus)
}

function waitedOf(record: ProcurementApplicationVO): string {
  return waitedTextOf(record)
}
</script>

<template>
  <div class="board" role="group" aria-label="采购单据看板">
    <section
      v-for="(col, columnIndex) in columns"
      :key="col.key"
      class="board__col"
      :aria-label="`${col.title}，${col.summary}`"
    >
      <header class="board__head">
        <h2 :id="`board-head-${col.key}`" class="board__title" tabindex="-1">{{ col.title }}</h2>
        <span class="board__summary">{{ col.summary }}</span>
        <p class="board__hint">{{ col.hint }}</p>
      </header>

      <div class="board__stack">
        <button
          v-for="(record, cardIndex) in col.records"
          :key="record.id"
          :ref="(el) => setCardRef(record.id, el)"
          type="button"
          class="card"
          :class="{ 'is-focus': focusAt.column === columnIndex && focusAt.card === cardIndex }"
          :aria-label="`${record.applicationNo}，${nickname(record.startUserId)}，合计 ${formatAmount(totalOf(record))}，${toneOf(record).label}`"
          @click="emit('open', record)"
          @keydown="onCardKeydown($event, columnIndex, cardIndex)"
          @focus="focusAt = { column: columnIndex, card: cardIndex }"
        >
          <span class="card__no">{{ record.applicationNo }}</span>
          <span class="card__row">
            <span class="card__amount">{{ formatAmount(totalOf(record)) }}</span>
            <DsStatusTag :tone="toneOf(record).tone" :label="toneOf(record).label" />
          </span>
          <span class="card__meta">
            <span>{{ nickname(record.startUserId) }}</span>
            <span v-if="waitedOf(record)">{{ waitedOf(record) }}</span>
          </span>
        </button>

        <p v-if="!col.records.length" class="board__empty">这一栏是空的。</p>
      </div>
    </section>
  </div>
</template>

<style scoped lang="scss">
.board {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--density-gap);
  align-items: start;
  min-width: 0;
}

.board__col {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  min-width: 0;
  padding: var(--space-4);
  border-radius: var(--radius-lg);
  border: 1px solid var(--color-line);
  background: var(--color-surface);
}

.board__head {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  padding-bottom: var(--space-3);
  border-bottom: 1px solid var(--color-line);
}

.board__title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-15);
  font-weight: var(--font-weight-semi);
  line-height: var(--line-height-tight);
  color: var(--color-fg);
  outline: none;
}

.board__summary {
  /* 栏头的「N 张 ¥…」是说明文字，不是列里的金额：正文字体 + tabular 即可 */
  font-variant-numeric: var(--font-numeric);
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.board__hint {
  margin: 0;
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.board__stack {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  min-width: 0;
}

/* 看板卡片：不透明、无黑投影、圆角 8（卡片的 12px 留给 Bento 大卡，这里层级低一档） */
.card {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  width: 100%;
  min-width: 0;
  padding: var(--space-3);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-md);
  background: var(--color-surface-raised);
  text-align: left;
  cursor: pointer;
  transition:
    background-color var(--duration-fast) var(--ease-out),
    outline-color var(--duration-fast) var(--ease-out);

  &:hover {
    background: var(--color-active);
  }
}

.card__no {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.card__amount {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-size: var(--font-size-13);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.card__meta {
  display: inline-flex;
  align-items: center;
  gap: var(--space-1);
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.board__empty {
  margin: 0;
  padding: var(--space-3) 0;
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}
</style>
