<script setup lang="ts">
/**
 * 补卡对话框 —— 三个入口共用这一份（周表某天、本周打卡卡的「补卡」、周表点行）
 *
 * 后端只有两种「补卡」，界面上必须分清，不许套「已提交审批」这种不存在的语义：
 *   1. 新增补录：走 POST /punch + clientRequestId 幂等。给**今天**、**没有相反类型记录**时用；
 *      后端不存在「补过去某一天」的入口，所以按钮只在本模式下可提交，日期固定为今天。
 *   2. 更正已有记录：走 POST /punch/{id}/correction。后端追加一条 source=3 的记录、
 *      把原记录标成 status=1（已作废），correctedFromId 指向原记录 —— 直接生效，靠留痕追溯。
 *
 * 校验在提交前做：时间不能在未来、原因必填（≤255）；更正还要提醒「不能落到更早的一周」。
 */
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  correctPunchApi,
  PUNCH_SOURCE_LABEL,
  PUNCH_TYPE_LABEL,
  punchApi,
  type AttendancePunchVO,
  type PunchType,
} from '@/api/attendance'
import { formatDate, formatWeekday, formatTime, toISODate } from '@/utils/format'
import { toIsoDateTimeString } from './helpers'

const props = withDefaults(
  defineProps<{
    /** v-model：是否打开 */
    modelValue: boolean
    /** 要补卡的那一天（`YYYY-MM-DD`） */
    workDate: string
    /** 那一天已有的打卡（含作废的）：用来选「更正哪一条」，以及判断今天是否已有相反类型 */
    punches: AttendancePunchVO[]
    /** 当前登录用户 id：只用来拼幂等键 */
    userId: number | null
    /** 当前查看的一周（提醒「更正不能落到更早的周」） */
    weekStart: string
  }>(),
  {},
)

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  /** 新增补录成功：父页刷新打卡 + 周数据 */
  saved: []
  /** 更正成功：父页刷新打卡 + 周数据 */
  corrected: []
}>()

type Mode = 'create' | 'correction'

const visible = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit('update:modelValue', value),
})

const now = new Date()
const todayIso = toISODate(now)

/** 这一段 `YYYY-MM-DDTHH:mm:ss` 在 UI 上展示成「11/30 周一 09:00」 */
function stampText(value: string): string {
  const iso = value.replace(' ', 'T')
  return `${formatDate(iso.slice(0, 10))} ${formatWeekday(iso.slice(0, 10))} ${formatTime(iso)}`
}

function pad(n: number): string {
  return String(n).padStart(2, '0')
}

/** 默认时间：今天取此刻，其它天取 18:00（大多数人补的是签退） */
function defaultTimeOf(workDate: string): string {
  if (workDate === todayIso) return `${pad(now.getHours())}:${pad(now.getMinutes())}`
  return '18:00'
}

const form = reactive({
  mode: 'create' as Mode,
  /** 更正：选中的那条原始记录 */
  targetId: undefined as number | undefined,
  type: 2 as PunchType,
  date: todayIso,
  time: defaultTimeOf(todayIso),
  reason: '',
})

const submitting = ref(false)

/** 那一天能更正的记录：本人、未作废、且本身不是更正出来的（后端 PUNCH_NOT_CORRECTABLE） */
const correctable = computed(() =>
  props.punches
    .filter((p) => p.status === 0 && !p.correctedFromId)
    .sort((a, b) => a.punchTime.localeCompare(b.punchTime)),
)

/** 今天还有一段没签退：新增补录没意义（该点「签退」），让用户去更正那条签到 */
const openInToday = computed(() => {
  const active = props.punches
    .filter((p) => p.status === 0)
    .sort((a, b) => a.punchTime.localeCompare(b.punchTime))
  const last = active[active.length - 1]
  return last?.punchType === 1
})

const createAllowed = computed(() => props.workDate === todayIso && !openInToday.value)
const canCreate = computed(() => createAllowed.value && !!props.userId)
const canCorrect = computed(() => correctable.value.length > 0)

