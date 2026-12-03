<script setup lang="ts">
/**
 * 周工时表：7 天 × 打卡 / 时长 / 异常，底部一行是「合计 vs 要求」
 *
 * 设计取舍（design-brief §4.2 / R2 / R3）：
 *   - 行的层级靠明度差：今天那行抬一档底色，不画左右边框；
 *   - 长度条统一用中性灰（--color-line-strong），只有「合计 vs 门槛」这一条进度条上状态色
 *     （达标绿 / 未达标橙 / 已结算未达标红），让颜色只出现在结论上；
 *   - 数值一律 SF Mono tabular，时长「Xh Ym」。
 *
 * 宽度：7 列在窄屏会被挤成省略号，所以 <768 换成卡片列表（同一条数据，两种排布），
 * 断点由页面算好传进来（row-view），不靠 scoped 媒体查询。
 */
import { computed } from 'vue'
import { DsStatusTag, TONE_SIGNAL_VAR, TONE_TEXT_VAR, type StatusTone } from '@/components/ds'
import type { AttendanceDayVO, AttendancePunchVO, AttendanceWeekVO, PunchType } from '@/api/attendance'
import { formatSpan, formatTime, formatWeekday } from '@/utils/format'
import { dayMinutes, isMet, weekProgress } from './helpers'

const props = withDefaults(
  defineProps<{
    week: AttendanceWeekVO
    todayIso: string
    compact?: boolean
    /** 点某天进入补卡 / 看明细 */
    interactive?: boolean
    /** 这段时间的打卡记录：点某天时用它列出「可以更正哪一条」 */
    punches?: AttendancePunchVO[]
  }>(),
  { compact: false, interactive: true, punches: () => [] },
)

/** 点某天：把「哪一天 + 那天已有的打卡」一起交给父页，父页据此开补卡对话框 */
const emit = defineEmits<{ 'select-day': [payload: { workDate: string; punches: AttendancePunchVO[] }] }>()

const progress = computed(() => weekProgress(props.week))
const met = computed(() => isMet(props.week, progress.value.minutes))
const required = computed(() => progress.value.required)
const remaining = computed(() => progress.value.remaining)

/** 进度条宽度：100% 封顶（超额部分靠文字说"超出 X"） */
const barWidth = computed(() => `${Math.min(progress.value.ratio * 100, 100).toFixed(1)}%`)

/** 进度条颜色：达标绿 / 已结算未达标红 / 未考核橙 */
const barTone = computed<StatusTone>(() => {
  if (met.value) return 'ok'
  return props.week.settled ? 'fault' : 'attention'
})

/** 结论文字的颜色（小字安全替身，不直接用合同色） */
const summaryColor = computed(() => TONE_TEXT_VAR[barTone.value])

const summaryText = computed(() => {
  if (met.value) {
    const over = progress.value.minutes - required.value
    return over > 0 ? `超出门槛 ${formatSpan(over)}` : '刚好到门槛'
  }
  if (props.week.settled) return `已结算，未达标：少了 ${formatSpan(remaining.value)}`
  return `还差 ${formatSpan(remaining.value)}`
})

/**
 * 每天的状态词。跟 status.ts 的 attendanceDayToneOf 同源，只把「打卡异常」措辞改成
 * 用户看得懂的「未闭合」——异常在考勤里就是一段签到没等到签退。
 */
/** 上周（已结算的快照）没有逐条打卡，只有当天首末两条；这两条仍然是真实时刻，照常显示 */
const displayDays = computed(() => props.week.days ?? [])

function dayTone(day: AttendanceDayVO): StatusTone {
  return dayStatusOf(day).tone
}

/** 每天那根条的色：正常是中性灰，未闭合/请假才上状态色（异常那天看得到） */
function dayBarColor(day: AttendanceDayVO): string {
  const tone = dayTone(day)
  return tone === 'attention' ? TONE_SIGNAL_VAR.attention : 'var(--color-line-strong)'
}

/** 未来那天（还没到的日子）不画条 */
function dayBarWidth(day: AttendanceDayVO): string {
  if (day.workDate > props.todayIso) return '0%'
  return `${Math.min((dayMinutes(day) / Math.max(required.value / 7, 60)) * 100, 100).toFixed(1)}%`
}

