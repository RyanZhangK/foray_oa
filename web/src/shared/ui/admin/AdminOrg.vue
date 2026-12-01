<script setup lang="ts">
/**
 * 管理中心 · 组织与成员。
 *
 * 能确定的只有两件事：我是谁（role）、我能看哪些组（viewableGroups）。
 * 成员名单本身依赖 `GET /foray/member/list?deptIds=` —— 该端点当前 404，
 * 所以表格位置给的是「待接入 + 接口需求」，不放空表格、不编人数。
 *
 * 组列表的 deptId 来自 `GET /foray/me/depts`（组名 → deptId）。返回空对象不是错误：
 * 站长（admin）的 viewableGroups 是空数组，语义是「全部组」，不是「没有组」。
 */
import { computed, onMounted, ref } from "vue";
import { ElMessage } from "element-plus";
import type { MyMenus } from "../../api/foray";
import { fetchMyMenus } from "../../api/foray";
import {
  failureOf,
  fetchMemberList,
  fetchMyDeptIds,
  type ApiFailure,
  type MemberRow,
  MEMBER_STATUS_TEXT,
  type PendingApi,
} from "./api";
import { groupLabel, roleText, visibleGroupCodes } from "./groups";
import { seesAllGroups } from "./roles";
import AdminPending from "./AdminPending.vue";

const MEMBER_APIS: PendingApi[] = [
  {
    method: "GET",
    path: "/admin-api/foray/member/list?deptIds=",
    params: "deptIds 逗号分隔；省略 = 调用者可见的全部组。越界的组会被剔除而不报错，只返回启用账号",
    permission: "权限码 foray:member:query（已落库 system_menu 25431，已授站长 / 组长 / 维护员 / 队员；访客无）",
    semantics:
      "按部门 id 批量取成员：昵称、用户名、部门 id、部门名、账号状态。服务端按调用者的数据权限筛组，越界的组直接剔除而不是回 403；只返回启用账号。",
  },
  {
    method: "PUT",
    path: "/admin-api/foray/member/status",
    params: "body：{ userId, status }（0 开启 / 1 停用）",
    permission: "ADMIN 全部；LEADER 仅本组成员且不能操作角色不低于自己的人",
    semantics: "启用 / 停用成员账号。停用后该账号登录即被拒，但历史数据保留。",
  },
  {
    method: "POST",
    path: "/admin-api/foray/member/transfer",
    params: "body：{ userId, targetDeptId }",
    permission: "ADMIN，或源组 LEADER 且目标组也在其可见范围内",
    semantics: "转组：改成员的部门归属，并按新组重算其数据可见范围。转组不自动迁移待办。",
  },
  {
    method: "POST",
    path: "/admin-api/foray/member/handover",
    params: "body：{ fromUserId, toUserId, scope?: 'all' | 'dept' }",
    permission: "ADMIN，或 fromUserId 所在组 LEADER",
    semantics:
      "负责人交接：把 fromUserId 名下未完成的事项 / 采购 / 日程责任人批量转给 toUserId，并写一条操作审计。成员离开时的「待办归属」就走这条，不允许留成无主事项。",
  },
];

interface GroupCard {
  code: string;
  name: string;
  deptId: number | null;
  access: string;
}

const loadingGroups = ref(true);
const groupsFailure = ref<ApiFailure | null>(null);
const role = ref("member");
const viewableGroups = ref<string[]>([]);
const deptIdByName = ref<Record<string, number>>({});
const deptLookupFailed = ref(false);

const members = ref<MemberRow[]>([]);
const memberState = ref<"loading" | "ready" | "pending" | "denied" | "error">("loading");
const memberMessage = ref("");

const roleLabel = computed(() => roleText(role.value));
const allGroups = computed(() => seesAllGroups(role.value));

const groupCards = computed<GroupCard[]>(() => {
  const codes = visibleGroupCodes(role.value, viewableGroups.value);
  return codes.map((code) => {
    const name = groupLabel(code);
    return {
      code,
      name,
      deptId: deptIdByName.value[name] ?? null,
      access:
        role.value === "admin"
          ? "全部组 · 可写"
          : role.value === "leader"
            ? "本组 · 可写"
            : role.value === "maintainer"
              ? "跨组 · 只读"
              : role.value === "member"
                ? "本组 · 只读"
                : "不可见",
    };
  });
});

