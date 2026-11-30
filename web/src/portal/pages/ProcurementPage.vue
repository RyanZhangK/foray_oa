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
  amountInput,
  FORAY_GROUPS,
  forayPost,
  formatAmount,
  formatStamp,
  inputToDateArray,
  PROCUREMENT_CATEGORIES,
  procurementApprovalText,
  useForayQuery,
  type PageResult,
  type ProcurementRow,
} from "../../shared/api/foray";
import { useProcessDetail } from "../../shared/api/useProcessDetail";
import DeleteButton from "../../shared/ui/DeleteButton.vue";
import FormDialog from "../../shared/ui/FormDialog.vue";

const { detail, detailError, closeDetail } = useProcessDetail<ProcurementRow>(
  "procurement",
  (id) => `/procurement/get?id=${encodeURIComponent(id)}`,
);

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

// --- 新建采购 -------------------------------------------------------------

const thisSeason = `${new Date().getFullYear()}赛季`;

/**
 * 组下拉只列「我有权申请的组」，值用部门编号。
 *
 * 组名到部门编号这层翻译必须由后端给（`/foray/me/depts`）：采购的 group_dept_ids
 * 存的是 system_dept.id，前端硬编码组名到 id 的映射在换库或加组后会静默错。
 */
const depts = useForayQuery<Record<string, number>>(() => "/me/depts");
const myGroups = computed(() =>
  FORAY_GROUPS.filter((group) => depts.data.value?.[group.name] !== undefined).map((group) => ({
    name: group.name,
    deptId: depts.data.value?.[group.name] as number,
  })),
);

const formOpen = ref(false);
const submitting = ref(false);
const formError = ref("");
const formNotice = ref("");

const draft = ref({
  name: "",
  groupDeptId: null as number | null,
  season: thisSeason,
  category1: "其他",
  category2: "",
  quantity: "",
  unitPrice: "",
  purpose: "",
  purchaseLink: "",
});

function openForm(): void {
  draft.value = {
    name: "",
    groupDeptId: null,
    season: thisSeason,
    category1: "其他",
    category2: "",
    quantity: "",
    unitPrice: "",
    purpose: "",
    purchaseLink: "",
  };
  formError.value = "";
  formNotice.value = "";
  formOpen.value = true;
  void depts.reload();
}

function onDeleted(): void {
  formNotice.value = "已删除，列表已刷新。";
  formError.value = "";
  void query.reload();
}

function onDeleteFailed(message: string): void {
  formNotice.value = "";
  formError.value = message;
}

