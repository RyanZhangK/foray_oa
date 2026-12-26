<script setup lang="ts">
import { ref } from 'vue'
import { ElMessageBox, ElMessage } from 'element-plus'
import { getMyPunchPageApi, punchApi } from '@/api/attendance'
import { getMyTodoCountApi } from '@/api/overview'
import { useResource, useAction } from '@/utils/resource'
import { nextPunchAction } from '../attendance/helpers'
const props = defineProps<{ today: string }>()
const emit = defineEmits<{ punched: [] }>()
const { data: count, error: todoError, retry: reload } = useResource(() => getMyTodoCountApi())
const { data, error, retry } = useResource(async () => {
  const page = await getMyPunchPageApi({
    pageNo: 1,
    pageSize: 100,
    punchTime: [`${props.today} 00:00:00`, `${props.today} 23:59:59`],
  })
  if (!Array.isArray(page?.list) || page.total !== page.list.length) throw Error('今日记录不完整')
  return nextPunchAction(page.list, props.today) === 'IN' ? '签到' : '签退'
})
const { busy, failure, run } = useAction()
const requestId = ref('')
function confirmPunch() {
  void run(async () => {
    const action = data.value
    if (
      !action ||
      !(await ElMessageBox.confirm(`确认${action}？`, props.today).then(
        () => true,
        () => false,
      ))
    )
      return
    if (props.today !== new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' }))
      throw Error('已跨日，请刷新页面')
    requestId.value ||= crypto.randomUUID()
    await punchApi({
      punchType: action === '签到' ? 1 : 2,
      clientRequestId: requestId.value,
      source: 1,
      deviceId: 'web',
    })
    requestId.value = ''
    ElMessage.success(`${action}成功`)
    retry()
    emit('punched')
  })
}
</script>
<template>
  <el-space wrap>
    <el-button v-if="error" @click="retry">{{ error }} · 重试</el-button>
    <el-button v-else type="primary" class="ds-btn--signal" :loading="busy || !data" @click="confirmPunch">
      今日{{ data }}
    </el-button>
    <span v-if="failure" role="alert">{{ failure }}，请重试</span>
    <el-button v-if="todoError" @click="reload">待办未知 · 重试</el-button>
    <RouterLink v-else to="/approvals?box=todo">我的待办 {{ count ?? '—' }}</RouterLink>
  </el-space>
</template>

<style scoped>
.el-button {
  min-width: 44px;
  min-height: 44px;
}
</style>
