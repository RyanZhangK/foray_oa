<script setup lang="ts">
/**
 * 管理中心 · 操作审计。
 *
 * 数据源是 foray 自己的审计表（`GET /foray/audit/page`），字段按后端
 * ForayAuditLogRespVO 对齐：beforeJson / afterJson 是快照，不是「状态名」。
 * 前端把它压成一行摘要（最多列三个字段的 旧→新），完整快照放 tooltip —— 表格里塞整段 JSON 不可读。
 *
 * 「恢复」是否可点以后端 `restorable` 为准；后端没给这个字段时退回本地白名单，
 * 两者都表示「不该让用户点一个注定失败的按钮」，真正的判定始终在服务端。
 */
import { onMounted, ref } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { forayGet, forayPost, formatStamp } from "../../api/foray";
import { failureOf, type ApiFailure, type PendingApi } from "./api";
import AdminPending from "./AdminPending.vue";

const AUDIT_APIS: PendingApi[] = [
  {
    method: "GET",
    path: "/admin-api/foray/audit/page",
    params: "pageNo / pageSize（必填），action、targetType、operatorId、beginTime、endTime（可选）",
    permission: "权限码需新增（建议 foray:audit:query），仅站长",
    semantics:
      "分页查询业务操作审计：操作者、时间、模块、动作、对象、变更前后快照、IP、是否可恢复。写入点在各个 foray 写接口里，任何改变业务状态的操作都必须留痕。",
  },
  {
    method: "POST",
    path: "/admin-api/foray/audit/restore",
    params: "query：id（审计记录 id）",
    permission: "站长 + 动作白名单，且该记录未被恢复过",
    semantics:
      "按审计记录回滚一次可逆操作，返回恢复后的审计记录 id 与被还原的字段。服务端必须先校验动作在白名单内、记录未被恢复、回滚不破坏引用，并为这次恢复再写一条审计。",
  },
  {
    method: "GET",
    path: "/admin-api/system/operate-log/page",
    params: "pageNo / pageSize / 操作人 / 模块",
    permission: "权限码 system:operate-log:query（未授予）",
    semantics:
      "备选口径：HTTP 层操作日志。只有给 foray 写接口打上 @OperateLog 之后它才有业务含义；现在它记录不到「事项被验收」「成员被转组」这类变更。",
  },
];

/** 后端 ForayAuditLogRespVO（字段名与类型保持一致，避免接口接通后再改一轮）。 */
interface AuditRow {
  id?: number | null;
  action?: string | null;
  targetType?: string | null;
  targetId?: number | null;
  beforeJson?: string | null;
  afterJson?: string | null;
  operatorId?: number | null;
  operatorName?: string | null;
  ip?: string | null;
  createTime?: number | null;
  restorable?: boolean | null;
}

interface RestoreResp {
  sourceLogId?: number | null;
  action?: string | null;
  targetId?: number | null;
  restoreLogId?: number | null;
  restoredFields?: string | null;
}

const TARGET_TYPES = [
  { value: "TASK", label: "事项" },
  { value: "PROCUREMENT", label: "采购" },
  { value: "SCHEDULE", label: "日程" },
  { value: "PROJECT", label: "项目" },
  { value: "MEMBER", label: "成员" },
  { value: "ROLE", label: "角色" },
  { value: "APPROVAL", label: "审批配置" },
  { value: "NOTICE", label: "通知" },
];

/** 可恢复动作白名单：只有「状态回退且不破坏引用」的动作。后端会再校验一遍。 */
const RESTORABLE: Record<string, string> = {
  "task.accept": "撤销验收：事项回到「进行中」",
  "procurement.approve": "撤销批复：采购单回到「待批复」",
  "member.status": "恢复成员状态到变更前",
};

const rows = ref<AuditRow[]>([]);
const total = ref(0);
const pageNo = ref(1);
const pageSize = ref(10);
const action = ref("");
const targetType = ref("");
const state = ref<"loading" | "ready" | "pending" | "denied" | "error">("loading");
const failure = ref<ApiFailure | null>(null);
const restoringId = ref<number | null>(null);
const restoreError = ref("");

function parseSnapshot(raw: string | null | undefined): Record<string, unknown> | null {
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw) as unknown;
    return parsed !== null && typeof parsed === "object" ? (parsed as Record<string, unknown>) : null;
  } catch {
    return null;
  }
}

