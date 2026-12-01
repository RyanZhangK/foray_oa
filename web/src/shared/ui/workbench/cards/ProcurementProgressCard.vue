<script setup lang="ts">
/** W07 采购进度：数字与金额都来自 /overview/summary 的 procurement 汇总，前端不求和。 */
import { computed } from "vue";
import { formatAmount, type OverviewResp } from "../../../api/foray";
import WorkbenchCard from "../WorkbenchCard.vue";
import { cardState } from "../helpers";
import { useWorkbenchQuery } from "../useWorkbenchQuery";

const { data, error, loading, reload } = useWorkbenchQuery<OverviewResp>("/overview/summary");

const procurement = computed(() => data.value?.procurement ?? null);
const state = computed(() =>
  cardState(loading.value && !data.value, error.value, (procurement.value?.total ?? 0) > 0),
);
const badge = computed(() =>
  procurement.value && procurement.value.pendingApproval > 0 ? `${procurement.value.pendingApproval} 待批` : "",
);
</script>

<template>
  <WorkbenchCard
    id="W07"
    name="采购进度"
    href="/procurement"
    :state="state"
    :error-text="error"
    :badge="badge"
    badge-tone="warn"
    loading-text="正在读取采购汇总…"
    empty-title="本组还没有采购申请"
    empty-hint="第一条申请提交后，这里会汇总待批复、已通过和已采购的数量。"
    @retry="reload"
  >
    <div class="wb-stats">
      <div class="wb-stat">
        <span class="wb-stat__label">申请总数</span>
        <span class="wb-stat__value">{{ procurement?.total ?? 0 }}</span>
      </div>
      <div class="wb-stat">
        <span class="wb-stat__label">待批复</span>
        <span class="wb-stat__value">{{ procurement?.pendingApproval ?? 0 }}</span>
      </div>
      <div class="wb-stat">
        <span class="wb-stat__label">已通过</span>
        <span class="wb-stat__value">{{ procurement?.approved ?? 0 }}</span>
      </div>
      <div class="wb-stat">
        <span class="wb-stat__label">已采购</span>
        <span class="wb-stat__value">{{ procurement?.purchased ?? 0 }}</span>
      </div>
    </div>
    <p class="t-sm">已批金额 {{ formatAmount(procurement?.totalAmount) }} 元（后端汇总，页面不求）</p>
  </WorkbenchCard>
</template>