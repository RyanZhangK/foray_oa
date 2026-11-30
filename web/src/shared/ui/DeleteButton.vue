<script setup lang="ts">
/**
 * 行内「删除」按钮：二次确认后调接口。
 * 能否删除由后端裁决（数据权限 + @PreAuthorize），失败时把后端 msg 原样回传。
 * 删除是软删除，误删可从库中找回，用轻量二次确认即可。
 */
import { ref } from "vue";
import { forayDelete } from "../api/foray";

const props = defineProps<{
  path: string;
  label: string;
}>();

const emit = defineEmits<{ (event: "deleted"): void; (event: "failed", message: string): void }>();

const busy = ref(false);

async function run(): Promise<void> {
  if (busy.value) return;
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
  <el-popconfirm
    :title="`确定删除「${label}」吗？`"
    confirm-button-text="删除"
    cancel-button-text="取消"
    confirm-button-type="danger"
    @confirm="run"
  >
    <template #reference>
      <el-button size="small" type="danger" text :loading="busy">删除</el-button>
    </template>
  </el-popconfirm>
</template>