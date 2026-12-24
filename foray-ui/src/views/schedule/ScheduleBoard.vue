<script setup lang="ts">
import { toUserMessage } from '@/utils/error'
/**
 * 看板视图 —— 按优先级四列（紧急 / 高 / 普通 / 低）
 *
 * 拖拽会真正落库：松手就调 PUT /foray/schedule/update 改 priority，
 * 成功后才把卡片留在新列，失败就把卡片放回原列并提示后端消息 —— 没有「拖了但没保存」的假交互。
 * 优先级四列就是后端那一个字段的四种取值，所以拖到哪列 = 改成哪档，语义是确定的。
 * （之前那套「只在本页挪、刷新就回去」的本地重排已经删掉：它让人以为改到了库里。）
 *
 * 拖拽视觉只换底色 + 可见虚线（R 不动缩放位移）；键盘走 Alt+方向键，焦点始终落回同一张牌。
 */
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { SchedulePriority, ScheduleVO } from '@/api/schedule'
import {
  SCHEDULE_PRIORITY_DB,
  SCHEDULE_PRIORITY_LABEL,
  SCHEDULE_PRIORITY_ORDER,
  toSchedulePriority,
  updateScheduleApi,
} from '@/api/schedule'
import ScheduleChip from './ScheduleChip.vue'
import { formatWeekday } from '@/utils/format'
import { resolveScheduleMoment, warnUndated } from '@/utils/schedule-time'

const props = defineProps<{
  /** 当前区间内的日程（已按后端返回） */
  schedules: ScheduleVO[]
  selectedId?: number | null
  /** 列数由父级按视口算好传进来（视口相关的几何一律走 JS，别指望 SFC 里的媒体查询） */
  columnsCount: number
}>()

const emit = defineEmits<{
  open: [schedule: ScheduleVO]
  /** 优先级改成功了：父级据此重新拉区间数据 */
  changed: []
}>()

/**
 * 优先级 → 卡片 id。**只由 props 派生**，不再有本地副本：
 * 本地副本会让「拖了但没落库」看起来像成功（刷新回原列），列里也就看不出真值。
 * 改优先级成功后父级重拉数据，卡片自然出现在新列。
 */
const order = computed<Record<SchedulePriority, number[]>>(() => {
  const map: Record<SchedulePriority, number[]> = { URGENT: [], HIGH: [], NORMAL: [], LOW: [] }
  for (const s of props.schedules) map[toSchedulePriority(s.priority)].push(s.id)
  return map
})

const columnHint: Record<SchedulePriority, string> = {
  URGENT: '今天或明天必须动',
  HIGH: '本周内要有结论',
  NORMAL: '按排期推进',
  LOW: '有空再做',
}

const columns = computed(() =>
  SCHEDULE_PRIORITY_ORDER.map((priority) => {
    const ids = order.value[priority] ?? []
    return {
      priority,
      label: SCHEDULE_PRIORITY_LABEL[priority],
      hint: columnHint[priority],
      items: ids.map((id) => props.schedules.find((s) => s.id === id)).filter((s): s is ScheduleVO => !!s),
      total: ids.length,
    }
  }),
)

/* ── 指针拖拽：落库 ───────────────────────────────────────────────── */
const draggingId = ref<number | null>(null)
const dropKey = ref<string | null>(null)
/** 正在提交改优先级的卡片（期间禁用拖拽，避免连拖两条互相覆盖） */
const savingId = ref<number | null>(null)

function keyOf(priority: SchedulePriority, targetId?: number) {
  return targetId === undefined ? `col:${priority}` : `card:${targetId}`
}

function onDragStart(event: DragEvent, schedule: ScheduleVO) {
  if (savingId.value !== null) {
    event.preventDefault()
    return
  }
  draggingId.value = schedule.id
  event.dataTransfer?.setData('text/plain', String(schedule.id))
  if (event.dataTransfer) event.dataTransfer.effectAllowed = 'move'
}

/**
 * 只接受「换列」的放置：同一列内拖动不改变任何东西（列内顺序不落库），
 * 所以既不画落点提示，也不让浏览器显示可放置光标 —— 悬停时的反馈要如实。
 */