/** 站长的 /me/depts 是空对象：这时 deptId 由后端按权限展开，不是「取不到」。 */
function deptIdText(card: GroupCard): string {
  if (card.deptId !== null) return `部门 id：${card.deptId}`;
  return allGroups.value ? "部门 id：由后端按权限展开" : "部门 id：未取到";
}

const memberCountText = computed(() => (memberState.value === "ready" ? `${members.value.length} 人` : "人数待确认"));

async function loadMembers(): Promise<void> {
  const deptIds = groupCards.value.map((card) => card.deptId).filter((id): id is number => id !== null);
  // 站长（admin）的 /me/depts 是空对象，但 /member/list 省略 deptIds 就是「全部可见组」，
  // 所以这时不要报「取不到 deptId」，直接空数组交给后端兜底。
  if (deptIds.length === 0 && seesAllGroups(role.value)) {
    memberState.value = "loading";
    try {
      members.value = await fetchMemberList([]);
      memberState.value = "ready";
    } catch (error) {
      const failure = failureOf(error);
      memberMessage.value = failure.message;
      memberState.value = failure.kind === "pending" ? "pending" : failure.kind === "expired" ? "denied" : "error";
    }
    return;
  }
  if (deptIds.length === 0) {
    // deptId 拿不到就没法查；这不等于「没有成员」，要说清是缺映射。
    memberState.value = "pending";
    memberMessage.value = deptLookupFailed.value
      ? "部门 id 映射没取到（/foray/me/depts 返回空）。站点管理员的全组视图也需要后端提供 deptId，否则 member/list 无法查询。"
      : "没有可见组，无法按部门查询成员。";
    return;
  }
  memberState.value = "loading";
  try {
    members.value = await fetchMemberList(deptIds);
    memberState.value = "ready";
  } catch (error) {
    const failure = failureOf(error);
    memberMessage.value = failure.message;
    memberState.value =
      failure.kind === "pending" ? "pending" : failure.kind === "denied" ? "denied" : failure.kind === "expired" ? "denied" : "error";
  }
}

onMounted(async () => {
  try {
    const mine: MyMenus = await fetchMyMenus();
    role.value = mine.role ?? "member";
    viewableGroups.value = mine.viewableGroups ?? [];
  } catch (error) {
    groupsFailure.value = failureOf(error);
  } finally {
    loadingGroups.value = false;
  }

  try {
    deptIdByName.value = await fetchMyDeptIds();
    deptLookupFailed.value = Object.keys(deptIdByName.value).length === 0;
  } catch {
    deptLookupFailed.value = true;
  }

  await loadMembers();
});

function retryMembers(): void {
  void loadMembers();
  ElMessage.info("正在重新查询成员列表");
}
</script>

