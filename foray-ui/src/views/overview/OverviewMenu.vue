<script setup lang="ts">
/**
 * 首页「卡片菜单」—— 隐藏/显示卡片 + 重置布局
 *
 * 两个入口共用同一套弹层内容：
 *   - 页头的「布局」按钮：全部卡片的显示开关（工时是锚点，锁定）+ 底部「重置布局」；
 *   - 每张卡片右上角的「⋯」：只放这一张的「隐藏这张」。
 *
 * 重置：点一次变成「确认重置？」，10 秒内再点才执行 —— 不弹模态框，但也不会手滑一下就丢布局；
 * 关闭弹层或开关任意卡片后，按钮回到未确认态。
 *
 * 用原生 <details> 做弹层而不是 el-popover：这个弹层完全在暗色卡片里，
 * 用原生元素就不会继承 EP 弹层那一层毛玻璃与焦点管理，键盘 Esc/点外部收起也由浏览器负责。
 */
import { computed, onBeforeUnmount, ref } from 'vue'
import { CARD_META, CARD_TITLE, type OverviewCardKey } from '@/views/overview/layout'

const props = withDefaults(
  defineProps<{
    hidden: OverviewCardKey[]
    /** 当前卡片（卡片级菜单用） */
    cardKey?: OverviewCardKey
    scope?: 'page' | 'card'
  }>(),
  { cardKey: undefined, scope: 'page' },
)

const emit = defineEmits<{ toggle: [key: OverviewCardKey]; reset: [] }>()

interface CardRow {
  key: OverviewCardKey
  title: string
  visible: boolean
  locked: boolean
}

const cards = computed<CardRow[]>(() =>
  CARD_META.map((card) => ({
    key: card.key,
    title: CARD_TITLE[card.key],
    visible: !props.hidden.includes(card.key),
    locked: Boolean(card.locked),
  })),
)

const open = ref(false)
const confirming = ref(false)
let confirmTimer: number | null = null

function clearConfirm() {
  confirming.value = false
  if (confirmTimer !== null) {
    window.clearTimeout(confirmTimer)
    confirmTimer = null
  }
}

function onToggleOpen(next: boolean) {
  open.value = next
  if (!next) clearConfirm()
}

function close() {
  open.value = false
  clearConfirm()
}

function onToggle(key: OverviewCardKey) {
  clearConfirm()
  emit('toggle', key)
}

function onResetClick() {
  if (!confirming.value) {
    confirming.value = true
    confirmTimer = window.setTimeout(() => {
      confirming.value = false
      confirmTimer = null
    }, 10_000)
    return
  }
  clearConfirm()
  open.value = false
  emit('reset')
}

function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape' && open.value) close()
}

window.addEventListener('keydown', onKeydown)
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  if (confirmTimer !== null) window.clearTimeout(confirmTimer)
})

function onDetailsToggle(e: Event) {
  onToggleOpen((e.target as HTMLDetailsElement).open)
}

function onHideCurrent() {
  if (props.cardKey && !CARD_META.find((c) => c.key === props.cardKey)?.locked) emit('toggle', props.cardKey)
  close()
}

const menuLabel = computed(() => (props.cardKey ? `${CARD_TITLE[props.cardKey]}：更多操作` : '更多操作'))
</script>

