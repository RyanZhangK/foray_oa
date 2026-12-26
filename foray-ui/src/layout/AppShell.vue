<script setup lang="ts">
/**
 * 应用外壳：左侧 240px 毛玻璃侧栏 + 右侧内容
 *
 * 结构上先把「毛玻璃底板 + 光晕」铺满视口，侧栏与内容浮在上面 —— 这样 backdrop-filter
 * 真的叠在页面上（而不是叠在纯色 body 上、看起来像没用）。
 *
 * <768px：侧栏变成抽屉（遮罩 + Esc 关闭 + 路由切换自动关），顶栏出现菜单按钮。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch, type CSSProperties } from 'vue'
import { RouterView, useRoute } from 'vue-router'
import ShellSidebar from './ShellSidebar.vue'
import ShellTopbar from './ShellTopbar.vue'
import { useAppStore } from '@/stores/app'
import { useUserStore } from '@/stores/user'
import { storageGet, STORAGE_KEYS } from '@/utils/storage'
import { useViewportWidth, VIEWPORT } from '@/utils/responsive'

const appStore = useAppStore()
const route = useRoute()
const userStore = useUserStore()

/**
 * 冷启动补拉用户信息。
 *
 * 守卫只认 token 在不在，不认 store 有没有人 —— 刷新页面后 token 还在、store 是空的，
 * 侧栏就会一直显示「未登录 / 未分配部门」，权限列表也是空的（空列表在 hasPermission 里
 * 等于全放行，看着没坏，其实是隐患）。这里补一次，失败直接丢给 401 拦截器处理，
 * 不让外壳因此卡在骨架屏。
 */
onMounted(() => {
  if (storageGet<string>(STORAGE_KEYS.accessToken, '') && !userStore.user) {
    void userStore.fetchInfo().catch(() => undefined)
  }
})

/** 当前路由的导航分组 key（概览/日程/考勤/采购） */
const activeNav = computed(() => (route.meta.nav as string | undefined) ?? '')

const drawerEl = ref<HTMLElement | null>(null)

/** 断点由 JS 算：<1024 单列 + 抽屉 + 顶栏（A3 §8.1；不依赖 SFC 媒体查询） */
const viewportWidth = useViewportWidth()
const compact = computed(() => viewportWidth.value < VIEWPORT.desktopMin)
const mainEl = ref<HTMLElement | null>(null)

const shellStyle = computed<CSSProperties>(() =>
  compact.value
    ? {
        gridTemplateColumns: 'minmax(0, 1fr)',
        gridTemplateRows: 'auto minmax(0, 1fr)',
        gridTemplateAreas: "'topbar' 'main'",
      }
    : {
        gridTemplateColumns: 'var(--layout-sidebar-width) minmax(0, 1fr)',
        gridTemplateRows: '100vh',
        gridTemplateAreas: "'sidebar main'",
      },
)
const mainStyle = computed<CSSProperties>(() =>
  compact.value
    ? { height: 'auto', minHeight: '100vh', overflow: 'visible' }
    : { height: '100vh', overflowY: 'auto' },
)

const FOCUSABLE = 'a[href], button:not([disabled]), [tabindex]:not([tabindex="-1"])'
/** 打开抽屉前的焦点：关闭后要还回去 */
let returnFocusTo: HTMLElement | null = null

// 抽屉打开：锁滚动 + Esc 关闭 + 焦点陷阱 + 关闭后把焦点还给打开它的按钮
watch(
  () => appStore.mobileNavOpen,
  async (open) => {
    document.body.style.overflow = open ? 'hidden' : ''
    if (open) {
      // 记下"当时是谁按的菜单"：抽屉一开焦点就进抽屉了，之后再取就晚了
      if (!returnFocusTo) {
        returnFocusTo = document.activeElement instanceof HTMLElement ? document.activeElement : null
      }
      await nextTick()
      focusFirstItem()
    } else {
      const back = returnFocusTo
      returnFocusTo = null
      // :inert 是异步摘掉的（浏览器要到下一帧才允许聚焦），所以等一拍再还焦点
      requestAnimationFrame(() => {
        if (back && document.contains(back)) back.focus()
      })
    }
  },
)

