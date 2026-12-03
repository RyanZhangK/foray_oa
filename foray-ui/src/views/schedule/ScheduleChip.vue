<script setup lang="ts">
/**
 * ScheduleChip —— 日历里的一枚日程（月历贯穿条 / 周历时段块 / 看板卡片共用一个壳）
 *
 * 形态规则（design-brief R2 / R4）：
 *   - 色相只来自状态：已取消 = 灰且划掉；其它状态只在左侧给一个 3px 信号条，不整块染色。
 *   - 优先级不让颜色承担：紧急/高在文字前给一个小点，普通/低不加。
 *   - 靠明度分层：默认 --color-surface-raised，hover 再亮一档；今日/选中不额外染色。
 *   - 贯穿条：跨天时首段圆左、末段圆右、中间段平头，视觉上连成一条。
 */
import { computed } from 'vue'
import type { ScheduleVO } from '@/api/schedule'
import { TONE_SIGNAL_VAR, scheduleToneOf, type StatusTone } from '@/components/ds'
import { isAllDaySchedule, isPointSchedule, minuteOfDay, scheduleSpan } from './range'

const props = withDefaults(
  defineProps<{
    schedule: ScheduleVO
    /** 形态：bar 月历贯穿条 / block 周历时段 / card 看板卡 / row 列表行 */
    variant?: 'bar' | 'block' | 'card' | 'row'
    /** 在所属列里的位置（贯穿条两端圆角） */
    position?: 'start' | 'middle' | 'end' | 'single'
    /** 时间文字（调用方按语境给：09:30 / 09:30–12:00 / 全天） */
    timeText?: string
    /** 是否已选中 */
    selected?: boolean
    /** 是否正在被拖动（看板） */
    dragging?: boolean
    /** 拖放到此（看板） */
    dropTarget?: boolean
  }>(),
  {
    variant: 'bar',
    position: 'single',
    timeText: '',
    selected: false,
    dragging: false,
    dropTarget: false,
  },
)

const emit = defineEmits<{ open: [schedule: ScheduleVO] }>()

const tone = computed<StatusTone>(() => scheduleToneOf(props.schedule).tone)
const cancelled = computed(() => tone.value === 'neutral' && props.schedule.status === 2)
const urgent = computed(() => {
  const p = (props.schedule.priority ?? 'NORMAL').toUpperCase()
  return p === 'URGENT' || p === 'HIGH'
})
const isPoint = computed(() => isPointSchedule(props.schedule))
const isAllDay = computed(() => isAllDaySchedule(props.schedule))

const accentStyle = computed(() => ({ backgroundColor: TONE_SIGNAL_VAR[tone.value] }))

/** 时间点没给时间文字时，自己补一个「09:30」 */
const resolvedTime = computed(() => {
  if (props.timeText) return props.timeText
  if (isAllDay.value) return '全天'
  if (isPoint.value) {
    const span = scheduleSpan(props.schedule)
    if (!span) return ''
    const m = minuteOfDay(span.start)
    const hh = String(Math.floor(m / 60)).padStart(2, '0')
    const mm = String(m % 60).padStart(2, '0')
    return `${hh}:${mm}`
  }
  return ''
})

function onActivate() {
  emit('open', props.schedule)
}
</script>

<template>
  <component
    :is="variant === 'row' ? 'div' : 'button'"
    v-bind="variant === 'row' ? {} : { type: 'button' }"
    class="chip"
    :class="[
      `chip--${variant}`,
      `chip--${position}`,
      { 'is-cancelled': cancelled, 'is-urgent': urgent, 'is-selected': selected },
      { 'is-dragging': dragging, 'is-drop-target': dropTarget },
    ]"
    :data-schedule-id="schedule.id"
    :data-tone="tone"
    :aria-current="selected ? 'true' : undefined"
    :title="`${schedule.name}${schedule.description ? `：${schedule.description}` : ''}`"
    @click="onActivate"
  >
    <span class="chip__accent" :style="accentStyle" aria-hidden="true" />
    <span class="chip__body">
      <span class="chip__name">{{ schedule.name }}</span>
      <span v-if="resolvedTime" class="chip__time">{{ resolvedTime }}</span>
    </span>
  </component>
</template>

<style scoped lang="scss">
.chip {
  position: relative;
  display: flex;
  align-items: stretch;
  gap: 0;
  width: 100%;
  min-width: 0;
  padding: 0;
  border: 0;
  border-radius: var(--radius-sm);
  background: var(--color-surface-raised);
  color: var(--color-fg);
  font-family: var(--font-sans);
  font-size: var(--font-size-11);
  line-height: var(--line-height-ui);
  text-align: left;
  cursor: pointer;
  overflow: hidden;
  transition:
    background-color var(--duration-fast) var(--ease-out),
    outline-color var(--duration-fast) var(--ease-out);

  &:hover {
    background: var(--color-active);
  }

  &.is-cancelled {
    color: var(--color-fg-secondary);

    .chip__name {
      text-decoration: line-through;
      text-decoration-thickness: 1px;
    }
  }

  &.is-selected {
    background: var(--color-active);
  }

  &.is-dragging {
    background: var(--color-surface-raised);
    outline: 1px dashed var(--color-line-strong);
    outline-offset: -1px;
    opacity: 0.6;
  }

  &.is-drop-target {
    background: var(--color-surface-raised);
    outline: 1px dashed var(--color-focus-ring);
    outline-offset: -1px;
  }
}

