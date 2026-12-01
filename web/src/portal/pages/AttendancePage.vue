<script setup lang="ts">
import { ElMessage } from "element-plus";
import { computed, onMounted, ref, watch } from "vue";

import {
  dateArrayText,
  forayGet,
  forayPost,
  formatHours,
  formatStamp,
  shiftDate,
  useForayQuery,
  WEEKDAY_TEXT,
  type AttendanceDay,
  type AttendanceWeek,
  type PunchRow,
  type TeamWeek
} from "../../shared/api/foray";
import EmptyState from "../../shared/ui/EmptyState.vue";
import PanelCard from "../../shared/ui/PanelCard.vue";
import AttendanceDayDrawer from "../../shared/ui/biz/AttendanceDayDrawer.vue";
import HeatmapGrid from "../../shared/ui/biz/HeatmapGrid.vue";
import PendingNotice from "../../shared/ui/biz/PendingNotice.vue";
import RankBoard from "../../shared/ui/biz/RankBoard.vue";
import {
  asArray,
  errText,
  normalizeHeatCell,
  normalizeHeatmapPayload,
  normalizeRankRow,
  type HeatCell,
  type HeatWeek,
  type LeaveRow,
  type RankPayload,
  type RankRow
} from "../../shared/ui/biz/models";
import { useMobile } from "../../shared/ui/biz/useMobile";
import { toDeptOptions, useViewer } from "../../shared/ui/biz/useViewer";

/**
 * 考勤页：打卡 + 热力图 + 周视图 + 排行榜。
 *
 * 边界（也是契约测试守着的几条）：
 * 1. 打卡时刻只能服务端取：请求体固定 `{}`，页面不传任何时间；
 * 2. 达标/异常/请假都是后端判定，页面只显示 `week.ok`、`day.abnormal`、`day.onLeave`；
 * 3. 热力图颜色只是工时档位的视觉分桶，状态另用角标与斜纹表达，图例里写清楚；
 * 4. 排行榜口径（排序规则、可见范围）由接口的 rule/scope 给，页面不自算名次。
 */

const { mobile } = useMobile();
const viewer = useViewer();

const today = new Date();
const thisMonday = mondayOf(today);

function addDays(base: Date, days: number): Date {
  const copy = new Date(base.getFullYear(), base.getMonth(), base.getDate());
  copy.setDate(copy.getDate() + days);
  return copy;
}

function iso(date: Date): string {
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, "0");
  const day = String(date.getDate()).padStart(2, "0");
  return `${year}-${month}-${day}`;
}

function mondayOf(date: Date): Date {
  const copy = new Date(date.getFullYear(), date.getMonth(), date.getDate());
  const offset = (copy.getDay() + 6) % 7;
  copy.setDate(copy.getDate() - offset);
  return copy;
}

// --- 打卡 -----------------------------------------------------------------

const openQuery = useForayQuery<PunchRow | null>(() => "/attendance/open");
const punchBusy = ref(false);
const punchError = ref("");

const isPunchedIn = computed(() => openQuery.data.value !== null);

const punchStateText = computed(() => {
  const row = openQuery.data.value;
  if (!row) return openQuery.loading.value ? "正在读取打卡状态…" : "当前不在岗，可以签到";
  return `已在岗：签到于 ${formatStamp(row.checkInAt)}`;
});

async function punch(kind: "check-in" | "check-out"): Promise<void> {
  if (punchBusy.value) return;
  punchBusy.value = true;
  punchError.value = "";
  try {
    await forayPost<PunchRow>(`/attendance/${kind}`, {});
    ElMessage.success(kind === "check-in" ? "签到成功" : "签退成功");
    await openQuery.reload();
    await weekQuery.reload();
  } catch (caught) {
    punchError.value = errText(caught);
  } finally {
    punchBusy.value = false;
  }
}

// --- 周视图（本人） -------------------------------------------------------

