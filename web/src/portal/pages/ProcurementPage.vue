<script setup lang="ts">
import { ElMessage, type FormInstance, type FormRules } from "element-plus";
import { computed, reactive, ref, watch } from "vue";

import {
  forayPost,
  formatAmount,
  formatStamp,
  procurementApprovalText,
  useForayQuery,
  type PageResult,
  type ProcurementRow
} from "../../shared/api/foray";
import { useProcessDetail } from "../../shared/api/useProcessDetail";
import DeleteButton from "../../shared/ui/DeleteButton.vue";
import EmptyState from "../../shared/ui/EmptyState.vue";
import PanelCard from "../../shared/ui/PanelCard.vue";
import ApproveTimeline from "../../shared/ui/biz/ApproveTimeline.vue";
import InvoiceDrawer from "../../shared/ui/biz/InvoiceDrawer.vue";
import { errText } from "../../shared/ui/biz/models";
import { useMobile } from "../../shared/ui/biz/useMobile";
import { toDeptOptions, useViewer } from "../../shared/ui/biz/useViewer";

/**
 * 采购页：申请 → 组长批复 → 发票。
 *
 * 三条边界写在这里，页面里不再重复：
 * 1. 批复状态文案只读 `procurementApprovalText`（后端 leader_approval 一个口径）；
 * 2. `canApprove` 决定按钮显不显示，真正的权限在 `POST /procurement/approve` 上校验；
 * 3. 金额一律走 `formatAmount`，页面不做任何加总。
 */

const viewer = useViewer();
const { mobile } = useMobile();

const deptsQuery = useForayQuery<Record<string, number>>(() => "/me/depts");
const deptOptions = computed(() => toDeptOptions(deptsQuery.data.value));

// --- 列表与筛选 -----------------------------------------------------------

type StatusFilter = "all" | "pending" | "approved" | "returned";

const STATUS_OPTIONS: { value: StatusFilter; label: string }[] = [
  { value: "all", label: "全部" },
  { value: "pending", label: "待批复" },
  { value: "approved", label: "已通过" },
  { value: "returned", label: "已退回" }
];

const statusFilter = ref<StatusFilter>("all");
const applicantInput = ref("");
const keywordInput = ref("");
const pageNo = ref(1);
const pageSize = 10;

function pagePath(): string {
  const params = new URLSearchParams();
  params.set("pageNo", String(pageNo.value));
  params.set("pageSize", String(pageSize));
  const keyword = keywordInput.value.trim();
  if (keyword) params.set("name", keyword);
  const applicant = applicantInput.value.trim();
  if (applicant) {
    // 接口按用户编号过滤；填姓名时没有编号可传，就退回当页兜底。
    if (/^\d+$/.test(applicant)) params.set("purchaserUserId", applicant);
    else params.set("purchaserName", applicant);
  }
  // 后端 `leaderApproval` 是 0/1/2 三态整数（退回由最近一条审批日志推导），不是布尔。
  if (statusFilter.value === "approved") params.set("leaderApproval", "1");
  if (statusFilter.value === "returned") params.set("leaderApproval", "2");
  if (statusFilter.value === "pending") params.set("approvePending", "true");
  return `/procurement/page?${params.toString()}`;
}

const query = useForayQuery<PageResult<ProcurementRow>>(pagePath);
const rows = computed(() => query.data.value?.list ?? []);
const total = computed(() => query.data.value?.total ?? 0);

/**
 * 批复状态文案：优先读后端的 `leaderApprovalStatus`（0 未批复 / 1 已通过 / 2 已退回），
 * 接口还没返回这个字段时退回 `procurementApprovalText` 的布尔口径。
 */
function approvalText(row: ProcurementRow): string {
  const status = (row as ProcurementRow & { leaderApprovalStatus?: number | null }).leaderApprovalStatus;
  if (status === 1) return "已批复";
  if (status === 2) return "已退回";
  if (status === 0) return "待批复";
  return procurementApprovalText(row);
}

