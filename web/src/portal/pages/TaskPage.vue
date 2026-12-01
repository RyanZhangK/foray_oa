<script setup lang="ts">
/**
 * 事项列表页：只读列表 + 分页 + 新建。
 * 写操作（验收、状态推进）走 Flowable 流程，入口在 BPM 待办；临期/逾期直接读后端字段。
 */
import { computed, ref, watch } from "vue";
import {
  FORAY_GROUPS,
  forayPost,
  inputToDateArray,
  TASK_PRIORITIES,
  taskStatusText,
  dueText,
  useForayQuery,
  type PageResult,
  type ProjectRow,
  type TaskRow,
} from "../../shared/api/foray";
import { useProcessDetail } from "../../shared/api/useProcessDetail";
import DeleteButton from "../../shared/ui/DeleteButton.vue";
import FormDialog from "../../shared/ui/FormDialog.vue";

const { detail, detailError, closeDetail } = useProcessDetail<TaskRow>("task", (id) => `/task/get?id=${encodeURIComponent(id)}`);

const pageNo = ref(1);
const pageSize = ref(20);
const onlyLate = ref(false);

const query = useForayQuery<PageResult<TaskRow>>(
  () =>
    `/task/page?pageNo=${pageNo.value}&pageSize=${pageSize.value}` +
    (onlyLate.value ? "&overdueOnly=true" : ""),
);

const rows = computed(() => query.data.value?.list ?? []);
const total = computed(() => query.data.value?.total ?? 0);
const lastPage = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)));

// 「只看临期与逾期」是服务端筛选：切开关重置到第一页重新加载，分页与总数都基于过滤后结果。
watch(onlyLate, () => {
  pageNo.value = 1;
  void query.reload();
});

function changePage(page: number): void {
  pageNo.value = page;
  void query.reload();
}

// --- 新建事项 -------------------------------------------------------------

const projects = useForayQuery<PageResult<ProjectRow>>(
  () => "/project/page?pageNo=1&pageSize=50",
  { immediate: false },
);

const formOpen = ref(false);
const submitting = ref(false);
const formError = ref("");
const formNotice = ref("");

const draft = ref({
  name: "",
  priority: "P2",
  projectId: null as number | null,
  collabDeptIds: [] as number[],
  dueDate: "",
  description: "",
});

const depts = useForayQuery<Record<string, number>>(() => "/me/depts");

/** 可选的协作组：我可见的那几个；主责组跟着项目走。 */
const collabOptions = computed(() =>
  FORAY_GROUPS.filter((group) => depts.data.value?.[group.name] !== undefined).map((group) => ({
    name: group.name,
    deptId: depts.data.value?.[group.name] as number,
  })),
);

const projectOptions = computed(() => projects.data.value?.list ?? []);

function openForm(): void {
  draft.value = {
    name: "",
    priority: "P2",
    projectId: null,
    collabDeptIds: [],
    dueDate: "",
    description: "",
  };
  formError.value = "";
  formNotice.value = "";
  formOpen.value = true;
  void projects.reload();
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
  submitting.value = true;
  try {
    const picked = projectOptions.value.find((project) => project.id === draft.value.projectId);
    const body: Record<string, unknown> = {
      name: draft.value.name.trim(),
      priority: draft.value.priority,
    };
    if (picked?.ownerDeptId) body.ownerDeptId = picked.ownerDeptId;
    if (draft.value.collabDeptIds.length > 0) body.collabDeptIds = draft.value.collabDeptIds;
    if (draft.value.projectId !== null) body.projectIds = [draft.value.projectId];
    if (draft.value.description.trim()) body.description = draft.value.description.trim();
    const due = inputToDateArray(draft.value.dueDate);
    if (due) {
      body.dueDate = due;
      body.duePrecision = 1;
    }
    await forayPost("/task/create", body);
    formOpen.value = false;
    formNotice.value = `已新建事项「${draft.value.name.trim()}」。`;
    await query.reload();
  } catch (problem) {
    formError.value = problem instanceof Error ? problem.message : String(problem);
  } finally {
    submitting.value = false;
  }
}

function priorityOf(row: TaskRow): string {
  return ["P0", "P1", "P2", "P3"].includes(row.priority) ? row.priority : "P2";
}

function priorityTagType(priority: string): "danger" | "warning" | "primary" | "info" {
  if (priority === "P0") return "danger";
  if (priority === "P1") return "warning";
  if (priority === "P2") return "primary";
  return "info";
}

function statusTagType(row: TaskRow): "success" | "warning" | "danger" | "info" | "primary" {
  if (row.acceptResult === 1) return "success";
  if (row.acceptResult === 2) return "warning";
  if (row.acceptResult === 3) return "info";
  if (row.execStatus === 2) return "danger";
  if (row.execStatus === 3) return "success";
  if (row.execStatus === 1) return "primary";
  return "info";
}

function setDueDate(value: unknown): void {
  draft.value.dueDate = typeof value === "string" ? value : "";
}
</script>

