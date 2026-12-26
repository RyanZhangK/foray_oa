/**
 * 跨视图刷新协调器（A3 §5.4）
 *
 * - 同页：window CustomEvent('foray:data-changed')
 * - 跨标签：localStorage['foray:data-changed'] + BroadcastChannel('foray:data-changed')
 * - 可见页每 60s 低频重取；隐藏暂停；visible/focus 被动触发 ≥30s 节流
 * - 显式事件/写操作立即重取、不节流、同 tick 合并；in-flight 由调用方 dirty 补齐
 * - 上海午夜强制重取；隐藏期间的事件在转可见后立即补取
 *
 * 不新增后端接口，不承载业务数据。
 */
import { storageSet, STORAGE_KEYS } from './storage'

export type DataDomain = 'finance' | 'attendance' | 'schedule' | 'work'
export type DataChangeReason = 'mutation' | 'settle' | 'rollover'
export type RefreshReason =
  | 'mutation'
  | 'settle'
  | 'rollover'
  | 'visible'
  | 'focus'
  | 'poll'
  | 'midnight'
  | 'event'

export interface DataChangedDetail {
  domain: DataDomain
  at: number
  reason?: DataChangeReason
  source?: string
  nonce?: string
}

export interface RefreshSubscriber {
  /** 默认 'all'；'all' 接收所有域的显式事件，也接收周期/被动/午夜刷新 */
  domain?: DataDomain | 'all'
  onRefresh: (payload: { reason: RefreshReason; detail?: DataChangedDetail }) => void
  /** 可选：被动触发（visible/focus）是否允许；默认按 30s 节流兜底 */
  canPassiveRefresh?: () => boolean
}

export interface DataChangedOptions {
  domain?: DataDomain | 'all'
}

export const REFRESH_INTERVAL_MS = 60_000
export const PASSIVE_MIN_AGE_MS = 30_000
export const EVENT_COALESCE_MS = 50
const STORAGE_KEY = `foray:${STORAGE_KEYS.dataChanged}`
const EVENT_NAME = 'foray:data-changed'
const CHANNEL_NAME = 'foray:data-changed'
const SHANGHAI = 'Asia/Shanghai'

export function todayShanghai(now: Date = new Date()): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: SHANGHAI }).format(now)
}

export function msUntilNextShanghaiMidnight(now: Date = new Date()): number {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: SHANGHAI,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(now)
  const value = (type: string) => Number(parts.find((part) => part.type === type)?.value ?? 0)
  const year = value('year')
  const month = value('month')
  const day = value('day')
  // Asia/Shanghai 无夏令时，固定 UTC+8；下一次当地 00:00 = 当日 16:00 UTC
  const nextMidnightUtc = Date.UTC(year, month - 1, day) + 24 * 60 * 60 * 1000 - 8 * 60 * 60 * 1000
  return Math.max(0, nextMidnightUtc - now.getTime())
}

const subscribers = new Set<RefreshSubscriber>()
const handlers = new Set<{ handler: (detail: DataChangedDetail) => void; domain: DataDomain | 'all' }>()
const lastPassiveBySubscriber = new WeakMap<RefreshSubscriber, number>()
const seenNonces = new Map<string, number>()

let started = false
let channel: BroadcastChannel | null = null
let intervalId: ReturnType<typeof setInterval> | null = null
let midnightId: ReturnType<typeof setTimeout> | null = null
let explicitTimer: ReturnType<typeof setTimeout> | null = null
let pendingExplicit: DataChangedDetail[] = []
let pendingHidden: DataChangedDetail[] = []
let lastKnownDate = todayShanghai()
let visibilityBound = false
let focusBound = false
let windowListenerBound = false

function isDomain(value: unknown): value is DataDomain {
  return value === 'finance' || value === 'attendance' || value === 'schedule' || value === 'work'
}

function isValidDetail(value: unknown): value is DataChangedDetail {
  if (!value || typeof value !== 'object') return false
  const detail = value as Partial<DataChangedDetail>
  return isDomain(detail.domain) && typeof detail.at === 'number'
}

function matches(domain: DataDomain | 'all' | undefined, target: DataDomain): boolean {
  return !domain || domain === 'all' || domain === target
}

function isHidden(): boolean {
  return typeof document !== 'undefined' && document.visibilityState === 'hidden'
}

function isVisible(): boolean {
  return !isHidden()
}

function pruneNonces(now: number) {
  for (const [nonce, at] of seenNonces) {
    if (now - at > 2_000) seenNonces.delete(nonce)
  }
}