const weekStart = ref(iso(thisMonday));

const weekQuery = useForayQuery<AttendanceWeek>(() => `/attendance/my-week?week=${weekStart.value}`);

const week = computed(() => weekQuery.data.value);

function shiftWeek(days: number): void {
  weekStart.value = shiftDate(weekStart.value, days);
}

function goThisWeek(): void {
  weekStart.value = iso(mondayOf(new Date()));
}

function sessionsText(day: AttendanceDay): string {
  const spans = day.spans ?? [];
  const parts: string[] = [];
  for (let cursor = 0; cursor < spans.length; cursor += 2) {
    const start = formatStamp(Number(spans[cursor]));
    const end = cursor + 1 < spans.length ? formatStamp(Number(spans[cursor + 1])) : "未签退";
    parts.push(`${start} → ${end}`);
  }
  return parts.length > 0 ? parts.join("；") : "—";
}

function dayStatusText(day: AttendanceDay): string {
  if (day.onLeave) return "请假";
  if (day.abnormal) return "异常（缺一端打卡）";
  if ((day.spans ?? []).length === 0) return "未打卡";
  return "正常";
}

function dayStatusType(day: AttendanceDay): "success" | "warning" | "info" {
  if (day.onLeave) return "info";
  if (day.abnormal) return "warning";
  if ((day.spans ?? []).length === 0) return "info";
  return "success";
}

// --- 热力图 ---------------------------------------------------------------

type Period = "12w" | "26w" | "year";
const period = ref<Period>("12w");

const PERIODS: { value: Period; label: string }[] = [
  { value: "12w", label: "近 12 周" },
  { value: "26w", label: "近 26 周" },
  { value: "year", label: "本年" }
];

const weekList = computed<string[]>(() => {
  const list: string[] = [];
  if (period.value === "year") {
    let cursor = mondayOf(new Date(today.getFullYear(), 0, 1));
    while (cursor <= thisMonday) {
      list.push(iso(cursor));
      cursor = addDays(cursor, 7);
    }
    if (list.length === 0) list.push(iso(thisMonday));
    return list;
  }
  const count = period.value === "12w" ? 12 : 26;
  for (let index = count - 1; index >= 0; index -= 1) {
    list.push(iso(addDays(thisMonday, -7 * index)));
  }
  return list;
});

const rangeFrom = computed(() => weekList.value[0] ?? iso(thisMonday));
const rangeTo = computed(() => {
  const last = weekList.value[weekList.value.length - 1];
  return last ? iso(addDays(new Date(`${last}T00:00:00`), 6)) : iso(today);
});

const rangeLabel = computed(() => `${rangeFrom.value} → ${rangeTo.value}`);

const heatLoading = ref(false);
const heatError = ref("");
const heatSource = ref<"api" | "fallback" | "none">("none");
const heatWeeks = ref<HeatWeek[]>([]);
const dayIndex = ref<Map<string, AttendanceDay>>(new Map());

/** 工时档位（视觉分桶，不是业务判定）：0 无数据 / 1 ≤2h / 2 ≤4h / 3 ≤6h / 4 >6h。 */
function heatLevel(hours: number | null): number {
  if (hours === null || !Number.isFinite(hours) || hours <= 0) return 0;
  if (hours <= 2) return 1;
  if (hours <= 4) return 2;
  if (hours <= 6) return 3;
  return 4;
}

function cellFromDay(date: string, day: AttendanceDay): HeatCell {
  const rawHours = day.hours === "" || day.hours === null ? null : Number(day.hours);
  const hours = rawHours === null || Number.isNaN(rawHours) ? null : rawHours;
  const hasSpan = Array.isArray(day.spans) && day.spans.length > 0;
  return {
    date,
    inRange: true,
    hours,
    level: heatLevel(hours),
    onLeave: Boolean(day.onLeave),
    abnormal: Boolean(day.abnormal),
    missing: !hasSpan && !day.onLeave,
    firstIn: day.firstCheckInAt,
    lastOut: day.lastCheckOutAt,
    dutyUserIds: day.dutyUserIds ?? []
  };
}

