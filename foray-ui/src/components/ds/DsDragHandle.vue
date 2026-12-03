<script setup lang="ts">
import { computed, useTemplateRef } from 'vue'
import { ElMessage } from 'element-plus'

/**
 * DsDragHandle —— 拖拽手柄
 *
 * 只负责“长得像手柄、能被键盘操作、能被按下”，真正的拖拽逻辑在首页（HTML5 DnD + 焦点候选制）。
 *
 * 键盘（design-brief §12.6）：
 *   - Alt + 方向键：直接挪一格并落位（插入顺延），不用先"抓住"；
 *   - Space / Enter：进入抓住模式；抓住后方向键逐格挪，Enter 放下，Esc 取消，Tab 视同放下；
 *   - 焦点始终留在同一张卡的手柄上（由页面按 key 取 ref 再 focus，不在这里做）。
 * 读屏：手柄的名字带上「第 N 个，共 M 个」，重排后由页面顶部的 aria-live 再播一次。
 */
const props = withDefaults(
  defineProps<{
    /** 无障碍名称：格子的名字，例如「本周工时」 */
    label: string
    /** 「第 N 个，共 M 个」（页面算好传进来） */
    position?: string
    /** 所属卡片的 key，落在 data-handle 上：页面用事件委托按它找到焦点所在的卡 */
    dataKey?: string
    active?: boolean
  }>(),
  { position: '', active: false },
)

/**
 * 唯一的选择性事件：grab 只在"进入抓住"时发一次，让页面把 aria-live 播报出来。
 * 挪动 / 放下 / 取消都不走 emit —— 它们由页面在 .bento-grid 上捕获 keydown 处理
 * （见 OverviewView.onHandleKeydown），避免多个 emit 在这里互相抢。
 */
const emit = defineEmits<{ grab: [] }>()

/** 方向键默认动作直接吃掉：Alt+↑ 在浏览器里是"到页首"，不拦就会先滚一屏再挪卡 */
const PREVENT_DEFAULT_KEYS = new Set([
  ' ',
  'Enter',
  'Escape',
  'ArrowUp',
  'ArrowDown',
  'ArrowLeft',
  'ArrowRight',
])

const ariaLabel = computed(() => {
  const where = props.position ? `（${props.position}）` : ''
  return props.active
    ? `正在移动${props.label}${where}：方向键换位置，回车放下，Esc 取消`
    : `移动${props.label}${where}：按住 Alt 再按方向键换位置`
})

/**
 * 键盘的两件事在这里做：
 *   1. 吃掉浏览器的默认动作（空格滚页、Alt+↑ 跳页首）；
 *   2. 进入抓住时发一次 grab，让页面播报（aria-live）。
 * 挪动 / 放下 / 取消都交给页面在 .bento-grid 上捕获 keydown 处理
 * （见 OverviewView.onHandleKeydown —— 多路 emit 在合成事件下会互相吞掉）。
 */
/**
 * 内部 <button> 的引用。页面绑在组件上的 ref 拿到的是组件实例，不是 DOM；
 * 这里把它暴露出去，页面才能把焦点按 key 还给同一张卡的手柄。
 */
const buttonRef = useTemplateRef<HTMLButtonElement>('button')

function focus() {
  buttonRef.value?.focus()
}

defineExpose({ focus })

function onKeydown(e: KeyboardEvent) {
  if (PREVENT_DEFAULT_KEYS.has(e.key)) e.preventDefault()
  if ((e.key === ' ' || e.key === 'Enter') && !props.active) {
    const where = props.position ? `（${props.position}）` : ''
    ElMessage({
      message: `已抓稳「${props.label}」${where}：方向键换位置，回车放下，Esc 取消。`,
      duration: 1600,
    })
    emit('grab')
  }
}
</script>

<template>
  <button
    ref="button"
    type="button"
    class="ds-handle"
    :data-handle="dataKey"
    :class="{ 'is-active': active }"
    :aria-label="ariaLabel"
    :aria-pressed="active"
    :title="active ? '方向键移动，回车放下，Esc 取消' : 'Alt + 方向键换位置'"
    @keydown="onKeydown"
  >
    <svg viewBox="0 0 10 16" width="10" height="16" aria-hidden="true" focusable="false">
      <g fill="currentColor">
        <circle cx="2.5" cy="4" r="1.1" />
        <circle cx="7.5" cy="4" r="1.1" />
        <circle cx="2.5" cy="8" r="1.1" />
        <circle cx="7.5" cy="8" r="1.1" />
        <circle cx="2.5" cy="12" r="1.1" />
        <circle cx="7.5" cy="12" r="1.1" />
      </g>
    </svg>
  </button>
</template>

<style scoped lang="scss">
.ds-handle {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 32px;
  padding: 0;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--color-fg-secondary);
  cursor: grab;
  touch-action: none;
  transition:
    color var(--duration-fast) var(--ease-out),
    background-color var(--duration-fast) var(--ease-out),
    outline-color var(--duration-fast) var(--ease-out);

  &:hover {
    color: var(--color-fg-secondary);
    background: var(--color-hover);
  }

  &:active,
  &.is-active {
    cursor: grabbing;
    color: var(--color-fg);
  }
}
</style>