function statusMatches(row: ProcurementRow): boolean {
  const text = approvalText(row);
  if (statusFilter.value === "approved") return text === "已批复";
  if (statusFilter.value === "returned") return text === "已退回";
  if (statusFilter.value === "pending") return text === "待批复";
  return true;
}

function applicantMatches(row: ProcurementRow): boolean {
  const applicant = applicantInput.value.trim();
  return !applicant || (row.purchaserName ?? "").includes(applicant);
}

/**
 * 后端分页接口目前只接受 name / season / category1 / purchased / invoiceDone，
 * 批复状态与申请人还没有过滤参数（03-api-contract 已记为缺口）。参数照样带上，
 * 同时观察返回：一旦发现「带了参数但结果没被过滤」，就退回当页兜底并明确标出来。
 */
const statusServerApplied = ref(true);
const applicantServerApplied = ref(true);

watch(
  () => query.data.value,
  (data) => {
    const list = data?.list ?? [];
    statusServerApplied.value = list.length === 0 || list.every(statusMatches);
    applicantServerApplied.value = list.length === 0 || list.every(applicantMatches);
  }
);

const clientFilterActive = computed(
  () =>
    (statusFilter.value !== "all" && !statusServerApplied.value) ||
    (applicantInput.value.trim() !== "" && !applicantServerApplied.value)
);

const visibleRows = computed(() =>
  rows.value.filter(
    (row) =>
      (statusServerApplied.value || statusMatches(row)) &&
      (applicantServerApplied.value || applicantMatches(row))
  )
);

const filtersActive = computed(
  () => statusFilter.value !== "all" || applicantInput.value.trim() !== "" || keywordInput.value.trim() !== ""
);

async function refresh(): Promise<void> {
  await query.reload();
}

function applyFilters(): void {
  pageNo.value = 1;
  void refresh();
}

function resetFilters(): void {
  statusFilter.value = "all";
  applicantInput.value = "";
  keywordInput.value = "";
  applyFilters();
}

function changePage(next: number): void {
  pageNo.value = next;
  void refresh();
}

const listNotice = ref("");

function onDeleteFailed(message: string): void {
  listNotice.value = message;
}

watch(() => query.error.value, (message) => {
  listNotice.value = "";
  if (message) listNotice.value = "";
});

const emptyTitle = computed(() =>
  statusFilter.value === "pending" ? "没有等你批复的采购单" : "当前筛选下没有采购单"
);
const emptyHint = computed(() => {
  if (filtersActive.value) return "试试清空筛选，或者换个批复状态再看。";
  return "还没有采购单。点右上角「新建申请」提交第一张，提交后这里会立刻出现。";
});

function approvalTag(row: ProcurementRow): "success" | "danger" | "warning" {
  const text = approvalText(row);
  if (text === "已批复") return "success";
  if (text === "已退回") return "danger";
  return "warning";
}

function groupText(row: ProcurementRow): string {
  return row.groupNames && row.groupNames.length > 0 ? row.groupNames.join("、") : "组别 —";
}

function amountText(row: ProcurementRow): string {
  return `${row.quantity ?? "—"} × ${formatAmount(row.unitPrice)} = ${formatAmount(row.totalPrice)}`;
}

// --- 新建申请 -------------------------------------------------------------

const createOpen = ref(false);
const createFormRef = ref<FormInstance>();
const submitting = ref(false);
const submitError = ref("");

const draft = reactive({
  name: "",
  season: "",
  category1: "",
  category2: "",
  groupDeptId: undefined as number | undefined,
  quantity: undefined as number | undefined,
  unitPrice: undefined as number | undefined,
  purpose: "",
  purchaseLink: ""
});

