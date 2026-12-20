import { ref, shallowRef, watch } from 'vue'

/** 读请求随筛选失效，旧响应（含错误）不覆盖新状态。 */
export function useResource<T>(read: () => Promise<T>, key: () => unknown = () => true) {
  const data = shallowRef<T>(),
    error = ref(''),
    loading = ref(false),
    version = ref(0)
  function retry() {
    version.value++
  }
  watch(
    [key, version],
    async (_, __, invalidate) => {
      let current = true
      invalidate(() => {
        current = false
      })
      loading.value = true
      data.value = undefined
      error.value = ''
      try {
        const value = await read()
        if (value == null) throw Error('数据缺失')
        if (current) data.value = value
      } catch (e) {
        if (current) error.value = e instanceof Error ? e.message : '加载失败'
      } finally {
        if (current) loading.value = false
      }
    },
    { immediate: true, flush: 'sync' },
  )
  return { data, error, loading, retry }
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
      failure.value = e instanceof Error ? e.message : '操作失败，请重试'
    } finally {
      busy.value = false
    }
  }
  return { busy, failure, run }
}
