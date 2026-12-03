<script setup lang="ts">
/**
 * 本周打卡卡：今天签到/签退 + 今日时间轴
 *
 * 这一格的职责只有一个：**现在能不能打卡，今天已经记了多少**。
 *   - 签到、签退互斥：还有一段没签退就只亮「签退」，否则只亮「签到」；
 *   - 时间轴按时序列出今天的每一条打卡，签退行带这一段时长（Xh Ym）；
 *   - 打卡动作走 punchApi（clientRequestId 幂等），失败把后端的 msg 原样告诉用户；
 *   - 「补卡」按钮开的是三个入口共用的 AttendancePunchDialog（新增补录 / 更正已有记录）。
 */
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { DsStatusTag, TONE_SIGNAL_VAR, type StatusTone } from '@/components/ds'
import { punchApi, type AttendancePunchVO, type PunchType } from '@/api/attendance'
import { useMockMode } from '@/mock/mode'
import { formatSpan, formatTime } from '@/utils/format'
import { clockOf, nextPunchAction, todayTimeline } from './helpers'
import AttendancePunchDialog from './AttendancePunchDialog.vue'

const props = withDefaults(
  defineProps<{
    punches: AttendancePunchVO[]
    todayIso: string
    todayMinutes: number
    loading?: boolean
    /** 当前登录用户 id：补卡的幂等键与「本人」判断要用 */
    userId?: number | null
    /** 当前查看的一周周一（补卡对话框提醒「不能落到更早的周」） */
    weekStart?: string
  }>(),
  { loading: false, userId: null, weekStart: '' },
)

const emit = defineEmits<{
  punched: []
  /** 补卡对话框里新增补录 / 更正成功：父页刷新打卡与周数据 */
  changed: []
}>()

const { mockMode } = useMockMode()
const punching = ref(false)

const action = computed(() => nextPunchAction(props.punches, props.todayIso))

/** 只看今天：页面拿到的是某一周的打卡，上周那页里这里必须是空的 */
const todayPunches = computed(() => props.punches.filter((p) => p.punchTime.slice(0, 10) === props.todayIso))

/** 计时只认状态 0 的打卡；作废的那条仍然列出来，划掉 */
const activeTodayPunches = computed(() => todayPunches.value.filter((p) => p.status === 0))
const entries = computed(() => todayTimeline(activeTodayPunches.value))

const openEntry = computed(() => entries.value.find((entry) => entry.open))

/** 在岗时长 = 最后一段签到的时刻 → 现在 */
const onDutyMinutes = computed(() => openEntry.value?.minutes ?? 0)

/** 今天已记：闭合段之和 + 正在走的那一段 */
const recordedMinutes = computed(
  () =>
    entries.value
      .filter((e) => !e.open)
      .reduce((sum, e) => sum + (e.punch.punchType === 2 ? e.minutes : 0), 0) + onDutyMinutes.value,
)

/** 签到之后还没签退：时间轴之前先把这件事说出来 */
const openText = computed(() => {
  if (!openEntry.value) return ''
  return `还在岗：${formatTime(openEntry.value.punch.punchTime)} 签到，已 ${formatSpan(onDutyMinutes.value)}。离开前记得签退。`
})

/**
 * 两个按钮里总有一个是灰的，它的字读起来只是「这一步还没轮到」这个状态。
 * 现在该点哪个由卡片底部那句话说清（WCAG：不要让禁用控件独自承担信息）。
 */
const punchHint = computed(() => {
  if (punching.value) return action.value === 'IN' ? '正在记签到…' : '正在记签退…'
  return action.value === 'OUT'
    ? '还在岗，点「签退」收掉这一段。'
    : '点「签到」开始计时；离开时再点「签退」。'
})

/** 刚点完按钮、打卡记录还没刷新回来时，先别让状态词跳回「已离开」 */
const justPunched = ref(false)

function onPunch() {
  justPunched.value = true
  void doPunch()
  window.setTimeout(() => {
    justPunched.value = false
  }, 2500)
}

const state = computed<{ tone: StatusTone; label: string }>(() => {
  if (openEntry.value) return { tone: 'progress', label: '在岗中' }
  if (justPunched.value) return { tone: 'progress', label: '刚打过卡' }
  if (todayPunches.value.length) return { tone: 'neutral', label: '已离开' }
  return { tone: 'neutral', label: '今天还没打卡' }
})

