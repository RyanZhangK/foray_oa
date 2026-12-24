<script setup lang="ts">
/**
 * DsSegmentedControl —— 分段控件（时间范围 / 状态筛选）
 *
 * 形态：pill 容器（--radius-pill）+ 选中项 surface-raised 底（R3：不用蓝条、不用蓝字）。
 * 行为：radiogroup 语义，方向键切换、Home/End 跳首尾；选中项通过明度差表达。
 *
 * 两种用法：
 *   <DsSegmentedControl v-model="range" :options="[{label:'本周',value:'week'}]" />
 *   <DsSegmentedControl v-model="range" :options="..." aria-label="时间范围" />
 */
import { computed, nextTick, ref } from 'vue'

export interface SegmentOption {
  label: string
  value: string | number
  disabled?: boolean
}

const props = withDefaults(
  defineProps<{
    modelValue: string | number
    options: SegmentOption[]
    /** 无障碍名称（必填语义，但给默认值避免漏写崩页面） */
    ariaLabel?: string
    size?: 'sm' | 'md'
  }>(),
  { ariaLabel: '分段选择', size: 'sm' },
)

const emit = defineEmits<{ 'update:modelValue': [value: string | number] }>()

const rootEl = ref<HTMLElement | null>(null)

const enabledIndexes = computed(() =>
  props.options
    .map((opt, i) => ({ opt, i }))
    .filter(({ opt }) => !opt.disabled)
    .map(({ i }) => i),
)

const activeIndex = computed(() => props.options.findIndex((opt) => opt.value === props.modelValue))

function select(index: number) {
  const opt = props.options[index]
  if (!opt || opt.disabled) return
  emit('update:modelValue', opt.value)
}

async function focusIndex(index: number) {
  await nextTick()
  const buttons = rootEl.value?.querySelectorAll<HTMLButtonElement>('[role="radio"]')
  buttons?.[index]?.focus()
}

function onKeydown(e: KeyboardEvent, index: number) {
  const list = enabledIndexes.value
  if (!list.length) return
  const pos = list.indexOf(index)
  let target: number | null = null
  switch (e.key) {
    case 'ArrowRight':
    case 'ArrowDown':
      target = list[(pos + 1) % list.length]
      break
    case 'ArrowLeft':
    case 'ArrowUp':
      target = list[(pos - 1 + list.length) % list.length]
      break
    case 'Home':
      target = list[0]
      break
    case 'End':
      target = list[list.length - 1]
      break
    default:
      return
  }
  e.preventDefault()
  select(target)
  void focusIndex(target)
}
</script>

<template>
  <div ref="rootEl" class="seg" :class="`seg--${size}`" role="radiogroup" :aria-label="ariaLabel">
    <button
      v-for="(opt, index) in options"
      :key="String(opt.value)"
      type="button"
      role="radio"
      class="seg__item"
      :class="{ 'is-active': index === activeIndex }"
      :aria-checked="index === activeIndex"
      :disabled="opt.disabled"
      :tabindex="index === activeIndex || (activeIndex < 0 && index === enabledIndexes[0]) ? 0 : -1"
      @click="select(index)"
      @keydown="onKeydown($event, index)"
    >
      {{ opt.label }}
    </button>
  </div>
</template>

<style scoped lang="scss">
.seg {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 2px;
  padding: 2px;
  border-radius: var(--radius-pill);
  background: var(--color-surface-sunken);
  border: 1px solid var(--color-line);
  /* 选项多时换行而不是撑破页面：窄屏上 8 个筛选项曾把 390px 视口顶出 469px。 */
  width: fit-content;
  max-width: 100%;
  min-width: 0;
  flex: none;
}

.seg__item {
  flex: none;
  height: 24px;
  padding: 0 10px;
  border: 0;
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--color-fg-secondary);
  font-family: var(--font-sans);
  font-size: var(--font-size-12);
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;
  transition:
    background-color var(--duration-fast) var(--ease-out),
    color var(--duration-fast) var(--ease-out),
    outline-color var(--duration-fast) var(--ease-out);

  &:hover:not(:disabled):not(.is-active) {
    color: var(--color-fg);
    background: var(--color-hover);
  }

  /*
   * 选中态：底色抬到三级（sunken 里的 raised 不够看），字用最亮。
   * 纯 raised 底 + 50% 白字只有 4.16:1，过不了正文口径。
   */
  &.is-active {
    background: var(--color-active);
    color: var(--color-fg);
    font-weight: var(--font-weight-medium);
  }

  /*
   * 禁用态：这里禁用项都是「范围已到边界」这类信息性状态（如已在本周的「回到本周」），
   * 不属于 WCAG 免豁免的无意义禁用件，所以文字按正文口径取 fg-secondary（raised 上实测 5.98:1，
   * 高于 4.5:1）；fg-disabled（0.52）在 raised 上只有 4.34:1，不够。
   */
  &:disabled {
    color: var(--color-fg-secondary);
    cursor: not-allowed;
  }
}

.seg--md {
  padding: 3px;

  .seg__item {
    height: 28px;
    padding: 0 12px;
    font-size: var(--font-size-13);
  }
}

/*
 * 触控/窄屏：44px 最小命中高度（WCAG 2.5.5）。桌面鼠标端保留 24/28 的紧凑档位，
 * 但选项换行对所有尺寸生效，不再依赖横向滚动或截断。
 */
@media (max-width: 767px), (pointer: coarse) {
  .seg {
    align-items: stretch;
    border-radius: var(--radius-md, 12px);
  }

  .seg__item,
  .seg--md .seg__item {
    height: auto;
    min-height: 44px;
    padding: 0 12px;
    white-space: normal;
    overflow-wrap: anywhere;
    text-align: center;
  }
}
</style>
