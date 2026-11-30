<script setup lang="ts">
import { computed, ref } from "vue";
import {
  amountInput,
  FORAY_GROUPS,
  forayPost,
  formatAmount,
  formatStamp,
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

const approvedTotal = computed(() => {
  let sum = 0;
  for (const row of rows.value) {
    if (row.leaderApproval !== true) continue;
    const amount = typeof row.totalPrice === "number" ? row.totalPrice : Number(row.totalPrice);
    if (!Number.isNaN(amount)) sum += amount;
  }
  return sum;
});

function changePage(page: number): void {
  pageNo.value = page;
  void query.reload();
}

function approvalTagType(row: ProcurementRow): "success" | "danger" | "warning" {
  const text = procurementApprovalText(row);
  if (text === "已批复") return "success";
  if (text === "已退回") return "danger";
  return "warning";
}

// --- 新建采购 -------------------------------------------------------------

const thisSeason = `${new Date().getFullYear()}赛季`;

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
      groupDeptIds: draft.value.groupDeptId === null ? [] : [draft.value.groupDeptId],
    };
    const quantity = amountInput(draft.value.quantity);
    if (quantity !== null) body.quantity = quantity;
    const unitPrice = amountInput(draft.value.unitPrice);
    if (unitPrice !== null) body.unitPrice = unitPrice;
    await forayPost("/procurement/create", body);
    formOpen.value = false;
    formNotice.value = `已新建采购「${draft.value.name.trim()}」。`;
    await query.reload();
  } catch (problem) {
    formError.value = problem instanceof Error ? problem.message : String(problem);
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <section class="card">
    <div class="row" style="justify-content: space-between">
      <div class="row">
        <h2 class="module-title">物资采购</h2>
        <el-tag type="info" effect="plain">{{ total }} 单</el-tag>
        <span class="t-num proc-sum">本页已批复 {{ formatAmount(String(approvedTotal)) }} 元</span>
      </div>
      <div class="row">
        <el-checkbox v-model="pendingOnly">只看待批复</el-checkbox>
        <el-button type="primary" @click="openForm">新建采购</el-button>
      </div>
    </div>

    <p v-if="formNotice" class="note-ok">{{ formNotice }}</p>
    <p v-else-if="query.error.value" class="note-err">{{ query.error.value }}</p>

    <el-table :data="visible" v-loading="query.loading.value" row-key="id">
      <el-table-column label="编号" width="130">
        <template #default="{ row }"><span class="t-mono">{{ row.code ?? "未取号" }}</span></template>
      </el-table-column>

      <el-table-column label="物资" min-width="220">
        <template #default="{ row }">
          <div class="stack" style="gap: 6px">
            <span class="t-name">{{ row.name }}</span>
            <span class="row" style="gap: 6px">
              <el-tag :type="approvalTagType(row)" size="small" disable-transitions>{{ procurementApprovalText(row) }}</el-tag>
              <el-tag v-if="row.purchased" type="success" size="small" effect="plain" disable-transitions>已采购</el-tag>
              <el-tag v-if="row.invoiceDone" type="info" size="small" effect="plain" disable-transitions>已开票</el-tag>
            </span>
            <span v-if="row.purpose" class="t-sub">{{ row.purpose }}</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="分类" width="160">
        <template #default="{ row }">{{ row.category1 ?? "—" }} / {{ row.category2 ?? "—" }}</template>
      </el-table-column>

      <el-table-column label="申请组" width="140">
        <template #default="{ row }">{{ row.groupNames.join("、") || "未指定组" }}</template>
      </el-table-column>

      <el-table-column label="金额（元）" width="150" align="right">
        <template #default="{ row }">
          <span class="t-num">{{ formatAmount(row.unitPrice) }} × {{ row.quantity ?? "—" }} = <b>{{ formatAmount(row.totalPrice) }}</b></span>
        </template>
      </el-table-column>

      <el-table-column label="创建" width="140">
        <template #default="{ row }">
          <span class="t-num">{{ row.purchaserName ?? "未指定采购人" }}</span>
          <span class="t-micro">{{ formatStamp(row.createTime) }}</span>
        </template>
      </el-table-column>

      <el-table-column label="操作" width="88" align="right">
        <template #default="{ row }">
          <DeleteButton :path="`/procurement/delete?id=${row.id}`" :label="row.name" @deleted="onDeleted" @failed="onDeleteFailed" />
        </template>
      </el-table-column>

      <template #empty>
        <el-empty description="暂无采购单" :image-size="80" />
      </template>
    </el-table>

    <div class="tbl-foot">
      <el-pagination
        :current-page="pageNo"
        :page-size="pageSize"
        :total="total"
        layout="prev, pager, next, total"
        background
        @current-change="changePage"
      />
      <span class="tbl-count">共 {{ lastPage }} 页</span>
    </div>
  </section>

  <el-dialog
    v-if="detail || detailError"
    :model-value="true"
    title="采购详情"
    width="560px"
    align-center
    @update:model-value="() => closeDetail()"
  >
    <el-alert v-if="detailError" :title="detailError" type="error" :closable="false" show-icon />
    <el-descriptions v-else-if="detail" :column="1" border>
      <el-descriptions-item label="编号">{{ detail.code ?? "未取号" }}</el-descriptions-item>
      <el-descriptions-item label="名称">{{ detail.name }}</el-descriptions-item>
      <el-descriptions-item label="批复">
        <el-tag :type="approvalTagType(detail)" size="small" disable-transitions>{{ procurementApprovalText(detail) }}</el-tag>
      </el-descriptions-item>
      <el-descriptions-item label="分类">{{ detail.category1 ?? "—" }} / {{ detail.category2 ?? "—" }}</el-descriptions-item>
      <el-descriptions-item label="金额">
        <span class="t-num">{{ formatAmount(detail.unitPrice) }} × {{ detail.quantity ?? "—" }} = <b>{{ formatAmount(detail.totalPrice) }}</b> 元</span>
      </el-descriptions-item>
      <el-descriptions-item label="组别">{{ detail.groupNames.join("、") || "未指定组" }}</el-descriptions-item>
      <el-descriptions-item label="赛季 / 采购人">{{ detail.season ?? "—" }} · {{ detail.purchaserName ?? "未指定采购人" }}</el-descriptions-item>
      <el-descriptions-item v-if="detail.purpose" label="用途">{{ detail.purpose }}</el-descriptions-item>
    </el-descriptions>
    <template #footer>
      <el-button @click="closeDetail">关闭</el-button>
    </template>
  </el-dialog>

  <FormDialog
    :open="formOpen"
    title="新建采购"
    :busy="submitting"
    :error="formError"
    submit-text="提交申请"
    @submit="submitForm"
    @cancel="formOpen = false"
  >
    <el-form label-position="top" @submit.prevent="submitForm">
      <el-form-item label="物资名称" required>
        <el-input v-model="draft.name" maxlength="120" placeholder="例：42 步进电机" />
      </el-form-item>
      <el-form-item label="申请组别" required>
        <el-select v-model="draft.groupDeptId" placeholder="请选择" style="width: 100%">
          <el-option :value="null" label="请选择" />
          <el-option v-for="group in myGroups" :key="group.deptId" :value="group.deptId" :label="group.name" />
        </el-select>
        <span v-if="myGroups.length === 0" class="hint">你不在任何组里，需要管理员先把你加入组才能申请采购。</span>
      </el-form-item>
      <el-form-item label="赛季">
        <el-input v-model="draft.season" maxlength="32" />
      </el-form-item>
      <el-form-item label="一级分类">
        <el-select v-model="draft.category1" style="width: 100%">
          <el-option v-for="category in PROCUREMENT_CATEGORIES" :key="category.name" :value="category.name" :label="`${category.name}（${category.abbr}）`" />
        </el-select>
      </el-form-item>
      <el-form-item label="二级分类">
        <el-input v-model="draft.category2" maxlength="64" placeholder="例：步进电机" />
      </el-form-item>
      <el-form-item label="数量">
        <el-input v-model="draft.quantity" inputmode="decimal" placeholder="留空按 1 计" />
      </el-form-item>
      <el-form-item label="单价（元）">
        <el-input v-model="draft.unitPrice" inputmode="decimal" placeholder="留空则总价也为空" />
      </el-form-item>
      <el-form-item label="用途">
        <el-input v-model="draft.purpose" maxlength="200" />
      </el-form-item>
      <el-form-item label="购买链接">
        <el-input v-model="draft.purchaseLink" maxlength="500" placeholder="https://" />
      </el-form-item>
    </el-form>
  </FormDialog>
</template>

<style scoped>
.module-title {
  font-size: var(--fs-18);
  font-weight: 700;
  color: var(--c-ink);
}
.proc-sum {
  color: var(--c-text-3);
}
.hint {
  display: block;
  margin-top: 4px;
  color: var(--c-text-4);
  font-size: var(--fs-12);
}
</style>