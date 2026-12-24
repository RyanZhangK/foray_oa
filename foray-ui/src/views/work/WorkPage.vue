<script setup lang="ts" generic="T extends { id: string | number }">
import { computed, ref, watch } from 'vue'
import { get } from '@/api/request'
import { useResource } from '@/utils/resource'
import { DsEmptyState, DsStateBlock } from '@/components/ds'
import { uniqueRows } from './rows'
const props = defineProps<{
  path: string
  filters?: Record<string, unknown>
  version?: number
  byTask?: boolean
}>()
const pageNo = ref(1)
const filterKey = computed(() => JSON.stringify([props.path, props.filters]))
watch(
  filterKey,
  () => {
    pageNo.value = 1
  },
  { flush: 'sync' },
)
const { data, error, loading, refreshing, retry } = useResource(
  async () => {
    const page = await get<{ list: T[]; total: number }>(props.path, {
      ...props.filters,
      pageNo: pageNo.value,
      pageSize: 10,
    })
    if (!Array.isArray(page?.list) || typeof page.total !== 'number') throw Error('分页数据缺失')
    return { ...page, list: uniqueRows(page.list, props.byTask) }
  },
  () => [filterKey.value, pageNo.value, props.version],
)
</script>
<template>
  <section aria-live="polite" class="work-page" :aria-busy="loading || refreshing || undefined">
    <DsStateBlock v-if="loading && data === undefined" state="loading" aria-label="正在加载列表" />
    <DsStateBlock
      v-else-if="error && data === undefined"
      state="error"
      :title="error"
      retry-text="重试"
      @retry="retry"
    />
    <template v-else-if="data">
      <DsStateBlock v-if="refreshing" state="refreshing" />
      <el-alert v-if="error" type="warning" :closable="false" class="work-page__stale">
        <span>更新失败，当前显示的是上次数据：{{ error }}</span>
        <el-button link @click="retry">重试</el-button>
      </el-alert>
      <DsEmptyState
        v-if="!data.list.length"
        title="暂无记录"
        description="调整筛选条件，或稍后再试。"
      />
      <article v-for="row in data.list" :key="row.id"><slot :row="row" /></article>
      <el-pagination
        v-if="data.list.length || data.total > 0"
        v-model:current-page="pageNo"
        layout="prev,pager,next,total"
        :total="data.total"
      />
    </template>
  </section>
</template>
<style scoped>
article {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  padding: 16px 0;
  border-bottom: 1px solid var(--el-border-color);
  overflow-wrap: anywhere;
}
section {
  min-height: 90px;
  margin: 16px 0;
}
.work-page__stale {
  margin-bottom: 8px;
}
</style>
