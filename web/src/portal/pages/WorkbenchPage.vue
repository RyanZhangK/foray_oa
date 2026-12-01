<script setup lang="ts">
import {
  dueText,
  formatHours,
  formatStamp,
  taskStatusText,
  useForayQuery,
  type TaskRow,
  type WorkbenchItem,
  type WorkbenchResp,
} from "../../shared/api/foray";
import { useProcessDetail } from "../../shared/api/useProcessDetail";
import { priorityOf, priorityTagType, statusTagType } from "../../shared/ui/tag";

const { data, error, loading, reload } = useForayQuery<WorkbenchResp>(() => "/workbench/summary");
const { detail, detailError, openDetail, closeDetail } = useProcessDetail<TaskRow>("task", (id) => `/task/get?id=${encodeURIComponent(id)}`);

function dueBoundaryText(item: WorkbenchItem): string {
  if (!item.dueBoundary) return "未排期";
  const day = item.dueBoundary.slice(0, 10);
  return item.dueDateOnly ? day : `${day} ${item.dueBoundary.slice(11, 16)}`;
}

function rowClass({ row }: { row: WorkbenchItem }): string {
  return row.overdue ? "is-late" : row.dueSoon ? "is-soon" : "";
}
</script>

<template>
  <section class="card" v-loading="loading">
    <div class="row row-between">
      <div class="row">
        <h2 class="module-title">我的待办</h2>
        <span class="t-sm" style="color: var(--c-text-3)">按截止时间升序</span>
      </div>
      <el-button @click="reload">刷新</el-button>
    </div>

    <p v-if="error" class="note-err">接口不可用：{{ error }}</p>

    <template v-else-if="data">
      <!-- 重点区：逾期 / 临期 / 下一截止。三者回答的是「今天要先处理什么」，
           所以给最大的字号与语义色；其余计数退到下面一行小字。 -->
      <div class="wb-focus">
        <div class="wb-focus-tile tone-danger">
          <p class="ov-label">逾期</p>
          <p class="wb-focus-no">{{ data.summary.overdueCount }}</p>
          <p class="t-sub">{{ data.summary.overdueCount > 0 ? "已过截止时间，需要当天处理" : "没有逾期事项" }}</p>
        </div>
        <div class="wb-focus-tile tone-warn">
          <p class="ov-label">临期</p>
          <p class="wb-focus-no">{{ data.summary.dueSoonCount }}</p>
          <p class="t-sub">{{ data.summary.dueSoonCount > 0 ? "临近截止，需要盯一下" : "近期没有到期事项" }}</p>
        </div>
        <div class="wb-focus-tile">
          <p class="ov-label">下一个截止</p>
          <p class="wb-focus-due t-num">{{ formatStamp(data.summary.nextDueBoundary) }}</p>
          <p class="t-sub">{{ data.summary.nextDueBoundary === null ? "待办里都还没有排期" : "按截止时间最早的一条" }}</p>
        </div>
      </div>

      <p class="wb-secondary">
        <span>待办 <b class="t-num">{{ data.summary.openCount }}</b></span>
        <span>缺截止 <b class="t-num">{{ data.summary.missingDueCount }}</b></span>
        <span>待批复采购 <b class="t-num">{{ data.pendingProcurementCount }}</b></span>
      </p>

      <el-table :data="data.items" :row-class-name="rowClass" class="wb-table">
        <el-table-column label="优先级" width="96">
          <template #default="{ row }">
            <el-tag :type="priorityTagType(priorityOf(row))" size="small" effect="plain" disable-transitions>{{ priorityOf(row) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="事项" min-width="220">
          <template #default="{ row }">
            <a class="t-primary wb-link" href="#" @click.prevent="openDetail(row.id)">{{ row.name }}</a>
            <span class="t-sm" style="color: var(--c-text-3)">（项目 {{ row.projectId ?? "—" }}）</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="120">
          <template #default="{ row }">{{ row.execStatusLabel ?? "未开始" }}</template>
        </el-table-column>
        <el-table-column label="截止" width="180" align="right">
          <template #default="{ row }">
            <span class="row" style="gap: 6px; justify-content: flex-end">
              <el-tag v-if="row.overdue" type="danger" size="small" disable-transitions>逾期</el-tag>
              <el-tag v-else-if="row.dueSoon" type="warning" size="small" disable-transitions>临期</el-tag>
              <span class="t-num">{{ dueBoundaryText(row) }}</span>
            </span>
          </template>
        </el-table-column>
        <template #empty><el-empty description="当前没有待办" :image-size="80" /></template>
      </el-table>

      <el-row :gutter="16" class="wb-split">
        <el-col :xs="24" :md="12">
          <el-card shadow="never" class="wb-block">
            <p class="ov-label">THIS WEEK</p>
            <p class="wb-hours">{{ formatHours(data.attendance.hours) }}</p>
            <p class="t-sm" style="color: var(--c-text-3)">
              <template v-if="!data.attendance.settled">本周尚未结算（周结算在周一 00:00 触发）</template>
              <template v-else-if="data.attendance.onLeave">本周整周请假，不参与达标判定</template>
              <template v-else-if="data.attendance.ok">本周已达标（> 30 小时）</template>
              <template v-else>本周未达标（恰好 30 小时不算达标）</template>
            </p>
            <p class="t-micro" style="color: var(--c-text-3)">
              异常打卡 {{ data.attendance.anomalyCount ?? 0 }}
            </p>
          </el-card>
        </el-col>
        <el-col :xs="24" :md="12">
          <el-card shadow="never" class="wb-block">
            <p class="ov-label">RISK</p>
            <el-table v-if="data.risks.length" :data="data.risks" class="wb-risks" :show-header="false">
              <el-table-column width="140">
                <template #default="{ row }">
                  <el-tag type="warning" size="small" disable-transitions>{{ row.kindLabel }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column width="72" align="right">
                <template #default="{ row }"><span class="t-num">{{ row.count }}</span></template>
              </el-table-column>
              <el-table-column>
                <template #default="{ row }"><span class="t-sm" style="color: var(--c-text-3)">{{ row.hint }}</span></template>
              </el-table-column>
            </el-table>
            <el-empty v-else description="当前没有未解决的迁移条目" :image-size="80" />
          </el-card>
        </el-col>
      </el-row>
    </template>
  </section>

  <el-dialog
    v-if="detail || detailError"
    :model-value="true"
    title="事项详情"
    width="520px"
    align-center
    @update:model-value="() => closeDetail()"
  >
    <el-alert v-if="detailError" :title="detailError" type="error" :closable="false" show-icon />
    <el-descriptions v-else-if="detail" :column="1" border>
      <el-descriptions-item label="名称">{{ detail.name }}</el-descriptions-item>
      <el-descriptions-item label="状态">
        <el-tag :type="statusTagType(detail)" size="small" disable-transitions>{{ taskStatusText(detail) }}</el-tag>
      </el-descriptions-item>
      <el-descriptions-item label="主责组">{{ detail.ownerDeptName ?? "未分配组" }}</el-descriptions-item>
      <el-descriptions-item label="项目">{{ detail.projectName ?? "未挂项目" }}</el-descriptions-item>
      <el-descriptions-item label="截止"><span class="t-num">{{ dueText(detail) }}</span></el-descriptions-item>
      <el-descriptions-item label="优先级">{{ detail.priority ?? "—" }}</el-descriptions-item>
      <el-descriptions-item v-if="detail.blockerNote" label="受阻原因">{{ detail.blockerNote }}</el-descriptions-item>
    </el-descriptions>
    <template #footer>
      <el-button @click="closeDetail">关闭</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.wb-focus {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: var(--sp-4);
  margin-bottom: var(--sp-3);
}
.wb-focus-tile {
  padding: var(--sp-4) var(--sp-5);
  border: 1px solid var(--c-hidden);
  border-radius: var(--radius-lg);
  background: var(--c-white);
  box-shadow: var(--shadow-sm);
}
.wb-focus-tile.tone-danger {
  background: var(--c-danger-bg);
  border-color: var(--c-danger-line);
}
.wb-focus-tile.tone-warn {
  background: var(--c-warn-bg);
  border-color: var(--c-warn-line);
}
.wb-focus-no {
  margin: 0;
  font-family: var(--f-num);
  font-variant-numeric: tabular-nums;
  font-size: var(--fs-32);
  font-weight: 700;
  line-height: 1.1;
  color: var(--c-ink);
  /* 只对颜色给一点过渡：数值刷新时数字本身换掉，不给它做位移或缩放。 */
  transition: color var(--t-fast) var(--ease-soft);
}
.wb-focus-tile.tone-danger .wb-focus-no {
  color: var(--c-danger);
}
.wb-focus-tile.tone-warn .wb-focus-no {
  color: var(--c-warn);
}
.wb-focus-due {
  margin: 0;
  font-size: var(--fs-24);
  font-weight: 700;
  line-height: 1.2;
  color: var(--c-ink);
}
.wb-secondary {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-5);
  margin: 0 0 var(--sp-3);
  font-size: var(--fs-13);
  color: var(--c-text-3);
}
.wb-secondary b {
  font-weight: 600;
  color: var(--c-ink);
}
.wb-table {
  margin-bottom: var(--sp-3);
}
.wb-split {
  margin-top: var(--sp-2);
}
.wb-block {
  height: 100%;
}
.wb-hours {
  margin: var(--sp-2) 0;
  font-family: var(--f-num);
  font-size: var(--fs-32);
  font-weight: 700;
  line-height: 1;
  color: var(--c-ink);
}
.wb-risks :deep(.el-table__row) {
  --el-table-border-color: transparent;
}
.wb-link {
  text-decoration: none;
  cursor: pointer;
}
</style>