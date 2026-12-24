/**
 * 读/写资源状态助手（A3 §5.4 / §7）
 *
 * useResource：
 *   - 向后兼容 `{ data, error, loading, retry }`，新增 `refreshing` / `loaded`
 *   - 同 key 重拉保留旧 data，`loading` 只在首次/换 key 时为 true，其余为 `refreshing`
 *   - 晚到响应/错误以请求序号守卫，不覆盖新结果
 *   - 错误统一经 `toUserMessage` 归一化，不把技术文案带上屏
 *   - 已接入刷新协调器：显式 `foray:data-changed`（同页/跨标签）、可见页 60s 低频、
 *     visible/focus（≥30s 节流）、上海午夜；卸载时自动退订
 * useAction：busy 防重入；失败文案同样归一化。
 */
import { getCurrentScope, onScopeDispose, ref, shallowRef, watch, type ShallowRef } from 'vue'
import { toUserMessage } from './error'
import {
  subscribeRefresh,
  type DataDomain,
  type RefreshReason,
} from './refreshBus'

export interface ResourceOptions {
  /** 显式数据变更事件域；默认 'all'（任意域事件均可触发重取，由 60s/被动节流兜底） */
  domain?: DataDomain | 'all'
  /** 资源是否启用（默认 true）；禁用时不发请求、不参与自动刷新 */
  enabled?: () => boolean
}

function keySignature(value: unknown): string {
  try {
    return JSON.stringify(value) ?? String(value)
  } catch {
    return String(value)
  }
}

export function useResource<T>(
  read: () => Promise<T>,
  key: () => unknown = () => true,
  options: ResourceOptions = {},
) {
  const data = shallowRef<T>() as ShallowRef<T | undefined>
  const error = ref('')
  const loading = ref(false)
  const refreshing = ref(false)
  const loaded = ref(false)
  const version = ref(0)

  let seq = 0
  let lastKey = ''
  let pendingRefresh = false
  let disposed = false

  function enabled() {
    return options.enabled ? options.enabled() : true
  }

  async function load(isRefresh: boolean) {
    if (!enabled()) return
    const current = ++seq
    if (isRefresh && data.value !== undefined) {
      refreshing.value = true
    } else {
      loading.value = true
    }
    try {
      const value = await read()
      if (value == null) throw new Error('数据缺失')
      if (current !== seq || disposed) return
      data.value = value
      loaded.value = true
      error.value = ''
    } catch (e) {
      if (current !== seq || disposed) return
      error.value = toUserMessage(e, '加载失败')
    } finally {
      if (current === seq) {
        loading.value = false
        refreshing.value = false
        if (pendingRefresh) {
          pendingRefresh = false
          void triggerRefresh()
        }
      }
    }
  }

  /** 同 key 重取：保留旧值，晚到守卫由 seq 保证。 */
  async function triggerRefresh() {
    if (!enabled()) return
    if (loading.value || refreshing.value) {
      pendingRefresh = true
      return
    }
    await load(true)
  }

  function retry() {
    version.value++
  }

  watch(
    [key, version],
    async (_, __, onCleanup) => {
      let alive = true
      onCleanup(() => {
        alive = false
      })
      const signature = keySignature(key())
      const sameKey = signature === lastKey && loaded.value
      lastKey = signature
      if (sameKey) {
        // 同 key 重试/事件刷新：保留旧数据，仅显示刷新中
        await triggerRefresh()
      } else {
        // 换 key / 首次：清空旧视图，进入 loading（避免展示上一个筛选的结果）
        data.value = undefined
        loaded.value = false
        error.value = ''
        await load(false)
      }
      if (!alive) return
    },
    { immediate: true, flush: 'sync' },
  )

  function onRefresh(reason: RefreshReason) {
    if (!enabled()) return
    if (reason === 'midnight' || reason === 'rollover') {
      // 日期变化时 key() 可能已变；交给 watch 统一判断，不绕过键比较
      version.value++
      return
    }
    void triggerRefresh()
  }

  if (getCurrentScope()) {
    const unsubscribe = subscribeRefresh({
      domain: options.domain ?? 'all',
      onRefresh: ({ reason }) => onRefresh(reason),
      canPassiveRefresh: () => enabled(),
    })
    onScopeDispose(() => {
      disposed = true
      seq++
      unsubscribe()
    })
  }

  return { data, error, loading, refreshing, loaded, retry }
}

export function useAction() {
  const busy = ref(false),
    failure = ref('')
  async function run(action: () => Promise<void>) {
    if (busy.value) return
    busy.value = true
    failure.value = ''
    try {
      await action()
    } catch (e) {
      failure.value = toUserMessage(e, '操作失败，请重试')
    } finally {
      busy.value = false
    }
  }
  return { busy, failure, run }
}
