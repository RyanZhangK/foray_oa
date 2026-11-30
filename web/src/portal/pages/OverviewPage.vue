<script setup lang="ts">
import { computed } from "vue";
import { formatAmount, formatPercent, useForayQuery, type OverviewResp } from "../../shared/api/foray";

const { data, error, loading, reload } = useForayQuery<OverviewResp>(() => "/overview/summary");

const scopeText = computed(() => {
  if (!data.value) return "";
  return data.value.allGroups ? "全组可见" : `仅本组（${data.value.visibleDeptIds?.join(" / ") ?? "—"}）`;
});

const attendanceNote = computed(() => {
  const block = data.value?.attendance;
  if (!block) return "";
  if (block.settledMembers === 0) return "本周尚未结算";
  if (block.settledMembers === block.onLeaveMembers) return "本周全员请假，达标率不参与判定";
  return `已结算 ${block.settledMembers} 人，请假 ${block.onLeaveMembers} 人`;
});
</script>

<template>
  <section class="card" v-loading="loading">
    <div class="row" style="justify-content: space-between">
      <div class="row">
        <h2 class="module-title">总览</h2>
        <el-tag type="info" effect="plain">{{ scopeText }}</el-tag>
      </div>
      <el-button @click="reload">刷新</el-button>
    </div>

    <p v-if="error" class="note-err">接口不可用：{{ error }}</p>

    <el-row v-else-if="data" :gutter="16" class="ov-grid">
      <el-col :xs="24" :sm="12" :md="6">
        <el-card shadow="never" class="ov-tile">
          <p class="ov-label">项目</p>
          <p class="ov-no">{{ data.projects.total }}</p>
          <el-descriptions :column="2" size="small" class="ov-metrics">
            <el-descriptions-item label="进行中">{{ data.projects.inProgress }}</el-descriptions-item>
            <el-descriptions-item label="筹备中">{{ data.projects.preparing }}</el-descriptions-item>
            <el-descriptions-item label="已结束">{{ data.projects.finished }}</el-descriptions-item>
            <el-descriptions-item label="已归档">{{ data.projects.archived }}</el-descriptions-item>
          </el-descriptions>
        </el-card>
      </el-col>

      <el-col :xs="24" :sm="12" :md="6">
        <el-card shadow="never" class="ov-tile">
          <p class="ov-label">事项</p>
          <p class="ov-no">{{ data.tasks.total }}</p>
          <el-descriptions :column="2" size="small" class="ov-metrics">
            <el-descriptions-item label="进行中">{{ data.tasks.inProgress }}</el-descriptions-item>
            <el-descriptions-item label="受阻">{{ data.tasks.blocked }}</el-descriptions-item>
            <el-descriptions-item label="已完成">{{ data.tasks.done }}</el-descriptions-item>
            <el-descriptions-item label="已取消">{{ data.tasks.cancelled }}</el-descriptions-item>
          </el-descriptions>
          <el-progress :percentage="data.tasks.completionRate" :stroke-width="8" />
          <p class="ov-alert">逾期 {{ data.tasks.overdue }} · 临期 {{ data.tasks.dueSoon }}</p>
        </el-card>
      </el-col>

      <el-col :xs="24" :sm="12" :md="6">
        <el-card shadow="never" class="ov-tile">
          <p class="ov-label">采购</p>
          <p class="ov-no">{{ data.procurement.total }}</p>
          <el-descriptions :column="2" size="small" class="ov-metrics">
            <el-descriptions-item label="待批复">{{ data.procurement.pendingApproval }}</el-descriptions-item>
            <el-descriptions-item label="已批复">{{ data.procurement.approved }}</el-descriptions-item>
            <el-descriptions-item label="已采购">{{ data.procurement.purchased }}</el-descriptions-item>
            <el-descriptions-item label="合计金额">{{ formatAmount(data.procurement.totalAmount) }}</el-descriptions-item>
          </el-descriptions>
        </el-card>
      </el-col>

      <el-col :xs="24" :sm="12" :md="6">
        <el-card shadow="never" class="ov-tile">
          <p class="ov-label">考勤</p>
          <p class="ov-no">{{ formatPercent(data.attendance.okRate) }}</p>
          <el-descriptions :column="2" size="small" class="ov-metrics">
            <el-descriptions-item label="已结算">{{ data.attendance.settledMembers }}</el-descriptions-item>
            <el-descriptions-item label="达标">{{ data.attendance.okMembers }}</el-descriptions-item>
            <el-descriptions-item label="请假">{{ data.attendance.onLeaveMembers }}</el-descriptions-item>
            <el-descriptions-item label="异常打卡">{{ data.attendance.anomalyMembers }}</el-descriptions-item>
          </el-descriptions>
          <p class="ov-alert">{{ attendanceNote }}</p>
        </el-card>
      </el-col>
    </el-row>
  </section>
</template>

<style scoped>
.module-title {
  font-size: var(--fs-18);
  font-weight: 700;
  color: var(--c-ink);
}
.ov-tile {
  height: 100%;
}
.ov-label {
  margin: 0 0 var(--sp-2);
  color: var(--c-text-3);
  font-size: var(--fs-12);
  letter-spacing: 0.04em;
}
.ov-no {
  margin: 0 0 var(--sp-2);
  font-family: var(--f-num);
  font-size: var(--fs-2xl);
  font-weight: 700;
  line-height: 1;
  color: var(--c-ink);
}
.ov-metrics {
  margin-bottom: var(--sp-2);
}
.ov-alert {
  margin-top: auto;
  color: var(--c-text-3);
  font-size: var(--fs-12);
}
</style>