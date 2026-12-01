<script setup lang="ts">
import { computed } from "vue";

import { formatHours, formatStamp, WEEKDAY_TEXT } from "../../api/foray";
import { HEAT_LEGEND, type HeatCell, type HeatWeek } from "./models";

/**
 * GitHub 风格考勤热力图：每周一列、7 行（周一..周日），纯 CSS grid。
 *
 * <p>状态不能只靠颜色：异常打 `!` 角标、请假铺斜纹、应当出勤却没打卡用空心描边，
 * 图例和 tooltip 文本里同样写明，色弱/打印场景也能读出区别。
 */
const props = defineProps<{
  weeks: HeatWeek[];
  rangeLabel?: string;
}>();

const emit = defineEmits<{ pick: [cell: HeatCell] }>();

const WEEK_DAYS = [1, 2, 3, 4, 5, 6, 7].map((weekday) => ({
  weekday,
  short: (WEEKDAY_TEXT[weekday] || "").replace("周", "")
}));

const totalCells = computed(() => props.weeks.reduce((sum, week) => sum + week.cells.length, 0));

function cellLabel(cell: HeatCell): string {
  const parts = [cell.date];
  parts.push(cell.hours === null ? "工时为 —" : `工时 ${formatHours(cell.hours)}`);
  if (cell.onLeave) parts.push("请假");
  if (cell.abnormal) parts.push("异常");
  if (cell.missing) parts.push("无打卡记录");
  return parts.join("，");
}

function tipTitle(cell: HeatCell): string {
  const weekday = new Date(`${cell.date}T00:00:00`).getDay();
  const text = WEEKDAY_TEXT[weekday === 0 ? 7 : weekday] || "";
  return `${cell.date} ${text}`;
}

function cellClass(cell: HeatCell): string[] {
  return [
    "heat-cell",
    `lv-${cell.level}`,
    cell.onLeave ? "is-leave" : "",
    cell.abnormal ? "is-abnormal" : "",
    cell.missing ? "is-missing" : ""
  ].filter(Boolean);
}
</script>

<template>
  <div class="heat">
    <div class="heat-head row-between">
      <span class="t-sm muted">{{ rangeLabel || "统计区间由页面给出" }}</span>
      <span class="t-micro muted">共 {{ totalCells }} 天 · 全部时间为北京时间（Asia/Shanghai）</span>
    </div>

    <div class="heat-scroll">
      <div class="heat-weekdays" aria-hidden="true">
        <span v-for="day in WEEK_DAYS" :key="day.weekday">{{ day.short }}</span>
      </div>

      <div class="heat-grid" role="group" aria-label="考勤热力图，按周排列">
        <template v-for="week in weeks" :key="week.start">
          <template v-for="(cell, cellIndex) in week.cells" :key="cell.date || `${week.start}-${cellIndex}`">
            <span v-if="!cell.inRange" class="heat-void" aria-hidden="true"></span>
            <el-tooltip
              v-else
              :trigger="['hover', 'focus']"
              placement="top"
              :show-after="120"
            >
              <template #content>
                <div class="heat-tip">
                  <p class="heat-tip-title">{{ tipTitle(cell) }}</p>
                  <p>工时：{{ cell.hours === null ? "—" : formatHours(cell.hours) }}</p>
                  <p>
                    签到 {{ cell.firstIn ? formatStamp(cell.firstIn) : "—" }} · 签退
                    {{ cell.lastOut ? formatStamp(cell.lastOut) : "—" }}
                  </p>
                  <p v-if="cell.onLeave" class="heat-tip-mark">请假（斜纹标记）</p>
                  <p v-if="cell.abnormal" class="heat-tip-mark">异常：签到或签退缺一端（! 标记）</p>
                  <p v-if="cell.missing" class="heat-tip-mark">没有打卡记录（空心描边）</p>
                  <p v-if="cell.dutyUserIds.length" class="heat-tip-mark">
                    值日：{{ cell.dutyUserIds.map((id) => `#${id}`).join("、") }}
                  </p>
                </div>
              </template>
              <button
                type="button"
                :class="cellClass(cell)"
                :aria-label="cellLabel(cell)"
                @click="emit('pick', cell)"
              ></button>
            </el-tooltip>
          </template>
        </template>
      </div>
    </div>

    <div class="heat-legend">
      <span class="legend-label">工时档位</span>
      <span v-for="item in HEAT_LEGEND" :key="item.level" class="legend-item">
        <span class="legend-swatch" :class="`lv-${item.level}`"></span>
        <span class="t-micro">{{ item.label }}</span>
      </span>
      <span class="legend-sep" aria-hidden="true"></span>
      <span class="legend-item">
        <span class="legend-swatch lv-2 is-abnormal"></span>
        <span class="t-micro">! 异常</span>
      </span>
      <span class="legend-item">
        <span class="legend-swatch lv-0 is-leave"></span>
        <span class="t-micro">斜纹 = 请假</span>
      </span>
      <span class="legend-item">
        <span class="legend-swatch lv-0 is-missing"></span>
        <span class="t-micro">空心 = 无打卡</span>
      </span>
    </div>
  </div>