const draftRules: FormRules = {
  name: [{ required: true, message: "请填写物资名称", trigger: "blur" }],
  season: [{ required: true, message: "请填写赛季，例如 2027赛季", trigger: "blur" }],
  category1: [{ required: true, message: "请填写一级分类", trigger: "blur" }],
  groupDeptId: [{ required: true, message: "请选择申请组别", trigger: "change" }]
};

const defaultSeason = computed(() => {
  const year = new Date().getFullYear();
  return `${year + 1}赛季`;
});

function openCreate(): void {
  submitError.value = "";
  if (!draft.season) draft.season = defaultSeason.value;
  createOpen.value = true;
}

function resetDraft(): void {
  draft.name = "";
  draft.season = "";
  draft.category1 = "";
  draft.category2 = "";
  draft.groupDeptId = undefined;
  draft.quantity = undefined;
  draft.unitPrice = undefined;
  draft.purpose = "";
  draft.purchaseLink = "";
  createFormRef.value?.clearValidate();
}

async function submitCreate(): Promise<void> {
  if (submitting.value) return;
  submitError.value = "";
  const form = createFormRef.value;
  if (form) {
    const valid = await form.validate().catch(() => false);
    if (!valid) return;
  }
  submitting.value = true;
  try {
    await forayPost("/procurement/create", {
      name: draft.name.trim(),
      season: draft.season.trim(),
      category1: draft.category1.trim(),
      category2: draft.category2.trim() || null,
      groupDeptIds: draft.groupDeptId === undefined ? [] : [draft.groupDeptId],
      quantity: draft.quantity ?? null,
      unitPrice: draft.unitPrice ?? null,
      purpose: draft.purpose.trim() || null,
      purchaseLink: draft.purchaseLink.trim() || null
    });
    ElMessage.success("采购申请已提交，等待组长批复");
    resetDraft();
    createOpen.value = false;
    await refresh();
  } catch (caught) {
    submitError.value = errText(caught);
  } finally {
    submitting.value = false;
  }
}

// --- 批复 -----------------------------------------------------------------

const approveOpen = ref(false);
const approveRow = ref<ProcurementRow | null>(null);
const approveResultValue = ref(1);
const approveComment = ref("");
const approving = ref(false);
const approveError = ref("");
const timelineVersion = ref(0);

function openApprove(row: ProcurementRow): void {
  approveRow.value = row;
  approveResultValue.value = 1;
  approveComment.value = "";
  approveError.value = "";
  timelineVersion.value += 1;
  approveOpen.value = true;
}

async function submitApprove(): Promise<void> {
  const row = approveRow.value;
  if (!row || approving.value) return;
  approveError.value = "";
  if (approveResultValue.value === 2 && approveComment.value.trim() === "") {
    approveError.value = "退回时请在意见里写清原因，申请人据此修改后重新提交。";
    return;
  }
  approving.value = true;
  try {
    await forayPost(`/procurement/approve?id=${row.id}`, {
      result: approveResultValue.value,
      comment: approveComment.value.trim() || null
    });
    ElMessage.success(approveResultValue.value === 1 ? "已批复通过" : "已退回给申请人");
    approveOpen.value = false;
    timelineVersion.value += 1;
    await refresh();
  } catch (caught) {
    approveError.value = errText(caught);
  } finally {
    approving.value = false;
  }
}

// --- 详情（含待办直达）与发票 ---------------------------------------------

const detailId = ref<number | null>(null);
const detailOpen = ref(false);

const { detail, detailError, openDetail, closeDetail } = useProcessDetail<ProcurementRow>(
  "procurement",
  (id) => `/procurement/get?id=${id}`
);

watch(detail, (value) => {
  if (!value) return;
  detailId.value = value.id;
  detailOpen.value = true;
});

const invoiceOpen = ref(false);
const invoiceRow = ref<ProcurementRow | null>(null);

function openInvoice(row: ProcurementRow): void {
  invoiceRow.value = row;
  invoiceOpen.value = true;
}

function rowById(id: number | null): ProcurementRow | null {
  if (id === null) return null;
  return rows.value.find((row) => row.id === id) ?? null;
}

