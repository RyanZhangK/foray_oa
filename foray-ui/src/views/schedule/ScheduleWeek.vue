<script setup lang="ts">
/**
 * 周历视图
 *
 * 七天列 + 一条时间轴（6:00–24:00，只排真实会面的时段，凌晨不占屏）。
 * 时间段的块按分钟定位，宽度按"同一时刻的重叠数"切分（冲突一眼看得出来）；
 * 末尾小时按 44px 一行算（每分钟 2px），块的最小高度 1 行、时间文字才放得下。
 * 时间点（type 1 / 纯日期）不进时间轴，放进每列的「全天」行。
 *
 * 行高与栅格：整列 = 18 行 × 44px；块在 4px 栅格上取整（分钟 × 2 → 4px 的倍数）。
 */
import { computed } from 'vue'
import type { ScheduleVO } from '@/api/schedule'
import ScheduleChip from './ScheduleChip.vue'
import { addDays, formatTime, formatWeekday, toISODate } from '@/utils/format'
import { compareSegments, scheduleSpan, segmentsInRange, type DaySegment } from './range'

const props = defineProps<{
  /** 本周一 */
  weekStart: Date
  schedules: ScheduleVO[]
  todayIso: string
  selectedId?: number | null
  /** 视口宽度：<768 时七列横排只剩几十像素，改成横向可划 + 每列最小宽度 */
  viewportWidth: number
}>()

const emit = defineEmits<{ open: [schedule: ScheduleVO] }>()

/** 时间轴：6:00 – 24:00，每小时 44px（= 行高节拍） */
const AXIS_START_HOUR = 6
const AXIS_END_HOUR = 24
const PX_PER_MINUTE = 44 / 60

/** 块的左偏移与宽度（按同一时刻的重叠数分列） */
interface Block extends DaySegment {
  top: number
  height: number
  left: number
  width: number
}

const weekDays = computed(() =>
  Array.from({ length: 7 }, (_, i) => {
    const d = addDays(props.weekStart, i)
    return { date: d, iso: toISODate(d) }
  }),
)

const rangeStart = computed(() => weekDays.value[0]?.iso ?? '')
const rangeEnd = computed(() => {
  const last = addDays(props.weekStart, 7)
  return toISODate(last)
})

const segments = computed(() => segmentsInRange(props.schedules, rangeStart.value, rangeEnd.value))

const hours = computed(() =>
  Array.from({ length: AXIS_END_HOUR - AXIS_START_HOUR }, (_, i) => AXIS_START_HOUR + i),
)

function topFor(minute: number): number {
  const snapped = Math.round(((minute - AXIS_START_HOUR * 60) * PX_PER_MINUTE) / 4) * 4
  return Math.max(0, snapped)
}

const columns = computed(() =>
  weekDays.value.map((day) => {
    const list = segments.value.filter((s) => s.date === day.iso)
    // 时间点是「某一刻」：排进全天行做标记，不在时间轴上竖起一根看不见的细线
    const allDay = list.filter((s) => s.isAllDay || s.isPoint).sort(compareSegments)
    // 已取消的段不占时间轴的位置（它不真正占时间），留在「全天」行里可辨认
    const timed = list.filter((s) => !s.isAllDay && !s.isPoint && s.schedule.status !== 2)

    // 重叠分列：先按开始时刻排好，再统一算「同一时刻最多几段并行」，
    // 不能用「已排到第几列」当总数 —— 那样第二段起会被压在 100% 宽度里，整列看起来像一整块色。
    const sorted = timed.sort(compareSegments)
    const bounds = [...new Set(sorted.flatMap((s) => [s.startMinute ?? 0, s.endMinute ?? 0]))].sort(
      (a, b) => a - b,
    )
    let lanes = 1
    for (let i = 0; i < bounds.length - 1; i += 1) {
      const from = bounds[i] ?? 0
      const to = bounds[i + 1] ?? from
      const active = sorted.filter((s) => (s.startMinute ?? 0) < to && (s.endMinute ?? 0) > from).length
      lanes = Math.max(lanes, active)
    }

    const placed: Block[] = []
    const laneEnds: number[] = []
    for (const seg of sorted) {
      const start = Math.max(seg.startMinute ?? 0, AXIS_START_HOUR * 60)
      const end = Math.min(seg.endMinute ?? start, AXIS_END_HOUR * 60)
      if (end <= start) continue
      let lane = 0
      while (lane < laneEnds.length && (laneEnds[lane] ?? 0) > start) lane += 1
      laneEnds[lane] = end
      const top = topFor(start)
      const height = Math.max(20, topFor(end) - top)
      placed.push({
        ...seg,
        top,
        height,
        left: (lane / lanes) * 100,
        width: 100 / lanes,
      })
    }
    return { ...day, allDay, timed: placed }
  }),
)

const todayColumn = computed(() => columns.value.find((c) => c.iso === props.todayIso))
/** 当前时刻的「现在」线（只在今天这一列、且当前时刻在轴内时出现） */
const nowLine = computed(() => {
  if (!todayColumn.value) return null
  const now = new Date()
  const minute = now.getHours() * 60 + now.getMinutes()
  if (minute < AXIS_START_HOUR * 60 || minute > AXIS_END_HOUR * 60) return null
  return { top: topFor(minute), label: formatTime(now) }
})

const axisHeight = computed(() => (AXIS_END_HOUR - AXIS_START_HOUR) * 44)

/** 时段块上的文字。时刻取自解析后的起止（startAt 恒为 null，不能用它直接格式化） */
function blockTime(seg: DaySegment): string {
  const span = scheduleSpan(seg.schedule)
  if (!span) return ''
  const start = formatTime(span.start)
  const end = span.end.getTime() > span.start.getTime() ? formatTime(span.end) : ''
  if (end && seg.position === 'single') return `${start}–${end}`
  if (seg.position === 'start') return `${start} 起`
  if (seg.position === 'end') return `到 ${end}`
  return start
}

