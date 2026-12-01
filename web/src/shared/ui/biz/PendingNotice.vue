<script setup lang="ts">
/**
 * 「待接入」说明块。
 *
 * <p>某块能力接口还没上线时，界面不能留空白、也不能给一个点了没反馈的按钮：
 * 统一用这个块说明「这块要什么、现在缺哪个接口」，把三级提示放进页面本身。
 */
defineProps<{
  title: string;
  items: string[];
  note?: string;
}>();
</script>

<template>
  <el-alert class="pending" type="info" :closable="false" show-icon>
    <template #title>
      <span class="pending-title">{{ title }}</span>
    </template>
    <ul class="pending-list">
      <li v-for="item in items" :key="item">{{ item }}</li>
    </ul>
    <p v-if="note" class="pending-note">{{ note }}</p>
  </el-alert>
</template>

<style scoped>
.pending-title {
  font-size: var(--fs-13);
  font-weight: 600;
}

.pending-list {
  margin: var(--sp-1) 0 0;
  padding-left: var(--sp-4);
  font-size: var(--fs-12);
  line-height: 1.7;
  color: var(--c-text-2);
}

.pending-note {
  margin: var(--sp-1) 0 0;
  font-size: var(--fs-12);
  color: var(--c-text-3);
}
</style>