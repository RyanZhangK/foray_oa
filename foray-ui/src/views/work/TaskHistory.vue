<script setup lang="ts">
import { useResource } from '@/utils/resource'
import { getTaskListByProcessInstanceApi, BPM_TASK_STATUS_NAME } from '@/api/bpm'
import { normalizeDateTime } from '@/utils/normalize-time'
const props = defineProps<{ id: string }>()
const { data, error, retry } = useResource(
  () => getTaskListByProcessInstanceApi(props.id),
  () => props.id,
)
</script>
<template>
  <el-button v-if="error" @click="retry">{{ error }} · 重试</el-button>
  <ol v-else>
    <li v-for="task in data" :key="task.id">
      {{ normalizeDateTime(task.endTime ?? task.createTime) || '—' }} · {{ task.name }} ·
      {{ task.assigneeUser?.nickname ?? '未指派' }} · {{ BPM_TASK_STATUS_NAME[task.status] ?? '未知' }}
      {{ task.reason }}
    </li>
  </ol>
</template>
