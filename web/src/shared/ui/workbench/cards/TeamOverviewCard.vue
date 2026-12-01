<script setup lang="ts">
/** W12 团队概览：只展示 /overview/summary 已经算好的服务器数字，不做前端加减。 */
import { computed } from "vue";
import type { OverviewResp } from "../../../api/foray";
import WorkbenchCard from "../WorkbenchCard.vue";
import { cardState } from "../helpers";
import { useWorkbenchQuery } from "../useWorkbenchQuery";

const { data, error, loading, reload } = useWorkbenchQuery<OverviewResp>("/overview/summary");

const totals = computed(() => ({
  projects: data.value?.projects.total ?? 0,
  tasks: data.value?.tasks.total ?? 0,
  overdue: data.value?.tasks.overdue ?? 0,
  pendingApproval: data.value?.procurement.pendingApproval ?? 0,
  okRate: data.value?.attendance.okRate ?? 0,
}));
const state = computed(() =>
  cardState(loading.value && !data.value, error.value, totals.value.tasks > 0 || totals.value.projects > 0),
);
const badge = computed(() => (totals.value.overdue > 0 ? `${totals.value.overdue} 逾期` : ""));
</script>

<template>
  <WorkbenchCard
    id="W12"
    name="团队概览"
    href="/admin"
    :state="state"
    :error-text="error"
    :badge="badge"
    badge-tone="danger"
    :tone="totals.overdue > 0 ? 'late' : 'plain'"
    loading-text="正在读取团队概览…"
    empty-title="可见范围内还没有数据"
    empty-hint="项目、事项和采购都为空；添加成员和项目后，这里会汇总团队状态。"
    @retry="reload"
  >
    <div class="wb-stats">
      <div class="wb-stat">
        <span class="wb-stat__label">在研项目</span>
        <span class="wb-stat__value">{{ totals.projects }}</span>
      </div>
      <div class="wb-stat">
        <span class="wb-stat__label">事项总数</span>
        <span class="wb-stat__value">{{ totals.tasks }}</span>
      </div>
      <div class="wb-stat" :class="{ 'is-late': totals.overdue > 0 }">
        <span class="wb-stat__label">逾期事项</span>
        <span class="wb-stat__value">{{ totals.overdue }}</span>
      </div>
      <div class="wb-stat">
        <span class="wb-stat__label">采购待批</span>
        <span class="wb-stat__value">{{ totals.pendingApproval }}</span>
      </div>
    </div>
    <p class="t-sm">考勤达标率 {{ totals.okRate }}%（{{ data?.attendance.okMembers ?? 0 }}/{{ data?.attendance.settledMembers ?? 0 }} 人已结算）</p>
  </WorkbenchCard>
</template>