<script setup lang="ts">
/**
 * 新建采购单据（表单骨架）
 *
 * 字段对齐 ProcurementApplicationSaveVO：season / category1 / remark / items[]
 * 单据号不在这里填 —— 服务端按「季节-分类缩写-流水」生成，提交成功后才落定；
 * 这里只做一次预估（"预计 2027-BZJ-0001"），并写明"提交后由服务端生成"。
 *
 * 合计是明细之和（单价 × 数量，保留两位），和后端 BigDecimal 汇总同口径；
 * 不在表单里单独填合计，避免两个数打架。
 *
 * 提交：父组件走真实接口（create → submit），表单只负责校验并 emit 载荷；
 * 提交中按钮 loading + 禁用（父组件的 submitting），避免重复点击产生两张单。
 */
import { computed, ref, watch } from 'vue'
import {
  isEditableStatus,
  type ProcurementApplicationSaveVO,
  type ProcurementItemSaveVO,
  type ProcurementStatus,
} from '@/api/procurement'
import { PROCUREMENT_CATEGORIES, formatApplicationNo, lineAmount } from '@/api/procurement-rules'
import { formatAmount } from '@/utils/format'

const props = withDefaults(
  defineProps<{
    open: boolean
    /** 编辑已有单据时传进来（只有草稿/已驳回能编辑） */
    initial?: {
      id: number
      season?: string
      category1?: string
      remark?: string
      businessStatus: ProcurementStatus
      items?: ProcurementItemSaveVO[]
    } | null
    /** 预估单号用的同季节同分类最大流水（由父组件按已有单据算） */
    nextSeq?: number
    /** 当前登录人昵称（来自登录态 + /system/user/simple-list，不是 mock） */
    currentUserName?: string
    submitting?: boolean
  }>(),
  { initial: null, nextSeq: 1, currentUserName: '—', submitting: false },
)

const emit = defineEmits<{
  'update:open': [value: boolean]
  /** 提交出去的载荷（父组件负责调接口） */
  submit: [payload: ProcurementApplicationSaveVO, action: 'draft' | 'submit']
  'save-draft': [payload: ProcurementApplicationSaveVO]
  /** 季节/分类变了：父组件据此重算预估流水 */
  'change-header': [payload: { season: string; category1: string }]
}>()

interface LineDraft {
  key: number
  materialName: string
  spec: string
  unit: string
  quantity: number | null
  unitPrice: number | null
  remark: string
}

let lineSeed = 0
function blankLine(): LineDraft {
  lineSeed += 1
  return {
    key: lineSeed,
    materialName: '',
    spec: '',
    unit: '个',
    quantity: null,
    unitPrice: null,
    remark: '',
  }
}

/** 默认季节：下一年赛季（后端季节字段自由文本，仅作默认值，提交前会去掉「赛季」后缀由后端规范） */
const season = ref(props.initial?.season ?? `${new Date().getFullYear() + 1}赛季`)
const category1 = ref(props.initial?.category1 ?? PROCUREMENT_CATEGORIES[1]?.value ?? '标准件')
const remark = ref(props.initial?.remark ?? '')
const lines = ref<LineDraft[]>(
  props.initial?.items?.length
    ? props.initial.items.map((item) => {
        lineSeed += 1
        return {
          key: lineSeed,
          materialName: item.materialName,
          spec: item.spec ?? '',
          unit: item.unit ?? '个',
          quantity: item.quantity,
          unitPrice: item.unitPrice,
          remark: item.remark ?? '',
        }
      })
    : [blankLine()],
)
const errors = ref<Record<string, string>>({})
const touchAll = ref(false)

const editing = computed(() => Boolean(props.initial?.id))
const editingAllowed = computed(() => !props.initial || isEditableStatus(props.initial.businessStatus))

const visible = computed({
  get: () => props.open,
  set: (value: boolean) => emit('update:open', value),
})

/** 预估单号（只用于提示，不提交） */
const previewNo = computed(() => formatApplicationNo(season.value, category1.value, props.nextSeq))

