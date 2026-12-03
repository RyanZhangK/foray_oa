<script setup lang="ts">
/**
 * 月历视图
 *
 * 两种形态分开画，别混成一种：
 *   - 时间点（type 1）：画成**标记** —— [色点] 名称 + 时刻，无条；纯日期节点只有名称。
 *   - 时间段（type 2）：画成**贯穿条** —— 跨天时在每一天各画一段：首段圆左、末段圆右、
 *     中间段平头，几天的条在同一行位次上首尾相接，看起来就是一条。
 *
 * 行位次（lane）：同一行里互不重叠的条共用一条 lane，跨天的条在它覆盖的每一天都占住这条 lane，
 * 保证不会叠在一起。每格最多 MAX_LANES 行，剩下的折成「还有 N 个」。
 */
import { computed } from 'vue'
import type { ScheduleVO } from '@/api/schedule'
import ScheduleChip from './ScheduleChip.vue'
import {
  compareSegments,
  isAllDaySchedule,
  monthGrid,
  scheduleSpan,
  segmentsInRange,
  toISO,
  type DaySegment,
} from './range'
import { formatTime, formatWeekday } from '@/utils/format'

const props = defineProps<{
  /** 月份锚点（任意落在该月的日期） */
  month: Date
  schedules: ScheduleVO[]
  todayIso: string
  selectedId?: number | null
  /** 视口宽度（父级量好传进来）：窄屏换单列清单，7 列月历在 390px 下只剩省略号 */
  viewportWidth: number
}>()

const emit = defineEmits<{ open: [schedule: ScheduleVO]; more: [iso: string] }>()

/** 每格最多排几行；多出来的折叠成「还有 N 个」 */
const MAX_LANES = 3

const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']

const grid = computed(() => monthGrid(props.month))
const rangeStartIso = computed(() => grid.value[0]?.iso ?? '')
const rangeEndIso = computed(() => {
  const last = grid.value[grid.value.length - 1]?.date
  if (!last) return ''
  const d = new Date(last)
  d.setDate(d.getDate() + 1)
  return toISO(d)
})

const segments = computed(() => segmentsInRange(props.schedules, rangeStartIso.value, rangeEndIso.value))

interface Placed {
  seg: DaySegment
  timeText: string
}

/** 贪心分 lane：逐日把当天的片段按顺序塞进第一个空着的 lane，塞满 MAX_LANES 就折叠 */
const laneOf = computed(() => {
  const lanes = new Map<string, number>()
  const extra = new Map<string, number>()
  const timeText = new Map<DaySegment, string>()
  /** 每条日程整月只占一条 lane：跨周的集训在每一周都落在同一行位次，不跟别的条抢位置 */
  const laneBySchedule = new Map<number, number>()

  const byDate = new Map<string, DaySegment[]>()
  for (const seg of segments.value) {
    const list = byDate.get(seg.date)
    if (list) list.push(seg)
    else byDate.set(seg.date, [seg])
  }

  const taken = new Map<string, Set<number>>()
  const order = [...segments.value].sort((a, b) => a.date.localeCompare(b.date) || compareSegments(a, b))

  for (const seg of order) {
    const usedForDate = (iso: string) => {
      const set = taken.get(iso) ?? new Set<number>()
      taken.set(iso, set)
      return set
    }
    const pinned = laneBySchedule.get(seg.schedule.id)
    let lane = pinned ?? 0
    while (lane < MAX_LANES && usedForDate(seg.date).has(lane)) lane += 1
    if (pinned === undefined && lane < MAX_LANES) laneBySchedule.set(seg.schedule.id, lane)
    if (lane >= MAX_LANES) {
      extra.set(seg.date, (extra.get(seg.date) ?? 0) + 1)
      continue
    }
    // 同一日程的后续片段（跨天）必须跟着同一条 lane 走，条才接得上
    const laterSegments = order.filter((s) => s.schedule.id === seg.schedule.id && s.date >= seg.date)
    for (const s of laterSegments) usedForDate(s.date).add(lane)
    lanes.set(`${seg.schedule.id}@${seg.date}`, lane)
    timeText.set(seg, timeTextOf(seg))
  }
  return { lanes, extra, timeText }
})

