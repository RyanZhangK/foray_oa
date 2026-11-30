<script setup lang="ts">
/**
 * 项目列表页。
 *
 * 只读，理由同事项页：项目的写操作要过数据权限（组长只能写本组），
 * 而那条规则在后端 `ForayDataScopeHelper.requireDeptWritable` 里只有一份。
 * 前端复制一份「哪些组可写」的判断，一旦后端放宽或收紧就会静默分叉。
 *
 * 完成率显示读后端 `progressDisplay`：零分母时后端给「暂无事项」，
 * 页面若自己算 `done/total` 会在没有事项时显示 0%，看起来像「一个都没做」。
 */
import { computed, ref } from "vue";
import {
  dateArrayText,
  dateArrayToInput,
  FORAY_GROUPS,
  forayPost,
  inputToDateArray,
  projectStatusClass,
  useForayQuery,
  type PageResult,
  type ProjectRow,
} from "../../shared/api/foray";
import DeleteButton from "../../shared/ui/DeleteButton.vue";
import FormDialog from "../../shared/ui/FormDialog.vue";

const pageNo = ref(1);
const pageSize = ref(20);
const activeOnly = ref(false);

const depts = useForayQuery<Record<string, number>>(() => "/me/depts");
const myGroups = computed(() =>
  FORAY_GROUPS.filter((group) => depts.data.value?.[group.name] !== undefined).map((group) => ({
    name: group.name,
    deptId: depts.data.value?.[group.name] as number,
  })),
);

const query = useForayQuery<PageResult<ProjectRow>>(
  () => `/project/page?pageNo=${pageNo.value}&pageSize=${pageSize.value}`,
);

const rows = computed(() => query.data.value?.list ?? []);
const total = computed(() => query.data.value?.total ?? 0);
const visible = computed(() =>
  activeOnly.value ? rows.value.filter((row) => row.status === "进行中" || row.status === "筹备中") : rows.value,
);
const lastPage = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)));

/** 计划期显示：两端都缺就写「未排期」，只有一端就写那一端。 */
function planText(row: ProjectRow): string {
  const start = row.planStart ? dateArrayText(row.planStart) : "";
  const end = row.planEnd ? dateArrayText(row.planEnd) : "";
  if (!start && !end) return "未排期";
  return `${start || "?"} → ${end || "?"}`;
}

function turn(delta: number): void {
  const next = pageNo.value + delta;
  if (next < 1 || next > lastPage.value) return;
  pageNo.value = next;
  void query.reload();
}

// --- 新建项目 -------------------------------------------------------------

const formOpen = ref(false);
const submitting = ref(false);
const formError = ref("");
const formNotice = ref("");

const draft = ref({
  name: "",
  ownerDeptId: null as number | null,
  collabDeptIds: [] as number[],
  status: "筹备中",
  planStart: "",
  planEnd: "",
  description: "",
});

/** 协作组只列我可见的组，且不能把主责组重复选进来（后端会当成「自己协作自己」）。 */
const collabOptions = computed(() =>
  myGroups.value.filter((group) => group.deptId !== draft.value.ownerDeptId),
);

/** 项目状态是字符串四态（阶段 0 对照表 §2.1），不是数字。 */
const PROJECT_STATUSES = ["筹备中", "进行中", "已结束", "已归档"];

