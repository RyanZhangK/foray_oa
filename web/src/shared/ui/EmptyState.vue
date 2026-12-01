<script setup lang="ts">
/** 空态：说清「为什么空」和「下一步」，而不是只画一张图。 */
withDefaults(defineProps<{ title?: string; hint?: string }>(), { title: "暂无数据", hint: "" });
</script>

<template>
  <div class="empty">
    <p class="empty-title">{{ title }}</p>
    <p v-if="hint" class="empty-hint">{{ hint }}</p>
    <slot />
  </div>
</template>