const previewParts = computed(() => ({
  season: season.value.replace(/赛季$/, '').replace(/\s*-\s*$/, '') || '季节',
  abbr: PROCUREMENT_CATEGORIES.find((c) => c.value === category1.value)?.abbr ?? 'QT',
  seq: String(props.nextSeq).padStart(4, '0'),
}))

const total = computed(
  () =>
    Math.round(
      lines.value.reduce(
        (sum, line) => sum + lineAmount(Number(line.quantity ?? 0), Number(line.unitPrice ?? 0)),
        0,
      ) * 100,
    ) / 100,
)

function addLine() {
  lines.value.push(blankLine())
}

function removeLine(key: number) {
  if (lines.value.length <= 1) {
    lines.value = [blankLine()]
    return
  }
  lines.value = lines.value.filter((line) => line.key !== key)
}

function validate(): boolean {
  const next: Record<string, string> = {}
  if (!season.value.trim()) next.season = '季节不能空，例如「2027赛季」。'
  if (!category1.value) next.category1 = '选一个分类。'
  lines.value.forEach((line, index) => {
    if (!line.materialName.trim()) next[`line-${line.key}-name`] = `第 ${index + 1} 行：品名不能空。`
    if (line.quantity === null || !Number.isFinite(Number(line.quantity)) || Number(line.quantity) <= 0)
      next[`line-${line.key}-qty`] = `第 ${index + 1} 行：数量要大于 0。`
    if (line.unitPrice === null || !Number.isFinite(Number(line.unitPrice)) || Number(line.unitPrice) <= 0)
      next[`line-${line.key}-price`] = `第 ${index + 1} 行：单价要大于 0。`
  })
  errors.value = next
  return Object.keys(next).length === 0
}

const firstError = computed(() => Object.values(errors.value)[0] ?? '')

function toPayload(): ProcurementApplicationSaveVO {
  return {
    id: props.initial?.id,
    season: season.value.trim(),
    category1: category1.value,
    remark: remark.value.trim() || undefined,
    items: lines.value.map((line, index) => ({
      materialName: line.materialName.trim(),
      spec: line.spec.trim() || undefined,
      unit: line.unit.trim() || undefined,
      quantity: Number(line.quantity),
      unitPrice: Number(line.unitPrice),
      remark: line.remark.trim() || undefined,
      sort: index + 1,
    })),
  }
}

function onSubmit(action: 'draft' | 'submit') {
  // 进行中不再接受第二次点击（重复提交会产生两张单）
  if (props.submitting) return
  touchAll.value = true
  if (!validate()) return
  emit('submit', toPayload(), action)
}

function onSaveDraft() {
  if (props.submitting) return
  if (!validate()) return
  emit('save-draft', toPayload())
}

watch([season, category1], () => {
  emit('change-header', { season: season.value, category1: category1.value })
})

watch(
  () => props.open,
  (open) => {
    if (!open) {
      // 关掉时清掉临时错误，下次打开是干净的表单
      errors.value = {}
      touchAll.value = false
    }
  },
)
</script>