/** 打开时重置：哪天有可更正的记录，就默认停在更正上 */
watch(
  () => props.modelValue,
  (open) => {
    if (!open) return
    form.targetId = undefined
    form.reason = ''
    form.date = props.workDate
    form.time = defaultTimeOf(props.workDate)
    const preferred = openInToday.value && props.workDate === todayIso ? 1 : 2
    form.type = preferred
    form.mode = canCorrect.value ? 'correction' : 'create'
    if (form.mode === 'correction' && correctable.value.length) pickTarget(correctable.value[0])
  },
)

function onTargetChange(value: unknown) {
  const found = correctable.value.find((punch) => punch.id === Number(value))
  if (found) pickTarget(found)
}

function pickTarget(punch: AttendancePunchVO) {
  form.targetId = punch.id
  form.type = punch.punchType
  const iso = toIsoDateTimeString(punch.punchTime)
  form.date = iso.slice(0, 10)
  form.time = iso.slice(11, 16)
}

function onModeChange(value: string | number | boolean | undefined) {
  const mode: Mode = value === 'correction' ? 'correction' : 'create'
  form.mode = mode
  form.reason = ''
  if (mode === 'create') {
    form.date = todayIso
    form.time = defaultTimeOf(todayIso)
    form.type = openInToday.value ? 2 : 1
  } else if (!form.targetId && correctable.value.length) {
    pickTarget(correctable.value[0])
  }
}

/** 提交给后端的更正时刻：date + time 拼成 ISO（`YYYY-MM-DDTHH:mm:ss`） */
const composed = computed(() => (form.date && form.time ? `${form.date}T${form.time}:00` : ''))

const trimmedReason = computed(() => form.reason.trim())

const formError = computed(() => {
  if (form.mode === 'create' && !canCreate.value) return '这条记录不能在这里新增。'
  if (form.mode === 'correction' && !form.targetId) return '先选一条要更正的记录。'
  if (!form.date || !form.time) return '日期和时间都要填。'
  if (new Date(`${form.date}T${form.time}:00`).getTime() > Date.now()) return '时间不能在未来。'
  if (form.mode === 'correction' && form.date < props.weekStart) {
    return '更正不能落到更早的一周：那一周已经有结论，换一周的入口去改。'
  }
  if (!trimmedReason.value) return '原因必填：这是唯一会改变「谁、几点打的卡」的操作，必须留痕。'
  if (trimmedReason.value.length > 255) return '原因最多 255 字。'
  return ''
})

const hintText = computed(() => {
  if (form.mode === 'create') {
    return createAllowed.value
      ? '今天还没有签退记录，补录会新增一条今天的打卡，立刻计入本周工时。'
      : props.workDate !== todayIso
        ? '后端的补卡只能新增「此刻」的打卡，补过去某天请用「更正已有记录」。'
        : '今天最后一条是签到、还没签退：去「本周打卡」点「签退」，或在这里更正那条签到。'
  }
  const target = correctable.value.find((p) => p.id === form.targetId)
  return target
    ? `原记录 ${stampText(target.punchTime)} ${PUNCH_TYPE_LABEL[target.punchType]} 会被标记为已作废，另存一条「更正记录」指向它。`
    : '选一条记录来更正。'
})

/** 幂等键：同一用户 + 类型 + 日期，双击重放只会落一条；超过 64 字会被后端拒 */
function newClientRequestId(type: PunchType, workDate: string): string {
  return `punch-${props.userId}-${type}-${workDate}-${Date.now()}`.slice(0, 64)
}

async function submit() {
  if (submitting.value || formError.value) return
  submitting.value = true
  try {
    if (form.mode === 'create') {
      await punchApi({
        punchType: form.type,
        clientRequestId: newClientRequestId(form.type, todayIso),
        source: 1,
        deviceId: 'web',
      })
      ElMessage({ type: 'success', message: `已补录 ${PUNCH_TYPE_LABEL[form.type]}。`, duration: 2400 })
      visible.value = false
      emit('saved')
    } else {
      if (!form.targetId) return
      await correctPunchApi(form.targetId, {
        newPunchTime: composed.value,
        newPunchType: form.type,
        reason: trimmedReason.value,
      })
      ElMessage({
        type: 'success',
        message: `已更正为 ${stampText(composed.value)}，原记录已作废并留痕。`,
        duration: 2600,
      })
      visible.value = false
      emit('corrected')
    }
  } catch (error) {
    ElMessage({
      type: 'error',
      message: `补卡失败：${error instanceof Error ? error.message : '请求没有完成。'}`,
      duration: 4000,
    })
  } finally {
    submitting.value = false
  }
}

