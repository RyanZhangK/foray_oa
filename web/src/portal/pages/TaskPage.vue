<script setup lang="ts">
/**
 * 事项列表页。
 *
 * 只读列表 + 分页，理由：事项的写操作（提交验收、验收通过/退回）都走 Flowable 流程，
 * 而流程节点、候选人、权限面都在后端裁决。在列表页放一个「提交验收」按钮，
 * 等于在前端复制一份「谁能验收谁」的规则——那条规则刚在阶段 2 被拍板为「组长只验收本组」，
 * 前端抄一份就一定会漂移。验收入口放在 BPM 待办里（工作台卡片已指向那里）。
 *
 * 临期 / 逾期标记直接读后端字段：72 小时口径只在阶段 0 对照表里定义过一次，
 * 前端重算一次就会在某个边界上与后端打架。
 *
 * 「新建事项」只填业务字段，默认值都取后端口径（优先级 P2、执行状态未开始、
 * 截止按「仅日期」），不在这里预设任何状态推进——状态怎么变是流程的事。
 */
import { computed, onMounted, ref } from "vue";
import {
  clearRequestedId,
  fetchProcessTarget,
  requestedId,
  dateArrayText,
  dueText,
  FORAY_GROUPS,
  forayPost,
  formatStamp,
  dateArrayToInput,
  inputToDateArray,
  localInputToMillis,
  TASK_PRIORITIES,
  taskStatusText,
  forayGet,
  useForayQuery,
  type PageResult,
  type ProjectRow,
  type TaskRow,
} from "../../shared/api/foray";
import DeleteButton from "../../shared/ui/DeleteButton.vue";
import FormDialog from "../../shared/ui/FormDialog.vue";

/**
 * 从待办跳过来的详情。
 *
 * 两种入口都要认：
 * - `?id=32`：业务页自己带过来的（比如别处点了链接）；
 * - `?processInstanceId=...`：从 BPM 待办点进来，待办 VO 不带 businessKey，
 *   得先向后端换一次业务编号。换不到就静默回落成普通列表，不弹错——
 *   用户点的是「验收」，不是「打开详情」，跳转失败不该比验收本身更显眼。
 */
const detail = ref<TaskRow | null>(null);
const detailError = ref("");

onMounted(async () => {
  const byId = requestedId();
  if (byId !== null) {
    await openDetail(String(byId));
    return;
  }
  const processInstanceId = new URLSearchParams(window.location.search).get("processInstanceId");
  if (!processInstanceId) return;
  try {
    const target = await fetchProcessTarget(processInstanceId);
    if (target.bizType === "task" && target.businessId !== null) {
      await openDetail(String(target.businessId));
    }
  } catch {
    // 定位失败就留在列表页：待办本身还能正常办理
  }
});

async function openDetail(id: string): Promise<void> {
  try {
    detail.value = await forayGet<TaskRow>(`/task/get?id=${encodeURIComponent(id)}`);
    detailError.value = "";
  } catch (problem) {
    detailError.value = problem instanceof Error ? problem.message : String(problem);
  }
}

function closeDetail(): void {
  detail.value = null;
  detailError.value = "";
  clearRequestedId();
}

const pageNo = ref(1);
const pageSize = ref(20);
const onlyLate = ref(false);

const query = useForayQuery<PageResult<TaskRow>>(
  () => `/task/page?pageNo=${pageNo.value}&pageSize=${pageSize.value}`,
);

const rows = computed(() => query.data.value?.list ?? []);
const total = computed(() => query.data.value?.total ?? 0);
const visible = computed(() => (onlyLate.value ? rows.value.filter((row) => row.overdue || row.dueSoon) : rows.value));
const lastPage = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)));

