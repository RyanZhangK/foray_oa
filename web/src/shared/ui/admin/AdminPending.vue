<script setup lang="ts">
/**
 * 「待接入」统一块：说清缺什么、为什么缺、接通后长什么样。
 *
 * 为什么单独抽出来：五个分区里有四个半都在等后端接口。如果每处各写一段红字，
 * 口径迟早会漂（有的说「请稍后重试」、有的说「功能开发中」）。这里强制三件套：
 * 缺哪个接口 → 它的语义 → 接通后这里变成什么。没有这三条就不算说明。
 *
 * 不给按钮：接口不存在时任何「点击重试」都只会再拿一次 404，那是在用假按钮
 * 掩盖后端缺口。
 */
import type { PendingApi } from "./api";

withDefaults(
  defineProps<{
    title: string;
    /** 一句话说明「这一块为什么现在是空的」 */
    description?: string;
    apis: PendingApi[];
    /** 接通后的形态：写清楚界面上会出现什么，而不是「敬请期待」 */
    ready?: string;
    /** warning = 功能未接通（已知缺口）；error = 阻断型（例如整块无接口、无权访问） */
    tone?: "warning" | "error";
  }>(),
  { description: "", ready: "", tone: "warning" },
);
</script>

<template>
  <section class="pending">
    <el-alert :type="tone" :closable="false" show-icon :title="title" :description="description" />

    <ul class="pending-list">
      <li v-for="api in apis" :key="`${api.method} ${api.path}`" class="pending-item">
        <p class="pending-sig">
          <span class="pending-method" :data-method="api.method">{{ api.method }}</span>
          <code class="pending-path">{{ api.path }}</code>
        </p>
        <p class="t-sm pending-semantics">{{ api.semantics }}</p>
        <p v-if="api.params" class="t-sub">入参：{{ api.params }}</p>
        <p v-if="api.permission" class="t-sub">前置：{{ api.permission }}</p>
      </li>
    </ul>

    <p v-if="ready" class="t-sm pending-ready">接通后：{{ ready }}</p>
  </section>
</template>

<style scoped>
.pending {
  display: grid;
  gap: var(--sp-3);
}

.pending-list {
  display: grid;
  gap: var(--sp-2);
  margin: 0;
  padding: 0;
  list-style: none;
}

.pending-item {
  padding: var(--sp-3) var(--sp-4);
  background: var(--c-surface);
  border: 1px solid var(--c-hidden);
  border-radius: var(--radius);
}

.pending-sig {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  margin: 0 0 var(--sp-1);
  flex-wrap: wrap;
}

/* 方法标签靠宽度差区分，不靠四种颜色：GET/PUT 同色不同字已经够读。 */
.pending-method {
  font-family: var(--f-mono);
  font-size: var(--fs-10);
  letter-spacing: 0.06em;
  padding: 0 var(--sp-1);
  border-radius: var(--radius-xs);
  color: var(--c-primary-ink);
  background: var(--c-primary-fill);
}

.pending-method[data-method="DELETE"] {
  background: var(--c-danger-line);
  color: var(--c-danger);
}

.pending-path {
  font-family: var(--f-mono);
  font-size: var(--fs-12);
  color: var(--c-ink-2);
  word-break: break-all;
}

.pending-semantics {
  margin: 0;
  line-height: 1.7;
}

.pending-ready {
  margin: 0;
  line-height: 1.7;
}
</style>