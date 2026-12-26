<script setup lang="ts">
import { toUserMessage } from '@/utils/error'
/**
 * 日程详情抽屉（毛玻璃浮层，视觉沿用主题层对 el-drawer 的定义）
 *
 * 三个动作都真连后端：
 *   取消   PUT /foray/schedule/cancel（写 status=2，提醒作废）—— 二次确认里可填原因
 *   删除   DELETE /foray/schedule/delete（逻辑删除）—— 二次确认
 *   编辑   PUT /update + /update-time + /update-participants（复用 ScheduleCreateForm）
 * 每个动作成功后才改本地状态，失败原样显示后端 msg。
 *
 * 参与人昵称来自 /system/user/simple-list（组件内按需查一次并缓存），不再用 mock 的 memberName。
 */
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  cancelScheduleApi,
  deleteScheduleApi,
  getScheduleApi,
  SCHEDULE_PRIORITY_LABEL,
  toSchedulePriority,
  type ScheduleParticipantRole,
  type ScheduleVO,
} from '@/api/schedule'
import { getUserSimpleListApi } from '@/api/user'
import { DsStatusTag, scheduleToneOf, type StatusTone } from '@/components/ds'
import { formatDate, formatDateTime } from '@/utils/format'
import { resolveScheduleMoment } from '@/utils/schedule-time'
import ScheduleCreateForm from './ScheduleCreateForm.vue'

const props = defineProps<{
  /** 为 null 时抽屉收起 */
  schedule: ScheduleVO | null
}>()

const emit = defineEmits<{
  'update:schedule': [value: ScheduleVO | null]
  /** 取消 / 删除 / 编辑成功后通知父级重拉区间数据 */
  changed: []
}>()

/**
 * userId → 昵称。整个应用只有一份用户名单，模块级缓存就够了：
 * 抽屉反复开关、不同日程来回看，都只查一次 /system/user/simple-list。
 */
const nicknames = ref<Map<number, string>>(new Map())
let namesLoading: Promise<void> | null = null

function ensureNicknames() {
  if (nicknames.value.size || namesLoading) return namesLoading
  namesLoading = getUserSimpleListApi()
    .then((list) => {
      nicknames.value = new Map(list.map((u) => [u.id, u.nickname]))
    })
    .catch(() => {
      // 名单取不到不影响详情本身：显示成 #id，并且允许下次打开重试
      namesLoading = null
    })
  return namesLoading
}

function personName(userId: number): string {
  return nicknames.value.get(userId) ?? `#${userId}`
}

const open = computed({
  get: () => props.schedule !== null,
  set: (value: boolean) => {
    if (!value) emit('update:schedule', null)
  },
})

const tone = computed(() => (props.schedule ? scheduleToneOf(props.schedule) : null))

const priority = computed(() => toSchedulePriority(props.schedule?.priority))

const kindLabel = computed(() => {
  const s = props.schedule
  if (!s) return ''
  if (s.allDay || s.precision === 1) return '全天'
  return s.type === 1 ? '时间点' : '时间段'
})

/**
 * 起止。时间一律走 resolveScheduleMoment()：后端 startAt / startDate 恒为 null，
 * 直接读它们会让每条日程都显示「时间待定」（见 utils/schedule-time.ts 的回退顺序）。
 */
const moment = computed(() => (props.schedule ? resolveScheduleMoment(props.schedule) : null))

const rangeText = computed(() => {
  const s = props.schedule
  const m = moment.value
  if (!s || !m) return '日期未定'
  if (m.allDay) {
    const from = formatDate(m.start)
    const to = formatDate(m.end)
    return to && to !== from ? `${from} 起到 ${to}` : `${from} 全天`
  }
  const start = formatDateTime(m.start)
  if (m.point) return start
  const sameDay = formatDate(m.start) === formatDate(m.end)
  return sameDay ? `${start} — ${formatDateTime(m.end).split(' ')[1] ?? ''}` : `${start} 起到 ${formatDateTime(m.end)}`
})

const ROLE_LABEL: Record<ScheduleParticipantRole, string> = { 1: '负责人', 2: '参与人', 3: '关注者' }