function dayStatusOf(day: AttendanceDayVO): { tone: StatusTone; label: string } {
  if (day.onLeave) return { tone: 'neutral', label: '请假' }
  if ((day.anomalySessions ?? 0) > 0) return { tone: 'attention', label: '未闭合' }
  // 先判未来：否则周一开始整周都会是「未打卡」，读起来像七次缺勤
  if (day.workDate > props.todayIso) return { tone: 'neutral', label: '还没到' }
  if (!dayMinutes(day)) return { tone: 'neutral', label: '未打卡' }
  return { tone: 'ok', label: '正常' }
}

/**
 * 时长列：请假写「请假」而不是「—」，免得被读成缺勤；
 * 打卡过但时长是 0（签到还没签退）写「0h」而不是空白 —— 后端给的是 0.0000，得让它看得见。
 */
function spanText(day: AttendanceDayVO): string {
  if (day.onLeave) return '请假'
  // 还没到的日子不写 0；已经过去的空白天写「0h」，别让空格被读成「没这一行」
  if (!dayMinutes(day) && day.workDate > props.todayIso) return '—'
  return formatSpan(dayMinutes(day))
}

function punchText(type: PunchType, time?: string | null): string {
  if (!time) return ''
  const label = type === 1 ? '签到' : '签退'
  return `${label} ${formatTime(time)}`
}

/**
 * 「签到 09:02–签退 18:31」。
 * 只有签退时不能带前导「–」（会读成一条被截断的区间），只有签到时要说出「还没签退」。
 */
function punchSummary(day: AttendanceDayVO): string {
  const checkIn = punchText(1, day.firstCheckInAt)
  const checkOut = punchText(2, day.lastCheckOutAt)
  if (checkIn && checkOut) return `${checkIn}–${checkOut}`
  if (checkIn) return `${checkIn}，未签退`
  if (checkOut) return checkOut
  return ''
}

/** 打卡列没有内容时说什么：请假 / 还没到 / 真的没打卡 */
function emptyPunchText(day: AttendanceDayVO): string {
  if (day.onLeave) return '请假'
  if (day.workDate > props.todayIso) return '还没到'
  return '没有打卡记录'
}

/** 日期 → 「12/2 周二」 */
function dayLabel(workDate: string): string {
  const [, month, date] = workDate.split('-')
  return `${Number(month)}/${Number(date)} ${formatWeekday(workDate)}`
}

function onSelect(workDate: string) {
  if (!props.interactive) return
  emit('select-day', {
    workDate,
    punches: props.punches.filter((punch) => punch.punchTime.slice(0, 10) === workDate),
  })
}
</script>

