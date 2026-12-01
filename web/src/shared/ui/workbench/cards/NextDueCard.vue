<script setup lang="ts">
/** W03 下一个截止：只读 summary.nextDueBoundary，不自己扫事项表算最早截止。 */
import { computed } from "vue";
import type { WorkbenchResp, WorkbenchItem } from "../../../api/foray";
import WorkbenchCard from "../WorkbenchCard.vue";
import { cardState, daysUntil, stamp } from "../helpers";

const props = defineProps<{ summary: WorkbenchResp | null; loading: boolean; error: string }>();
defineEmits<{ (event: "retry"): void }>();

const boundary = computed(() => props.summary?.summary.nextDueBoundary ?? null);
const sampledAt = computed(() => props.summary?.summary.sampledAt ?? Date.now());
const next = computed<WorkbenchItem | null>(() => {
  const items = props.summary?.items ?? [];
  return items.find((item) => item.dueBoundary !== null) ?? null;
});
const left = computed(() => daysUntil(boundary.value, sampledAt.value));
const state = computed(() => cardState(props.loading, props.error, boundary.value !== null));
const updatedAt = computed(() => (props.summary ? `数据截至 ${stamp(sampledAt.value)}` : ""));
const badge = computed(() => {
  if (left.value === null) return "";
  if (left.value < 0) return `已超 ${Math.abs(left.value)} 天`;
  return left.value === 0 ? "今天到期" : `还有 ${left.value} 天`;
});
const tone = computed<"late" | "soon" | "plain">(() => {
  if (left.value === null) return "plain";
  if (left.value < 0) return "late";
  return left.value <= 3 ? "soon" : "plain";
});
</script>

<template>
  <WorkbenchCard
    id="W03"
    name="下一个截止"
    href="/tasks"
    :state="state"
    :error-text="error"
    :tone="tone"
    :badge="badge"
    :badge-tone="left !== null && left < 0 ? 'danger' : left !== null && left <= 3 ? 'warn' : 'plain'"
    :updated-at="updatedAt"
    empty-title="还没有带截止时间的事项"
    empty-hint="给事项补上截止时间后，这里会显示最近的一个。"
    @retry="$emit('retry')"
  >
    <div class="wb-hero">
      <span class="wb-hero__value">{{ stamp(boundary) }}</span>
    </div>
    <p v-if="next" class="t-sm">{{ next.name }}<template v-if="next.projectId">（项目 #{{ next.projectId }}）</template></p>
    <p class="t-sm">口径：所有未完成事项里最早的一个截止时间，由后端给出。</p>
  </WorkbenchCard>
</template>