<template>
  <section class="card">
    <div class="row" style="justify-content: space-between">
      <div class="row">
        <h2 class="module-title">事项</h2>
        <el-tag type="info" effect="plain">{{ total }} 条</el-tag>
      </div>
      <div class="row">
        <el-checkbox v-model="onlyLate">只看临期与逾期</el-checkbox>
        <el-button type="primary" @click="openForm">新建事项</el-button>
      </div>
    </div>

    <p v-if="formNotice" class="note-ok">{{ formNotice }}</p>
    <p v-else-if="query.error.value" class="note-err">{{ query.error.value }}</p>

    <el-table :data="rows" v-loading="query.loading.value" row-key="id">
      <el-table-column label="优先级" width="88">
        <template #default="{ row }">
          <el-tag :type="priorityTagType(priorityOf(row))" size="small" disable-transitions>
            {{ priorityOf(row) }}
          </el-tag>
        </template>
      </el-table-column>

      <el-table-column label="事项" min-width="260">
        <template #default="{ row }">
          <div class="stack" style="gap: 6px">
            <span class="t-name">{{ row.name }}</span>
            <span class="row" style="gap: 6px">
              <el-tag :type="statusTagType(row)" size="small" disable-transitions>{{ taskStatusText(row) }}</el-tag>
              <el-tag v-if="row.dueSoon && !row.overdue" type="warning" size="small" disable-transitions>临期</el-tag>
              <el-tag v-if="row.overdue" type="danger" size="small" disable-transitions>逾期</el-tag>
              <el-tag v-if="row.legacyId" type="info" size="small" effect="plain" disable-transitions :title="`来源：旧飞书记录 ${row.legacyId}`">迁入</el-tag>
            </span>
            <span v-if="row.blockerNote" class="blocker">{{ row.blockerNote }}</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="主责组" width="110">
        <template #default="{ row }">{{ row.ownerDeptName ?? "未分配组" }}</template>
      </el-table-column>

      <el-table-column label="项目" width="130">
        <template #default="{ row }">{{ row.projectName ?? "未挂项目" }}</template>
      </el-table-column>

      <el-table-column label="截止" width="130">
        <template #default="{ row }"><span class="t-num">{{ dueText(row) }}</span></template>
      </el-table-column>

      <el-table-column label="操作" width="88" align="right">
        <template #default="{ row }">
          <DeleteButton :path="`/task/delete?id=${row.id}`" :label="row.name" @deleted="onDeleted" @failed="onDeleteFailed" />
        </template>
      </el-table-column>

      <template #empty>
        <el-empty description="暂无事项" :image-size="80" />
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
    title="事项详情"
    width="520px"
    align-center
    @update:model-value="() => closeDetail()"
  >
    <el-alert v-if="detailError" :title="detailError" type="error" :closable="false" show-icon />
    <el-descriptions v-else-if="detail" :column="1" border>
      <el-descriptions-item label="名称">{{ detail.name }}</el-descriptions-item>
      <el-descriptions-item label="状态">
        <el-tag :type="statusTagType(detail)" size="small" disable-transitions>{{ taskStatusText(detail) }}</el-tag>
      </el-descriptions-item>
      <el-descriptions-item label="主责组">{{ detail.ownerDeptName ?? "未分配组" }}</el-descriptions-item>
      <el-descriptions-item label="项目">{{ detail.projectName ?? "未挂项目" }}</el-descriptions-item>
      <el-descriptions-item label="截止"><span class="t-num">{{ dueText(detail) }}</span></el-descriptions-item>
      <el-descriptions-item label="优先级">{{ detail.priority ?? "—" }}</el-descriptions-item>
      <el-descriptions-item v-if="detail.blockerNote" label="受阻原因">{{ detail.blockerNote }}</el-descriptions-item>
    </el-descriptions>
    <template #footer>
      <el-button @click="closeDetail">关闭</el-button>
    </template>
  </el-dialog>

  <FormDialog
    :open="formOpen"
    title="新建事项"
    :busy="submitting"
    :error="formError"
    submit-text="新建"
    @submit="submitForm"
    @cancel="formOpen = false"
  >
    <el-form label-position="top" @submit.prevent="submitForm">
      <el-form-item label="事项名称" required>
        <el-input v-model="draft.name" maxlength="120" placeholder="例：机械臂夹爪装配" />
      </el-form-item>
      <el-form-item label="所属项目（决定主责组）">
        <el-select v-model="draft.projectId" placeholder="请选择项目" style="width: 100%">
          <el-option :value="null" label="请选择项目" />
          <el-option v-for="project in projectOptions" :key="project.id" :value="project.id" :label="`${project.name}（主责组 ${project.ownerDeptName ?? '未分配'}）`" />
        </el-select>
      </el-form-item>
      <el-form-item label="优先级">
        <el-select v-model="draft.priority" style="width: 100%">
          <el-option v-for="level in TASK_PRIORITIES" :key="level" :value="level" :label="level" />
        </el-select>
      </el-form-item>
      <el-form-item label="协作组（可选）">
        <el-select v-model="draft.collabDeptIds" multiple collapse-tags placeholder="选择协作组" style="width: 100%">
          <el-option v-for="group in collabOptions" :key="group.deptId" :value="group.deptId" :label="group.name" />
        </el-select>
      </el-form-item>
      <el-form-item label="截止日期（可选）">
        <el-date-picker
          :model-value="draft.dueDate"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="选择日期"
          style="width: 100%"
          @update:model-value="setDueDate"
        />
      </el-form-item>
      <el-form-item label="描述（可选）">
        <el-input v-model="draft.description" type="textarea" :rows="3" maxlength="500" />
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

.blocker {
  color: var(--c-danger);
  font-size: var(--fs-12);
}
</style>