<template>
  <section class="week" aria-labelledby="week-title">
    <header class="week__head">
      <h2 id="week-title" class="week__title">周工时表</h2>
      <p class="week__sub">每天两段：签到到签退算一段，未闭合的那天会标出来。</p>
    </header>

    <!-- 宽屏：七天的表格 -->
    <div v-if="!compact" class="grid" role="table" aria-label="本周每日工时">
      <div class="grid__row grid__row--head" role="row">
        <span class="grid__cell grid__cell--day" role="columnheader">日期</span>
        <span class="grid__cell grid__cell--punch" role="columnheader">打卡</span>
        <span class="grid__cell grid__cell--span" role="columnheader">时长</span>
        <span class="grid__cell grid__cell--bar" role="columnheader" aria-hidden="true" />
      </div>
      <div
        v-for="day in displayDays"
        :key="day.workDate"
        class="grid__row"
        :class="{ 'is-today': day.workDate === todayIso, 'is-future': day.workDate > todayIso }"
        role="row"
        :tabindex="interactive ? 0 : undefined"
        @click="onSelect(day.workDate)"
        @keydown.enter="onSelect(day.workDate)"
      >
        <span class="grid__cell grid__cell--day" role="cell">
          <span class="grid__date">{{ dayLabel(day.workDate) }}</span>
          <DsStatusTag :tone="dayStatusOf(day).tone" :label="dayStatusOf(day).label" size="sm" />
        </span>
        <span class="grid__cell grid__cell--punch" role="cell">
          <span v-if="punchSummary(day)" class="punch__text">{{ punchSummary(day) }}</span>
          <span v-else class="is-muted">{{ emptyPunchText(day) }}</span>
        </span>
        <span
          class="grid__cell grid__cell--span"
          :class="{ 'is-muted': day.onLeave || !dayMinutes(day) }"
          role="cell"
        >
          {{ spanText(day) }}
        </span>
        <!-- 每天那一条只画在时长下面：独立嵌套，不再和合计进度条共用外层网格 -->
        <span class="grid__cell grid__cell--bar" role="cell" aria-hidden="true">
          <span class="grid__bar" :style="{ width: dayBarWidth(day), background: dayBarColor(day) }" />
        </span>
      </div>
    </div>

    <!-- 窄屏：每天一张小卡 -->
    <ul v-else class="cards" aria-label="本周每日工时">
      <li
        v-for="day in week.days ?? []"
        :key="day.workDate"
        class="cards__item"
        :class="{ 'is-today': day.workDate === todayIso, 'is-future': day.workDate > todayIso }"
      >
        <button type="button" class="cards__hit" @click="onSelect(day.workDate)">
          <span class="cards__day">{{ dayLabel(day.workDate) }}</span>
          <span class="cards__span" :class="{ 'is-muted': day.onLeave || !dayMinutes(day) }">{{
            spanText(day)
          }}</span>
        </button>
        <span class="cards__punch">
          <span v-if="punchSummary(day)">{{ punchSummary(day) }}</span>
          <span v-else class="is-muted">{{ emptyPunchText(day) }}</span>
        </span>
        <DsStatusTag :tone="dayStatusOf(day).tone" :label="dayStatusOf(day).label" size="sm" />
      </li>
    </ul>

    <p v-if="!(week.days ?? []).length" class="week__empty">
      这一周还没开始记。到实验室点一次签到，这里就会按天长出来。
    </p>

    <footer class="total" aria-label="本周合计与要求">
      <div class="total__line">
        <span class="total__label">本周合计</span>
        <span class="total__value">{{ formatSpan(progress.minutes) }}</span>
        <span class="total__sep">/</span>
        <span class="total__required">{{ formatSpan(required) }}</span>
        <span class="total__summary" :style="{ color: summaryColor }">{{ summaryText }}</span>
      </div>
      <div
        class="total__track"
        role="progressbar"
        aria-valuemin="0"
        :aria-valuemax="required"
        :aria-valuenow="progress.minutes"
        :aria-valuetext="`${formatSpan(progress.minutes)}，要求 ${formatSpan(required)}`"
      >
        <span class="total__bar" :style="{ width: barWidth, background: TONE_SIGNAL_VAR[barTone] }" />
      </div>
      <div class="total__foot">
        <span class="total__pct">{{ progress.percent }}%</span>
        <span v-if="week.settled" class="total__note">
          这一周已结算（版本 {{ week.calculationVersion ?? 1 }}），数字不会随打卡再变。
        </span>
        <span v-else class="total__note">周结算在周日 23:59 跑，之后这一周的数字不再变动。</span>
      </div>
    </footer>

    <p v-if="!met && (week.anomalyDays ?? 0) > 0 && !week.settled" class="week__flag">
      有 {{ week.anomalyDays }} 天打卡没闭合，那些时长还没算进去。点那一天补上签退。
    </p>
  </section>
</template>

<style scoped lang="scss">
.week {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
  padding: var(--space-5);
  border-radius: var(--radius-lg);
  border: 1px solid var(--color-line);
  background: var(--color-surface);
  min-width: 0;
}

.week__head {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.week__title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  line-height: var(--line-height-tight);
  letter-spacing: var(--letter-spacing-tight);
  color: var(--color-fg);
}