function openForm(): void {
  draft.value = {
    name: "",
    ownerDeptId: null,
    collabDeptIds: [],
    status: "筹备中",
    planStart: "",
    planEnd: "",
    description: "",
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
  submitting.value = true;
  try {
    const body: Record<string, unknown> = {
      name: draft.value.name.trim(),
      status: draft.value.status,
      ownerDeptId: draft.value.ownerDeptId,
    };
    const start = inputToDateArray(draft.value.planStart);
    const end = inputToDateArray(draft.value.planEnd);
    if (start) body.planStart = start;
    if (end) body.planEnd = end;
    if (draft.value.collabDeptIds.length > 0) body.collabDeptIds = draft.value.collabDeptIds;
    if (draft.value.description.trim()) body.description = draft.value.description.trim();
    await forayPost("/project/create", body);
    formOpen.value = false;
    formNotice.value = `已新建项目「${draft.value.name.trim()}」，可在事项里挂到它下面。`;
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
    <div class="module-head">
      <span class="module-tag">项目</span>
      <span class="t-sm">{{ total }} 个 · 第 {{ pageNo }} / {{ lastPage }} 页</span>
      <button class="btn" type="button" @click="openForm">新建项目</button>
      <label class="proj-filter t-micro">
        <input v-model="activeOnly" type="checkbox" />
        只看在办
      </label>
    </div>

    <div class="module-body">
      <p v-if="formNotice" class="note-ok">{{ formNotice }}</p>
      <p v-if="query.loading.value" class="t-sm">加载中…</p>
      <p v-else-if="query.error.value" class="note-err">{{ query.error.value }}</p>

      <template v-else>
        <p v-if="rows.length === 0" class="t-sm">这一组还没有项目。</p>

        <div v-else class="proj-list">
          <article v-for="row in visible" :key="row.id" class="task-row">
            <div class="row-main">
              <strong class="proj-name">{{ row.name }}</strong>
              <span class="badge" :class="projectStatusClass(row.status)">{{ row.status }}</span>
              <span class="t-micro proj-progress">{{ row.progressDisplay }}</span>
              <span v-if="row.legacyId" class="badge neutral" :title="`来源：旧飞书记录 ${row.legacyId}`">迁入</span>
            </div>
            <div class="row-side">
              <span class="t-micro">{{ row.ownerDeptName ?? "未分配组" }}</span>
              <span class="t-micro">{{ planText(row) }}</span>
              <DeleteButton :path="`/project/delete?id=${row.id}`" :label="row.name" @deleted="onDeleted" @failed="onDeleteFailed" />
            </div>
            <p v-if="row.collabDeptIds.length > 0" class="t-micro proj-meta">
              协作组 {{ row.collabDeptIds.length }} 个
            </p>
            <p v-if="row.description" class="t-sm proj-desc">{{ row.description }}</p>
          </article>

          <p v-if="visible.length === 0" class="t-sm">本页没有在办项目。</p>
        </div>

        <div class="pager">
          <button class="btn sec" type="button" :disabled="pageNo <= 1" @click="turn(-1)">上一页</button>
          <button class="btn sec" type="button" :disabled="pageNo >= lastPage" @click="turn(1)">下一页</button>
          <span class="t-micro pager-note">
            项目完成率按全部关联事项统计；没有事项时显示「暂无事项」而不是 0%。
          </span>
        </div>
      </template>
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
    <div class="field">
      <label for="proj-name">项目名称</label>
      <input id="proj-name" v-model="draft.name" class="input" maxlength="120" placeholder="例：2026 赛季机械臂" />
    </div>
    <div class="field">
      <label for="proj-dept">主责组</label>
      <select id="proj-dept" v-model="draft.ownerDeptId" class="select">
        <option :value="null">请选择</option>
        <option v-for="group in myGroups" :key="group.deptId" :value="group.deptId">{{ group.name }}</option>
      </select>
      <span class="hint">
        {{ myGroups.length === 0
          ? "你不在任何组里，需要管理员先把你加入组。"
          : "主责组决定谁能写这个项目；组长只能写本组的项目。" }}
      </span>
    </div>
    <div class="field">
      <span class="label">协作组（可选）</span>
      <div class="form-checks">
        <label v-for="group in collabOptions" :key="group.deptId" class="form-check">
          <input v-model="draft.collabDeptIds" type="checkbox" :value="group.deptId" />
          {{ group.name }}
        </label>
      </div>
      <span class="hint">
        {{ collabOptions.length === 0
          ? "你只有一个组，没有可选的协作组。"
          : "协作组能在这个项目里看到并写事项，但项目本身归主责组。" }}
      </span>
    </div>
    <div class="field">
      <label for="proj-status">状态</label>
      <select id="proj-status" v-model="draft.status" class="select">
        <option v-for="status in PROJECT_STATUSES" :key="status" :value="status">{{ status }}</option>
      </select>
    </div>
    <div class="field">
      <label for="proj-start">计划开始（可选）</label>
      <input id="proj-start" v-model="draft.planStart" class="input" type="date" />
    </div>
    <div class="field">
      <label for="proj-end">计划结束（可选）</label>
      <input id="proj-end" v-model="draft.planEnd" class="input" type="date" />
      <span class="hint">结束早于开始会被后端标记为数据问题，不会静默接受。</span>
    </div>
    <div class="field">
      <label for="proj-desc">描述（可选）</label>
      <textarea id="proj-desc" v-model="draft.description" class="textarea" maxlength="500"></textarea>
    </div>
  </FormDialog>
</template>

<style scoped>
.proj-filter {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--c-text-2);
}
.proj-list { display: grid; gap: var(--sp-2); }
.proj-name { font-size: 15px; }
.proj-progress { color: var(--c-text-2); }
.proj-meta, .proj-desc { margin: 4px 0 0; color: var(--c-text-3); }
.pager {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  margin-top: var(--sp-3);
  flex-wrap: wrap;
}
.pager-note { color: var(--c-text-3); line-height: 1.6; }
</style>