const cells = computed(() =>
  grid.value.map((cell) => {
    const list = (segments.value.filter((s) => s.date === cell.iso) ?? []).sort(compareSegments)
    const placed: (Placed | null)[] = Array.from({ length: MAX_LANES }, () => null)
    for (const seg of list) {
      const lane = laneOf.value.lanes.get(`${seg.schedule.id}@${seg.date}`)
      if (lane === undefined || placed[lane]) continue
      placed[lane] = { seg, timeText: laneOf.value.timeText.get(seg) ?? '' }
    }
    return {
      iso: cell.iso,
      date: cell.date,
      inMonth: cell.inMonth,
      isToday: cell.iso === props.todayIso,
      lanes: placed.filter((p): p is Placed => !!p),
      hiddenCount: laneOf.value.extra.get(cell.iso) ?? 0,
    }
  }),
)

/** 月历格里条目的时刻文字。时刻取自解析后的起止（后端 startAt 恒为 null，不能直接格式化它） */
function timeTextOf(seg: DaySegment): string {
  const s = seg.schedule
  if (isAllDaySchedule(s)) return ''
  const span = scheduleSpan(s)
  if (!span) return ''
  const start = formatTime(span.start)
  if (seg.isPoint) return start
  const end = formatTime(span.end)
  if (seg.position === 'start') return `${start} 起`
  if (seg.position === 'end') return `到 ${end}`
  if (seg.position === 'middle') return ''
  return `${start}–${end}`
}

const weeks = computed(() =>
  [0, 1, 2, 3, 4, 5].map((i) => {
    const row = cells.value.slice(i * 7, i * 7 + 7)
    // 整行都在上个月/下个月：整行降明度，不看日期也知道这不是本月
    const flag = row.every((c) => !c.inMonth) ? 'month--out' : ''
    return { cells: row, flag }
  }),
)

/** 窄屏（<768）：7 列挤成省略号，改成「日期 + 条目」的单列清单，只留本月有内容的日期 */
const narrow = computed(() => props.viewportWidth < 768)

const agenda = computed(() => {
  return cells.value
    .filter((cell) => cell.inMonth && cell.lanes.length > 0)
    .map((cell) => ({
      iso: cell.iso,
      date: cell.date,
      isToday: cell.isToday,
      items: cell.lanes,
      hiddenCount: cell.hiddenCount,
    }))
})

function onOpen(schedule: ScheduleVO) {
  emit('open', schedule)
}
</script>

<template>
  <section
    v-if="narrow"
    class="agenda"
    :aria-label="`${month.getFullYear()}年${month.getMonth() + 1}月的日程清单`"
  >
    <article v-for="day in agenda" :key="day.iso" class="agenda__day">
      <header class="agenda__head">
        <span class="agenda__date" :class="{ 'is-today': day.isToday }">
          {{ formatWeekday(day.date) }} {{ day.date.getMonth() + 1 }}/{{ day.date.getDate() }}
        </span>
        <span v-if="day.isToday" class="agenda__today">今天</span>
      </header>
      <ul class="agenda__list">
        <li v-for="item in day.items" :key="`${item.seg.schedule.id}-${item.seg.date}`" class="agenda__row">
          <ScheduleChip
            variant="row"
            :schedule="item.seg.schedule"
            :position="item.seg.position"
            :time-text="item.timeText"
            :selected="selectedId === item.seg.schedule.id"
            @open="onOpen"
          />
        </li>
      </ul>
      <p v-if="day.hiddenCount > 0" class="agenda__more">这一天还有 {{ day.hiddenCount }} 条没排进来。</p>
    </article>
    <p v-if="!agenda.length" class="agenda__empty">这个月还没有日程。</p>
  </section>

  <div v-else class="month" role="grid" :aria-label="`${month.getFullYear()}年${month.getMonth() + 1}月日程`">
    <div class="month__row month__row--head" role="row">
      <div v-for="w in weekdays" :key="w" class="month__weekday" role="columnheader">{{ w }}</div>
    </div>

    <div v-for="(week, weekIndex) in weeks" :key="weekIndex" class="month__row" role="row" :class="week.flag">
      <div
        v-for="cell in week.cells"
        :key="cell.iso"
        class="month__cell"
        :class="{ 'is-out': !cell.inMonth, 'is-today': cell.isToday }"
        role="gridcell"
        :aria-label="`${cell.date.getMonth() + 1}月${cell.date.getDate()}日`"
      >
        <header class="month__date">
          <span class="month__day">{{ cell.date.getDate() }}</span>
          <span v-if="cell.isToday" class="month__today">今天</span>
          <button
            v-else-if="cell.hiddenCount > 0"
            type="button"
            class="month__more"
            @click="emit('more', cell.iso)"
          >
            还有 {{ cell.hiddenCount }} 个
          </button>
        </header>

        <ul v-if="cell.lanes.length" class="month__lanes">
          <!--
            只渲染有内容的 lane（v-if 剪空节点）：lane 位次由 laneBySchedule 固定，
            「第几条」不代表「空着第几格」——空 lane 一旦渲染出来，每格都会被撑到 MAX_LANES 行。
          -->
          <li v-for="(placed, lane) in cell.lanes" :key="lane" class="month__lane">
            <ScheduleChip
              variant="bar"
              :class="{ month__marker: placed.seg.isPoint }"
              :schedule="placed.seg.schedule"
              :position="placed.seg.position"
              :time-text="placed.timeText"
              :selected="selectedId === placed.seg.schedule.id"
              @open="onOpen"
            />
          </li>
        </ul>
      </div>
    </div>
  </div>
