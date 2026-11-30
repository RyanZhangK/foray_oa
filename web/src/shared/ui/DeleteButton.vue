<script setup lang="ts">
/**
 * 行内「删除」按钮：二次确认后才真正调接口。
 *
 * 三条约束来自后端口径，不在前端重复判断：
 * 1. 能不能删由后端裁决（`@PreAuthorize` + 组数据权限），所以这里**不隐藏**按钮，
 *    删不掉时把后端 msg 原样显示——隐藏按钮会让人以为「这个功能没有」；
 * 2. 删除是软删除，误删可以从库里找回，所以二次确认用轻量的 `confirm`，
 *    不做「输入名称才能删」那种重仪式；
 * 3. 失败文案一律用后端 msg（例如「该事项已被引用，不能删除」）。
 */
import { ref } from "vue";
import { forayDelete } from "../api/foray";

const props = defineProps<{
  path: string;
  label: string;
  confirmText?: string;
}>();

const emit = defineEmits<{ (event: "deleted"): void; (event: "failed", message: string): void }>();

const busy = ref(false);

async function run(): Promise<void> {
  if (busy.value) return;
  const hint = props.confirmText ?? `确定删除「${props.label}」吗？删除后不会出现在列表里，需要时可以找管理员从库中恢复。`;
  if (!window.confirm(hint)) return;
  busy.value = true;
  try {
    await forayDelete(props.path);
    emit("deleted");
  } catch (problem) {
    emit("failed", problem instanceof Error ? problem.message : String(problem));
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <button class="btn sec del-btn" type="button" :disabled="busy" @click="run">
    {{ busy ? "删除中…" : "删除" }}
  </button>
</template>

<style scoped>
.del-btn {
  padding: 2px 8px;
  font-size: var(--fs-sm);
  color: var(--c-danger);
  border-color: var(--c-divider);
}
.del-btn:hover:not(:disabled) {
  border-color: var(--c-danger);
  color: var(--c-danger);
}
</style>