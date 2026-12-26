<script setup lang="ts">
/**
 * ShellSidebar —— 主导航
 *
 * 设计规则落点：
 *   R3  当前项靠明度差（surface-raised 底）+ 左侧 2px 系统蓝指示，不用色条刷整行、不用蓝字
 *   R11 文案一律 sentence case 中文短语，不写英文大写、不加缩写
 *   菜单按业务分组：日常（概览/日程/考勤）、行政（采购）—— 分组标题是 11px 弱字，不是装饰编号
 *
 * 移动端抽屉里多一个关闭按钮（closable=true）。
 */
import { computed } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { storageClearApp } from '@/utils/storage'
import { DsThemeSwitch } from '@/components/ds'

interface NavItem {
  key: string
  label: string
  to: string
  icon: 'overview' | 'schedule' | 'attendance' | 'procurement'
}

interface NavGroup {
  label: string
  items: NavItem[]
}

const props = withDefaults(defineProps<{ activeNav?: string; closable?: boolean }>(), {
  activeNav: '',
  closable: false,
})

const emit = defineEmits<{ navigate: [] }>()

const router = useRouter()
const userStore = useUserStore()

const groups: NavGroup[] = [
  {
    label: '日常',
    items: [
      { key: 'overview', label: '概览', to: '/overview', icon: 'overview' },
      { key: 'schedule', label: '日程', to: '/schedule', icon: 'schedule' },
      { key: 'approvals', label: '审批', to: '/approvals', icon: 'procurement' },
      { key: 'notices', label: '公告', to: '/notices', icon: 'overview' },
      { key: 'members', label: '组织', to: '/members', icon: 'overview' },
      { key: 'messages', label: '消息', to: '/messages', icon: 'overview' },
      { key: 'attendance', label: '考勤', to: '/attendance', icon: 'attendance' },
    ],
  },
  {
    label: '行政',
    items: [{ key: 'procurement', label: '采购', to: '/procurement', icon: 'procurement' }],
  },
]

const brandInitial = computed(() => 'F')

async function onLogout() {
  emit('navigate')
  // 先清本地再回登录页：即使接口失败也不把脏会话带回去
  storageClearApp()
  userStore.clearSession()
  await router.replace({ name: 'Login' })
}
</script>

<template>
  <div class="nav" :class="{ 'nav--touch': closable }">
    <div class="nav__brand">
      <span class="nav__mark" aria-hidden="true">{{ brandInitial }}</span>
      <span class="nav__wordmark">Foray OA</span>
      <button
        v-if="closable"
        type="button"
        class="nav__close"
        aria-label="关闭主导航"
        @click="emit('navigate')"
      >
        <svg viewBox="0 0 16 16" width="14" height="14" aria-hidden="true" focusable="false">
          <path
            d="M4 4l8 8M12 4l-8 8"
            fill="none"
            stroke="currentColor"
            stroke-width="1.5"
            stroke-linecap="round"
          />
        </svg>
      </button>
    </div>

    <nav class="nav__groups" aria-label="业务模块">
      <div v-for="group in groups" :key="group.label" class="nav__group">
        <p class="nav__group-label">{{ group.label }}</p>
        <ul class="nav__list">
          <li v-for="item in group.items" :key="item.key">
            <RouterLink
              :to="item.to"
              class="nav__item"
              :class="{ 'is-active': props.activeNav === item.key }"
              :aria-current="props.activeNav === item.key ? 'page' : undefined"
              @click="emit('navigate')"
            >
              <span class="nav__icon" aria-hidden="true">
                <svg
                  v-if="item.icon === 'overview'"
                  viewBox="0 0 16 16"
                  width="16"
                  height="16"
                  focusable="false"
                >
                  <rect
                    x="2"
                    y="2"
                    width="5"
                    height="5"
                    rx="1.2"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.3"
                  />
                  <rect
                    x="9"
                    y="2"
                    width="5"
                    height="5"
                    rx="1.2"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.3"
                  />
                  <rect
                    x="2"
                    y="9"
                    width="5"
                    height="5"
                    rx="1.2"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.3"
                  />
                  <rect
                    x="9"
                    y="9"
                    width="5"
                    height="5"
                    rx="1.2"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.3"
                  />
                </svg>
                <svg
                  v-else-if="item.icon === 'schedule'"
                  viewBox="0 0 16 16"
                  width="16"
                  height="16"
                  focusable="false"
                >
                  <rect
                    x="2.5"
                    y="3"
                    width="11"
                    height="10.5"
                    rx="1.6"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.3"
                  />
                  <path
                    d="M2.5 6.2h11M5.5 1.8v2.4M10.5 1.8v2.4"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.3"
                    stroke-linecap="round"
                  />
                </svg>
                <svg
                  v-else-if="item.icon === 'attendance'"
                  viewBox="0 0 16 16"
                  width="16"
                  height="16"
                  focusable="false"
                >
                  <circle cx="8" cy="8" r="5.6" fill="none" stroke="currentColor" stroke-width="1.3" />
                  <path
                    d="M8 4.8V8l2.2 1.4"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.3"
                    stroke-linecap="round"
                  />
                </svg>
                <svg v-else viewBox="0 0 16 16" width="16" height="16" focusable="false">
                  <path
                    d="M2.5 5.2h11v7.3a1 1 0 0 1-1 1h-9a1 1 0 0 1-1-1z"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.3"
                  />
                  <path
                    d="M5.5 5.2V3.6a1 1 0 0 1 1-1h3a1 1 0 0 1 1 1v1.6"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.3"
                  />
                </svg>
              </span>
              <span class="nav__label">{{ item.label }}</span>
            </RouterLink>
          </li>
        </ul>
      </div>
    </nav>

    <div class="nav__foot">
      <div class="nav__user">
        <span class="nav__avatar" aria-hidden="true">{{ userStore.displayName.slice(0, 1) }}</span>
        <span class="nav__user-text">
          <span class="nav__user-name">{{ userStore.displayName }}</span>
          <span class="nav__user-meta">
            <template v-if="userStore.isRetired">只读</template>
            <template v-else>{{ userStore.user?.deptName || '未分配部门' }}</template>
          </span>
        </span>
      </div>
      <DsThemeSwitch class="nav__theme" />
      <button type="button" class="nav__logout" @click="onLogout">退出登录</button>
    </div>
  </div>
