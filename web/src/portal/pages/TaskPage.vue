<script setup lang="ts">
/**
 * 事项列表页。
 *
 * 只读列表 + 分页，理由：事项的写操作（提交验收、验收通过/退回）都走 Flowable 流程，
 * 而流程节点、候选人、权限面都在后端裁决。在列表页放一个「提交验收」按钮，
 * 等于在前端复制一份「谁能验收谁」的规则——那条规则刚在阶段 2 被拍板为「组长只验收本组」，
 * 前端抄一份就一定会漂移。验收入口放在 BPM 待办里（工作台卡片已指向那里）。
 *
 * 临期 / 逾期标记直接读后端字段：72 小时口径只在阶段 0 对照表里定义过一次，
 * 前端重算一次就会在某个边界上与后端打架。
 */
import { computed, ref } from "vue";
import {
  dueText,
  formatStamp,
  taskStatusText,
  useForayQuery,
  type PageResult,
  type TaskRow,
} from "../../shared/api/foray";

const pageNo = ref(1);
const pageSize = ref(20);
const onlyLate = ref(false);

const query = useForayQuery<PageResult<TaskRow>>(
  () => `/task/page?pageNo=${pageNo.value}&pageSize=${pageSize.value}`,
);

const rows = computed(() => query.data.value?.list ?? []);
const total = computed(() => query.data.value?.total ?? 0);
const visible = computed(() => (onlyLate.value ? rows.value.filter((row) => row.overdue || row.dueSoon) : rows.value));
const lastPage = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)));

function turn(delta: number): void {
  const next = pageNo.value + delta;
  if (next < 1 || next > lastPage.value) return;
  pageNo.value = next;
  void query.reload();
}

/** 优先级只用 P0~P3 四个值；后端存字符串，`.prio[data-p]` 里按这个属性上色。 */
function priorityOf(row: TaskRow): string {
  return ["P0", "P1", "P2", "P3"].includes(row.priority) ? row.priority : "P2";
}
</script>

<template>
  <section class="card">
    <div class="module-head">
      <span class="module-tag">事项</span>
      <span class="t-sm">{{ total }} 条 · 第 {{ pageNo }} / {{ lastPage }} 页</span>
      <label class="task-filter t-micro">
        <input v-model="onlyLate" type="checkbox" />
        只看临期与逾期
      </label>
    </div>

    <div class="module-body">
      <p v-if="query.loading.value" class="t-sm">加载中…</p>
      <p v-else-if="query.error.value" class="note-err">{{ query.error.value }}</p>

      <template v-else>
        <p v-if="rows.length === 0" class="t-sm">这一组还没有事项。事项由组长在项目下创建。</p>

        <div v-else class="task-list">
          <article
            v-for="row in visible"
            :key="row.id"
            class="task-row"
            :class="{ 'is-late': row.overdue, 'is-soon': !row.overdue && row.dueSoon }"
          >
            <div class="row-main">
              <span class="prio" :data-p="priorityOf(row)">{{ priorityOf(row) }}</span>
              <strong class="task-name">{{ row.name }}</strong>
              <span class="badge" :class="row.acceptResult === 1 ? 'ok' : row.overdue ? 'danger' : 'neutral'">
                {{ taskStatusText(row) }}
              </span>
              <span v-if="row.dueSoon" class="badge warn">临期</span>
              <span v-if="row.overdue" class="badge danger">逾期</span>
            </div>
            <div class="row-side">
              <span class="t-micro">{{ row.ownerDeptName ?? "未分配组" }}</span>
              <span class="t-micro">{{ row.projectName ?? "未挂项目" }}</span>
              <span class="t-num">截止 {{ dueText(row) }}</span>
            </div>
            <p v-if="row.blockerNote" class="t-sm task-blocker">受阻原因：{{ row.blockerNote }}</p>
          </article>

          <p v-if="visible.length === 0" class="t-sm">本页没有临期或逾期的事项。</p>
        </div>

        <div class="pager">
          <button class="btn sec" type="button" :disabled="pageNo <= 1" @click="turn(-1)">上一页</button>
          <button class="btn sec" type="button" :disabled="pageNo >= lastPage" @click="turn(1)">下一页</button>
          <span class="t-micro pager-note">
            验收走流程：组长在「待办」里通过或退回，驳回要写原因；这里只读不写，避免前端复制一份权限规则。
          </span>
        </div>
      </template>
    </div>
  </section>
</template>

<style scoped>
.task-filter {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--c-text-2);
}
.task-list { display: grid; gap: var(--sp-2); }
.task-name { font-size: 15px; }
.task-blocker { margin: 4px 0 0; color: var(--c-danger); }
/* 临期 / 逾期左条：沿用 components.css 里 task-row::before 的同一根 3px 竖条，
   只换颜色，不新增一套行结构（与工作台页保持同一视觉语言） */
:deep(.task-row.is-late)::before,
:deep(.task-row.is-soon)::before { transform: scaleY(1); }
:deep(.task-row.is-late)::before { background: var(--c-danger); }
:deep(.task-row.is-soon)::before { background: var(--c-warn); }
.pager {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  margin-top: var(--sp-3);
  flex-wrap: wrap;
}
.pager-note { color: var(--c-text-3); line-height: 1.6; }
</style>