function buildWeeks(cells: HeatCell[], weeks: string[]): HeatWeek[] {
  const byDate = new Map(cells.map((cell) => [cell.date, cell]));
  return weeks.map((start) => {
    const list: HeatCell[] = [];
    for (let index = 0; index < 7; index += 1) {
      const date = iso(addDays(new Date(`${start}T00:00:00`), index));
      list.push(
        byDate.get(date) ?? {
          date,
          inRange: true,
          hours: null,
          level: 0,
          onLeave: false,
          abnormal: false,
          missing: false,
          firstIn: null,
          lastOut: null,
          dutyUserIds: []
        }
      );
    }
    return { start, cells: list };
  });
}

function parseHeatPayload(raw: unknown): HeatCell[] {
  if (!raw) return [];
  // 正式形状（ForayAttendanceHeatmapRespVO）优先；数组 / list / cells 只是兼容早期草案。
  const canonical = normalizeHeatmapPayload(raw);
  if (canonical.length > 0) return canonical;
  const list = Array.isArray(raw)
    ? raw
    : asArray<Record<string, unknown>>(
        (raw as Record<string, unknown>).days ??
          (raw as Record<string, unknown>).list ??
          (raw as Record<string, unknown>).cells
      );
  return (list as unknown[])
    .map((item) => (item && typeof item === "object" ? normalizeHeatCell(item as Record<string, unknown>) : null))
    .filter((cell): cell is HeatCell => cell !== null);
}

async function mapLimit<T, R>(items: T[], limit: number, task: (item: T) => Promise<R>): Promise<R[]> {
  const results: R[] = new Array(items.length);
  let cursor = 0;
  const workers = new Array(Math.min(limit, items.length)).fill(null).map(async () => {
    for (;;) {
      const index = cursor;
      cursor += 1;
      if (index >= items.length) return;
      results[index] = await task(items[index] as T);
    }
  });
  await Promise.all(workers);
  return results;
}

/**
 * 热力图接口不给签到签退时段与值日（只有 hours/ok/onLeave/anomaly/sessions/duty），
 * 而 tooltip 与单日抽屉都要时段，所以这里按周补拉 `my-week` 并建成日期索引。
 */
async function loadWeekIndex(weeks: string[]): Promise<Map<string, AttendanceDay>> {
  const results = await mapLimit(weeks, 6, async (week) => {
    try {
      return await forayGet<AttendanceWeek>(`/attendance/my-week?week=${week}`);
    } catch {
      return null;
    }
  });
  const index = new Map<string, AttendanceDay>();
  for (const week of results) {
    if (!week) continue;
    for (const day of week.days ?? []) {
      const date = dateArrayText(day.day);
      if (date === "—") continue;
      index.set(date, day);
    }
  }
  return index;
}

function mergeWeekInfo(cell: HeatCell, index: Map<string, AttendanceDay>): HeatCell {
  const hours = cell.hours;
  const day = index.get(cell.date);
  return {
    ...cell,
    level: heatLevel(hours),
    firstIn: cell.firstIn ?? day?.firstCheckInAt ?? null,
    lastOut: cell.lastOut ?? day?.lastCheckOutAt ?? null,
    dutyUserIds: cell.dutyUserIds.length > 0 ? cell.dutyUserIds : day?.dutyUserIds ?? []
  };
}