</template>

<style scoped lang="scss">
.nav {
  display: flex;
  flex-direction: column;
  height: 100%;
  padding: 16px 12px 12px;
  gap: 20px;
}

.nav__brand {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 20px;
  padding: 0 4px;
}

.nav__mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  border-radius: 6px;
  background: var(--color-surface-raised);
  border: 1px solid var(--color-line-strong);
  font-family: var(--font-serif);
  font-size: var(--font-size-12);
  line-height: 1;
  color: var(--color-fg);
}

.nav__wordmark {
  flex: 1;
  font-family: var(--font-serif);
  font-size: var(--font-size-15);
  font-weight: var(--font-weight-medium);
  letter-spacing: 0.01em;
  color: var(--color-fg);
}

.nav__close {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--color-fg-secondary);
  cursor: pointer;

  &:hover {
    background: var(--color-hover);
    color: var(--color-fg);
  }
}

.nav__groups {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 18px;
  min-height: 0;
  overflow-y: auto;
}

.nav__group {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.nav__group-label {
  margin: 0 0 4px;
  padding: 0 10px;
  font-size: var(--font-size-11);
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
}

.nav__list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

/* 当前项：明度差底色 + 2px 系统蓝左侧指示 */
.nav__item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  height: var(--density-control-height);
  padding: 0 10px;
  border-radius: var(--radius-sm);
  color: var(--color-fg-secondary);
  text-decoration: none;
  font-size: var(--font-size-13);
  line-height: var(--line-height-ui);
  transition:
    background-color var(--duration-fast) var(--ease-out),
    color var(--duration-fast) var(--ease-out),
    outline-color var(--duration-fast) var(--ease-out);

  &:hover {
    background: var(--color-hover);
    color: var(--color-fg);
  }

  &:active {
    background: var(--color-active);
  }

  &.is-active {
    background: var(--color-surface-raised);
    color: var(--color-fg);
    font-weight: var(--font-weight-medium);
  }

  &.is-active::before {
    content: '';
    position: absolute;
    left: 0;
    top: 8px;
    bottom: 8px;
    width: var(--size-nav-indicator);
    border-radius: var(--radius-pill);
    background: var(--color-state-progress);
  }

  /* 键盘焦点：全局 :focus-visible 管轮廓的粗细与偏移，这里只把颜色钉死成系统蓝。
     全局规则会让 outline-color 参与 120ms 的颜色过渡，从 UA 色缓入的过程中
     实测会读到 currentColor（白）—— 导航项自带 color 过渡，锁色可去掉这个中间态。 */
  &:focus-visible {
    outline-color: var(--color-focus-ring);
    transition-property: background-color, color;
  }
}

.nav__icon {
  display: inline-flex;
  color: currentColor;
  opacity: 0.86;
}

.nav__item.is-active .nav__icon {
  opacity: 1;
}

.nav__label {
  flex: 1;
}

.nav__foot {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-top: 12px;
  border-top: 1px solid var(--color-line);
}

.nav__user {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 2px 4px;
  min-width: 0;
}

.nav__avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 24px;
  height: 24px;
  border-radius: 50%;
  background: var(--color-surface-raised);
  border: 1px solid var(--color-line);
  color: var(--color-fg);
  font-size: var(--font-size-11);
  line-height: 1;
}

.nav__user-text {
  display: flex;
  flex-direction: column;
  min-width: 0;
  line-height: 1.3;
}

.nav__user-name {
  font-size: var(--font-size-12);
  color: var(--color-fg);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.nav__user-meta {
  font-size: var(--font-size-11);
  color: var(--color-fg-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.nav--touch .nav__item {
  min-height: 44px;
}

.nav--touch .nav__logout {
  min-height: 44px;
}

.nav--touch .nav__close {
  width: 44px;
  height: 44px;
}

.nav__theme {
  align-self: flex-start;
}

.nav--touch .nav__theme :deep(.theme-switch__trigger) {
  min-height: 44px;
}

.nav--touch .nav__theme :deep(.theme-switch__item) {
  min-height: 44px;
}

.nav__logout {
  align-self: flex-start;
  min-height: 32px;
  padding: 0 8px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--color-fg-secondary);
  font-size: var(--font-size-11);
  cursor: pointer;
  transition:
    color var(--duration-fast) var(--ease-out),
    background-color var(--duration-fast) var(--ease-out);

  &:hover {
    color: var(--color-fg-secondary);
    background: var(--color-hover);
  }
}
</style>
