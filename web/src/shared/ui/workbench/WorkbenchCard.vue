<script setup lang="ts">
/**
 * 卡片外壳：编号 + 名称 + 状态点 + 刷新 + 「查看全部」+ 页脚时间。
 *
 * 状态四态都在这一个骨架里表达（加载骨架 / 失败 inline + 重试 / 空态 / 正常），
 * 卡片内容只写 body 的 slot，避免 13 张卡各写一套 loading/error。
 */
import EmptyState from "../EmptyState.vue";
import "./workbench.css";

withDefaults(
  defineProps<{
    /** W01~W13，同时显示在 eyebrow 上。 */
    id: string;
    name: string;
    href?: string;
    state?: "loading" | "ready" | "empty" | "error";
    errorText?: string;
    emptyTitle?: string;
    emptyHint?: string;
    loadingText?: string;
    /** 卡片壳的语义色条：逾期/异常=late，临期/待处理=soon。 */
    tone?: "plain" | "late" | "soon";
    badge?: string;
    badgeTone?: "plain" | "danger" | "warn" | "ok";
    /** 数据截至时间（由后端 sampledAt 得来），不传就不显示。 */
    updatedAt?: string;
    refreshing?: boolean;
  }>(),
  {
    href: "",
    state: "ready",
    errorText: "",
    emptyTitle: "暂无数据",
    emptyHint: "",
    loadingText: "正在读取…",
    tone: "plain",
    badge: "",
    badgeTone: "plain",
    updatedAt: "",
    refreshing: false,
  },
);

const emit = defineEmits<{ (event: "retry"): void; (event: "refresh"): void }>();
</script>

<template>
  <article
    class="card panel wb-card"
    :class="tone === 'late' ? 'is-late' : tone === 'soon' ? 'is-soon' : ''"
    :aria-label="`${id} ${name}`"
  >
    <header class="module-head">
      <p class="module-eyebrow">{{ id }}</p>
      <h3 class="module-title">{{ name }}</h3>
      <span v-if="badge" class="wb-chip" :class="`is-${badgeTone}`">{{ badge }}</span>
      <div class="wb-head-actions">
        <button
          type="button"
          class="wb-icon-btn"
          :disabled="refreshing || state === 'loading'"
          :aria-label="`刷新${name}`"
          @click="emit('refresh')"
        >
          刷新
        </button>
      </div>
    </header>

    <div class="module-body panel-body wb-body">
      <template v-if="state === 'loading'">
        <div class="wb-skel" aria-hidden="true"><span></span><span></span><span></span></div>
        <p class="t-sm">{{ loadingText }}</p>
      </template>

      <div v-else-if="state === 'error'" class="wb-inline">
        <span>{{ errorText || "读取失败" }}</span>
        <button type="button" class="wb-link wb-icon-btn" @click="emit('retry')">重试</button>
      </div>

      <EmptyState v-else-if="state === 'empty'" :title="emptyTitle" :hint="emptyHint">
        <slot name="empty-action" />
      </EmptyState>

      <slot v-else></slot>
    </div>

    <footer v-if="updatedAt || href" class="wb-foot">
      <span class="t-sm">{{ updatedAt }}</span>
      <a v-if="href" class="wb-link" :href="`#${href}`">查看全部</a>
    </footer>
  </article>
</template>