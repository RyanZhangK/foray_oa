<script setup lang="ts">
/**
 * DsMetric —— 指标（非首页工时格的其它数字）
 *
 * R1 的反面：除首页工时格外，任何“数量”都用 13px SF Mono（--font-size-13 + text-num），不带衬线、不放色。
 * 状态由旁边的 DsStatusTag / DsStatusDot 说，指标本身只报数。
 */
import { computed } from 'vue'
import { TONE_TEXT_VAR, type StatusTone } from './status'

const props = withDefaults(
  defineProps<{
    label: string
    /** 主数值（已格式化好的字符串，例如 "3" / "¥12,400.00" / "2h"） */
    value: string | number
    /** 单位/后缀（"张" "人"），11px 弱字 */
    unit?: string
    /** 次要说明（11px 弱字，一行） */
    hint?: string
    /** 数值与标签的排布 */
    orientation?: 'stacked' | 'inline'
    /** 需要时给数值上状态色（只给"结论"类数字用，见各页面注释）；缺省不染色 */
    tone?: StatusTone
  }>(),
  { unit: '', hint: '', orientation: 'stacked', tone: undefined },
)

/** 只有结论数字染状态色，且用小字安全替身（合同色在卡片底上作 13px 文字不够对比度） */
const toneStyle = computed(() => (props.tone ? { color: TONE_TEXT_VAR[props.tone] } : undefined))
</script>

<template>
  <div class="metric" :class="`metric--${props.orientation}`">
    <span class="metric__label">{{ label }}</span>
    <span class="metric__value-row">
      <span class="metric__value" :style="toneStyle">{{ value }}</span>
      <span v-if="unit" class="metric__unit">{{ unit }}</span>
    </span>
    <span v-if="hint" class="metric__hint">{{ hint }}</span>
  </div>
</template>

<style scoped lang="scss">
.metric {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.metric--inline {
  flex-direction: row;
  align-items: baseline;
  gap: var(--space-2);

  .metric__label {
    flex: none;
  }
}

.metric__label {
  font-size: var(--font-size-12);
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.metric__value-row {
  display: inline-flex;
  align-items: baseline;
  gap: 4px;
  min-width: 0;
}

.metric__value {
  font-family: var(--font-mono);
  font-variant-numeric: var(--font-numeric);
  letter-spacing: var(--letter-spacing-mono);
  font-size: var(--font-size-13);
  font-weight: var(--font-weight-medium);
  line-height: var(--line-height-ui);
  color: var(--color-fg);
}

.metric__unit {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.metric__hint {
  font-size: var(--font-size-11);
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
</style>
