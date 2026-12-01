<script setup lang="ts">
/**
 * 设置页（/settings）：账号 / 个性化 / 安全 三个分区。
 *
 * 布局按 02-visual 的断点约定：≥1280 左侧目录 200px + 右侧内容；900~1279 目录收成
 * 顶部横向条；<900 单列。滚动定位用原生 scrollIntoView（不加平滑动画，
 * 否则「减少动态效果」的用户也要被迫看一段滚动）。
 *
 * 三个分区组件各自负责「已接通 / 仅界面 / 待后端」的标注 —— 页面这一层不替它们
 * 声明能力，避免以后接口接通了页面还留着一句过期的「待接入」。
 */
import { onBeforeUnmount, onMounted, ref } from "vue";
import SettingsAccount from "../../shared/ui/admin/SettingsAccount.vue";
import SettingsPreference from "../../shared/ui/admin/SettingsPreference.vue";
import SettingsSecurity from "../../shared/ui/admin/SettingsSecurity.vue";

const SECTIONS = [
  { key: "account", label: "账号", hint: "资料、头像、部门与角色" },
  { key: "preference", label: "个性化", hint: "主题、密度、动效、通知" },
  { key: "security", label: "安全", hint: "密码、登录设备、退出" },
] as const;

type SectionKey = (typeof SECTIONS)[number]["key"];

const active = ref<SectionKey>("account");
let observer: IntersectionObserver | null = null;

function goTo(key: SectionKey): void {
  active.value = key;
  document.getElementById(`set-${key}`)?.scrollIntoView({ block: "start" });
}

onMounted(() => {
  // 目录高亮跟着滚动走：否则点过一次之后停在那儿，滚到安全区了还亮着「账号」。
  if (typeof IntersectionObserver === "undefined") return;
  const nodes = SECTIONS.map((item) => document.getElementById(`set-${item.key}`)).filter(
    (node): node is HTMLElement => node !== null,
  );
  if (nodes.length === 0) return;
  observer = new IntersectionObserver(
    (entries) => {
      const top = entries
        .filter((entry) => entry.isIntersecting)
        .sort((left, right) => right.intersectionRatio - left.intersectionRatio)[0];
      const key = top?.target.getAttribute("data-set-key");
      if (key) active.value = key as SectionKey;
    },
    { rootMargin: "-15% 0px -55% 0px", threshold: [0.05, 0.4] },
  );
  nodes.forEach((node) => observer?.observe(node));
});

onBeforeUnmount(() => observer?.disconnect());
</script>

<template>
  <div class="page-stack">
    <div class="set-layout">
      <nav class="set-nav" aria-label="设置分区">
        <button
          v-for="item in SECTIONS"
          :key="item.key"
          type="button"
          class="set-nav-item"
          :class="{ 'is-active': active === item.key }"
          :aria-current="active === item.key ? 'true' : undefined"
          @click="goTo(item.key)"
        >
          <span class="set-nav-label">{{ item.label }}</span>
          <span class="set-nav-hint">{{ item.hint }}</span>
        </button>
      </nav>

      <div class="stack set-body">
        <div id="set-account" data-set-key="account" class="set-anchor">
          <SettingsAccount />
        </div>
        <div id="set-preference" data-set-key="preference" class="set-anchor">
          <SettingsPreference />
        </div>
        <div id="set-security" data-set-key="security" class="set-anchor">
          <SettingsSecurity />
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.set-layout {
  display: grid;
  grid-template-columns: 200px minmax(0, 1fr);
  gap: var(--sp-5);
  align-items: start;
}

.set-nav {
  position: sticky;
  top: var(--sp-4);
  display: grid;
  gap: var(--sp-1);
  padding: var(--sp-2);
  background: var(--c-surface);
  border: 1px solid var(--c-hidden);
  border-radius: var(--radius-lg);
}

.set-nav-item {
  display: grid;
  gap: var(--sp-1);
  padding: var(--sp-2) var(--sp-3);
  text-align: left;
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius);
  cursor: pointer;
  transition: background var(--t-fast) var(--ease-soft), border-color var(--t-fast) var(--ease-soft);
}

.set-nav-item:hover {
  background: var(--c-hover);
}

.set-nav-item:focus-visible {
  outline: var(--focus-ring) solid var(--c-primary-text);
  outline-offset: var(--focus-offset);
}

.set-nav-item.is-active {
  background: var(--c-primary-soft);
  border-color: var(--c-primary-line);
}

.set-nav-label {
  font-size: var(--fs-13);
  font-weight: 600;
  color: var(--c-text-2);
}

.set-nav-item.is-active .set-nav-label {
  color: var(--c-primary-text);
}

.set-nav-hint {
  font-size: var(--fs-11);
  color: var(--c-text-4);
}

.set-body {
  gap: var(--sp-5);
}

.set-anchor {
  scroll-margin-top: var(--sp-5);
}

/* 平板及以下：目录收成顶部横向条，不再占一列。 */
@media (max-width: 1279px) {
  .set-layout {
    grid-template-columns: minmax(0, 1fr);
  }

  .set-nav {
    position: static;
    display: flex;
    gap: var(--sp-2);
    overflow-x: auto;
  }

  .set-nav-item {
    flex: 0 0 auto;
  }
}

@media (prefers-reduced-motion: reduce) {
  .set-nav-item {
    transition: none;
  }
}
</style>