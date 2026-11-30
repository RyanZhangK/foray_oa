<script setup lang="ts">
/**
 * 日程列表页。
 *
 * 排序与分页都交给后端：日程的「开始时间」有整天与精确时刻两种形态，
 * 前端按字符串或毫秒自己排会排错（整天日程落在当天 00:00，和同一天的定时日程混在一起）。
 *
 * 状态文案读后端 `statusText`：日程状态在阶段 0 的对照表里有一组兼容别名
 * （待进行 / 进行中 / 已结束 都要归一成正常），那套归一逻辑只该存在后端一处。
 */
import { computed, ref } from "vue";
import {
  formatStamp,
  scheduleSpanText,
  useForayQuery,
  type PageResult,
  type ScheduleRow,
} from "../../shared/api/foray";

const pageNo = ref(1);
const pageSize = ref(20);

const query = useForayQuery<PageResult<ScheduleRow>>(
  () => `/schedule/page?pageNo=${pageNo.value}&pageSize=${pageSize.value}`,
);

const rows = computed(() => query.data.value?.list ?? []);
const total = computed(() => query.data.value?.total ?? 0);
const lastPage = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)));

function turn(delta: number): void {
  const next = pageNo.value + delta;
  if (next < 1 || next > lastPage.value) return;
  pageNo.value = next;
  void query.reload();
}

/** 已取消的日程仍然列出（历史可查），只是标灰并加删除线样式。 */
function statusClass(row: ScheduleRow): string {
  return row.status === 2 ? "neutral" : "ok";
}
</script>

<template>
  <section class="card">
    <div class="module-head">
      <span class="module-tag">日程</span>
      <span class="t-sm">{{ total }} 条 · 第 {{ pageNo }} / {{ lastPage }} 页</span>
    </div>

    <div class="module-body">
      <p v-if="query.loading.value" class="t-sm">加载中…</p>
      <p v-else-if="query.error.value" class="note-err">{{ query.error.value }}</p>

      <template v-else>
        <p v-if="rows.length === 0" class="t-sm">
          还没有日程。日程与事项不同：日程描述「什么时候大家都得在场」，事项描述「谁要交付什么」。
        </p>

        <div v-else class="sched-list">
          <article v-for="row in rows" :key="row.id" class="sched-row">
            <div class="row-main">
              <span class="t-mono sched-time">{{ scheduleSpanText(row) }}</span>
              <strong class="sched-name">{{ row.name }}</strong>
              <span class="badge" :class="statusClass(row)">{{ row.statusText }}</span>
              <span v-if="row.allDay" class="badge neutral">全天</span>
            </div>
            <div class="row-side">
              <span class="t-micro">{{ row.kind ?? "其他" }}</span>
              <span class="t-micro">{{ row.location ?? "未填写地点" }}</span>
              <span class="t-micro">{{ row.projectName ?? "不挂项目" }}</span>
            </div>
            <p class="t-micro sched-meta">
              创建 {{ formatStamp(row.createTime) }}
              <template v-if="row.groupDeptIds.length > 0"> · 涉及 {{ row.groupDeptIds.length }} 个组</template>
              <template v-if="row.participantUserIds.length > 0"> · 参与 {{ row.participantUserIds.length }} 人</template>
            </p>
          </article>
        </div>

        <div class="pager">
          <button class="btn sec" type="button" :disabled="pageNo <= 1" @click="turn(-1)">上一页</button>
          <button class="btn sec" type="button" :disabled="pageNo >= lastPage" @click="turn(1)">下一页</button>
          <span class="t-micro pager-note">已取消的日程保留在列表里，方便回查；排序与状态都由后端给出。</span>
        </div>
      </template>
    </div>
  </section>
</template>

<style scoped>
.sched-list { display: grid; gap: var(--sp-2); }
.sched-time { color: var(--c-text-3); white-space: nowrap; }
.sched-name { font-size: 15px; }
.sched-meta { margin: 4px 0 0; color: var(--c-text-3); }
.pager {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  margin-top: var(--sp-3);
  flex-wrap: wrap;
}
.pager-note { color: var(--c-text-3); line-height: 1.6; }
</style>