async function submitForm(): Promise<void> {
  if (submitting.value) return;
  formError.value = "";
  if (myGroups.value.length === 0) {
    formError.value = "你在任何一个组里都没有采购权限，请找管理员确认你的组。";
    return;
  }
  submitting.value = true;
  try {
    const body: Record<string, unknown> = {
      name: draft.value.name.trim(),
      season: draft.value.season.trim(),
      category1: draft.value.category1,
      category2: draft.value.category2.trim() || null,
      purpose: draft.value.purpose.trim() || null,
      purchaseLink: draft.value.purchaseLink.trim() || null,
      // 单组申请：多组勾选后端支持，但跨组申请需要组长之间先对过预算，先只放单选。
      groupDeptIds: draft.value.groupDeptId === null ? [] : [draft.value.groupDeptId],
    };
    const quantity = amountInput(draft.value.quantity);
    if (quantity !== null) body.quantity = quantity;
    const unitPrice = amountInput(draft.value.unitPrice);
    if (unitPrice !== null) body.unitPrice = unitPrice;
    await forayPost("/procurement/create", body);
    formOpen.value = false;
    formNotice.value = `已新建采购「${draft.value.name.trim()}」，编号由服务端取号，批复走组长待办。`;
    await query.reload();
  } catch (problem) {
    formError.value = problem instanceof Error ? problem.message : String(problem);
  } finally {
    submitting.value = false;
  }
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
      <button class="btn" type="button" @click="openForm">新建采购</button>
      <label class="proc-filter t-micro">
        <input v-model="pendingOnly" type="checkbox" />
        只看待批复
      </label>
    </div>

    <div class="module-body">
      <p v-if="formNotice" class="note-ok">{{ formNotice }}</p>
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
              <DeleteButton :path="`/procurement/delete?id=${row.id}`" :label="row.name" @deleted="onDeleted" @failed="onDeleteFailed" />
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

  <section v-if="detail || detailError" class="card proc-detail">
    <div class="module-head">
      <span class="module-tag">采购详情</span>
      <button class="btn sec" type="button" @click="closeDetail">关闭</button>
    </div>
    <div class="module-body">
      <p v-if="detailError" class="note-err">{{ detailError }}</p>
      <template v-else-if="detail">
        <div class="kv">
          <span class="t-micro">编号</span>
          <span class="t-mono">{{ detail.code ?? "未取号" }}</span>
        </div>
        <div class="kv">
          <span class="t-micro">名称</span>
          <strong>{{ detail.name }}</strong>
        </div>
        <div class="kv">
          <span class="t-micro">批复</span>
          <span class="badge" :class="approvalClass(detail)">{{ procurementApprovalText(detail) }}</span>
        </div>
        <div class="kv">
          <span class="t-micro">分类</span>
          <span>{{ detail.category1 ?? "—" }} / {{ detail.category2 ?? "—" }}</span>
        </div>
        <div class="kv">
          <span class="t-micro">金额</span>
          <span class="t-num">
            {{ formatAmount(detail.unitPrice) }} × {{ detail.quantity ?? "—" }} =
            <b>{{ formatAmount(detail.totalPrice) }}</b> 元
          </span>
        </div>
        <div class="kv">
          <span class="t-micro">组别</span>
          <span>{{ detail.groupNames.join("、") || "未指定组" }}</span>
        </div>
        <div class="kv">
          <span class="t-micro">赛季 / 采购人</span>
          <span>{{ detail.season ?? "—" }} · {{ detail.purchaserName ?? "未指定采购人" }}</span>
        </div>
        <p v-if="detail.purpose" class="t-sm">用途：{{ detail.purpose }}</p>
      </template>
    </div>
  </section>

  <FormDialog
    :open="formOpen"
    title="新建采购"
    :busy="submitting"
    :error="formError"
    submit-text="提交申请"
    @submit="submitForm"
    @cancel="formOpen = false"
  >
    <div class="field">
      <label for="proc-name">物资名称</label>
      <input id="proc-name" v-model="draft.name" class="input" maxlength="120" placeholder="例：42 步进电机" />
    </div>
    <div class="field">
      <label for="proc-group">申请组别</label>
      <select id="proc-group" v-model="draft.groupDeptId" class="select">
        <option :value="null">请选择</option>
        <option v-for="group in myGroups" :key="group.deptId" :value="group.deptId">{{ group.name }}</option>
      </select>
      <span class="hint">
        {{ myGroups.length === 0
          ? "你不在任何组里，需要管理员先把你加入组才能申请采购。"
          : "只列你有权申请的组；跨组采购请先和对方组长对过预算。" }}
      </span>
    </div>
    <div class="field">
      <label for="proc-season">赛季</label>
      <input id="proc-season" v-model="draft.season" class="input" maxlength="32" />
      <span class="hint">赛季是编号的一部分（{{ draft.season || "赛季" }}-分类-流水号），填错会分到另一段号。</span>
    </div>
    <div class="field">
      <label for="proc-cat1">一级分类</label>
      <select id="proc-cat1" v-model="draft.category1" class="select">
        <option v-for="category in PROCUREMENT_CATEGORIES" :key="category.name" :value="category.name">
          {{ category.name }}（{{ category.abbr }}）
        </option>
      </select>
    </div>
    <div class="field">
      <label for="proc-cat2">二级分类（可选）</label>
      <input id="proc-cat2" v-model="draft.category2" class="input" maxlength="64" placeholder="例：步进电机" />
    </div>
    <div class="field">
      <label for="proc-qty">数量</label>
      <input id="proc-qty" v-model="draft.quantity" class="input" inputmode="decimal" placeholder="留空按 1 计" />
    </div>
    <div class="field">
      <label for="proc-price">单价（元）</label>
      <input id="proc-price" v-model="draft.unitPrice" class="input" inputmode="decimal" placeholder="留空则总价也为空" />
      <span class="hint">总价由服务端算并落快照；前端不显示自算金额，避免和历史对账口径打架。</span>
    </div>
    <div class="field">
      <label for="proc-purpose">用途</label>
      <input id="proc-purpose" v-model="draft.purpose" class="input" maxlength="200" />
    </div>
    <div class="field">
      <label for="proc-link">购买链接（可选）</label>
      <input id="proc-link" v-model="draft.purchaseLink" class="input" maxlength="500" placeholder="https://" />
    </div>
  </FormDialog>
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