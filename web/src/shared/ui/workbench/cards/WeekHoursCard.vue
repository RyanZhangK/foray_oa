<script setup lang="ts">
/**
 * W04 本周工时：本周工时/阈值的唯一展示点。
 *
 * hours 由页面用 formatHours(...) 统一格式化后传入（金额/工时的格式化只能有一处）；
 * 阈值、达标判定、请假与结算状态全部来自 /attendance/my-week，前端不重算。
 */
import { computed } from "vue";
import type { AttendanceWeek } from "../../../api/foray";
import WorkbenchCard from "../WorkbenchCard.vue";
import { cardState } from "../helpers";

const props = defineProps<{
  hours: string;
  week: AttendanceWeek | null;
  weekLoading: boolean;
  weekError: string;
  updatedAt: string;
}>();
defineEmits<{ (event: "retry"): void }>();

const state = computed(() => {
  if (props.weekError) return "error";
  if (props.weekLoading && !props.week) return "loading";
  if (!props.week) return "empty";
  return "ready";
});

const threshold = computed(() => (props.week ? `${props.week.threshold} h` : "—"));
const okText = computed(() => {
  if (!props.week) return "";
  return props.week.ok ? "已达标" : "未达标";
});
const dots = computed(() =>
  (props.week?.days ?? []).map((day) => {
    if (day.onLeave) return "is-leave";
    if (day.abnormal) return "is-late";
    return Number(day.hours) > 0 ? "is-ok" : "";
  }),
);
const rangeText = computed(() => {
  if (!props.week) return "";
  return `${props.week.weekStart.join("-")} ~ ${props.week.weekEnd.join("-")}`;
});
</script>

<template>
  <WorkbenchCard
    id="W04"
    name="本周工时"
    href="/attendance"
    :state="state"
    :error-text="weekError"
    :badge="week ? okText : ''"
    :badge-tone="week?.ok ? 'ok' : 'warn'"
    :updated-at="updatedAt"
    loading-text="正在读取本周工时…"
    empty-title="本周还没有工时记录"
    empty-hint="签到签退后按后端口径累计；没有打卡就不显示数字，避免把 0 当成已结算。"
    @retry="$emit('retry')"
  >
    <div class="wb-hero">
      <span class="wb-hero__value">{{ hours }}</span>
      <span class="wb-hero__unit">/ 阈值 {{ threshold }}</span>
    </div>
    <p class="t-sm">{{ rangeText }}</p>
    <div class="wb-tags">
      <span class="wb-chip" :class="week?.ok ? 'is-ok' : 'is-warn'">{{ okText }}</span>
      <span v-if="week?.onLeave" class="wb-chip is-plain">请假 {{ week.leaveDays }} 天</span>
      <span v-if="week && week.anomalyCount > 0" class="wb-chip is-danger">缺卡 {{ week.anomalyCount }} 天</span>
      <span v-if="week" class="wb-chip is-plain">{{ week.settledHours ? "已结算" : "未结算" }}</span>
    </div>
    <div class="wb-dots" aria-hidden="true">
      <span v-for="(dot, index) in dots" :key="index" class="wb-dot" :class="dot"></span>
    </div>
  </WorkbenchCard>
</template>