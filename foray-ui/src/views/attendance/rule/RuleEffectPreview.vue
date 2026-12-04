<script setup lang="ts">
/**
 * 效果预览面板 —— 改阈值之前先看见后果
 *
 * 这里把后端算好的 rows 摊开，按两级高亮区分两种「不一样」：
 *
 *   主高亮（行首竖条 + 名字变色）：结论会和已结算快照不同的行。
 *   次高亮（弱一档，只染阈值那一格）：本周阈值被请假折算过的行（requiredMinutes ≠ baseRequiredMinutes）。
 *
 * 【对比基准的语义 —— 这块以前是被误导得最狠的地方，别再退回去】
 *
 *   - 预览行的 metRequired 是「按库里**现在**的档位配置算出来的结论」；
 *   - metRequiredBefore 是「这一周**已经结算**的那份快照里的结论」（没有快照就是 null，不是 false）；
 *   - baselineAvailable 回答的是「这一周有没有可比的快照」。
 *
 *   所以这一屏比较的是「现配置 vs 已结算快照」，**不是**「改前 vs 改后」。预览接口读的就是
 *   库里现有配置，你还没保存，它根本不知道你要把阈值改成什么 —— 旧文案（「改完保存后重载就能看到
 *   翻转」）承诺的能力后端从来没有提供过，已删。
 *
 *   没有基准时必须说「本周尚无结算基准，无法对比」，**绝不能**显示成「0 人会变」：
 *   前者是「不知道」，后者是「确定没人变」，把未知渲染成 0 就是这次审查点名的误导。
 *
 *   baselineAvailable 优先信后端的布尔值（包括 false）；后端未提供该字段（老版本接口）时按
 *   「这一周有没有一条 metRequiredBefore 是布尔值」兜底推导，同样不会把缺失当成「没有变化」。
 *   逐行计数、筛选数字、行内标记三处都从 baselineAvailable 一路派生，不再用 changedCount > 0 反推。
 *
 * 数据只来自 GET /rule/effect-preview；接口没上线 / 没权限 / 结构不对时明确报错，不拿样例行顶。
 * baseRequiredMinutes 在历史快照里普遍为 NULL，所有比较都先判类型，不产生 NaN。
 */
import { computed, onMounted, ref } from 'vue'
import {
  DsBentoCard,
  DsEmptyState,
  DsSegmentedControl,
  DsStatusTag,
  type SegmentOption,
} from '@/components/ds'
import { getRuleEffectPreviewApi, type EffectPreviewRowVO, type EffectPreviewVO } from '@/api/attendance'
import { ApiError } from '@/api/request'
import { formatRequiredMinutes, formatWorkedMinutes, gradeLabel, thisWeekStartIso } from './helpers'

const viewMode = ref<'all' | 'changed' | 'adjusted'>('all')
const weekStart = ref(thisWeekStartIso())
const loading = ref(false)
const preview = ref<EffectPreviewVO | null>(null)
const errorMessage = ref('')
const weekOptions: SegmentOption[] = [
  { label: '本周', value: thisWeekStartIso() },
  { label: '上周', value: previousWeekStart(thisWeekStartIso()) },
]

