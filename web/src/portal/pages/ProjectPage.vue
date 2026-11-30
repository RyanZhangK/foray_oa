<script setup lang="ts">
/**
 * 项目列表页。
 *
 * 只读，理由同事项页：项目的写操作要过数据权限（组长只能写本组），
 * 而那条规则在后端 `ForayDataScopeHelper.requireDeptWritable` 里只有一份。
 * 前端复制一份「哪些组可写」的判断，一旦后端放宽或收紧就会静默分叉。
 *
 * 完成率显示读后端 `progressDisplay`：零分母时后端给「暂无事项」，
 * 页面若自己算 `done/total` 会在没有事项时显示 0%，看起来像「一个都没做」。
 */
import { computed, ref } from "vue";
import {
  dateArrayText,
  projectStatusClass,
  useForayQuery,
  type PageResult,
  type ProjectRow,
} from "../../shared/api/foray";

const pageNo = ref(1);
const pageSize = ref(20);
const activeOnly = ref(false);

const query = useForayQuery<PageResult<ProjectRow>>(
  () => `/project/page?pageNo=${pageNo.value}&pageSize=${pageSize.value}`,
);

const rows = computed(() => query.data.value?.list ?? []);
const total = computed(() => query.data.value?.total ?? 0);
const visible = computed(() =>
  activeOnly.value ? rows.value.filter((row) => row.status === "进行中" || row.status === "筹备中") : rows.value,
);
const lastPage = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)));

/** 计划期显示：两端都缺就写「未排期」，只有一端就写那一端。 */
function planText(row: ProjectRow): string {
  const start = row.planStart ? dateArrayText(row.planStart) : "";
  const end = row.planEnd ? dateArrayText(row.planEnd) : "";
  if (!start && !end) return "未排期";
  return `${start || "?"} → ${end || "?"}`;
}

function turn(delta: number): void {
  const next = pageNo.value + delta;
  if (next < 1 || next > lastPage.value) return;
  pageNo.value = next;
  void query.reload();
}
</script>

<template>
  <section class="card">
    <div class="module-head">
      <span class="module-tag">项目</span>
      <span class="t-sm">{{ total }} 个 · 第 {{ pageNo }} / {{ lastPage }} 页</span>
      <label class="proj-filter t-micro">
        <input v-model="activeOnly" type="checkbox" />
        只看在办
      </label>
    </div>

    <div class="module-body">
      <p v-if="query.loading.value" class="t-sm">加载中…</p>
      <p v-else-if="query.error.value" class="note-err">{{ query.error.value }}</p>

      <template v-else>
        <p v-if="rows.length === 0" class="t-sm">这一组还没有项目。</p>

        <div v-else class="proj-list">
          <article v-for="row in visible" :key="row.id" class="task-row">
            <div class="row-main">
              <strong class="proj-name">{{ row.name }}</strong>
              <span class="badge" :class="projectStatusClass(row.status)">{{ row.status }}</span>
              <span class="t-micro proj-progress">{{ row.progressDisplay }}</span>
            </div>
            <div class="row-side">
              <span class="t-micro">{{ row.ownerDeptName ?? "未分配组" }}</span>
              <span class="t-micro">{{ planText(row) }}</span>
            </div>
            <p v-if="row.collabDeptIds.length > 0" class="t-micro proj-meta">
              协作组 {{ row.collabDeptIds.length }} 个
            </p>
            <p v-if="row.description" class="t-sm proj-desc">{{ row.description }}</p>
          </article>

          <p v-if="visible.length === 0" class="t-sm">本页没有在办项目。</p>
        </div>

        <div class="pager">
          <button class="btn sec" type="button" :disabled="pageNo <= 1" @click="turn(-1)">上一页</button>
          <button class="btn sec" type="button" :disabled="pageNo >= lastPage" @click="turn(1)">下一页</button>
          <span class="t-micro pager-note">
            项目完成率按全部关联事项统计；没有事项时显示「暂无事项」而不是 0%。
          </span>
        </div>
      </template>
    </div>
  </section>
</template>

<style scoped>
.proj-filter {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--c-text-2);
}
.proj-list { display: grid; gap: var(--sp-2); }
.proj-name { font-size: 15px; }
.proj-progress { color: var(--c-text-2); }
.proj-meta, .proj-desc { margin: 4px 0 0; color: var(--c-text-3); }
.pager {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  margin-top: var(--sp-3);
  flex-wrap: wrap;
}
.pager-note { color: var(--c-text-3); line-height: 1.6; }
</style>