/** 时间点（标记态）只要「09:30」 */
function pointTime(seg: DaySegment): string {
  const span = scheduleSpan(seg.schedule)
  return span ? formatTime(span.start) : ''
}

function onOpen(schedule: ScheduleVO) {
  emit('open', schedule)
}
</script>

<template>
  <div
    class="week"
    :class="{ 'week--narrow': viewportWidth < 768 }"
    :style="{
      '--axis-height': `${axisHeight}px`,
      gridTemplateColumns: viewportWidth < 768 ? `40px repeat(7, 112px)` : undefined,
    }"
  >
    <div class="week__head">
      <div class="week__gutter" aria-hidden="true" />
      <div
        v-for="day in columns"
        :key="day.iso"
        class="week__day-head"
        :class="{ 'is-today': day.iso === todayIso }"
      >
        <span class="week__weekday">{{ formatWeekday(day.date) }}</span>
        <span class="week__date">{{ day.date.getMonth() + 1 }}/{{ day.date.getDate() }}</span>
      </div>
    </div>

    <div class="week__allday">
      <div class="week__gutter week__gutter--label">全天</div>
      <div v-for="day in columns" :key="day.iso" class="week__allday-cell">
        <ScheduleChip
          v-for="seg in day.allDay"
          :key="seg.schedule.id"
          variant="bar"
          :schedule="seg.schedule"
          :position="seg.position"
          :time-text="seg.isPoint && !seg.isAllDay ? pointTime(seg) : ''"
          :selected="selectedId === seg.schedule.id"
          @open="onOpen"
        />
        <span v-if="!day.allDay.length" class="week__allday-empty">—</span>
      </div>
    </div>

    <div class="week__body">
      <div class="week__axis">
        <div v-for="h in hours" :key="h" class="week__hour">
          <span class="week__hour-label">{{ String(h).padStart(2, '0') }}</span>
        </div>
      </div>

      <div
        v-for="day in columns"
        :key="day.iso"
        class="week__col"
        :class="{ 'is-today': day.iso === todayIso }"
      >
        <div v-for="h in hours" :key="h" class="week__grid-line" />
        <div v-if="nowLine && day.iso === todayIso" class="week__now" :style="{ top: `${nowLine.top}px` }">
          <span class="week__now-label">{{ nowLine.label }}</span>
        </div>
        <ScheduleChip
          v-for="block in day.timed"
          :key="`${block.schedule.id}-${block.date}`"
          variant="block"
          class="week__block"
          :style="{
            top: `${block.top}px`,
            height: `${block.height}px`,
            left: `calc(${block.left}% + 2px)`,
            width: `calc(${block.width}% - 4px)`,
          }"
          :schedule="block.schedule"
          :position="block.position"
          :time-text="blockTime(block)"
          :selected="selectedId === block.schedule.id"
          @open="onOpen"
        />
      </div>
    </div>
  </div>
</template>

<style scoped lang="scss">
.week {
  display: flex;
  flex-direction: column;
  background: var(--color-surface);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-lg);
  overflow: hidden;
}

/* 7 天 + 左侧 56px 时刻沟，列宽用 minmax(0,1fr) 保证不撑破容器 */
.week__head,
.week__allday,
.week__body {
  display: grid;
  grid-template-columns: 56px repeat(7, minmax(0, 1fr));
}

/* 窄屏：列宽由内联样式给出，这里只让容器可以横向划动 */
.week--narrow {
  overflow-x: auto;
  overflow-y: hidden;
}

.week__head {
  border-bottom: 1px solid var(--color-line);
}

.week__day-head {
  display: flex;
  align-items: baseline;
  gap: var(--space-2);
  padding: var(--space-2) var(--space-3);
  min-width: 0;
  border-left: 1px solid var(--color-line);
}

.week__weekday {
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

.week__date {
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  font-variant-numeric: tabular-nums;
  color: var(--color-fg-secondary);
}

.is-today .week__weekday {
  color: var(--color-fg);
  font-weight: var(--font-weight-medium);
}

.week__allday {
  border-bottom: 1px solid var(--color-line);
}

.week__gutter {
  padding: var(--space-2) var(--space-2) var(--space-2) 0;
}

.week__gutter--label {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
  text-align: right;
}

.week__allday-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  padding: var(--space-1);
  border-left: 1px solid var(--color-line);
}

.week__allday-empty {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
  padding-left: var(--space-2);
}

.week__body {
  position: relative;
  height: var(--axis-height);
}

.week__axis {
  position: relative;
  border-right: 1px solid var(--color-line);
}

.week__hour {
  height: 44px;
  position: relative;
}

.week__hour-label {
  position: absolute;
  top: -6px;
  right: var(--space-2);
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  font-variant-numeric: tabular-nums;
  color: var(--color-fg-secondary);
}

.week__col {
  position: relative;
  border-left: 1px solid var(--color-line);
  min-width: 0;
}

/* 今天整列提一档明度：一眼找到自己在哪儿，不用第二条竖线 */
.week__col.is-today {
  background: var(--color-hover);
}

.week__grid-line {
  height: 44px;
  border-top: 1px solid var(--color-line);
  opacity: 0.55;
}

.week__block {
  position: absolute;
  z-index: 1;
}

.week__now {
  position: absolute;
  left: 0;
  right: 0;
  height: 0;
  border-top: 1px solid var(--color-state-progress);
  pointer-events: none;
}

.week__now-label {
  position: absolute;
  left: 0;
  top: -14px;
  padding: 0 4px;
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  color: var(--color-on-surface-progress);
}
</style>