const participants = computed(() => {
  const list = props.schedule?.participants ?? []
  const byRole = new Map<ScheduleParticipantRole, string[]>()
  for (const p of list) {
    const names = byRole.get(p.role) ?? []
    names.push(personName(p.userId))
    byRole.set(p.role, names)
  }
  return ([1, 2, 3] as ScheduleParticipantRole[])
    .filter((role) => byRole.get(role)?.length)
    .map((role) => ({ role, label: ROLE_LABEL[role], names: byRole.get(role) ?? [] }))
})

interface ReminderRow {
  id: number
  text: string
  trigger: string
  status: string
  tone: StatusTone
}

const reminders = computed<ReminderRow[]>(() =>
  (props.schedule?.reminders ?? []).map((r) => ({
    id: r.id,
    text: r.advanceMinutes >= 60 ? `提前 ${r.advanceMinutes / 60} 小时` : `提前 ${r.advanceMinutes} 分钟`,
    trigger: r.triggerTime ? formatDateTime(r.triggerTime) : '',
    status: r.status === 1 ? '已触发' : r.status === 2 ? '已取消' : '等待触发',
    tone: r.status === 1 ? 'neutral' : r.status === 2 ? 'fault' : 'progress',
  })),
)

const cancellable = computed(() => {
  const s = props.schedule
  if (!s) return false
  const display = s.displayStatus ?? ''
  return s.status === 1 && !display.includes('完成') && !display.includes('取消')
})

/* ── 动作 ─────────────────────────────────────────────────────── */
const busy = ref(false)
const editVisible = ref(false)

/** 通知父级重拉，并把抽屉里的这条换成后端最新的一份 */
async function refreshSelf(id: number) {
  emit('changed')
  try {
    emit('update:schedule', await getScheduleApi(id))
  } catch {
    emit('update:schedule', null)
  }
}

/** 取消：二次确认里可以填原因（后端 reason 记在取消日志里） */
async function onCancel() {
  const target = props.schedule
  if (!target) return
  let reason: string | undefined
  try {
    const result = await ElMessageBox.prompt(
      `取消后这条日程标记为已取消，提醒也会作废。可以顺手写一句原因。`,
      `取消「${target.name}」`,
      {
        confirmButtonText: '取消日程',
        cancelButtonText: '再想想',
        inputPlaceholder: '取消原因（可不填）',
        inputValidator: (value) => (value && value.length > 200 ? '原因最多 200 个字' : true),
        type: 'warning',
      },
    )
    reason = result.value?.trim() || undefined
  } catch {
    return
  }
  busy.value = true
  try {
    await cancelScheduleApi(target.id, reason)
    ElMessage.success('已取消。')
    await refreshSelf(target.id)
  } catch (error) {
    ElMessage.error(toUserMessage(error, '取消失败，稍后再试。'))
  } finally {
    busy.value = false
  }
}

async function onDelete() {
  const target = props.schedule
  if (!target) return
  try {
    await ElMessageBox.confirm(`删除后这条日程不再出现在日历里，且不可恢复。`, `删除「${target.name}」`, {
      confirmButtonText: '删除',
      cancelButtonText: '不删了',
      type: 'warning',
    })
  } catch {
    return
  }
  busy.value = true
  try {
    await deleteScheduleApi(target.id)
    ElMessage.success('已删除。')
    emit('update:schedule', null)
    emit('changed')
  } catch (error) {
    ElMessage.error(toUserMessage(error, '删除失败，稍后再试。'))
  } finally {
    busy.value = false
  }
}

function onEdit() {
  editVisible.value = true
}

/** 编辑保存后：重拉当前这条，抽屉里立刻看到新值 */
async function onSaved(id: number) {
  await refreshSelf(id)
}

// 抽屉每打开一条新的日程，就确认用户名单可用（首次查一次，之后命中缓存）
watch(
  () => props.schedule?.id,
  (id) => {
    if (id !== undefined) void ensureNicknames()
  },
  { immediate: true },
)
</script>

