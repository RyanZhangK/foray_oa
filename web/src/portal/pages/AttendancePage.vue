<script setup lang="ts">
import { computed, ref } from "vue";
import {
  dateArrayText,
  formatHours,
  formatStamp,
  forayPost,
  shiftDate,
  todayText,
  useForayQuery,
  WEEKDAY_TEXT,
  type AttendanceWeek,
  type PunchRow,
  type TeamWeek,
} from "../../shared/api/foray";

const weekAnchor = ref(todayText());
const notice = ref("");
const failure = ref("");
const busy = ref(false);

const open = useForayQuery<PunchRow | null>(() => "/attendance/open");
const myWeek = useForayQuery<AttendanceWeek>(() => `/attendance/my-week?week=${weekAnchor.value}`);
const teamWeek = useForayQuery<TeamWeek>(() => `/attendance/team-week?week=${weekAnchor.value}`);

const week = computed(() => myWeek.data.value);
const team = computed(() => (teamWeek.error.value ? null : teamWeek.data.value));
const punching = computed(() => !open.data.value || open.data.value.closed);

const progressRatio = computed(() => {
  const value = week.value;
  if (!value) return 0;
  const hours = Number(value.hours);
  const threshold = Number(value.threshold);
  if (!Number.isFinite(hours) || !Number.isFinite(threshold) || threshold <= 0) return 0;
  return Math.min(1, Math.max(0, hours / threshold));
});

function resetMessages(): void {
  notice.value = "";
  failure.value = "";
}

async function punch(kind: "check-in" | "check-out"): Promise<void> {
  if (busy.value) return;
  resetMessages();
  busy.value = true;
  try {
    await forayPost<PunchRow>(`/attendance/${kind}`, {});
    notice.value = kind === "check-in" ? "已签到，记得下班签退" : "已签退，本周时长已更新";
    await Promise.all([open.reload(), myWeek.reload(), teamWeek.reload()]);
  } catch (problem) {
    failure.value = problem instanceof Error ? problem.message : String(problem);
  } finally {
    busy.value = false;
  }
}

function shiftWeek(days: number): void {
  weekAnchor.value = shiftDate(weekAnchor.value, days);
  void myWeek.reload();
  void teamWeek.reload();
}

function backToThisWeek(): void {
  weekAnchor.value = todayText();
  void myWeek.reload();
  void teamWeek.reload();
}
</script>

