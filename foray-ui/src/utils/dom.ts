/**
 * Foray OA — DOM 小工具
 */
import { onBeforeUnmount, onMounted, ref, type Ref } from 'vue'

/** 是否为窄屏（<768px）：外壳抽屉、Bento 紧凑排版都用它 */
export function useMediaQuery(query: string): Ref<boolean> {
  const matches = ref(false)
  let mql: MediaQueryList | null = null

  const update = (e: MediaQueryList | MediaQueryListEvent) => {
    matches.value = e.matches
  }

  onMounted(() => {
    if (typeof window === 'undefined' || !window.matchMedia) return
    mql = window.matchMedia(query)
    matches.value = mql.matches
    mql.addEventListener('change', update)
  })

  onBeforeUnmount(() => {
    mql?.removeEventListener('change', update)
  })

  return matches
}

/** 生成幂等键（打卡等写操作的服务端去重键） */
export function createRequestId(prefix = 'req'): string {
  const cryptoObj = globalThis.crypto as Crypto | undefined
  if (cryptoObj?.randomUUID) return `${prefix}-${cryptoObj.randomUUID()}`
  return `${prefix}-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`
}

/** 是否在 macOS 上（快捷键提示文案用 ⌘，其它平台 Ctrl） */
export const isMac = typeof navigator !== 'undefined' && /Mac|iPhone|iPad/.test(navigator.platform)
