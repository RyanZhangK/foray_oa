<script setup lang="ts">
/**
 * 日程列表页。
 *
 * 排序与分页都交给后端：日程的「开始时间」有整天与精确时刻两种形态，
 * 前端按字符串或毫秒自己排会排错（整天日程落在当天 00:00，和同一天的定时日程混在一起）。
 *
 * 状态文案读后端 `statusText`：日程状态在阶段 0 的对照表里有一组兼容别名
 * （待进行 / 进行中 / 已结束 都要归一成正常），那套归一逻辑只该存在后端一处。
 */
import { computed, ref } from "vue";
import {
  FORAY_GROUPS,
  forayPost,
  formatStamp,
  localInputToMillis,
  millisToLocalInput,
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

function turn(delta: number): void {
  const next = pageNo.value + delta;
  if (next < 1 || next > lastPage.value) return;
  pageNo.value = next;
  void query.reload();
}

// --- 新建日程 -------------------------------------------------------------

const projects = useForayQuery<PageResult<ProjectRow>>(
  () => "/project/page?pageNo=1&pageSize=50",
  { immediate: false },
);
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
  groupDeptIds: [] as number[],
  startInput: "",
  endInput: "",
  allDay: false,
  kind: "其他",
  location: "",
  projectId: null as number | null,
  description: "",
});

const projectOptions = computed(() => projects.data.value?.list ?? []);

function openForm(): void {
  draft.value = {
    name: "",
    groupDeptIds: [],
    startInput: millisToLocalInput(Date.now()),
    endInput: "",
    allDay: false,
    kind: "其他",
    location: "",
    projectId: null,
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
    const body: Record<string, unknown> = {
      name: draft.value.name.trim(),
      // 开始时间是后端必填项；前端留空就把 null 发过去，让后端回它自己的提示
      startTime: localInputToMillis(draft.value.startInput),
      allDay: draft.value.allDay,
      kind: draft.value.kind,
      status: 1,
      // 可见性只认「组归属」与「参与人」：不传组别会建出一条连创建者自己都打不开的日程，
      // 后端现在会直接拒绝（SCHEDULE_GROUP_REQUIRED）。
      groupDeptIds: draft.value.groupDeptIds,
    };
    const end = localInputToMillis(draft.value.endInput);
    if (end !== null) body.endTime = end;
    if (draft.value.location.trim()) body.location = draft.value.location.trim();
    if (draft.value.projectId !== null) body.projectId = draft.value.projectId;
    if (draft.value.description.trim()) body.description = draft.value.description.trim();
    await forayPost("/schedule/create", body);
    formOpen.value = false;
    formNotice.value = `已新建日程「${draft.value.name.trim()}」。`;
    await query.reload();
  } catch (problem) {
    formError.value = problem instanceof Error ? problem.message : String(problem);
  } finally {
    submitting.value = false;
  }
}

/** 已取消的日程仍然列出（历史可查），只是标灰并加删除线样式。 */
function statusClass(row: ScheduleRow): string {
  return row.status === 2 ? "neutral" : "ok";
}
</script>