function onDragOver(event: DragEvent, priority: SchedulePriority, targetId?: number) {
  const dragging = draggingId.value
  if (dragging === null) return
  if (toSchedulePriority(props.schedules.find((s) => s.id === dragging)?.priority) === priority) return
  event.preventDefault()
  if (event.dataTransfer) event.dataTransfer.dropEffect = 'move'
  dropKey.value = keyOf(priority, targetId)
}

/** 卡片的 dragover：只要不是同一优先级就交给列级逻辑（落点仍标到这张卡上） */
function onDragOverCard(event: DragEvent, priority: SchedulePriority, targetId: number) {
  onDragOver(event, priority, targetId)
}

function onDragLeave(priority: SchedulePriority, targetId?: number) {
  if (dropKey.value === keyOf(priority, targetId)) dropKey.value = null
}

function onDrop(priority: SchedulePriority) {
  const id = draggingId.value
  draggingId.value = null
  dropKey.value = null
  if (id === null) return
  void moveTo(id, priority)
}

function onDragEnd() {
  draggingId.value = null
  dropKey.value = null
}

/**
 * 把卡片挪到目标优先级列。**先请求、后移动**：
 * 后端 code 0 才提示成功并让父级重拉（卡片随新数据出现在新列）；
 * 失败就什么都不改，只把后端 msg 原样说出来 —— 界面永远不先跳到未保存的位置。
 */
async function moveTo(id: number, priority: SchedulePriority): Promise<boolean> {
  const schedule = props.schedules.find((s) => s.id === id)
  if (!schedule) return false
  const from = toSchedulePriority(schedule.priority)
  if (from === priority) return false
  if (schedule.canEdit === false) {
    ElMessage.warning('这条日程你没有修改权限，优先级不能改。')
    return false
  }
  savingId.value = id
  try {
    await updateScheduleApi({
      id,
      name: schedule.name,
      type: schedule.type,
      description: schedule.description,
      priority: SCHEDULE_PRIORITY_DB[priority],
    })
    ElMessage.success(`已挪到「${SCHEDULE_PRIORITY_LABEL[priority]}」`)
    emit('changed')
    focusCard(id)
    return true
  } catch (error) {
    ElMessage.error(toUserMessage(error, '优先级没改成，稍后再试。'))
    return false
  } finally {
    savingId.value = null
  }
}

/* ── 键盘：Alt + ↑↓ 换列（同样落库），Alt + ←→ 在列内挪焦点 ───── */
function onKeydown(event: KeyboardEvent, schedule: ScheduleVO) {
  if (!event.altKey) return
  if (savingId.value !== null) return
  const current = toSchedulePriority(schedule.priority)
  if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
    const idx = SCHEDULE_PRIORITY_ORDER.indexOf(current)
    const next = SCHEDULE_PRIORITY_ORDER[idx + (event.key === 'ArrowDown' ? 1 : -1)]
    if (!next) return
    event.preventDefault()
    void moveTo(schedule.id, next)
  }
}

/** 重排后焦点落回同一张牌 */
function focusCard(id: number) {
  requestAnimationFrame(() => {
    document.querySelector<HTMLElement>(`[data-board-card="${id}"]`)?.focus()
  })
}

function onOpen(schedule: ScheduleVO) {
  emit('open', schedule)
}

/**
 * 卡片上只写一次日期：ScheduleChip 的「时间」列渲染的是时刻（09:30 / 全天），
 * 日期由这里补「周五」，两者合起来是「周五 09:30」。
 * 上一版这里用 formatDateTime 又打了一遍完整日期时间，卡片上就出现两行时间（t5 复查指出的重复）。
 */
function metaOf(s: ScheduleVO): string {
  // 后端不回填 startAt，日期只能从解析出来的 start 取（见 utils/schedule-time.ts）
  const moment = resolveScheduleMoment(s)
  if (moment) return formatWeekday(moment.start)
  // 排不进任何一天：看板仍按优先级列出它（这里不是日历格，不存在"画错日期"），但明确写「日期未定」
  warnUndated(s)
  return '日期未定'
}

/** 没有可确定日期的卡片：不进日历格，但在看板里要看得见并说清楚 */
function undated(id: number): boolean {
  const s = props.schedules.find((item) => item.id === id)
  return !!s && resolveScheduleMoment(s) === null
}
</script>

