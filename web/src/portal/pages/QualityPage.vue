<script setup lang="ts">
/**
 * 08 数据质量：七条口径 + 未解决的迁移条目。
 *
 * 三件必须说清的事：
 * 1. 七条口径的 key、判定与「为什么重要」全部来自 docs/stage4-migration-and-overview.md §7，
 *    页面不另写一份解释，避免文档与界面各说一套；
 * 2. `count = -1` 表示这条口径**查询失败**，不是 0。后端刻意不让单条失败把整个接口打成 500，
 *    前端就必须把 -1 显示成「未知」而不是「通过」—— 假装 0 会让人以为数据是干净的；
 * 3. 未解决条目数就是迁移收口的判据：plan.md 阶段 4 的出口条件是「差异清单为空或已逐条签认」，
 *    这里的数字等于 0 才允许进入阶段 5。
 */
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

/** -1 = 查询失败；一定要与「0 = 通过」分开显示。 */
function checkState(count: number, passed: boolean): { label: string; tone: string } {
  if (count < 0) return { label: "未知", tone: "neutral" };
  if (passed) return { label: "通过", tone: "ok" };
  return { label: `${count} 条`, tone: "warn" };
}

function checkClass(count: number, passed: boolean): string {
  if (count < 0) return "badge neutral";
  return passed ? "badge ok" : "badge warn";
}

const settledText = computed(() => {
  const report = REPORT.data.value;
  if (!report) return "";
  if (!report.batchNo) return "还没有任何迁移批次";
  if (report.settled) return `批次 ${report.batchNo} 已收口，可以进阶段 5`;
  return `批次 ${report.batchNo} 尚未收口：未解决 ${report.unresolvedIssues} 条，失败 ${report.failedRows} 条`;
});
</script>

<template>
  <div class="dq-wrap">
    <section class="card" v-loading="CHECKS.loading.value">
      <div class="module-head">
        <span class="module-tag">DATA QUALITY</span>
        <span class="t-sm">七条口径</span>
        <span class="spacer"></span>
        <button class="btn ghost sm" type="button" @click="CHECKS.reload">刷新</button>
      </div>

      <div class="module-body">
        <p v-if="CHECKS.error.value" class="note-err">接口不可用：{{ CHECKS.error.value }}</p>

        <template v-else-if="CHECKS.data.value">
          <ul class="dq-list">
            <li v-for="check in CHECKS.data.value.checks" :key="check.key">
              <span class="dq-key t-mono">{{ check.key }}</span>
              <span class="dq-label">{{ check.label }}</span>
              <span :class="checkClass(check.count, check.passed)">
                {{ checkState(check.count, check.passed).label }}
              </span>
            </li>
          </ul>

          <div class="dq-unresolved">
            <div class="plate">
              <span class="no">{{ CHECKS.data.value.unresolvedIssues }}</span>
              <span class="meta">UNRESOLVED<br />待签认</span>
            </div>
            <ul class="dq-kinds">
              <li v-for="cell in CHECKS.data.value.issues" :key="cell.kind">
                <span class="t-mono">{{ cell.kind }}</span>
                <b class="t-num">{{ cell.count }}</b>
                <small>{{ cell.kindLabel }}</small>
              </li>
            </ul>
          </div>

          <p class="t-micro">统计时刻 {{ formatStamp(CHECKS.data.value.sampledAt) }}</p>
          <p class="t-sm">
            口径与判定详见 <code>docs/stage4-migration-and-overview.md</code> §7。
            <code>-1</code> 表示这条口径查询失败，显示为「未知」，不是 0 条。
          </p>
        </template>
      </div>
    </section>

    <section class="card" v-loading="REPORT.loading.value">
      <div class="module-head">
        <span class="module-tag">MIGRATION</span>
        <span class="t-sm">最近批次</span>
        <span class="spacer"></span>
        <button class="btn ghost sm" type="button" @click="REPORT.reload">刷新</button>
      </div>

      <div class="module-body">
        <p v-if="REPORT.error.value" class="note-err">接口不可用：{{ REPORT.error.value }}</p>
        <template v-else-if="REPORT.data.value">
          <p class="t-sm" :class="REPORT.data.value.settled ? 'note-ok' : 'note-err'">{{ settledText }}</p>
          <div class="kv">
            <span>已映射旧记录</span><b class="t-num">{{ REPORT.data.value.mappedRows }}</b>
            <span>失败条数</span><b class="t-num">{{ REPORT.data.value.failedRows }}</b>
            <span>未解决条目</span><b class="t-num">{{ REPORT.data.value.unresolvedIssues }}</b>
            <span>统计时刻</span><b class="t-num">{{ formatStamp(REPORT.data.value.sampledAt) }}</b>
          </div>
          <p class="t-sm">
            表级前后行数与守恒结论见「迁移报告」页；本页只做收口判定。
          </p>
        </template>
      </div>
    </section>
  </div>
</template>

<style scoped>
.dq-wrap {
  display: grid;
  gap: var(--sp-3);
}

.dq-list {
  list-style: none;
  margin: 0 0 var(--sp-4);
  padding: 0;
}

.dq-list li {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  min-height: 38px;
  padding: var(--sp-2) 0;
  border-bottom: var(--bd-1) solid var(--c-divider);
  flex-wrap: wrap;
}

.dq-list li:last-child {
  border-bottom: 0;
}

.dq-key {
  flex: none;
  min-width: 200px;
  color: var(--c-text-2);
  font-size: var(--fs-xs);
}

.dq-label {
  flex: 1;
  min-width: 120px;
  font-size: var(--fs-sm);
}

.dq-unresolved {
  display: flex;
  align-items: flex-start;
  gap: var(--sp-4);
  flex-wrap: wrap;
  margin-bottom: var(--sp-3);
}

.dq-kinds {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 6px;
  flex: 1;
  min-width: 240px;
}

.dq-kinds li {
  display: flex;
  align-items: baseline;
  gap: var(--sp-2);
}

.dq-kinds small {
  color: var(--c-text-3);
  font-size: var(--fs-xs);
}

@media (max-width: 900px) {
  .dq-key {
    min-width: 0;
    width: 100%;
  }
}
</style>