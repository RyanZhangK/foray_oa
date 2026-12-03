<script setup lang="ts">
/**
 * DsStatusTag —— 状态标签（点 + 文字 + 浅底）
 *
 * 设计取舍：
 *   - 不用元素库的 .el-tag 语义色映射（它有 4 种字号 x 3 种尺寸的皮肤），这里是一个 12px 小标签：
 *     12px 状态词 + 6px 点 + 一层 --foray-fill-*-7 浅底，圆角 6px。
 *   - 状态词的颜色用“卡片底上的安全替身”（--foray-text-*），不用系统色原值（合同色在 #2c2c2e 上 <4.5:1）。
 *   - 尺寸只有 sm（默认，20px 高）与 md（24px 高）两档，不提供尺寸刻度。
 */
import { computed } from 'vue'
import { TONE_FILL_VAR, TONE_SIGNAL_VAR, TONE_TEXT_VAR, type StatusTone } from './status'

const props = withDefaults(
  defineProps<{
    tone?: StatusTone
    label: string
    size?: 'sm' | 'md'
    /** 是否显示左侧状态点（纯文字标签时关掉） */
    withDot?: boolean
  }>(),
  { tone: 'neutral', size: 'sm', withDot: true },
)

const tagStyle = computed(() => ({
  backgroundColor: TONE_FILL_VAR[props.tone],
  color: TONE_TEXT_VAR[props.tone],
}))

const dotStyle = computed(() => ({ backgroundColor: TONE_SIGNAL_VAR[props.tone] }))
</script>

<template>
  <span class="ds-tag" :class="[`ds-tag--${size}`, `ds-tag--${tone}`]" :style="tagStyle">
    <span v-if="withDot" class="ds-tag__dot" :style="dotStyle" aria-hidden="true" />
    <span class="ds-tag__label">{{ label }}</span>
  </span>
</template>

<style scoped lang="scss">
.ds-tag {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 100%;
  /* 在 flex 行里只占自己文字那么宽：不给 shrink 权重，行里其余列先分宽度 */
  flex-shrink: 0;
  padding: 0 var(--space-2);
  border-radius: var(--radius-sm);
  font-size: var(--font-size-12);
  line-height: var(--line-height-ui);
  /* 标签收缩到文字宽：放在 flex/grid 行里不会被挤到列外 */
  flex: none;
  width: fit-content;
}

.ds-tag--sm {
  height: 20px;
}

.ds-tag--md {
  height: 24px;
  font-size: var(--font-size-12);
  padding: 0 10px;
}

.ds-tag__dot {
  width: var(--size-status-dot);
  height: var(--size-status-dot);
  border-radius: var(--radius-pill);
  flex: none;
}

.ds-tag__label {
  overflow: hidden;
  text-overflow: ellipsis;
}
</style>
