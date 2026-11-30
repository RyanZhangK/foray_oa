<script setup lang="ts">
import { computed, ref } from "vue";
import {
  FORAY_GROUPS,
  forayPost,
  localInputToMillis,
  scheduleSpanText,
  useForayQuery,
  type PageResult,
  type ProjectRow,
  type ScheduleRow,
} from "../../shared/api/foray";
import DeleteButton from "../../shared/ui/DeleteButton.vue";
import FormDialog from "../../shared/ui/FormDialog.vue";

const pageNo = ref(1);
const pageSize = ref(20);

const query = useForayQuery<PageResult<ScheduleRow>>(
  () => `/schedule/page?pageNo=${pageNo.value}&pageSize=${pageSize.value}`,
);

const rows = computed(() => query.data.value?.list ?? []);
const total = computed(() => query.data.value?.total ?? 0);
const lastPage = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)));

function changePage(page: number): void {
  pageNo.value = page;
  void query.reload();
}

function scheduleTagType(row: ScheduleRow): "info" | "primary" {
  return row.status === 1 ? "primary" : "info";
}

function onDeleted(): void {
  void query.reload();
}

// --- 新建日程 -------------------------------------------------------------

const formOpen = ref(false);
const submitting = ref(false);
const formError = ref("");

const draft = ref({
  name: "",
  startInput: "",
  endInput: "",
  allDay: false,
  kind: "",
  location: "",
  projectId: null as number | null,
  groupDeptIds: [] as number[],
  description: "",
});

const depts = useForayQuery<Record<string, number>>(() => "/me/depts", { immediate: false });
const projects = useForayQuery<PageResult<ProjectRow>>(() => "/project/page?pageNo=1&pageSize=50", { immediate: false });

const deptOptions = computed<{ name: string; deptId: number }[]>(() =>
  FORAY_GROUPS.flatMap((group) => {
    const deptId = depts.data.value?.[group.name];
    return deptId === undefined ? [] : [{ name: group.name, deptId }];
  }),
);

function openForm(): void {
  draft.value = {
    name: "",
    startInput: "",
    endInput: "",
    allDay: false,
    kind: "",
    location: "",
    projectId: null,
    groupDeptIds: [],
    description: "",
  };
  formError.value = "";
  formOpen.value = true;
  void depts.reload();
  void projects.reload();
}

function setStartInput(value: unknown): void {
  draft.value.startInput = typeof value === "string" ? value : "";
}

function setEndInput(value: unknown): void {
  draft.value.endInput = typeof value === "string" ? value : "";
}

