<script setup lang="ts">
import { ref } from 'vue'
import { put } from '@/api/request'
import { useAction } from '@/utils/resource'
import { normalizeDateTime } from '@/utils/normalize-time'
import { messageTarget } from './messageTarget'
import WorkPage from './WorkPage.vue'
const labels = { NOTICE: '公告', TODO: '待办', REMINDER: '提醒' }
type _Message = {
  id: number
  category: keyof typeof labels
  businessType?: string
  businessId?: string
  templateContent: string
  createTime: number
  readStatus: boolean
}
const category = ref<string>(),
  readStatus = ref<boolean>(),
  version = ref(0)
const { busy, failure, run } = useAction()
function read(id: number) {
  void run(async () => {
    await put('/system/notify-message/update-read', undefined, { params: { ids: id } })
    version.value++
  })
}
</script>
<template>
  <div class="page">
    <h1>站内消息</h1>
    <p>已读不代表已办理或确认。请打开业务详情查看最新状态。</p>
    <el-space wrap>
      <el-select style="width: 160px" v-model="category" placeholder="全部分类" clearable>
        <el-option v-for="(label, key) in labels" :key="key" :value="key" :label="label" />
      </el-select>
      <el-select style="width: 160px" v-model="readStatus" placeholder="全部状态" clearable>
        <el-option label="未读" :value="false" />
        <el-option label="已读" :value="true" />
      </el-select>
    </el-space>
    <p role="alert">{{ failure }}</p>
    <!-- @vue-generic {_Message} -->
    <WorkPage
      v-slot="{ row }"
      path="/system/notify-message/my-page"
      :filters="{ category, readStatus }"
      :version="version"
    >
      <el-tag>{{ labels[row.category] ?? '其他' }}</el-tag>
      {{ normalizeDateTime(row.createTime) }} {{ row.templateContent }}
      <el-button v-if="row.readStatus === false" :disabled="busy" @click="read(row.id)">标为已读</el-button>
      <span v-else>{{ row.readStatus ? '已读' : '状态未知' }}</span>
      <RouterLink
        v-if="messageTarget(row.businessType, row.businessId)"
        :to="messageTarget(row.businessType, row.businessId)!"
      >
        业务详情
      </RouterLink>
    </WorkPage>
  </div>
</template>
