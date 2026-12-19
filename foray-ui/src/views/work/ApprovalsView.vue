<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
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
</script>
<template>
  <div class="page">
    <h1>审批中心</h1>
    <el-space wrap
      ><RouterLink v-for="[key, label] in boxes" :key="key" :to="{ query: { box: key } }"
        ><el-button :type="box[0] === key ? 'primary' : 'default'">{{ label }}</el-button></RouterLink
      ></el-space
    >
    <!-- @vue-generic {Row} -->
    <WorkPage v-slot="{ row }" :path="'/bpm/' + box[2]" :version="version" :by-task="box[0] !== 'mine'">
      <el-button :data-task-id="row.id" link type="primary" @click="select(row)"
        >{{ row.processInstance?.name ?? row.processInstanceName ?? row.name }} #{{ row.id }}</el-button
      >{{ row.name }} {{ row.assigneeUser?.nickname }}
    </WorkPage>
    <el-drawer :model-value="!!active" size="min(96%,560px)" title="流程记录" @close="active = undefined">
      <template v-if="active"
        ><TaskHistory :id="active.processInstanceId ?? active.id" />
        <RouterLink
          v-if="definition === 'foray_procurement' && instance?.businessKey"
          :to="{ path: '/procurement', query: { id: instance.businessKey } }"
          >采购详情</RouterLink
        >
        <template
          v-if="
            box[0] === 'todo' &&
            user.user &&
            (!active.assigneeUser || active.assigneeUser.id === user.user.id) &&
            user.permissions.includes('bpm:task:update')
          "
        >
          <el-input v-model="reason" placeholder="审批意见" type="textarea" />
          <el-button :disabled="busy || !reason.trim()" @click="decide('approve')">通过</el-button
          ><el-button :disabled="busy || !reason.trim()" @click="decide('reject')">驳回</el-button>
          <p role="alert">{{ failure }}</p></template
        ></template
      ></el-drawer
    >
  </div>
</template>
