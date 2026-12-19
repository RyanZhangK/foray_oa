<script setup lang="ts">
import { reactive } from 'vue'
import { post, put } from '@/api/request'
import { useAction } from '@/utils/resource'
import { normalizeDateTime } from '@/utils/normalize-time'
const props = defineProps<{
  notice?: {
    id: number
    title: string
    content?: string
    type?: number
    important?: boolean
    pinned?: boolean
    fileIds?: number[]
    publishAt?: string | number
  }
}>()
const emit = defineEmits<{ saved: [] }>()
const n = props.notice
const form = reactive({
  id: n?.id,
  title: n?.title ?? '',
  content: n?.content ?? '',
  type: n?.type ?? 2,
  important: n?.important ?? false,
  pinned: n?.pinned ?? false,
  publishAt: normalizeDateTime(n?.publishAt)?.replace('T', ' '),
  fileIds: [...(n?.fileIds ?? [])],
})
const { busy, failure, run } = useAction()
function save(status: number) {
  void run(async () => {
    const body = { ...form, publishAt: form.publishAt || null, status }
    if (form.id) await put('/system/notice/update', body)
    else await post('/system/notice/create', body)
    emit('saved')
  })
}
function upload(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  void run(async () => {
    const body = new FormData()
    body.append('file', file)
    const { id } = await post<{ id: number }>('/system/notice/upload', body, {
      headers: { 'Content-Type': 'multipart/form-data' },
    })
    form.fileIds.push(id)
    input.value = ''
  })
}
</script>
<template>
  <el-form label-position="top">
    <el-form-item label="标题"><el-input v-model="form.title" /></el-form-item>
    <el-form-item label="正文"><el-input type="textarea" :rows="6" v-model="form.content" /></el-form-item>
    <el-checkbox v-model="form.important">重要 · 需要确认</el-checkbox
    ><el-checkbox v-model="form.pinned">置顶</el-checkbox>
    <el-form-item label="发布时间（北京时间，留空立即发布）"
      >
<el-date-picker v-model="form.publishAt" type="datetime" value-format="YYYY-MM-DD HH:mm:ss"
    />
</el-form-item>
    <el-form-item label="附件"
      >
<input type="file" :disabled="busy" @change="upload" /><el-tag
        v-for="(id, i) in form.fileIds"
        :key="id"
        closable
        @close="form.fileIds.splice(i, 1)"
        >
附件 #{{ id }}
</el-tag
      >
</el-form-item
    >
    <el-button
      v-for="(label, status) in ['发布', '存草稿']"
      :key="label"
      :disabled="busy || !form.title.trim() || !form.content.trim()"
      @click="save(status)"
      >
{{ label }}
</el-button
    >
    <p role="alert">{{ failure }}</p>
</el-form
  >
</template>
