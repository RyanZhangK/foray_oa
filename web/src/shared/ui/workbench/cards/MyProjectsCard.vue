<script setup lang="ts">
/** W13 我的项目：本组可见的在研项目，进度用后端 progressDisplay 字符串（不前端算百分比）。 */
import { computed } from "vue";
import type { PageResult, ProjectRow } from "../../../api/foray";
import WorkbenchCard from "../WorkbenchCard.vue";
import { cardState, rowLimit } from "../helpers";
import { useWorkbenchQuery } from "../useWorkbenchQuery";

const props = defineProps<{ rows?: number }>();
/** 项目卡的行数就是请求条数：卡放大时真的多取几个项目，而不是放大空白。 */
const limit = rowLimit(props.rows, 5);

const { data, error, loading, reload } = useWorkbenchQuery<PageResult<ProjectRow>>(
  `/project/page?pageNo=1&pageSize=${limit}&status=%E8%BF%9B%E8%A1%8C%E4%B8%AD`,
);

const total = computed(() => data.value?.total ?? 0);
const rows = computed(() => data.value?.list ?? []);
const state = computed(() => cardState(loading.value && !data.value, error.value, rows.value.length > 0));
</script>

<template>
  <WorkbenchCard
    id="W13"
    name="我的项目"
    href="/projects"
    :state="state"
    :error-text="error"
    :badge="total > 0 ? `${total} 个在研` : ''"
    loading-text="正在读取项目…"
    empty-title="本组没有进行中的项目"
    empty-hint="项目创建并进入「进行中」状态后，会在这里显示主责组与进度。"
    @retry="reload"
  >
    <ul class="wb-list">
      <li v-for="row in rows" :key="row.id" class="wb-row">
        <span class="wb-row__name">{{ row.name }}</span>
        <span class="wb-row__meta">{{ row.progressDisplay || "—" }}</span>
      </li>
    </ul>
  </WorkbenchCard>
</template>