function previousWeekStart(iso: string): string {
  const d = new Date(`${iso}T00:00:00`)
  d.setDate(d.getDate() - 7)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

const NOT_DEPLOYED = '后端还没提供效果预览接口。接口上线后点「重新获取」。'

async function load() {
  loading.value = true
  errorMessage.value = ''
  try {
    const data = await getRuleEffectPreviewApi(weekStart.value)
    if (!data || !Array.isArray(data.rows) || !data.summary) {
      preview.value = null
      errorMessage.value = '预览接口返回的结构不对：缺少 rows 或 summary。后端可能还是旧版本。'
      return
    }
    preview.value = data
  } catch (error) {
    preview.value = null
    errorMessage.value = friendlyError(error)
  } finally {
    loading.value = false
  }
}

/**
 * 错误文案面向终端用户：后端 404/501 这类「还没上线」翻成人话，
 * 原始 msg 放小字里（排查时还要看），不把 UnsupportedOperationException 甩给队长。
 */
function friendlyError(error: unknown): string {
  const message = error instanceof Error && error.message ? error.message : ''
  if (error instanceof ApiError) {
    if (error.status === 404 || error.code === 404 || error.status === 501) return NOT_DEPLOYED
    if (error.code === 403 || error.status === 403)
      return '当前账号没有查看效果预览的权限，找管理员开通 foray:attendance:rule:query。'
  }
  return message || '请求没有完成，稍后再试。'
}

function onViewChange(value: string | number) {
  if (value === 'changed' && !showDiff.value) return
  viewMode.value = value === 'changed' || value === 'adjusted' ? value : 'all'
}

function switchWeek(value: string | number) {
  if (String(value) === weekStart.value) return
  weekStart.value = String(value)
  // 切周时「结论会变」这个视图可能不再可用（新的一周没有基准），统一退回「全部」
  viewMode.value = 'all'
  void load()
}

onMounted(() => {
  void load()
})

/**
 * 次高亮：本周阈值被折算过（请假抵扣等）。
 * baseRequiredMinutes 为 null（历史快照）时不判「折算」—— 没有原值就无从比较，不拿 0 当原值。
 */
function isAdjusted(row: EffectPreviewRowVO): boolean {
  const base = row.baseRequiredMinutes
  if (typeof base !== 'number' || !Number.isFinite(base)) return false
  return row.requiredMinutes !== base
}

/**
 * 主高亮：「现配置的结论和已结算快照不同」。
 *
 * 逐行判断只用后端给的 metRequiredBefore：null / undefined（该周没结算、或老接口没有这个字段）
 * 一律**不算变**——「不知道」不能被渲染成「没变」或「变了」中的任何一个结论。
 * 真正的「没有基准」由 baselineAvailable 在面板层级统一说明，不靠逐行为 false 来表达。
 */
function conclusionChanged(row: EffectPreviewRowVO): boolean {
  const before = row.metRequiredBefore
  if (typeof before !== 'boolean') return false
  return before !== row.metRequired
}

/** 这一行是否给出了快照结论（用来在行内标「无快照」，而不是默默按「没变」处理） */
function hasBaseline(row: EffectPreviewRowVO): boolean {
  return typeof row.metRequiredBefore === 'boolean'
}

type Facing = 'ok' | 'short' | 'shortLeave'

interface PreparedRow extends EffectPreviewRowVO {
  facing: Facing
  adjusted: boolean
  changed: boolean
  /** 这一行有没有快照结论可对照 */
  compared: boolean
}

const preparedRows = computed<PreparedRow[]>(() => {
  const rows = preview.value?.rows ?? []
  return rows.map((row) => {
    const leave = typeof row.leaveWorkdays === 'number' ? row.leaveWorkdays : 0
    const facing: Facing = row.metRequired ? 'ok' : leave > 0 ? 'shortLeave' : 'short'
    return {
      ...row,
      leaveWorkdays: leave,
      facing,
      adjusted: isAdjusted(row),
      changed: conclusionChanged(row),
      compared: hasBaseline(row),
    }
  })
})

/** 排序：结论会变 → 缺勤 → 折算过 → 其余；同组按缺口从大到小 */
const sortedRows = computed(() => {
  const rank = (row: PreparedRow): number => {
    if (row.changed) return 0
    if (!row.metRequired) return 1
    if (row.adjusted) return 2
    return 3
  }
  return [...preparedRows.value].sort((a, b) => {
    const byRank = rank(a) - rank(b)
    if (byRank !== 0) return byRank
    const gapA = a.requiredMinutes - a.workedMinutes
    const gapB = b.requiredMinutes - b.workedMinutes
    if (gapA !== gapB) return gapB - gapA
    return (a.nickname ?? '').localeCompare(b.nickname ?? '', 'zh-Hans-CN')
  })
})

const visibleRows = computed(() => {
  if (viewMode.value === 'changed') return sortedRows.value.filter((row) => row.changed)
  if (viewMode.value === 'adjusted') return sortedRows.value.filter((row) => row.adjusted)
  return sortedRows.value
})

const shortCount = computed(() => preparedRows.value.filter((row) => !row.metRequired).length)
const adjustedCount = computed(() => preparedRows.value.filter((row) => row.adjusted).length)
const changedCount = computed(() => preparedRows.value.filter((row) => row.changed).length)

const summary = computed(() => preview.value?.summary ?? null)

/**
 * 这一周有没有对照基准（已结算快照）。
 *
 * 唯一来源：后端 summary.baselineAvailable。后端还没上线这个字段时（老版本接口）才回落到
 * 「有没有任何一行的 metRequiredBefore 是布尔值」——那同样是在问「后端有没有给出快照结论」，
 * 而不是「有没有人变」。旧代码用 `changedCount > 0` 推断「有没有对照字段」，
 * 在「有基准、但恰好没人变」时会把整个维度判成不可用，正是审查 P1-2 指出的错误。
 *
 * 另外：summary.baselineAvailable === false 时，即便某行带了 metRequiredBefore（后端口径不一致），
 * 也以 summary 的口径为准 —— 总账与明细打架时，页面信后端明确声明的那个布尔值。
 */
const baselineAvailable = computed<boolean>(() => {
  const explicit = summary.value?.baselineAvailable
  if (typeof explicit === 'boolean') return explicit
  return preparedRows.value.some((row) => row.compared)
})

/** 有基准才谈「结论会变」：两种视图（筛选、计数、排序、文案）都从这里开关 */
const showDiff = computed(() => baselineAvailable.value)

/** 后端给的总数；没有基准时为 null —— 不是 0 */
const changedFromCurrent = computed<number | null>(() => {
  const value = summary.value?.changedFromCurrent
  if (!baselineAvailable.value) return null
  return typeof value === 'number' && Number.isFinite(value) ? value : changedCount.value
})

/**
 * 筛选按钮。没有基准时「结论会变」这一项**不出现**（而不是显示 0）：
 * 一个写着「结论会变 0」的按钮就是在说「确定没人会变」，可我们并不知道。
 */
const viewOptions = computed<SegmentOption[]>(() => {
  const options: SegmentOption[] = [{ label: `全部 ${preparedRows.value.length}`, value: 'all' }]
  if (showDiff.value) options.push({ label: `结论会变 ${changedCount.value}`, value: 'changed' })
  options.push({ label: `已折算 ${adjustedCount.value}`, value: 'adjusted' })
  return options
})

const emptyTitle = computed(() => {
  if (viewMode.value === 'changed') return '没有人的结论会和结算快照不同。'
  return '这一周没有需要展示的人。'
})

const emptyDescription = computed(() => {
  if (viewMode.value === 'changed') {
    return '这一周有结算快照，按现配置重算的结论与快照一致。改档位不会影响已结算的周。'
  }
  return '换到「全部」看完整名单，或选另一周。'
})

function facingOf(row: PreparedRow): { tone: 'ok' | 'attention'; label: string } {
  if (row.metRequired) return { tone: 'ok', label: '达标' }
  return { tone: 'attention', label: row.leaveWorkdays > 0 ? '缺勤（已折算）' : '缺勤' }
}

function matchedLabel(matchedBy: string): string {
  if (matchedBy === 'ALL') return '全部'
  const [kind, id] = matchedBy.split(':')
  if (kind === 'USER') return `人 #${id}`
  if (kind === 'DEPT') return `部门 #${id}`
  return matchedBy
}

function weekRangeLabel(weekStartDate: string | undefined, iso: string): string {
  const start = weekStartDate || iso
  const d = new Date(`${start}T00:00:00`)
  if (Number.isNaN(d.getTime())) return start
  const end = new Date(d)
  end.setDate(end.getDate() + 6)
  return `${d.getMonth() + 1}月${d.getDate()}日 — ${end.getMonth() + 1}月${end.getDate()}日`
}
</script>

<template>
  <DsBentoCard
    title="效果预览"
    padding="sm"
    description="按当前档位算这一周每个人的阈值与结论；若这一周已结算，再和快照结论对比一次。"
  >
    <template #actions>
      <DsSegmentedControl
        :model-value="weekStart"
        :options="weekOptions"
        aria-label="预览哪一周"
        @update:model-value="switchWeek"
      />
    </template>

    <div class="preview" :class="{ 'is-loading': loading }" aria-live="polite">
      <!-- 错误态：接口没上线 / 没权限 / 结构不对 —— 只说清发生了什么，不伪造行 -->
      <div v-if="errorMessage" class="preview__error" role="alert">
        <p class="preview__error-title">这一周的预览没取到。</p>
        <p class="preview__error-text">{{ errorMessage }}</p>
        <el-button size="small" @click="load">重新获取</el-button>
      </div>

      <template v-else-if="preview">
        <div class="preview__bar">
          <p class="preview__range">
            {{ weekRangeLabel(preview.weekStartDate, weekStart) }}
          </p>
          <!-- 「结论会变」这一档没有基准时置灰并写明原因：数字不显示，避免被读成「0 人会变」 -->
          <DsSegmentedControl
            :model-value="viewMode"
            :options="viewOptions"
            aria-label="显示哪些行"
            @update:model-value="onViewChange"
          />
        </div>

        <!-- 没有结算基准：在列表上方明说，不留给用户去猜「为什么没有橙色标记」 -->
        <div v-if="!showDiff" class="preview__nobaseline" role="status">
          <p class="preview__nobaseline-title">本周尚无结算基准，无法对比。</p>
          <p class="preview__nobaseline-text">
            这里的结论是按库里现在的档位配置算的；要判断「会不会变」，得先有这一周的结算快照作对照。
            等这一周结算后再回来，或在「周结算历史」里看已结算的周。
          </p>
        </div>

        <DsEmptyState
          v-if="!visibleRows.length"
          variant="inline"
          :title="emptyTitle"
          :description="emptyDescription"
        />

        <ul v-else class="rows" role="list">
          <li
            v-for="row in visibleRows"
            :key="row.userId"
            class="rows__item"
            :class="{
              'is-short': !row.metRequired,
              'is-changed': row.changed,
              'is-adjusted': row.adjusted && !row.changed,
            }"
          >
            <div class="rows__who">
              <span class="rows__name">{{ row.nickname }}</span>
              <span class="rows__meta">
                {{ gradeLabel(row.grade) }} · {{ matchedLabel(row.matchedBy) }}
                <template v-if="row.deptName"> · {{ row.deptName }}</template>
                <span v-if="row.changed" class="rows__flag">与快照不同</span>
                <span v-else-if="showDiff && !row.compared" class="rows__flag rows__flag--muted">无快照</span>
              </span>
            </div>
            <div class="rows__nums">
              <span class="rows__worked sf-num">{{ formatWorkedMinutes(row.workedMinutes) }}</span>
              <span class="rows__slash" aria-hidden="true">/</span>
              <span class="rows__required sf-num">
                {{ formatRequiredMinutes(row.requiredMinutes) }}
              </span>
              <span v-if="row.adjusted" class="rows__shifted">
                <template v-if="(row.leaveWorkdays ?? 0) > 0">
                  请假 {{ row.leaveWorkdays }} 天，折算自 {{ formatRequiredMinutes(row.baseRequiredMinutes) }}
                </template>
                <template v-else>折算自 {{ formatRequiredMinutes(row.baseRequiredMinutes) }}</template>
              </span>
            </div>
            <DsStatusTag :tone="facingOf(row).tone" :label="facingOf(row).label" />
          </li>
        </ul>
      </template>

      <div v-else-if="loading" class="preview__skeleton" aria-hidden="true">
        <span class="preview__skeleton-row" />
        <span class="preview__skeleton-row" />
        <span class="preview__skeleton-row" />
      </div>
    </div>

    <template v-if="summary && !errorMessage" #footer>
      <div class="summary">
        <p class="summary__line">
          共 <span class="sf-num">{{ summary.total }}</span> 人，
          <span class="sf-num">{{ summary.metAbove1800 }}</span> 人出勤已满 30 小时； 按当前档位，<span
            class="sf-num"
            >{{ shortCount }}</span
          >
          人还差工时，其中 <span class="sf-num">{{ adjustedCount }}</span> 人本周被请假折算过阈值。
        </p>
        <!-- 有基准才报数字；没有基准时明说「无法对比」，不留一个 0 在那里被误读 -->
        <p v-if="showDiff" class="summary__line">
          与本周已结算快照相比，有
          <strong class="sf-num" :class="{ 'is-changed': (changedFromCurrent ?? 0) > 0 }">{{
            changedFromCurrent
          }}</strong>
          人的结论会不同（其中 <span class="sf-num">{{ changedCount }}</span> 人可在列表里直接看到）。
          快照存的是结算当时的阈值，改档位不会改写已结算的周。
        </p>
        <p v-else class="summary__line summary__line--muted">
          本周<b>尚无结算基准</b>，无法对比「结论会不会变」—— 不是 0 人，是还没有可比的对象。
        </p>
        <p class="summary__note">
          「30 小时」是固定参照线（出勤 ≥ 1800 分钟），不是按档位达标的人数。本面板反映的是<b
            >现配置 vs 已结算快照</b
          >；你没保存的阈值改动不在其中，改完保存后再回来核对。
        </p>
      </div>
    </template>
  </DsBentoCard>