/**
 * 一次点击一个幂等键：双击时第二次点击已被 punching 拦住；
 * 键里带用户 + 类型 + 日期，重试（用户再点一次）也只会落到同一条。
 * 后端限定 ≤64 字，超长后缀截断。
 */
function newClientRequestId(type: PunchType): string {
  return `punch-${props.userId ?? 'me'}-${type}-${props.todayIso}-${Date.now()}`.slice(0, 64)
}

async function doPunch() {
  if (punching.value || action.value === 'NONE') return
  punching.value = true
  const punchType: PunchType = action.value === 'IN' ? 1 : 2
  const type = punchType === 1 ? '签到' : '签退'
  try {
    if (!mockMode.value) {
      const id = await punchApi({ punchType, clientRequestId: newClientRequestId(punchType), source: 1, deviceId: 'web' })
      ElMessage({ type: 'success', message: `${type}已记录（#${id}），周工时跟着变。`, duration: 2400 })
      emit('punched')
    } else {
      ElMessage({
        type: 'success',
        message: `演示模式：${type}没有写进数据库。接上后端后这里会真的打卡。`,
        duration: 2800,
      })
    }
  } catch (error) {
    ElMessage({ type: 'error', message: `${type}失败：${punchErrorMessage(error)}`, duration: 3600 })
  } finally {
    punching.value = false
  }
}

/** 后端失败一律显示它自己的 msg；只有拿不到 msg 时才按类型兜底（401 = 登录过期） */
function punchErrorMessage(error: unknown): string {
  const code = (error as { code?: number; status?: number } | null)?.code ?? (error as { status?: number } | null)?.status
  if (code === 401) return '登录已过期，重新登录后再打卡。'
  const message = error instanceof Error ? error.message.trim() : ''
  return message || '请求没有完成，稍后再试。'
}

/** 补卡：今天还没有打卡、或还没签退时都值得开（新增补录 / 更正那条签到） */
const punchDialogOpen = ref(false)

function onCorrectionSaved() {
  emit('changed')
}

function entryTone(entry: { open: boolean }): StatusTone {
  return entry.open ? 'progress' : 'neutral'
}
</script>

<template>
  <section class="today" aria-labelledby="today-title">
    <header class="today__head">
      <h2 id="today-title" class="today__title">本周打卡</h2>
      <DsStatusTag :tone="state.tone" :label="state.label" size="sm" />
    </header>

    <div class="today__numbers">
      <div class="today__num">
        <span class="today__num-label">今天已记</span>
        <span class="today__num-value">{{ formatSpan(recordedMinutes) }}</span>
      </div>
      <div class="today__num">
        <span class="today__num-label">{{ openEntry ? '这一段在岗' : '已闭合段' }}</span>
        <span class="today__num-value">{{ formatSpan(openEntry ? onDutyMinutes : recordedMinutes) }}</span>
      </div>
      <div class="today__num">
        <span class="today__num-label">{{ openEntry ? '这一段从' : '今天打卡' }}</span>
        <span class="today__num-value">{{
          openEntry ? formatTime(openEntry.punch.punchTime) : `${activeTodayPunches.length} 条`
        }}</span>
      </div>
    </div>

    <div class="today__actions">
      <el-button
        size="small"
        :type="action === 'IN' ? 'primary' : undefined"
        class="today__btn"
        :class="{ 'ds-btn--signal': action === 'IN' }"
        :disabled="action !== 'IN'"
        :loading="punching && action === 'IN'"
        @click="onPunch"
      >
        签到
      </el-button>
      <el-button
        size="small"
        class="today__btn"
        :class="{ 'ds-btn--signal': action === 'OUT' }"
        :type="action === 'OUT' ? 'primary' : undefined"
        :disabled="action !== 'OUT'"
        :loading="punching && action === 'OUT'"
        @click="onPunch"
      >
        签退
      </el-button>
      <el-button size="small" text class="today__btn-ghost" @click="punchDialogOpen = true">补卡</el-button>
    </div>

    <p v-if="openText" class="today__open">{{ openText }}</p>

    <ol v-if="todayPunches.length" class="axis" aria-label="今天的打卡时间轴">
      <li v-for="entry in entries" :key="entry.punch.id" class="axis__row" :class="{ 'is-open': entry.open }">
        <span class="axis__time">{{ formatTime(entry.punch.punchTime) }}</span>
        <span
          class="axis__dot"
          :style="{ background: TONE_SIGNAL_VAR[entryTone(entry)] }"
          aria-hidden="true"
        />
        <span class="axis__label">
          {{ entry.punch.punchType === 1 ? '签到' : '签退' }}
          <span v-if="entry.open" class="axis__state">在岗中</span>
        </span>
        <span class="axis__span">
          {{
            entry.punch.punchType === 2
              ? formatSpan(entry.minutes)
              : entry.open
                ? `已 ${formatSpan(onDutyMinutes)}`
                : ''
          }}
        </span>
      </li>
    </ol>

    <div v-else class="today__empty">
      <p class="today__empty-title">今天还没有打卡。</p>
      <p class="today__empty-hint">
        到实验室后点「签到」，离开时点「签退」，工时就会自己长出来。忘了点也没关系，可以在周表里补卡。
      </p>
    </div>

    <AttendancePunchDialog
      v-model="punchDialogOpen"
      :work-date="todayIso"
      :punches="punches"
      :user-id="userId"
      :week-start="weekStart"
      @saved="onCorrectionSaved"
      @corrected="onCorrectionSaved"
    />

    <p class="today__foot">
      {{ punchHint }} 现在是 {{ clockOf() }}。今天记下的时长，会在下一次周结算时算进去。
    </p>
  </section>
