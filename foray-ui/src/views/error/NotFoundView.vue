<script setup lang="ts">
/**
 * 404
 *
 * 空态给方向（R10）：不是"页面不见了"就结束，而是告诉用户下一步点哪。
 * 已登录时留在壳内（侧栏可继续导航）；未登录时直接给"去登录"。
 */
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import { DsEmptyState } from '@/components/ds'
import { currentWeekRange } from '@/utils/format'
import { storageGet, STORAGE_KEYS } from '@/utils/storage'

const loggedIn = computed(() => Boolean(storageGet<string>(STORAGE_KEYS.accessToken, '')))
const week = computed(() => currentWeekRange())
</script>

<template>
  <div class="not-found">
    <DsEmptyState
      variant="block"
      title="这个地址没有对应页面。"
      description="链接可能过期了。回到概览，或者直接去日程看本周安排。"
    >
      <template #actions>
        <div class="not-found__actions">
          <RouterLink v-if="loggedIn" to="/overview" class="not-found__link">回概览</RouterLink>
          <RouterLink v-if="loggedIn" to="/schedule" class="not-found__link">看日程</RouterLink>
          <RouterLink v-else to="/login" class="not-found__link">去登录</RouterLink>
        </div>
      </template>
    </DsEmptyState>
    <p class="not-found__meta">本周从 {{ week.startStr }} 到 {{ week.endStr }}</p>
  </div>
</template>

<style scoped lang="scss">
.not-found {
  min-height: 60vh;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--space-4);
}

.not-found__actions {
  display: flex;
  gap: var(--space-3);
}

.not-found__link {
  padding: 6px 0;
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
  text-decoration: none;
  transition: color var(--transition-color);
}

.not-found__link:hover {
  color: var(--color-fg);
}

.not-found__meta {
  margin: 0;
  font-family: var(--font-mono);
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
}
</style>