</template>

<style scoped>
.heat {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}

.heat-scroll {
  display: flex;
  gap: var(--sp-2);
  overflow-x: auto;
  padding-bottom: var(--sp-1);
}

.heat-weekdays {
  display: grid;
  flex: 0 0 auto;
  grid-template-rows: repeat(7, var(--sp-3));
  gap: var(--sp-1);
  font-size: var(--fs-10);
  line-height: var(--sp-3);
  color: var(--c-text-4);
}

.heat-grid {
  display: grid;
  flex: 0 0 auto;
  grid-auto-flow: column;
  grid-auto-columns: var(--sp-3);
  grid-template-rows: repeat(7, var(--sp-3));
  gap: var(--sp-1);
}

.heat-cell,
.heat-void,
.legend-swatch {
  width: var(--sp-3);
  height: var(--sp-3);
  border-radius: var(--radius-xs);
  background-color: var(--c-hover);
}

.heat-void {
  background-color: transparent;
}

.heat-cell {
  position: relative;
  padding: 0;
  border: none;
  cursor: pointer;
}

.heat-cell:focus-visible {
  outline: 2px solid var(--c-primary-text);
  outline-offset: 1px;
}

.heat-cell:hover {
  box-shadow: 0 0 0 1px var(--c-primary-text);
}

/* 五档：无数据 → 满 */
.lv-0 {
  background-color: var(--c-hover);
}

.lv-1 {
  background-color: var(--c-primary-soft);
}

.lv-2 {
  background-color: var(--c-primary-line);
}

.lv-3 {
  background-color: var(--c-primary);
}

.lv-4 {
  background-color: var(--c-primary-deep);
}

/* 请假：斜纹叠加在档位底色上 */
.is-leave {
  background-image: repeating-linear-gradient(
    135deg,
    transparent 0 2px,
    var(--c-warn-line) 2px var(--sp-1)
  );
}

/* 无打卡：空心描边 */
.is-missing {
  box-shadow: inset 0 0 0 1px var(--c-warn);
}

/* 异常：右上角 `!` 角标（文字提示，不只靠颜色） */
.is-abnormal::after {
  position: absolute;
  top: calc(-1 * var(--sp-1));
  right: calc(-1 * var(--sp-1));
  content: "!";
  font-size: var(--fs-10);
  font-weight: 700;
  line-height: 1;
  color: var(--c-danger);
  background: var(--c-white);
  border-radius: 50%;
  padding: 1px;
}

.heat-tip p {
  margin: 0;
  font-size: var(--fs-12);
  line-height: 1.6;
}

.heat-tip-title {
  font-weight: 600;
}

.heat-tip-mark {
  color: var(--c-warn);
}

.heat-legend {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-11);
  color: var(--c-text-3);
}

.legend-label {
  font-weight: 600;
  color: var(--c-text-2);
}

.legend-item {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-1);
}

.legend-swatch {
  display: inline-block;
  position: relative;
}

.legend-sep {
  width: 1px;
  height: var(--sp-3);
  background: var(--c-divider);
}
</style>