</template>

<style scoped lang="scss">
.today {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
  padding: var(--space-5);
  border-radius: var(--radius-lg);
  border: 1px solid var(--color-line);
  background: var(--color-surface);
  min-width: 0;
}

.today__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
}

.today__title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  line-height: var(--line-height-tight);
  letter-spacing: var(--letter-spacing-tight);
  color: var(--color-fg);
}

.today__numbers {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--space-3);
}

.today__num {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.today__num-label {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.today__num-value {
  font-family: var(--font-mono);
  font-size: var(--font-size-13);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  color: var(--color-fg);
  white-space: nowrap;
}

.today__actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--space-3);
}

.today__btn {
  min-width: 72px;
}

.today__btn-ghost {
  padding: 0 var(--space-2);
}

.axis {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}

.axis__row {
  display: grid;
  grid-template-columns: 44px 8px minmax(0, 1fr) auto;
  align-items: center;
  column-gap: var(--space-3);
  height: var(--density-row-height);
  border-top: 1px solid var(--color-line);
}

.axis__row:first-child {
  border-top: 0;
}

.axis__time {
  font-family: var(--font-mono);
  font-size: var(--font-size-12);
  font-variant-numeric: var(--font-numeric);
  color: var(--color-fg-secondary);
}

.axis__dot {
  width: var(--size-status-dot);
  height: var(--size-status-dot);
  border-radius: var(--radius-pill);
}

.axis__label {
  font-size: var(--font-size-13);
  color: var(--color-fg);
  display: flex;
  align-items: baseline;
  gap: var(--space-2);
}

.axis__state {
  font-size: var(--font-size-11);
  color: var(--color-on-surface-progress);
}

.axis__span {
  font-family: var(--font-mono);
  font-size: var(--font-size-12);
  font-variant-numeric: var(--font-numeric);
  color: var(--color-fg-secondary);
  text-align: right;
}

.today__open {
  margin: 0;
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-sm);
  background: var(--foray-fill-primary-9);
  color: var(--foray-text-primary);
  font-size: var(--font-size-12);
  line-height: var(--line-height-ui);
}

.today__open {
  margin: 0;
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-sm);
  background: var(--foray-fill-primary-9);
  color: var(--foray-text-primary);
  font-size: var(--font-size-12);
  line-height: var(--line-height-ui);
}

.today__empty {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  padding: var(--space-4) 0;
}

.today__empty-title {
  margin: 0;
  font-size: var(--font-size-13);
  color: var(--color-fg);
}

.today__empty-hint {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.today__foot {
  margin: 0;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}
</style>
