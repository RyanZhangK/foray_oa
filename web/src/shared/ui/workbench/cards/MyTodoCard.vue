<script setup lang="ts">
/** W01 我的待办：未完成事项 + 截止时间。数据由页面统一取 /workbench/summary 后传入。 */
import { computed } from "vue";
import type { WorkbenchResp } from "../../../api/foray";
import WorkbenchCard from "../WorkbenchCard.vue";
import { cardState, rowLimit, stamp } from "../helpers";

const props = defineProps<{ summary: WorkbenchResp | null; loading: boolean; error: string; rows?: number }>();
defineEmits<{ (event: "retry"): void }>();

const limit = computed(() => rowLimit(props.rows, 4));
const rows = computed(() => (props.summary?.items ?? []).slice(0, limit.value));
const state = computed(() => cardState(props.loading, props.error, openCount.value > 0));
const updatedAt = computed(() => (props.summary ? `数据截至 ${stamp(props.summary.summary.sampledAt)}` : ""));
const openCount = computed(() => props.summary?.summary.openCount ?? 0);
const missingDue = computed(() => props.summary?.summary.missingDueCount ?? 0);
</script>

<template>
  <WorkbenchCard
    id="W01"
    name="我的待办"
    href="/tasks"
    :state="state"
    :error-text="error"
    :updated-at="updatedAt"
    empty-title="没有待办事项"
    empty-hint="新建事项、或组长把事项指派给你之后，会出现在这里。"
    @retry="$emit('retry')"
  >
    <ul class="wb-list">
      <li
        v-for="item in rows"
        :key="item.id"
        class="wb-row"
        :class="item.overdue ? 'is-late' : item.dueSoon ? 'is-soon' : ''"
      >
        <span class="wb-row__name">{{ item.name }}</span>
        <span class="wb-row__meta">{{ stamp(item.dueBoundary) }}</span>
      </li>
    </ul>
    <p class="t-sm">
      共 {{ openCount }} 条未完成<template v-if="missingDue > 0">，{{ missingDue }} 条缺截止时间</template>
    </p>
  </WorkbenchCard>
</template>