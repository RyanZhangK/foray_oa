<script setup lang="ts">
/**
 * 档位编辑抽屉（新建 / 编辑）
 *
 * 三件事都放在同一个抽屉里，顺序就是配置的思路：
 *   1. 这个档叫做什么、阈值多少 —— 阈值拆成「小时 + 分钟」两个输入框，
 *      旁边实时写一遍「= 1800 分钟 · 每周 30 小时」，用户不需要自己算 1800；
 *   2. 谁按这个档算 —— ALL 单选 / USERS 用户多选 / DEPTS 部门多选，
 *      切到 ALL 时挂靠列表直接清空（契约 §2.2：ALL 时 targets 必须为空，传了后端按参数错误处理）；
 *   3. 优先级与备注 —— 优先级只在多档命中同一个人时才决定谁说了算，所以旁边写清楚规则。
 *
 * 保存只走 api/attendance.ts；校验不通过就停在表单里并把第一个错误说到位，不发请求。
 * 用户 / 部门主数据各自失败时，挂靠那一块显示错误 + 重试，不退化成盲填编号。
 */
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import type { RuleAppliesTo, RuleSaveVO, RuleTargetType, RuleTargetVO, RuleVO } from '@/api/attendance'
import { createRuleApi, updateRuleApi } from '@/api/attendance'
import { getDeptSimpleListApi, type DeptSimpleVO } from '@/api/dept'
import { getUserSimpleListApi, type UserSimpleVO } from '@/api/user'
import {
  formatRequiredMinutes,
  isGradeTaken,
  joinMinutes,
  RULE_MINUTES_MAX,
  RULE_MINUTES_MIN,
  splitMinutes,
} from './helpers'

const props = defineProps<{
  modelValue: boolean
  /** 要编辑的档位；null = 新建 */
  rule: RuleVO | null
  /** 同一份列表（用于档位键重复的预检；最终以数据库唯一索引为准） */
  rules: RuleVO[]
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  saved: [id: number | null]
}>()

/**
 * 阈值两段输入。**允许为 null**：el-input-number 被清空时就是 null，这里如实保留 null，
 * 不在输入阶段把它抹平成 0 —— 抹平会让「我清空了小时框」变成「我要 0 小时」，而用户多半是
 * 想改个数字。null 在 validate() 里被拦下并给出明确提示，不走到 joinMinutes。
 */
interface FormState {
  name: string
  grade: string
  hours: number | null
  minutes: number | null
  appliesTo: RuleAppliesTo
  priority: number
  status: number
  remark: string
  targetIds: number[]
}

/** 档位键上限与后端 ForayAttendanceRuleSaveReqVO.grade 的 @Size(max = 32) / 建表 varchar(32) 一致 */
const GRADE_MAX_LENGTH = 32

function emptyForm(): FormState {
  return {
    name: '',
    grade: '',
    hours: 30,
    minutes: 0,
    appliesTo: 'ALL',
    priority: 0,
    status: 0,
    remark: '',
    targetIds: [],
  }
}

const form = reactive<FormState>(emptyForm())
const fieldErrors = reactive<Record<'name' | 'grade' | 'threshold' | 'targets', string>>({
  name: '',
  grade: '',
  threshold: '',
  targets: '',
})
const submitting = ref(false)
/** 保存失败的原因：留在抽屉里，让人改完再提交 */
const saveError = ref('')

/* ── 主数据：用户与部门只在真的需要时才拉，失败可重试 ─────────────────── */

const users = ref<UserSimpleVO[]>([])
const usersLoading = ref(false)
const usersError = ref('')
const depts = ref<DeptSimpleVO[]>([])
const deptsLoading = ref(false)
const deptsError = ref('')

async function loadUsers() {
  if (usersLoading.value) return
  usersLoading.value = true
  usersError.value = ''
  try {
    users.value = (await getUserSimpleListApi()) ?? []
  } catch (error) {
    users.value = []
    usersError.value = errText(error)
  } finally {
    usersLoading.value = false
  }
}

async function loadDepts() {
  if (deptsLoading.value) return
  deptsLoading.value = true
  deptsError.value = ''
  try {
    depts.value = (await getDeptSimpleListApi()) ?? []
  } catch (error) {
    depts.value = []
    deptsError.value = errText(error)
  } finally {
    deptsLoading.value = false
  }
}

