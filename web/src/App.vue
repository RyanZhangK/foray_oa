<script setup lang="ts">
/**
 * 应用外壳：侧栏分组导航 + 页头 + 页面挂载点 + 通知中心入口。
 *
 * 三件事在这里裁决一次：登录态、页面可见性（读服务端 menus）、当前路由。
 * 菜单文案与编号一律读 portal/nav.ts；页面可见性只认服务端返回的 menus，
 * 前端不按角色做二次推断——隐藏入口不是权限控制，接口层才是。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { NAV, REDIRECTS, navNo, type NavItem } from "./portal/nav";
import AdminPage from "./portal/pages/AdminPage.vue";
import AttendancePage from "./portal/pages/AttendancePage.vue";
import LoginPage from "./portal/pages/LoginPage.vue";
import OverviewPage from "./portal/pages/OverviewPage.vue";
import ProjectPage from "./portal/pages/ProjectPage.vue";
import ProcurementPage from "./portal/pages/ProcurementPage.vue";
import QualityPage from "./portal/pages/QualityPage.vue";
import SchedulePage from "./portal/pages/SchedulePage.vue";
import SettingsPage from "./portal/pages/SettingsPage.vue";
import TaskPage from "./portal/pages/TaskPage.vue";
import WorkbenchPage from "./portal/pages/WorkbenchPage.vue";
import NoticeDrawer from "./shared/ui/NoticeDrawer.vue";
import {
  clearSession,
  getLoginUser,
  getToken,
  loadProfile,
  type LoginUser,
} from "./shared/element/session";
import { fetchMyMenus } from "./shared/api/foray";

/** 从 URL 哈希还原当前页；查询串统一放在 `#` 之前（`?tab=audit#/admin`），哈希只承载页级语义。 */
function hashToPath(): string {
  const raw = window.location.hash.replace(/^#/, "");
  return raw.startsWith("/") ? raw : "/";
}

/**
 * 路径与查询串分开。
 *
 * 深链要带页签（`#/admin?tab=audit`），若把整串当路径去查 PAGES，
 * 会落到「页面不存在」。所以 current 保留原串给页签页自己解析，
 * 做页面查找时一律用 currentPath。
 */
function pathOf(raw: string): string {
  const cut = raw.indexOf("?");
  return cut < 0 ? raw : raw.slice(0, cut) || "/";
}

const current = ref(hashToPath());
const currentPath = computed(() => pathOf(current.value));
const navOpen = ref(false);
const noticeOpen = ref(false);

/** 登录态：先探活再裁决；令牌失效时 loadProfile 会清会话并返回 null。 */
const user = ref<LoginUser | null>(null);
const authChecking = ref(false);
const entering = ref(false);
const loggedIn = computed(() => user.value !== null);

/** 服务端给出的可见页面；null 表示还没拿到（此时全亮，服务端仍会校验数据）。 */
const menus = ref<string[] | null>(null);
const role = ref<string>("");

/** 进入系统的最短缓冲时长：保证加载动画可见，而非一闪而过。 */
const ENTER_MIN_MS = 450;
function tick(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function canSee(href: string): boolean {
  if (menus.value === null) return true;
  return menus.value.includes(href);
}

async function refreshMenus(): Promise<void> {
  try {
    const info = await fetchMyMenus();
    menus.value = info.menus ?? [];
    role.value = info.role ?? "";
  } catch {
    // 取不到可见性时保持「全亮」：宁可多显示入口，也不要因为一次网络抖动把人锁在外面。
    menus.value = null;
  }
}

async function onLoginDone(): Promise<void> {
  entering.value = true;
  try {
    user.value = getLoginUser();
    const [profile] = await Promise.all([loadProfile(), tick(ENTER_MIN_MS)]);
    if (profile) user.value = profile;
    void refreshMenus();
  } finally {
    entering.value = false;
  }
}

// 刷新后只剩令牌：先探活一次再决定给主界面还是登录页，避免「令牌已失效却仍显示主界面、接口全 401」。
onMounted(async () => {
  if (!getToken()) {
    syncFromHash();
    return;
  }
  authChecking.value = true;
  try {
    user.value = await loadProfile();
    if (user.value) await refreshMenus();
  } finally {
    authChecking.value = false;
    syncFromHash();
  }
});

function logout(): void {
  clearSession();
  user.value = null;
  menus.value = null;
  window.location.hash = "";
}

/**
 * 地址栏 → current 的唯一收敛点。
 *
 * 旧路径（/overview、/quality）在这里软着陆到新归属，同时把 hash 换掉，
 * 避免后退键在两套地址之间来回弹。
 */
function syncFromHash(): void {
  const next = hashToPath();
  const redirect = REDIRECTS[next];
  if (redirect) {
    window.location.hash = redirect.includes("#") ? redirect : "#" + redirect;
    current.value = redirect.split("#").pop() || "/";
    return;
  }
  current.value = next;
}

onMounted(() => window.addEventListener("hashchange", syncFromHash));
onBeforeUnmount(() => window.removeEventListener("hashchange", syncFromHash));

const visibleNav = computed(() =>
  NAV.map((group) => ({ ...group, items: group.items.filter((item) => canSee(item.href)) })).filter(
    (group) => group.items.length > 0,
  ),
);

const currentItem = computed<NavItem | undefined>(() =>
  NAV.flatMap((group) => group.items).find((item) => item.href === currentPath.value),
);
const currentGroup = computed(() =>
  NAV.find((group) => group.items.some((item) => item.href === currentPath.value)),
);
const currentNo = computed(() => navNo(currentPath.value));

/**
 * 一级页面：导航里的每一项都在这里登记（测试核对两边一一对应）。
 */
const PAGES: Record<string, unknown> = {
  "/": WorkbenchPage,
  "/procurement": ProcurementPage,
  "/schedule": SchedulePage,
  "/attendance": AttendancePage,
  "/settings": SettingsPage,
  "/admin": AdminPage,
};

/**
 * 钻取页面：不进侧栏，靠卡片与表格跳转，以及旧书签软着陆。
 */
const DRILL_PAGES: Record<string, unknown> = {
  "/tasks": TaskPage,
  "/projects": ProjectPage,
  "/overview": OverviewPage,
  "/quality": QualityPage,
};

// 菜单文案的单一来源在 portal/nav.ts，这里不写死页名。

function go(href: string): void {
  // 统一通过 location.hash 驱动页面切换：前进/后退/手改地址栏都由 hashchange 收敛，
  // 避免 current 与地址栏各存一份状态、互相漂移。
  window.location.hash = href;
  navOpen.value = false;
}

const page = computed(() => PAGES[currentPath.value] ?? DRILL_PAGES[currentPath.value]);
/** 一级页面但当前角色看不见：渲染无权空态，且不发起业务请求。 */
const blocked = computed(() => !DRILL_PAGES[currentPath.value] && !canSee(currentPath.value));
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
          <span class="side-brand-sub">OA · V7</span>
        </span>
      </div>

      <nav class="side-nav" aria-label="主导航">
        <template v-for="group in visibleNav" :key="group.label">
          <p class="side-nav-label">{{ group.label }}</p>
          <a
            v-for="item in group.items"
            :key="item.href"
            class="side-nav-item"
            :href="'#' + item.href"
            :aria-current="item.href === currentPath ? 'page' : undefined"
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
          :aria-expanded="navOpen"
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
        <span class="topbar-chip">{{ currentItem?.en ?? "DETAIL" }}</span>
        <button
          class="bell"
          type="button"
          aria-label="打开通知中心"
          @click="noticeOpen = true"
        >
          通知
        </button>
        <span class="topbar-user">
          {{ user?.nickname || user?.username || "已登录" }}
        </span>
        <button class="logout" type="button" @click="logout">退出</button>
      </div>

      <header class="page-head">
        <p class="page-byline">{{ currentGroup?.label ?? (currentItem ? "" : "DETAIL") }}</p>
        <h1 class="page-title">
          <span class="page-no">{{ currentNo }}</span>
          {{ currentItem?.name ?? "详情" }}
        </h1>
      </header>

      <div class="page-body">
        <el-result
          v-if="blocked"
          icon="warning"
          title="没有访问这个页面的权限"
          sub-title="这个入口按你的角色不开放。如果你认为这是误判，请联系队长或维护员调整授权。"
        />
        <component :is="page" v-else-if="page" />
        <el-result v-else icon="info" title="页面不存在" sub-title="地址可能已失效，用侧栏回到 01 继续。" />
      </div>
    </main>

    <NoticeDrawer v-model="noticeOpen" />
  </div>
</template>