const dayText = computed(() => `${formatDate(props.workDate)} ${formatWeekday(props.workDate)}`)

defineExpose({ open: () => (visible.value = true) })
</script>

<template>
  <el-dialog v-model="visible" title="补卡" width="460px" :close-on-click-modal="!submitting" append-to-body>
    <div class="pc">
      <div class="pc__modes" role="radiogroup" aria-label="补卡方式">
        <el-radio-group :model-value="form.mode" size="small" @change="onModeChange">
          <el-radio-button value="create" :disabled="!canCreate">今天补录</el-radio-button>
          <el-radio-button value="correction" :disabled="!canCorrect">更正已有记录</el-radio-button>
        </el-radio-group>
        <span class="pc__day">{{ dayText }}</span>
      </div>

      <template v-if="form.mode === 'correction'">
        <el-form label-position="top" size="small" class="pc__form">
          <el-form-item label="要更正的记录">
            <el-select
              :model-value="form.targetId"
              placeholder="选一条打卡"
              class="pc__wide"
              @update:model-value="onTargetChange"
            >
              <el-option
                v-for="punch in correctable"
                :key="punch.id"
                :value="punch.id"
                :label="`${stampText(punch.punchTime)} ${PUNCH_TYPE_LABEL[punch.punchType]}`"
              >
                <span class="pc__opt">{{ stampText(punch.punchTime) }} {{ PUNCH_TYPE_LABEL[punch.punchType] }}</span>
                <span class="pc__opt-src">{{ PUNCH_SOURCE_LABEL[(punch.source ?? 1) as 1 | 2 | 3 | 4] }}</span>
              </el-option>
            </el-select>
          </el-form-item>
        </el-form>
      </template>

      <el-form label-position="top" size="small" class="pc__form">
        <el-form-item label="打卡类型">
          <el-radio-group v-model="form.type">
            <el-radio :value="1">签到</el-radio>
            <el-radio :value="2">签退</el-radio>
          </el-radio-group>
        </el-form-item>
        <div class="pc__row">
          <el-form-item label="日期">
            <el-date-picker
              v-model="form.date"
              type="date"
              value-format="YYYY-MM-DD"
              :disabled-date="(d: Date) => d.getTime() > Date.now()"
              :disabled="form.mode === 'create'"
              class="pc__date"
            />
          </el-form-item>
          <el-form-item label="时间">
            <el-time-picker
              v-model="form.time"
              format="HH:mm"
              value-format="HH:mm"
              :clearable="false"
              class="pc__time"
            />
          </el-form-item>
        </div>
        <el-form-item label="原因（必填）">
          <el-input
            v-model="form.reason"
            type="textarea"
            :rows="2"
            maxlength="255"
            show-word-limit
            placeholder="例如：漏签退，实际 18:30 离开"
          />
        </el-form-item>
      </el-form>

      <p class="pc__hint">{{ hintText }}</p>
      <p v-if="formError" class="pc__error" role="alert">{{ formError }}</p>
    </div>

    <template #footer>
      <el-button size="small" :disabled="submitting" @click="visible = false">取消</el-button>
      <el-button size="small" type="primary" :loading="submitting" :disabled="!!formError" @click="submit">
        {{ form.mode === 'create' ? '补录打卡' : '提交更正' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped lang="scss">
.pc {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}

.pc__modes {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  flex-wrap: wrap;
}

.pc__day {
  font-family: var(--font-mono);
  font-size: var(--font-size-12);
  font-variant-numeric: var(--font-numeric);
  color: var(--color-fg-secondary);
}

.pc__form {
  display: flex;
  flex-direction: column;
}

.pc__row {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr);
  gap: var(--space-3);
}

.pc__wide,
.pc__date {
  width: 100%;
}

.pc__time {
  width: 100%;
}

.pc__opt {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
}

.pc__opt-src {
  float: right;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.pc__hint {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.pc__error {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-on-surface-fault);
}
</style>