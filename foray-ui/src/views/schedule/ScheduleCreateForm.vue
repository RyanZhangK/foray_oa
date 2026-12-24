<script setup lang="ts">
/**
 * 新建 / 编辑日程（同一个弹窗两种用途）
 *
 * 字段和后端 ForayScheduleCreateReqVO / UpdateReqVO 一一对应，没有为了好看多出来的输入。
 * 时间在界面上是「日期 + 时刻」，提交时拆成 startDate / startTime（+ 跨天时的 endDate / endTime）：
 *   - LocalDate → "yyyy-MM-dd"；LocalDateTime → "yyyy-MM-dd HH:mm:ss"（toLocalDateTime，空格格式，别换成 ISO）；
 *   - 全天（precision 1）：只发日期，**不发** startTime/endTime —— 后端 @AssertTrue 会拒；
 *   - 时间段（type 2）必须带结束日期，且结束不早于开始；同一天时结束时刻要晚于开始。
 *
 * 编辑分两步打接口，因为后端把它们拆成了两个用例：
 *   PUT /update           名称 / 描述 / 优先级 / 参与人（参与人走 /update-participants 整体替换）
 *   PUT /update-time      改期 —— 它会作废旧提醒并按新时间重建，所以只有时间真变了才发
 * 顺序上先改期再改其余字段：改期失败时其余字段也不会被写，避免半改。
 */
import { computed, nextTick, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import {
  createScheduleApi,
  getScheduleApi,
  SCHEDULE_PRIORITY_LABEL,
  SCHEDULE_PRIORITY_ORDER,
  toSchedulePriority,
  updateScheduleApi,
  updateScheduleParticipantsApi,
  updateScheduleTimeApi,
  type ScheduleParticipantSaveVO,
  type ScheduleSaveVO,
  type ScheduleType,
  type ScheduleVO,
} from '@/api/schedule'
import { getUserSimpleListApi, type UserSimpleVO } from '@/api/user'
import { useUserStore } from '@/stores/user'
import { toISODate, toLocalDateTime } from '@/utils/format'
import { toUserMessage } from '@/utils/error'
import { resolveScheduleMoment } from '@/utils/schedule-time'

const props = defineProps<{
  /** 弹窗开关（v-model） */
  modelValue: boolean
  /** 传了就是编辑这条，不传是新建 */
  schedule?: ScheduleVO | null
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  /** 保存成功：新建返回新 id，编辑返回原 id */
  saved: [id: number]
}>()

const open = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit('update:modelValue', value),
})

const editing = computed(() => Boolean(props.schedule?.id))
const title = computed(() => (editing.value ? '编辑日程' : '新建日程'))

interface FormState {
  name: string
  description: string
  type: ScheduleType
  /** 起止用 Date：el-date-picker 原生给 Date，比字符串好比较先后 */
  startAt: Date
  endAt: Date
  priority: string
  ownerUserId: number | undefined
  participantIds: number[]
}

function defaultStart(): Date {
  const d = new Date()
  d.setMinutes(0, 0, 0)
  d.setHours(d.getHours() + 1)
  return d
}

function defaultEnd(start: Date, type: ScheduleType): Date {
  // 时间点默认就是开始那一刻；时间段默认两小时后
  return type === 1 ? new Date(start) : new Date(start.getTime() + 2 * 3600_000)
}

const form = reactive<FormState>({
  name: '',
  description: '',
  type: 1,
  startAt: defaultStart(),
  endAt: new Date(),
  priority: 'NORMAL',
  ownerUserId: undefined,
  participantIds: [],
})

const formRef = ref<FormInstance>()
const submitting = ref(false)

const userStore = useUserStore()
const users = ref<UserSimpleVO[]>([])
const usersLoading = ref(false)

const priorityOptions = computed(() =>
  [...SCHEDULE_PRIORITY_ORDER].reverse().map((p) => ({ value: p, label: SCHEDULE_PRIORITY_LABEL[p] })),
)

