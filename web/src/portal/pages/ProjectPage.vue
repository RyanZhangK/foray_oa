<script setup lang="ts">
import { computed, ref } from "vue";
import {
  FORAY_GROUPS,
  forayPost,
  inputToDateArray,
  projectStatusClass,
  useForayQuery,
  type PageResult,
  type ProjectRow,
  type TaskRow,
} from "../../shared/api/foray";
import DeleteButton from "../../shared/ui/DeleteButton.vue";
import FormDialog from "../../shared/ui/FormDialog.vue";

const pageNo = ref(1);
const pageSize = ref(20);
const onlyActive = ref(false);

const query = useForayQuery<PageResult<ProjectRow>>(
  () => `/project/page?pageNo=${pageNo.value}&pageSize=${pageSize.value}`,
);

const rows = computed(() => query.data.value?.list ?? []);
const total = computed(() => query.data.value?.total ?? 0);
const lastPage = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)));
const visible = computed(() =>
  onlyActive.value ? rows.value.filter((row) => projectStatusClass(row.status) === "ok") : rows.value,
);

function changePage(page: number): void {
  pageNo.value = page;
  void query.reload();
}

function onDeleted(): void {
  void query.reload();
}

function statusTagType(status: string): "success" | "warning" | "info" | "primary" | "danger" {
  if (status === "进行中") return "primary";
  if (status === "筹备中") return "warning";
  if (status === "已结束") return "success";
  return "info";
}

// --- 新建项目 -------------------------------------------------------------

const formOpen = ref(false);
const submitting = ref(false);
const formError = ref("");

const draft = ref({
  name: "",
  status: "筹备中",
  ownerDeptId: null as number | null,
  collabDeptIds: [] as number[],
  planStart: "",
  planEnd: "",
  description: "",
});

const depts = useForayQuery<Record<string, number>>(() => "/me/depts", { immediate: false });
const tasks = useForayQuery<PageResult<TaskRow>>(() => "/task/page?pageNo=1&pageSize=200", { immediate: false });

const deptOptions = computed<{ name: string; deptId: number }[]>(() =>
  FORAY_GROUPS.flatMap((group) => {
    const deptId = depts.data.value?.[group.name];
    return deptId === undefined ? [] : [{ name: group.name, deptId }];
  }),
);

function openForm(): void {
  draft.value = {
    name: "",
    status: "筹备中",
    ownerDeptId: null,
    collabDeptIds: [],
    planStart: "",
    planEnd: "",
    description: "",
  };
  formError.value = "";
  formOpen.value = true;
  void depts.reload();
  void tasks.reload();
}

async function submitForm(): Promise<void> {
  if (submitting.value) return;
  formError.value = "";
  submitting.value = true;
  try {
    const body: Record<string, unknown> = {
      name: draft.value.name.trim(),
      status: draft.value.status,
    };
    if (draft.value.ownerDeptId !== null) body.ownerDeptId = draft.value.ownerDeptId;
    if (draft.value.collabDeptIds.length > 0) body.collabDeptIds = draft.value.collabDeptIds;
    const start = inputToDateArray(draft.value.planStart);
    const end = inputToDateArray(draft.value.planEnd);
    if (start) body.planStart = start;
    if (end) body.planEnd = end;
    if (draft.value.description.trim()) body.description = draft.value.description.trim();
    await forayPost("/project/create", body);
    formOpen.value = false;
    await query.reload();
  } catch (problem) {
    formError.value = problem instanceof Error ? problem.message : String(problem);
  } finally {
    submitting.value = false;
  }
}

function setPlanStart(value: unknown): void {
  draft.value.planStart = typeof value === "string" ? value : "";
}

function setPlanEnd(value: unknown): void {
  draft.value.planEnd = typeof value === "string" ? value : "";
}
</script>

