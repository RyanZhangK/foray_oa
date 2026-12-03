<script setup lang="ts">
/**
 * 请假与值日侧栏
 *
 * 两块内容都是"这一周谁不在、谁在收尾"，所以放在一列里：
 *   - 请假：一天一行（foray_attendance_leave），类型 1 事假 / 2 病假 / 3 公假 / 4 其他；
 *   - 值日：按日期排的（duty_date）优先，其次按星期的长期规则（weekday 1–7）。
 * 侧栏只读：登记请假、改值日在别处（审批流 / 管理员），这里只显示今天归谁。
 *
 * 数据全部来自父页的真实接口：
 *   - 值日 = /duty/list 按天取 7 次（按日期优先，后端已处理回落长期规则），merge 成 7 行；
 *   - 请假 = /leave/my-page 按查看的周窗口取；
 *   - 值日的人名来自 /system/user/simple-list（父页查一次传下 nameOf），不再用 mock 的成员名。
 */
import { computed } from 'vue'
import { DsStatusTag } from '@/components/ds'
import { LEAVE_KIND_LABEL, type AttendanceDutyVO, type AttendanceLeaveVO } from '@/api/attendance'
import { formatDate, formatWeekday, toISODate } from '@/utils/format'

const props = withDefaults(
  defineProps<{
    leaves: AttendanceLeaveVO[]
    dutyRows: AttendanceDutyVO[]
    todayIso: string
    /** 当前看的是哪一周（值日跟着这周变，不是永远显示本周） */
    weekStart?: string
    /** 显示第几周的请假：1 = 这一周，2 = 顺带下周（两栏时用来把侧栏撑满） */
    leaveWeeks?: number
    /** 值日人 userId → 昵称（父页查 /system/user/simple-list 得到的 map） */
    nameOf?: (userId: number) => string
    /** 值日 / 请假接口失败过：空态文案要说「没取到」而不是「没人值日」 */
    dutyFailed?: boolean
    leaveFailed?: boolean
  }>(),
  {
    weekStart: '',
    leaveWeeks: 1,
    nameOf: () => '',
    dutyFailed: false,
    leaveFailed: false,
  },
)

interface DutyEntry {
  key: string
  dateText: string
  name: string
  remark: string
  today: boolean
  recurring: boolean
}

/** 昵称优先用接口带的，其次查用户表；都查不到就显示编号，不编造名字 */
function displayName(userId: number, nickname?: string | null): string {
  if (nickname) return nickname
  return props.nameOf?.(userId) || `用户 ${userId}`
}

/** 本周周一（当前查看的那一周） */
const mondayOf = computed(() => {
  const start = new Date(`${props.weekStart || props.todayIso}T00:00:00`)
  const jsDay = start.getDay() || 7
  start.setDate(start.getDate() - (jsDay - 1))
  return start
})

/** 本周七天：把「按日期」与「按星期」合成一行一天 */
const dutyOfWeek = computed<DutyEntry[]>(() => {
  const monday = mondayOf.value
  const result: DutyEntry[] = []
  for (let i = 0; i < 7; i += 1) {
    const day = new Date(monday)
    day.setDate(monday.getDate() + i)
    const iso = toISODate(day)
    const byDate = props.dutyRows.filter((row) => row.dutyDate === iso)
    const byWeekday = props.dutyRows.filter((row) => !row.dutyDate && row.weekday === i + 1)
    const rows = byDate.length ? byDate : byWeekday
    if (!rows.length) continue
    const sorted = [...rows].sort((a, b) => (a.sort ?? 0) - (b.sort ?? 0))
    result.push({
      key: iso,
      dateText: `${Number(iso.slice(5, 7))}/${Number(iso.slice(8, 10))} ${formatWeekday(iso)}`,
      name: sorted.map((row) => displayName(row.userId, row.nickname)).join('、'),
      remark: sorted
        .map((row) => row.remark)
        .filter(Boolean)
        .join('；'),
      today: iso === props.todayIso,
      recurring: !byDate.length,
    })
  }
  return result
})

/** 请假按日期倒序，只要落在查看的那个窗口里（一周或两周） */
const leaveWindow = computed(() => {
  const from = toISODate(mondayOf.value)
  const end = new Date(mondayOf.value)
  end.setDate(end.getDate() + props.leaveWeeks * 7 - 1)
  return { from, to: toISODate(end) }
})

const sortedLeaves = computed(() =>
  props.leaves
    .filter((leave) => leave.leaveDate >= leaveWindow.value.from && leave.leaveDate <= leaveWindow.value.to)
    .sort((a, b) => b.leaveDate.localeCompare(a.leaveDate))
    .map((leave) => ({ leave, today: leave.leaveDate === props.todayIso })),
)

