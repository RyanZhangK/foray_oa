<script setup lang="ts">
/**
 * DsStateBlock —— 统一异步状态块（A3 §5.3 / §6）
 *
 * state:
 *   loading   首次/换条件加载：loader + 文本 + aria-busy，不展示上一个条件的数据
 *   refreshing 同条件刷新：轻量指示，不遮挡旧内容
 *   error     加载失败：用户可读文案 + 重试（重试文案默认「重试」）
 *   empty     空态：沿用 DsEmptyState 的「发生了什么 + 下一步」口径
 *
 * 业务页可继续用自有状态结构（行为须符合 A3 §7）；此为公共可选组件。
 */
import { computed } from 'vue'
import DsEmptyState from './DsEmptyState.vue'

const props = withDefaults(
  defineProps<{
    state: 'loading' | 'empty' | 'error' | 'refreshing'
    title?: string
    description?: string
    retryText?: string
    ariaLabel?: string
  }>(),
  {
    title: '',
    description: '',
    retryText: '重试',
    ariaLabel: '',
  },
)

const emit = defineEmits<{ retry: [] }>()

const loadingText = computed(() => props.title || '正在加载…')
const refreshingText = computed(() => props.title || '更新中…')
const errorText = computed(() => props.title || '加载失败')
const label = computed(() => {
  if (props.ariaLabel) return props.ariaLabel
  switch (props.state) {
    case 'loading':
      return '正在加载'
    case 'refreshing':
      return '正在更新'
    case 'error':
      return '加载失败'
    default:
      return '没有内容'
  }
})
</script>

<template>
  <div
    class="state-block"
    :class="`state-block--${state}`"
    role="status"
    :aria-busy="state === 'loading' || state === 'refreshing' ? 'true' : undefined"
    :aria-label="label"
  >
    <template v-if="state === 'loading'">
      <span class="state-block__dots" aria-hidden="true"><i /><i /><i /></span>
      <p class="state-block__title">{{ loadingText }}</p>
    </template>

    <template v-else-if="state === 'refreshing'">
      <span class="state-block__dots state-block__dots--small" aria-hidden="true"><i /><i /><i /></span>
      <p class="state-block__title">{{ refreshingText }}</p>
    </template>

    <template v-else-if="state === 'error'">
      <p class="state-block__title state-block__title--error" role="alert">{{ errorText }}</p>
      <p v-if="description" class="state-block__desc">{{ description }}</p>
      <el-button class="state-block__retry" size="small" @click="emit('retry')">
        {{ retryText }}
      </el-button>
    </template>

    <template v-else>
      <slot>
        <DsEmptyState
          :title="title || '还没有内容'"
          :description="description"
          :variant="'block'"
        />
      </slot>
    </template>
  </div>
</template>

<style scoped lang="scss">
.state-block {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--space-2);
  min-height: 96px;
  padding: var(--space-4) var(--space-3);
  text-align: center;
}

.state-block--refreshing {
  flex-direction: row;
  gap: var(--space-2);
  min-height: 0;
  padding: var(--space-1) var(--space-2);
  justify-content: flex-start;
  text-align: left;
}

.state-block__title {
  margin: 0;
  font-size: var(--font-size-13);
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
}

.state-block__title--error {
  color: var(--color-state-fault);
}

.state-block__desc {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
  max-width: 42em;
  overflow-wrap: anywhere;
}

.state-block__retry {
  margin-top: var(--space-1);
  min-width: 44px;
  min-height: 44px;
}

.state-block__dots {
  display: inline-flex;
  align-items: center;
  gap: 5px;

  i {
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: var(--color-fg-secondary);
    opacity: 0.35;
    animation: state-dot 1.2s ease-in-out infinite;
  }

  i:nth-child(2) {
    animation-delay: 0.2s;
  }

  i:nth-child(3) {
    animation-delay: 0.4s;
  }
}

.state-block__dots--small i {
  width: 4px;
  height: 4px;
}

@keyframes state-dot {
  0%,
  100% {
    opacity: 0.25;
  }
  50% {
    opacity: 0.9;
  }
}
</style>
