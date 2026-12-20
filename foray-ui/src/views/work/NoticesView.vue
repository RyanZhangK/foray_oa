<script setup lang="ts">
import { ref, computed, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, del } from '@/api/request'
import { useResource, useAction } from '@/utils/resource'
import { normalizeDateTime } from '@/utils/normalize-time'
import { useUserStore } from '@/stores/user'
import WorkPage from './WorkPage.vue'
import NoticeEditor from './NoticeEditor.vue'
type Notice = {
  id: number
  title: string
  status: number
  content?: string
  publishAt?: number | string
  important?: boolean
  pinned?: boolean
  archived?: boolean
  read?: boolean
  confirmed?: boolean
  canViewReceipts?: boolean
  attachments?: { id: number; name: string }[]
  fileIds?: number[]
}
type _Receipt = { id: number; userId: number; nickname: string; readTime?: number; confirmTime?: number }
const user = useUserStore(),
  route = useRoute(),
  router = useRouter()
const can = (action: string) => user.permissions.includes('system:notice:' + action)
const manage = ref(false),
  editing = ref(false),
  version = ref(0),
  receipts = ref(false)
const id = computed(() => route.query.id)
const { busy, failure, run } = useAction()
const root = '/system/notice/'
const {
  data: item,
  error,
  retry,
} = useResource(
  async () => {
    if (!id.value) return false as const
    const row = await get<Notice>(root + (manage.value ? 'get' : 'my-get'), { id: id.value })
    if (!row?.id) throw Error('公告不存在或无权限')
    if (!manage.value && !row.read && String(row.id) === id.value) {
      await post(root + 'read', { id: row.id })
      version.value++
    }
    return row
  },
  () => [id.value, manage.value],
)
watch(id, () => {
  receipts.value = false
  failure.value = ''
})
function close() {
  void router.replace({ query: {} })
}
function refresh() {
  editing.value = false
  version.value++
  close()
}
function act(action: 'archive' | 'delete' | 'confirm') {
  const noticeId = id.value
  void run(async () => {
    if (action === 'delete') await del(root + 'delete', { id: noticeId })
    else await post(root + action, { id: Number(noticeId) })
    version.value++
    if (id.value !== noticeId) return
    if (action === 'confirm') retry()
    else close()
  })
}
function download(file: { id: number; name: string }) {
  void run(async () => {
    const blob = await get<Blob>(
      root + 'download',
      { noticeId: id.value, fileId: file.id },
      { responseType: 'blob' },
    )
    if (blob.type.includes('json')) throw Error('附件不可用或无权限')
    const link = document.createElement('a')
    link.href = URL.createObjectURL(blob)
    link.download = file.name
    link.click()
    setTimeout(() => URL.revokeObjectURL(link.href), 30000)
  })
}
</script>
<template>
  <div class="page">
    <h1>公告</h1>
    <el-space>
      <el-button v-if="can('query')" @click="manage = !manage">
        {{ manage ? '返回我的公告' : '公告管理' }}
      </el-button>
      <el-button v-if="can('create')" @click="editing = true">新建公告</el-button>
    </el-space>
    <!-- @vue-generic {Notice} -->
    <WorkPage v-slot="{ row }" :version="version" :path="root + (manage ? 'page' : 'my-page')">
      <el-tag v-if="row.pinned">置顶</el-tag>
      <el-tag v-if="row.important">重要</el-tag>
      <RouterLink :to="{ query: { id: row.id } }">{{ row.title }}</RouterLink>
      {{ normalizeDateTime(row.publishAt) || '—' }}
      <span v-if="manage">{{ row.archived ? '已归档' : row.status === 1 ? '草稿' : '已发布/定时' }}</span>
      <span v-else>
        {{ row.confirmed ? '已确认' : row.read ? '已读' : row.read === false ? '未读' : '—' }}
      </span>
    </WorkPage>
    <el-drawer title="公告详情" :model-value="!!id" size="min(96%,640px)" @close="close">
      <el-button v-if="error" @click="retry">{{ error }} · 重试</el-button>
      <template v-if="item">
        <h2>{{ item.title }}</h2>
        <p style="white-space: pre-wrap; overflow-wrap: anywhere">{{ item.content }}</p>
        <el-button v-for="file in item.attachments" :key="file.id" :disabled="busy" @click="download(file)">
          {{ file.name }}
        </el-button>
        <el-button
          v-if="!manage && item.important"
          type="primary"
          :disabled="busy || item.confirmed"
          @click="act('confirm')"
        >
          {{ item.confirmed ? '已确认' : '确认已阅' }}
        </el-button>
        <template v-if="manage && !item.archived">
          <el-button v-if="can('update')" @click="editing = true">编辑</el-button>
          <el-popconfirm v-if="can('update')" title="确定归档？" @confirm="act('archive')">
            <template #reference><el-button>归档</el-button></template>
          </el-popconfirm>
          <el-popconfirm
            v-if="can('delete') && item.status === 1"
            title="删除草稿？"
            @confirm="act('delete')"
          >
            <template #reference><el-button>删除草稿</el-button></template>
          </el-popconfirm>
        </template>
        <p role="alert">{{ failure }}</p>
        <el-button v-if="item.canViewReceipts" @click="receipts = !receipts">实名回执</el-button>
        <!-- @vue-generic {_Receipt} -->
        <WorkPage
          v-if="receipts && item.canViewReceipts"
          v-slot="{ row }"
          :path="root + 'receipt-page'"
          :filters="{ noticeId: item.id }"
        >
          {{ row.nickname }} #{{ row.userId }} 阅读 {{ normalizeDateTime(row.readTime) || '—' }} 确认
          {{ normalizeDateTime(row.confirmTime) || '—' }}
        </WorkPage>
      </template>
    </el-drawer>
    <el-dialog v-model="editing" title="公告编辑" destroy-on-close append-to-body>
      <NoticeEditor v-if="editing" :notice="item || undefined" @saved="refresh" />
    </el-dialog>
  </div>
</template>