const leaveHint = computed(() =>
  props.leaveWeeks > 1 ? '这一周和下周：请假当天不计异常，也不计缺勤' : '请假当天不计异常，也不计缺勤',
)
</script>

<template>
  <aside class="side" aria-label="请假与值日">
    <section class="side__block" aria-labelledby="duty-title">
      <header class="side__head">
        <h2 id="duty-title" class="side__title">值日</h2>
        <span class="side__hint">收工前检查门禁与器材归位</span>
      </header>
      <ul v-if="dutyOfWeek.length" class="duty">
        <li
          v-for="entry in dutyOfWeek"
          :key="entry.key"
          class="duty__row"
          :class="{ 'is-today': entry.today }"
        >
          <span class="duty__date">{{ entry.dateText }}</span>
          <span class="duty__who">{{ entry.name }}</span>
          <span class="duty__remark">
            <template v-if="entry.remark">{{ entry.remark }}</template>
            <DsStatusTag v-else-if="entry.recurring" tone="neutral" label="每周轮值" size="sm" />
          </span>
        </li>
      </ul>
      <p v-else class="side__empty">
        {{
          dutyFailed
            ? '这周的值日没取到：接口报错了，稍后重试。'
            : '这周还没排值日。找生活委员在「值日」里补一下。'
        }}
      </p>
    </section>

    <section class="side__block" aria-labelledby="leave-title">
      <header class="side__head">
        <h2 id="leave-title" class="side__title">请假</h2>
        <span class="side__hint">{{ leaveHint }}</span>
      </header>
      <ul v-if="sortedLeaves.length" class="leave">
        <li
          v-for="row in sortedLeaves"
          :key="row.leave.id"
          class="leave__row"
          :class="{ 'is-today': row.today }"
        >
          <span class="leave__date">{{ formatDate(row.leave.leaveDate) }}</span>
          <span class="leave__kind">{{ LEAVE_KIND_LABEL[row.leave.leaveKind] ?? '其他' }}</span>
          <span class="leave__reason">{{ row.leave.reason || '没有写事由' }}</span>
        </li>
      </ul>
      <p v-else class="side__empty">
        {{
          leaveFailed
            ? '请假记录没取到：接口报错了，稍后重试。'
            : '最近没有请假记录。需要请假时在审批里提交，通过后会自动落到这里。'
        }}
      </p>
    </section>
  </aside>
</template>

<style scoped lang="scss">
.side {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
  min-width: 0;
}

.side__block {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  padding: var(--space-5);
  border-radius: var(--radius-lg);
  border: 1px solid var(--color-line);
  background: var(--color-surface);
  min-width: 0;
}

.side__head {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.side__title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  line-height: var(--line-height-tight);
  letter-spacing: var(--letter-spacing-tight);
  color: var(--color-fg);
}

.side__hint {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.duty,
.leave {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}

.duty__row {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  grid-template-areas: 'date who' 'date remark';
  column-gap: var(--space-3);
  row-gap: 2px;
  min-height: var(--density-row-height);
  align-content: center;
  padding: var(--space-1) var(--space-2);
  border-radius: var(--radius-sm);
  border-top: 1px solid var(--color-line);
}

.duty__row:first-child {
  border-top: 0;
}

.duty__row.is-today {
  background: var(--color-surface-raised);
}

.duty__date {
  grid-area: date;
  align-self: center;
  font-family: var(--font-mono);
  font-size: var(--font-size-12);
  font-variant-numeric: var(--font-numeric);
  color: var(--color-fg-secondary);
  white-space: nowrap;
}

.duty__who {
  grid-area: who;
  font-size: var(--font-size-13);
  color: var(--color-fg);
}

.duty__remark {
  grid-area: remark;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
  display: flex;
  align-items: center;
  gap: var(--space-2);
  min-width: 0;
}

.leave__row {
  display: grid;
  grid-template-columns: auto auto minmax(0, 1fr);
  align-items: baseline;
  column-gap: var(--space-2);
  min-height: var(--density-row-height);
  align-content: center;
  padding: var(--space-1) var(--space-2);
  border-radius: var(--radius-sm);
  border-top: 1px solid var(--color-line);
}

.leave__row:first-child {
  border-top: 0;
}

.leave__date {
  font-family: var(--font-mono);
  font-size: var(--font-size-12);
  font-variant-numeric: var(--font-numeric);
  color: var(--color-fg-secondary);
  white-space: nowrap;
}

.leave__kind {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
  white-space: nowrap;
}

.leave__reason {
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.side__empty {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}
</style>
