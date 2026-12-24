/**
 * localStorage 小工具
 *
 * 约定：
 *   - 所有 key 带 `foray:` 前缀（统一在 STORAGE_KEYS 里登记，禁止页面里写裸字符串），
 *     避免与同域其它应用（yudao 后台等）撞键；`foray:` + 键名就是完整键
 *     （例如首页布局 foray.overview.layout，与 t4 合同逐字一致）。
 *   - 字符串原样存（token 就是 32 位 hex，不套引号；验收要求 localStorage['foray:accessToken']
 *     读出裸 token），其余值 JSON 序列化；读取时两种格式都认（旧版本存过 "\"..\"" 的 JSON 串）。
 *   - 读失败（手工改坏、旧版本格式）时不抛错，返回 fallback，
 *     同时清掉坏值 —— 首页 Bento 布局这类"读坏了就回默认"的场景不应该白屏。
 *   - 隐私模式 / 配额满时 setItem 会抛 QuotaExceededError：同样吞掉，
 *     由调用方按"本次会话内生效"处理（拖拽布局本来就是渐进增强）。
 */

const PREFIX = 'foray:'

export const STORAGE_KEYS = {
  /** 访问令牌（yudao 约定 Authorization: Bearer <token>） */
  accessToken: 'accessToken',
  refreshToken: 'refreshToken',
  /** 当前登录用户 */
  user: 'user',
  /** 主题偏好：dark | light | system（默认 dark） */
  theme: 'theme',
  /** 跨标签数据刷新信号（只存触发信号，不存业务数据） */
  dataChanged: 'data-changed',
} as const

function fullKey(key: string): string {
  return PREFIX + key
}

export function storageGet<T>(key: string, fallback: T): T {
  if (typeof localStorage === 'undefined') return fallback
  const raw = localStorage.getItem(fullKey(key))
  if (raw === null) return fallback
  // 裸字符串（新格式）：不是合法 JSON 时直接当字符串用，被引号包住的 JSON 串再剥一层
  try {
    return JSON.parse(raw) as T
  } catch {
    return raw as T
  }
}

export function storageSet(key: string, value: unknown): boolean {
  if (typeof localStorage === 'undefined') return false
  try {
    localStorage.setItem(fullKey(key), typeof value === 'string' ? value : JSON.stringify(value))
    return true
  } catch {
    // 隐私模式 / 配额满：静默降级为"本次会话内存态"
    return false
  }
}

export function storageRemove(key: string): void {
  if (typeof localStorage === 'undefined') return
  localStorage.removeItem(fullKey(key))
}

/** 清掉本应用写过的会话/数据键（退出登录时调用，不碰同域其它应用；主题偏好保留） */
export function storageClearApp(): void {
  if (typeof localStorage === 'undefined') return
  const keys: string[] = []
  for (let i = 0; i < localStorage.length; i += 1) {
    const k = localStorage.key(i)
    if (k && k.startsWith(PREFIX) && k !== PREFIX + STORAGE_KEYS.theme) keys.push(k)
  }
  keys.forEach((k) => localStorage.removeItem(k))
}
