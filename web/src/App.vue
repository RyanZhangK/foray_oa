<script setup lang="ts">
/**
 * 阶段 1 前端骨架：只验证「设计系统 + 导航契约」能跑起来，不承载业务页面。
 *
 * 约定：
 * 1. 导航一律读 portal/nav.ts，不在组件里另写一份菜单；
 * 2. 样式一律用 shared/styles 的类名与变量，不写裸色值、不写圆角；
 * 3. 当前页用 [aria-current="page"] 标记，左落墨条与页码由 CSS 接管。
 */
import { computed, ref } from "vue";
import { NAV, navNo, type NavItem } from "./portal/nav";
import MemberPage from "./portal/pages/MemberPage.vue";

const current = ref("/members");
const currentItem = computed<NavItem | undefined>(() =>
  NAV.flatMap((group) => group.items).find((item) => item.href === current.value),
);
const currentNo = computed(() => navNo(current.value));

function go(href: string): void {
  current.value = href;
}
</script>

<template>
  <div class="app-shell">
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
      </div>

      <header class="page-head">
        <div class="page-head-inner">
          <p class="page-eyebrow">STAGE 1 / SKELETON</p>
          <p class="page-en">{{ currentItem?.en ?? "" }}</p>
          <h1 class="page-title">
            <span class="page-no">{{ currentNo }}</span>
            {{ currentItem?.name ?? "未找到页面" }}
          </h1>
          <p class="page-desc">前端骨架已接入设计系统与三段式导航；业务页面在阶段 2 起落地。</p>
        </div>
      </header>

      <div class="page-body">
        <MemberPage />

        <section class="card">
          <div class="module-head">
            <span class="module-tag">STATUS</span>
            <span class="t-sm">骨架就绪</span>
          </div>
          <div class="module-body">
            <p class="t-sm">
              令牌、外壳、组件三层来自 <code>web/src/shared/styles</code>；
              导航来自 <code>web/src/portal/nav.ts</code>。两者都不在本组件里重复定义。
            </p>
          </div>
        </section>
      </div>
    </main>
  </div>
</template>