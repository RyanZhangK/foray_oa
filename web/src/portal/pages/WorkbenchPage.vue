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

const { data, error, loading, reload } = useForayQuery<WorkbenchResp>(() => "/workbench/summary");
const { detail, detailError, openDetail, closeDetail } = useProcessDetail<TaskRow>("task", (id) => `/task/get?id=${encodeURIComponent(id)}`);

function statusTagType(row: TaskRow): "success" | "warning" | "danger" | "info" | "primary" {
  if (row.acceptResult === 1) return "success";
  if (row.acceptResult === 2) return "warning";
  if (row.acceptResult === 3) return "info";
  if (row.execStatus === 2) return "danger";
  if (row.execStatus === 3) return "success";
  if (row.execStatus === 1) return "primary";
  return "info";
}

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
    <div class="row" style="justify-content: space-between">
      <div class="row">
        <h2 class="module-title">我的待办</h2>
        <span class="t-sm" style="color: var(--c-text-3)">按截止时间升序</span>
      </div>
      <el-button @click="reload">刷新</el-button>
    </div>

    <p v-if="error" class="note-err">接口不可用：{{ error }}</p>

    <template v-else-if="data">
      <div class="wb-summary">
        <el-statistic title="待办" :value="data.summary.openCount" />
        <el-statistic title="逾期" :value="data.summary.overdueCount" />
        <el-statistic title="临期" :value="data.summary.dueSoonCount" />
        <el-statistic title="缺截止" :value="data.summary.missingDueCount" />
        <el-statistic title="待批复采购" :value="data.pendingProcurementCount" />
        <el-statistic title="下一个截止" :value="data?.summary.nextDueBoundary ?? 0" :formatter="formatStamp" />
      </div>

      <el-table :data="data.items" :row-class-name="rowClass" class="wb-table">
        <el-table-column label="优先级" width="96">
          <template #default="{ row }">
            <el-tag size="small" effect="plain" disable-transitions>{{ row.priority ?? "P2" }}</el-tag>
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
.module-title {
  font-size: var(--fs-18);
  font-weight: 700;
  color: var(--c-ink);
}
.ov-label {
  margin: 0 0 var(--sp-2);
  color: var(--c-text-3);
  font-size: var(--fs-12);
  letter-spacing: 0.04em;
}
.wb-summary {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-4);
  margin-bottom: var(--sp-3);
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
  font-size: var(--fs-2xl);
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