<template>
  <el-drawer
    v-model="open"
    size="480px"
    :with-header="false"
    :append-to-body="true"
    class="schedule-detail"
    direction="rtl"
  >
    <div v-if="schedule" class="detail">
      <header class="detail__head">
        <div class="detail__meta">
          <DsStatusTag v-if="tone" :tone="tone.tone" :label="tone.label" size="sm" :with-dot="true" />
          <span class="detail__kind">{{ kindLabel }}</span>
          <span class="detail__priority">{{ SCHEDULE_PRIORITY_LABEL[priority] }}优先级</span>
        </div>
        <h2 class="detail__title">{{ schedule.name }}</h2>
        <p class="detail__range">{{ rangeText }}</p>
      </header>

      <section class="detail__section">
        <h3 class="detail__label">参与人</h3>
        <div v-if="participants.length" class="detail__people">
          <div v-for="group in participants" :key="group.role" class="detail__people-row">
            <span class="detail__people-role">{{ group.label }}</span>
            <span class="detail__people-names">{{ group.names.join('、') }}</span>
          </div>
        </div>
        <p v-else class="detail__muted">还没有挂参与人。挂上之后他们会收到提醒。</p>
      </section>

      <section class="detail__section">
        <h3 class="detail__label">提醒</h3>
        <ul v-if="reminders.length" class="detail__reminders">
          <li v-for="item in reminders" :key="item.id" class="detail__reminder">
            <span class="detail__reminder-text">{{ item.text }}</span>
            <span class="detail__reminder-time">{{ item.trigger }}</span>
            <DsStatusTag :tone="item.tone" :label="item.status" size="sm" />
          </li>
        </ul>
        <p v-else class="detail__muted">这条日程没有提醒。改期后会按新时间重建提醒。</p>
      </section>

      <section v-if="schedule.description" class="detail__section">
        <h3 class="detail__label">备注</h3>
        <p class="detail__description">{{ schedule.description }}</p>
      </section>

      <footer class="detail__footer">
        <el-button v-if="cancellable" :disabled="busy" @click="onCancel">取消这条日程</el-button>
        <span v-if="!cancellable" class="detail__footer-hint">
          {{ schedule.status === 2 ? '这条已经取消了。' : '已完成的日程不用取消。' }}
        </span>
        <el-button :disabled="busy" @click="onEdit">编辑</el-button>
        <el-button type="danger" plain :disabled="busy" @click="onDelete">删除</el-button>
        <el-button type="primary" text @click="open = false">关闭</el-button>
      </footer>

      <ScheduleCreateForm v-if="editVisible" v-model="editVisible" :schedule="schedule" @saved="onSaved" />
    </div>
  </el-drawer>
</template>

<style scoped lang="scss">
.detail {
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
  min-height: 100%;
}

.detail__head {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}

.detail__meta {
  display: flex;
  align-items: center;
  gap: var(--space-3);
}

.detail__kind,
.detail__priority {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.detail__title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  line-height: var(--line-height-tight);
  letter-spacing: var(--letter-spacing-tight);
  color: var(--color-fg);
}

.detail__range {
  margin: 0;
  font-family: var(--font-mono);
  font-size: var(--font-size-12);
  font-variant-numeric: tabular-nums;
  color: var(--color-fg-secondary);
}

.detail__section {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  padding-top: var(--space-4);
  border-top: 1px solid var(--color-line);
}

.detail__label {
  margin: 0;
  font-size: var(--font-size-12);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.detail__people {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
}

.detail__people-row {
  display: flex;
  gap: var(--space-3);
  font-size: var(--font-size-13);
  line-height: var(--line-height-ui);
}

.detail__people-role {
  flex: none;
  width: 56px;
  color: var(--color-fg-secondary);
  font-size: var(--font-size-12);
}

.detail__people-names {
  color: var(--color-fg);
  min-width: 0;
}

.detail__reminders {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}

.detail__reminder {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  min-height: 32px;
  border-bottom: 1px solid var(--color-line);

  &:last-child {
    border-bottom: none;
  }
}

.detail__reminder-text {
  font-size: var(--font-size-13);
  color: var(--color-fg);
}

.detail__reminder-time {
  flex: 1;
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  font-variant-numeric: tabular-nums;
  color: var(--color-fg-secondary);
}

.detail__description {
  margin: 0;
  font-size: var(--font-size-13);
  line-height: var(--line-height-body);
  color: var(--color-fg);
  white-space: pre-wrap;
}

.detail__muted,
.detail__note {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.detail__note {
  color: var(--color-fg-secondary);
}

.detail__footer {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  flex-wrap: wrap;
  margin-top: auto;
  padding-top: var(--space-4);
  border-top: 1px solid var(--color-line);
}

.detail__footer-hint {
  flex: 1;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}
</style>