<template>
  <el-drawer
    v-model="visible"
    size="640px"
    :with-header="false"
    :append-to-body="true"
    class="pcreate"
    direction="rtl"
  >
    <div class="pcreate__body">
      <header class="pcreate__head">
        <h2 class="pcreate__title">{{ editing ? '改这张单据' : '新建采购单据' }}</h2>
        <p class="pcreate__hint">
          {{
            editing
              ? '只有草稿和已驳回的单能改；提交后金额就不能动了。'
              : '填好东西和单价，合计自动算。提交后由申请人所在部门的负责人审批。'
          }}
        </p>
        <p class="pcreate__editor">发起人 {{ props.currentUserName }}</p>
      </header>

      <el-alert
        v-if="!editingAllowed"
        type="warning"
        :closable="false"
        show-icon
        title="这张单已经在审批里了，不能改。"
        description="要改内容请先撤回，撤回后单据会变成「已取消」，再重新发起一张。"
      />

      <form class="form" novalidate @submit.prevent="onSubmit('submit')">
        <div class="form__row">
          <label class="field field--narrow">
            <span class="field__label">季节</span>
            <el-input v-model="season" size="small" placeholder="2027赛季" :disabled="!editingAllowed" />
            <span v-if="errors.season" class="field__error">{{ errors.season }}</span>
          </label>
          <label class="field field--narrow">
            <span class="field__label">分类</span>
            <el-select v-model="category1" size="small" :disabled="!editingAllowed" placeholder="选分类">
              <el-option
                v-for="cat in PROCUREMENT_CATEGORIES"
                :key="cat.value"
                :label="`${cat.label}（${cat.abbr}）`"
                :value="cat.value"
              />
            </el-select>
            <span v-if="errors.category1" class="field__error">{{ errors.category1 }}</span>
          </label>
          <div class="field field--preview">
            <span class="field__label">预计单据号</span>
            <p class="preview">
              <span class="preview__season">{{ previewParts.season }}</span>
              <span class="preview__sep">-</span>
              <span class="preview__abbr">{{ previewParts.abbr }}</span>
              <span class="preview__sep">-</span>
              <span class="preview__seq">{{ previewParts.seq }}</span>
            </p>
            <span class="field__hint">提交后由服务端生成；{{ previewNo }} 只是按现有流水估的。</span>
          </div>
        </div>

        <fieldset class="lines" :disabled="!editingAllowed">
          <legend class="lines__legend">明细</legend>
          <div class="lines__head" aria-hidden="true">
            <span class="lines__c">品名</span>
            <span class="lines__c">规格</span>
            <span class="lines__c lines__c--num">数量</span>
            <span class="lines__c">单位</span>
            <span class="lines__c lines__c--num">单价</span>
            <span class="lines__c lines__c--num">金额</span>
            <span class="lines__c lines__c--action" />
          </div>
          <div v-for="(line, index) in lines" :key="line.key" class="lines__row">
            <div class="lines__cell">
              <el-input
                v-model="line.materialName"
                size="small"
                :placeholder="index === 0 ? '例如 内六角螺丝' : ''"
                aria-label="品名"
              />
            </div>
            <div class="lines__cell">
              <el-input v-model="line.spec" size="small" placeholder="M4×12" aria-label="规格" />
            </div>
            <div class="lines__cell">
              <el-input-number
                v-model="line.quantity"
                size="small"
                :min="0"
                :step="1"
                :controls="false"
                class="lines__num-input"
                aria-label="数量"
              />
            </div>
            <div class="lines__cell">
              <!-- 单位默认「个」；用例/套这类非默认单位必须看得见，否则会被当成默认单位提交 -->
              <el-input v-model="line.unit" size="small" placeholder="个" aria-label="单位" />
            </div>
            <div class="lines__cell">
              <el-input-number
                v-model="line.unitPrice"
                size="small"
                :min="0"
                :precision="2"
                :step="1"
                :controls="false"
                class="lines__num-input"
                aria-label="单价"
              />
            </div>
            <div class="lines__cell lines__cell--amount">
              {{ formatAmount(lineAmount(Number(line.quantity ?? 0), Number(line.unitPrice ?? 0))) }}
            </div>
            <div class="lines__cell lines__cell--action">
              <el-button
                size="small"
                text
                :aria-label="`删除第 ${index + 1} 行`"
                :disabled="!editingAllowed"
                @click="removeLine(line.key)"
              >
                删除
              </el-button>
            </div>
            <p
              v-if="
                (errors[`line-${line.key}-name`] ||
                  errors[`line-${line.key}-qty`] ||
                  errors[`line-${line.key}-price`]) &&
                touchAll
              "
              class="lines__error"
            >
              {{
                errors[`line-${line.key}-name`] ||
                errors[`line-${line.key}-qty`] ||
                errors[`line-${line.key}-price`]
              }}
            </p>
          </div>
          <div class="lines__footer">
            <el-button size="small" :disabled="!editingAllowed" @click="addLine">加一行</el-button>
            <span class="lines__sum">合计 {{ formatAmount(total) }}</span>
          </div>
        </fieldset>

        <label class="field">
          <span class="field__label">备注</span>
          <el-input
            v-model="remark"
            type="textarea"
            :rows="2"
            size="small"
            :disabled="!editingAllowed"
            placeholder="给审批人一句说明，例如「下周要用，先买底盘件」。"
          />
        </label>
      </form>

      <footer class="pcreate__footer">
        <span class="pcreate__sum">
          <span class="pcreate__sum-label">合计</span>
          <span class="pcreate__sum-value">{{ formatAmount(total) }}</span>
        </span>
        <span v-if="firstError" class="pcreate__first-error">{{ firstError }}</span>
        <span class="pcreate__spacer" />
        <el-button size="small" @click="visible = false">取消</el-button>
        <el-button size="small" :disabled="!editingAllowed || submitting" @click="onSaveDraft">
          存草稿
        </el-button>
        <el-button
          size="small"
          type="primary"
          class="ds-btn--signal"
          :disabled="!editingAllowed || submitting"
          :loading="submitting"
          @click="onSubmit('submit')"
        >
          提交审批
        </el-button>
      </footer>
    </div>
  </el-drawer>
