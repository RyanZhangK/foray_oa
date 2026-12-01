<script setup lang="ts">
import { ElMessage } from "element-plus";
import { computed, onMounted, onUnmounted, reactive, ref, watch } from "vue";

import {
  forayPost,
  localInputToMillis,
  scheduleSpanText,
  shiftDate,
  todayText,
  useForayQuery,
  WEEKDAY_TEXT,
  type PageResult,
  type ProjectRow,
  type ScheduleRow
} from "../../shared/api/foray";
import DeleteButton from "../../shared/ui/DeleteButton.vue";
import EmptyState from "../../shared/ui/EmptyState.vue";
import PanelCard from "../../shared/ui/PanelCard.vue";
import PendingNotice from "../../shared/ui/biz/PendingNotice.vue";
import { asArray, errText, type MemberBrief } from "../../shared/ui/biz/models";
import { useMobile } from "../../shared/ui/biz/useMobile";
import { toDeptOptions, useViewer } from "../../shared/ui/biz/useViewer";

/**
 * 日程页：日期切换 + 近期安排 + 倒计时 + 新建（组织日程带发布预览）。
 *
 * 三条硬边界：
 * 1. 状态文案只读 `row.statusText`，页面不做别名映射；
 * 3. 后端不支持重复规则，所以表单里没有「重复」选项，只在说明里列所需接口。
 */

const { mobile } = useMobile();
const viewer = useViewer();

const selectedDate = ref(todayText());

const dateLabel = computed(() => `${selectedDate.value} ${weekdayOf(selectedDate.value)}`);

function weekdayOf(dateText: string): string {
  const parts = dateText.split("-").map(Number);
  const year = parts[0] ?? 1970;
  const month = parts[1] ?? 1;
  const day = parts[2] ?? 1;
  const weekday = new Date(year, month - 1, day).getDay();
  return WEEKDAY_TEXT[((weekday + 6) % 7) + 1] ?? "";
}

const query = useForayQuery<PageResult<ScheduleRow>>(
  () =>
    `/schedule/page?pageNo=1&pageSize=50&startFrom=${selectedDate.value}T00:00:00&startTo=${selectedDate.value}T23:59:59`
);

const rows = computed(() => query.data.value?.list ?? []);

function shiftSelected(days: number): void {
  selectedDate.value = shiftDate(selectedDate.value, days);
}

function goToday(): void {
  selectedDate.value = todayText();
}

watch(selectedDate, () => {
  void query.reload();
});

// --- 倒计时 ---------------------------------------------------------------

const nowMs = ref(Date.now());
let ticker: ReturnType<typeof setInterval> | null = null;

onMounted(() => {
  ticker = setInterval(() => {
    nowMs.value = Date.now();
  }, 1000);
});

onUnmounted(() => {
  if (ticker !== null) clearInterval(ticker);
  ticker = null;
});

const nextSchedule = computed<ScheduleRow | null>(() => {
  const upcoming = rows.value
    .filter((row) => typeof row.startTime === "number" && (row.startTime as number) > nowMs.value)
    .sort((left, right) => (left.startTime as number) - (right.startTime as number));
  return upcoming[0] ?? null;
});

const countdownText = computed(() => {
  const row = nextSchedule.value;
  if (!row || typeof row.startTime !== "number") return "所选日期没有还没开始的日程";
  const remain = row.startTime - nowMs.value;
  const totalSeconds = Math.floor(remain / 1000);
  const days = Math.floor(totalSeconds / 86400);
  const hours = Math.floor((totalSeconds % 86400) / 3600);
  const minutes = Math.floor((totalSeconds % 3600) / 60);
  const seconds = totalSeconds % 60;
  const parts: string[] = [];
  if (days > 0) parts.push(`${days} 天`);
  // 0 值单位不显示：「0 小时 43 分 22 秒」读起来像故障
  if (hours > 0 || days > 0) parts.push(`${hours} 小时`);
  parts.push(`${minutes} 分`, `${seconds} 秒`);
  return `还有 ${parts.join(" ")}`;
});

const countdownDetail = computed(() => {
  const row = nextSchedule.value;
  if (!row) return "";
  return `${row.name} · ${scheduleSpanText(row)}`;
});

// --- 新建日程 -------------------------------------------------------------

const createOpen = ref(false);
const submitting = ref(false);
const formError = ref("");

const draft = reactive({
  name: "",
  startInput: "",
  endInput: "",
  allDay: false,
  kind: "",
  location: "",
  projectId: undefined as number | undefined,
  groupDeptIds: [] as number[],
  participantIds: [] as string[],
  description: ""
});

