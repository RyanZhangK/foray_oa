<script setup lang="ts">
/**
 * 迁移报告：最近一次迁移的批次级回执。
 *
 * 这一页存在的理由是阶段 4 的出口条件「迁移后差异清单为空或已逐条签认」需要一个可看的证据面：
 * - `beforeRows → afterRows` 相等，证明第二次跑没有重复插入（幂等的可观察证据）；
 * - `insertedCount` 全 0 是同一件事的另一个角度（首次批次除外）；
 * - `conserved=false` 的行要红着显示 —— 行数不守恒说明要么漏迁要么重迁。
 *
 * 导航里没有单独的入口：它挂在 08 数据质量页上，作为「收口证据」而不是日常页面。
 */
import { ref } from "vue";
import {
  formatStamp,
  useForayQuery,
  type MigrationReportResp,
  type MigrationTableRow,
} from "../../shared/api/foray";

/** 可指定批次号；空串表示「最近一次」。 */
const batchNo = ref("");
const { data, error, loading, reload } = useForayQuery<MigrationReportResp>(() =>
  batchNo.value ? `/migration/report?batchNo=${encodeURIComponent(batchNo.value)}` : "/migration/report",
);

function conserveText(row: MigrationTableRow): string {
  if (row.beforeRows === null || row.afterRows === null) return "—";
  return `${row.beforeRows} → ${row.afterRows}`;
}

/** 行数守恒：前后不等就是真问题，不能和「正常插入」混为一谈。 */
function rowClass(row: MigrationTableRow): string {
  return row.conserved ? "mr-row" : "mr-row is-broken";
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
    <div class="module-head">
      <span class="module-tag">MIGRATION REPORT</span>
      <span class="t-sm">批次级回执</span>
      <span class="spacer"></span>
      <input
        v-model="batchNo"
        class="input sm"
        placeholder="批次号（留空=最近一次）"
        aria-label="批次号"
        @keyup.enter="reload"
      />
      <button class="btn ghost sm" type="button" @click="reload">查询</button>
    </div>

    <div class="module-body">
      <p v-if="error" class="note-err">接口不可用：{{ error }}</p>

      <template v-else-if="data">
        <p class="t-sm" :class="data.settled ? 'note-ok' : 'note-err'">
          批次 <b class="t-mono">{{ data.batchNo ?? "—" }}</b>：
          <template v-if="data.settled">已收口（无失败、未解决 0 条）</template>
          <template v-else>
            未收口 —— 失败 {{ data.failedRows }} 条、未解决 {{ data.unresolvedIssues }} 条
          </template>
        </p>

        <div class="kv mr-kv">
          <span>已映射旧记录</span><b class="t-num">{{ data.mappedRows }}</b>
          <span>统计时刻</span><b class="t-num">{{ formatStamp(data.sampledAt) }}</b>
        </div>

        <h3 class="mr-title">表级计数</h3>
        <ul class="mr-list scroll-list" v-if="data.tables.length">
          <li v-for="row in data.tables" :key="row.legacyTable" :class="rowClass(row)">
            <span class="row-main">
              <b>{{ row.legacyTableLabel }} → {{ row.targetTable }}</b>
              <small>
                源 {{ row.sourceCount }} · 成功 {{ row.successCount }} · 失败 {{ row.failedCount }} ·
                丢弃 {{ row.droppedCount }} · 新增 {{ row.insertedCount }} · 复用 {{ row.updatedCount }}
              </small>
            </span>
            <span class="row-side">
              <span :class="row.conserved ? 'badge ok' : 'badge danger'">{{ conserveText(row) }}</span>
              <span class="badge neutral">{{ statusText(row.status) }}</span>
              <span v-if="row.issueCount" class="badge warn">问题 {{ row.issueCount }}</span>
            </span>
          </li>
        </ul>
        <p v-else class="t-sm">这个批次没有任何表级记录。</p>

        <h3 class="mr-title">未解决条目（最多 50 条）</h3>
        <ul class="mr-issues scroll-list" v-if="data.issues.length">
          <li v-for="issue in data.issues" :key="`${issue.legacyTable}#${issue.legacyId}#${issue.kind}`">
            <span class="badge neutral t-mono">{{ issue.kind }}</span>
            <span class="t-mono mr-id">{{ issue.legacyTable }}/{{ issue.legacyId }}</span>
            <span class="row-main">{{ issue.detail }}</span>
          </li>
        </ul>
        <p v-else class="t-sm">没有未解决条目。</p>
      </template>
    </div>
  </section>
</template>

<style scoped>
.mr-kv {
  margin-bottom: var(--sp-4);
}

.mr-kv b {
  font-family: var(--f-num);
}

.mr-title {
  font: 600 var(--fs-sm) / 1.4 var(--f-cn);
  letter-spacing: .06em;
  color: var(--c-text-2);
  margin: var(--sp-4) 0 var(--sp-2);
}

.mr-list,
.mr-issues {
  list-style: none;
  margin: 0;
  padding: 0;
}

.mr-row {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  min-height: 52px;
  padding: var(--sp-2) var(--sp-3);
  border-bottom: var(--bd-1) solid var(--c-divider);
  flex-wrap: wrap;
}

.mr-row:last-child {
  border-bottom: 0;
}

/* 行数不守恒：整行加一道左侧红条，比只靠 badge 更难漏看 */
.mr-row.is-broken {
  box-shadow: inset 3px 0 0 var(--c-danger);
  background: var(--c-danger-bg);
}

.mr-issues li {
  display: flex;
  align-items: baseline;
  gap: var(--sp-2);
  padding: 6px 0;
  border-bottom: var(--bd-1) solid var(--c-divider);
  flex-wrap: wrap;
  font-size: var(--fs-sm);
}

.mr-issues li:last-child {
  border-bottom: 0;
}

.mr-id {
  color: var(--c-text-3);
  font-size: var(--fs-xs);
}
</style>