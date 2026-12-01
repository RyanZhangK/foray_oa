<script setup lang="ts">
/** 卡片外壳：统一 eyebrow / 编号 / 标题 / 右侧插槽，避免每页各写一套。 */
withDefaults(defineProps<{ eyebrow?: string; tag?: string; title?: string }>(), {
  eyebrow: "",
  tag: "",
  title: "",
});
</script>

<template>
  <section class="card panel">
    <header v-if="eyebrow || title" class="module-head">
      <p class="module-eyebrow">{{ eyebrow }}</p>
      <h2 class="module-title">
        <span v-if="tag" class="module-tag">{{ tag }}</span>{{ title }}
      </h2>
      <div class="row-between panel-head-extra"><slot name="extra" /></div>
    </header>
    <div class="module-body panel-body"><slot /></div>
  </section>
</template>