function brief(value: unknown): string {
  if (value === null || value === undefined || value === "") return "空";
  const text = typeof value === "object" ? JSON.stringify(value) : String(value);
  return text.length > 18 ? `${text.slice(0, 18)}…` : text;
}

/** 把 before/after 两个快照压成 `字段: 旧→新; …`，最多三段。 */
function diffSummary(row: AuditRow): string {
  const before = parseSnapshot(row.beforeJson);
  const after = parseSnapshot(row.afterJson);
  if (!before && !after) return "无快照";
  const keys = Array.from(new Set([...Object.keys(before ?? {}), ...Object.keys(after ?? {})]));
  const changed = keys.filter((key) => JSON.stringify(before?.[key] ?? null) !== JSON.stringify(after?.[key] ?? null));
  if (changed.length === 0) return "无字段变化";
  const parts = changed.slice(0, 3).map((key) => `${key}: ${brief(before?.[key])}→${brief(after?.[key])}`);
  return changed.length > 3 ? `${parts.join("；")} 等 ${changed.length} 项` : parts.join("；");
}

function fullSnapshot(row: AuditRow): string {
  const before = row.beforeJson ?? "（无）";
  const after = row.afterJson ?? "（无）";
  return `变更前：${before}\n变更后：${after}`;
}

function restorable(row: AuditRow): boolean {
  if (row.restorable === false) return false;
  if (row.restorable === true) return true;
  return RESTORABLE[row.action ?? ""] !== undefined;
}

function reasonOf(row: AuditRow): string {
  if (row.restorable === false) return "后端标记为不可恢复：动作不在白名单内，或这条记录已经被恢复过";
  const hint = RESTORABLE[row.action ?? ""];
  return hint ? `可恢复：${hint}` : `「${row.action || "该动作"}」不在可恢复白名单内`;
}

async function load(): Promise<void> {
  state.value = "loading";
  failure.value = null;
  const params = new URLSearchParams({ pageNo: String(pageNo.value), pageSize: String(pageSize.value) });
  if (action.value.trim()) params.set("action", action.value.trim());
  if (targetType.value) params.set("targetType", targetType.value);
  try {
    const page = await forayGet<{ total?: number; list?: AuditRow[] }>(`/audit/page?${params.toString()}`);
    rows.value = page.list ?? [];
    total.value = page.total ?? rows.value.length;
    state.value = "ready";
  } catch (error) {
    const parsed = failureOf(error);
    failure.value = parsed;
    state.value =
      parsed.kind === "pending"
        ? "pending"
        : parsed.kind === "denied" || parsed.kind === "expired"
          ? "denied"
          : "error";
  }
}

function search(): void {
  pageNo.value = 1;
  void load();
}

function changePage(next: number): void {
  pageNo.value = next;
  void load();
}

async function restore(row: AuditRow): Promise<void> {
  if (typeof row.id !== "number" || restoringId.value !== null) return;
  try {
    await ElMessageBox.confirm(
      `${reasonOf(row)}。恢复会写一条新的审计记录，且不可再撤回。`,
      "确认恢复这次操作",
      { confirmButtonText: "恢复", cancelButtonText: "取消", type: "warning" },
    );
  } catch {
    return;
  }
  restoringId.value = row.id;
  restoreError.value = "";
  try {
    const done = await forayPost<RestoreResp>(`/audit/restore?id=${row.id}`);
    const fields = done?.restoredFields ? `，还原字段：${done.restoredFields}` : "";
    ElMessage.success(`已恢复${fields}`);
    await load();
  } catch (error) {
    restoreError.value = failureOf(error).message;
  } finally {
    restoringId.value = null;
  }
}

onMounted(() => {
  void load();
});
</script>

