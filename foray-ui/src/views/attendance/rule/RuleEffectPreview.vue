<script setup lang="ts">
/**
 * 效果预览面板 —— 改阈值之前先看见后果
 *
 * 队长最先要回答的问题是「我调到 28 小时以后，谁会因此变成不达标」。
 * 这里把后端算好的 rows 摊开，按两级高亮区分两种「不一样」：
 *
 *   主高亮（橙，行首竖条 + 名字变色）：结论会变的行 —— metRequired 与「当前生效配置」算出来的不同。
 *   次高亮（弱一档，只染阈值那一格）：本周阈值被请假折算过的行（requiredMinutes ≠ baseRequiredMinutes）。
 *
 * 两者的数据来源不同，不能混：
 *   - 「结论变没变」逐行没有字段，只能由后端在 summary.changedFromCurrent 里给总数（契约 §2.3），
 *     且它比的是「保存后的配置 vs 当前生效配置」。所以主高亮只在「改完并重载」之后才逐行出现，
 *     判断依据是后端在行的 metRequired 上给出的结论 + 这一行的当前结论对照；
 *   - 「是否被折算」是行内数据，随时可判。
 *   口径拿不到时（例如后端还没提供逐行对照字段），面板不猜：主高亮留空，
 *   并在底部说明「逐行差异以保存后的重载为准」，不拿折算当「结论会变」。
 *
 * 数据只来自 GET /rule/effect-preview；接口没上线 / 没权限 / 结构不对时明确报错，不拿样例行顶。
 * baseRequiredMinutes 在历史快照里普遍为 NULL，所有比较都先判类型，不产生 NaN。
 */
import { computed, onMounted, ref } from 'vue'
import { DsBentoCard, DsEmptyState, DsSegmentedControl, DsStatusTag, type SegmentOption } from '@/components/ds'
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
    if (error.code === 403 || error.status === 403) return '当前账号没有查看效果预览的权限，找管理员开通 foray:attendance:rule:query。'
  }
  return message || '请求没有完成，稍后再试。'
}

function onViewChange(value: string | number) {
  viewMode.value = value === 'changed' || value === 'adjusted' ? value : 'all'
}

function switchWeek(value: string | number) {
  if (String(value) === weekStart.value) return
  weekStart.value = String(value)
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
 * 主高亮：「结论会因此改变」。
 *
 * 契约 §2.3 的 rows 字段里没有「当前生效配置下的结论」这一列，changedFromCurrent 又只是个总数，
 * 所以逐行差集在契约层面拿不到。这里认后端若额外给了逐行对照就用它（向后兼容、只读不请求），
 * 否则一律为 false —— 宁可不亮，也不能把「请了假」误标成「结论会变」。
 */
function conclusionChanged(row: EffectPreviewRowVO): boolean {
  const extra = row as EffectPreviewRowVO & { metRequiredBefore?: unknown }
  if (typeof extra.metRequiredBefore === 'boolean') return extra.metRequiredBefore !== row.metRequired
  return false
}

type Facing = 'ok' | 'short' | 'shortLeave'

interface PreparedRow extends EffectPreviewRowVO {
  facing: Facing
  adjusted: boolean
  changed: boolean
}

const preparedRows = computed<PreparedRow[]>(() => {
  const rows = preview.value?.rows ?? []
  return rows.map((row) => {
    const leave = typeof row.leaveWorkdays === 'number' ? row.leaveWorkdays : 0
    const facing: Facing = row.metRequired ? 'ok' : leave > 0 ? 'shortLeave' : 'short'
    return { ...row, leaveWorkdays: leave, facing, adjusted: isAdjusted(row), changed: conclusionChanged(row) }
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
/** 后端是否给了逐行对照：没给时「结论会变」只存在于 summary 的总数里 */
const rowDiffAvailable = computed(() => changedCount.value > 0)

const summary = computed(() => preview.value?.summary ?? null)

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
    description="按当前档位算这一周每个人的阈值与结论。改阈值前先在这里看清谁会被改反。"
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
          <DsSegmentedControl
            :model-value="viewMode"
            :options="[
              { label: `全部 ${preparedRows.length}`, value: 'all' },
              { label: `结论会变 ${changedCount}`, value: 'changed' },
              { label: `已折算 ${adjustedCount}`, value: 'adjusted' },
            ]"
            aria-label="显示哪些行"
            @update:model-value="onViewChange"
          />
        </div>

        <DsEmptyState
          v-if="!visibleRows.length"
          variant="inline"
          :title="viewMode === 'changed' ? '没有人的结论会变。' : '这一周没有需要展示的人。'"
          :description="
            viewMode === 'changed'
              ? '按当前保存的配置，逐行结论和现在一致。改完档位保存后回到这里再看一次。'
              : '换到「全部」看完整名单，或选另一周。'
          "
        />

        <ul v-else class="rows" role="list">
          <li
            v-for="row in visibleRows"
            :key="row.userId"
            class="rows__item"
            :class="{ 'is-short': !row.metRequired, 'is-changed': row.changed, 'is-adjusted': row.adjusted && !row.changed }"
          >
            <div class="rows__who">
              <span class="rows__name">{{ row.nickname }}</span>
              <span class="rows__meta">
                {{ gradeLabel(row.grade) }} · {{ matchedLabel(row.matchedBy) }}
                <template v-if="row.deptName"> · {{ row.deptName }}</template>
                <span v-if="row.changed" class="rows__flag">结论会变</span>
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
            共 <strong class="sf-num">{{ summary.total }}</strong> 人，
            <strong class="sf-num">{{ summary.metAbove1800 }}</strong> 人出勤已满 30 小时；
            按当前档位，<strong class="sf-num">{{ shortCount }}</strong> 人还差工时，其中
            <strong class="sf-num">{{ adjustedCount }}</strong> 人本周被请假折算过阈值；
            <strong class="sf-num" :class="{ 'is-changed': summary.changedFromCurrent > 0 }">
              {{ summary.changedFromCurrent }}
            </strong>
            人的结论会和当前生效配置不同。
          </p>
          <p class="summary__note">
            「30 小时」是固定参照线（出勤 ≥ 1800 分钟），不是按档位达标的人数。
            <template v-if="!rowDiffAvailable">
              当前接口只给出「结论会变」的总人数，没有逐行对照，所以列表里还没有橙色「结论会变」标记；
              改完并保存、重新打开这一页后，新的结论就会成为对照基准。
            </template>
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

.summary__line strong {
  font-weight: var(--font-weight-semi);
  color: var(--color-fg);
}

.summary__line strong.is-changed {
  color: var(--color-on-surface-attention);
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