function errText(error: unknown): string {
  return error instanceof Error && error.message ? error.message : '请求没有完成，稍后再试。'
}

/** 平铺部门 → 「研发部门 / 前端组」这种带父级路径的选项名，重名部门才分得清 */
const deptOptions = computed(() => {
  const byId = new Map(depts.value.map((d) => [d.id, d]))
  return depts.value.map((dept) => {
    const names: string[] = [dept.name]
    let cursor = byId.get(dept.parentId)
    let depth = 0
    while (cursor && depth < 6) {
      names.unshift(cursor.name)
      cursor = byId.get(cursor.parentId)
      depth += 1
    }
    return { ...dept, path: names.join(' / ') }
  })
})

/* ── 打开 / 切换编辑对象 ───────────────────────────────────────────────── */

const isEdit = computed(() => Boolean(props.rule?.id))

function hydrate() {
  Object.assign(form, emptyForm())
  for (const key of Object.keys(fieldErrors) as Array<keyof typeof fieldErrors>) fieldErrors[key] = ''
  saveError.value = ''
  const rule = props.rule
  if (rule) {
    const { hours, minutes } = splitMinutes(rule.requiredMinutesPerWeek)
    Object.assign(form, {
      name: rule.name,
      grade: rule.grade,
      hours,
      minutes,
      appliesTo: rule.appliesTo,
      priority: rule.priority,
      status: rule.status,
      remark: rule.remark ?? '',
      targetIds: (rule.targets ?? []).map((t) => t.targetId),
    })
  }
}

watch(
  () => [props.modelValue, props.rule] as const,
  ([open]) => {
    if (!open) return
    hydrate()
    if (form.appliesTo === 'USERS' && !users.value.length) void loadUsers()
    if (form.appliesTo === 'DEPTS' && !depts.value.length) void loadDepts()
  },
  { immediate: true },
)

/** 切到 ALL 清空挂靠；切到 USERS/DEPTS 先取主数据 */
function onScopeChange() {
  fieldErrors.targets = ''
  if (form.appliesTo === 'ALL') {
    form.targetIds = []
    return
  }
  form.targetIds = []
  if (form.appliesTo === 'USERS' && !users.value.length) void loadUsers()
  if (form.appliesTo === 'DEPTS' && !depts.value.length) void loadDepts()
}

/* ── 阈值：两段输入 → 分钟，旁边实时复述 ─────────────────────────────── */

/**
 * 两个框是否都填了数（清空 ≠ 0）。只认 number：null / undefined / NaN 一律算「没填」。
 * 这是唯一一处能判断「用户清空了框」的地方，validate() 与回显文案都读它。
 */
const thresholdFilled = computed(() => Number.isFinite(form.hours) && Number.isFinite(form.minutes))
const totalMinutes = computed(() => joinMinutes(form.hours, form.minutes))
const thresholdTooLong = computed(() => totalMinutes.value > RULE_MINUTES_MAX)
const thresholdTooShort = computed(() => totalMinutes.value < RULE_MINUTES_MIN)

/** 档位键的重名预检（编辑时排除自己） */
const gradeTaken = computed(() => isGradeTaken(props.rules, form.grade, props.rule?.id))

/* ── 校验与提交 ────────────────────────────────────────────────────────── */

function validate(): boolean {
  fieldErrors.name = form.name.trim() ? '' : '给这个档取个名字，比如「新队员磨合期」。'
  fieldErrors.grade = !form.grade.trim()
    ? '填一个稳定的英文键，比如 rookie。'
    : form.grade.trim().length > GRADE_MAX_LENGTH
      ? `档位键最多 ${GRADE_MAX_LENGTH} 个字符，现在有 ${form.grade.trim().length} 个。`
      : /\s/.test(form.grade) || form.grade !== form.grade.toLowerCase()
        ? '键只用小写字母、数字和下划线，不能带空格。'
        : gradeTaken.value
          ? '这个键已经被别的档占用了，换一个。'
          : ''
  // 顺序要紧：先判「框被清空」，再判范围。清空时 totalMinutes 是 0，若不先拦，
  // 用户会看到「阈值至少 1 分钟」——可他的意图是「我还没填」，提示词对不上动作。
  fieldErrors.threshold = !thresholdFilled.value
    ? '小时和分钟都要填；清空后请重新输入（要 0 就直接写 0，不用留空）。'
    : thresholdTooShort.value
      ? '阈值至少 1 分钟。'
      : thresholdTooLong.value
        ? '阈值最多 168 小时（10080 分钟），也就是一整周。'
        : ''
  fieldErrors.targets =
    form.appliesTo === 'USERS' && !form.targetIds.length
      ? '选至少一个人，否则这个档不会对任何人生效。'
      : form.appliesTo === 'DEPTS' && !form.targetIds.length
        ? '选至少一个部门，否则这个档不会对任何人生效。'
        : ''
  return !fieldErrors.name && !fieldErrors.grade && !fieldErrors.threshold && !fieldErrors.targets
}

