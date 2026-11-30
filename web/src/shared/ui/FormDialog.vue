<script setup lang="ts">
/**
 * 新建/编辑表单的通用外壳。
 * `open` 控制显隐、`busy` 锁提交、`error` 展示后端返回的 msg（不做前端自编校验话术）。
 * 字段由插槽渲染，各表单的字段类型差别大。
 */
defineProps<{
  open: boolean;
  title: string;
  busy?: boolean;
  error?: string;
  submitText?: string;
}>();

const emit = defineEmits<{ (event: "submit"): void; (event: "cancel"): void }>();

function handleVisible(value: unknown): void {
  if (!value) emit("cancel");
}
</script>

<template>
  <el-dialog
    :model-value="open"
    :title="title"
    width="600px"
    align-center
    destroy-on-close
    @update:model-value="handleVisible"
  >
    <div class="form-body">
      <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
      <slot />
    </div>
    <template #footer>
      <el-button :disabled="busy" @click="emit('cancel')">取消</el-button>
      <el-button type="primary" :loading="busy" @click="emit('submit')">
        {{ submitText ?? "提交" }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.form-body {
  display: grid;
  gap: var(--sp-4);
}
</style>