/** 负责人下拉：当前用户缺席时（权限看不到自己）也留一条，别让默认值变成空白 */
const ownerOptions = computed(() => {
  const list = [...users.value]
  const me = userStore.user
  if (me && !list.some((u) => u.id === me.id)) list.unshift({ id: me.id, nickname: me.nickname })
  return list
})

const participantOptions = computed(() =>
  users.value
    .filter((u) => u.id !== form.ownerUserId)
    .map((u) => ({ value: u.id, label: u.nickname })),
)

async function loadUsers() {
  if (users.value.length || usersLoading.value) return
  usersLoading.value = true
  try {
    users.value = await getUserSimpleListApi()
  } catch (error) {
    // 参与人取不到不阻塞新建：负责人仍有默认值，界面上会说明「名单没取到」
    ElMessage.error(toUserMessage(error, '用户名单没取到，参与人暂时选不了。'))
  } finally {
    usersLoading.value = false
  }
}

/** 打开弹窗时把数据灌进表单：新建给默认值，编辑从详情接口取最新一条（列表里的可能已过期） */
async function reset() {
  const target = props.schedule
  void loadUsers()
  if (!target) {
    const start = defaultStart()
    Object.assign(form, {
      name: '',
      description: '',
      type: 1,
      startAt: start,
      endAt: defaultEnd(start, 1),
      priority: 'NORMAL',
      ownerUserId: userStore.user?.id,
      participantIds: [],
    } satisfies FormState)
    formRef.value?.clearValidate()
    return
  }
  Object.assign(form, {
    name: target.name,
    description: target.description ?? '',
    type: target.type,
    priority: toSchedulePriority(target.priority),
    ownerUserId: target.ownerUserId ?? userStore.user?.id,
    participantIds: (target.participants ?? [])
      .filter((p) => p.userId !== target.ownerUserId && p.role !== 1)
      .map((p) => p.userId),
  } satisfies Partial<FormState>)
  // 时间从解析结果取（后端不回填 startDate/startAt，见 utils/schedule-time.ts）
  const moment = resolveScheduleMoment(target)
  const start = moment?.start ?? defaultStart()
  const end = moment && !moment.point && moment.end > start ? moment.end : defaultEnd(start, target.type)
  form.startAt = start
  form.endAt = end
  await nextTick()
  formRef.value?.clearValidate()
  // 编辑时再取一次最新详情：别人可能刚改过
  try {
    const fresh = await getScheduleApi(target.id)
    const freshMoment = resolveScheduleMoment(fresh)
    if (freshMoment) {
      form.startAt = freshMoment.start
      form.endAt = freshMoment.point ? freshMoment.start : freshMoment.end
    }
    form.name = fresh.name
    form.description = fresh.description ?? ''
    form.type = fresh.type
    form.priority = toSchedulePriority(fresh.priority)
    form.ownerUserId = fresh.ownerUserId ?? form.ownerUserId
    form.participantIds = (fresh.participants ?? [])
      .filter((p) => p.userId !== fresh.ownerUserId && p.role !== 1)
      .map((p) => p.userId)
  } catch {
    // 取不到最新就用列表里那份，不打断编辑
  }
}

watch(
  () => props.modelValue,
  (visible) => {
    if (visible) void reset()
  },
)

/** 时间点：结束跟着开始走，不给用户一个假的「结束时间」输入 */
watch(
  () => form.startAt,
  (start) => {
    if (form.type === 1) form.endAt = new Date(start)
    else if (form.endAt.getTime() <= start.getTime()) form.endAt = defaultEnd(start, 2)
  },
)

watch(
  () => form.type,
  (type) => {
    if (type === 1) form.endAt = new Date(form.startAt)
    else if (form.endAt.getTime() <= form.startAt.getTime()) form.endAt = defaultEnd(form.startAt, 2)
  },
)

