/**
 * 应用外壳状态（Pinia）
 *   - sidebarCollapsed：桌面端（≥768px）手工折叠侧栏
 *   - mobileNavOpen：移动端（<768px）抽屉开关；路由切换后自动关闭
 */
import { defineStore } from 'pinia'
import { ref } from 'vue'

export const useAppStore = defineStore('app', () => {
  const sidebarCollapsed = ref(false)
  const mobileNavOpen = ref(false)

  function toggleSidebar() {
    sidebarCollapsed.value = !sidebarCollapsed.value
  }

  function openMobileNav() {
    mobileNavOpen.value = true
  }

  function closeMobileNav() {
    mobileNavOpen.value = false
  }

  return { sidebarCollapsed, mobileNavOpen, toggleSidebar, openMobileNav, closeMobileNav }
})