<template>
  <div class="board" :style="{ gridTemplateColumns: `repeat(${columnsCount}, minmax(0, 1fr))` }">
    <section
      v-for="col in columns"
      :key="col.priority"
      class="board__col"
      :class="{ 'is-drop-target': dropKey === keyOf(col.priority) && draggingId !== null }"
      :aria-label="`${col.label}优先级，${col.total} 张`"
      @dragover="onDragOver($event, col.priority)"
      @dragleave="onDragLeave(col.priority)"
      @drop="onDrop(col.priority)"
    >
      <header class="board__head">
        <span class="board__title">{{ col.label }}</span>
        <span class="board__count">{{ col.total }}</span>
        <span class="board__hint">{{ col.hint }}</span>
      </header>

      <ul class="board__list">
        <li
          v-for="item in col.items"
          :key="item.id"
          class="board__card"
          :class="{
            'is-dragging': draggingId === item.id,
            'is-saving': savingId === item.id,
            'is-drop-target': dropKey === keyOf(col.priority, item.id),
          }"
          :data-board-card="item.id"
          tabindex="0"
          role="button"
          :aria-label="`${item.name}，${col.label}优先级。Alt + 上下键把优先级往上或往下改一档`"
          :draggable="true"
          @dragstart="onDragStart($event, item)"
          @dragend="onDragEnd"
          @dragover="onDragOverCard($event, col.priority, item.id)"
          @dragleave="onDragLeave(col.priority, item.id)"
          @drop="onDrop(col.priority)"
          @keydown="onKeydown($event, item)"
          @click="onOpen(item)"
        >
          <ScheduleChip
            variant="card"
            :schedule="item"
            :selected="selectedId === item.id"
            :dragging="draggingId === item.id"
            :drop-target="dropKey === keyOf(col.priority, item.id)"
            @open="onOpen"
          />
          <p class="board__meta" :class="{ 'is-undated': undated(item.id) }">{{ metaOf(item) }}</p>
        </li>
      </ul>

      <p v-if="!col.items.length" class="board__empty">这一列空着</p>
    </section>

    <p class="board__note">
      拖到别的列就是在改优先级：松手即保存，失败会提示并留在原列。
      <span class="board__keys">键盘：Alt + 上下键把优先级往上或往下改一档。</span>
    </p>
  </div>
</template>

<style scoped lang="scss">
.board {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--density-gap);
  min-width: 0;
}

/* 列数走内联（父级按视口算），这里只写不随宽度变的部分 */
.board__col {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  min-width: 0;
  min-height: 264px;
  padding: var(--space-2);
  border-radius: var(--radius-lg);
  background: var(--color-surface-sunken);
  outline: 1px dashed transparent;
  outline-offset: -1px;
  transition:
    background-color var(--duration-fast) var(--ease-out),
    outline-color var(--duration-fast) var(--ease-out);
}

.board__col.is-drop-target {
  background: var(--color-surface);
  outline-color: var(--color-line-strong);
}

.board__head {
  display: flex;
  align-items: baseline;
  gap: var(--space-2);
  padding: var(--space-1) var(--space-2) 0;
  flex-wrap: wrap;
}

.board__title {
  font-size: var(--font-size-12);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.board__count {
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  font-variant-numeric: tabular-nums;
  color: var(--color-fg-secondary);
}

.board__hint {
  flex: 1 1 100%;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.board__list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  min-width: 0;
}

.board__card {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  border-radius: var(--radius-md);
  /* 卡里再套卡：外层只负责焦点与拖拽，视觉交给 chip */
  outline: none;
  cursor: grab;
  transition: outline-color var(--duration-fast) var(--ease-out);

  &:hover .chip--card {
    background: var(--color-surface-raised);
  }

  &.is-dragging {
    opacity: 0.6;
    cursor: grabbing;
  }

  /* 正在提交：光标如实变成「等」，这期间起拖会被拒 */
  &.is-saving {
    cursor: progress;
    opacity: 0.7;
  }

  &.is-drop-target .chip--card {
    outline: 1px dashed var(--color-focus-ring);
    outline-offset: -1px;
  }
}

.board__meta.is-undated {
  color: var(--color-fg-secondary);
}

.board__meta {
  margin: 0;
  padding: 0 calc(var(--space-3) + 3px);
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  font-variant-numeric: tabular-nums;
  color: var(--color-fg-secondary);
}

.board__empty {
  margin: 0;
  padding: var(--space-2);
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.board__keys {
  color: var(--color-fg-secondary);
}

.board__note {
  grid-column: 1 / -1;
  margin: 0;
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}
</style>
