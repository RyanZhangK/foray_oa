<script setup lang="ts">
/**
 * DsStatBlock —— 首页首屏的「一句话概览」（全站唯一亮点）
 *
 * 设计规则落点（design-brief.md §3 / R1 / §12）：
 *   - 这是全站唯一用衬线大字的地方：一句带数字的现状，例如「第 49 周，还剩 3 天补齐 3.5h」；
 *   - 数字本体与单位分开处理（R7）：数字用 17px tabular-nums（衬线字体自带 tabular 数字，
 *     与句子同一字体，读起来是「一句话」而不是拼贴），单位「天 / h / m」用 12px SF Pro Text 次白；
 *   - 数值与单位之间不留空格，靠字号与颜色分开；全站最大字号只到 17px，不开第二档。
 *   - 句子里的细项（「还剩 3 天」→ 3 是天数，「3.5h」→ 3.5）按 segments 渲染：文字走衬线，数字走 mono；
 *   - 一句话下面跟一行系统色状态（状态点 + 状态词），颜色只来自状态，不装饰；
 *   - 数字本身不上色，字号只有一档 17px，不做第二个大号数字。
 *
 * 数据形状：
 *   segments: [{ text: '第 49 周，还剩 ' }, { value: '3' }, { text: ' 天补齐 ' }, { value: '3.5', unit: 'h' }, { text: '。' }]
 */
import { computed } from 'vue'
import { TONE_SIGNAL_VAR, TONE_TEXT_VAR, type StatusTone } from './status'

export interface StatSegment {
  /** 强制换行（长句子在语义断点处折行，而不是让浏览器随便折） */
  br?: boolean
  text?: string
  /** 数值（mono）；与 text 二选一 */
  value?: string | number
  /** 数值单位（12px 次白） */
  unit?: string
}

const props = withDefaults(
  defineProps<{
    /** 句子分段；不传则用 `headline` 纯文本 */
    segments?: StatSegment[]
    /** 纯文本句子（不含数字高亮时的简写） */
    headline?: string
    /** 状态语义（决定状态词与点的颜色） */
    tone?: StatusTone
    /** 状态词（12px）：已达标 / 还差 3.5h / 周结算已封账 */
    statusLabel?: string
    /** 状态词后的短说明（11px 弱字） */
    hint?: string
  }>(),
  { segments: () => [], headline: '', tone: 'attention', statusLabel: '', hint: '' },
)

const blocks = computed<StatSegment[]>(() =>
  props.segments.length ? props.segments : [{ text: props.headline }],
)
const dotColor = computed(() => TONE_SIGNAL_VAR[props.tone])
const statusColor = computed(() => TONE_TEXT_VAR[props.tone])
</script>

<template>
  <div class="stat">
    <p class="stat__line">
      <template v-for="(seg, i) in blocks" :key="i">
        <br v-if="seg.br" />
        <span v-else-if="seg.value !== undefined && seg.text === undefined" class="stat__num-group">
          <span class="stat__num">{{ seg.value }}</span>
          <span v-if="seg.unit" class="stat__unit">{{ seg.unit }}</span>
        </span>
        <span v-else class="stat__text">{{ seg.text }}</span>
      </template>
    </p>

    <p class="stat__status">
      <span class="stat__dot" :style="{ backgroundColor: dotColor }" aria-hidden="true" />
      <span class="stat__status-label" :style="{ color: statusColor }">{{ statusLabel }}</span>
      <span v-if="hint" class="stat__hint">{{ hint }}</span>
    </p>
  </div>
</template>

<style scoped lang="scss">
.stat {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  min-width: 0;
}

/* 唯一一处衬线大字：17px，行高收紧 */
.stat__line {
  margin: 0;
  /* 标题不加省略号：宁可换成两行，也不把「补齐 3h30m」截掉 */
  overflow-wrap: anywhere;
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  line-height: var(--line-height-tight);
  letter-spacing: var(--letter-spacing-tight);
  color: var(--color-fg);
  text-wrap: balance;
}

.stat__num-group {
  display: inline;
  white-space: nowrap;
}

/* 数字本体：与句子同一衬线字体、同一字号，tabular 数字保证不抖动（全站唯一大号数字） */
.stat__num {
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  font-variant-numeric: tabular-nums;
  letter-spacing: var(--letter-spacing-tight);
}

/* 单位：12px SF Pro Text 次白，不进衬线、不跟数字同字号 */
.stat__unit {
  font-family: var(--font-sans);
  font-size: var(--font-size-12);
  font-weight: var(--font-weight-regular);
  letter-spacing: 0;
  color: var(--color-fg-secondary);
}

.stat__status {
  display: flex;
  flex-direction: row;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--space-2);
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-ui);
}

.stat__dot {
  width: var(--size-status-dot);
  height: var(--size-status-dot);
  flex: none;
  border-radius: 50%;
}

.stat__status-label {
  font-weight: var(--font-weight-medium);
}

.stat__hint {
  color: var(--color-fg-secondary);
  font-size: var(--font-size-11);
}
</style>