<template>
  <section class="card sec">
    <header class="row-between sec-head">
      <div class="row">
        <h2 class="module-title">组织与成员</h2>
        <el-tag size="small" effect="plain" disable-transitions>{{ roleLabel }}</el-tag>
        <el-tag v-if="allGroups" size="small" type="info" effect="plain" disable-transitions>全局视图</el-tag>
      </div>
      <span class="t-sub">数据源：GET /foray/me/groups · /foray/me/depts</span>
    </header>

    <el-alert
      v-if="groupsFailure"
      type="error"
      :closable="false"
      show-icon
      :title="`读取「我的组」失败：${groupsFailure.message}`"
      description="角色与可见组拿不到时，下面的组列表和成员查询都不会执行——不做猜测性展示。"
    />

    <template v-else>
      <div class="sec-block">
        <div class="row-between">
          <p class="sec-title">可见组</p>
          <span class="t-micro">共 {{ groupCards.length }} 组 · 成员 {{ memberCountText }}</span>
        </div>
        <p v-if="loadingGroups" class="t-sm">正在读取可见组…</p>
        <div v-else-if="groupCards.length === 0" class="t-sm">
          后端返回的 viewableGroups 为空，且你的角色不在「可看全部组」的范围内（仅站长 / 维护员可跨组）。这属于配置异常，不是「没有组」。
        </div>
        <div v-else class="group-grid">
          <div v-for="card in groupCards" :key="card.code" class="group-card">
            <div class="row-between">
              <span class="t-name">{{ card.name }}</span>
              <el-tag size="small" effect="plain" disable-transitions>{{ card.code }}</el-tag>
            </div>
            <p class="t-sub">{{ deptIdText(card) }}</p>
            <p class="t-sub">我的权限：{{ card.access }}</p>
          </div>
        </div>
      </div>

      <div class="sec-block">
        <div class="row-between">
          <p class="sec-title">成员名单</p>
          <div class="row sec-actions">
            <el-tag v-if="memberState === 'ready'" size="small" type="success" effect="plain" disable-transitions>
              已接通 · {{ members.length }} 人
            </el-tag>
            <el-tag v-else size="small" type="warning" effect="plain" disable-transitions>待接入</el-tag>
            <el-button v-if="memberState === 'pending' || memberState === 'error'" size="small" @click="retryMembers">
              重试
            </el-button>
          </div>
        </div>

        <el-table v-if="memberState === 'ready'" :data="members" size="small" border>
          <el-table-column prop="nickname" label="昵称" min-width="120" />
          <el-table-column prop="username" label="用户名" min-width="120" />
          <el-table-column prop="deptName" label="部门" min-width="100" />
          <el-table-column label="状态" min-width="80">
            <template #default="{ row }">{{ MEMBER_STATUS_TEXT[row.status] ?? `未知(${row.status})` }}</template>
          </el-table-column>
        </el-table>

        <AdminPending
          v-else-if="memberState === 'pending'"
          :title="memberState === 'pending' ? '成员列表接口未接通' : '成员列表读取失败'"
          :description="memberMessage"
          :apis="MEMBER_APIS"
          ready="这里出现成员表格（昵称 / 用户名 / 部门 / 状态），左侧组卡片按组显示人数；成员状态、转组、交接三个写按钮随之变为可点。"
        />
        <el-alert
          v-else-if="memberState === 'denied'"
          type="warning"
          :closable="false"
          show-icon
          title="当前角色无权查看成员名单"
          :description="memberMessage"
        />
        <el-alert v-else-if="memberState === 'error'" type="error" :closable="false" show-icon :title="memberMessage" />
        <p v-else class="t-sm">正在查询成员…</p>
      </div>

      <div class="sec-block">
        <div class="row-between">
          <p class="sec-title">成员操作</p>
          <el-tag size="small" type="warning" effect="plain" disable-transitions>全部待接入</el-tag>
        </div>
        <p class="t-sm">
          成员状态、转组、负责人交接（含离开后待办归属）都需要写接口。接口清单在上方「成员名单」的待接入说明里；
          这些按钮先以禁用态占位，接通后才会变成可点。
        </p>
        <div class="row sec-actions">
          <el-tooltip content="待接入：需要 PUT /foray/member/status" placement="top">
            <span class="pending-action" tabindex="0">
              <el-button disabled>停用 / 启用成员</el-button>
            </span>
          </el-tooltip>
          <el-tooltip content="待接入：需要 POST /foray/member/transfer" placement="top">
            <span class="pending-action" tabindex="0">
              <el-button disabled>转组</el-button>
            </span>
          </el-tooltip>
          <el-tooltip content="待接入：需要 POST /foray/member/handover" placement="top">
            <span class="pending-action" tabindex="0">
              <el-button disabled>负责人交接</el-button>
            </span>
          </el-tooltip>
        </div>
      </div>
    </template>
  </section>
</template>

<style scoped>
.sec {
  display: grid;
  gap: var(--sp-4);
}

.sec-head {
  align-items: baseline;
}

.sec-block {
  display: grid;
  gap: var(--sp-3);
  padding-top: var(--sp-4);
  border-top: 1px solid var(--c-hidden);
}

.sec-block:first-of-type {
  padding-top: 0;
  border-top: none;
}

.sec-title {
  margin: 0;
  font-size: var(--fs-13);
  font-weight: 600;
  color: var(--c-text-2);
}

.group-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: var(--sp-3);
}

.group-card {
  display: grid;
  gap: var(--sp-1);
  padding: var(--sp-3);
  background: var(--c-paper);
  border: 1px solid var(--c-hidden);
  border-radius: var(--radius);
}

.group-card p {
  margin: 0;
}

.sec-actions {
  gap: var(--sp-2);
}

.pending-action {
  display: inline-flex;
  border-radius: var(--radius);
}

.pending-action:focus-visible {
  outline: var(--focus-ring) solid var(--c-primary-text);
  outline-offset: var(--focus-offset);
}
</style>