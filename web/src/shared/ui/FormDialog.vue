<script setup lang="ts">
/**
 * 新建/编辑表单的通用外壳。
 *
 * 三种状态由父组件控制：`open` 决定是否渲染、`busy` 锁按钮、提交结果直接抛到
 * `error` 里展示——**错误文案一律用后端返回的 msg**（「主责组不能为空」这类），
 * 前端只补一个兜底，绝不自己编校验话术，否则同一规则会有两份不一致的说法。
 *
 * 字段本身由插槽渲染，因为四张表单的字段类型差别很大（日期、时刻、多选组），
 * 硬做一个通用控件反而更难维护。
 */
defineProps<{
  open: boolean;
  title: string;
  busy?: boolean;
  error?: string;
  submitText?: string;
}>();

const emit = defineEmits<{ (event: "submit"): void; (event: "cancel"): void }>();
</script>

<template>
  <div v-if="open" class="form-mask" @click.self="emit('cancel')">
    <form class="form-card" @submit.prevent="emit('submit')">
      <div class="module-head">
        <span class="module-tag">{{ title }}</span>
      </div>

      <div class="module-body form-body">
        <p v-if="error" class="note-err">{{ error }}</p>
        <slot />
      </div>

      <div class="form-foot">
        <button class="btn sec" type="button" :disabled="busy" @click="emit('cancel')">取消</button>
        <button class="btn" type="submit" :disabled="busy">
          {{ busy ? "提交中…" : submitText ?? "提交" }}
        </button>
      </div>
    </form>
  </div>
</template>

<style scoped>
.form-mask {
  position: fixed;
  inset: 0;
  background: color-mix(in srgb, var(--c-ink) 55%, transparent);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: var(--sp-3);
  z-index: 30;
}
.form-card {
  width: 100%;
  max-width: 560px;
  max-height: 90vh;
  overflow: auto;
  background: var(--c-paper);
  border: 1px solid var(--c-divider);
  box-shadow: 0 8px 32px color-mix(in srgb, var(--c-ink) 22%, transparent);
}
.form-body { display: grid; gap: var(--sp-2); }
/* 多选组：一行组名各自的勾选框，跨组的写操作由后端裁决，前端只负责让人选 */
.form-checks {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-2);
}
.form-check {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 8px;
  border: var(--bd-1) solid var(--c-divider);
  background: var(--c-white);
  font-size: var(--fs-sm);
  cursor: pointer;
}
.form-check:hover { border-color: var(--c-text-4); }
.form-foot {
  display: flex;
  justify-content: flex-end;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border-top: 1px solid var(--c-divider);
}
</style>