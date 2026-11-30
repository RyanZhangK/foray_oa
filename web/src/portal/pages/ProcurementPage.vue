<script setup lang="ts">
/**
 * 采购列表页。
 *
 * 两个约束决定了这一页只读：
 * 1. 批复结论走 Flowable（组长在待办里批），前端再放一个「同意」按钮等于绕过流程；
 * 2. 编号与总价都是服务端生成的 —— 编号靠数据库序列分段避免并发重号，
 *    总价必须落库快照以便历史对账。前端能改的只有名称、数量、单价这类入参。
 * 所以这里只做「看」：编号、分类、数量、总价、批复状态。
 *
 * 总价显示特别注意：后端 total_price 是快照，某几行历史数据为 null
 * （阶段 2 修 updateStrategy=ALWAYS 之前的残留）。null 要显示成「—」而不是 0.00，
 * 否则会让人以为这几单不要钱。
 */
import { computed, ref } from "vue";
import {
  formatAmount,
  formatStamp,
  procurementApprovalText,
  useForayQuery,
  type PageResult,
  type ProcurementRow,
} from "../../shared/api/foray";

const pageNo = ref(1);
const pageSize = ref(20);
const pendingOnly = ref(false);

const query = useForayQuery<PageResult<ProcurementRow>>(
  () => `/procurement/page?pageNo=${pageNo.value}&pageSize=${pageSize.value}`,
);

const rows = computed(() => query.data.value?.list ?? []);
const total = computed(() => query.data.value?.total ?? 0);
const visible = computed(() =>
  pendingOnly.value ? rows.value.filter((row) => procurementApprovalText(row) === "待批复") : rows.value,
);
const lastPage = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)));

/** 本页已批复金额小计。null 不参与求和，避免把「没数据」算成 0。 */
const approvedTotal = computed(() => {
  let sum = 0;
  for (const row of rows.value) {
    if (row.leaderApproval !== true) continue;
    const amount = typeof row.totalPrice === "number" ? row.totalPrice : Number(row.totalPrice);
    if (!Number.isNaN(amount)) sum += amount;
  }
  return sum;
});

function turn(delta: number): void {
  const next = pageNo.value + delta;
  if (next < 1 || next > lastPage.value) return;
  pageNo.value = next;
  void query.reload();
}

function approvalClass(row: ProcurementRow): string {
  const text = procurementApprovalText(row);
  if (text === "已批复") return "ok";
  if (text === "已退回") return "danger";
  return "warn";
}
</script>

<template>
  <section class="card">
    <div class="module-head">
      <span class="module-tag">物资采购</span>
      <span class="t-sm">{{ total }} 单 · 第 {{ pageNo }} / {{ lastPage }} 页</span>
      <span class="t-num proc-sum">本页已批复 {{ formatAmount(String(approvedTotal)) }} 元</span>
      <label class="proc-filter t-micro">
        <input v-model="pendingOnly" type="checkbox" />
        只看待批复
      </label>
    </div>

    <div class="module-body">
      <p v-if="query.loading.value" class="t-sm">加载中…</p>
      <p v-else-if="query.error.value" class="note-err">{{ query.error.value }}</p>

      <template v-else>
        <p v-if="rows.length === 0" class="t-sm">这一组还没有采购单。</p>

        <div v-else class="proc-list">
          <article v-for="row in visible" :key="row.id" class="task-row">
            <div class="row-main">
              <span class="t-mono proc-code">{{ row.code ?? "未取号" }}</span>
              <strong class="task-name">{{ row.name }}</strong>
              <span class="badge" :class="approvalClass(row)">{{ procurementApprovalText(row) }}</span>
              <span v-if="row.purchased" class="badge ok">已采购</span>
              <span v-if="row.invoiceDone" class="badge neutral">已开票</span>
            </div>
            <div class="row-side">
              <span class="t-micro">{{ row.category1 ?? "—" }} / {{ row.category2 ?? "—" }}</span>
              <span class="t-micro">{{ row.groupNames.join("、") || "未指定组" }}</span>
              <span class="t-num">
                {{ formatAmount(row.unitPrice) }} × {{ row.quantity ?? "—" }} =
                <b>{{ formatAmount(row.totalPrice) }}</b> 元
              </span>
            </div>
            <p class="t-micro proc-meta">
              {{ row.season ?? "—" }} · {{ row.purchaserName ?? "未指定采购人" }} · 创建
              {{ formatStamp(row.createTime) }}
              <template v-if="row.purpose"> · {{ row.purpose }}</template>
            </p>
          </article>

          <p v-if="visible.length === 0" class="t-sm">本页没有待批复的采购单。</p>
        </div>

        <div class="pager">
          <button class="btn sec" type="button" :disabled="pageNo <= 1" @click="turn(-1)">上一页</button>
          <button class="btn sec" type="button" :disabled="pageNo >= lastPage" @click="turn(1)">下一页</button>
          <span class="t-micro pager-note">
            编号与总价由服务端生成并落库快照；批复走流程，组长在「待办」里通过或退回。
          </span>
        </div>
      </template>
    </div>
  </section>
</template>

<style scoped>
.proc-filter {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--c-text-2);
}
.proc-sum { margin-left: auto; color: var(--c-text-2); }
.proc-list { display: grid; gap: var(--sp-2); }
.proc-code { color: var(--c-text-3); }
.task-name { font-size: 15px; }
.proc-meta { margin: 4px 0 0; color: var(--c-text-3); }
.pager {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  margin-top: var(--sp-3);
  flex-wrap: wrap;
}
.pager-note { color: var(--c-text-3); line-height: 1.6; }
</style>