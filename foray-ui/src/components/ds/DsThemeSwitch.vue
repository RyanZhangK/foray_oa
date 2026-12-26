<script setup lang="ts">
/**
 * DsThemeSwitch —— 主题切换（深色 / 浅色 / 跟随系统），A3 §3.1
 *
 * 原生按钮 + role="menu" / menuitemradio，键盘：Enter/Space 打开、上下键移动、
 * Home/End 首尾、Esc 关闭并归还焦点；点击外部关闭；选择后立即生效并 aria-live 播报。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { THEME_OPTIONS, useTheme, type ThemePreference } from '@/utils/theme'

withDefaults(defineProps<{ compact?: boolean; placement?: 'up' | 'down' }>(), {
  compact: false,
  placement: 'up',
})

const { preference, setPreference } = useTheme()
const rootEl = ref<HTMLElement | null>(null)
const triggerEl = ref<HTMLButtonElement | null>(null)
const menuEl = ref<HTMLElement | null>(null)
const open = ref(false)
const activeIndex = ref(0)
const announcement = ref('')
const itemEls = ref<HTMLElement[]>([])

const currentLabel = computed(
  () => THEME_OPTIONS.find((option) => option.value === preference.value)?.label ?? '深色',
)
const selectedIndex = computed(() => THEME_OPTIONS.findIndex((option) => option.value === preference.value))

function setItemRef(el: Element | null, index: number) {
  if (el instanceof HTMLElement) itemEls.value[index] = el
}

function focusItem(index: number) {
  const count = THEME_OPTIONS.length
  const next = ((index % count) + count) % count
  activeIndex.value = next
  itemEls.value[next]?.focus()
}

function openMenu(startAt?: number) {
  open.value = true
  activeIndex.value = startAt ?? (selectedIndex.value >= 0 ? selectedIndex.value : 0)
  void nextTick(() => focusItem(activeIndex.value))
}

function closeMenu(returnFocus = true) {
  open.value = false
  if (returnFocus) void nextTick(() => triggerEl.value?.focus())
}

function toggle() {
  if (open.value) closeMenu()
  else openMenu()
}

function select(value: ThemePreference) {
  setPreference(value)
  const label = THEME_OPTIONS.find((option) => option.value === value)?.label ?? value
  announcement.value = `已切换为${label}主题`
  closeMenu()
}

function onMenuKeydown(event: KeyboardEvent) {
  if (event.key === 'ArrowDown') {
    event.preventDefault()
    focusItem(activeIndex.value + 1)
  } else if (event.key === 'ArrowUp') {
    event.preventDefault()
    focusItem(activeIndex.value - 1)
  } else if (event.key === 'Home') {
    event.preventDefault()
    focusItem(0)
  } else if (event.key === 'End') {
    event.preventDefault()
    focusItem(THEME_OPTIONS.length - 1)
  } else if (event.key === 'Escape') {
    event.preventDefault()
    closeMenu()
  }
}

function onDocumentPointerDown(event: PointerEvent) {
  if (!open.value) return
  const target = event.target
  if (target instanceof Node && rootEl.value && !rootEl.value.contains(target)) closeMenu(false)
}

function onDocumentKeydown(event: KeyboardEvent) {
  if (open.value && event.key === 'Escape') {
    event.preventDefault()
    closeMenu()
  }
}

onMounted(() => {
  document.addEventListener('pointerdown', onDocumentPointerDown, true)
  document.addEventListener('keydown', onDocumentKeydown)
})
onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', onDocumentPointerDown, true)
  document.removeEventListener('keydown', onDocumentKeydown)
})
</script>

<template>
  <div
    ref="rootEl"
    class="theme-switch"
    :class="{ 'theme-switch--compact': compact, 'theme-switch--up': placement === 'up' }"
  >
    <button
      ref="triggerEl"
      type="button"
      class="theme-switch__trigger"
      aria-haspopup="menu"
      :aria-expanded="open"
      :aria-label="`主题：${currentLabel}`"
      :title="`主题：${currentLabel}`"
      @click="toggle"
      @keydown.down.prevent="openMenu()"
      @keydown.up.prevent="openMenu()"
      @keydown.enter.prevent="toggle"
      @keydown.space.prevent="toggle"
      @keydown.esc.prevent="closeMenu()"
    >
      <svg v-if="preference === 'dark'" class="theme-switch__icon" viewBox="0 0 16 16" width="15" height="15" aria-hidden="true" focusable="false">
        <path d="M13.2 9.6A5.6 5.6 0 0 1 6.4 2.8a5.6 5.6 0 1 0 6.8 6.8z" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linejoin="round" />
      </svg>
      <svg v-else-if="preference === 'light'" class="theme-switch__icon" viewBox="0 0 16 16" width="15" height="15" aria-hidden="true" focusable="false">
        <circle cx="8" cy="8" r="2.8" fill="none" stroke="currentColor" stroke-width="1.3" />
        <path d="M8 1.5v1.6M8 12.9v1.6M1.5 8h1.6M12.9 8h1.6M3.4 3.4l1.1 1.1M11.5 11.5l1.1 1.1M12.6 3.4l-1.1 1.1M4.5 11.5l-1.1 1.1" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" />
      </svg>
      <svg v-else class="theme-switch__icon" viewBox="0 0 16 16" width="15" height="15" aria-hidden="true" focusable="false">
        <rect x="2" y="3" width="12" height="8.2" rx="1.4" fill="none" stroke="currentColor" stroke-width="1.3" />
        <path d="M5.2 13.4h5.6M8 11.2v2.2" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" />
      </svg>
      <span class="theme-switch__label">{{ currentLabel }}</span>
      <svg class="theme-switch__chevron" viewBox="0 0 12 12" width="11" height="11" aria-hidden="true" focusable="false">
        <path d="M2.5 4.2 6 7.8l3.5-3.6" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round" />
      </svg>
    </button>

    <div v-if="open" ref="menuEl" class="theme-switch__menu" role="menu" aria-label="主题">
      <button
        v-for="(option, index) in THEME_OPTIONS"
        :key="option.value"
        :ref="(el) => setItemRef(el as Element | null, index)"
        type="button"
        class="theme-switch__item"
        role="menuitemradio"
        :aria-checked="preference === option.value"
        :tabindex="activeIndex === index ? 0 : -1"
        @click="select(option.value)"
        @keydown="onMenuKeydown"
      >
        <span>{{ option.label }}</span>
        <svg v-if="preference === option.value" viewBox="0 0 12 12" width="12" height="12" aria-hidden="true" focusable="false">
          <path d="M2 6.3 4.7 9 10 3.4" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" />
        </svg>
      </button>
    </div>

    <span class="theme-switch__live" role="status" aria-live="polite">{{ announcement }}</span>
  </div>
</template>

<style scoped lang="scss">
.theme-switch {
  position: relative;
  display: inline-flex;
  flex: none;
}

.theme-switch__trigger {
  display: inline-flex;
  align-items: center;
  gap: var(--space-2);
  min-height: 32px;
  padding: 0 var(--space-2);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-sm);
  background: var(--color-surface-raised);
  color: var(--color-fg-secondary);
  font-family: inherit;
  font-size: var(--font-size-12);
  cursor: pointer;
  transition: background-color var(--duration-fast) var(--ease-out), color var(--duration-fast) var(--ease-out);

  &:hover {
    background: var(--color-hover);
    color: var(--color-fg);
  }
}

.theme-switch__icon,
.theme-switch__chevron {
  flex: none;
}

.theme-switch__label {
  white-space: nowrap;
}

.theme-switch--compact .theme-switch__trigger {
  min-height: 28px;
  padding: 0 var(--space-1);
}

.theme-switch--compact .theme-switch__label {
  display: none;
}

.theme-switch__menu {
  position: absolute;
  right: 0;
  top: calc(100% + var(--space-1));
  z-index: var(--z-overlay);
  min-width: 132px;
  padding: var(--space-1);
  border: 1px solid var(--color-line-strong);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  box-shadow: var(--elevation-sheet);
}

.theme-switch--up .theme-switch__menu {
  top: auto;
  bottom: calc(100% + var(--space-1));
  z-index: var(--z-overlay);
  min-width: 132px;
  padding: var(--space-1);
  border: 1px solid var(--color-line-strong);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  box-shadow: var(--elevation-sheet);
}

.theme-switch__item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  width: 100%;
  min-height: 32px;
  padding: 0 var(--space-2);
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--color-fg-secondary);
  font-family: inherit;
  font-size: var(--font-size-12);
  text-align: left;
  cursor: pointer;

  &:hover {
    background: var(--color-hover);
    color: var(--color-fg);
  }

  &[aria-checked='true'] {
    background: var(--color-selected);
    color: var(--color-fg);
  }
}

.theme-switch__live {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0 0 0 0);
  white-space: nowrap;
}
</style>
