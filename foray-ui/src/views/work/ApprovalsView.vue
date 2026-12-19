<script setup lang="ts">
import type { BpmTodoTaskVO as _Task } from '@/api/bpm'
import WorkPage from './WorkPage.vue'
</script>
<template>
  <div class="page">
    <h1>我的待办</h1>
    <!-- @vue-generic {_Task} -->
    <WorkPage v-slot="{ row }" path="/bpm/task/todo-page" by-task>
      <span :data-task-id="row.id">{{ row.name }} #{{ row.id }}</span>
    </WorkPage>
  </div>
</template>
