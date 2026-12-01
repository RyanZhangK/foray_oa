<script setup lang="ts">
import { formatHours } from "../../api/foray";
import EmptyState from "../EmptyState.vue";
import { useMobile } from "./useMobile";
import type { RankRow } from "./models";

/**
 * 考勤排行榜（纯展示）。
 *
 * <p>名词口径一律由服务端给：`rule` 是排序口径、`scope` 是可见范围；
 * 没给就如实写「接口未接通」，不在前端补一套排名算法。
 */
defineProps<{
  rows: RankRow[];
  rule?: string | null;
  scope?: string | null;
  rangeLabel: string;
  loading: boolean;
  error: string;
}>();

const { mobile } = useMobile();

const RULE_TOOLTIP = "按区间总工时降序；同分并列同名次，下一名次按并列人数顺延。";
const WEEK_TOOLTIP = "达标周数 = 区间内周工时超过当周阈值的周数（阈值与判定由服务端给出）。";
const LEAVE_TOOLTIP = "请假天数取区间内请假记录的合计，审批中的请假是否计入由服务端口径决定。";
const ANOMALY_TOOLTIP = "异常次数 = 签到或签退缺一端的次数（后端判定）。";

function memberText(row: RankRow): string {
  if (row.nickname) return row.nickname;
  if (row.userId !== null && row.userId !== undefined) return `成员 #${row.userId}`;
  return "成员待接通";
}
</script>

<template>
  <div class="rank" v-loading="loading">
    <p v-if="error" class="note-err">排行榜没取到：{{ error }}</p>

    <!-- 手机：两行式卡片，不铺宽表 -->
    <ul v-if="mobile && rows.length > 0" class="rank-cards">
      <li v-for="(row, index) in rows" :key="row.userId ?? index" class="rank-card">
        <div class="row-between">
          <span class="rank-name">
            <span class="rank-no">{{ row.rank ?? index + 1 }}</span>
            {{ memberText(row) }}
          </span>
          <span class="t-num">{{ formatHours(row.totalHours) }}</span>
        </div>
        <div class="rank-meta t-micro muted">
          <span>{{ row.deptName || "部门 —" }}</span>
          <span>达标周 {{ row.weeksOk ?? "—" }}</span>
          <span>请假 {{ row.leaveDays ?? "—" }} 天</span>
          <span>异常 {{ row.anomalyCount ?? "—" }} 次</span>
        </div>
      </li>
    </ul>

    <el-table v-else-if="!mobile && rows.length > 0" :data="rows" size="small" class="rank-table">
      <el-table-column label="名次" width="72">
        <template #default="{ row, $index }">{{ row.rank ?? $index + 1 }}</template>
      </el-table-column>
      <el-table-column label="成员" min-width="140">
        <template #default="{ row }">{{ memberText(row) }}</template>
      </el-table-column>
      <el-table-column label="部门" min-width="110">
        <template #default="{ row }">{{ row.deptName || "—" }}</template>
      </el-table-column>
      <el-table-column min-width="120">
        <template #header>
          <el-tooltip :content="RULE_TOOLTIP" placement="top" :trigger="['hover', 'focus']">
            <span class="th-tip">总工时</span>
          </el-tooltip>
        </template>
        <template #default="{ row }">{{ formatHours(row.totalHours) }}</template>
      </el-table-column>
      <el-table-column min-width="110">
        <template #header>
          <el-tooltip :content="WEEK_TOOLTIP" placement="top" :trigger="['hover', 'focus']">
            <span class="th-tip">达标周数</span>
          </el-tooltip>
        </template>
        <template #default="{ row }">{{ row.weeksOk ?? "—" }}</template>
      </el-table-column>
      <el-table-column min-width="110">
        <template #header>
          <el-tooltip :content="LEAVE_TOOLTIP" placement="top" :trigger="['hover', 'focus']">
            <span class="th-tip">请假天数</span>
          </el-tooltip>
        </template>
        <template #default="{ row }">{{ row.leaveDays ?? "—" }}</template>
      </el-table-column>
      <el-table-column min-width="110">
        <template #header>
          <el-tooltip :content="ANOMALY_TOOLTIP" placement="top" :trigger="['hover', 'focus']">
            <span class="th-tip">异常次数</span>
          </el-tooltip>
        </template>
        <template #default="{ row }">{{ row.anomalyCount ?? "—" }}</template>
      </el-table-column>
    </el-table>

    <div v-if="!loading && !error && rows.length === 0" class="rank-empty">
      <EmptyState
        title="排行榜还没有数据"
        hint="统计口径与可见范围由服务端给出。若接口刚上线，可能是所选区间内还没有结算数据。"
      />
    </div>

    <div class="tbl-foot">
      <span>统计周期：{{ rangeLabel }}</span>
      <span>口径：{{ rule || "口径由服务端给出，当前接口未接通" }}</span>
      <span>可见范围：{{ scope || "可见范围由服务端给出，当前接口未接通" }}</span>
    </div>
  </div>
</template>

<style scoped>
.rank {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  min-height: var(--sp-8);
}

.th-tip {
  border-bottom: 1px dashed var(--c-border);
  cursor: help;
}

.rank-empty {
  padding: var(--sp-5) 0;
}

.rank-cards {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  margin: 0;
  padding: 0;
  list-style: none;
}

.rank-card {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  padding: var(--sp-3);
  border: 1px solid var(--c-hairline);
  border-radius: var(--radius-sm);
  background: var(--c-surface);
}

.rank-name {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-14);
  color: var(--c-ink);
}

.rank-no {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: var(--sp-5);
  height: var(--sp-5);
  border-radius: var(--radius-pill);
  background: var(--c-primary-soft);
  color: var(--c-primary-text);
  font-size: var(--fs-12);
}

.rank-meta {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-2);
}

.tbl-foot {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-1) var(--sp-4);
  font-size: var(--fs-12);
  color: var(--c-text-3);
}
</style>