<template>
  <section class="card">
    <div class="row" style="justify-content: space-between">
      <div class="row">
        <h2 class="module-title">项目</h2>
        <el-tag type="info" effect="plain">{{ total }} 个</el-tag>
      </div>
      <div class="row">
        <el-checkbox v-model="onlyActive">只看进行中</el-checkbox>
        <el-button type="primary" @click="openForm">新建项目</el-button>
      </div>
    </div>

    <p v-if="query.error.value" class="note-err">{{ query.error.value }}</p>

    <el-table :data="visible" v-loading="query.loading.value" row-key="id">
      <el-table-column label="项目" min-width="240">
        <template #default="{ row }">
          <div class="stack" style="gap: 6px">
            <span class="t-name">{{ row.name }}</span>
            <span class="row" style="gap: 6px">
              <el-tag v-if="row.legacyId" type="info" size="small" effect="plain" disable-transitions :title="`来源：旧飞书记录 ${row.legacyId}`">
                旧飞书记录
              </el-tag>
            </span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="状态" width="110">
        <template #default="{ row }">
          <el-tag :type="statusTagType(row.status)" size="small" disable-transitions>{{ row.status }}</el-tag>
        </template>
      </el-table-column>

      <el-table-column label="主责组" width="110">
        <template #default="{ row }">{{ row.ownerDeptName ?? "未分配组" }}</template>
      </el-table-column>

      <el-table-column label="进展（事项）" width="140" align="right">
        <template #default="{ row }"><span class="t-num">{{ row.progressDisplay }}</span></template>
      </el-table-column>

      <el-table-column label="计划起止" width="170">
        <template #default="{ row }">
          <span class="t-num">
            {{ row.planStart ? row.planStart.join("-") : "—" }} ~ {{ row.planEnd ? row.planEnd.join("-") : "—" }}
          </span>
        </template>
      </el-table-column>

      <el-table-column label="操作" width="88" align="right">
        <template #default="{ row }">
          <DeleteButton :path="`/project/delete?id=${row.id}`" :label="row.name" @deleted="onDeleted" />
        </template>
      </el-table-column>

      <template #empty>
        <el-empty description="暂无项目" :image-size="80" />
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

  <FormDialog
    :open="formOpen"
    title="新建项目"
    :busy="submitting"
    :error="formError"
    submit-text="新建"
    @submit="submitForm"
    @cancel="formOpen = false"
  >
    <el-form label-position="top" @submit.prevent="submitForm">
      <el-form-item label="项目名称" required>
        <el-input v-model="draft.name" maxlength="120" placeholder="例：哨兵底盘年度迭代" />
      </el-form-item>
      <el-form-item label="状态">
        <el-select v-model="draft.status" style="width: 100%">
          <el-option value="筹备中" label="筹备中" />
          <el-option value="进行中" label="进行中" />
          <el-option value="已结束" label="已结束" />
          <el-option value="已归档" label="已归档" />
        </el-select>
      </el-form-item>
      <el-form-item label="主责组">
        <el-select v-model="draft.ownerDeptId" placeholder="请选择主责组" style="width: 100%">
          <el-option v-for="group in deptOptions" :key="group.deptId" :value="group.deptId" :label="group.name" />
        </el-select>
      </el-form-item>
      <el-form-item label="协作组（可选）">
        <el-select v-model="draft.collabDeptIds" multiple collapse-tags placeholder="选择协作组" style="width: 100%">
          <el-option v-for="group in deptOptions" :key="group.deptId" :value="group.deptId" :label="group.name" />
        </el-select>
      </el-form-item>
      <el-form-item label="计划起止（可选）">
        <div class="row" style="gap: 8px; width: 100%">
          <el-date-picker
            :model-value="draft.planStart"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="开始"
            style="flex: 1"
            @update:model-value="setPlanStart"
          />
          <span>~</span>
          <el-date-picker
            :model-value="draft.planEnd"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="结束"
            style="flex: 1"
            @update:model-value="setPlanEnd"
          />
        </div>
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
</style>