/* 左侧 3px 状态信号条：色相只用来标状态，不铺满整块 */
.chip__accent {
  flex: none;
  width: 3px;
  align-self: stretch;
}

.chip__body {
  display: flex;
  flex-direction: column;
  gap: 0;
  min-width: 0;
  flex: 1 1 auto;
  padding: 1px var(--space-2) 1px 6px;
}

.chip__name {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.chip__time {
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  font-variant-numeric: tabular-nums;
  letter-spacing: var(--letter-spacing-mono);
  color: var(--color-fg-secondary);
  white-space: nowrap;
}

.is-cancelled .chip__time {
  color: var(--color-fg-secondary);
}

/* 时间点（标记态）：色点 + 名称 + 时刻，时刻跟随名称，不再掉在同一段的左下角 */
/* 标记态在月历与周历里用 bar（无条、只有色点 + 名称）+ marker 前缀类 */
.chip--bar {
  .chip__body {
    display: inline-flex;
    align-items: baseline;
    gap: var(--space-2);
    min-width: 0;
  }

  .chip__time {
    margin-left: 0;
    flex: none;
  }
}

/* 紧急/高：文字前的小圆点（不换颜色，不换底色） */
.is-urgent .chip__name::before {
  content: '';
  display: inline-block;
  width: 4px;
  height: 4px;
  margin-right: 4px;
  border-radius: var(--radius-pill);
  background: currentColor;
  vertical-align: middle;
}

/* ── 月历贯穿条：单行 20px，按 position 决定两端圆角 ─────────────── */
.chip--bar {
  height: 20px;
  border-radius: 0;
  padding-left: 8px;

  /* 月历格里只剩几十像素，信号条浮在左侧、不占文字宽度 */
  .chip__accent {
    position: absolute;
    left: 0;
    top: 0;
    bottom: 0;
  }

  .chip__body {
    flex-direction: row;
    align-items: center;
    gap: var(--space-2);
    padding-right: var(--space-1);
  }

  .chip__name {
    flex: 1 1 auto;
  }

  .chip__time {
    flex: none;
  }
}

.chip--bar.chip--single,
.chip--bar.chip--start {
  border-top-left-radius: var(--radius-sm);
  border-bottom-left-radius: var(--radius-sm);
}

.chip--bar.chip--single,
.chip--bar.chip--end {
  border-top-right-radius: var(--radius-sm);
  border-bottom-right-radius: var(--radius-sm);
}

/* 中间段不要信号条，否则一条贯穿条上会冒出三段色 */
.chip--bar.chip--middle .chip__accent,
.chip--bar.chip--end .chip__accent {
  background-color: transparent !important;
}

/* ── 周历时段块 ───────────────────────────────────────────────────── */
.chip--block {
  height: 100%;
  align-items: flex-start;

  .chip__body {
    padding-top: 2px;
    gap: 1px;
  }
}

/* ── 看板卡 ───────────────────────────────────────────────────────── */
.chip--card {
  flex-direction: column;
  padding: var(--space-2) var(--space-3) var(--space-2) calc(var(--space-3) + 3px);
  gap: 2px;
  background: var(--color-surface);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-md);

  &:hover {
    background: var(--color-surface-raised);
  }

  .chip__accent {
    position: absolute;
    left: 0;
    top: 0;
    bottom: 0;
    width: 3px;
  }

  .chip__body {
    padding: 0;
    gap: 2px;
  }

  .chip__name {
    white-space: normal;
    font-size: var(--font-size-13);
    line-height: var(--line-height-ui);
    overflow-wrap: anywhere;
  }
}

/* ── 列表行（抽屉里没用；给其它页可选） ───────────────────────────── */
.chip--row {
  cursor: default;
  min-height: 40px;
  background: var(--color-surface-raised);
  border-radius: var(--radius-sm);
  font-size: var(--font-size-13);

  .chip__accent {
    border-top-left-radius: var(--radius-sm);
    border-bottom-left-radius: var(--radius-sm);
  }

  .chip__body {
    flex-direction: row;
    align-items: baseline;
    gap: var(--space-3);
  }

  /* 清单行里名称与时刻并排：时刻跟着名称走，别让它掉到下一行的左下角 */
  .chip__name {
    min-width: 0;
  }

  .chip__time {
    margin-left: auto;
    flex: none;
  }

  &:hover {
    background: var(--color-hover);
  }
}
</style>