function turn(delta: number): void {
  const next = pageNo.value + delta;
  if (next < 1 || next > lastPage.value) return;
  pageNo.value = next;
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

/** 只收后端必填项 + 常用的业务字段；其余字段（协作组、负责人）留到编辑接口再做。 */
const draft = ref({
  name: "",
  priority: "P2",
  projectId: null as number | null,
  collabDeptIds: [] as number[],
  dueDate: "",
  description: "",
});

const depts = useForayQuery<Record<string, number>>(() => "/me/depts");

/** 可选的组：我可见的那几个。主责组跟着项目走，这里只选协作组。 */
const collabOptions = computed(() =>
  FORAY_GROUPS.filter((group) => depts.data.value?.[group.name] !== undefined).map((group) => ({
    name: group.name,
    deptId: depts.data.value?.[group.name] as number,
  })),
);

/**
 * 事项页不做负责人多选。
 *
 * 能选的负责人得是「本项目所在组的成员」，而组→成员的接口这一轮没有开；
 * 硬塞一个成员下拉就得在前端复制一份权限判断。负责人留到编辑接口或由组长在事项详情里指定，
 * 所以提交时不发「负责人」字段，后端就不写负责人，负责人留空不影响事项本身。
 */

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
    // 主责组传「你选的那个项目的主责组」，所以换项目就换主责组；
    // 没选项目时后端会给它自己那句「主责组不能为空」，前端不复制一份措辞不同的校验话术。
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
      // 只填到日 → 精确到日，不让后端把 00:00 当精确时刻
      body.duePrecision = 1;
    }
    await forayPost("/task/create", body);
    formOpen.value = false;
    formNotice.value = `已新建事项「${draft.value.name.trim()}」，默认「未开始 / P2」；状态的推进走验收流程。`;
    await query.reload();
  } catch (problem) {
    formError.value = problem instanceof Error ? problem.message : String(problem);
  } finally {
    submitting.value = false;
  }
}

/** 优先级只用 P0~P3 四个值；后端存字符串，`.prio[data-p]` 里按这个属性上色。 */
function priorityOf(row: TaskRow): string {
  return ["P0", "P1", "P2", "P3"].includes(row.priority) ? row.priority : "P2";
}
</script>

