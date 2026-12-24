/**
 * 主题偏好（dark | light | system）—— A3 §3.1
 *
 * 首帧由 index.html 内联脚本完成；本模块负责运行时的状态、切换、持久化与系统监听。
 * 存储 key：localStorage['foray:theme']（裸字符串），无效/读写失败回退 dark。
 */
import { computed, readonly, ref, type ComputedRef, type Ref } from 'vue'
import { storageGet, storageSet, STORAGE_KEYS } from './storage'

export type ThemePreference = 'dark' | 'light' | 'system'
export type ResolvedTheme = 'dark' | 'light'

export const DEFAULT_THEME: ThemePreference = 'dark'
export const THEME_BG: Record<ResolvedTheme, string> = {
  dark: '#1c1c1e',
  light: '#f2f2f7',
}
const THEME_QUERY = '(prefers-color-scheme: dark)'

function isPreference(value: unknown): value is ThemePreference {
  return value === 'dark' || value === 'light' || value === 'system'
}

function systemIsDark(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  return window.matchMedia(THEME_QUERY).matches
}

export function readThemePreference(): ThemePreference {
  const stored = storageGet<string>(STORAGE_KEYS.theme, DEFAULT_THEME)
  return isPreference(stored) ? stored : DEFAULT_THEME
}

export function resolveTheme(preference: ThemePreference): ResolvedTheme {
  if (preference === 'system') return systemIsDark() ? 'dark' : 'light'
  return preference
}

/** 把解析结果写到 <html>、meta theme-color 与首帧背景色 */
function paintTheme(preference: ThemePreference, resolved: ResolvedTheme): void {
  if (typeof document === 'undefined') return
  const root = document.documentElement
  root.classList.toggle('dark', resolved === 'dark')
  root.dataset.theme = resolved
  root.dataset.themePref = preference
  root.style.colorScheme = resolved
  root.style.backgroundColor = THEME_BG[resolved]
  const meta = document.querySelector('meta[name="theme-color"]')
  if (meta) meta.setAttribute('content', THEME_BG[resolved])
}

const preference = ref<ThemePreference>(readThemePreference())
let started = false
let mediaQuery: MediaQueryList | null = null
let mediaListener: ((event: MediaQueryListEvent) => void) | null = null
let storageListener: ((event: StorageEvent) => void) | null = null

function handleSystemChange(): void {
  if (preference.value !== 'system') return
  paintTheme(preference.value, resolveTheme('system'))
}

function handleStorage(event: StorageEvent): void {
  if (event.key !== `foray:${STORAGE_KEYS.theme}`) return
  const next = isPreference(event.newValue) ? event.newValue : DEFAULT_THEME
  preference.value = next
  paintTheme(next, resolveTheme(next))
}

/** 启动运行时监听；必须在 app.mount 前调用一次（可重复调用）。 */
export function initTheme(): void {
  if (typeof window === 'undefined') return
  preference.value = readThemePreference()

  if (!started) {
    started = true
    mediaQuery = window.matchMedia(THEME_QUERY)
    mediaListener = () => handleSystemChange()
    if (typeof mediaQuery.addEventListener === 'function') {
      mediaQuery.addEventListener('change', mediaListener)
    } else {
      // 旧 Safari 兜底
      mediaQuery.addListener(mediaListener)
    }
    storageListener = (event) => handleStorage(event)
    window.addEventListener('storage', storageListener)
  }

  paintTheme(preference.value, resolveTheme(preference.value))
}

/** 切换偏好：立即生效 + 持久化，不刷新页面。 */
export function setThemePreference(next: ThemePreference): void {
  const safe = isPreference(next) ? next : DEFAULT_THEME
  preference.value = safe
  storageSet(STORAGE_KEYS.theme, safe)
  paintTheme(safe, resolveTheme(safe))
}

export function useTheme(): {
  preference: Readonly<Ref<ThemePreference>>
  resolved: ComputedRef<ResolvedTheme>
  setPreference: (next: ThemePreference) => void
} {
  const resolved = computed<ResolvedTheme>(() => resolveTheme(preference.value))
  return {
    preference: readonly(preference) as Readonly<Ref<ThemePreference>>,
    resolved,
    setPreference: setThemePreference,
  }
}

export const THEME_OPTIONS: ReadonlyArray<{ value: ThemePreference; label: string }> = [
  { value: 'dark', label: '深色' },
  { value: 'light', label: '浅色' },
  { value: 'system', label: '跟随系统' },
]