const deptsQuery = useForayQuery<Record<string, number>>(() => "/me/depts", { immediate: false });
const projectsQuery = useForayQuery<PageResult<ProjectRow>>(
  () => "/project/page?pageNo=1&pageSize=50",
  { immediate: false }
);

const deptOptions = computed(() => toDeptOptions(deptsQuery.data.value));
const projectOptions = computed(() => projectsQuery.data.value?.list ?? []);

const isOrgSchedule = computed(() => draft.groupDeptIds.length > 0);

const selectedGroupNames = computed(() =>
  draft.groupDeptIds
    .map((id) => deptOptions.value.find((item) => item.id === id)?.name ?? `组 ${id}`)
    .join("、")
);

const memberQuery = useForayQuery<MemberBrief[] | PageResult<MemberBrief>>(
  () => `/member/list?deptIds=${draft.groupDeptIds.join(",")}`,
  { immediate: false }
);

const memberCount = computed<number | null>(() => {
  const value = memberQuery.data.value;
  if (!value) return null;
  return asArray<MemberBrief>(value).length;
});

const memberUnavailable = computed(
  () => memberQuery.error.value !== "" || (memberQuery.data.value === null && memberQuery.loading.value === false)
);

watch(
  () => [...draft.groupDeptIds],
  () => {
    if (!viewer.canPublish.value) return;
    if (draft.groupDeptIds.length === 0) return;
    void memberQuery.reload();
  }
);

const MY_GROUP_NOTE = "可见性规则：归属组命中，或本人出现在参与人里，二者满足其一即可看到这条日程。";


function resetDraft(): void {
  draft.name = "";
  draft.startInput = "";
  draft.endInput = "";
  draft.allDay = false;
  draft.kind = "";
  draft.location = "";
  draft.projectId = undefined;
  draft.groupDeptIds = [];
  draft.participantIds = [];
  draft.description = "";
  formError.value = "";
}

function openCreate(): void {
  resetDraft();
  createOpen.value = true;
  void deptsQuery.reload();
  void projectsQuery.reload();
}

function participantIds(): number[] {
  return draft.participantIds
    .map((item) => Number(item))
    .filter((value) => Number.isFinite(value) && value > 0);
}

async function submitCreate(): Promise<void> {
  if (submitting.value) return;
  formError.value = "";
  if (draft.name.trim() === "") {
    formError.value = "请填写日程名称。";
    return;
  }
  const startTime = localInputToMillis(draft.startInput);
  if (startTime === null) {
    formError.value = "请选择开始时间。";
    return;
  }
  const endTime = localInputToMillis(draft.endInput);
  if (endTime !== null && endTime <= startTime) {
    formError.value = "结束时间要晚于开始时间。";
    return;
  }
  submitting.value = true;
  try {
    const body: Record<string, unknown> = {
      name: draft.name.trim(),
      startTime,
      allDay: draft.allDay,
      status: 1
    };
    if (endTime !== null) body.endTime = endTime;
    if (draft.kind.trim()) body.kind = draft.kind.trim();
    if (draft.location.trim()) body.location = draft.location.trim();
    if (draft.projectId !== undefined) body.projectId = draft.projectId;
    if (draft.groupDeptIds.length > 0) body.groupDeptIds = [...draft.groupDeptIds];
    const participants = participantIds();
    if (participants.length > 0) body.participantUserIds = participants;
    if (draft.description.trim()) body.description = draft.description.trim();

    await forayPost("/schedule/create", body);
    ElMessage.success(isOrgSchedule.value ? "组织日程已创建" : "个人日程已创建");
    resetDraft();
    createOpen.value = false;
    if (selectedDate.value !== todayText()) selectedDate.value = todayText();
    else await query.reload();
  } catch (caught) {
    formError.value = errText(caught);
  } finally {
    submitting.value = false;
  }
}

function onDeleted(): void {
  void query.reload();
}

</script>

