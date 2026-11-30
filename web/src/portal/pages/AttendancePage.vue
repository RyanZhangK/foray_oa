<script setup lang="ts">
/**
 * 考勤打卡页（plan.md §7 第 4 条拍板的那张「轻量打卡页」）。
 *
 * 三条后端口径决定了这一页只能这么写：
 * 1. 时刻取服务端当前时间，页面不传时间——传了就等于允许改打卡时间，考勤就没意义了；
 * 2. 缺签到或缺签退的那天计 0 小时并标异常，**不允许手工补时长**（阶段 3 拍板「严格」），
 *    所以这里没有任何「修正时长」的入口，只把异常标出来；
 * 3. 达标判定是「严格大于 30h」，恰好 30h 不算 —— 判定一律读后端 ok 字段，页面不自己比。
 *
 * 签到/签退按钮的状态来自 /attendance/open：已有未签退会话时签到按钮禁用，
 * 没有未闭合会话时签退按钮禁用。这样用户不会点了才看到「已有未签退的会话」的报错。
 */
import { computed, ref } from "vue";
import {
  dateArrayText,
  formatStamp,
  forayPost,
  formatHours,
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
const myWeek = useForayQuery<AttendanceWeek>(
  () => `/attendance/my-week?week=${weekAnchor.value}`,
);
const teamWeek = useForayQuery<TeamWeek>(
  () => `/attendance/team-week?week=${weekAnchor.value}`,
);

const week = computed(() => myWeek.data.value);
const team = computed(() => (teamWeek.error.value ? null : teamWeek.data.value));
const punching = computed(() => !open.data.value || open.data.value.closed);

/** 本周进度：用后端给的 hours / threshold，不在前端重算百分比口径。 */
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
    // 直接展示后端 msg（如「已有未签退的会话」），不自己编文案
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
    <div class="module-head">
      <span class="module-tag">打卡</span>
      <span class="t-sm">
        {{ week ? `${dateArrayText(week.weekStart)} ~ ${dateArrayText(week.weekEnd)}` : "本周" }}
      </span>
      <span class="t-num att-clock">{{ open.data.value && !open.data.value.closed
        ? `已签到 ${formatStamp(open.data.value.checkInAt)}`
        : "当前未签到" }}</span>
    </div>

    <div class="module-body">
      <p v-if="notice" class="note-ok">{{ notice }}</p>
      <p v-if="failure" class="note-err">{{ failure }}</p>

      <div class="att-actions">
        <button class="btn att-btn" type="button" :disabled="busy || !punching" @click="punch('check-in')">
          签到
        </button>
        <button class="btn sec att-btn" type="button" :disabled="busy || punching" @click="punch('check-out')">
          签退
        </button>
        <span class="t-micro att-hint">
          时刻取服务端当前时间；缺一端签到签退的那天计 0 小时并标异常，不支持事后补时长。
        </span>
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
            <span class="badge" :class="week.ok ? 'ok' : week.onLeave ? 'neutral' : 'warn'">
              {{ week.onLeave ? "整周请假，不参与判定" : week.ok ? "已达标" : "未达标" }}
            </span>
          </div>
          <div class="kv">
            <span class="t-micro">异常天数</span>
            <span class="badge" :class="week.anomalyCount > 0 ? 'danger' : 'neutral'">
              {{ week.anomalyCount }}
            </span>
          </div>
          <div class="kv">
            <span class="t-micro">上周</span>
            <span class="t-num">{{ formatHours(week.lastWeekHours) }}</span>
            <span class="badge" :class="week.lastWeekOk ? 'ok' : 'neutral'">
              {{ week.lastWeekOk ? "达标" : "未达标" }}
            </span>
          </div>
        </div>

        <div class="progress att-progress"><i :style="{ width: `${Math.round(progressRatio * 100)}%` }"></i></div>

        <div class="att-week">
          <article
            v-for="day in week.days"
            :key="dateArrayText(day.day)"
            class="task-row"
            :class="{ 'is-late': day.abnormal }"
          >
            <div class="row-main">
              <span class="t-mono att-day">{{ dateArrayText(day.day) }}</span>
              <span class="t-micro">{{ WEEKDAY_TEXT[day.weekday] ?? `周${day.weekday}` }}</span>
              <span v-if="day.onLeave" class="badge neutral">请假</span>
              <span v-if="day.abnormal" class="badge danger">异常</span>
              <span v-if="day.openSessions > 0" class="badge warn">未签退</span>
            </div>
            <div class="row-side">
              <span class="t-micro">
                {{ day.firstCheckInAt ? `签到 ${formatStamp(day.firstCheckInAt)}` : "无签到" }}
              </span>
              <span class="t-micro">
                {{ day.lastCheckOutAt ? `签退 ${formatStamp(day.lastCheckOutAt)}` : "无签退" }}
              </span>
              <span class="t-num">{{ formatHours(day.hours) }}</span>
            </div>
          </article>
        </div>
      </template>

      <div class="att-nav">
        <button class="btn sec" type="button" @click="shiftWeek(-7)">上一周</button>
        <button class="btn sec" type="button" @click="backToThisWeek">本周</button>
        <button class="btn sec" type="button" @click="shiftWeek(7)">下一周</button>
      </div>
    </div>
  </section>

  <section class="card att-team">
    <div class="module-head">
      <span class="module-tag">本组本周</span>
      <span class="t-sm">组长视角；队员调用会被后端拒绝（跨组返回 1100009001）</span>
    </div>
    <div class="module-body">
      <p v-if="teamWeek.loading.value" class="t-sm">加载中…</p>
      <p v-else-if="teamWeek.error.value" class="t-micro">这一块只有组长能看：{{ teamWeek.error.value }}</p>
      <p v-else-if="!team || team.members.length === 0" class="t-sm">本组本周还没有考勤记录。</p>

      <div v-else class="att-week">
        <article v-for="member in team.members" :key="member.userId" class="task-row">
          <div class="row-main">
            <span class="t-mono att-day">#{{ member.userId }}</span>
            <span class="badge" :class="member.ok ? 'ok' : member.onLeave ? 'neutral' : 'warn'">
              {{ member.onLeave ? "整周请假" : member.ok ? "达标" : "未达标" }}
            </span>
            <span v-if="member.anomalyCount > 0" class="badge danger">异常 {{ member.anomalyCount }} 天</span>
          </div>
          <div class="row-side">
            <span class="t-num">{{ formatHours(member.hours) }}</span>
          </div>
        </article>
      </div>
    </div>
  </section>
</template>

<style scoped>
/* 异常日左条：沿用 components.css 里 task-row::before 的同一根 3px 竖条 */
:deep(.task-row.is-late)::before { transform: scaleY(1); background: var(--c-danger); }

.att-clock { margin-left: auto; color: var(--c-text-2); }
.att-actions {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
  margin-bottom: var(--sp-3);
}
.att-btn { min-height: 44px; min-width: 96px; } /* 手机上要能盲点 */
.att-hint { color: var(--c-text-3); line-height: 1.6; }
.att-summary {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-4);
  margin-bottom: var(--sp-2);
}
.att-progress { margin-bottom: var(--sp-3); }
.att-week { display: grid; gap: var(--sp-2); }
.att-day { color: var(--c-text-3); }
.att-nav { display: flex; gap: var(--sp-2); margin-top: var(--sp-3); }
.att-team { margin-top: var(--sp-3); }
</style>