<template>
  <section class="card">
    <div class="module-head">
      <span class="module-tag">事项</span>
      <span class="t-sm">{{ total }} 条 · 第 {{ pageNo }} / {{ lastPage }} 页</span>
      <label class="task-filter t-micro">
        <input v-model="onlyLate" type="checkbox" />
        只看临期与逾期
      </label>
      <button class="btn" type="button" @click="openForm">新建事项</button>
    </div>

    <div class="module-body">
      <p v-if="formNotice" class="note-ok">{{ formNotice }}</p>
      <p v-if="query.loading.value" class="t-sm">加载中…</p>
      <p v-else-if="query.error.value" class="note-err">{{ query.error.value }}</p>

      <template v-else>
        <p v-if="rows.length === 0" class="t-sm">这一组还没有事项。事项由组长在项目下创建。</p>

        <div v-else class="task-list">
          <article
            v-for="row in visible"
            :key="row.id"
            class="task-row"
            :class="{ 'is-late': row.overdue, 'is-soon': !row.overdue && row.dueSoon }"
          >
            <div class="row-main">
              <span class="prio" :data-p="priorityOf(row)">{{ priorityOf(row) }}</span>
              <strong class="task-name">{{ row.name }}</strong>
              <span class="badge" :class="row.acceptResult === 1 ? 'ok' : row.overdue ? 'danger' : 'neutral'">
                {{ taskStatusText(row) }}
              </span>
              <span v-if="row.dueSoon" class="badge warn">临期</span>
              <span v-if="row.overdue" class="badge danger">逾期</span>
            </div>
            <div class="row-side">
              <span class="t-micro">{{ row.ownerDeptName ?? "未分配组" }}</span>
              <span class="t-micro">{{ row.projectName ?? "未挂项目" }}</span>
              <span class="t-num">截止 {{ dueText(row) }}</span>
              <DeleteButton :path="`/task/delete?id=${row.id}`" :label="row.name" @deleted="onDeleted" @failed="onDeleteFailed" />
            </div>
            <p v-if="row.blockerNote" class="t-sm task-blocker">受阻原因：{{ row.blockerNote }}</p>
          </article>

          <p v-if="visible.length === 0" class="t-sm">本页没有临期或逾期的事项。</p>
        </div>

        <div class="pager">
          <button class="btn sec" type="button" :disabled="pageNo <= 1" @click="turn(-1)">上一页</button>
          <button class="btn sec" type="button" :disabled="pageNo >= lastPage" @click="turn(1)">下一页</button>
          <span class="t-micro pager-note">
            验收走流程：组长在「待办」里通过或退回，驳回要写原因；这里只读不写，避免前端复制一份权限规则。
          </span>
        </div>
      </template>
    </div>
  </section>

  <section v-if="detail || detailError" class="card task-detail">
    <div class="module-head">
      <span class="module-tag">事项详情</span>
      <button class="btn sec" type="button" @click="closeDetail">关闭</button>
    </div>
    <div class="module-body">
      <p v-if="detailError" class="note-err">{{ detailError }}</p>
      <template v-else-if="detail">
        <div class="kv">
          <span class="t-micro">名称</span>
          <strong>{{ detail.name }}</strong>
        </div>
        <div class="kv">
          <span class="t-micro">状态</span>
          <span class="badge" :class="detail.acceptResult === 1 ? 'ok' : detail.overdue ? 'danger' : 'neutral'">
            {{ taskStatusText(detail) }}
          </span>
        </div>
        <div class="kv">
          <span class="t-micro">主责组</span>
          <span>{{ detail.ownerDeptName ?? "未分配组" }}</span>
        </div>
        <div class="kv">
          <span class="t-micro">项目</span>
          <span>{{ detail.projectName ?? "未挂项目" }}</span>
        </div>
        <div class="kv">
          <span class="t-micro">截止</span>
          <span class="t-num">{{ dueText(detail) }}</span>
        </div>
        <div class="kv">
          <span class="t-micro">优先级</span>
          <span>{{ detail.priority ?? "—" }}</span>
        </div>
        <p v-if="detail.blockerNote" class="t-sm task-blocker">受阻原因：{{ detail.blockerNote }}</p>
      </template>
    </div>
  </section>

  <FormDialog
    :open="formOpen"
    title="新建事项"
    :busy="submitting"
    :error="formError"
    submit-text="新建"
    @submit="submitForm"
    @cancel="formOpen = false"
  >
    <div class="field">
      <label for="task-name">事项名称</label>
      <input id="task-name" v-model="draft.name" class="input" maxlength="120" placeholder="例：机械臂夹爪装配" />
    </div>
    <div class="field">
      <label for="task-project">所属项目（决定主责组）</label>
      <select id="task-project" v-model="draft.projectId" class="select">
        <option :value="null">请选择项目</option>
        <option v-for="project in projectOptions" :key="project.id" :value="project.id">
          {{ project.name }}（主责组 {{ project.ownerDeptName ?? "未分配" }}）
        </option>
      </select>
      <span class="hint">
        主责组跟着项目走——只有这样主责组才一定是你有权写的组；没有项目就没有主责组，后端会拒绝。
      </span>
    </div>
    <div class="field">
      <label for="task-priority">优先级</label>
      <select id="task-priority" v-model="draft.priority" class="select">
        <option v-for="level in TASK_PRIORITIES" :key="level" :value="level">{{ level }}</option>
      </select>
    </div>
    <div class="field">
      <span class="label">协作组（可选）</span>
      <div class="form-checks">
        <label v-for="group in collabOptions" :key="group.deptId" class="form-check">
          <input v-model="draft.collabDeptIds" type="checkbox" :value="group.deptId" />
          {{ group.name }}
        </label>
      </div>
      <span class="hint">协作组的人也能在列表里看到这条事项，但改不了它的状态。</span>
    </div>
    <div class="field">
      <label for="task-due">截止日期（可选）</label>
      <input id="task-due" v-model="draft.dueDate" class="input" type="date" />
      <span class="hint">只填到日，精确到日；填了日期才参与 72 小时临期与逾期判定。</span>
    </div>
    <div class="field">
      <label for="task-desc">描述（可选）</label>
      <textarea id="task-desc" v-model="draft.description" class="textarea" maxlength="500"></textarea>
    </div>
  </FormDialog>
</template>

<style scoped>
.task-filter {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--c-text-2);
}
.task-list { display: grid; gap: var(--sp-2); }
.task-name { font-size: 15px; }
.task-blocker { margin: 4px 0 0; color: var(--c-danger); }
/* 临期 / 逾期左条：沿用 components.css 里 task-row::before 的同一根 3px 竖条，
   只换颜色，不新增一套行结构（与工作台页保持同一视觉语言） */
:deep(.task-row.is-late)::before,
:deep(.task-row.is-soon)::before { transform: scaleY(1); }
:deep(.task-row.is-late)::before { background: var(--c-danger); }
:deep(.task-row.is-soon)::before { background: var(--c-warn); }
.pager {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  margin-top: var(--sp-3);
  flex-wrap: wrap;
}
.pager-note { color: var(--c-text-3); line-height: 1.6; }
</style>