async function loadHeat(): Promise<void> {
  heatLoading.value = true;
  heatError.value = "";
  const weeks = weekList.value;
  const weekIndex = await loadWeekIndex(weeks);
  try {
    const raw = await forayGet<unknown>(
      `/attendance/heatmap?from=${rangeFrom.value}&to=${rangeTo.value}&userId=${viewer.userId.value ?? ""}`
    );
    const cells = parseHeatPayload(raw);
    if (cells.length === 0) throw new Error("热力图接口没有返回数据");
    heatSource.value = "api";
    heatWeeks.value = buildWeeks(cells.map((cell) => mergeWeekInfo(cell, weekIndex)), weeks);
    dayIndex.value = weekIndex;
  } catch (caught) {
    await loadHeatFallback(weeks, weekIndex, caught);
  } finally {
    heatLoading.value = false;
  }
}

/** `/attendance/heatmap` 还没上线时的兜底：只用 `my-week` 拼格子；两边都没数据就老实报错。 */
async function loadHeatFallback(
  weeks: string[],
  weekIndex: Map<string, AttendanceDay>,
  caught: unknown
): Promise<void> {
  if (weekIndex.size === 0) {
    heatSource.value = "none";
    heatError.value = `热力图接口未接通，按周兜底也没取到数据：${errText(caught)}`;
    heatWeeks.value = [];
    dayIndex.value = new Map();
    return;
  }
  const cells: HeatCell[] = [];
  for (const [date, day] of weekIndex.entries()) {
    cells.push(cellFromDay(date, day));
  }
  heatSource.value = "fallback";
  heatWeeks.value = buildWeeks(cells, weeks);
  dayIndex.value = weekIndex;
}

// --- 单日明细抽屉 ---------------------------------------------------------

const dayOpen = ref(false);
const dayLabel = ref("");
const dayDetail = ref<AttendanceDay | null>(null);
const dayLeaves = ref<LeaveRow[]>([]);

function syntheticDay(cell: HeatCell): AttendanceDay {
  const parts = cell.date.split("-").map(Number);
  const year = parts[0] ?? 1970;
  const month = parts[1] ?? 1;
  const day = parts[2] ?? 1;
  const weekday = ((new Date(year, month - 1, day).getDay() + 6) % 7) + 1;
  const shaped = {
    day: parts,
    weekday,
    hours: cell.hours === null ? "0" : String(cell.hours),
    spans: [] as (string | number)[],
    closedSessions: 0,
    openSessions: 0,
    onLeave: cell.onLeave,
    abnormal: cell.abnormal,
    dutyUserIds: cell.dutyUserIds
  } as unknown as AttendanceDay;
  shaped.firstCheckInAt = cell.firstIn;
  shaped.lastCheckOutAt = cell.lastOut;
  return shaped;
}

function normalizeLeaves(raw: unknown): LeaveRow[] {
  return asArray<Record<string, unknown>>(raw).map((item) => ({
    id: typeof item.id === "number" ? item.id : null,
    userId: typeof item.userId === "number" ? item.userId : null,
    leaveDate: Array.isArray(item.leaveDate) ? (item.leaveDate as number[]) : [],
    kind: typeof item.kind === "number" ? item.kind : null,
    reason: typeof item.reason === "string" ? item.reason : null
  }));
}

async function openDay(cell: HeatCell): Promise<void> {
  dayLabel.value = cell.date;
  dayDetail.value = dayIndex.value.get(cell.date) ?? syntheticDay(cell);
  dayLeaves.value = [];
  dayOpen.value = true;
  const begin = cell.date;
  const end = iso(addDays(new Date(`${cell.date}T00:00:00`), 1));
  try {
    const raw = await forayGet<unknown>(`/attendance/leave/my-list?beginDate=${begin}&endDate=${end}`);
    dayLeaves.value = normalizeLeaves(raw);
  } catch {
    dayLeaves.value = [];
  }
}

// --- 排行榜 ---------------------------------------------------------------

const deptsQuery = useForayQuery<Record<string, number>>(() => "/me/depts", { immediate: false });
const deptOptions = computed(() => toDeptOptions(deptsQuery.data.value));
const rankDeptId = ref<number | undefined>(undefined);