const rules: FormRules = {
  name: [
    { required: true, message: '给这条日程起个名字。', trigger: 'blur' },
    { max: 128, message: '名字最多 128 个字。', trigger: 'blur' },
  ],
  startAt: [{ required: true, message: '选个开始时间。', trigger: 'change' }],
}

/** 结束必须晚于开始（同一天看时刻，跨天看日期与时刻） */
function validateRange(): string | null {
  if (form.type !== 2) return null
  if (form.endAt.getTime() < form.startAt.getTime()) return '结束时间不能早于开始时间。'
  if (form.endAt.getTime() === form.startAt.getTime()) return '时间段的结束时间要晚于开始时间。'
  return null
}

const rangeError = computed(() => (props.modelValue ? validateRange() : null))

/** Date → "yyyy-MM-dd"，按本地日历取，不经 toISOString（那不是本地日期） */
const dateOf = (d: Date) => toISODate(d)
/** Date → "yyyy-MM-dd HH:mm:ss"（请求体的 LocalDateTime 只吃空格格式） */
const dateTimeOf = (d: Date) => toLocalDateTime(d)

function buildTimePayload() {
  const startDate = dateOf(form.startAt)
  const startTime = dateTimeOf(form.startAt)
  if (form.type === 1) {
    return { startDate, startTime, endDate: undefined, endTime: undefined, precision: 2 as const }
  }
  return {
    startDate,
    startTime,
    endDate: dateOf(form.endAt),
    endTime: dateTimeOf(form.endAt),
    precision: 2 as const,
  }
}

function buildParticipants(): ScheduleParticipantSaveVO[] {
  return form.participantIds
    .filter((id) => id !== form.ownerUserId)
    .map((userId) => ({ userId, role: 2 as const }))
}

const valid = computed(() => form.name.trim().length > 0 && !rangeError.value)

async function submit() {
  if (!formRef.value) return
  const formOk = await formRef.value.validate().catch(() => false)
  if (!formOk) return
  // 结束先于开始的问题挂在时间控件下面，不用 el-form 的规则（跨字段规则在 change 时机上不可靠）
  if (rangeError.value) {
    ElMessage.warning(rangeError.value)
    return
  }
  submitting.value = true
  try {
    const id = await save()
    ElMessage.success(editing.value ? '已保存。' : '日程建好了，提醒会自动跟上。')
    open.value = false
    emit('saved', id)
  } catch (error) {
    ElMessage.error(toUserMessage(error, '没保存成功，稍后再试。'))
  } finally {
    submitting.value = false
  }
}

async function save(): Promise<number> {
  const time = buildTimePayload()
  const participants = buildParticipants()
  const target = props.schedule

  if (!target) {
    const payload: ScheduleSaveVO = {
      name: form.name.trim(),
      description: form.description.trim() || undefined,
      type: form.type,
      priority: form.priority,
      ownerUserId: form.ownerUserId,
      participants,
      ...time,
    }
    return createScheduleApi(payload)
  }

  // ① 改期：只有时间真变了才发（它会作废旧提醒并重建，没必要多发一次接口）
  if (timeChanged(target)) {
    await updateScheduleTimeApi({
      id: target.id,
      startDate: time.startDate,
      startTime: time.startTime,
      endDate: time.endDate,
      endTime: time.endTime,
      precision: time.precision,
      type: form.type,
    })
  }

  // ② 其余字段
  await updateScheduleApi({
    id: target.id,
    name: form.name.trim(),
    description: form.description.trim() || undefined,
    type: form.type,
    priority: form.priority,
    ownerUserId: form.ownerUserId,
  })

  // ③ 参与人整体替换（负责人换人也要重发，后端的人选集合含负责人）
  await updateScheduleParticipantsApi({
    scheduleId: target.id,
    ownerUserId: form.ownerUserId ?? target.ownerUserId ?? 0,
    participants,
  })
  return target.id
}

