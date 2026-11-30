<script setup lang="ts">
/**
 * 应用外壳：侧栏三段式导航 + 页头 + 页面挂载点。
 *
 * 约定：
 * 1. 导航一律读 portal/nav.ts，不在组件里另写一份菜单；
 * 2. 样式一律用 shared/styles 的类名与变量，不写裸色值、不写圆角；
 * 3. 当前页用 [aria-current="page"] 标记，左落墨条与页码由 CSS 接管；
 * 4. 路由用简单的 href → 组件映射，未接入的导航项落到 PendingPage（写明为什么还没做），
 *    而不是留一张空白页让人以为坏了。
 */
import { computed, onMounted, ref } from "vue";
import { NAV, navNo, type NavItem } from "./portal/nav";
import AttendancePage from "./portal/pages/AttendancePage.vue";
import LoginPage from "./portal/pages/LoginPage.vue";
import MemberPage from "./portal/pages/MemberPage.vue";
import MigrationReportPage from "./portal/pages/MigrationReportPage.vue";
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

const current = ref("/members");

/**
 * 登录态在应用外壳里裁决一次：没令牌就整屏登录页，不再让每个页面各自处理 401。
 * 令牌变化后要重新读一次用户信息，所以用 ref 而不是直接读 localStorage。
 */
const user = ref<LoginUser | null>(getToken() ? getLoginUser() : null);
const loggedIn = computed(() => user.value !== null);

function onLoginDone(): void {
  user.value = getLoginUser();
  void loadProfile().then((profile) => {
    if (profile) user.value = profile;
  });
}

// 刷新页面后只剩令牌，昵称要再查一次；查不到就退回登录名，不影响使用
onMounted(() => {
  if (getToken()) void loadProfile().then((profile) => (user.value = profile));
});

function logout(): void {
  clearSession();
  user.value = null;
}
const currentItem = computed<NavItem | undefined>(() =>
  NAV.flatMap((group) => group.items).find((item) => item.href === current.value),
);
const currentNo = computed(() => navNo(current.value));

/** 已落地的页面；没有列在这里的导航项走占位页。 */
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

/**
 * 占位页的说明：讲清「这一页此刻没有数据源」，不是「还没设计」。
 *
 * 刻意不写页面名——菜单文案单一来源在 portal/nav.ts，这里重复一次就等于埋了一处
 * 「改名要改两地」的债（tests/test_web_scaffold.py 会盯这个）。
 */
const PENDING: Record<string, string> = {
};

function go(href: string): void {
  current.value = href;
}

const page = computed(() => PAGES[current.value]);
</script>

<template>
  <LoginPage v-if="!loggedIn" @done="onLoginDone" />

  <div v-else class="app-shell">
    <div class="signal-bar" aria-hidden="true"></div>

    <aside class="app-sidebar">
      <div class="side-brand">
        <span class="side-code">FORAY</span>
        <span class="side-code-sub">OA / V6</span>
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

    <main class="app-main">
      <div class="topbar">
        <span class="crumb">FORAY / {{ currentNo || "--" }}</span>
        <span class="topbar-chip">{{ currentItem?.en ?? "UNKNOWN" }}</span>
        <span class="topbar-user">
          {{ user?.nickname || user?.username || "已登录" }}
          <button class="btn topbar-logout" type="button" @click="logout">退出</button>
        </span>
      </div>

      <header class="page-head">
        <div class="page-head-inner">
          <p class="page-eyebrow">{{ currentItem?.href === "/quality" ? "STAGE 4 / DIAGNOSTICS" : "STAGE 4 / BACKEND" }}</p>
          <p class="page-en">{{ currentItem?.en ?? "" }}</p>
          <h1 class="page-title">
            <span class="page-no">{{ currentNo }}</span>
            {{ currentItem?.name ?? "未找到页面" }}
          </h1>
          <p class="page-desc">
            阶段 4 已交付四个运维向的看板页面；其余业务页面见各阶段的已知缺口。
          </p>
        </div>
      </header>

      <div class="page-body">
        <component :is="page" v-if="page" />

        <section v-else-if="PENDING[current]" class="card">
          <div class="module-head">
            <span class="module-tag">PENDING PAGE</span>
            <span class="t-sm">接口已通，页面待补</span>
          </div>
          <div class="module-body">
            <p class="t-sm">{{ PENDING[current] }}</p>
            <p class="t-sm">
              这一页没有数据源问题：后端接口已在使用中，缺的只是前端列表/表单。
              占位页刻意不画空表格，避免把「没做」伪装成「没有数据」。
            </p>
          </div>
        </section>

        <MemberPage v-else />
      </div>
    </main>
  </div>
</template>