</template>

<style scoped lang="scss">
.preview {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  min-width: 0;
  transition: var(--transition-color);
}

.preview.is-loading {
  opacity: 0.7;
}

.preview__bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
}

.preview__range {
  margin: 0;
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  font-variant-numeric: var(--font-numeric);
  color: var(--color-fg-secondary);
}

.preview__error {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--space-2);
  padding: var(--space-3);
  border-left: 2px solid var(--color-state-fault);
  border-radius: var(--radius-sm);
  background: var(--color-surface-sunken);
}

.preview__error-title {
  margin: 0;
  font-size: var(--font-size-13);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.preview__error-text {
  margin: 0;
  max-width: var(--measure);
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-on-surface-fault);
}

.rows {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
  max-height: 420px;
  overflow-y: auto;
}

.rows__item {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr) auto;
  align-items: center;
  gap: var(--space-3);
  min-height: var(--density-row-height);
  padding: var(--space-1) var(--space-2);
  border-bottom: 1px solid var(--color-line);
  transition: var(--transition-color);
}

.rows__item:hover {
  background: var(--color-hover);
}

.rows__item.is-short .rows__name {
  color: var(--color-on-surface-attention);
}

/* 主高亮：结论会变 —— 行首竖条 + 名字换色，是整张表最醒目的标记 */
.rows__item.is-changed {
  box-shadow: inset 2px 0 0 var(--color-state-fault);
}

