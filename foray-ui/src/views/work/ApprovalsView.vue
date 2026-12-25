<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { getProcurementPageApi } from '@/api/procurement'
import { useRouter } from 'vue-router'
import { put } from '@/api/request'
import { useAction } from '@/utils/resource'
import { useUserStore } from '@/stores/user'
import WorkPage from './WorkPage.vue'
import TaskHistory from './TaskHistory.vue'
const boxes = [
  ['todo', '待办', 'task/todo-page'],
  ['done', '已办', 'task/done-page'],
  ['mine', '我发起的', 'process-instance/my-page'],
  ['copy', '抄送', 'process-instance/copy/page'],
] as const
const route = useRoute(),
  user = useUserStore()
const box = computed(() => boxes.find((b) => b[0] === route.query.box) ?? boxes[0])
type Instance = {
  businessKey?: string
  processDefinitionKey?: string
  processDefinition?: { key: string }
  name?: string
}
type Row = Instance & {
  id: string
  processInstanceId?: string
  processInstanceName?: string
  processInstance?: Instance
  assigneeUser?: { id: number; nickname: string }
}
const active = ref<Row>(),
  reason = ref(''),
  version = ref(0)
const { busy, failure, run } = useAction()
watch(box, () => {
  active.value = undefined
})
function select(row: Row) {
  active.value = row
  reason.value = ''
  failure.value = ''
}
function decide(action: 'approve' | 'reject') {
  const row = active.value
  if (!row || !reason.value.trim()) return
  void run(async () => {
    await put('/bpm/task/' + action, { id: row.id, reason: reason.value.trim() })
    active.value = undefined
    version.value++
  })
}
const instance = computed(() => active.value?.processInstance ?? active.value)
const definition = computed(
  () => instance.value?.processDefinitionKey ?? instance.value?.processDefinition?.key,
)
const router = useRouter()
function openProcurement(applicationNo: string) {
  void run(async () => {
    const page = await getProcurementPageApi({ pageNo: 1, pageSize: 10, applicationNo })
    const match = page.list.find((row) => row.applicationNo === applicationNo)
    if (!match) throw Error('采购单不存在或无权限')
    await router.push({ path: '/procurement', query: { id: match.id } })
  })
}
</script>
<template>
  <div class="page">
    <h1>审批中心</h1>
    <section v-if="typeof route.query.processInstanceId === 'string'">
      <h2>关联流程</h2>
      <TaskHistory :id="route.query.processInstanceId" />
    </section>
    <el-space wrap>
      <RouterLink v-for="[key, label] in boxes" :key="key" :to="{ query: { box: key } }">
        <el-button :type="box[0] === key ? 'primary' : 'default'" :aria-label="`${label}审批`">{{ label }}</el-button>
      </RouterLink>
    </el-space>
    <!-- @vue-generic {Row} -->
    <WorkPage v-slot="{ row }" :path="'/bpm/' + box[2]" :version="version" :by-task="box[0] !== 'mine'">
      <el-button :data-task-id="row.id" link type="primary" :aria-label="`打开${row.processInstance?.name ?? row.processInstanceName ?? row.name ?? '审批'}，任务 ${row.id}`" @click="select(row)">
        {{ row.processInstance?.name ?? row.processInstanceName ?? row.name }} #{{ row.id }}
      </el-button>
      {{ row.name }} {{ row.assigneeUser?.nickname }}
    </WorkPage>
    <el-drawer :model-value="!!active" size="min(96%,560px)" title="流程记录" @close="active = undefined">
      <template v-if="active">
        <TaskHistory :id="active.processInstanceId ?? active.id" />
        <el-button
          v-if="definition === 'foray_procurement' && instance?.businessKey"
          :disabled="busy"
          @click="openProcurement(instance.businessKey)"
        >
          采购详情
        </el-button>
        <RouterLink
          v-if="definition === 'foray_attendance_request' && instance?.businessKey"
          :to="{ path: '/requests', query: { id: instance.businessKey } }"
        >
          假勤详情
        </RouterLink>
        <p role="alert">{{ failure }}</p>
        <template
          v-if="
            box[0] === 'todo' &&
            user.user &&
            (!active.assigneeUser || active.assigneeUser.id === user.user.id) &&
            user.permissions.includes('bpm:task:update')
          "
        >
          <el-input v-model="reason" placeholder="审批意见" type="textarea" aria-label="审批意见" />
          <el-button :disabled="busy || !reason.trim()" @click="decide('approve')">通过</el-button>
          <el-button :disabled="busy || !reason.trim()" @click="decide('reject')">驳回</el-button>
        </template>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped lang="scss">
.page :deep(.el-button) { min-height: 44px; }
.page :deep(.el-button--primary) {
  --el-button-text-color: var(--color-bg);
  --el-button-bg-color: var(--color-on-surface-progress);
  --el-button-border-color: var(--color-on-surface-progress);
  --el-button-hover-bg-color: #00458f;
  --el-button-hover-border-color: #00458f;
}
html.dark .page :deep(.el-button--primary) {
  --el-button-text-color: var(--color-bg);
  --el-button-bg-color: var(--color-blue);
  --el-button-border-color: var(--color-blue);
  --el-button-hover-bg-color: #0066cc;
  --el-button-hover-border-color: #0066cc;
}
.page :deep(.el-input__wrapper) { min-height: 44px; }
</style>
