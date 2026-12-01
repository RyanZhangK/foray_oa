<script setup lang="ts">
/**
 * W02 逾期与临期：页面顶部「逾期/临期」数字的唯一归属。
 * 卡片壳的色条用 late，行级用 .is-late / .is-soon 区分钟/临期。
 */
import { computed } from "vue";
import type { WorkbenchResp } from "../../../api/foray";
import WorkbenchCard from "../WorkbenchCard.vue";
import { cardState, rowLimit, stamp } from "../helpers";

const props = defineProps<{ summary: WorkbenchResp | null; loading: boolean; error: string; rows?: number }>();
defineEmits<{ (event: "retry"): void }>();

const overdue = computed(() => props.summary?.summary.overdueCount ?? 0);
const dueSoon = computed(() => props.summary?.summary.dueSoonCount ?? 0);
const limit = computed(() => rowLimit(props.rows, 4));
const rows = computed(() =>
  (props.summary?.items ?? []).filter((item) => item.overdue || item.dueSoon).slice(0, limit.value),
);
const state = computed(() => cardState(props.loading, props.error, overdue.value + dueSoon.value > 0));
const updatedAt = computed(() => (props.summary ? `数据截至 ${stamp(props.summary.summary.sampledAt)}` : ""));
const tone = computed<"late" | "soon" | "plain">(() =>
  overdue.value > 0 ? "late" : dueSoon.value > 0 ? "soon" : "plain",
);
const badge = computed(() =>
  overdue.value > 0 ? `${overdue.value} 逾期` : dueSoon.value > 0 ? `${dueSoon.value} 临期` : "",
);
</script>

<template>
  <WorkbenchCard
    id="W02"
    name="逾期与临期"
    href="/tasks"
    :state="state"
    :error-text="error"
    :tone="tone"
    :badge="badge"
    :badge-tone="overdue > 0 ? 'danger' : 'warn'"
    :updated-at="updatedAt"
    empty-title="没有逾期或临期事项"
    empty-hint="截止时间都还在安全区。逾期/临期口径由后端计算，页面只负责展示。"
    @retry="$emit('retry')"
  >
    <ul class="wb-list">
      <li
        v-for="item in rows"
        :key="item.id"
        class="wb-row"
        :class="item.overdue ? 'is-late' : 'is-soon'"
      >
        <span class="wb-row__name">{{ item.name }}</span>
        <span class="wb-row__meta">{{ stamp(item.dueBoundary) }}</span>
      </li>
    </ul>
    <p class="t-sm">{{ overdue }} 条已逾期 · {{ dueSoon }} 条临期</p>
  </WorkbenchCard>
</template>