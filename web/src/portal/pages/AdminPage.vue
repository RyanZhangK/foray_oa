<script setup lang="ts">
/**
 * 管理中心（/admin）：组织与成员 / 角色与权限 / 审批配置 / 通知发布 / 操作审计。
 *
 * 三件与全局约定相关的事：
 * 1. 路由：`/admin` 只在 menus 含 `/admin` 时可见；组长（leader）也能进 —— 所以页面内部
 *    必须自己说明「非站长只读」，不能指望路由拦住。
 * 2. 页签状态写进 URL 且放在 `#` 之前（`?tab=audit#/admin`）—— 写成 `#/admin?tab=audit`
 *    会让 App 的 path 解析带上一串查询串，直接落到「页面不存在」。
 * 3. `?tab=` 两种位置都读：因为 00-plan 里 /quality → /admin?tab=audit 的重定向就是这么写的。
 */
import { computed, onMounted, ref } from "vue";
import { fetchMyMenus } from "../../shared/api/foray";
import AdminOrg from "../../shared/ui/admin/AdminOrg.vue";
import AdminRoles from "../../shared/ui/admin/AdminRoles.vue";
import AdminApproval from "../../shared/ui/admin/AdminApproval.vue";
import AdminNotice from "../../shared/ui/admin/AdminNotice.vue";
import AdminAudit from "../../shared/ui/admin/AdminAudit.vue";
import { roleText } from "../../shared/ui/admin/groups";

const TABS = [
  { key: "org", label: "组织与成员" },
  { key: "roles", label: "角色与权限" },
  { key: "approval", label: "审批配置" },
  { key: "notice", label: "通知发布" },
  { key: "audit", label: "操作审计" },
] as const;

type TabKey = (typeof TABS)[number]["key"];

/**
 * 项目里没有 vue-router（App.vue 自己按 hash 做路由），所以手工解析：
 * 先看 `?tab=`（规范位置），再看 hash 里的查询串（历史链接可能写成 `#/admin?tab=…`）。
 */
function readTabFromUrl(): TabKey {
  if (typeof window === "undefined") return "org";
  const candidates: string[] = [new URLSearchParams(window.location.search).get("tab") ?? ""];
  const hashQuery = window.location.hash.split("?")[1];
  if (hashQuery) candidates.push(new URLSearchParams(hashQuery).get("tab") ?? "");
  const found = TABS.find((item) => candidates.includes(item.key));
  return found?.key ?? "org";
}

/**
 * 通知发布与操作审计含写操作（管理员权限码 `foray:admin:notice` / `foray:admin:audit`
 * 只授给站长），所以非站长这里直接把这两个页签藏掉 —— 展示一个点进去必然 403 的入口
 * 比不展示更糟。角色未读到时按非站长处理，等 `/me/groups` 回来再放开。
 */
const visibleTabs = computed(() =>
  isAdmin.value ? TABS : TABS.filter((item) => item.key !== "notice" && item.key !== "audit"),
);

const requested = readTabFromUrl();
const active = ref<TabKey>(requested);
const role = ref("");

const isAdmin = computed(() => role.value === "admin");

function selectTab(key: string | number): void {
  const next = TABS.find((item) => item.key === key);
  if (!next) return;
  active.value = next.key;
  // 只改查询串、不动 hash：hash 一旦带查询串，App 的 PAGES 就命不中，刷新会变「页面不存在」。
  if (typeof window !== "undefined") {
    const hash = window.location.hash || "#/admin";
    window.history.replaceState(null, "", `?tab=${next.key}${hash}`);
  }
}

onMounted(async () => {
  try {
    const mine = await fetchMyMenus();
    role.value = mine.role ?? "";
  } catch {
    // 角色读不到时不做权限推断，下面横幅自然不出现；各分区会各自说明。
  }
  // 读不到角色或不是站长时，请求的 notice/audit 页签不在可见范围里 —— 回落到第一个
  if (!visibleTabs.value.some((item) => item.key === active.value)) {
    active.value = visibleTabs.value[0]?.key ?? "org";
  }
});
</script>

<template>
  <div class="page-stack">
    <div class="row-between admin-head">
      <div class="row">
        <el-tag v-if="role" size="small" effect="plain" disable-transitions>{{ roleText(role) }}</el-tag>
        <el-tag v-if="isAdmin" size="small" type="success" effect="plain" disable-transitions>可写</el-tag>
        <el-tag v-else size="small" type="info" effect="plain" disable-transitions>只读视角</el-tag>
        <span class="t-sub">{{ visibleTabs.length }} 个分区 · 组织成员名单、通知发布、操作审计均已接通</span>
      </div>
      <span class="t-micro">每块都会标注「已接通 / 仅界面 / 待后端」</span>
    </div>

    <el-alert
      v-if="role && !isAdmin"
      type="info"
      :closable="false"
      show-icon
      title="管理中心对非站长只读"
      description="你可以查看角色矩阵、审批配置与各分区的接口状态；组织成员改动、通知发布、审计恢复等写操作仅站长可用，页面里的写按钮对你这颗角色一律禁用。"
    />

    <el-tabs :model-value="active" class="admin-tabs" @tab-change="selectTab">
      <el-tab-pane v-for="tab in visibleTabs" :key="tab.key" :name="tab.key" :label="tab.label" lazy>
        <AdminOrg v-if="tab.key === 'org'" />
        <AdminRoles v-else-if="tab.key === 'roles'" @go="selectTab" />
        <AdminApproval v-else-if="tab.key === 'approval'" />
        <AdminNotice v-else-if="tab.key === 'notice'" />
        <AdminAudit v-else-if="tab.key === 'audit'" />
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<style scoped>
.admin-head {
  align-items: center;
  padding: 0 var(--sp-1);
}

.admin-tabs :deep(.el-tabs__header) {
  margin-bottom: var(--sp-4);
}
</style>