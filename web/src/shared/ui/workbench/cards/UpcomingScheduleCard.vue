<script setup lang="ts">
/** W08 近期日程：未来 7 天窗口，窗口由前端拼给 /schedule/page 的 startFrom/startTo。 */
import { computed } from "vue";
import { scheduleSpanText, type PageResult, type ScheduleRow } from "../../../api/foray";
import WorkbenchCard from "../WorkbenchCard.vue";
import { cardState, isoLocal, rowLimit } from "../helpers";
import { useWorkbenchQuery } from "../useWorkbenchQuery";

const DAY_MS = 86_400_000;
const WINDOW_DAYS = 7;

const props = defineProps<{ rows?: number }>();
const limit = rowLimit(props.rows, 4);

const now = new Date();
const windowEnd = new Date(now.getTime() + WINDOW_DAYS * DAY_MS);
const { data, error, loading, reload } = useWorkbenchQuery<PageResult<ScheduleRow>>(
  `/schedule/page?pageNo=1&pageSize=20&startFrom=${isoLocal(now)}&startTo=${isoLocal(windowEnd)}`,
);

const rows = computed(() => (data.value?.list ?? []).slice(0, limit));
const state = computed(() => cardState(loading.value && !data.value, error.value, rows.value.length > 0));
</script>

<template>
  <WorkbenchCard
    id="W08"
    name="近期日程"
    href="/schedule"
    :state="state"
    :error-text="error"
    :badge="data && data.total > 0 ? `${data.total} 项` : ''"
    loading-text="正在读取日程…"
    empty-title="未来 7 天没有日程"
    empty-hint="新建日程、或所在组被邀请参会后，会出现在这里。"
    @retry="reload"
  >
    <ul class="wb-list">
      <li v-for="row in rows" :key="row.id" class="wb-row">
        <span class="wb-row__name">{{ row.name }}</span>
        <span class="wb-row__meta">{{ scheduleSpanText(row) }}</span>
      </li>
    </ul>
    <p class="t-sm">窗口：现在起 {{ WINDOW_DAYS }} 天内（含全天日程）。</p>
  </WorkbenchCard>
</template>