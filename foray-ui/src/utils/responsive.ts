/**
 * 视口断点与响应式工具（A3 §3.3）
 *
 * 手机 <768；平板 768–1023；普通桌面 1024–1439；宽屏 ≥1440。
 * CSS 层唯一真源是 design-tokens.css / tokens.scss；这里给 JS 逻辑使用。
 */
import { computed, onBeforeUnmount, onMounted, ref, type ComputedRef, type Ref } from 'vue'

export const VIEWPORT = {
  phoneMax: 767,
  tabletMin: 768,
  desktopMin: 1024,
  wideMin: 1440,
} as const

export type ViewportTier = 'phone' | 'tablet' | 'desktop' | 'wide'

export function viewportTier(width: number): ViewportTier {
  if (width < VIEWPORT.tabletMin) return 'phone'
  if (width < VIEWPORT.desktopMin) return 'tablet'
  if (width < VIEWPORT.wideMin) return 'desktop'
  return 'wide'
}

/** 当前窗口宽度（px）；监听 resize/orientationchange，rAF 合并，卸载清理。SSR 默认 1440。 */
export function useViewportWidth(): Ref<number> {
  const width = ref(typeof window === 'undefined' ? VIEWPORT.wideMin : window.innerWidth || VIEWPORT.wideMin)
  let frame = 0

  function apply() {
    if (frame) return
    frame = requestAnimationFrame(() => {
      frame = 0
      width.value = window.innerWidth || 0
    })
  }

  onMounted(() => {
    width.value = window.innerWidth || VIEWPORT.wideMin
    window.addEventListener('resize', apply, { passive: true })
    window.addEventListener('orientationchange', apply)
  })

  onBeforeUnmount(() => {
    window.removeEventListener('resize', apply)
    window.removeEventListener('orientationchange', apply)
    if (frame) cancelAnimationFrame(frame)
  })

  return width
}

export function useViewportTier(): ComputedRef<ViewportTier> {
  const width = useViewportWidth()
  return computed(() => viewportTier(width.value))
}
