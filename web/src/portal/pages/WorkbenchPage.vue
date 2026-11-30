<script setup lang="ts">
/**
 * 07 工作台：自己的待办、待批复采购、本周考勤、群体风险。
 *
 * 与总览的区别：总览是「这个组现在什么样」，工作台是「我接下来该干什么」。
 * 所以排序只看截止边界（后端已按 COALESCE(due_time, due_date 当日 00:00) 升序），
 * 临期与逾期两个标记也只是把后端算好的布尔值翻成颜色，不在前端重算 72 小时。
 */
import {
  formatDate,
  formatHours,
  formatStamp,
  useForayQuery,
  type WorkbenchItem,
  type WorkbenchResp,
} from "../../shared/api/foray";

const { data, error, loading, reload } = useForayQuery<WorkbenchResp>(() => "/workbench/summary");

/** 截止边界的显示：纯日期的表项不显示时分，避免「虚构的小时精度」。 */
function dueText(item: WorkbenchItem): string {
  if (!item.dueBoundary) return "未排期";
  const day = item.dueBoundary.slice(0, 10);
  if (item.dueDateOnly) return day;
  return `${day} ${item.dueBoundary.slice(11, 16)}`;
}

function rowClass(item: WorkbenchItem): string {
  if (item.overdue) return "task-row is-late";
  if (item.dueSoon) return "task-row is-soon";
  return "task-row";
}
</script>

<template>
  <section class="card" v-loading="loading">
    <div class="module-head">
      <span class="module-tag">WORKBENCH</span>
      <span class="t-sm">我的待办</span>
      <span class="spacer"></span>
      <button class="btn ghost sm" type="button" @click="reload">刷新</button>
    </div>

    <div class="module-body">
      <p v-if="error" class="note-err">接口不可用：{{ error }}</p>

      <template v-else-if="data">
        <div class="wb-summary">
          <div class="plate">
            <span class="no">{{ data.summary.openCount }}</span>
            <span class="meta">OPEN<br />待办</span>
          </div>
          <div class="kv wb-kv">
            <span>逾期</span><b class="t-num">{{ data.summary.overdueCount }}</b>
            <span>临期（72h）</span><b class="t-num">{{ data.summary.dueSoonCount }}</b>
            <span>缺截止时间</span><b class="t-num">{{ data.summary.missingDueCount }}</b>
            <span>待批复采购</span><b class="t-num">{{ data.pendingProcurementCount }}</b>
            <span>下一个截止</span><b class="t-num">{{ formatStamp(data.summary.nextDueBoundary) }}</b>
          </div>
        </div>

        <ul class="wb-list scroll-list" v-if="data.items.length">
          <li v-for="item in data.items" :key="item.id" :class="rowClass(item)">
            <span class="prio" :data-p="item.priority ?? 'P2'">{{ item.priority ?? "P2" }}</span>
            <span class="row-main">
              <b>{{ item.name }}</b>
              <small>{{ item.execStatusLabel ?? "未开始" }} · 项目 {{ item.projectId ?? "—" }}</small>
            </span>
            <span class="row-side">
              <span v-if="item.overdue" class="badge danger">逾期</span>
              <span v-else-if="item.dueSoon" class="badge warn">临期</span>
              <span class="t-num">{{ dueText(item) }}</span>
            </span>
          </li>
        </ul>
        <p v-else class="t-sm">当前没有待办。空列表不代表数据缺失，是这一组确实没有未完成事项。</p>

        <div class="wb-split">
          <article class="wb-block">
            <p class="t-micro">THIS WEEK</p>
            <p class="wb-hours t-num">{{ formatHours(data.attendance.hours) }}</p>
            <p class="t-sm">
              <template v-if="!data.attendance.settled">本周尚未结算，周结算任务在周一 00:00 触发</template>
              <template v-else-if="data.attendance.onLeave">本周整周请假，不参与达标判定</template>
              <template v-else-if="data.attendance.ok">本周已达标（&gt; 30 小时）</template>
              <template v-else>本周未达标（恰好 30 小时不算达标）</template>
            </p>
            <p class="t-micro">
              周起始 {{ formatDate(data.attendance.weekStart) }} · 异常打卡
              {{ data.attendance.anomalyCount ?? 0 }}
            </p>
          </article>

          <article class="wb-block">
            <p class="t-micro">RISK</p>
            <ul v-if="data.risks.length" class="wb-risks">
              <li v-for="risk in data.risks" :key="risk.kind">
                <span class="badge warn">{{ risk.kindLabel }}</span>
                <b class="t-num">{{ risk.count }}</b>
                <small>{{ risk.hint }}</small>
              </li>
            </ul>
            <p v-else class="t-sm">当前没有未解决的迁移条目。</p>
          </article>
        </div>
      </template>
    </div>
  </section>
</template>

<style scoped>
.wb-summary {
  display: flex;
  align-items: flex-start;
  gap: var(--sp-4);
  flex-wrap: wrap;
  margin-bottom: var(--sp-4);
}

.wb-kv {
  flex: 1;
  min-width: 240px;
}

.kv b {
  font-family: var(--f-num);
}

.wb-list {
  list-style: none;
  margin: 0;
  padding: 0;
}

.wb-list .task-row {
  border-bottom: var(--bd-1) solid var(--c-divider);
}

/* 状态左条：用 components.css 里 task-row::before 的同一根 3px 竖条，
   只换颜色，不新增一套行结构 */
:deep(.task-row.is-late)::before,
:deep(.task-row.is-soon)::before {
  transform: scaleY(1);
}

:deep(.task-row.is-late)::before {
  background: var(--c-danger);
}

:deep(.task-row.is-soon)::before {
  background: var(--c-warn);
}

.wb-split {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: var(--sp-3);
  margin-top: var(--sp-4);
}

.wb-block {
  padding: var(--sp-3);
  border: var(--bd-1) solid var(--c-divider);
  background: var(--c-white);
  min-width: 0;
}

.wb-hours {
  font: 700 var(--fs-2xl) / 1 var(--f-num);
  margin: var(--sp-2) 0;
}

.wb-risks {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: var(--sp-2);
}

.wb-risks li {
  display: flex;
  align-items: baseline;
  gap: var(--sp-2);
  flex-wrap: wrap;
}

.wb-risks small {
  color: var(--c-text-3);
  font-size: var(--fs-xs);
}

@media (max-width: 900px) {
  /* 状态左条：用 components.css 里 task-row::before 的同一根 3px 竖条，
   只换颜色，不新增一套行结构 */
:deep(.task-row.is-late)::before,
:deep(.task-row.is-soon)::before {
  transform: scaleY(1);
}

:deep(.task-row.is-late)::before {
  background: var(--c-danger);
}

:deep(.task-row.is-soon)::before {
  background: var(--c-warn);
}

.wb-split {
    grid-template-columns: 1fr;
  }
}
</style>