<script setup lang="ts">
/**
 * W11 数据质量提醒：/migration/quality 的巡检结果。
 *
 * 有权限但七条口径全通过时也要给「明确的空」——说明巡检通过、最近巡检时间，
 * 而不是空白卡片。
 */
import { computed } from "vue";
import type { QualityResp } from "../../../api/foray";
import WorkbenchCard from "../WorkbenchCard.vue";
import { cardState, rowLimit, stamp } from "../helpers";
import { useWorkbenchQuery } from "../useWorkbenchQuery";

const props = defineProps<{ rows?: number }>();
const limit = rowLimit(props.rows, 4);

const { data, error, loading, reload } = useWorkbenchQuery<QualityResp>("/migration/quality");

const checks = computed(() => data.value?.checks ?? []);
const failing = computed(() => checks.value.filter((check) => !check.passed));
const issues = computed(() => data.value?.unresolvedIssues ?? 0);
const state = computed(() => {
  if (!data.value) return cardState(loading.value, error.value, false);
  if (error.value) return "error";
  if (checks.value.length === 0 || failing.value.length === 0) return "empty";
  return "ready";
});
const emptyHint = computed(() =>
  data.value?.sampledAt
    ? `七条口径全部通过。最近一次巡检：${stamp(data.value.sampledAt)}。`
    : "七条口径全部通过；巡检结果会自动更新到这里。",
);
const badge = computed(() => (issues.value > 0 ? `${issues.value} 未解决` : ""));
</script>

<template>
  <WorkbenchCard
    id="W11"
    name="数据质量提醒"
    href="/settings"
    :state="state"
    :error-text="error"
    :badge="badge"
    badge-tone="danger"
    :tone="failing.length > 0 ? 'late' : 'plain'"
    loading-text="正在检查数据质量…"
    empty-title="七条口径全部通过"
    :empty-hint="emptyHint"
    @retry="reload"
  >
    <ul class="wb-list">
      <li v-for="check in failing.slice(0, limit)" :key="check.key" class="wb-row is-late">
        <span class="wb-row__name">{{ check.label }}</span>
        <span class="wb-row__meta">命中 {{ check.count }} 条</span>
      </li>
    </ul>
    <p class="t-sm">未解决 {{ issues }} 条；处理后到数据迁移页执行修复。</p>
  </WorkbenchCard>
</template>