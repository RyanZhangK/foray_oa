<script setup lang="ts">
/**
 * 01 总览：把「项目 / 事项 / 采购 / 考勤」四块数一遍。
 *
 * 口径全部由后端 `/foray/overview/summary` 算好，页面只负责排版：
 * - 完成率是整数四舍五入，后端已按 `(done*200+n)//(2*n)` 算，前端不再二次取整；
 * - 「已完成」永远指验收通过（accept_result=1），不是勾选，所以这里不出现「已勾选」措辞；
 * - 可见范围由数据权限决定：全量可见时 `allGroups=true`，组员拿到自己的部门集合。
 */
import { computed } from "vue";
import {
  formatAmount,
  formatPercent,
  useForayQuery,
  type OverviewResp,
} from "../../shared/api/foray";

const { data, error, loading, reload } = useForayQuery<OverviewResp>(() => "/overview/summary");

/** 可见范围文案：全量可见与按组可见是两种完全不同的口径，必须在页面上说清。 */
const scopeText = computed(() => {
  if (!data.value) return "";
  return data.value.allGroups ? "全组可见" : `仅本组（${data.value.visibleDeptIds?.join(" / ") ?? "—"}）`;
});

const attendanceNote = computed(() => {
  const block = data.value?.attendance;
  if (!block) return "";
  if (block.settledMembers === 0) return "本周尚未结算，周结算任务在周一 00:00 触发";
  if (block.settledMembers === block.onLeaveMembers) return "本周全员请假，达标率不参与判定";
  return `已结算 ${block.settledMembers} 人，请假 ${block.onLeaveMembers} 人`;
});
</script>

<template>
  <section class="card" v-loading="loading">
    <div class="module-head">
      <span class="module-tag">OVERVIEW</span>
      <span class="t-sm">{{ scopeText }}</span>
      <span class="spacer"></span>
      <button class="btn ghost sm" type="button" @click="reload">刷新</button>
    </div>

    <div class="module-body">
      <p v-if="error" class="note-err">接口不可用：{{ error }}</p>

      <div v-else-if="data" class="ov-grid">
        <article class="ov-tile">
          <p class="t-micro">PROJECTS</p>
          <p class="ov-no t-num">{{ data.projects.total }}</p>
          <div class="kv">
            <span>进行中</span><b class="t-num">{{ data.projects.inProgress }}</b>
            <span>筹备中</span><b class="t-num">{{ data.projects.preparing }}</b>
            <span>已结束</span><b class="t-num">{{ data.projects.finished }}</b>
            <span>已归档</span><b class="t-num">{{ data.projects.archived }}</b>
          </div>
        </article>

        <article class="ov-tile">
          <p class="t-micro">TASKS</p>
          <p class="ov-no t-num">{{ data.tasks.total }}</p>
          <div class="kv">
            <span>进行中</span><b class="t-num">{{ data.tasks.inProgress }}</b>
            <span>受阻</span><b class="t-num">{{ data.tasks.blocked }}</b>
            <span>已完成</span><b class="t-num">{{ data.tasks.done }}</b>
            <span>已取消</span><b class="t-num">{{ data.tasks.cancelled }}</b>
          </div>
          <div class="progress-row">
            <div class="progress"><i :style="{ width: `${data.tasks.completionRate}%` }"></i></div>
            <b class="n">{{ formatPercent(data.tasks.completionRate) }}</b>
          </div>
          <p class="t-micro ov-alert">
            逾期 {{ data.tasks.overdue }} · 临期 {{ data.tasks.dueSoon }}
          </p>
        </article>

        <article class="ov-tile">
          <p class="t-micro">PROCUREMENT</p>
          <p class="ov-no t-num">{{ data.procurement.total }}</p>
          <div class="kv">
            <span>待批复</span><b class="t-num">{{ data.procurement.pendingApproval }}</b>
            <span>已批复</span><b class="t-num">{{ data.procurement.approved }}</b>
            <span>已采购</span><b class="t-num">{{ data.procurement.purchased }}</b>
            <span>合计金额</span><b class="t-num">{{ formatAmount(data.procurement.totalAmount) }}</b>
          </div>
        </article>

        <article class="ov-tile">
          <p class="t-micro">ATTENDANCE</p>
          <p class="ov-no t-num">{{ formatPercent(data.attendance.okRate) }}</p>
          <div class="kv">
            <span>已结算</span><b class="t-num">{{ data.attendance.settledMembers }}</b>
            <span>达标</span><b class="t-num">{{ data.attendance.okMembers }}</b>
            <span>请假</span><b class="t-num">{{ data.attendance.onLeaveMembers }}</b>
            <span>异常打卡</span><b class="t-num">{{ data.attendance.anomalyMembers }}</b>
          </div>
          <p class="t-micro ov-alert">{{ attendanceNote }}</p>
        </article>
      </div>

      <p v-if="data" class="t-micro">口径：已完成 = 验收通过；临期 = 距截止 72h 内；金额按单价 × 数量重算</p>
    </div>
  </section>
</template>

<style scoped>
.ov-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: var(--sp-3);
}

/* 零圆角、1px 分割线：与 components.css 的 .module 同一套语言 */
.ov-tile {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  padding: var(--sp-3);
  border: var(--bd-1) solid var(--c-divider);
  background: var(--c-white);
  min-width: 0;
}

.ov-no {
  font: 700 var(--fs-2xl) / 1 var(--f-num);
  color: var(--c-ink);
}

.ov-alert {
  color: var(--c-text-3);
  margin-top: auto;
}

.kv b {
  font-family: var(--f-num);
}

@media (max-width: 900px) {
  .ov-grid {
    grid-template-columns: 1fr;
  }
}
</style>