<script setup lang="ts">
import { computed } from "vue";

import { formatHours, formatStamp, WEEKDAY_TEXT, type AttendanceDay } from "../../api/foray";
import type { LeaveRow } from "./models";

/**
 * 单日明细抽屉。
 *
 * <p>时段、工时、异常判定全部来自 `/attendance/my-week`（或 `team-week`）的行，
 * 前端只做分段展示：这里没有、也不提供改时长的入口。
 */
const props = defineProps<{
  modelValue: boolean;
  day: AttendanceDay | null;
  dateLabel: string;
  leaves: LeaveRow[];
}>();

const emit = defineEmits<{ "update:modelValue": [boolean] }>();

const open = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit("update:modelValue", value)
});

const weekdayText = computed(() => {
  const weekday = props.day?.weekday;
  return weekday ? WEEKDAY_TEXT[weekday] || "" : "";
});

/** `spans` 是一串时间戳，相邻两个算一段；奇数个说明最后一段还没签退。 */
const sessions = computed(() => {
  const spans = props.day?.spans ?? [];
  const result: { index: number; start: number; end: number | null }[] = [];
  let index = 1;
  for (let cursor = 0; cursor < spans.length; cursor += 2) {
    const start = Number(spans[cursor]);
    const next = cursor + 1 < spans.length ? Number(spans[cursor + 1]) : null;
    if (!Number.isFinite(start)) continue;
    result.push({ index, start, end: next !== null && Number.isFinite(next) ? next : null });
    index += 1;
  }
  return result;
});

const dayLeaves = computed(() =>
  props.leaves.filter((row) => {
    if (!row.leaveDate || row.leaveDate.length !== 3) return false;
    const [year, month, day] = row.leaveDate;
    const text = `${year}-${String(month).padStart(2, "0")}-${String(day).padStart(2, "0")}`;
    return text === props.dateLabel;
  })
);

const leaveKindText: Record<number, string> = {
  1: "事假",
  2: "病假",
  3: "调休",
  4: "年假"
};
</script>

<template>
  <el-drawer v-model="open" :size="'min(480px, 92vw)'" title="单日明细" :append-to-body="true">
    <div v-if="day" class="day-body">
      <div class="row-between">
        <span class="t-name">{{ dateLabel }} {{ weekdayText }}</span>
        <span class="t-num">工时 {{ formatHours(day.hours) }}</span>
      </div>

      <div class="day-tags">
        <el-tag v-if="day.onLeave" type="info" size="small" effect="plain">请假</el-tag>
        <el-tag v-if="day.abnormal" type="danger" size="small" effect="plain">异常</el-tag>
        <el-tag v-if="day.openSessions > 0" type="warning" size="small" effect="plain">
          有 {{ day.openSessions }} 段未签退
        </el-tag>
        <el-tag v-if="!day.onLeave && !day.abnormal && day.closedSessions === 0" type="info" size="small" effect="plain">
          没有打卡记录
        </el-tag>
      </div>

      <p class="t-sm muted">
        签到 {{ day.firstCheckInAt ? formatStamp(day.firstCheckInAt) : "—" }} · 签退
        {{ day.lastCheckOutAt ? formatStamp(day.lastCheckOutAt) : "—" }}
      </p>

      <div class="day-section">
        <p class="day-section-title">时段</p>
        <p v-if="sessions.length === 0" class="t-sm muted">这一天没有签到记录。</p>
        <ul v-else class="day-sessions">
          <li v-for="session in sessions" :key="session.index" class="day-session">
            <span class="t-micro muted">第 {{ session.index }} 段</span>
            <span>{{ formatStamp(session.start) }} — {{ session.end ? formatStamp(session.end) : "未签退" }}</span>
          </li>
        </ul>
      </div>

      <div v-if="day.abnormal" class="day-section">
        <p class="day-section-title">异常说明</p>
        <p class="t-sm">后端把当天标记为异常（签到或签退缺一端）。更细的异常原因字段还没接通，
          具体原因请按打卡记录核对。</p>
      </div>

      <div class="day-section">
        <p class="day-section-title">请假记录</p>
        <p v-if="dayLeaves.length === 0" class="t-sm muted">这一天没有请假记录。</p>
        <ul v-else class="day-sessions">
          <li v-for="(row, index) in dayLeaves" :key="row.id ?? index" class="day-session">
            <span class="t-micro muted">{{ row.kind ? leaveKindText[row.kind] || `类型 ${row.kind}` : "请假" }}</span>
            <span>{{ row.reason || "没有填写事由" }}</span>
          </li>
        </ul>
      </div>

      <div v-if="day.dutyUserIds.length > 0" class="day-section">
        <p class="day-section-title">值日</p>
        <p class="t-sm">{{ day.dutyUserIds.map((id) => `#${id}`).join("、") }}</p>
      </div>

      <p class="t-micro muted">工时、异常判定均由服务端结算；这里不提供改时长的入口。</p>
    </div>
    <p v-else class="t-sm muted">还没有选中某一天。</p>
  </el-drawer>
</template>

<style scoped>
.day-body {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}

.day-tags {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-1);
}

.day-section {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  padding-top: var(--sp-2);
  border-top: 1px solid var(--c-divider);
}

.day-section-title {
  margin: 0;
  font-size: var(--fs-13);
  font-weight: 600;
  color: var(--c-text-2);
}

.day-sessions {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  margin: 0;
  padding: 0;
  list-style: none;
}

.day-session {
  display: flex;
  gap: var(--sp-2);
  font-size: var(--fs-13);
}

:deep(.el-drawer__body) {
  padding: var(--sp-4) var(--sp-4) var(--sp-6);
}

:deep(.el-drawer__header) {
  margin-bottom: 0;
  padding: var(--sp-4);
}
</style>