<template>
  <div class="ov-menu-root">
    <details class="ov-details" :open="open" @toggle="onDetailsToggle">
      <summary v-if="scope === 'page'" class="ov-btn ov-btn--text">布局</summary>
      <summary v-else class="ov-btn ov-btn--icon" :aria-label="menuLabel">
        <svg viewBox="0 0 16 16" width="14" height="14" aria-hidden="true" focusable="false">
          <g fill="currentColor">
            <circle cx="3" cy="8" r="1.2" />
            <circle cx="8" cy="8" r="1.2" />
            <circle cx="13" cy="8" r="1.2" />
          </g>
        </svg>
      </summary>

      <!-- 页头菜单：全部卡片开关 + 重置 -->
      <div v-if="scope === 'page'" class="ov-panel">
        <p class="ov-panel__caption">显示的卡片</p>
        <ul class="ov-panel__list">
          <li v-for="card in cards" :key="card.key">
            <label class="ov-row" :class="{ 'is-locked': card.locked }">
              <input
                type="checkbox"
                class="ov-row__check"
                :checked="card.visible"
                :disabled="card.locked"
                :title="card.locked ? '工时是首页的锚点，不能隐藏' : undefined"
                @change="onToggle(card.key)"
              />
              <span class="ov-row__label">{{ card.title }}</span>
              <span v-if="card.locked" class="ov-row__hint">固定</span>
            </label>
          </li>
        </ul>
        <div class="ov-panel__foot">
          <button
            type="button"
            class="ov-reset"
            :class="{ 'is-confirming': confirming }"
            @click="onResetClick"
          >
            {{ confirming ? '确认重置？顺序和隐藏都会恢复' : '重置布局' }}
          </button>
        </div>
      </div>

      <!-- 单卡菜单 -->
      <div v-else class="ov-panel ov-panel--card">
        <button
          type="button"
          class="ov-reset"
          :disabled="Boolean(cardKey && CARD_META.find((c) => c.key === cardKey)?.locked)"
          @click="onHideCurrent"
        >
          隐藏这张
        </button>
      </div>
    </details>
  </div>
</template>

<style scoped lang="scss">
.ov-menu-root {
  position: relative;
  display: inline-flex;
}

.ov-details {
  position: relative;
}

/* summary 去掉默认三角 */
.ov-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 24px;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--color-fg-secondary);
  cursor: pointer;
  list-style: none;
  transition:
    background-color var(--duration-fast) var(--ease-out),
    color var(--duration-fast) var(--ease-out);

  &::-webkit-details-marker {
    display: none;
  }

  &:hover,
  .ov-details[open] > & {
    background: var(--color-hover);
    color: var(--color-fg);
  }
}

.ov-btn--text {
  padding: 0 var(--space-2);
  font-size: var(--font-size-11);
}

.ov-btn--icon {
  width: 24px;
  padding: 0;
  color: var(--color-fg-secondary);
}

/* 弹层：浮在卡片上方，用不改布局的绝对定位；玻璃底 + 一线描边，无黑雾（与侧栏/浮层同一套） */
.ov-panel {
  position: absolute;
  top: calc(100% + 6px);
  right: 0;
  z-index: var(--z-overlay);
  width: 248px;
  padding: var(--space-2);
  border-radius: var(--radius-md);
  border: 1px solid var(--color-line-strong);
  background: var(--color-glass-raise);
  backdrop-filter: var(--backdrop-glass);
  box-shadow: var(--elevation-sheet);
}

.ov-panel--card {
  width: 176px;
}

@supports not (backdrop-filter: blur(4px)) {
  .ov-panel {
    background: var(--color-surface-raised);
  }
}

.ov-panel__caption {
  margin: 0 0 var(--space-2);
  padding: 0 var(--space-2);
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.ov-panel__list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.ov-row {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  height: 28px;
  padding: 0 var(--space-2);
  border-radius: var(--radius-sm);
  font-size: var(--font-size-12);
  color: var(--color-fg);
  cursor: pointer;

  &:hover {
    background: var(--color-hover);
  }

  &.is-locked {
    color: var(--color-fg-secondary);
    cursor: not-allowed;
  }
}

.ov-row__check {
  width: 14px;
  height: 14px;
  margin: 0;
  accent-color: var(--color-state-progress);
}

.ov-row__label {
  flex: 1;
  min-width: 0;
}

.ov-row__hint {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}

.ov-panel__foot {
  margin-top: var(--space-2);
  padding-top: var(--space-2);
  border-top: 1px solid var(--color-line);
}

.ov-reset {
  width: 100%;
  min-height: 28px;
  padding: 4px var(--space-2);
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  text-align: left;
  font-size: var(--font-size-12);
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
  cursor: pointer;

  &:hover {
    background: var(--color-hover);
    color: var(--color-fg);
  }

  &:disabled {
    color: var(--color-fg-disabled);
    cursor: not-allowed;
    background: transparent;
  }
}

.ov-reset.is-confirming {
  color: var(--color-on-surface-fault);
}
</style>