const rankQuery = useForayQuery<unknown>(
  () =>
    `/attendance/rank?from=${rangeFrom.value}&to=${rangeTo.value}${
      rankDeptId.value === undefined ? "" : `&deptId=${rankDeptId.value}`
    }`
);

const rankRows = computed<RankRow[]>(() => {
  const raw = rankQuery.data.value;
  if (!raw) return [];
  if (Array.isArray(raw)) {
    return (raw as Record<string, unknown>[]).map((item, index) => normalizeRankRow(item, index));
  }
  const payload = raw as Partial<RankPayload> & Record<string, unknown>;
  const list = asArray<Record<string, unknown>>(payload.list ?? payload.rows);
  return list.map((item, index) => normalizeRankRow(item, index));
});

const rankRule = computed<string | null>(() => {
  const raw = rankQuery.data.value;
  if (!raw || Array.isArray(raw)) return null;
  const value = (raw as Record<string, unknown>).rule;
  return typeof value === "string" ? value : null;
});

const rankScope = computed<string | null>(() => {
  const raw = rankQuery.data.value;
  if (!raw || Array.isArray(raw)) return null;
  const value = (raw as Record<string, unknown>).scope;
  return typeof value === "string" ? value : null;
});

// --- 本组周视图（组长及以上） ---------------------------------------------

const teamQuery = useForayQuery<TeamWeek>(() => `/attendance/team-week?week=${weekStart.value}`, {
  immediate: false
});

const teamMembers = computed(() => teamQuery.data.value?.members ?? []);

watch(
  () => [viewer.isLead.value, weekStart.value] as const,
  () => {
    if (!viewer.isLead.value) return;
    void teamQuery.reload();
  },
  { immediate: true }
);

watch(period, () => {
  void loadHeat();
  void rankQuery.reload();
});

watch(rankDeptId, () => {
  void rankQuery.reload();
});

onMounted(() => {
  void loadHeat();
  void deptsQuery.reload();
});

const heatOwnerText = computed(() => {
  const id = viewer.userId.value;
  return id === null ? "本人（用户编号待接通）" : `本人（#${id}）`;
});
</script>

