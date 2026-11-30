<script setup lang="ts">
import { onMounted, ref } from "vue";
import { ElMessage } from "element-plus";
import { forayFetch } from "../../shared/element/theme";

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
      <p v-if="errorText" class="note-err">{{ errorText }}</p>

      <template v-if="groupMenu">
        <p class="t-sm">
          当前身份 <strong>{{ groupMenu.role }}</strong>，可见组
          <span class="row">
            <el-tag v-for="group in groupMenu.viewableGroups" :key="group" effect="plain" disable-transitions>
              {{ GROUP_LABEL[group] ?? group }}
            </el-tag>
            <span v-if="!groupMenu.viewableGroups.length" class="t-sm">（未绑定组，按访客口径）</span>
          </span>
        </p>
        <p class="t-sm">后端下发的菜单：{{ groupMenu.menus.join(" / ") }}</p>
      </template>

      <el-table :data="rows" size="small" border>
        <el-table-column prop="id" label="ID" width="90" />
        <el-table-column prop="username" label="账号" width="160" />
        <el-table-column prop="nickname" label="姓名" />
        <el-table-column prop="email" label="邮箱" />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="row.status === 0 ? 'success' : 'info'" size="small" disable-transitions>
              {{ row.status === 0 ? "启用" : "停用" }}
            </el-tag>
          </template>
        </el-table-column>
      </el-table>

      <el-button type="primary" @click="load">刷新</el-button>
    </div>
  </section>
</template>