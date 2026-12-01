/**
 * 卡片注册表：编号 → 组件。
 *
 * 用静态 import 而不是异步组件，是因为工作台只有 13 张卡、单文件 gzip 里占很小，
 * 而异步组件会带来首屏占位抖动，反而不利于「打开即见」。新增卡片时两张清单
 * （cards.ts 的 CARDS 与这里的表）都要补，registry 测试会同时检查两边。
 */
import type { Component } from "vue";
import MyTodoCard from "./cards/MyTodoCard.vue";
import OverdueCard from "./cards/OverdueCard.vue";
import NextDueCard from "./cards/NextDueCard.vue";
import WeekHoursCard from "./cards/WeekHoursCard.vue";
import TodayPunchCard from "./cards/TodayPunchCard.vue";
import PendingProcurementCard from "./cards/PendingProcurementCard.vue";
import ProcurementProgressCard from "./cards/ProcurementProgressCard.vue";
import UpcomingScheduleCard from "./cards/UpcomingScheduleCard.vue";
import MilestoneCard from "./cards/MilestoneCard.vue";
import NoticeCard from "./cards/NoticeCard.vue";
import DataQualityCard from "./cards/DataQualityCard.vue";
import TeamOverviewCard from "./cards/TeamOverviewCard.vue";
import MyProjectsCard from "./cards/MyProjectsCard.vue";

const COMPONENTS: Record<string, Component> = {
  W01: MyTodoCard,
  W02: OverdueCard,
  W03: NextDueCard,
  W04: WeekHoursCard,
  W05: TodayPunchCard,
  W06: PendingProcurementCard,
  W07: ProcurementProgressCard,
  W08: UpcomingScheduleCard,
  W09: MilestoneCard,
  W10: NoticeCard,
  W11: DataQualityCard,
  W12: TeamOverviewCard,
  W13: MyProjectsCard,
};

export function cardComponent(id: string): Component | null {
  return COMPONENTS[id] ?? null;
}