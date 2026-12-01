<script setup lang="ts">
/**
 * 通知中心：容纳「需要稍后处理」的信息，不靠瞬时提示承载重要结果。
 *
 * 通知发布与收件箱接口还没落地，这里先给出明确的待接入说明，
 * 而不是渲染一份假列表让人以为能点。
 */
import { ref, watch } from "vue";
import EmptyState from "./EmptyState.vue";

const props = defineProps<{ modelValue: boolean }>();
const emit = defineEmits<{ (e: "update:modelValue", v: boolean): void }>();
const visible = ref(props.modelValue);
watch(
  () => props.modelValue,
  (v) => (visible.value = v),
);
watch(visible, (v) => emit("update:modelValue", v));
</script>

<template>
  <el-drawer v-model="visible" title="通知中心" size="380px" :append-to-body="true">
    <EmptyState
      title="通知服务还没接通"
      hint="后端还缺 发布 / 收件箱 / 已读 三个接口，接上之前这里不会出现任何条目。"
    />
  </el-drawer>
</template>
