<script setup lang="ts">
/**
 * 成员页（Element Plus 白标示范页 + 按组菜单契约的可视验证）。
 *
 * 这一页只做两件事，且都能在本机无凭据时看到结果：
 * 1. 调 /admin-api/foray/me/groups，把「我是哪个组、能看哪些菜单」渲染出来 ——
 *    菜单可见性由后端算，前端不重复一份判定逻辑；
 * 2. 用 Element Plus 的 table / tag / button 渲染一份成员表，
 *    全部依靠 shared/styles/element/index.css 的白标主题（零圆角、黄主按钮）。
 *
 * 数据来源仍是 mock：本机没有飞书凭据也不影响，登录走 mock 端点拿 yudao 令牌。
 */
import { onMounted, ref } from "vue";
import { ElMessage } from "element-plus";
import { forayApi, forayFetch } from "../../shared/element/theme";

interface MenuItem {
  href: string;
  no: string;
  name: string;
  en: string;
  section: string;
}

interface GroupMenu {
  userId: number;
  role: string;
  viewableGroups: string[];
  menus: string[];
  items: MenuItem[];
}

interface UserRow {
  id: number;
  username: string;
  nickname: string;
  email?: string;
  deptId?: number;
  status: number;
}

const loading = ref(false);
const groupMenu = ref<GroupMenu | null>(null);
const rows = ref<UserRow[]>([]);
const errorText = ref("");

/** 组编码 → 中文名，只用于展示；判定逻辑不在这里。 */
const GROUP_LABEL: Record<string, string> = {
  MECHANICAL: "机械",
  HARDWARE: "硬件",
  CONTROL: "电控",
  ALGORITHM: "算法",
  OPERATION: "运营",
};

async function load(): Promise<void> {
  loading.value = true;
  errorText.value = "";
  try {
    groupMenu.value = await forayFetch<GroupMenu>("/me/groups");
    const page = await forayFetch<{ list: UserRow[]; total: number }>(
      "/../system/user/page?pageNo=1&pageSize=10",
    );
    rows.value = page.list ?? [];
  } catch (error) {
    errorText.value = error instanceof Error ? error.message : String(error);
    ElMessage.error(`加载失败：${errorText.value}`);
  } finally {
    loading.value = false;
  }
}

onMounted(load);
</script>

<template>
  <section class="card" v-loading="loading">
    <div class="module-head">
      <span class="module-tag">MEMBERS</span>
      <span class="t-sm">成员与组口径</span>
    </div>

    <div class="module-body">
      <p class="t-sm" v-if="errorText">接口未就绪：{{ errorText }}</p>

      <template v-if="groupMenu">
        <p class="t-sm">
          当前身份 <strong>{{ groupMenu.role }}</strong>，
          可见组
          <template v-if="groupMenu.viewableGroups.length">
            <el-tag
              v-for="group in groupMenu.viewableGroups"
              :key="group"
              class="mr-2"
              effect="plain"
            >
              {{ GROUP_LABEL[group] ?? group }}
            </el-tag>
          </template>
          <span v-else class="t-sm">（未绑定组，按访客口径只看到工作台与日程）</span>
        </p>

        <p class="t-sm">
          后端下发的菜单：{{ groupMenu.menus.join(" / ") }}
        </p>
      </template>

      <el-table :data="rows" size="small" border>
        <el-table-column prop="id" label="ID" width="90" />
        <el-table-column prop="username" label="账号" width="160" />
        <el-table-column prop="nickname" label="姓名" />
        <el-table-column prop="email" label="邮箱" />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="row.status === 0 ? 'success' : 'info'" size="small">
              {{ row.status === 0 ? "启用" : "停用" }}
            </el-tag>
          </template>
        </el-table-column>
      </el-table>

      <p class="t-sm">
        接口：<code>{{ forayApi("/me/groups") }}</code>。示例按钮演示白标主按钮口径。
      </p>
      <el-button type="primary" @click="load">刷新</el-button>
    </div>
  </section>
</template>