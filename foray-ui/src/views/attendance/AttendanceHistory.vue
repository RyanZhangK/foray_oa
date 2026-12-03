<script setup lang="ts">
/**
 * 周结算历史：版本号 + 结算时间 + 只追加提示
 *
 * 语义来自后端（ForayAttendanceWeekController 注释）：
 *   - 结算是「追加版本」不是覆盖：指纹没变不涨版本，变了一次就留一条；
 *   - 界面上永远只看最新版本（week 对象本身就是最新），历史版本只用来追溯"为什么这一周是这个数"。
 * 所以这里刻意做成一条时间线，而不是可编辑的表格 —— 快照不可改。
 */
import { computed } from 'vue'
import { DsEmptyState, DsStatusTag, TONE_TEXT_VAR } from '@/components/ds'
import { SETTLEMENT_SOURCE_LABEL, type AttendanceWeekVO } from '@/api/attendance'
import { formatDateTime, formatSpan } from '@/utils/format'
import { isMet, requiredMinutes, weekMinutes } from './helpers'

const props = withDefaults(
  defineProps<{
    /** 追溯到的历史快照（由近到远排好） */
    versions: AttendanceWeekVO[]
    loading?: boolean
  }>(),
  { loading: false },
)

/** 只要出现过跳版本，就说明有一周的打卡在结算后补录过 */
const hasGap = computed(() => {
  const seen = new Set<number>()
  for (const v of props.versions) {
    const version = v.calculationVersion ?? 1
    if (seen.has(version)) return true
    seen.add(version)
  }
  return false
})

function weekLabel(week: AttendanceWeekVO): string {
  return `${week.weekStartDate.slice(5).replace('-', '/')} — ${week.weekEndDate.slice(5).replace('-', '/')}`
}

function rowTone(week: AttendanceWeekVO) {
  return isMet(week) ? { tone: 'ok' as const, label: '达标' } : { tone: 'fault' as const, label: '未达标' }
}

function rowStyle(week: AttendanceWeekVO) {
  return { color: TONE_TEXT_VAR[isMet(week) ? 'ok' : 'fault'] }
}
</script>

<template>
  <section class="history" aria-labelledby="history-title">
    <header class="history__head">
      <h2 id="history-title" class="history__title">周结算历史</h2>
      <p class="history__sub">快照只追加、不修改：每次结算如果打卡有变化，就留一条新版本。</p>
    </header>

    <ol v-if="versions.length" class="timeline" aria-label="最近的周结算版本">
      <li v-for="(version, index) in versions" :key="version.summaryId ?? index" class="timeline__row">
        <span class="timeline__dot" :class="{ 'is-latest': index === 0 }" aria-hidden="true" />
        <div class="timeline__body">
          <div class="timeline__line">
            <span class="timeline__week">{{ weekLabel(version) }}</span>
            <span class="timeline__version">版本 {{ version.calculationVersion ?? 1 }}</span>
            <DsStatusTag :tone="rowTone(version).tone" :label="rowTone(version).label" size="sm" />
          </div>
          <div class="timeline__meta">
            <span>
              {{ formatSpan(weekMinutes(version)) }} /
              {{ formatSpan(requiredMinutes(version)) }}
            </span>
            <span class="timeline__diff" :style="rowStyle(version)">
              {{
                isMet(version)
                  ? '达标'
                  : `少了 ${formatSpan(requiredMinutes(version) - weekMinutes(version))}`
              }}
            </span>
            <span>{{
              version.settledAt ? `结算于 ${formatDateTime(version.settledAt)}` : '结算时间未记录'
            }}</span>
            <span>{{ SETTLEMENT_SOURCE_LABEL[version.settlementSource ?? 1] }}</span>
          </div>
        </div>
      </li>
    </ol>

    <DsEmptyState
      v-else
      variant="inline"
      icon="clock"
      title="还没有周结算记录。"
      description="第一份快照会在周日 23:59 生成；之后每次重算如果数字有变化，就会多一个版本。"
    />

    <p v-if="hasGap" class="history__note">
      有重复的版本号：那一周的打卡在结算后没有变动，按设计不再新增版本。数字对不上时，以最新版本为准。
    </p>
  </section>
</template>

<style scoped lang="scss">
.history {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
  padding: var(--space-5);
  border-radius: var(--radius-lg);
  border: 1px solid var(--color-line);
  background: var(--color-surface);
  min-width: 0;
}

.history__head {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.history__title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  line-height: var(--line-height-tight);
  letter-spacing: var(--letter-spacing-tight);
  color: var(--color-fg);
}

.history__sub {
  margin: 0;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.timeline {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}

.timeline__row {
  position: relative;
  display: grid;
  grid-template-columns: 8px minmax(0, 1fr);
  column-gap: var(--space-3);
  padding: var(--space-2) 0;
  min-height: var(--density-row-height);
}

/* 竖线穿过每一行，最后一行的线收掉 */
.timeline__row::before {
  content: '';
  position: absolute;
  left: 3px;
  top: 0;
  bottom: 0;
  width: 1px;
  background: var(--color-line-strong);
}

.timeline__row:first-child::before {
  top: 50%;
}

.timeline__row:last-child::before {
  bottom: 50%;
}

.timeline__dot {
  position: relative;
  z-index: 1;
  width: var(--size-status-dot);
  height: var(--size-status-dot);
  margin-top: 7px;
  border-radius: var(--radius-pill);
  background: var(--color-line-strong);
}

.timeline__dot.is-latest {
  background: var(--color-state-ok);
}

.timeline__body {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.timeline__line {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  min-width: 0;
}

.timeline__week {
  font-family: var(--font-mono);
  font-size: var(--font-size-12);
  font-variant-numeric: var(--font-numeric);
  color: var(--color-fg);
  white-space: nowrap;
}

.timeline__version {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
  white-space: nowrap;
}

.timeline__meta {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  font-variant-numeric: var(--font-numeric);
  color: var(--color-fg-secondary);
}

.timeline__diff {
  font-family: var(--font-sans);
  font-weight: var(--font-weight-medium);
}

.history__note {
  margin: 0;
  padding-top: var(--space-3);
  border-top: 1px solid var(--color-line);
  font-size: var(--font-size-11);
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
}
</style>