.week__sub {
  margin: 0;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.grid {
  display: flex;
  flex-direction: column;
}

.grid__row {
  display: grid;
  grid-template-columns: minmax(150px, auto) minmax(0, 1fr) 72px 96px;
  align-items: center;
  column-gap: var(--space-3);
  min-height: var(--density-row-height);
  padding: 0 var(--space-2);
  border-radius: var(--radius-sm);
  transition: var(--transition-color);
}

.grid__row--head {
  min-height: 28px;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.grid__row:not(.grid__row--head):hover {
  background: var(--color-hover);
}

.grid__row.is-today {
  background: var(--color-surface-raised);
}

.grid__row.is-future,
.grid__row.is-future .grid__cell {
  color: var(--color-fg-secondary);
}

.grid__cell {
  min-width: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-ui);
  color: var(--color-fg);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.grid__cell--day {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  color: var(--color-fg-secondary);
}

.grid__date {
  white-space: nowrap;
}

.grid__cell--day > :last-child {
  flex: none;
}

.grid__row.is-today .grid__cell--day {
  color: var(--color-fg);
}

.punch__text {
  font-variant-numeric: var(--font-numeric);
}

.grid__cell--punch {
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  color: var(--color-fg-secondary);
}

.grid__cell--span {
  font-family: var(--font-mono);
  font-size: var(--font-size-13);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  text-align: right;
}

.grid__cell--bar {
  /* 只是装条的外框：flex 里显式宽度，避免在 grid 里被拉伸到相邻列 */
  position: relative;
  display: flex;
  align-items: center;
  width: 96px;
  flex: none;
  height: 6px;
  border-radius: var(--radius-pill);
  background: var(--color-surface-sunken);
  overflow: hidden;
}

.grid__bar {
  display: block;
  height: 100%;
  border-radius: var(--radius-pill);
  background: var(--color-line-strong);
}

.is-muted {
  color: var(--color-fg-secondary);
}

.cards {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}

.cards__item {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  grid-template-areas: 'day status' 'punch status';
  align-items: center;
  column-gap: var(--space-3);
  row-gap: 2px;
  min-height: var(--density-row-height);
  padding: var(--space-2) 0;
  border-top: 1px solid var(--color-line);
}

.cards__item:first-child {
  border-top: 0;
}

.cards__item.is-today {
  background: var(--color-surface-raised);
}

.cards__hit {
  grid-area: day;
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-3);
  padding: 0;
  border: 0;
  background: none;
  color: inherit;
  font: inherit;
  cursor: pointer;
  text-align: left;
  min-width: 0;
}

.cards__day {
  font-family: var(--font-mono);
  font-size: var(--font-size-12);
  font-variant-numeric: var(--font-numeric);
  color: var(--color-fg-secondary);
}

.cards__span {
  font-family: var(--font-mono);
  font-size: var(--font-size-13);
  font-variant-numeric: var(--font-numeric);
  color: var(--color-fg);
}

.cards__punch {
  grid-area: punch;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.cards__item > :last-child {
  grid-area: status;
  justify-self: end;
  flex: none;
}

.week__empty {
  margin: 0;
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

.total {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  padding-top: var(--space-3);
  border-top: 1px solid var(--color-line);
}

.total__line {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.total__label {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.total__value {
  font-family: var(--font-mono);
  font-size: var(--font-size-15);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  color: var(--color-fg);
}

.total__sep,
.total__required {
  font-family: var(--font-mono);
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

.total__summary {
  margin-left: auto;
  font-size: var(--font-size-12);
  font-weight: var(--font-weight-medium);
}

.total__track {
  /* 合计进度条占满合计行（= 卡片内容宽），不再落进任何一列 */
  position: relative;
  width: 100%;
  height: 6px;
  border-radius: var(--radius-pill);
  background: var(--color-surface-sunken);
  overflow: hidden;
}

.total__bar {
  display: block;
  height: 100%;
  border-radius: var(--radius-pill);
  /* 门槛刻度：条走到 100% 就是 30h，不用另画标尺 */
  border-right: 2px solid var(--color-bg);
}

.total__foot {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-3);
  flex-wrap: wrap;
}

.total__pct {
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.total__note {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.week__flag {
  margin: 0;
  font-size: var(--font-size-11);
  color: var(--color-on-surface-attention);
}
</style>