.rows__item.is-changed .rows__name {
  color: var(--color-on-surface-fault);
}

/* 次高亮：本周被折算过 —— 只染阈值那一格，弱于主高亮，两者可叠加 */
.rows__item.is-adjusted .rows__required {
  color: var(--color-on-surface-attention);
}

.rows__flag {
  margin-left: var(--space-2);
  padding: 0 var(--space-1);
  border-radius: var(--radius-sm);
  font-size: var(--font-size-11);
  color: var(--color-on-surface-fault);
  background: var(--color-surface-sunken);
}

.rows__who {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.rows__name {
  font-size: var(--font-size-13);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rows__meta {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rows__nums {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: flex-end;
  gap: var(--space-1);
  text-align: right;
}

.rows__worked {
  font-size: var(--font-size-13);
  color: var(--color-fg);
}

.rows__slash {
  color: var(--color-fg-secondary);
}

.rows__required {
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

.rows__shifted {
  flex-basis: 100%;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.summary {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  padding-top: var(--space-3);
  border-top: 1px solid var(--color-line-strong);
}

.summary__line {
  margin: 0;
  font-size: var(--font-size-13);
  line-height: var(--line-height-body);
  color: var(--color-fg);
}

/* 汇总句里的数字都带 .sf-num（等宽 tabular），这里只补颜色；
   唯一的强调点是「与快照不同」的人数，用 strong + is-changed 拉开一档 */
.summary__line .sf-num {
  color: var(--color-fg);
}

.summary__line strong.sf-num {
  font-weight: var(--font-weight-semi);
}

.summary__line strong.is-changed {
  color: var(--color-on-surface-attention);
}

/* 「无法对比」是一句说明而不是告警：压低对比度，不让它抢走「谁还差工时」这个主结论 */
.summary__line--muted {
  color: var(--color-fg-secondary);
}

.summary__line--muted b {
  color: var(--color-fg);
  font-weight: var(--font-weight-medium);
}

/* 没有结算基准时的面板级提示：与错误态同构但用中性色 —— 这不是失败，是数据还没到时候 */
.preview__nobaseline {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  padding: var(--space-2) var(--space-3);
  border-left: 2px solid var(--color-line-strong);
  border-radius: var(--radius-sm);
  background: var(--color-surface-sunken);
}

.preview__nobaseline-title {
  margin: 0;
  font-size: var(--font-size-12);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.preview__nobaseline-text {
  margin: 0;
  max-width: var(--measure);
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

/* 「无快照」标记比「与快照不同」弱一档：它表示这一行没参与对比，不是结论变了 */
.rows__flag--muted {
  color: var(--color-fg-secondary);
  background: transparent;
  box-shadow: inset 0 0 0 1px var(--color-line);
}

.summary__note b {
  color: var(--color-fg);
  font-weight: var(--font-weight-medium);
}

.summary__note {
  margin: 0;
  font-size: var(--font-size-11);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.preview__skeleton {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}

.preview__skeleton-row {
  height: var(--density-row-height);
  border-radius: var(--radius-sm);
  background: var(--color-surface-sunken);
}

@media (max-width: 767px) {
  .rows__item {
    grid-template-columns: minmax(0, 1fr) auto;
  }

  .rows__nums {
    grid-column: 1 / -1;
    justify-content: flex-start;
  }
}
</style>