/** 时间是否被改过：按分钟比较，避免秒级抖动误判 */
function timeChanged(target: ScheduleVO): boolean {
  const moment = resolveScheduleMoment(target)
  if (!moment) return true
  const same = (a: Date, b: Date) => Math.floor(a.getTime() / 60_000) === Math.floor(b.getTime() / 60_000)
  if (target.type !== form.type) return true
  if (!same(moment.start, form.startAt)) return true
  if (form.type === 1) return moment.end.getTime() !== moment.start.getTime()
  return !same(moment.end, form.endAt)
}

const isAllDayNote = computed(() =>
  form.type === 1 ? '时间点只占一刻，结束时间与开始相同。' : '跨天时把结束日期往后选。',
)
</script>

<template>
  <el-dialog v-model="open" :title="title" width="520px" :append-to-body="true" destroy-on-close>
    <el-form ref="formRef" :model="form" :rules="rules" label-position="top" :disabled="submitting">
      <el-form-item label="名称" prop="name">
        <el-input v-model="form.name" maxlength="128" show-word-limit placeholder="例如：联调验收-日程-排期评审" />
      </el-form-item>

      <el-form-item label="类型">
        <el-radio-group v-model="form.type">
          <el-radio :value="1">时间点</el-radio>
          <el-radio :value="2">时间段</el-radio>
        </el-radio-group>
      </el-form-item>

      <el-form-item label="开始" prop="startAt">
        <el-date-picker
          v-model="form.startAt"
          type="datetime"
          format="YYYY-MM-DD HH:mm"
          placeholder="选择开始时间"
          :clearable="false"
          class="form__picker"
        />
      </el-form-item>

      <el-form-item v-if="form.type === 2" label="结束" :error="rangeError ?? undefined">
        <el-date-picker
          v-model="form.endAt"
          type="datetime"
          format="YYYY-MM-DD HH:mm"
          placeholder="选择结束时间"
          :clearable="false"
          class="form__picker"
        />
      </el-form-item>

      <p class="form__hint">{{ isAllDayNote }}</p>

      <div class="form__row">
        <el-form-item label="优先级" class="form__row-item">
          <el-select v-model="form.priority" placeholder="选择优先级">
            <el-option v-for="opt in priorityOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
          </el-select>
        </el-form-item>

        <el-form-item label="负责人" class="form__row-item">
          <el-select
            v-model="form.ownerUserId"
            filterable
            :loading="usersLoading"
            placeholder="默认是你自己"
            no-data-text="名单没取到"
          >
            <el-option
              v-for="u in ownerOptions"
              :key="u.id"
              :label="u.id === userStore.user?.id ? `${u.nickname}（我）` : u.nickname"
              :value="u.id"
            />
          </el-select>
        </el-form-item>
      </div>

      <el-form-item label="参与人">
        <el-select
          v-model="form.participantIds"
          multiple
          filterable
          collapse-tags
          collapse-tags-tooltip
          :loading="usersLoading"
          :placeholder="usersLoading ? '正在取用户名单…' : '可以多选，留空也行'"
          no-data-text="名单没取到"
          class="form__picker"
        >
          <el-option v-for="opt in participantOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
        </el-select>
      </el-form-item>

      <el-form-item label="描述">
        <el-input
          v-model="form.description"
          type="textarea"
          :rows="3"
          maxlength="500"
          show-word-limit
          placeholder="要做什么、和谁对、卡在哪儿"
        />
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="open = false">取消</el-button>
      <el-button type="primary" :loading="submitting" :disabled="!valid" @click="submit">
        {{ editing ? '保存' : '创建' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped lang="scss">
.form__row {
  display: flex;
  gap: var(--space-4);
}

.form__row-item {
  flex: 1;
  min-width: 0;
}

.form__picker {
  width: 100%;
}

.form__hint {
  margin: calc(-1 * var(--space-2)) 0 var(--space-3);
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}
</style>