<template>
  <div class="page-stack">
    <PanelCard eyebrow="SCHEDULE / 日程" tag="03" title="日程与安排">
      <template #extra>
        <el-button type="primary" size="small" @click="openCreate">新建日程</el-button>
      </template>

      <div class="date-bar">
        <el-button size="small" @click="shiftSelected(-1)">前一天</el-button>
        <el-date-picker
          v-model="selectedDate"
          type="date"
          size="small"
          value-format="YYYY-MM-DD"
          placeholder="选择日期"
          class="date-picker"
        />
        <el-button size="small" @click="goToday">今天</el-button>
        <el-button size="small" @click="shiftSelected(1)">后一天</el-button>
        <span class="t-micro muted timezone">全部时间为北京时间（Asia/Shanghai）</span>
      </div>

      <div class="countdown">
        <span class="countdown-label">{{ dateLabel }} · 下一场</span>
        <strong class="countdown-value t-num">{{ countdownText }}</strong>
        <span v-if="countdownDetail" class="t-micro muted">{{ countdownDetail }}</span>
      </div>

      <p v-if="query.error.value" class="note-err">{{ query.error.value }}</p>

      <!-- 桌面：表格 -->
      <el-table
        v-if="!mobile"
        v-loading="query.loading.value"
        :data="rows"
        size="small"
        row-key="id"
        class="schedule-table"
      >
        <el-table-column label="时间" min-width="170">
          <template #default="{ row }">
            <span class="t-mono">{{ row.allDay ? "全天" : scheduleSpanText(row) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="名称" min-width="180">
          <template #default="{ row }">
            <span class="cell-name">{{ row.name }}</span>
            <span v-if="row.description" class="cell-sub t-micro muted">{{ row.description }}</span>
          </template>
        </el-table-column>
        <el-table-column label="类型" width="100">
          <template #default="{ row }">{{ row.kind || "—" }}</template>
        </el-table-column>
        <el-table-column label="地点" min-width="110">
          <template #default="{ row }">{{ row.location || "—" }}</template>
        </el-table-column>
        <el-table-column label="项目" min-width="120">
          <template #default="{ row }">{{ row.projectName || "—" }}</template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" effect="plain">{{ row.statusText }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <DeleteButton
              :path="`/schedule/delete?id=${row.id}`"
              :label="row.name"
              @deleted="onDeleted"
            />
          </template>
        </el-table-column>
        <template #empty>
          <EmptyState title="这一天没有安排" hint="换个日期看看，或者新建一条；个人日程只对自己可见，组织日程按归属组和参与人可见。" />
        </template>
      </el-table>

      <!-- 手机：两行式卡片 -->
      <ul v-else-if="rows.length > 0" class="schedule-cards">
        <li v-for="row in rows" :key="row.id" class="schedule-card">
          <div class="row-between">
            <span class="cell-name">{{ row.name }}</span>
            <el-tag size="small" effect="plain">{{ row.statusText }}</el-tag>
          </div>
          <p class="t-micro muted">
            {{ row.allDay ? "全天" : scheduleSpanText(row) }} · {{ row.kind || "未分类类型" }}
          </p>
          <p class="t-micro muted">
            {{ row.location || "地点待定" }} · {{ row.projectName || "未关联项目" }}
          </p>
          <div class="row-actions">
            <DeleteButton :path="`/schedule/delete?id=${row.id}`" :label="row.name" @deleted="onDeleted" />
          </div>
        </li>
      </ul>

      <EmptyState
        v-if="mobile && rows.length === 0 && !query.loading.value"
        title="这一天没有安排"
        hint="换个日期看看，或者新建一条；个人日程只对自己可见，组织日程按归属组和参与人可见。"
      />

    </PanelCard>

    <el-dialog
      v-model="createOpen"
      :fullscreen="mobile"
      width="min(680px, 94vw)"
      title="新建日程"
      :close-on-click-modal="false"
    >
      <el-form label-width="88px" size="small" class="schedule-form">
        <el-form-item label="名称">
          <el-input v-model="draft.name" maxlength="200" show-word-limit placeholder="例如 机械组周会" />
        </el-form-item>
        <el-form-item label="开始时间">
          <el-date-picker
            v-model="draft.startInput"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="选择开始时间"
            class="full"
          />
        </el-form-item>
        <el-form-item label="结束时间">
          <el-date-picker
            v-model="draft.endInput"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="可留空"
            class="full"
          />
        </el-form-item>
        <el-form-item label="全天">
          <el-switch v-model="draft.allDay" />
          <span class="t-micro muted hint">打开后列表只显示「全天」，不显示具体时段。</span>
        </el-form-item>
        <el-form-item label="类型">
          <el-input v-model="draft.kind" placeholder="自由填写，例如 例会 / 集训 / 评审" />
        </el-form-item>
        <el-form-item label="地点">
          <el-input v-model="draft.location" placeholder="例如 实验室" />
        </el-form-item>
        <el-form-item label="关联项目">
          <el-select v-model="draft.projectId" clearable placeholder="可不选" class="full">
            <el-option v-for="item in projectOptions" :key="item.id" :label="item.name" :value="item.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="归属组">
          <el-select v-model="draft.groupDeptIds" multiple collapse-tags placeholder="不选就是个人日程" class="full">
            <el-option v-for="item in deptOptions" :key="item.id" :label="item.name" :value="item.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="参与人">
          <el-select
            v-model="draft.participantIds"
            multiple
            filterable
            allow-create
            default-first-option
            placeholder="输入用户 ID 后回车"
            class="full"
          >
            <el-option v-for="item in draft.participantIds" :key="item" :label="`用户 ${item}`" :value="item" />
          </el-select>
          <span class="t-micro muted hint">还取不到成员名单（/foray/member/list 未接入），只能先填用户 ID。</span>
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="draft.description" type="textarea" :rows="2" placeholder="补充信息，可留空" />
        </el-form-item>
      </el-form>

      <section v-if="isOrgSchedule" class="preview">
        <p class="preview-title">发布预览 · 接收范围</p>
        <dl class="preview-grid">
          <dt>归属组</dt>
          <dd>{{ selectedGroupNames }}</dd>
          <dt>人数</dt>
          <dd>
            <span v-if="memberUnavailable" class="preview-pending">人数待确认</span>
            <span v-else-if="memberCount === null">人数待确认（疑似接口未接通）</span>
            <span v-else>{{ memberCount }} 人</span>
          </dd>
        </dl>
        <p class="t-micro muted">{{ MY_GROUP_NOTE }}</p>
        <PendingNotice
          v-if="memberUnavailable"
          title="人数来自 /foray/member/list，这个接口还没接通"
          :items="[
            'GET /foray/member/list?deptIds=155,158 → [{ userId, nickname, deptId, role }]',
            '可选：GET /foray/schedule/audience?scheduleId= → 把 groupDeptIds + participantUserIds 展开成名单',
            '可选：GET /foray/member/pick?role=member → 参与人选择器的候选'
          ]"
        />
        <p v-if="!viewer.canPublish.value" class="note-err">发布预览只对组长及以上开放；队员看到的将只有自己的日程。</p>
      </section>

      <p v-if="formError" class="note-err">{{ formError }}（已填内容保留，可直接重试）</p>
      <p class="t-micro muted">
        后端不支持重复规则，所以这里没有「重复」选项；需要的话要等
        <code>recurrenceRule</code> 字段与展开接口。
      </p>

      <template #footer>
        <el-button size="small" :disabled="submitting" @click="createOpen = false">取消</el-button>
        <el-button size="small" type="primary" :loading="submitting" :disabled="submitting" @click="submitCreate">
          {{ submitting ? "提交中…" : "创建日程" }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.date-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-2);
  margin-bottom: var(--sp-3);
}

