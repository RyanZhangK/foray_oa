<script setup lang="ts">
/**
 * DsEmptyState —— 空态
 *
 * R10：一句话（发生了什么）+ 一个具体动作（下一步做什么），无插画、无渐变、不用"暂无数据"。
 * 文案样例抄 design-brief.md §4.1：`本周还没有采购单。发起一张，组长会收到审批提醒。`
 *
 * 变体：
 *   - inline：嵌在卡片/表格里（默认，左对齐、无边框）
 *   - block ：占满一块区域（居中，用于整页无数据）
 */
withDefaults(
  defineProps<{
    /** 主句：发生了什么 */
    title: string
    /** 补充：为什么 / 下一步（可选） */
    description?: string
    /** 动作文案（按钮名 = 结果名）；不传则不渲染按钮 */
    actionText?: string
    /** 动作是否禁用（例如已退休账号不能发起） */
    actionDisabled?: boolean
    /** 禁用原因，作为 title 提示 */
    actionDisabledReason?: string
    variant?: 'inline' | 'block'
    /** 图标：只给一个中性线框图形，不给插画 */
    icon?: 'none' | 'calendar' | 'document' | 'clock'
  }>(),
  {
    description: '',
    actionText: '',
    actionDisabled: false,
    actionDisabledReason: '',
    variant: 'inline',
    icon: 'none',
  },
)

const emit = defineEmits<{ action: [] }>()
</script>

<template>
  <div class="empty" :class="`empty--${variant}`">
    <span v-if="icon !== 'none'" class="empty__icon" aria-hidden="true">
      <svg v-if="icon === 'calendar'" viewBox="0 0 24 24" width="20" height="20" focusable="false">
        <rect
          x="3.5"
          y="5"
          width="17"
          height="15"
          rx="2.5"
          fill="none"
          stroke="currentColor"
          stroke-width="1.5"
        />
        <path
          d="M3.5 9.5h17M8 3v4M16 3v4"
          fill="none"
          stroke="currentColor"
          stroke-width="1.5"
          stroke-linecap="round"
        />
      </svg>
      <svg v-else-if="icon === 'document'" viewBox="0 0 24 24" width="20" height="20" focusable="false">
        <path
          d="M6 3.5h8l4 4v13a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1v-16a1 1 0 0 1 1-1z"
          fill="none"
          stroke="currentColor"
          stroke-width="1.5"
          stroke-linejoin="round"
        />
        <path
          d="M14 3.5v4h4M8 12h8M8 15.5h5"
          fill="none"
          stroke="currentColor"
          stroke-width="1.5"
          stroke-linecap="round"
        />
      </svg>
      <svg v-else viewBox="0 0 24 24" width="20" height="20" focusable="false">
        <circle cx="12" cy="12" r="8.5" fill="none" stroke="currentColor" stroke-width="1.5" />
        <path
          d="M12 7.5V12l3 2"
          fill="none"
          stroke="currentColor"
          stroke-width="1.5"
          stroke-linecap="round"
        />
      </svg>
    </span>

    <div class="empty__text">
      <p class="empty__title">{{ title }}</p>
      <p v-if="description" class="empty__desc">{{ description }}</p>
    </div>

    <el-button
      v-if="actionText"
      class="empty__action ds-btn--signal"
      size="small"
      type="primary"
      :disabled="actionDisabled"
      :title="actionDisabled ? actionDisabledReason : undefined"
      @click="emit('action')"
    >
      {{ actionText }}
    </el-button>
    <slot name="actions" />
  </div>
</template>

<style scoped lang="scss">
.empty {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  min-height: 88px;
  padding: var(--space-4) 0;
}

.empty--block {
  flex-direction: column;
  justify-content: center;
  min-height: 240px;
  padding: var(--space-8) var(--space-4);
  text-align: center;
}

.empty__icon {
  display: inline-flex;
  color: var(--color-fg-secondary);
  flex: none;
}

.empty__text {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.empty__title {
  margin: 0;
  font-size: var(--font-size-13);
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
}

.empty__desc {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
}

.empty__action {
  flex: none;
  min-width: 44px;
  min-height: 44px;
}

.empty--block .empty__text {
  flex: none;
  align-items: center;
}
</style>
