<script setup lang="ts">
/**
 * W09 里程碑倒计时：按 targetTime 升序取最近 3 个。
 *
 * foray.ts 还没有导出的里程碑类型（后端 ForayMilestoneRespVO 只有
 * targetTime 毫秒，targetDate 恒为 null），所以接口形状在组件内本地声明。
 */
import { computed } from "vue";
import type { PageResult } from "../../../api/foray";
import WorkbenchCard from "../WorkbenchCard.vue";
import { cardState, daysUntil, rowLimit, stamp } from "../helpers";
import { useWorkbenchQuery } from "../useWorkbenchQuery";

interface MilestoneRow {
  id: number;
  name: string;
  projectName: string | null;
  kind: string | null;
  targetTime: number | null;
  targetDate: string | null;
}

const props = defineProps<{ rows?: number }>();
const limit = rowLimit(props.rows, 3);

const { data, error, loading, reload } = useWorkbenchQuery<PageResult<MilestoneRow>>(
  "/milestone/page?pageNo=1&pageSize=20",
);

const rows = computed(() =>
  [...(data.value?.list ?? [])]
    .filter((row) => row.targetTime !== null)
    .sort((a, b) => (a.targetTime ?? 0) - (b.targetTime ?? 0))
    .slice(0, limit),
);
const state = computed(() => cardState(loading.value && !data.value, error.value, rows.value.length > 0));
const nearest = computed(() => rows.value[0] ?? null);
const nearestDays = computed(() => (nearest.value ? daysUntil(nearest.value.targetTime) : null));
/** 已过期用危险色（不是「临期」的提醒色），临期 3 天内才算提醒。 */
const tone = computed(() => (nearestDays.value !== null && nearestDays.value < 0 ? "late" : "soon"));
const badgeTone = computed(() => (nearestDays.value !== null && nearestDays.value < 0 ? "danger" : "warn"));
function rowClass(target: number | null): Record<string, boolean> {
  const days = daysUntil(target);
  return { "is-late": days !== null && days < 0, "is-soon": days !== null && days >= 0 && days <= 3 };
}
const badge = computed(() => {
  if (!nearest.value || nearestDays.value === null) return "";
  if (nearestDays.value < 0) return `已过 ${Math.abs(nearestDays.value)} 天`;
  if (nearestDays.value === 0) return "今天到期";
  return `还有 ${nearestDays.value} 天`;
});
</script>

<template>
  <WorkbenchCard
    id="W09"
    name="里程碑倒计时"
    href="/projects"
    :state="state"
    :error-text="error"
    :badge="badge"
    :badge-tone="badgeTone"
    :tone="tone"
    loading-text="正在读取里程碑…"
    empty-title="还没有设置里程碑"
    empty-hint="在项目详情里添加里程碑并设定目标时间后，倒计时会出现在这里。"
    @retry="reload"
  >
    <ul class="wb-list">
      <li v-for="row in rows" :key="row.id" class="wb-row" :class="rowClass(row.targetTime)">
        <span class="wb-row__name">
          <span class="wb-row__meta">{{ row.projectName || "未归属项目" }}</span>
          {{ row.name }}
        </span>
        <span class="wb-row__meta">
          {{ stamp(row.targetTime) }}
        </span>
      </li>
    </ul>
  </WorkbenchCard>
</template>