<template>
  <section class="card">
    <div class="row" style="justify-content: space-between">
      <div class="row">
        <h2 class="module-title">打卡</h2>
        <el-tag type="info" effect="plain">{{ week ? `${dateArrayText(week.weekStart)} ~ ${dateArrayText(week.weekEnd)}` : "本周" }}</el-tag>
      </div>
      <span class="t-num att-clock">
        {{ open.data.value && !open.data.value.closed ? `已签到 ${formatStamp(open.data.value.checkInAt)}` : "当前未签到" }}
      </span>
    </div>

    <p v-if="notice" class="note-ok">{{ notice }}</p>
    <p v-if="failure" class="note-err">{{ failure }}</p>

    <div class="att-actions">
      <el-button type="primary" :disabled="busy || !punching" @click="punch('check-in')">签到</el-button>
      <el-button :disabled="busy || punching" @click="punch('check-out')">签退</el-button>
      <span class="t-micro att-hint">时刻取服务端当前时间；缺一端签到签退的那天计 0 小时并标异常，不支持事后补时长。</span>
    </div>

    <p v-if="myWeek.loading.value" class="t-sm">加载中…</p>
    <p v-else-if="myWeek.error.value" class="note-err">{{ myWeek.error.value }}</p>

    <template v-else-if="week">
      <div class="att-summary">
        <div class="kv">
          <span class="t-micro">本周时长</span>
          <strong class="t-num">{{ formatHours(week.hours) }}</strong>
        </div>
        <div class="kv">
          <span class="t-micro">阈值</span>
          <span class="t-num">{{ Number(week.threshold) }} h（需严格超过）</span>
        </div>
        <div class="kv">
          <span class="t-micro">达标</span>
          <el-tag :type="week.onLeave ? 'info' : week.ok ? 'success' : 'warning'" size="small" disable-transitions>
            {{ week.onLeave ? "整周请假，不参与判定" : week.ok ? "已达标" : "未达标" }}
          </el-tag>
        </div>
        <div class="kv">
          <span class="t-micro">异常天数</span>
          <el-tag :type="week.anomalyCount > 0 ? 'danger' : 'info'" size="small" disable-transitions>{{ week.anomalyCount }}</el-tag>
        </div>
        <div class="kv">
          <span class="t-micro">上周</span>
          <span class="t-num">{{ formatHours(week.lastWeekHours) }}</span>
          <el-tag :type="week.lastWeekOk ? 'success' : 'info'" size="small" effect="plain" disable-transitions>
            {{ week.lastWeekOk ? "达标" : "未达标" }}
          </el-tag>
        </div>
      </div>

      <el-progress
        :percentage="Math.round(progressRatio * 100)"
        :status="week.onLeave ? undefined : week.ok ? 'success' : 'warning'"
        :stroke-width="8"
        class="att-progress"
      />

      <el-table :data="week.days" row-key="weekday">
        <el-table-column label="日期" width="130">
          <template #default="{ row }"><span class="t-mono">{{ dateArrayText(row.day) }}</span></template>
        </el-table-column>
        <el-table-column label="星期" width="80">
          <template #default="{ row }">{{ WEEKDAY_TEXT[row.weekday] ?? `周${row.weekday}` }}</template>
        </el-table-column>
        <el-table-column label="状态" width="160">
          <template #default="{ row }">
            <span class="row" style="gap: 6px">
              <el-tag v-if="row.onLeave" type="info" size="small" disable-transitions>请假</el-tag>
              <el-tag v-if="row.abnormal" type="danger" size="small" disable-transitions>异常</el-tag>
              <el-tag v-if="row.openSessions > 0" type="warning" size="small" disable-transitions>未签退</el-tag>
            </span>
          </template>
        </el-table-column>
        <el-table-column label="签到 / 签退" min-width="200">
          <template #default="{ row }">
            <span class="t-micro">{{ row.firstCheckInAt ? `签到 ${formatStamp(row.firstCheckInAt)}` : "无签到" }}</span>
            <span class="t-micro" style="margin-left: 12px">{{ row.lastCheckOutAt ? `签退 ${formatStamp(row.lastCheckOutAt)}` : "无签退" }}</span>
          </template>
        </el-table-column>
        <el-table-column label="时长" width="100" align="right">
          <template #default="{ row }"><span class="t-num">{{ formatHours(row.hours) }}</span></template>
        </el-table-column>
      </el-table>
    </template>

    <div class="att-nav">
      <el-button-group>
        <el-button @click="shiftWeek(-7)">上一周</el-button>
        <el-button @click="backToThisWeek">本周</el-button>
        <el-button @click="shiftWeek(7)">下一周</el-button>
      </el-button-group>
    </div>
  </section>

  <section class="card att-team">
    <div class="row">
      <h2 class="module-title">本组本周</h2>
      <el-tag type="info" size="small" effect="plain">组长视角</el-tag>
    </div>

    <p v-if="teamWeek.loading.value" class="t-sm">加载中…</p>
    <p v-else-if="teamWeek.error.value" class="t-micro">这一块只有组长能看：{{ teamWeek.error.value }}</p>
    <el-empty v-else-if="!team || team.members.length === 0" description="本组本周还没有考勤记录" :image-size="80" />

    <el-table v-else :data="team.members" row-key="userId">
      <el-table-column label="成员" width="160">
        <template #default="{ row }"><span class="t-mono">#{{ row.userId }}</span></template>
      </el-table-column>
      <el-table-column label="状态" width="200">
        <template #default="{ row }">
          <span class="row" style="gap: 6px">
            <el-tag :type="row.ok ? 'success' : row.onLeave ? 'info' : 'warning'" size="small" disable-transitions>
              {{ row.onLeave ? "整周请假" : row.ok ? "达标" : "未达标" }}
            </el-tag>
            <el-tag v-if="row.anomalyCount > 0" type="danger" size="small" disable-transitions>异常 {{ row.anomalyCount }} 天</el-tag>
          </span>
        </template>
      </el-table-column>
      <el-table-column label="时长" width="100" align="right">
        <template #default="{ row }"><span class="t-num">{{ formatHours(row.hours) }}</span></template>
      </el-table-column>
    </el-table>
  </section>
</template>

<style scoped>
.module-title {
  font-size: var(--fs-18);
  font-weight: 700;
  color: var(--c-ink);
}
.att-clock {
  color: var(--c-text-2);
}
.att-actions {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
  margin-bottom: var(--sp-3);
}
.att-hint {
  color: var(--c-text-3);
  line-height: 1.6;
}
.att-summary {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-4);
  margin-bottom: var(--sp-2);
}
.att-progress {
  margin-bottom: var(--sp-3);
}
.att-nav {
  margin-top: var(--sp-3);
}
.att-team {
  margin-top: var(--sp-3);
}
</style>