/** Tab / Shift+Tab 在抽屉里循环，不跑回页面内容 */
function trapTab(e: KeyboardEvent) {
  const root = drawerEl.value
  if (!root) return
  const items = Array.from(root.querySelectorAll<HTMLElement>(FOCUSABLE)).filter(
    (el) => el.offsetParent !== null,
  )
  if (items.length === 0) return
  const first = items[0]!
  const last = items[items.length - 1]!
  const active = document.activeElement
  if (e.shiftKey && (active === first || !root.contains(active))) {
    e.preventDefault()
    last.focus()
  } else if (!e.shiftKey && (active === last || !root.contains(active))) {
    e.preventDefault()
    first.focus()
  }
}

function focusFirstItem() {
  drawerEl.value?.querySelector<HTMLElement>(FOCUSABLE)?.focus()
}

function onKeydown(e: KeyboardEvent) {
  if (!appStore.mobileNavOpen) return
  if (e.key === 'Escape') {
    appStore.closeMobileNav()
    return
  }
  if (e.key === 'Tab') trapTab(e)
}

window.addEventListener('keydown', onKeydown)
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  document.body.style.overflow = ''
})

// 路由变化时收起抽屉（移动端）并复位滚动（A3 §8.1）
watch(
  () => route.fullPath,
  async () => {
    if (appStore.mobileNavOpen) appStore.closeMobileNav()
    await nextTick()
    if (mainEl.value) mainEl.value.scrollTop = 0
    if (typeof window !== 'undefined') window.scrollTo({ top: 0, left: 0, behavior: 'auto' })
  },
)
</script>

<template>
  <div class="shell" :style="shellStyle" :data-compact="compact ? 'true' : undefined">
    <a class="shell__skip" href="#main-content">跳到主要内容</a>
    <div class="shell__atmos" aria-hidden="true">
      <span class="shell__glow shell__glow--a" />
      <span class="shell__glow shell__glow--b" />
    </div>

    <ShellTopbar v-if="compact" :active-nav="activeNav" :menu-disabled="appStore.mobileNavOpen" />

    <!-- 桌面端侧栏 -->
    <aside v-if="!compact" class="shell__sidebar shell__sidebar--desktop" aria-label="主导航">
      <ShellSidebar :active-nav="activeNav" />
    </aside>

    <!-- 移动端抽屉 -->
    <Transition name="drawer">
      <div v-if="appStore.mobileNavOpen" class="shell__overlay-layer" @click.self="appStore.closeMobileNav()">
        <div ref="drawerEl" class="shell__drawer" role="dialog" aria-modal="true" aria-label="主导航">
          <ShellSidebar :active-nav="activeNav" closable @navigate="appStore.closeMobileNav()" />
        </div>
      </div>
    </Transition>

    <main
      id="main-content"
      ref="mainEl"
      class="shell__main"
      tabindex="-1"
      :style="mainStyle"
      :inert="appStore.mobileNavOpen || undefined"
    >
      <RouterView />
    </main>
  </div>
</template>

<style scoped lang="scss">
.shell {
  position: relative;
  min-height: 100vh;
  isolation: isolate;
  display: grid;
  grid-template-columns: var(--layout-sidebar-width) minmax(0, 1fr);
  grid-template-rows: 100vh;
  grid-template-areas: 'sidebar main';
}

/*
 * 外壳的两个断点写在 style 属性里（由模板按 768px 计算）而不是 @media：
 * 这个构建组合下 SFC 的 @media 规则在浏览器里不被应用（t4 踩过一次，产物里有语句但不生效），
 * 外壳的分栏一旦失效就是"侧栏吃掉整个视口"，所以这里宁可走内联。
 */
