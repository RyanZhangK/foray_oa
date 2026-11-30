<script setup lang="ts">
import { computed } from "vue";
import { formatStamp, useForayQuery, type QualityResp } from "../../shared/api/foray";

const CHECKS = useForayQuery<QualityResp>(() => "/migration/quality");
const REPORT = useForayQuery<{
  batchNo: string | null;
  settled: boolean;
  unresolvedIssues: number;
  mappedRows: number;
  failedRows: number;
  tables: unknown[];
  issues: unknown[];
  sampledAt: number;
}>(() => "/migration/report");

function checkTagType(check: { count: number; passed: boolean }): "info" | "danger" | "success" {
  if (check.count < 0) return "info";
  return check.passed ? "success" : "danger";
}

function checkLabel(check: { count: number; passed: boolean }): string {
  if (check.count < 0) return "未知";
  return check.passed ? "通过" : `${check.count} 条`;
}

const settledText = computed(() => {
  const report = REPORT.data.value;
  if (!report || !report.batchNo) return "还没有任何迁移批次";
  return report.settled
    ? `批次 ${report.batchNo} 已收口，可以进阶段 5`
    : `批次 ${report.batchNo} 尚未收口：未解决 ${report.unresolvedIssues} 条，失败 ${report.failedRows} 条`;
});
</script>

<template>
  <div class="dq-wrap">
    <section class="card" v-loading="CHECKS.loading.value">
      <div class="row" style="justify-content: space-between">
        <h2 class="module-title">七条口径</h2>
        <el-button @click="CHECKS.reload">刷新</el-button>
      </div>

      <p v-if="CHECKS.error.value" class="note-err">接口不可用：{{ CHECKS.error.value }}</p>

      <template v-else-if="CHECKS.data.value">
        <el-table :data="CHECKS.data.value.checks" class="dq-table">
          <el-table-column label="口径" width="280">
            <template #default="{ row }"><span class="t-sm" style="color: var(--c-text-2)">{{ row.key }}</span></template>
          </el-table-column>
          <el-table-column label="判定" min-width="220">
            <template #default="{ row }">{{ row.label }}</template>
          </el-table-column>
          <el-table-column label="结果" width="140" align="right">
            <template #default="{ row }">
              <el-tag :type="checkTagType(row)" size="small" disable-transitions>{{ checkLabel(row) }}</el-tag>
            </template>
          </el-table-column>
        </el-table>

        <div class="dq-unresolved">
          <el-statistic title="待签认" :value="CHECKS.data.value.unresolvedIssues" />
          <el-table :data="CHECKS.data.value.issues" size="small" class="dq-kinds">
            <el-table-column label="类别">
              <template #default="{ row }"><span class="t-sm" style="color: var(--c-text-2)">{{ row.kind }}</span></template>
            </el-table-column>
            <el-table-column label="" width="88" align="right">
              <template #default="{ row }"><span class="t-num">{{ row.count }}</span></template>
            </el-table-column>
            <el-table-column label="说明">
              <template #default="{ row }">{{ row.kindLabel }}</template>
            </el-table-column>
          </el-table>
        </div>

        <p class="t-micro" style="color: var(--c-text-3)">
          统计时刻 {{ formatStamp(CHECKS.data.value.sampledAt) }} · 口径与判定详见 docs/stage4-migration-and-overview.md §7
        </p>
      </template>
    </section>

    <section class="card" v-loading="REPORT.loading.value">
      <div class="row" style="justify-content: space-between">
        <h2 class="module-title">最近批次</h2>
        <el-button @click="REPORT.reload">刷新</el-button>
      </div>

      <p v-if="REPORT.error.value" class="note-err">接口不可用：{{ REPORT.error.value }}</p>

      <template v-else-if="REPORT.data.value">
        <el-alert
          :title="settledText"
          :type="REPORT.data.value.settled ? 'success' : 'warning'"
          :closable="false"
          show-icon
        />
        <el-row :gutter="16" class="dq-kv">
          <el-col :span="6"><el-statistic title="已映射旧记录" :value="REPORT.data.value.mappedRows" /></el-col>
          <el-col :span="6"><el-statistic title="失败条数" :value="REPORT.data.value.failedRows" /></el-col>
          <el-col :span="6"><el-statistic title="未解决条目" :value="REPORT.data.value.unresolvedIssues" /></el-col>
          <el-col :span="6">
            <el-statistic title="统计时刻" :formatter="() => formatStamp(REPORT.data.value ? REPORT.data.value.sampledAt : 0)" />
          </el-col>
        </el-row>
        <p class="t-sm" style="color: var(--c-text-3)">表级前后行数与守恒结论见「迁移报告」页。</p>
      </template>
    </section>
  </div>
</template>

<style scoped>
.dq-wrap {
  display: grid;
  gap: var(--sp-3);
}
.module-title {
  font-size: var(--fs-18);
  font-weight: 700;
  color: var(--c-ink);
}
.dq-table {
  margin-bottom: var(--sp-3);
}
.dq-unresolved {
  display: flex;
  gap: var(--sp-4);
  align-items: flex-start;
  margin-bottom: var(--sp-2);
}
.dq-kinds {
  flex: 1;
  min-width: 0;
}
.dq-kv {
  margin-bottom: var(--sp-2);
}
</style>