async function submitForm(): Promise<void> {
  if (submitting.value) return;
  formError.value = "";
  const startTime = localInputToMillis(draft.value.startInput);
  if (startTime === null) {
    formError.value = "请选择开始时间。";
    return;
  }
  submitting.value = true;
  try {
    const body: Record<string, unknown> = {
      name: draft.value.name.trim(),
      startTime,
      allDay: draft.value.allDay,
      status: 1,
    };
    const endTime = localInputToMillis(draft.value.endInput);
    if (endTime !== null) body.endTime = endTime;
    if (draft.value.kind.trim()) body.kind = draft.value.kind.trim();
    if (draft.value.location.trim()) body.location = draft.value.location.trim();
    if (draft.value.projectId !== null) body.projectId = draft.value.projectId;
    if (draft.value.groupDeptIds.length > 0) body.groupDeptIds = draft.value.groupDeptIds;
    if (draft.value.description.trim()) body.description = draft.value.description.trim();
    await forayPost("/schedule/create", body);
    formOpen.value = false;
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
        <h2 class="module-title">日程</h2>
        <el-tag type="info" effect="plain">{{ total }} 条</el-tag>
      </div>
      <el-button type="primary" @click="openForm">新建日程</el-button>
    </div>

    <p v-if="formError" class="note-err" style="margin: var(--sp-2) 0 0">{{ formError }}</p>
    <p v-else-if="query.error.value" class="note-err" style="margin: var(--sp-2) 0 0">{{ query.error.value }}</p>

    <el-table :data="rows" v-loading="query.loading.value" row-key="id">
      <el-table-column label="时间" width="150">
        <template #default="{ row }"><span class="t-num">{{ scheduleSpanText(row) }}</span></template>
      </el-table-column>

      <el-table-column label="日程" min-width="240">
        <template #default="{ row }">
          <div class="stack" style="gap: 6px">
            <span class="t-name">{{ row.name }}</span>
            <span class="row" style="gap: 6px">
              <el-tag v-if="row.kind" size="small" effect="plain" disable-transitions>{{ row.kind }}</el-tag>
              <el-tag v-if="row.legacyId" type="info" size="small" effect="plain" disable-transitions :title="`来源：旧飞书记录 ${row.legacyId}`">迁入</el-tag>
            </span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="地点" width="140">
        <template #default="{ row }">{{ row.location ?? "—" }}</template>
      </el-table-column>

      <el-table-column label="项目" width="130">
        <template #default="{ row }">{{ row.projectName ?? "—" }}</template>
      </el-table-column>

      <el-table-column label="状态" width="110">
        <template #default="{ row }">
          <el-tag :type="scheduleTagType(row)" size="small" disable-transitions>{{ row.statusText }}</el-tag>
        </template>
      </el-table-column>

      <el-table-column label="操作" width="88" align="right">
        <template #default="{ row }">
          <DeleteButton :path="`/schedule/delete?id=${row.id}`" :label="row.name" @deleted="onDeleted" />
        </template>
      </el-table-column>

      <template #empty>
        <el-empty description="暂无日程" :image-size="80" />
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
    title="新建日程"
    :busy="submitting"
    :error="formError"
    submit-text="新建"
    @submit="submitForm"
    @cancel="formOpen = false"
  >
    <el-form label-position="top" @submit.prevent="submitForm">
      <el-form-item label="日程名称" required>
        <el-input v-model="draft.name" maxlength="200" placeholder="例：机械组周会" />
      </el-form-item>
      <el-form-item label="开始时间" required>
        <el-date-picker
          :model-value="draft.startInput"
          type="datetime"
          value-format="YYYY-MM-DDTHH:mm"
          placeholder="选择开始时间"
          style="width: 100%"
          @update:model-value="setStartInput"
        />
      </el-form-item>
      <el-form-item label="结束时间">
        <el-date-picker
          :model-value="draft.endInput"
          type="datetime"
          value-format="YYYY-MM-DDTHH:mm"
          placeholder="选择结束时间"
          style="width: 100%"
          @update:model-value="setEndInput"
        />
      </el-form-item>
      <el-form-item>
        <el-checkbox v-model="draft.allDay">全天</el-checkbox>
      </el-form-item>
      <el-form-item label="相关组">
        <el-select v-model="draft.groupDeptIds" multiple collapse-tags placeholder="选择相关组" style="width: 100%">
          <el-option v-for="group in deptOptions" :key="group.deptId" :value="group.deptId" :label="group.name" />
        </el-select>
      </el-form-item>
      <el-form-item label="关联项目">
        <el-select v-model="draft.projectId" placeholder="请选择项目" style="width: 100%">
          <el-option :value="null" label="请选择项目" />
          <el-option v-for="project in projects.data.value?.list ?? []" :key="project.id" :value="project.id" :label="project.name" />
        </el-select>
      </el-form-item>
      <el-form-item label="类型">
        <el-input v-model="draft.kind" maxlength="50" placeholder="例：例会 / 交付 / 评审" />
      </el-form-item>
      <el-form-item label="地点">
        <el-input v-model="draft.location" maxlength="120" placeholder="例如会议室/线上" />
      </el-form-item>
      <el-form-item label="说明">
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