.date-picker {
  width: 150px;
}

.timezone {
  margin-left: auto;
}

.countdown {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: var(--sp-2);
  padding: var(--sp-3);
  margin-bottom: var(--sp-3);
  border: 1px solid var(--c-hairline);
  border-radius: var(--radius-sm);
  background: var(--c-surface);
}

.countdown-label {
  font-size: var(--fs-13);
  color: var(--c-text-3);
}

.countdown-value {
  font-size: var(--fs-18);
  color: var(--c-primary-deep);
}

.cell-name {
  display: block;
  color: var(--c-ink);
}

.cell-sub {
  display: block;
  margin-top: 2px;
}

.schedule-cards {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  margin: 0;
  padding: 0;
  list-style: none;
}

.schedule-card {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  padding: var(--sp-3);
  border: 1px solid var(--c-hairline);
  border-radius: var(--radius-sm);
  background: var(--c-surface);
}

.schedule-card p {
  margin: 0;
}

.row-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-2);
}

.note-line {
  margin: var(--sp-3) 0 0;
}

.full {
  width: 100%;
}

.hint {
  margin-left: var(--sp-2);
}

.preview {
  margin-top: var(--sp-3);
  padding: var(--sp-3);
  border: 1px solid var(--c-primary-line);
  border-radius: var(--radius-sm);
  background: var(--c-primary-faint);
}

.preview-title {
  margin: 0 0 var(--sp-2);
  font-size: var(--fs-13);
  font-weight: 600;
  color: var(--c-text-2);
}

.preview-grid {
  display: grid;
  grid-template-columns: 64px 1fr;
  gap: var(--sp-1) var(--sp-3);
  margin: 0 0 var(--sp-2);
  font-size: var(--fs-13);
}

.preview-grid dt {
  color: var(--c-text-3);
}

.preview-grid dd {
  margin: 0;
  color: var(--c-text-2);
}

.preview-pending {
  color: var(--c-warn);
}

@media (max-width: 899px) {
  .date-picker,
  .full {
    width: 100%;
  }

  .timezone {
    margin-left: 0;
  }
}
</style>