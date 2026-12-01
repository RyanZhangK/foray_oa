<script setup lang="ts">
/**
 * 应用外壳：侧栏三段式导航 + 页头 + 页面挂载点。
 * 导航一律读 portal/nav.ts；路由用 href → 组件的哈希映射；登录态在此裁决一次。
 */
import { computed, onBeforeUnmount, onMounted, ref } from "vue";
import { NAV, navNo, type NavItem } from "./portal/nav";
import AttendancePage from "./portal/pages/AttendancePage.vue";
import LoginPage from "./portal/pages/LoginPage.vue";
import OverviewPage from "./portal/pages/OverviewPage.vue";
import ProjectPage from "./portal/pages/ProjectPage.vue";
import ProcurementPage from "./portal/pages/ProcurementPage.vue";
import QualityPage from "./portal/pages/QualityPage.vue";
import SchedulePage from "./portal/pages/SchedulePage.vue";
import TaskPage from "./portal/pages/TaskPage.vue";
import WorkbenchPage from "./portal/pages/WorkbenchPage.vue";
import {
  clearSession,
  getLoginUser,
  getToken,
  loadProfile,
  type LoginUser,
} from "./shared/element/session";

/** 从 URL 哈希还原当前页；哈希只承载「页级」语义（不含查询串），默认工作台。 */
function hashToPath(): string {
  const raw = window.location.hash.replace(/^#/, "");
  return raw.startsWith("/") ? raw : "/";
}

const current = ref(hashToPath());
const navOpen = ref(false);

/** 登录态：先探活再裁决；令牌失效时 loadProfile 会清会话并返回 null。 */
const user = ref<LoginUser | null>(null);
const authChecking = ref(false);
const entering = ref(false);
const loggedIn = computed(() => user.value !== null);

/** 进入系统的最短缓冲时长：保证加载动画可见，而非一闪而过。 */
const ENTER_MIN_MS = 450;
function tick(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function onLoginDone(): Promise<void> {
  entering.value = true;
  try {
    user.value = getLoginUser();
    const [profile] = await Promise.all([loadProfile(), tick(ENTER_MIN_MS)]);
    if (profile) user.value = profile;
  } finally {
    entering.value = false;
  }
}

// 刷新后只剩令牌：先探活一次再决定给主界面还是登录页，避免「令牌已失效却仍显示主界面、接口全 401」。
onMounted(async () => {
  if (!getToken()) return;
  authChecking.value = true;
  try {
    user.value = await loadProfile();
  } catch {
    user.value = null;
  } finally {
    authChecking.value = false;
  }
});

function logout(): void {
  clearSession();
  user.value = null;
}

// 前进/后退/手动改哈希时同步当前页，使深链接（如 #/tasks）刷新后仍回到原页面。
function syncFromHash(): void {
  const path = hashToPath();
  if (path !== current.value) current.value = path;
}
onMounted(() => {
  window.addEventListener("hashchange", syncFromHash);
});
onBeforeUnmount(() => {
  window.removeEventListener("hashchange", syncFromHash);
});

const currentItem = computed<NavItem | undefined>(() =>
  NAV.flatMap((group) => group.items).find((item) => item.href === current.value),
);
const currentGroup = computed(() =>
  NAV.find((group) => group.items.some((item) => item.href === current.value)),
);
const currentNo = computed(() => navNo(current.value));

/** 已落地页面：导航里的每一项都在这里登记（测试核对两边一一对应）。 */
const PAGES: Record<string, unknown> = {
  "/attendance": AttendancePage,
  "/overview": OverviewPage,
  "/": WorkbenchPage,
  "/projects": ProjectPage,
  "/schedule": SchedulePage,
  "/tasks": TaskPage,
  "/procurement": ProcurementPage,
  "/quality": QualityPage,
};

// 菜单文案的单一来源在 portal/nav.ts，这里不写死页名。

function go(href: string): void {
  // 统一通过 location.hash 驱动页面切换：前进/后退/手改地址栏都由 hashchange 收敛，
  // 避免 current 与地址栏各存一份状态、互相漂移。
  window.location.hash = href;
  navOpen.value = false;
}

const page = computed(() => PAGES[current.value]);
</script>

<template>
  <div v-if="authChecking" class="auth-boot" v-loading="true" element-loading-text="正在验证登录状态…"></div>
  <div v-else-if="entering" class="auth-boot" v-loading="true" element-loading-text="正在进入系统…"></div>
  <LoginPage v-else-if="!loggedIn" @done="onLoginDone" />

  <div v-else class="app-shell" :class="{ 'nav-open': navOpen }">
    <div class="signal-bar" aria-hidden="true"></div>

    <aside class="app-sidebar">
      <div class="side-brand">
        <span class="side-mark">F</span>
        <span class="side-brand-copy">
          <span class="side-brand-name">FORAY</span>
          <span class="side-brand-sub">OA · V6</span>
        </span>
      </div>

      <nav class="side-nav" aria-label="主导航">
        <template v-for="group in NAV" :key="group.label">
          <p class="side-nav-label">{{ group.label }}</p>
          <a
            v-for="item in group.items"
            :key="item.href"
            class="side-nav-item"
            :href="'#' + item.href"
            :aria-current="item.href === current ? 'page' : undefined"
            @click.prevent="go(item.href)"
          >
            <span class="nav-no">{{ item.no }}</span>
            <span class="nav-name">{{ item.name }}</span>
          </a>
        </template>
      </nav>
    </aside>

    <button
      v-if="navOpen"
      class="side-backdrop"
      type="button"
      aria-label="关闭导航"
      @click="navOpen = false"
    ></button>

    <main class="app-main">
      <div class="topbar">
        <button
          class="menu-btn"
          type="button"
          aria-label="打开导航"
          @click="navOpen = !navOpen"
        >
          <svg width="18" height="18" viewBox="0 0 18 18" fill="none" aria-hidden="true">
            <path
              d="M2 4.5h14M2 9h14M2 13.5h14"
              stroke="currentColor"
              stroke-width="1.6"
              stroke-linecap="round"
            />
          </svg>
        </button>
        <span class="crumb">FORAY / <b>{{ currentNo || "--" }}</b></span>
        <span class="topbar-chip">{{ currentItem?.en ?? "UNKNOWN" }}</span>
        <span class="topbar-user">
          {{ user?.nickname || user?.username || "已登录" }}
        </span>
        <button class="logout" type="button" @click="logout">退出</button>
      </div>

      <header class="page-head">
        <p class="page-byline">{{ currentGroup?.label ?? "" }}</p>
        <h1 class="page-title">
          <span class="page-no">{{ currentNo }}</span>
          {{ currentItem?.name ?? "未找到页面" }}
        </h1>
      </header>

      <div class="page-body">
        <component :is="page" v-if="page" />
        <el-empty v-else description="未找到页面" />
      </div>
    </main>
  </div>
</template>