function buildPayload(): RuleSaveVO {
  const targets: RuleSaveVO['targets'] =
    form.appliesTo === 'ALL'
      ? []
      : form.targetIds.map((targetId) => ({
          targetType: (form.appliesTo === 'USERS' ? 'USER' : 'DEPT') as RuleTargetType,
          targetId,
        }))
  const payload: RuleSaveVO = {
    name: form.name.trim(),
    grade: form.grade.trim(),
    requiredMinutesPerWeek: totalMinutes.value,
    appliesTo: form.appliesTo,
    priority: form.priority,
    status: form.status,
    targets,
  }
  // 备注：**永远显式带这个键**，不能用 `if (remark) payload.remark = remark`。
  // 那种写法下「用户主动清空备注」会让键消失，而 PUT 是全量覆盖、后端把 reqVO.getRemark()
  // 原样写进 DO —— null 会被 MyBatis-Plus 的 NOT_NULL 策略跳过，结果是旧备注原封不动留在库里，
  // 用户以为清掉了。这里把空值统一成 null 显式提交，语义 = 「这条档位没有备注」。
  payload.remark = form.remark.trim() || null
  if (isEdit.value && props.rule) payload.id = props.rule.id
  return payload
}

async function submit() {
  if (submitting.value) return
  saveError.value = ''
  if (!validate()) return
  submitting.value = true
  try {
    if (isEdit.value) {
      await updateRuleApi(buildPayload())
      ElMessage({ type: 'success', message: '档位已保存。', duration: 2400 })
      emit('saved', props.rule?.id ?? null)
    } else {
      const id = await createRuleApi(buildPayload())
      ElMessage({ type: 'success', message: '档位已创建。', duration: 2400 })
      emit('saved', typeof id === 'number' ? id : null)
    }
    close()
  } catch (error) {
    saveError.value = errText(error)
  } finally {
    submitting.value = false
  }
}

function close() {
  emit('update:modelValue', false)
}

/** 已选挂靠对象的展示名（按当前主数据查；主数据没到时退回编号，不显示空串） */
const selectedTargetNames = computed(() => {
  if (form.appliesTo === 'USERS') {
    const byId = new Map(users.value.map((u) => [u.id, u.nickname]))
    return form.targetIds.map((id) => byId.get(id) ?? `用户 #${id}`)
  }
  if (form.appliesTo === 'DEPTS') {
    const byId = new Map(deptOptions.value.map((d) => [d.id, d.path]))
    return form.targetIds.map((id) => byId.get(id) ?? `部门 #${id}`)
  }
  return [] as string[]
})

/** 编辑时后端回显的挂靠名单：主数据没到 / 主数据里没有这个人时，仍然要能看见「挂了谁」 */
const initialTargets = computed<RuleTargetVO[]>(() => props.rule?.targets ?? [])
</script>

