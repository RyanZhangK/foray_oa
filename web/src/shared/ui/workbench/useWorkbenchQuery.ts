/**
 * 工作台的共享查询：多张卡看同一个接口时只发一次请求。
 *
 * 为什么需要：W01/W02/W03 都读 /workbench/summary，W07/W12 都读
 * /overview/summary，单卡各自 useForayQuery 会把同一接口打 3 遍。
 * 这里按 path 做模块级缓存，并对外暴露 invalidateWorkbenchCache() 让整页刷新。
 */
import { ref, watch, type Ref } from "vue";
import { forayGet } from "../../api/foray";

interface CacheEntry {
  at: number;
  data?: unknown;
  error?: string;
  pending?: Promise<void>;
}

const CACHE_TTL = 20_000;
const cache = new Map<string, CacheEntry>();

/** 自增即代表「整页数据作废」，所有在用的查询会跟着重拉。 */
export const workbenchRevision = ref(0);

export function invalidateWorkbenchCache(): void {
  cache.clear();
  workbenchRevision.value += 1;
}

export interface WorkbenchQuery<T> {
  data: Ref<T | null>;
  error: Ref<string>;
  loading: Ref<boolean>;
  /** 是否已经成功取过一次（区分「还没拉」和「后端确实返回 null」）。 */
  loaded: Ref<boolean>;
  reload: () => Promise<void>;
}

function messageOf(caught: unknown): string {
  return caught instanceof Error ? caught.message : String(caught);
}

export function useWorkbenchQuery<T>(path: string, options: { ttl?: number } = {}): WorkbenchQuery<T> {
  const ttl = options.ttl ?? CACHE_TTL;
  const data = ref<T | null>(null) as Ref<T | null>;
  const error = ref("");
  const loading = ref(false);
  const loaded = ref(false);

  async function run(force: boolean): Promise<void> {
    const hit = cache.get(path);
    if (!force && hit && hit.data !== undefined && Date.now() - hit.at < ttl) {
      data.value = hit.data as T;
      error.value = "";
      loading.value = false;
      loaded.value = true;
      return;
    }
    if (hit?.pending) {
      loading.value = !loaded.value;
      await hit.pending;
      const settled = cache.get(path);
      if (settled?.data !== undefined) {
        data.value = settled.data as T;
        loaded.value = true;
      }
      error.value = settled?.error ?? "";
      loading.value = false;
      return;
    }

    const entry: CacheEntry = { at: 0 };
    cache.set(path, entry);
    loading.value = !loaded.value;
    entry.pending = (async () => {
      try {
        entry.data = await forayGet<T>(path);
        entry.error = "";
      } catch (caught) {
        // 失败不留旧数字：卡片要么渲染新数据，要么显示失败与重试。
        entry.error = messageOf(caught);
        entry.data = undefined;
      } finally {
        entry.at = Date.now();
        entry.pending = undefined;
      }
    })();
    await entry.pending;

    const settled = cache.get(path);
    if (settled?.data !== undefined) {
      data.value = settled.data as T;
      loaded.value = true;
    } else {
      data.value = null;
    }
    error.value = settled?.error ?? "";
    loading.value = false;
  }

  void run(false);
  watch(workbenchRevision, () => {
    void run(true);
  });

  return { data, error, loading, loaded, reload: () => run(true) };
}