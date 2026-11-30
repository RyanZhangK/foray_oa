<script setup lang="ts">
import { ref } from "vue";
import {
  formatStamp,
  useForayQuery,
  type MigrationReportResp,
  type MigrationTableRow,
} from "../../shared/api/foray";

const batchNo = ref("");
const { data, error, loading, reload } = useForayQuery<MigrationReportResp>(() =>
  batchNo.value ? `/migration/report?batchNo=${encodeURIComponent(batchNo.value)}` : "/migration/report",
);

function conserveText(row: MigrationTableRow): string {
  if (row.beforeRows === null || row.afterRows === null) return "—";
  return `${row.beforeRows} → ${row.afterRows}`;
}

function tableRowClass({ row }: { row: MigrationTableRow }): string {
  return row.conserved ? "" : "is-broken";
}

function statusText(status: number | null): string {
  if (status === 1) return "进行中";
  if (status === 2) return "成功";
  if (status === 3) return "有失败";
  return "—";
}
</script>

<template>
  <section class="card" v-loading="loading">
    <div class="row" style="justify-content: space-between">
      <h2 class="mr-title">批次级回执</h2>
      <div class="row">
        <el-input
          v-model="batchNo"
          placeholder="批次号（留空=最近一次）"
          style="width: 220px"
          clearable
          @keyup.enter="reload"
        />
        <el-button @click="reload">查询</el-button>
      </div>
    </div>

    <p v-if="error" class="note-err">接口不可用：{{ error }}</p>

    <template v-else-if="data">
      <el-alert
        :title="data.settled ? `批次 ${data.batchNo ?? '—'} 已收口` : `批次 ${data.batchNo ?? '—'} 未收口：失败 ${data.failedRows} 条、未解决 ${data.unresolvedIssues} 条`"
        :type="data.settled ? 'success' : 'warning'"
        :closable="false"
        show-icon
      />

      <el-row :gutter="16" class="mr-kv">
        <el-col :span="12"><el-statistic title="已映射旧记录" :value="data?.mappedRows ?? 0" /></el-col>
        <el-col :span="12">
          <el-statistic title="统计时刻" :value="data?.sampledAt ?? 0" :formatter="formatStamp" /></el-col>
      </el-row>

      <h3 class="mr-title">表级计数</h3>
      <el-table :data="data.tables" :row-class-name="tableRowClass">
        <el-table-column label="表" min-width="240">
          <template #default="{ row }">
            <b>{{ row.legacyTableLabel }} → {{ row.targetTable }}</b>
          </template>
        </el-table-column>
        <el-table-column label="计数" min-width="300">
          <template #default="{ row }">
            <span class="t-sm" style="color: var(--c-text-2)">
              源 {{ row.sourceCount }} · 成功 {{ row.successCount }} · 失败 {{ row.failedCount }} ·
              丢弃 {{ row.droppedCount }} · 新增 {{ row.insertedCount }} · 复用 {{ row.updatedCount }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="守恒" width="140" align="right">
          <template #default="{ row }">
            <el-tag :type="row.conserved ? 'success' : 'danger'" size="small" disable-transitions>
              {{ conserveText(row) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag type="info" size="small" effect="plain" disable-transitions>{{ statusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="" width="110">
          <template #default="{ row }">
            <el-tag v-if="row.issueCount" type="warning" size="small" disable-transitions>问题 {{ row.issueCount }}</el-tag>
          </template>
        </el-table-column>
      </el-table>

      <h3 class="mr-title">未解决条目（最多 50 条）</h3>
      <el-table :data="data.issues">
        <el-table-column label="类别" width="120">
          <template #default="{ row }"><el-tag size="small" effect="plain" disable-transitions>{{ row.kind }}</el-tag></template>
        </el-table-column>
        <el-table-column label="定位" width="220">
          <template #default="{ row }"><span class="t-sm" style="color: var(--c-text-3)">{{ row.legacyTable }}/{{ row.legacyId }}</span></template>
        </el-table-column>
        <el-table-column label="说明">
          <template #default="{ row }">{{ row.detail }}</template>
        </el-table-column>
        <template #empty><el-empty description="没有未解决条目" :image-size="80" /></template>
      </el-table>
    </template>
  </section>
</template>

<style scoped>
.mr-title {
  margin: 0;
  font-size: var(--fs-18);
  font-weight: 700;
  color: var(--c-ink);
}
h3.mr-title {
  margin: var(--sp-4) 0 var(--sp-2);
  font-size: var(--fs-sm);
  letter-spacing: 0.06em;
  color: var(--c-text-2);
}
.mr-kv {
  margin-bottom: var(--sp-3);
}
:deep(.el-table .is-broken) {
  background: var(--c-danger-bg);
  box-shadow: inset 3px 0 0 var(--c-danger);
}
</style>