const detailFallback = computed(() => rowById(detailId.value));

function onDetailClosed(): void {
  closeDetail();
  detailId.value = null;
}

const roleHint = computed(() => {
  if (viewer.error.value) return "角色信息没取到，批复按钮可能显示不全；接口仍会做权限校验。";
  return "";
});
</script>

<template>
  <div class="page-stack">
    <PanelCard eyebrow="PROCUREMENT / 采购" tag="02" title="采购申请与批复">
      <template #extra>
        <el-button type="primary" size="small" @click="openCreate">新建申请</el-button>
      </template>

      <p class="t-sm muted lead">提交后由所属组组长批复，通过后再补发票。</p>

      <div class="filter-bar">
        <el-select v-model="statusFilter" size="small" class="filter-status" @change="applyFilters">
          <el-option v-for="item in STATUS_OPTIONS" :key="item.value" :label="item.label" :value="item.value" />
        </el-select>
        <el-input
          v-model="applicantInput"
          size="small"
          placeholder="申请人"
          clearable
          class="filter-input"
          @keyup.enter="applyFilters"
          @clear="applyFilters"
        />
        <el-input
          v-model="keywordInput"
          size="small"
          placeholder="编号 / 名称"
          clearable
          class="filter-input"
          @keyup.enter="applyFilters"
          @clear="applyFilters"
        />
        <el-button size="small" type="primary" plain @click="applyFilters">查询</el-button>
        <el-button size="small" @click="resetFilters">重置</el-button>
        <el-tooltip
          v-if="clientFilterActive"
          placement="top"
          :trigger="['hover', 'focus']"
          content="后端分页接口还没有批复状态 / 申请人的过滤参数，这里先按当前这一页兜底；翻页后结果以服务端返回为准。"
        >
          <el-tag size="small" type="warning" effect="plain">仅当前页筛选</el-tag>
        </el-tooltip>
      </div>

      <p v-if="roleHint" class="t-micro muted">{{ roleHint }}</p>
      <p v-if="listNotice" class="note-err">{{ listNotice }}</p>
      <el-alert v-if="query.error.value" class="list-error" type="error" :closable="false" :title="`采购列表没取到：${query.error.value}`" />

      <!-- 桌面：表格 -->
      <el-table
        v-if="!mobile"
        v-loading="query.loading.value"
        :data="visibleRows"
        size="small"
        class="proc-table"
        row-key="id"
      >
        <el-table-column label="编号" width="116">
          <template #default="{ row }">
            <span class="t-mono">{{ row.code || row.legacyId || "—" }}</span>
          </template>
        </el-table-column>
        <el-table-column label="名称" min-width="116">
          <template #default="{ row }">
            <span class="cell-name">{{ row.name }}</span>
            <span v-if="row.purpose" class="cell-sub t-micro muted">{{ row.purpose }}</span>
            <span class="cell-tags">
              <el-tag v-if="row.purchased" size="small" type="success" effect="plain">已采购</el-tag>
              <el-tag v-if="row.invoiceDone" size="small" type="info" effect="plain">已开票</el-tag>
            </span>
          </template>
        </el-table-column>
        <el-table-column label="分类" min-width="96">
          <template #default="{ row }">
            {{ row.category1 || "—" }}<span v-if="row.category2" class="t-micro muted"> / {{ row.category2 }}</span>
          </template>
        </el-table-column>
        <el-table-column label="数量 × 单价 = 总价" min-width="140">
          <template #default="{ row }">
            <span class="t-num">{{ amountText(row) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="申请人" min-width="84">
          <template #default="{ row }">{{ row.purchaserName || "—" }}</template>
        </el-table-column>
        <el-table-column label="所属组" min-width="84">
          <template #default="{ row }">{{ groupText(row) }}</template>
        </el-table-column>
        <el-table-column label="批复状态" width="96">
          <template #default="{ row }">
            <el-tag size="small" :type="approvalTag(row)" effect="plain">{{ approvalText(row) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="时间" width="96">
          <template #default="{ row }">
            <span class="t-micro">{{ formatStamp(row.createTime) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="240">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button v-if="row.canApprove" link type="primary" size="small" @click="openApprove(row)">
                批复
              </el-button>
              <el-button link type="primary" size="small" @click="openDetail(String(row.id))">详情</el-button>
              <el-button link type="primary" size="small" @click="openInvoice(row)">发票</el-button>
              <DeleteButton
                :path="`/procurement/delete?id=${row.id}`"
                :label="row.name"
                @deleted="refresh"
                @failed="onDeleteFailed"
              />
            </div>
          </template>
        </el-table-column>
        <template #empty>
          <EmptyState :title="emptyTitle" :hint="emptyHint">
            <el-button v-if="filtersActive" size="small" @click="resetFilters">清空筛选</el-button>
          </EmptyState>
        </template>
      </el-table>

      <!-- 手机：两行式卡片 -->
      <ul v-else-if="visibleRows.length > 0" class="proc-cards">
        <li v-for="row in visibleRows" :key="row.id" class="proc-card">
          <div class="row-between">
            <span class="cell-name">{{ row.name }}</span>
            <el-tag size="small" :type="approvalTag(row)" effect="plain">{{ approvalText(row) }}</el-tag>
          </div>
          <p class="t-micro muted">{{ row.code || row.legacyId || "编号 —" }} · {{ row.category1 || "未分类" }} · {{ groupText(row) }}</p>
          <p class="t-micro t-num">{{ amountText(row) }}</p>
          <p class="t-micro muted">{{ row.purchaserName || "申请人 —" }} · {{ formatStamp(row.createTime) }}</p>
          <div class="row-actions">
            <el-button v-if="row.canApprove" size="small" type="primary" plain @click="openApprove(row)">批复</el-button>
            <el-button size="small" @click="openDetail(String(row.id))">详情</el-button>
            <el-button size="small" @click="openInvoice(row)">发票</el-button>
            <DeleteButton
              :path="`/procurement/delete?id=${row.id}`"
              :label="row.name"
              @deleted="refresh"
              @failed="onDeleteFailed"
            />
          </div>
        </li>
      </ul>

      <EmptyState v-if="mobile && visibleRows.length === 0 && !query.loading.value" :title="emptyTitle" :hint="emptyHint">
        <el-button v-if="filtersActive" size="small" @click="resetFilters">清空筛选</el-button>
      </EmptyState>

      <div class="tbl-foot">
        <span>共 {{ total }} 单 · 本页 {{ visibleRows.length }} 单</span>
        <span class="t-micro">金额为服务端算好的总价</span>
      </div>

      <el-pagination
        v-if="total > pageSize"
        class="pager"
        layout="prev, pager, next"
        :current-page="pageNo"
        :page-size="pageSize"
        :total="total"
        small
        @current-change="changePage"
      />
    </PanelCard>

    <!-- 新建申请 -->
    <el-dialog
      v-model="createOpen"
      :fullscreen="mobile"
      width="min(640px, 92vw)"
      title="新建采购申请"
      :close-on-click-modal="false"
      class="proc-dialog"
    >
      <el-form ref="createFormRef" :model="draft" :rules="draftRules" label-width="96px" size="small">
        <el-form-item label="物资名称" prop="name">
          <el-input v-model="draft.name" maxlength="64" show-word-limit placeholder="例如 M3508 电机" />
        </el-form-item>
        <el-form-item label="赛季" prop="season">
          <el-input v-model="draft.season" placeholder="例如 2027赛季" />
        </el-form-item>
        <el-form-item label="一级分类" prop="category1">
          <el-input v-model="draft.category1" placeholder="例如 电机" />
        </el-form-item>
        <el-form-item label="二级分类">
          <el-input v-model="draft.category2" placeholder="可留空，例如 无刷电机" />
        </el-form-item>
        <el-form-item label="申请组别" prop="groupDeptId">
          <el-select v-model="draft.groupDeptId" placeholder="选择申请组别" class="full">
            <el-option v-for="item in deptOptions" :key="item.id" :label="item.name" :value="item.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="数量">
          <el-input-number v-model="draft.quantity" :min="1" :controls="false" placeholder="可留空" class="full" />
        </el-form-item>
        <el-form-item label="单价">
          <el-input-number v-model="draft.unitPrice" :min="0" :precision="2" :controls="false" placeholder="可留空" class="full" />
        </el-form-item>
        <el-form-item label="用途说明">
          <el-input v-model="draft.purpose" type="textarea" :rows="2" placeholder="买来做什么，便于组长批" />
        </el-form-item>
        <el-form-item label="购物链接">
          <el-input v-model="draft.purchaseLink" placeholder="可留空" />
        </el-form-item>
      </el-form>

      <p v-if="submitError" class="note-err">提交失败：{{ submitError }}（已填内容保留，可直接重试）</p>

      <template #footer>
        <el-button size="small" :disabled="submitting" @click="createOpen = false">取消</el-button>
        <el-button size="small" type="primary" :loading="submitting" :disabled="submitting" @click="submitCreate">
          {{ submitting ? "提交中…" : "提交申请" }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 批复 -->
    <el-dialog
      v-model="approveOpen"
      :fullscreen="mobile"
      width="min(640px, 92vw)"
      :title="`批复「${approveRow?.name ?? ''}」`"
      :close-on-click-modal="false"
    >
      <el-radio-group v-model="approveResultValue" size="small">
        <el-radio-button :value="1">通过</el-radio-button>
        <el-radio-button :value="2">退回</el-radio-button>
      </el-radio-group>
      <el-input
        v-model="approveComment"
        class="approve-comment"
        type="textarea"
        :rows="3"
        placeholder="审批意见（退回时写清原因）"
      />
      <p v-if="approveError" class="note-err">{{ approveError }}</p>

      <div class="approve-history">
        <p class="approve-history-title">审批记录</p>
        <ApproveTimeline :procurement-id="approveRow?.id ?? null" :version="timelineVersion" />
      </div>

      <template #footer>
        <el-button size="small" :disabled="approving" @click="approveOpen = false">取消</el-button>
        <el-button size="small" type="primary" :loading="approving" :disabled="approving" @click="submitApprove">
          {{ approving ? "提交中…" : "提交批复" }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 详情：包含待办直达、审批时间线与发票入口 -->
    <el-drawer
      v-model="detailOpen"
      :size="'min(520px, 94vw)'"
      title="采购单详情"
      :append-to-body="true"
      @closed="onDetailClosed"
    >
      <div v-if="detail" class="detail-body">
        <div class="row-between">
          <span class="t-name">{{ detail.name }}</span>
          <el-tag size="small" :type="approvalTag(detail)" effect="plain">
            {{ detail ? approvalText(detail) || procurementApprovalText(detail) : "—" }}
          </el-tag>
        </div>
        <dl class="detail-grid">
          <dt>编号</dt>
          <dd>{{ detail.code || detail.legacyId || "—" }}</dd>
          <dt>赛季 / 分类</dt>
          <dd>{{ detail.season || "—" }} · {{ detail.category1 || "—" }}{{ detail.category2 ? ` / ${detail.category2}` : "" }}</dd>
          <dt>数量 × 单价 = 总价</dt>
          <dd class="t-num">{{ amountText(detail) }}</dd>
          <dt>申请人 / 所属组</dt>
          <dd>{{ detail.purchaserName || "—" }} · {{ groupText(detail) }}</dd>
          <dt>用途</dt>
          <dd>{{ detail.purpose || "—" }}</dd>
          <dt>购物链接</dt>
          <dd>
            <a v-if="detail.purchaseLink" :href="detail.purchaseLink" target="_blank" rel="noopener">
              {{ detail.purchaseLink }}
            </a>
            <span v-else>—</span>
          </dd>
          <dt>采购 / 发票</dt>
          <dd>
            <el-tag size="small" :type="detail.purchased ? 'success' : 'info'" effect="plain">
              {{ detail.purchased ? "已采购" : "未采购" }}
            </el-tag>
            <el-tag size="small" :type="detail.invoiceDone ? 'success' : 'info'" effect="plain">
              {{ detail.invoiceDone ? "已开票" : "未开票" }}
            </el-tag>
          </dd>
        </dl>

        <div class="detail-actions">
          <el-button v-if="detail.canApprove" size="small" type="primary" plain @click="openApprove(detail)">批复</el-button>
          <el-button size="small" @click="openInvoice(detail)">发票</el-button>
        </div>

        <div class="approve-history">
          <p class="approve-history-title">审批记录</p>
          <ApproveTimeline :procurement-id="detail.id" :version="timelineVersion" />
        </div>
      </div>
      <div v-else class="detail-body">
        <p v-if="detailError" class="note-err">详情没取到：{{ detailError }}</p>
        <p v-else-if="detailFallback" class="t-sm muted">正在读取「{{ detailFallback.name }}」的详情…</p>
        <p v-else class="t-sm muted">没有选中采购单。</p>
      </div>
    </el-drawer>

    <InvoiceDrawer
      v-model="invoiceOpen"
      :procurement-id="invoiceRow?.id ?? null"
      :procurement-name="invoiceRow?.name"
    />
  </div>
</template>

<style scoped>
.lead {
  margin: 0 0 var(--sp-3);
  line-height: 1.7;
}

.filter-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-2);
  margin-bottom: var(--sp-3);
}

.filter-status {
  width: 110px;
}

.filter-input {
  width: 160px;
}

.list-error {
  margin-bottom: var(--sp-3);
}

.cell-name {
  display: block;
  color: var(--c-ink);
}

.cell-sub {
  display: block;
  margin-top: 2px;
}

.cell-tags {
  display: inline-flex;
  gap: var(--sp-1);
  margin-top: var(--sp-1);
}

.row-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-1);
}

.proc-cards {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  margin: 0;
  padding: 0;
  list-style: none;
}

.proc-card {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  padding: var(--sp-3);
  border: 1px solid var(--c-hairline);
  border-radius: var(--radius-sm);
  background: var(--c-surface);
}

.proc-card p {
  margin: 0;
}

.pager {
  margin-top: var(--sp-3);
}

.full {
  width: 100%;
}

.approve-comment {
  margin-top: var(--sp-3);
}

.approve-history {
  margin-top: var(--sp-4);
  padding-top: var(--sp-3);
  border-top: 1px solid var(--c-divider);
}

.approve-history-title {
  margin: 0 0 var(--sp-2);
  font-size: var(--fs-13);
  font-weight: 600;
  color: var(--c-text-2);
}

.detail-body {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}

.detail-grid {
  display: grid;
  grid-template-columns: 110px 1fr;
  gap: var(--sp-1) var(--sp-3);
  margin: 0;
  font-size: var(--fs-13);
}

.detail-grid dt {
  color: var(--c-text-3);
}

.detail-grid dd {
  margin: 0;
  color: var(--c-text-2);
  word-break: break-word;
}

.detail-grid dd a {
  color: var(--c-primary-text);
}

.detail-actions {
  display: flex;
  gap: var(--sp-2);
}

:deep(.el-drawer__body) {
  padding: var(--sp-4) var(--sp-4) var(--sp-6);
}

:deep(.el-drawer__header) {
  margin-bottom: 0;
  padding: var(--sp-4);
}

@media (max-width: 899px) {
  .filter-input,
  .filter-status {
    width: 100%;
  }
}
</style>