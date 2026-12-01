<script setup lang="ts">
/**
 * 日程「终端同步状态」说明块。
 *
 * <p>后端目前没有推送和回执能力，所以页面上的同步状态一律渲染成「待接入」，
 * 这里把五种状态枚举和缺的接口写清楚，避免有人把枚举当真实状态读。
 */
const STATUS_TEXT = ["待发送", "发送中", "已送达", "部分失败", "失败"];

const NEEDED = [
  "GET /foray/schedule/sync-status?scheduleId= 返回当前同步状态（五种枚举之一）与最近一次推送时间",
  "POST /foray/schedule/push 手动触发一次推送（幂等，返回任务编号）",
  "送达回执表：scheduleId + 终端 + 推送时间 + 回执时间 + 结果",
  "失败原因字段：失败时返回可读原因，前端才能做四级提示"
];
</script>

<template>
  <el-alert type="info" :closable="false" show-icon class="sync-note">
    <template #title>
      <span class="sync-title">终端同步状态：后端还没有推送能力</span>
    </template>
    <p class="sync-line">
      状态枚举按设计预留：{{ STATUS_TEXT.join(" / ") }}。接口接通前，列表里的同步列一律显示
      <el-tag size="small" type="info" effect="plain">待接入</el-tag>
      ，不会出现未经回执确认的「已送达」。
    </p>
    <ul class="sync-list">
      <li v-for="item in NEEDED" :key="item">{{ item }}</li>
    </ul>
    <p class="sync-line">
      重复规则（每天/每周/自定义 RRULE）后端同样未支持，所以新建表单不提供重复选项，
      需要 <code>recurrenceRule</code> 字段与展开接口
      <code>GET /foray/schedule/expand?from=&amp;to=</code> 之后再补。
    </p>
  </el-alert>
</template>

<style scoped>
.sync-title {
  font-size: var(--fs-13);
  font-weight: 600;
}

.sync-line {
  margin: var(--sp-1) 0 0;
  font-size: var(--fs-12);
  line-height: 1.7;
  color: var(--c-text-2);
}

.sync-list {
  margin: var(--sp-1) 0 0;
  padding-left: var(--sp-4);
  font-size: var(--fs-12);
  line-height: 1.7;
  color: var(--c-text-3);
}
</style>