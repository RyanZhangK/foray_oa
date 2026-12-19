<script setup lang="ts">
import { ref, computed } from 'vue'
import { post } from '@/api/request'
import { getDeptSimpleListApi } from '@/api/dept'
import { useResource, useAction } from '@/utils/resource'
import { useUserStore } from '@/stores/user'
import WorkPage from './WorkPage.vue'
import { ElMessage } from 'element-plus'
const user = useUserStore()
const canManage = computed(() => user.permissions.includes('system:member:manage'))
const { data: depts, error, retry } = useResource(() => getDeptSimpleListApi())
const version = ref(0),
  keyword = ref(''),
  deptId = ref<number>()
type _Member = {
  id: number
  userId?: number
  nickname: string
  deptId: number
  deptName?: string
  mobile?: string
  email?: string
}
const labels = { join: '入队', transfer: '转组', leave: '离队', handover: '交接' }
type Action = keyof typeof labels
const action = ref<Action>(),
  member = ref<number>(),
  target = ref<number>(),
  reason = ref(''),
  task = ref('')
const { busy, failure, run } = useAction()
function edit(kind: Action, id?: number) {
  action.value = kind
  member.value = id
  target.value = undefined
  task.value = ''
  reason.value = ''
  failure.value = ''
}
function submit() {
  void run(async () => {
    const kind = action.value
    if (!canManage.value || !kind || !member.value || !reason.value.trim())
      throw Error('请填写用户和原因，并确认有组织管理权限')
    if (kind === 'handover' ? !task.value.trim() : kind !== 'leave' && !target.value)
      throw Error('请补全交接任务或目标部门')
    const params =
      kind === 'handover'
        ? { assigneeUserId: member.value, taskId: task.value.trim() }
        : { userId: member.value, deptId: target.value }
    await post('/system/member/' + kind, { ...params, reason: reason.value.trim() })
    action.value = undefined
    version.value++
    ElMessage.success(`${labels[kind]}成功`)
    if (kind !== 'handover' && member.value === user.user?.id) await user.fetchInfo()
  })
}
</script>
<template>
  <div class="page">
    <h1>组织通讯录</h1>
    <el-space wrap>
      <el-input v-model="keyword" placeholder="搜索成员" clearable />
      <el-select style="width: 180px" v-model="deptId" clearable placeholder="全部授权部门">
        <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="d.name" />
      </el-select>
      <el-button v-if="error" @click="retry">部门未知 · 重试</el-button>
      <template v-if="canManage">
        <el-button @click="edit('join')">入队</el-button>
        <el-button @click="edit('handover')">交接</el-button>
      </template>
    </el-space>
    <!-- @vue-generic {_Member} -->
    <WorkPage
      v-slot="{ row }"
      path="/system/member/page"
      :filters="{ keyword: keyword.trim() || undefined, deptId }"
      :version="version"
    >
      <strong>{{ row.nickname }}</strong>
      #{{ row.userId ?? row.id }}
      {{ row.deptName ?? depts?.find((d) => d.id === row.deptId)?.name ?? '部门未知' }} {{ row.mobile }}
      {{ row.email }}
      <template v-if="canManage">
        <el-button @click="edit('transfer', row.userId ?? row.id)">转组</el-button>
        <el-button @click="edit('leave', row.userId ?? row.id)">离队</el-button>
      </template>
    </WorkPage>
    <el-dialog :model-value="!!action" :title="action ? labels[action] : ''" @close="action = undefined">
      <p>入队绑定已有账号，不授予角色。离队停用账号并保留历史；在途任务须单独交接。</p>
      <el-form :disabled="busy" label-position="top">
        <el-form-item v-if="action === 'handover'" label="在途任务 ID">
          <el-input v-model="task" />
        </el-form-item>
        <el-form-item :label="action === 'handover' ? '接收人 ID' : '用户 ID'">
          <el-input-number
            v-model="member"
            :min="1"
            :precision="0"
            :disabled="action === 'transfer' || action === 'leave'"
          />
        </el-form-item>
        <el-form-item v-if="action === 'join' || action === 'transfer'" label="目标部门">
          <el-select v-model="target">
            <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="d.name" />
          </el-select>
        </el-form-item>
        <el-input type="textarea" v-model="reason" placeholder="操作原因" />
        <p role="alert">{{ failure }}</p>
        <el-button type="primary" @click="submit">确认办理</el-button>
      </el-form>
    </el-dialog>
  </div>
</template>
