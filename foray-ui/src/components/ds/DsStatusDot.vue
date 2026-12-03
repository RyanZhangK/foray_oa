<script setup lang="ts">
/**
 * DsStatusDot —— 状态点
 *
 * 6px 实心圆（--size-status-dot）+ 可选中/右置的 12px 状态词。
 * 颜色来自 status.ts 的映射；默认不显示文字（点只用来“扫一眼”），
 * 给了 label 或 slot 时才出现文字 —— 颜色从不单独承载语义（design-brief.md §4.2）。
 */
import { computed } from 'vue'
import { TONE_SIGNAL_VAR, type StatusTone } from './status'

const props = withDefaults(
  defineProps<{
    tone?: StatusTone
    label?: string
    /** 文字放在点的右侧 / 左侧 */
    textPosition?: 'right' | 'left'
    /**
     * 已弃用：上一版在这里挂了一条无限呼吸动画（只改透明度），全仓没有一处使用，
     * 且与"每处都在动"的克制规则相抵，故删除。保留 prop 只为不打断已有调用。
     */
    pulse?: boolean
  }>(),
  { tone: 'neutral', label: '', textPosition: 'right', pulse: false },
)

const dotStyle = computed(() => ({ backgroundColor: TONE_SIGNAL_VAR[props.tone] }))
</script>

<template>
  <span class="ds-dot" :class="`ds-dot--${tone}`">
    <span v-if="textPosition === 'left' && (label || $slots.default)" class="ds-dot__label">
      <slot>{{ label }}</slot>
    </span>
    <span class="ds-dot__point" :style="dotStyle" aria-hidden="true" />
    <span v-if="textPosition === 'right' && (label || $slots.default)" class="ds-dot__label">
      <slot>{{ label }}</slot>
    </span>
  </span>
</template>

<style scoped lang="scss">
.ds-dot {
  display: inline-flex;
  align-items: center;
  gap: var(--space-2);
  vertical-align: middle;
}

.ds-dot__point {
  width: var(--size-status-dot);
  height: var(--size-status-dot);
  border-radius: var(--radius-pill);
  flex: none;
}

.ds-dot__label {
  font-size: var(--font-size-12);
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
}

/* 注意：SFC 里写在 @media 里的 scoped 规则在本构建里实测不生效，
   所以降级不交给媒体查询，而是交给 token 层的全局规则（design-tokens.css §reduced-motion：
   所有动画时长压到 1ms、迭代 1 次），点就静止在最亮的一帧。 */
</style>