</template>

<style scoped lang="scss">
.month {
  display: flex;
  flex-direction: column;
  background: var(--color-surface);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-lg);
  overflow: hidden;
}

.month__row {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  /* 1px 分隔靠底色的缝，不画线框 */
  gap: 1px;
  background: var(--color-line);

  & + & {
    border-top: 1px solid var(--color-line);
  }
}

.month__row--head {
  background: var(--color-surface);
}

.month__weekday {
  padding: var(--space-2) var(--space-3);
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
  background: var(--color-surface);
}

.month__cell {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  min-width: 0;
  /*
   * 格高跟着内容走：日期行 18 + 实际渲染出来的 lane（模板用 v-if 剪掉了空 lane，
   * 所以没有日程的格子只剩日期行，自然矮一截，不再被 MAX_LANES×20 撑成统一高度）。
   * min-height 56 是给空格的兜底，不是每格的实际高度。
   */
  min-height: 56px;
  padding: var(--space-2) var(--space-2) var(--space-3);
  background: var(--color-surface);
}

.month__cell.is-out {
  background: var(--color-surface-sunken);

  /*
   * 非本月只做两层差：底色换 sunken + 内容降到次级（日期用 disabled 档 ≈4.9:1，日程条走次级 12px）。
   * 这里**不要**再叠 opacity —— 和 .month--out 的 sunken 叠起来会把日期压到几乎看不见。
   */
  .month__day {
    color: var(--color-fg-disabled);
  }

  .chip {
    opacity: 0.72;
  }
}

.month--out .month__cell {
  background: var(--color-surface-sunken);
}

.month--out .month__day {
  color: var(--color-fg-secondary);
}

.month__date {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-2);
  min-width: 0;
  overflow: hidden;
  min-height: 18px;
}

.month__day {
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  font-variant-numeric: tabular-nums;
  /* 日期是编号：两位数字一个整体，不许逐字竖排（窄格里自然断行会把「14」拆成两行） */
  white-space: nowrap;
  flex: none;
  color: var(--color-fg-secondary);
}

.is-today .month__day {
  color: var(--color-fg);
  font-weight: var(--font-weight-medium);
}

.month__today {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.month__more {
  padding: 0;
  border: 0;
  background: transparent;
  font-family: var(--font-sans);
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
  cursor: pointer;

  &:hover {
    color: var(--color-fg-secondary);
  }
}

.month__lanes {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.month__lane {
  height: 20px;
  /* 贯穿条在相邻格里首尾相接：行高固定，条高固定，不留缝 */
  min-width: 0;
  /* 左右各让出 2px，让上一格末段与下一格首段之间留出一条格缝 */
  margin: 0 -2px;
}

.month__marker {
  background: transparent;

  &:hover {
    background: var(--color-hover);
  }
}
/* 窄屏清单：每行 44px 节拍，日期用 mono，条目复用 row 形态的 chip */
.agenda {
  display: flex;
  flex-direction: column;
  background: var(--color-surface);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-lg);
  overflow: hidden;
}

.agenda__day {
  padding: var(--space-3) var(--space-4);
  border-bottom: 1px solid var(--color-line);

  &:last-child {
    border-bottom: none;
  }
}

.agenda__head {
  display: flex;
  align-items: baseline;
  gap: var(--space-2);
  margin-bottom: var(--space-2);
}

.agenda__date {
  font-family: var(--font-mono);
  font-size: var(--font-size-12);
  font-variant-numeric: tabular-nums;
  color: var(--color-fg-secondary);
}

.agenda__date.is-today {
  color: var(--color-fg);
}

.agenda__today {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.agenda__list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
}

.agenda__row {
  min-height: 44px;
  display: flex;
  align-items: stretch;
}

.agenda__more,
.agenda__empty {
  margin: var(--space-2) 0 0;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.agenda__empty {
  padding: var(--space-6);
  text-align: center;
}
</style>