.shell__topbar-slot {
  display: none;
}

.shell__skip {
  position: absolute;
  left: 8px;
  top: -48px;
  z-index: 1000;
  padding: 10px 14px;
  border-radius: var(--radius-md);
  background: var(--color-surface);
  color: var(--color-fg);
  font-size: var(--font-size-13);
  text-decoration: none;
  transition: top var(--duration-fast) var(--ease-out);
}

.shell__skip:focus-visible {
  top: 8px;
}

/* 底板与光晕：侧栏毛玻璃的真实背景 */
.shell__atmos {
  position: fixed;
  inset: 0;
  z-index: -1;
  background-color: var(--color-bg);
  overflow: hidden;
  pointer-events: none;
}

.shell__glow {
  position: absolute;
  border-radius: 50%;
  filter: blur(120px);
  opacity: 0.55;

  &--a {
    width: 46vw;
    height: 46vw;
    left: 6vw;
    top: -14vw;
    background: radial-gradient(circle, rgba(77, 163, 255, 0.22) 0%, rgba(77, 163, 255, 0) 70%);
  }

  &--b {
    width: 38vw;
    height: 38vw;
    right: -6vw;
    bottom: -12vw;
    background: radial-gradient(circle, rgba(255, 107, 98, 0.12) 0%, rgba(255, 107, 98, 0) 70%);
  }
}

.shell__sidebar--desktop {
  grid-area: sidebar;
  width: var(--layout-sidebar-width);
  height: 100vh;
  position: sticky;
  top: 0;
  border-right: 1px solid var(--color-line);
  background: var(--color-glass);
  backdrop-filter: var(--backdrop-glass);
  -webkit-backdrop-filter: var(--backdrop-glass);
  z-index: var(--z-sidebar);
}

@supports not (backdrop-filter: blur(1px)) {
  .shell__sidebar--desktop {
    background: var(--color-surface-sunken);
  }
}

.shell__main {
  grid-area: main;
  min-width: 0;
  height: 100vh;
  overflow-y: auto;
  overscroll-behavior: contain;
}

/* ---------- 移动端抽屉 ---------- */
.shell__overlay-layer {
  position: fixed;
  inset: 0;
  z-index: var(--z-overlay);
  /* 遮罩压暗但不把页面糊死：抽屉要能透过它看见底下的内容，毛玻璃才有东西可糊 */
  background: rgba(0, 0, 0, 0.38);
  display: flex;
}

.shell__drawer {
  width: min(288px, 90vw);
  height: 100%;
  border-right: 1px solid var(--color-line-strong);
  /* 毛玻璃要糊到页面上：底色必须半透明（--color-glass-raise，§11.6 浮层口径）。
     这里原来用不透明的 surface-sunken，backdrop-filter 底下什么都没有，等于没开。 */
  background: var(--color-glass-raise);
  box-shadow: var(--elevation-sheet);
  backdrop-filter: var(--backdrop-glass);
  -webkit-backdrop-filter: var(--backdrop-glass);
  overflow-y: auto;
}

@supports not (backdrop-filter: blur(1px)) {
  .shell__drawer {
    background: var(--color-surface-raised);
  }
}

.drawer-enter-active,
.drawer-leave-active {
  /* 只淡入淡出：不用 transform（合同禁止位移动效）。
     上一版这里给抽屉写了 200ms 的 translateX 过渡，属禁用项，删掉。 */
  transition: opacity var(--duration-base) var(--ease-out);
}

.drawer-enter-from,
.drawer-leave-to {
  opacity: 0;
}

/* 动效降级：SFC 里 @media 的 scoped 规则在本构建实测不生效（见 DsBentoCard 的说明），
   抽屉的降级同样交给 token 层的全局规则：design-tokens.css 的 reduced-motion 块把所有
   过渡/动画压到 1ms，抽屉直接出现在终点位置，不播位移动画。 */
</style>