<template>
  <el-drawer
    :model-value="modelValue"
    size="520px"
    direction="rtl"
    :with-header="false"
    :append-to-body="true"
    :close-on-click-modal="false"
    class="rule-drawer"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <form class="form" novalidate @submit.prevent="submit">
      <header class="form__head">
        <div>
          <h2 class="form__title">{{ isEdit ? '编辑档位' : '新建档位' }}</h2>
          <p class="form__desc">
            保存前先回预览面板核对这一周的阈值与结论 —— 预览读的是库里现有配置，你填的改动保存后才生效。
          </p>
        </div>
        <button type="button" class="form__close" aria-label="关闭" @click="close">×</button>
      </header>

      <div class="form__body">
        <label class="field">
          <span class="field__label">名称</span>
          <el-input v-model="form.name" placeholder="比如：新队员磨合期" size="default" />
          <span v-if="fieldErrors.name" class="field__error" role="alert">{{ fieldErrors.name }}</span>
        </label>

        <label class="field">
          <span class="field__label">档位键</span>
          <!-- maxlength 在输入层就挡住超长，validate() 里的长度判断兜住粘贴 / 程序回填 -->
          <el-input v-model="form.grade" :maxlength="GRADE_MAX_LENGTH" placeholder="比如：rookie" />
          <span class="field__hint">
            稳定英文标识，存下来后不随名称改，最多 {{ GRADE_MAX_LENGTH }} 个字符。默认档固定是
            <code>default</code>，它必须覆盖全部人员。
          </span>
          <span v-if="fieldErrors.grade" class="field__error" role="alert">{{ fieldErrors.grade }}</span>
        </label>

        <fieldset class="field field--group">
          <legend class="field__label">每周出勤阈值</legend>
          <div class="threshold">
            <label class="threshold__part">
              <el-input-number
                v-model="form.hours"
                :min="0"
                :max="168"
                :step="1"
                controls-position="right"
                placeholder="必填"
                aria-label="小时"
              />
              <span class="threshold__unit">小时</span>
            </label>
            <label class="threshold__part">
              <el-input-number
                v-model="form.minutes"
                :min="0"
                :max="59"
                :step="10"
                controls-position="right"
                placeholder="必填"
                aria-label="分钟"
              />
              <span class="threshold__unit">分钟</span>
            </label>
          </div>
          <!-- 清空后的回显不能写「= 0 分钟」：那正好就是被审查抓到的误导 -->
          <p v-if="!thresholdFilled" class="threshold__echo threshold__echo--notice is-invalid" role="alert">
            请把小时和分钟都填上（要 0 就写 0）。留空不会被当成 0 提交。
          </p>
          <p v-else class="threshold__echo" :class="{ 'is-invalid': thresholdTooShort || thresholdTooLong }">
            = {{ totalMinutes }} 分钟 · 每周 {{ formatRequiredMinutes(totalMinutes) }}
          </p>
          <span class="field__hint">填小时和分钟就够了，分钟数不用你换算。</span>
          <span v-if="fieldErrors.threshold" class="field__error" role="alert">{{
            fieldErrors.threshold
          }}</span>
        </fieldset>

        <fieldset class="field field--group">
          <legend class="field__label">适用范围</legend>
          <el-radio-group v-model="form.appliesTo" class="scope" @change="onScopeChange">
            <el-radio value="ALL">全部人员</el-radio>
            <el-radio value="USERS">指定人</el-radio>
            <el-radio value="DEPTS">指定部门</el-radio>
          </el-radio-group>

          <p v-if="form.appliesTo === 'ALL'" class="field__hint">
            所有人先按这个档算，除非有人命中优先级更高的档。
          </p>

          <template v-else>
            <div v-if="form.appliesTo === 'USERS'">
              <div v-if="usersError" class="picker-error">
                <span role="alert">人员名单没取到：{{ usersError }}</span>
                <el-button size="small" @click="loadUsers">重新获取</el-button>
              </div>
              <el-select
                v-else
                v-model="form.targetIds"
                multiple
                filterable
                :loading="usersLoading"
                :reserve-keyword="false"
                placeholder="搜索姓名后多选"
                class="picker"
              >
                <el-option
                  v-for="user in users"
                  :key="user.id"
                  :label="user.deptName ? `${user.nickname} · ${user.deptName}` : user.nickname"
                  :value="user.id"
                />
              </el-select>
            </div>
            <div v-else>
              <div v-if="deptsError" class="picker-error">
                <span role="alert">部门列表没取到：{{ deptsError }}</span>
                <el-button size="small" @click="loadDepts">重新获取</el-button>
              </div>
              <el-select
                v-else
                v-model="form.targetIds"
                multiple
                filterable
                :loading="deptsLoading"
                :reserve-keyword="false"
                placeholder="搜索部门后多选"
                class="picker"
              >
                <el-option v-for="dept in deptOptions" :key="dept.id" :label="dept.path" :value="dept.id" />
              </el-select>
            </div>
            <span v-if="fieldErrors.targets" class="field__error" role="alert">{{
              fieldErrors.targets
            }}</span>
            <ul v-if="selectedTargetNames.length" class="targets" aria-label="已选的挂靠对象">
              <li v-for="(name, index) in selectedTargetNames" :key="`${index}-${name}`">{{ name }}</li>
            </ul>
            <p v-if="!selectedTargetNames.length && initialTargets.length && isEdit" class="field__hint">
              当前挂着 {{ initialTargets.length }} 个对象（{{
                initialTargets.map((t) => t.targetName ?? t.targetId).join('、')
              }}），
              但它们的编号不在这次取到的名单里。保存会按上面已选框整体重写挂靠，直接保存会把这些挂靠清掉。
            </p>
          </template>
        </fieldset>

        <div class="row">
          <label class="field">
            <span class="field__label">优先级</span>
            <el-input-number
              v-model="form.priority"
              :min="0"
              :max="9999"
              :step="1"
              controls-position="right"
            />
            <span class="field__hint">数字大的先算。同一个人命中多个档时，只按优先级最高的那个。</span>
          </label>
          <label class="field">
            <span class="field__label">状态</span>
            <el-select v-model="form.status" class="status-select">
              <el-option label="启用" :value="0" />
              <el-option label="停用" :value="1" />
            </el-select>
            <span class="field__hint">停用后不再参与计算，配置留着不删。</span>
          </label>
        </div>

        <label class="field">
          <span class="field__label">备注</span>
          <el-input
            v-model="form.remark"
            type="textarea"
            :rows="3"
            maxlength="255"
            show-word-limit
            placeholder="为什么设这个阈值，写给下一个改它的人看"
          />
        </label>
      </div>

      <footer class="form__foot">
        <p v-if="saveError" class="form__error" role="alert">保存没成功：{{ saveError }}</p>
        <div class="form__actions">
          <el-button :disabled="submitting" @click="close">取消</el-button>
          <el-button type="primary" native-type="submit" :loading="submitting">
            {{ isEdit ? '保存改动' : '创建档位' }}
          </el-button>
        </div>
      </footer>
    </form>
  </el-drawer>
