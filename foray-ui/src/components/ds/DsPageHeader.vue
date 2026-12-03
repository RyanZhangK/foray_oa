<script setup lang="ts">
/**
 * DsPageHeader —— 页面标题区
 *
 * 规则：sentence case 标题（衬线 17px，≤12 字）+ 一句话说明（12px 次要色，讲"这页能干嘛"而不是复述标题）
 *       + 右侧操作区。标题与说明都左对齐，和下方 Bento/表格共用同一条 24px 轴线。
 *
 * 不给数字 KPI 位置：页头不是仪表盘，指标请放 Bento 格或 DsMetric。
 */
withDefaults(
  defineProps<{
    title: string
    description?: string
    /** 标题右侧的小字（时间段、范围），11px 弱字 */
    eyebrow?: string
    /** 说明下方的提示行（例如"已退休账号只能查看…"） */
    notice?: string
  }>(),
  { description: '', eyebrow: '', notice: '' },
)
</script>

<template>
  <header class="page-head">
    <div class="page-head__main">
      <div class="page-head__title-row">
        <h1 class="page-head__title">{{ title }}</h1>
        <span v-if="eyebrow" class="page-head__eyebrow">{{ eyebrow }}</span>
      </div>
      <p v-if="description" class="page-head__desc">{{ description }}</p>
      <p v-if="notice" class="page-head__notice">{{ notice }}</p>
      <slot name="below" />
    </div>
    <div v-if="$slots.actions" class="page-head__actions">
      <slot name="actions" />
    </div>
  </header>
</template>

<style scoped lang="scss">
.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  padding-bottom: var(--space-5);
  margin-bottom: var(--space-5);
  border-bottom: 1px solid var(--color-line);
}

/* 标题区先让位：操作区（分段/按钮）永远完整可见，说明文字跟着收窄 */
.page-head__main {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.page-head__title-row {
  display: flex;
  align-items: baseline;
  gap: var(--space-3);
  min-width: 0;
}

.page-head__title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  line-height: var(--line-height-tight);
  letter-spacing: var(--letter-spacing-tight);
  color: var(--color-fg);
  white-space: nowrap;
}

.page-head__eyebrow {
  /* 范围说明是人话，不是编号：走正文字体、次白，不套等宽小标签（R6） */
  font-family: var(--font-sans);
  font-size: var(--font-size-12);
  letter-spacing: 0;
  color: var(--color-fg-secondary);
  white-space: nowrap;
}

.page-head__desc {
  margin: 0;
  max-width: min(var(--measure), 60ch);
  font-size: var(--font-size-12);
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
}

.page-head__notice {
  margin: 0;
  max-width: 60ch;
  font-size: var(--font-size-11);
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
}

/* 分段控件这类整体不换行的操作：允许在窄屏时被推到下一行，但自身不被压扁 */
.page-head__actions > * {
  flex: none;
}

/*
 * 手机：操作区换到自己一行、靠左对齐（否则「布局」会贴着屏幕右缘）。
 * 这段放在 .page-head__actions 基础规则之后：同优先级下按源序取后者，
 * 上一版把它写在基础规则之前，justify-content: flex-end 反超，铺满整行却仍右对齐。
 */
@media (max-width: 767px) {
  .page-head {
    flex-direction: column;
    gap: var(--space-3);
  }

  .page-head__actions {
    justify-content: flex-start;
    width: 100%;
  }
}
</style>
