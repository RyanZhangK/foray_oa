<script setup lang="ts">
/**
 * 档位列表 —— 页面主体
 *
 * 三件事按「先看、再看后果、最后才改」的顺序排：
 *   1. 预览面板放最上面：按现配置看清这一周谁达标，已结算的周再和快照对一次；
 *   2. 表格：阈值一律带单位（30 小时 30 分钟），不把 1800 这种分钟数甩给用户；
 *   3. 默认档覆盖全部人员，删不掉 —— 按钮一开始就是灰的，悬停说明原因，不让用户点了才知道。
 */
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { deleteRuleApi, getRuleListApi, type RuleVO } from '@/api/attendance'
import { ApiError } from '@/api/request'
import { DsBentoCard, DsEmptyState, DsPageHeader, DsStatusTag, type StatusTone } from '@/components/ds'
import RuleEffectPreview from './RuleEffectPreview.vue'
import RuleDrawer from './RuleDrawer.vue'
import {
  formatRequiredMinutes,
  gradeLabel,
  isUndeletable,
  ruleStatusLabel,
  targetSummary,
  UNDELETABLE_REASON,
} from './helpers'

const rules = ref<RuleVO[]>([])
const loading = ref(false)
const errorMessage = ref('')
const drawerOpen = ref(false)
const editing = ref<RuleVO | null>(null)
const deletingId = ref<number | null>(null)
/** 列表筛选：默认全列，停用的行置灰但仍在，便于回看自己关掉了什么 */
const statusFilter = ref<'all' | '0' | '1'>('all')

const visibleRules = computed(() => {
  const list = rules.value
  if (statusFilter.value === 'all') return list
  return list.filter((rule) => String(rule.status) === statusFilter.value)
})

async function load() {
  loading.value = true
  errorMessage.value = ''
  try {
    const data = await getRuleListApi()
    if (!Array.isArray(data)) {
      rules.value = []
      errorMessage.value = '列表接口返回的结构不对：期望一个数组。后端可能还是旧版本。'
      return
    }
    rules.value = data
  } catch (error) {
    errorMessage.value = friendlyError(error)
  } finally {
    loading.value = false
  }
}

/** 后端还没上线时不把技术异常甩给用户；真正排查时后端 msg 仍可从前端 network 面板取到 */
function friendlyError(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.status === 404 || error.code === 404 || error.status === 501) {
      return '后端还没提供档位接口。接口上线后点「重新获取」。'
    }
    if (error.code === 403 || error.status === 403) {
      return '当前账号没有查看档位的权限，找管理员开通 foray:attendance:rule:query。'
    }
  }
  return error instanceof Error && error.message ? error.message : '请求没有完成，稍后再试。'
}

function openCreate() {
  editing.value = null
  drawerOpen.value = true
}

function openEdit(rule: RuleVO) {
  editing.value = rule
  drawerOpen.value = true
}

function onSaved() {
  void load()
}