function callSafely(fn: () => void) {
  try {
    fn()
  } catch {
    // 单个订阅者/处理器失败不应中断其它刷新
  }
}

function receiveDetail(detail: DataChangedDetail, source: 'same-page' | 'storage' | 'channel') {
  if (!isValidDetail(detail)) return
  const now = Date.now()
  if (detail.nonce) {
    pruneNonces(now)
    if (seenNonces.has(detail.nonce)) return
    seenNonces.set(detail.nonce, now)
  }
  if (isHidden()) {
    pendingHidden.push(detail)
    return
  }
  pendingExplicit.push(detail)
  if (!explicitTimer) {
    explicitTimer = setTimeout(flushExplicit, EVENT_COALESCE_MS)
  }
  void source
}

function flushExplicit() {
  explicitTimer = null
  if (pendingExplicit.length === 0) return
  const details = pendingExplicit
  pendingExplicit = []
  if (isHidden()) {
    pendingHidden.push(...details)
    return
  }
  dispatchExplicitNow(details)
}

function dispatchExplicitNow(details: DataChangedDetail[]) {
  if (details.length === 0) return
  const domains = new Set(details.map((detail) => detail.domain))
  const last = details[details.length - 1]!
  for (const subscriber of Array.from(subscribers)) {
    const domain = subscriber.domain ?? 'all'
    if (domain !== 'all' && !domains.has(domain)) continue
    const relevant = domain === 'all' ? last : [...details].reverse().find((d) => d.domain === domain) ?? last
    callSafely(() => subscriber.onRefresh({ reason: relevant.reason ?? 'mutation', detail: relevant }))
  }
  for (const entry of Array.from(handlers)) {
    const relevant = [...details].reverse().find((detail) => matches(entry.domain, detail.domain))
    if (relevant) callSafely(() => entry.handler(relevant))
  }
}

function triggerPassive(reason: 'visible' | 'focus') {
  const now = Date.now()
  for (const subscriber of Array.from(subscribers)) {
    const allowed = subscriber.canPassiveRefresh
      ? subscriber.canPassiveRefresh()
      : now - (lastPassiveBySubscriber.get(subscriber) ?? 0) >= PASSIVE_MIN_AGE_MS
    if (!allowed) continue
    lastPassiveBySubscriber.set(subscriber, now)
    callSafely(() => subscriber.onRefresh({ reason }))
  }
}

function forceRefresh(reason: 'midnight') {
  for (const subscriber of Array.from(subscribers)) {
    callSafely(() => subscriber.onRefresh({ reason }))
  }
}

function checkShanghaiDate(): boolean {
  const today = todayShanghai()
  if (today === lastKnownDate) return false
  lastKnownDate = today
  forceRefresh('midnight')
  return true
}

function startTimers() {
  stopTimers()
  if (!started || isHidden()) return
  intervalId = setInterval(() => {
    if (!isVisible()) return
    // 周期触发前先比较上海日期（覆盖休眠/时钟调整）；日期变化已是强制重取，不叠加 poll
    if (checkShanghaiDate()) return
    for (const subscriber of Array.from(subscribers)) {
      callSafely(() => subscriber.onRefresh({ reason: 'poll' }))
    }
  }, REFRESH_INTERVAL_MS)
  scheduleMidnight()
}

function stopTimers() {
  if (intervalId) {
    clearInterval(intervalId)
    intervalId = null
  }
  if (midnightId) {
    clearTimeout(midnightId)
    midnightId = null
  }
}

function scheduleMidnight() {
  if (midnightId) clearTimeout(midnightId)
  midnightId = setTimeout(() => {
    midnightId = null
    if (!started || isHidden()) return
    lastKnownDate = todayShanghai()
    forceRefresh('midnight')
    scheduleMidnight()
  }, msUntilNextShanghaiMidnight())
}

function onVisibilityChange() {
  if (!started) return
  if (isHidden()) {
    stopTimers()
    return
  }
  // 转可见：补隐藏期间的显式事件；检查上海日期；否则做被动刷新（≥30s）
  startTimers()
  let forced = false
  if (pendingHidden.length > 0) {
    const details = pendingHidden
    pendingHidden = []
    dispatchExplicitNow(details)
    forced = true
  }
  if (checkShanghaiDate()) forced = true
  if (!forced) triggerPassive('visible')
}

function onFocus() {
  if (!started || isHidden()) return
  if (checkShanghaiDate()) return
  if (pendingHidden.length > 0) {
    const details = pendingHidden
    pendingHidden = []
    dispatchExplicitNow(details)
    return
  }
  triggerPassive('focus')
}