<template>
  <section class="card">
    <div class="module-head">
      <span class="module-tag">日程</span>
      <span class="t-sm">{{ total }} 条 · 第 {{ pageNo }} / {{ lastPage }} 页</span>
      <button class="btn" type="button" @click="openForm">新建日程</button>
    </div>

    <div class="module-body">
      <p v-if="formNotice" class="note-ok">{{ formNotice }}</p>
      <p v-if="query.loading.value" class="t-sm">加载中…</p>
      <p v-else-if="query.error.value" class="note-err">{{ query.error.value }}</p>

      <template v-else>
        <p v-if="rows.length === 0" class="t-sm">
          还没有日程。日程与事项不同：日程描述「什么时候大家都得在场」，事项描述「谁要交付什么」。
        </p>

        <div v-else class="sched-list">
          <article v-for="row in rows" :key="row.id" class="sched-row">
            <div class="row-main">
              <span class="t-mono sched-time">{{ scheduleSpanText(row) }}</span>
              <strong class="sched-name">{{ row.name }}</strong>
              <span class="badge" :class="statusClass(row)">{{ row.statusText }}</span>
              <span v-if="row.legacyId" class="badge neutral" :title="`来源：旧飞书记录 ${row.legacyId}`">迁入</span>
              <span v-if="row.allDay" class="badge neutral">全天</span>
            </div>
            <div class="row-side">
              <DeleteButton :path="`/schedule/delete?id=${row.id}`" :label="row.name" @deleted="onDeleted" @failed="onDeleteFailed" />
              <span class="t-micro">{{ row.kind ?? "其他" }}</span>
              <span class="t-micro">{{ row.location ?? "未填写地点" }}</span>
              <span class="t-micro">{{ row.projectName ?? "不挂项目" }}</span>
            </div>
            <p class="t-micro sched-meta">
              创建 {{ formatStamp(row.createTime) }}
              <template v-if="row.groupDeptIds.length > 0"> · 涉及 {{ row.groupDeptIds.length }} 个组</template>
              <template v-if="row.participantUserIds.length > 0"> · 参与 {{ row.participantUserIds.length }} 人</template>
            </p>
          </article>
        </div>

        <div class="pager">
          <button class="btn sec" type="button" :disabled="pageNo <= 1" @click="turn(-1)">上一页</button>
          <button class="btn sec" type="button" :disabled="pageNo >= lastPage" @click="turn(1)">下一页</button>
          <span class="t-micro pager-note">已取消的日程保留在列表里，方便回查；排序与状态都由后端给出。</span>
        </div>
      </template>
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
    <div class="field">
      <label for="sched-name">日程名称</label>
      <input id="sched-name" v-model="draft.name" class="input" maxlength="120" placeholder="例：赛前联调" />
    </div>
    <div class="field">
      <span class="label">归属组</span>
      <div class="form-checks">
        <label v-for="group in myGroups" :key="group.deptId" class="form-check">
          <input v-model="draft.groupDeptIds" type="checkbox" :value="group.deptId" />
          {{ group.name }}
        </label>
      </div>
      <span class="hint">
        {{ myGroups.length === 0
          ? "你不在任何组里，需要管理员先把你加入组。"
          : "团队日程常常跨组（全体会议），所以可以多选；一个都不选等于谁都看不见，后端会拒绝。" }}
      </span>
    </div>
    <div class="field">
      <label for="sched-start">开始时间</label>
      <input id="sched-start" v-model="draft.startInput" class="input" type="datetime-local" />
    </div>
    <div class="field">
      <label for="sched-end">结束时间（可选）</label>
      <input id="sched-end" v-model="draft.endInput" class="input" type="datetime-local" />
      <span class="hint">结束早于开始会被后端记成数据问题，不会被静默修正。</span>
    </div>
    <div class="field">
      <label class="sched-check">
        <input v-model="draft.allDay" type="checkbox" />
        整天日程
      </label>
    </div>
    <div class="field">
      <label for="sched-kind">类型</label>
      <input id="sched-kind" v-model="draft.kind" class="input" maxlength="32" />
      <span class="hint">活动类型存字符串（阶段 0 对照表 §4），不做枚举限制。</span>
    </div>
    <div class="field">
      <label for="sched-loc">地点（可选）</label>
      <input id="sched-loc" v-model="draft.location" class="input" maxlength="120" />
    </div>
    <div class="field">
      <label for="sched-project">关联项目（可选）</label>
      <select id="sched-project" v-model="draft.projectId" class="select">
        <option :value="null">不挂项目</option>
        <option v-for="project in projectOptions" :key="project.id" :value="project.id">{{ project.name }}</option>
      </select>
    </div>
    <div class="field">
      <label for="sched-desc">说明（可选）</label>
      <textarea id="sched-desc" v-model="draft.description" class="textarea" maxlength="500"></textarea>
    </div>
  </FormDialog>
</template>

<style scoped>
.sched-list { display: grid; gap: var(--sp-2); }
.sched-time { color: var(--c-text-3); white-space: nowrap; }
.sched-name { font-size: 15px; }
.sched-meta { margin: 4px 0 0; color: var(--c-text-3); }
.pager {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  margin-top: var(--sp-3);
  flex-wrap: wrap;
}
.pager-note { color: var(--c-text-3); line-height: 1.6; }
.sched-check { display: inline-flex; align-items: center; gap: 6px; font-weight: 600; }
</style>