async function remove(rule: RuleVO) {
  if (isUndeletable(rule) || deletingId.value !== null) return
  try {
    // 档位用中文名（gradeLabel），同时把键放在括号里：中文名认人，键认库，两者都在才不至于删错
    await ElMessageBox.confirm(
      `删除「${rule.name}」（${gradeLabel(rule.grade)} · ${rule.grade}）？挂在它上面的人会回落到下一个命中的档；如果没人接得住，就回到后端的兜底阈值。`,
      '删除档位',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  deletingId.value = rule.id
  try {
    await deleteRuleApi(rule.id)
    ElMessage({ type: 'success', message: `已删除「${rule.name}」。`, duration: 2400 })
    await load()
  } catch (error) {
    ElMessage({ type: 'error', message: friendlyError(error), duration: 4000 })
  } finally {
    deletingId.value = null
  }
}

function statusTone(rule: RuleVO): StatusTone {
  return rule.status === 0 ? 'ok' : 'neutral'
}

onMounted(() => {
  void load()
})
</script>

<template>
  <div class="page rule-page">
    <DsPageHeader
      title="出勤阈值档位"
      description="同一家公司里，新人和老队员的要求可以不一样。每个档给一个每周阈值和一批适用对象，系统按优先级挑出每个人该按哪个档算。"
      notice="「效果预览」按当前档位算这一周每个人的结论；这一周已结算时，还会标出与结算快照不同的那些人。"
    >
      <template #actions>
        <el-button :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" @click="openCreate">新建档位</el-button>
      </template>
    </DsPageHeader>

    <RuleEffectPreview />

    <DsBentoCard
      title="档位列表"
      padding="sm"
      description="数字大的先算；同一个人只命中一个档。默认档必须覆盖全部人员，删不掉。"
    >
      <template #actions>
        <el-radio-group v-model="statusFilter" size="small">
          <el-radio-button value="all">全部</el-radio-button>
          <el-radio-button value="0">启用</el-radio-button>
          <el-radio-button value="1">停用</el-radio-button>
        </el-radio-group>
      </template>

      <div v-if="errorMessage" class="rule-page__error" role="alert">
        <p class="rule-page__error-title">档位列表没取到。</p>
        <p class="rule-page__error-text">{{ errorMessage }}</p>
        <el-button size="small" @click="load">重新获取</el-button>
      </div>

      <div v-else-if="loading && !rules.length" class="rule-page__skeleton" aria-hidden="true">
        <span v-for="n in 4" :key="n" class="rule-page__skeleton-row" />
      </div>

      <DsEmptyState
        v-else-if="!visibleRules.length"
        :title="rules.length ? '这个状态下没有档位。' : '还没有配置任何档位。'"
        :description="
          rules.length
            ? '换一个筛选，或者新建一个档。'
            : '所有人先按后端的兜底阈值算。建第一个档，把要求写到系统里。'
        "
        action-text="新建档位"
        @action="openCreate"
      />

      <div v-else class="table-wrap">
        <table class="rule-table">
          <caption>
            共
            {{
              visibleRules.length
            }}
            个档位。选「全部人员」的档位不挂靠具体对象。
          </caption>
          <thead>
            <tr>
              <th scope="col">名称</th>
              <th scope="col">档位键</th>
              <th scope="col" class="is-num">每周阈值</th>
              <th scope="col">适用范围</th>
              <th scope="col" class="is-num">挂靠</th>
              <th scope="col" class="is-num">优先级</th>
              <th scope="col">状态</th>
              <th scope="col" class="is-actions">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="rule in visibleRules" :key="rule.id" :class="{ 'is-inactive': rule.status !== 0 }">
              <td>
                <span class="rule-table__name">{{ rule.name }}</span>
                <span v-if="rule.remark" class="rule-table__remark" :title="rule.remark">{{
                  rule.remark
                }}</span>
              </td>
              <!-- 列表页与预览页读同一个 gradeLabel：中文名认人，原键认库。未知键由 gradeLabel 原样回落，不猜 -->
              <td>
                <span class="rule-table__grade-label">{{ gradeLabel(rule.grade) }}</span>
                <code v-if="gradeLabel(rule.grade) !== rule.grade" class="rule-table__grade">{{
                  rule.grade
                }}</code>
              </td>
              <td class="is-num">
                <span class="sf-num">{{ formatRequiredMinutes(rule.requiredMinutesPerWeek) }}</span>
              </td>
              <td>{{ targetSummary(rule) }}</td>
              <td class="is-num">
                <template v-if="rule.appliesTo === 'ALL'">—</template>
                <template v-else>
                  {{ rule.targets?.length ?? 0 }} {{ rule.appliesTo === 'USERS' ? '人' : '个部门' }}
                </template>
              </td>
              <td class="is-num">
                <span class="sf-num">{{ rule.priority }}</span>
              </td>
              <td><DsStatusTag :tone="statusTone(rule)" :label="ruleStatusLabel(rule.status)" /></td>
              <td class="is-actions">
                <el-button size="small" text @click="openEdit(rule)">编辑</el-button>
                <!-- 默认档：按钮从一开始就是灰的，悬停给原因，不让用户点了才报错 -->
                <span
                  v-if="isUndeletable(rule)"
                  class="rule-table__blocked"
                  :title="UNDELETABLE_REASON"
                  :aria-label="`不能删除：${UNDELETABLE_REASON}`"
                >
                  <el-button size="small" text disabled>删除</el-button>
                </span>
                <el-button
                  v-else
                  size="small"
                  text
                  type="danger"
                  :loading="deletingId === rule.id"
                  @click="remove(rule)"
                >
                  删除
                </el-button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </DsBentoCard>

    <RuleDrawer v-model="drawerOpen" :rule="editing" :rules="rules" @saved="onSaved" />
  </div>
</template>

<style scoped lang="scss">
.rule-page {
  display: flex;
  flex-direction: column;
  gap: var(--density-gap);
}

.rule-page__error {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--space-2);
  padding: var(--space-3);
  border-left: 2px solid var(--color-state-fault);
  border-radius: var(--radius-sm);
  background: var(--color-surface-sunken);
}

.rule-page__error-title {
  margin: 0;
  font-size: var(--font-size-13);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.rule-page__error-text {
  margin: 0;
  max-width: var(--measure);
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-on-surface-fault);
}

.rule-page__skeleton {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}

.rule-page__skeleton-row {
  height: var(--density-row-height);
  border-radius: var(--radius-sm);
  background: var(--color-surface-sunken);
}

.table-wrap {
  overflow-x: auto;
}

.rule-table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--font-size-13);
}

.rule-table caption {
  padding-bottom: var(--space-2);
  text-align: left;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.rule-table th {
  padding: var(--space-1) var(--space-2);
  text-align: left;
  font-size: var(--font-size-11);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg-secondary);
  border-bottom: 1px solid var(--color-line-strong);
  white-space: nowrap;
}

.rule-table td {
  padding: var(--space-1) var(--space-2);
  color: var(--color-fg);
  border-bottom: 1px solid var(--color-line);
  vertical-align: middle;
}

.rule-table tbody tr {
  transition: var(--transition-color);
}

.rule-table tbody tr:hover {
  background: var(--color-hover);
}

.rule-table tr.is-inactive .rule-table__name,
.rule-table tr.is-inactive td {
  color: var(--color-fg-secondary);
}

.rule-table .is-num {
  text-align: right;
  white-space: nowrap;
}

.rule-table .is-actions {
  text-align: right;
  white-space: nowrap;
}

.rule-table__name {
  display: block;
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.rule-table__remark {
  display: block;
  max-width: 280px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.rule-table__grade-label {
  display: block;
  color: var(--color-fg);
}

.rule-table__grade {
  display: block;
  margin-top: 2px;
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.rule-table__blocked {
  display: inline-flex;
  cursor: not-allowed;
}
</style>
