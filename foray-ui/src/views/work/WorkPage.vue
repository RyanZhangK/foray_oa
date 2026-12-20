<script setup lang="ts" generic="T extends { id: string | number }">
import { computed, ref, watch } from 'vue'
import { get } from '@/api/request'
import { useResource } from '@/utils/resource'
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
const { data, error, loading, retry } = useResource(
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
  <section aria-live="polite" v-loading="loading">
    <el-alert v-if="error" type="error" :closable="false"
      >
{{ error }} <el-button @click="retry">重试</el-button>
</el-alert
    >
    <template v-if="data">
      <el-empty v-if="!data.list.length" description="暂无记录" />
      <article v-for="row in data.list" :key="row.id"><slot :row="row" /></article>
      <el-pagination v-model:current-page="pageNo" layout="prev,pager,next,total" :total="data.total" />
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
</style>