</template>

<style scoped lang="scss">
.form {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
  min-height: 100%;
}

.form__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  padding-bottom: var(--space-3);
  border-bottom: 1px solid var(--color-line);
}

.form__title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  letter-spacing: var(--letter-spacing-tight);
  color: var(--color-fg);
}

.form__desc {
  margin: var(--space-1) 0 0;
  max-width: var(--measure);
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.form__close {
  flex: none;
  width: 24px;
  height: 24px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--color-fg-secondary);
  font-size: var(--font-size-17);
  line-height: 1;
  cursor: pointer;
  transition: var(--transition-color);
}

.form__close:hover {
  background: var(--color-hover);
  color: var(--color-fg);
}

.form__body {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}

.field {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  min-width: 0;
}

.field--group {
  margin: 0;
  padding: 0;
  border: 0;
}

.field__label {
  padding: 0;
  font-size: var(--font-size-12);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.field__hint {
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.field__hint code {
  font-family: var(--font-mono);
  color: var(--color-fg);
}

.field__error {
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-on-surface-fault);
}

.threshold {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-3);
}

.threshold__part {
  display: flex;
  align-items: center;
  gap: var(--space-2);
}

.threshold__unit {
  font-size: var(--font-size-13);
  color: var(--color-fg-secondary);
}

.threshold__echo {
  margin: 0;
  font-family: var(--font-mono);
  font-size: var(--font-size-12);
  font-variant-numeric: var(--font-numeric);
  color: var(--color-fg);
  transition: var(--transition-color);
}

.threshold__echo.is-invalid {
  color: var(--color-on-surface-fault);
}

/* 「清空了框」这条提示是一句话，不是数值回显：退出等宽数字，按正文错的排法走，
   否则中文句子会被等宽字体的行长和字宽拖得像一行代码 */
.threshold__echo--notice {
  font-family: var(--font-sans);
  line-height: var(--line-height-body);
}

.scope {
  flex-wrap: wrap;
}

.picker {
  width: 100%;
}

.picker-error {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-3);
  font-size: var(--font-size-12);
  color: var(--color-on-surface-fault);
}

.targets {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  margin: 0;
  padding: 0;
  list-style: none;
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

.row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: var(--space-4);
}

@media (max-width: 560px) {
  .row {
    grid-template-columns: minmax(0, 1fr);
  }
}

.status-select {
  width: 100%;
}

.form__foot {
  position: sticky;
  bottom: 0;
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  margin-top: auto;
  padding-top: var(--space-3);
  border-top: 1px solid var(--color-line);
  background: var(--color-glass-raise);
}

.form__error {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-on-surface-fault);
}

.form__actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--space-2);
}
</style>