function onStorage(event: StorageEvent) {
  if (event.key !== STORAGE_KEY || !event.newValue) return
  try {
    const parsed = JSON.parse(event.newValue) as unknown
    if (isValidDetail(parsed)) receiveDetail(parsed, 'storage')
  } catch {
    // 忽略损坏的跨标签信号
  }
}

function onWindowEvent(event: Event) {
  const detail = (event as CustomEvent<unknown>).detail
  if (isValidDetail(detail)) receiveDetail(detail, 'same-page')
}

function start() {
  if (started) return
  started = true
  lastKnownDate = todayShanghai()
  if (typeof window !== 'undefined') {
    if (!windowListenerBound) {
      window.addEventListener(EVENT_NAME, onWindowEvent)
      window.addEventListener('storage', onStorage)
      windowListenerBound = true
    }
    if (!focusBound) {
      window.addEventListener('focus', onFocus)
      focusBound = true
    }
    if (!visibilityBound && typeof document !== 'undefined') {
      document.addEventListener('visibilitychange', onVisibilityChange)
      visibilityBound = true
    }
    if (typeof BroadcastChannel !== 'undefined') {
      try {
        channel = new BroadcastChannel(CHANNEL_NAME)
        channel.onmessage = (event: MessageEvent<unknown>) => {
          if (isValidDetail(event.data)) receiveDetail(event.data, 'channel')
        }
      } catch {
        channel = null
      }
    }
  }
  startTimers()
}

function stop() {
  if (!started) return
  started = false
  stopTimers()
  if (explicitTimer) {
    clearTimeout(explicitTimer)
    explicitTimer = null
  }
  pendingExplicit = []
  pendingHidden = []
  if (typeof window !== 'undefined') {
    if (windowListenerBound) {
      window.removeEventListener(EVENT_NAME, onWindowEvent)
      window.removeEventListener('storage', onStorage)
      windowListenerBound = false
    }
    if (focusBound) {
      window.removeEventListener('focus', onFocus)
      focusBound = false
    }
    if (visibilityBound && typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', onVisibilityChange)
      visibilityBound = false
    }
  }
  if (channel) {
    try {
      channel.close()
    } catch {
      // ignore
    }
    channel = null
  }
  seenNonces.clear()
}

function maybeStart() {
  if (!started && (subscribers.size > 0 || handlers.size > 0)) start()
}

function maybeStop() {
  if (started && subscribers.size === 0 && handlers.size === 0) stop()
}

/**
 * 写操作成功后调用：同页 CustomEvent + 跨标签 storage/BroadcastChannel。
 * 显式事件不走 30s 节流；同 tick 由协调器合并（≤200ms）。
 */
export function notifyDataChanged(
  domain: DataDomain,
  detail: { reason?: DataChangeReason; source?: string } = {},
): DataChangedDetail {
  const payload: DataChangedDetail = {
    domain,
    at: Date.now(),
    ...(detail.reason ? { reason: detail.reason } : {}),
    ...(detail.source ? { source: detail.source } : {}),
    nonce: `${Date.now()}-${Math.random().toString(36).slice(2)}`,
  }
  if (typeof window !== 'undefined') {
    try {
      window.dispatchEvent(new CustomEvent(EVENT_NAME, { detail: payload }))
    } catch {
      // 环境不支持 CustomEvent 时仍向其它标签广播
    }
  }
  storageSet(STORAGE_KEYS.dataChanged, payload)
  if (channel) {
    try {
      channel.postMessage(payload)
    } catch {
      // BroadcastChannel 失败不影响 storage 通道
    }
  }
  return payload
}

/** 低层订阅：只接收显式数据变更事件（同页/跨标签），合并 ≤200ms。 */
export function onDataChanged(
  handler: (detail: DataChangedDetail) => void,
  options: DataChangedOptions = {},
): () => void {
  const entry = { handler, domain: options.domain ?? 'all' }
  handlers.add(entry)
  maybeStart()
  return () => {
    handlers.delete(entry)
    maybeStop()
  }
}

/**
 * 供 useResource / 工作台协调器使用：接收显式事件、60s 周期、visible/focus、上海午夜。
 * 隐藏期间不调用；转可见后的事件、日期变化会以显式/午夜原因补发。
 */
export function subscribeRefresh(subscriber: RefreshSubscriber): () => void {
  subscribers.add(subscriber)
  maybeStart()
  return () => {
    subscribers.delete(subscriber)
    maybeStop()
  }
}

/** 测试/低频页面用：当前是否已启动（不用于业务逻辑）。 */
export function isRefreshBusStarted(): boolean {
  return started
}
