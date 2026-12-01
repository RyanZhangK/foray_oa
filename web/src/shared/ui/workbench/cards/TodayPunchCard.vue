<script setup lang="ts">
/**
 * W05 考勤打卡：今天签到/签退状态。
 *
 * /attendance/open 在未签到时返回 data:null，所以「还没有数据」和「今天没签到」
 * 必须靠 loaded 区分，否则会把加载中画成空态。
 */
import { computed } from "vue";
import type { AttendanceWeek, PunchRow } from "../../../api/foray";
import WorkbenchCard from "../WorkbenchCard.vue";
import { stamp } from "../helpers";

const props = defineProps<{
  punch: PunchRow | null;
  week: AttendanceWeek | null;
  loaded: boolean;
  loading: boolean;
  error: string;
}>();
defineEmits<{ (event: "retry"): void }>();

const state = computed(() => {
  if (props.error) return "error";
  if (!props.loaded || (props.loading && !props.loaded)) return "loading";
  return props.punch ? "ready" : "empty";
});

const checkIn = computed(() => stamp(props.punch?.checkInAt));
const checkOut = computed(() => (props.punch?.checkOutAt ? stamp(props.punch.checkOutAt) : "未签退"));
const today = computed(() => {
  const now = new Date();
  return (
    (props.week?.days ?? []).find(
      (day) =>
        day.day[0] === now.getFullYear() && day.day[1] === now.getMonth() + 1 && day.day[2] === now.getDate(),
    ) ?? null
  );
});
</script>

<template>
  <WorkbenchCard
    id="W05"
    name="考勤打卡"
    href="/attendance"
    :state="state"
    :error-text="error"
    :badge="punch ? (punch.closed ? '已签退' : '已签入') : ''"
    :badge-tone="punch && !punch.closed ? 'warn' : 'ok'"
    :tone="today?.abnormal ? 'late' : 'plain'"
    loading-text="正在读取今日打卡…"
    empty-title="今天还没有签到"
    empty-hint="到考勤页签到后，这里会显示签到时间；缺一端打卡会被后端记为异常。"
    @retry="$emit('retry')"
  >
    <div class="wb-hero">
      <span class="wb-hero__value">{{ checkIn }}</span>
      <span class="wb-hero__unit">签入</span>
    </div>
    <p class="t-sm">签退：{{ checkOut }}</p>
    <div class="wb-tags">
      <span v-if="today?.onLeave" class="wb-chip is-plain">今天请假</span>
      <span v-if="today?.abnormal" class="wb-chip is-danger">今天缺卡</span>
      <span v-if="week" class="wb-chip is-plain">本周出勤 {{ week.days.filter((day) => Number(day.hours) > 0).length }} 天</span>
    </div>
    <template #empty-action>
      <a class="wb-link" href="#/attendance">去考勤页打卡</a>
    </template>
  </WorkbenchCard>
</template>