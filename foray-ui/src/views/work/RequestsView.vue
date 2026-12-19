<script setup lang="ts">
import { ref, computed, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { get, post } from '@/api/request'
import { useResource, useAction } from '@/utils/resource'
import { normalizeDateTime } from '@/utils/normalize-time'
import { useUserStore } from '@/stores/user'
import WorkPage from './WorkPage.vue'
import TaskHistory from './TaskHistory.vue'
type Draft = {
  type: 'LEAVE' | 'CORRECTION'
  reason: string
  originalId?: number
  startTime?: string
  endTime?: string
  punchTime?: string
  punchType?: number
  punchId?: number
}
const labels = { PENDING: '审批中', APPROVED: '已通过', REJECTED: '已驳回', WITHDRAWN: '已撤回' }
type Entry = Draft & {
  id: number
  userId: number
  status: keyof typeof labels
  currentHandlerId?: number
  history?: { status: keyof typeof labels; userId: number; time: string; reason?: string }[]
  processInstanceId?: string
}
const root = '/foray/attendance/request/'
const route = useRoute(),
  router = useRouter(),
  user = useUserStore()
const id = computed(() => route.query.id),
  weekStart = computed(() => route.query.weekStart)
const version = ref(0),
  draft = ref<Draft>(),
  requestKey = ref('')
const { busy, failure, run } = useAction()
const {
  data: item,
  error,
  retry,
} = useResource<Entry | false>(
  () => (id.value ? get<Entry>(root + 'get', { id: id.value }) : Promise.resolve(false as const)),
  () => id.value,
)
/** 重提回填：日期选择器的 value-format 是 `YYYY-MM-DD HH:mm:ss`（空格），与 normalizeDateTime 的 T 形不同 */
function formDateTime(value: Parameters<typeof normalizeDateTime>[0]) {
  return normalizeDateTime(value).replace('T', ' ')
}
function open(type: Draft['type'], old?: Entry) {
  failure.value = ''
  draft.value = {
    type,
    originalId: old?.id,
    reason: old?.reason ?? '',
    ...(type === 'LEAVE'
      ? { startTime: formDateTime(old?.startTime), endTime: formDateTime(old?.endTime) }
      : {
          punchTime:
            formDateTime(old?.punchTime) || (route.query.date ? `${route.query.date} 09:00:00` : ''),
          punchType: old?.punchType ?? 1,
          punchId: old?.punchId,
        }),
  }
}
watch(
  draft,
  () => {
    requestKey.value = crypto.randomUUID()
  },
  { deep: true, flush: 'sync' },
)
if (route.query.date) open('CORRECTION')
function show(value?: number) {
  void router.replace({ query: { weekStart: weekStart.value, id: value } })
}
function submit() {
  void run(async () => {
    const form = draft.value
    if (!form?.reason.trim()) throw Error('请输入原因')
    if (
      form.type === 'LEAVE'
        ? !form.startTime || !form.endTime || form.endTime <= form.startTime
        : !form.punchTime
    )
      throw Error('请检查起止或打卡时间')
    const value = await post<number>(root + 'submit', { ...form, requestKey: requestKey.value })
    draft.value = undefined
    version.value++
    show(value)
  })
}
function withdraw() {
  void run(async () => {
    await post(root + 'withdraw', { id: Number(id.value) })
    version.value++
    retry()
  })
}
function summary(row: Entry) {
  return row.type === 'LEAVE'
    ? `请假 ${normalizeDateTime(row.startTime)} 至 ${normalizeDateTime(row.endTime)}`
    : `补卡 ${normalizeDateTime(row.punchTime)} ${row.punchType === 1 ? '签到' : '签退'}`
}
</script>
<template>
  <div class="page">
    <h1>假勤申请</h1>
    <el-space>
      <RouterLink :to="{ path: '/attendance', query: { weekStart } }">返回考勤</RouterLink>
      <el-button @click="open('LEAVE')">申请请假</el-button>
      <el-button @click="open('CORRECTION')">申请补卡</el-button>
    </el-space>
    <!-- @vue-generic {Entry} -->
    <WorkPage v-slot="{ row }" :path="root + 'my-page'" :version="version">
      <el-button link @click="show(row.id)">#{{ row.id }} {{ summary(row) }}</el-button>
      {{ labels[row.status] ?? '未知' }}
    </WorkPage>
    <el-drawer :model-value="!!id" title="申请详情" size="min(96%,600px)" @close="show()">
      <el-button v-if="error" @click="retry">{{ error }} · 重试</el-button>
      <template v-if="item">
        <h2>{{ summary(item) }}</h2>
        <p>{{ labels[item.status] }} · {{ item.reason }}</p>
        <p v-if="item.originalId">原申请 #{{ item.originalId }}</p>
        <p v-if="item.currentHandlerId">当前处理人 #{{ item.currentHandlerId }}</p>
        <ol v-if="item.history?.length">
          <li v-for="(entry, index) in item.history" :key="index">
            {{ normalizeDateTime(entry.time) }} · #{{ entry.userId }} ·
            {{ labels[entry.status] ?? entry.status }} {{ entry.reason }}
          </li>
        </ol>
        <TaskHistory v-else-if="item.processInstanceId" :id="item.processInstanceId" />
        <template v-if="item.userId === user.user?.id">
          <el-button v-if="item.status === 'PENDING'" :disabled="busy" @click="withdraw">撤回</el-button>
          <el-button v-if="item.status === 'REJECTED'" @click="open(item.type, item)">修改重提</el-button>
        </template>
        <p role="alert">{{ failure }}</p>
      </template>
    </el-drawer>
    <el-dialog
      append-to-body
      :model-value="!!draft"
      title="提交申请 · 审批通过才生效"
      @close="draft = undefined"
    >
      <el-form v-if="draft" label-position="top" :disabled="busy">
        <template v-if="draft.type === 'LEAVE'">
          <el-form-item label="开始">
            <el-date-picker v-model="draft.startTime" type="datetime" value-format="YYYY-MM-DD HH:mm:ss" />
          </el-form-item>
          <el-form-item label="结束">
            <el-date-picker v-model="draft.endTime" type="datetime" value-format="YYYY-MM-DD HH:mm:ss" />
          </el-form-item>
        </template>
        <template v-else>
          <el-form-item label="打卡时间">
            <el-date-picker v-model="draft.punchTime" type="datetime" value-format="YYYY-MM-DD HH:mm:ss" />
          </el-form-item>
          <el-radio-group v-model="draft.punchType">
            <el-radio :value="1">签到</el-radio>
            <el-radio :value="2">签退</el-radio>
          </el-radio-group>
          <el-form-item label="关联本人打卡 ID（可选）">
            <el-input-number v-model="draft.punchId" :min="1" :precision="0" />
          </el-form-item>
        </template>
        <el-input type="textarea" placeholder="申请原因" v-model="draft.reason" />
        <p role="alert">{{ failure }}</p>
        <el-button type="primary" @click="submit">提交申请</el-button>
      </el-form>
    </el-dialog>
  </div>
</template>