</template>

<style scoped lang="scss">
.pcreate__body {
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
  padding: var(--space-6);
  min-width: 0;
}

.pcreate__head {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  padding-bottom: var(--space-4);
  border-bottom: 1px solid var(--color-line);
}

.pcreate__title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  line-height: var(--line-height-tight);
  letter-spacing: var(--letter-spacing-tight);
  color: var(--color-fg);
}

.pcreate__hint {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.pcreate__editor {
  margin: 0;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.form {
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
  min-width: 0;
}

.form__row {
  display: grid;
  grid-template-columns: 160px 180px minmax(0, 1fr);
  gap: var(--space-3);
  align-items: start;
}

.field {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  min-width: 0;
}

.field__label {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.field__hint {
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.field__error,
.lines__error {
  margin: 0;
  font-size: var(--font-size-11);
  color: var(--color-on-surface-fault);
}

/* 预计单号：与后端 ForayProcurementCode 同形的分段高亮，保持等宽 */
.preview {
  display: flex;
  align-items: baseline;
  gap: 1px;
  margin: 0;
  height: 32px;
  padding: 0 var(--space-3);
  border-radius: var(--radius-md);
  border: 1px solid var(--color-line);
  background: var(--color-surface-sunken);
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-size: var(--font-size-13);
  line-height: 30px;
  color: var(--color-fg);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.preview__abbr {
  color: var(--color-fg-secondary);
}

.preview__seq {
  color: var(--color-fg-secondary);
}

.preview__sep {
  color: var(--color-fg-secondary);
}

/* 明细行：网格列宽与表头一致 */
.lines {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  margin: 0;
  padding: 0;
  border: 0;
  min-width: 0;
}

.lines__legend {
  padding: 0;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.lines__head,
.lines__row {
  display: grid;
  grid-template-columns: minmax(120px, 1.4fr) minmax(90px, 1fr) 84px 64px 96px 104px 56px;
  gap: var(--space-2);
  align-items: center;
  min-width: 0;
}

.lines__head {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
  padding-bottom: var(--space-1);
  border-bottom: 1px solid var(--color-line);
}

.lines__c--num,
.lines__cell--amount {
  text-align: right;
}

.lines__row {
  align-items: start;
}

.lines__cell {
  min-width: 0;
}

.lines__cell--amount {
  height: 32px;
  line-height: 32px;
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-size: var(--font-size-12);
  color: var(--color-fg);
}

.lines__cell--action {
  display: flex;
  justify-content: flex-end;
}

.lines__num-input {
  width: 100%;
}

.lines__error {
  grid-column: 1 / -1;
}

.lines__footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  padding-top: var(--space-2);
}

.lines__sum {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  font-size: var(--font-size-13);
  color: var(--color-fg);
}

.pcreate__footer {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--space-2);
  padding-top: var(--space-4);
  border-top: 1px solid var(--color-line);
}

.pcreate__sum {
  display: inline-flex;
  align-items: baseline;
  gap: var(--space-2);
  margin-right: var(--space-2);
}

.pcreate__sum-label {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.pcreate__sum-value {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-size: var(--font-size-15);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.pcreate__first-error {
  font-size: var(--font-size-11);
  color: var(--color-on-surface-fault);
}

.pcreate__spacer {
  flex: 1 1 auto;
}
</style>