<template>
  <section class="card sec">
    <header class="row-between sec-head">
      <div class="row">
        <h2 class="module-title">操作审计</h2>
        <el-tag v-if="state === 'ready'" size="small" type="success" effect="plain" disable-transitions>已接通</el-tag>
        <el-tag v-else-if="state === 'loading'" size="small" type="info" effect="plain" disable-transitions>读取中</el-tag>
        <el-tag v-else size="small" type="warning" effect="plain" disable-transitions>待接入</el-tag>
      </div>
      <span class="t-sub">GET /foray/audit/page</span>
    </header>

    <div class="row filter-row">
      <el-input v-model="action" placeholder="动作，如 task.accept" clearable class="filter-input" />
      <el-select v-model="targetType" placeholder="全部模块" clearable class="filter-select">
        <el-option v-for="item in TARGET_TYPES" :key="item.value" :value="item.value" :label="item.label" />
      </el-select>
      <el-button type="primary" :disabled="state === 'loading'" @click="search">查询</el-button>
      <span class="t-micro">仅站长可读；恢复仅白名单动作可用</span>
    </div>

    <el-alert
      v-if="restoreError"
      type="error"
      :closable="false"
      show-icon
      title="恢复失败"
      :description="restoreError"
    />

    <el-table v-if="state === 'ready'" :data="rows" size="small" border>
      <el-table-column label="时间" min-width="120">
        <template #default="{ row }">{{ row.createTime == null ? "—" : formatStamp(row.createTime) }}</template>
      </el-table-column>
      <el-table-column label="操作者" min-width="110">
        <template #default="{ row }">{{ row.operatorName || (row.operatorId == null ? "—" : `#${row.operatorId}`) }}</template>
      </el-table-column>
      <el-table-column label="模块" min-width="90">
        <template #default="{ row }">{{ row.targetType ?? "—" }}</template>
      </el-table-column>
      <el-table-column label="动作" min-width="130">
        <template #default="{ row }">
          <span class="t-mono">{{ row.action ?? "—" }}</span>
        </template>
      </el-table-column>
      <el-table-column label="对象" min-width="100">
        <template #default="{ row }">{{ row.targetType ?? "—" }} #{{ row.targetId ?? "—" }}</template>
      </el-table-column>
      <el-table-column label="变更摘要" min-width="220">
        <template #default="{ row }">
          <el-tooltip :content="fullSnapshot(row)" placement="top" :show-after="200">
            <span class="t-sm diff-cell" tabindex="0">{{ diffSummary(row) }}</span>
          </el-tooltip>
        </template>
      </el-table-column>
      <el-table-column label="操作" min-width="100" fixed="right">
        <template #default="{ row }">
          <el-button
            v-if="restorable(row)"
            size="small"
            type="warning"
            plain
            :loading="restoringId === row.id"
            @click="restore(row)"
          >
            恢复
          </el-button>
          <el-tooltip v-else :content="reasonOf(row)" placement="top">
            <span class="pending-action" tabindex="0">
              <el-button size="small" disabled>不可恢复</el-button>
            </span>
          </el-tooltip>
        </template>
      </el-table-column>
    </el-table>

    <template v-else-if="state === 'pending'">
      <AdminPending
        title="审计接口未接通"
        description="GET /foray/audit/page 返回 code 404「请求地址不存在」，所以无法展示任何审计记录——这里不放空表格，避免被读成「没有操作记录」。"
        :apis="AUDIT_APIS"
        ready="这里出现审计表格（时间 / 操作者 / 模块 / 动作 / 对象 / 变更摘要 / 恢复），变更快照放 tooltip，可恢复的动作右侧出现「恢复」按钮。"
        tone="error"
      />
    </template>

    <el-alert
      v-else-if="state === 'denied'"
      type="warning"
      :closable="false"
      show-icon
      title="当前角色无权查看审计"
      :description="failure?.message ?? ''"
    />
    <el-alert
      v-else-if="state === 'error'"
      type="error"
      :closable="false"
      show-icon
      :title="`读取审计失败：${failure?.message ?? '未知错误'}`"
    />
    <p v-else class="t-sm">正在读取审计记录…</p>

    <div v-if="state === 'ready'" class="row-between tbl-foot">
      <span class="tbl-count">共 {{ total }} 条</span>
      <el-pagination
        layout="prev, pager, next"
        :total="total"
        :page-size="pageSize"
        :current-page="pageNo"
        @current-change="changePage"
      />
    </div>
  </section>
</template>

<style scoped>
.sec {
  display: grid;
  gap: var(--sp-4);
}

.sec-head {
  align-items: baseline;
}

.filter-row {
  gap: var(--sp-2);
  flex-wrap: wrap;
}

.filter-input {
  width: 220px;
}

.filter-select {
  width: 140px;
}

.diff-cell {
  display: inline-block;
  cursor: help;
  border-bottom: 1px dashed var(--c-border);
}

.pending-action {
  display: inline-flex;
  border-radius: var(--radius);
}

.pending-action:focus-visible {
  outline: var(--focus-ring) solid var(--c-primary-text);
  outline-offset: var(--focus-offset);
}
</style>