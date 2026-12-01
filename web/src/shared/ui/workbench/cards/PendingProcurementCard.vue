<script setup lang="ts">
/**
 * W06 待批复采购：需要 foray:procurement:approve 才出现在候选目录。
 *
 * 用后端的 `approvePending=true` 过滤，不在前端扫当前页——
 * 「待批复」是服务端口径（审批位为 0 且最近一条日志不是退回），前端再算一遍必然走偏。
 */
import { computed } from "vue";
import { formatAmount, type PageResult, type ProcurementRow } from "../../../api/foray";
import WorkbenchCard from "../WorkbenchCard.vue";
import { cardState, rowLimit } from "../helpers";
import { useWorkbenchQuery } from "../useWorkbenchQuery";

const props = defineProps<{ rows?: number }>();
const limit = rowLimit(props.rows, 4);
const PAGE_SIZE = 20;
const { data, error, loading, reload } = useWorkbenchQuery<PageResult<ProcurementRow>>(
  `/procurement/page?pageNo=1&pageSize=${PAGE_SIZE}&approvePending=true`,
);

const rows = computed(() => data.value?.list ?? []);
const total = computed(() => data.value?.total ?? 0);
const state = computed(() => cardState(loading.value && !data.value, error.value, rows.value.length > 0));
const truncated = computed(() => total.value > PAGE_SIZE);
</script>

<template>
  <WorkbenchCard
    id="W06"
    name="待批复采购"
    href="/procurement"
    :state="state"
    :error-text="error"
    :badge="rows.length > 0 ? `${rows.length} 待批` : ''"
    :badge-tone="rows.length > 0 ? 'warn' : 'plain'"
    :tone="rows.length > 0 ? 'soon' : 'plain'"
    loading-text="正在读取待批复采购…"
    empty-title="没有待批复的采购申请"
    empty-hint="组员提交采购申请后会出现在这里；已通过或已退回的都不再计入。"
    @retry="reload"
  >
    <ul class="wb-list">
      <li v-for="row in rows.slice(0, limit)" :key="row.id" class="wb-row">
        <span class="wb-row__name">{{ row.name }}</span>
        <span class="wb-row__meta">{{ formatAmount(row.totalPrice) }} 元</span>
      </li>
    </ul>
    <p class="t-sub">
      共 {{ total }} 条待批<template v-if="truncated">；这里显示最早提交的 {{ rows.length }} 条</template>
    </p>
  </WorkbenchCard>
</template>