<script setup lang="ts">
/**
 * ShellTopbar —— 移动端专属的顶栏（<768px 才显示）
 *
 * 桌面端不设顶栏：设计说明的线框里没有它，多一条横条只会切碎毛玻璃。
 * 移动端需要一个"打开菜单"的入口 + 当前页名，所以只在窄屏出现。
 */
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useAppStore } from '@/stores/app'
import { DsThemeSwitch } from '@/components/ds'

const appStore = useAppStore()
const route = useRoute()

defineProps<{ activeNav?: string; menuDisabled?: boolean }>()

const pageTitle = computed(() => (route.meta.title as string | undefined) ?? 'Foray')
</script>

<template>
  <header class="topbar" style="display: flex" :inert="menuDisabled || undefined">
    <button
      type="button"
      class="topbar__menu"
      aria-label="打开主导航"
      :disabled="menuDisabled"
      :aria-expanded="appStore.mobileNavOpen"
      @click="appStore.openMobileNav()"
    >
      <svg viewBox="0 0 16 16" width="16" height="16" aria-hidden="true" focusable="false">
        <path
          d="M2 4h12M2 8h12M2 12h12"
          fill="none"
          stroke="currentColor"
          stroke-width="1.5"
          stroke-linecap="round"
        />
      </svg>
    </button>
    <span class="topbar__title">{{ pageTitle }}</span>
    <DsThemeSwitch class="topbar__theme" compact placement="down" />
  </header>
</template>

<style scoped lang="scss">
/* 只在 <768 渲染（由 AppShell 用 v-if 控制），这里不再写 @media —— 见 AppShell 的说明 */
.topbar {
  grid-area: topbar;
  position: sticky;
  top: 0;
  z-index: var(--z-sidebar);
  display: flex;
  align-items: center;
  gap: 8px;
  height: var(--layout-header-height);
  padding: 0 8px 0 4px;
  border-bottom: 1px solid var(--color-line);
  background: var(--color-glass);
  backdrop-filter: var(--backdrop-glass);
  -webkit-backdrop-filter: var(--backdrop-glass);
}

.topbar__menu {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: var(--density-control-height);
  height: var(--density-control-height);
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--color-fg-secondary);
  cursor: pointer;
  transition: background-color var(--duration-fast) var(--ease-out);

  &:hover {
    background: var(--color-hover);
    color: var(--color-fg);
  }
}

.topbar__title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--font-size-13);
  font-weight: var(--font-weight-medium);
  color: var(--color-fg);
}

.topbar__theme {
  flex: none;
}

.topbar__theme :deep(.theme-switch__trigger) {
  min-height: 44px;
  min-width: 44px;
  justify-content: center;
}

.topbar__theme :deep(.theme-switch__item) {
  min-height: 44px;
}

.topbar__menu {
  width: 44px;
  height: 44px;
}

/* 降级同上：transition 的用时由 design-tokens.css 的全局 reduced-motion 规则压到 1ms */
</style>