<template>
  <div class="page-stack">
    <PanelCard eyebrow="ATTENDANCE / 考勤" tag="04" title="打卡与工时">
      <template #extra>
        <el-tag size="small" effect="plain">{{ punchStateText }}</el-tag>
      </template>

      <p class="t-sm muted lead">上下班各打一次卡，工时与异常由系统结算。</p>

      <div class="punch-bar">
        <el-button
          size="small"
          type="primary"
          :disabled="punchBusy || isPunchedIn"
          :loading="punchBusy && !isPunchedIn"
          @click="punch('check-in')"
        >
          签到
        </el-button>
        <el-button
          size="small"
          :disabled="punchBusy || !isPunchedIn"
          :loading="punchBusy && isPunchedIn"
          @click="punch('check-out')"
        >
          签退
        </el-button>
        <span v-if="openQuery.error.value" class="t-micro muted">打卡状态没取到：{{ openQuery.error.value }}</span>
      </div>

      <p v-if="punchError" class="note-err">{{ punchError }}</p>

      <div class="week-bar">
        <el-button size="small" @click="shiftWeek(-7)">上一周</el-button>
        <span class="t-mono week-label">{{ week ? dateArrayText(week.weekStart) : weekStart }}</span>
        <el-button size="small" @click="shiftWeek(7)">下一周</el-button>
        <el-button size="small" @click="goThisWeek">本周</el-button>
        <span v-if="week" class="t-micro muted">
          本周合计 {{ formatHours(week.hours) }} · 请假 {{ week.leaveDays }} 天 · 异常 {{ week.anomalyCount }} 次
        </span>
      </div>

      <p v-if="weekQuery.error.value" class="note-err">周视图没取到：{{ weekQuery.error.value }}</p>

      <el-alert
        v-if="week && !week.ok"
        class="week-alert"
        type="info"
        :closable="false"
        title="本周还没达到周工时基准：达标与否由服务端判定，这里只负责显示"
      />

      <el-table
        v-if="!mobile"
        v-loading="weekQuery.loading.value"
        :data="week ? week.days : []"
        size="small"
        row-key="weekday"
      >
        <el-table-column label="日期" width="150">
          <template #default="{ row }">
            <span class="t-mono">{{ dateArrayText(row.day) }}</span>
            <span class="t-micro muted"> {{ WEEKDAY_TEXT[row.weekday] || "" }}</span>
          </template>
        </el-table-column>
        <el-table-column label="工时" width="90">
          <template #default="{ row }">{{ formatHours(row.hours) }}</template>
        </el-table-column>
        <el-table-column label="签到 → 签退" min-width="220">
          <template #default="{ row }">{{ sessionsText(row) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="150">
          <template #default="{ row }">
            <el-tag size="small" :type="dayStatusType(row)" effect="plain">{{ dayStatusText(row) }}</el-tag>
          </template>
        </el-table-column>
        <template #empty>
          <EmptyState title="这一周没有考勤记录" hint="换一周看看；当天的签到签退记录会由服务端结算成工时。" />
        </template>
      </el-table>

      <ul v-else-if="week && week.days.length > 0" class="day-cards">
        <li v-for="day in week.days" :key="day.weekday" class="day-card">
          <div class="row-between">
            <span class="t-mono">{{ dateArrayText(day.day) }} {{ WEEKDAY_TEXT[day.weekday] || "" }}</span>
            <el-tag size="small" :type="dayStatusType(day)" effect="plain">{{ dayStatusText(day) }}</el-tag>
          </div>
          <p class="t-micro muted">{{ formatHours(day.hours) }} · {{ sessionsText(day) }}</p>
        </li>
      </ul>
    </PanelCard>

    <PanelCard eyebrow="HEATMAP / 热力图" tag="—" :title="`工时热力图 · ${heatOwnerText}`">
      <template #extra>
        <el-radio-group v-model="period" size="small">
          <el-radio-button v-for="item in PERIODS" :key="item.value" :value="item.value">{{ item.label }}</el-radio-button>
        </el-radio-group>
      </template>

      <p class="t-sm muted lead">
        {{ rangeLabel }} · 每列一周；斜纹=请假，空心=缺卡，右上角「!」=异常。
      </p>

      <el-alert
        v-if="heatSource === 'fallback'"
        class="heat-alert"
        type="info"
        :closable="false"
        show-icon
        title="热力图接口还没接通，当前按周聚合 /attendance/my-week 得到格子"
      >
        颜色按工时档位分桶（≤2h / ≤4h / ≤6h / >6h），异常与请假仍取后端字段。
      </el-alert>

      <el-alert
        v-if="heatError"
        class="heat-alert"
        type="warning"
        :closable="false"
        show-icon
        :title="heatError"
      />

      <HeatmapGrid v-loading="heatLoading" :weeks="heatWeeks" :range-label="rangeLabel" @pick="openDay" />

      <PendingNotice
        v-if="heatSource !== 'api'"
        class="heat-pending"
        title="要让热力图走正式接口，后端还需要"
        :items="[
          'GET /foray/attendance/heatmap?from=&to=&userId= → [{ date, hours, onLeave, abnormal, missing, spans, dutyUserIds }]',
          '异常与请假的判定字段（不要只给 hours，前端推断会和结算口径冲突）',
          '团队视角需要同一个接口支持 deptId 参数'
        ]"
      />
    </PanelCard>

    <PanelCard eyebrow="RANK / 排行榜" tag="—" title="工时排行榜">
      <template #extra>
        <el-select v-model="rankDeptId" size="small" clearable placeholder="全部可见组" class="rank-dept">
          <el-option v-for="item in deptOptions" :key="item.id" :label="item.name" :value="item.id" />
        </el-select>
      </template>

      <p class="t-sm muted lead">统计周期 {{ rangeLabel }}</p>

      <RankBoard
        :rows="rankRows"
        :rule="rankRule"
        :scope="rankScope"
        :range-label="rangeLabel"
        :loading="rankQuery.loading.value"
        :error="rankQuery.error.value"
      />
    </PanelCard>

    <PanelCard v-if="viewer.isLead.value" eyebrow="TEAM / 本组" tag="—" title="本组本周工时">
      <p class="t-sm muted lead">只有组长及以上可见</p>

      <p v-if="teamQuery.error.value" class="t-sm muted">本组周视图没取到：{{ teamQuery.error.value }}</p>

      <el-table
        v-if="!mobile"
        v-loading="teamQuery.loading.value"
        :data="teamMembers"
        size="small"
        row-key="userId"
      >
        <el-table-column label="成员" width="110">
          <template #default="{ row }">#{{ row.userId }}</template>
        </el-table-column>
        <el-table-column label="本周工时" width="110">
          <template #default="{ row }">{{ formatHours(row.hours) }}</template>
        </el-table-column>
        <el-table-column label="达标" width="90">
          <template #default="{ row }">
            <el-tag size="small" :type="row.ok ? 'success' : 'info'" effect="plain">{{ row.ok ? "达标" : "未达标" }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="请假天数" width="100">
          <template #default="{ row }">{{ row.leaveDays }}</template>
        </el-table-column>
        <el-table-column label="异常次数" width="100">
          <template #default="{ row }">{{ row.anomalyCount }}</template>
        </el-table-column>
        <el-table-column label="上周工时" width="110">
          <template #default="{ row }">{{ formatHours(row.lastWeekHours) }}</template>
        </el-table-column>
        <template #empty>
          <EmptyState title="这一周本组没有记录" hint="换一周看看；组员的周工时由服务端按周结算。" />
        </template>
      </el-table>

      <ul v-else-if="teamMembers.length > 0" class="day-cards">
        <li v-for="member in teamMembers" :key="member.userId" class="day-card">
          <div class="row-between">
            <span>#{{ member.userId }}</span>
            <el-tag size="small" :type="member.ok ? 'success' : 'info'" effect="plain">
              {{ member.ok ? "达标" : "未达标" }}
            </el-tag>
          </div>
          <p class="t-micro muted">
            {{ formatHours(member.hours) }} · 请假 {{ member.leaveDays }} 天 · 异常 {{ member.anomalyCount }} 次
          </p>
        </li>
      </ul>
    </PanelCard>

    <p v-else class="t-micro muted">本组周视图只对组长及以上开放；队员账号看到的只有自己的数据。</p>

    <AttendanceDayDrawer
      v-model="dayOpen"
      :day="dayDetail"
      :date-label="dayLabel"
      :leaves="dayLeaves"
    />
  </div>
</template>

<style scoped>
.lead {
  margin: 0 0 var(--sp-3);
  line-height: 1.7;
}

.punch-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-2);
  margin-bottom: var(--sp-3);
}

.week-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-2);
  margin: var(--sp-3) 0;
}

.week-label {
  font-size: var(--fs-13);
  color: var(--c-text-2);
}

.week-alert,
.heat-alert {
  margin-bottom: var(--sp-3);
}

.heat-pending {
  margin-top: var(--sp-3);
}

.rank-dept {
  width: 130px;
}

.day-cards {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  margin: 0;
  padding: 0;
  list-style: none;
}

.day-card {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  padding: var(--sp-3);
  border: 1px solid var(--c-hairline);
  border-radius: var(--radius-sm);
  background: var(--c-surface);
}

.day-card p {
  margin: 0;
}

@media (max-width: 899px) {
  .rank-dept {
    width: 100%;
  }
}
</style>