<script setup lang="ts">
/**
 * 管理中心 · 角色与权限。
 *
 * 这里没有可写的东西：角色是后端按配置算出来的，前端只做「矩阵 + 当前角色的推演」。
 * 「授权效果预览」完全由本地矩阵推演，所以必须标注推演依据和「实际以后端校验为准」——
 * 否则管理员会把它当成授权结果。
 */
import { computed, onMounted, ref } from "vue";
import { fetchMyMenus } from "../../api/foray";
import {
  CELL_LABEL,
  CELL_TAG,
  PERMISSION_MATRIX,
  ROLES,
  roleOf,
  writableFeatures,
  type MatrixCell,
  type RoleDef,
  type RoleKey,
} from "./roles";

const emit = defineEmits<{ go: [tab: string] }>();

const role = ref("");
const loading = ref(true);
const loadError = ref("");

const current = computed<RoleDef | null>(() => roleOf(role.value));
const currentKey = computed<RoleKey | null>(() => current.value?.key ?? null);

interface MatrixRowLike {
  feature: string;
  action: string;
  cells: Record<RoleKey, MatrixCell>;
}

/** 模板里不做类型断言（模板里的 as 只在部分编译路径可用），一律走这个小函数。 */
function cellOf(row: MatrixRowLike, key: RoleKey): MatrixCell {
  return row.cells[key] ?? "none";
}

const writable = computed<string[]>(() => (currentKey.value ? writableFeatures(currentKey.value) : []));

const readOnly = computed<string[]>(() => {
  if (!currentKey.value) return [];
  const key = currentKey.value;
  const names: string[] = [];
  for (const item of PERMISSION_MATRIX) {
    const cell = item.cells[key];
    if ((cell === "cross" || cell === "read") && !names.includes(item.feature)) names.push(item.feature);
  }
  return names;
});

const denied = computed<string[]>(() => {
  if (!currentKey.value) return [];
  const key = currentKey.value;
  const names: string[] = [];
  for (const item of PERMISSION_MATRIX) {
    const cell = item.cells[key];
    if (cell === "none" && !names.includes(item.feature)) names.push(item.feature);
  }
  return names;
});

function capText(cap: "yes" | "no" | "pending"): string {
  if (cap === "yes") return "可";
  if (cap === "pending") return "待定";
  return "不可";
}

function capType(cap: "yes" | "no" | "pending"): "success" | "info" | "warning" {
  if (cap === "yes") return "success";
  if (cap === "pending") return "warning";
  return "info";
}

onMounted(async () => {
  try {
    const mine = await fetchMyMenus();
    role.value = mine.role ?? "";
  } catch (error) {
    loadError.value = error instanceof Error ? error.message : String(error);
  } finally {
    loading.value = false;
  }
});
</script>

<template>
  <section class="card sec">
    <header class="row-between sec-head">
      <div class="row">
        <h2 class="module-title">角色与权限</h2>
        <el-tag size="small" type="info" effect="plain" disable-transitions>只读</el-tag>
        <el-tag v-if="current" size="small" effect="plain" disable-transitions>你当前是 {{ current.name }}</el-tag>
      </div>
      <span class="t-sub">角色矩阵来源：docs/frontend-revamp/00-plan.md §1.1</span>
    </header>

    <p v-if="loading" class="t-sm">正在读取当前角色…</p>
    <el-alert
      v-else-if="loadError"
      type="warning"
      :closable="false"
      show-icon
      title="读不到当前角色"
      :description="`${loadError} —— 矩阵仍然可读，但无法指出你在其中的位置。`"
    />

    <div class="sec-block">
      <div class="row-between">
        <p class="sec-title">五个战队角色</p>
        <el-tooltip content="待接入：角色定义与授权由后端配置，前端不提供编辑入口" placement="top">
          <span class="pending-action" tabindex="0">
            <el-button size="small" disabled>编辑角色</el-button>
          </span>
        </el-tooltip>
      </div>
      <div class="role-grid">
        <article
          v-for="item in ROLES"
          :key="item.key"
          class="role-card"
          :class="{ 'is-current': item.key === currentKey }"
        >
          <div class="row-between">
            <span class="t-name">{{ item.name }}</span>
            <el-tag size="small" type="info" effect="plain" disable-transitions>L{{ item.level }}</el-tag>
          </div>
          <p class="t-sub role-scope">{{ item.scope }}</p>
          <p class="t-sm role-duty">{{ item.duty }}</p>
          <div class="role-caps">
            <el-tag size="small" :type="capType(item.crossRead)" effect="plain" disable-transitions>
              跨组读 {{ capText(item.crossRead) }}
            </el-tag>
            <el-tag size="small" :type="capType(item.crossWrite)" effect="plain" disable-transitions>
              跨组写 {{ capText(item.crossWrite) }}
            </el-tag>
            <el-tag size="small" :type="capType(item.approve)" effect="plain" disable-transitions>
              批复 {{ capText(item.approve) }}
            </el-tag>
            <el-tag size="small" :type="capType(item.migrate)" effect="plain" disable-transitions>
              迁移 {{ capText(item.migrate) }}
            </el-tag>
          </div>
        </article>
      </div>
    </div>

    <div class="sec-block">
      <div class="row-between">
        <p class="sec-title">功能 × 动作矩阵</p>
        <span class="t-micro">「能看」与「能改」单列，不合并成一格</span>
      </div>
      <div class="matrix-wrap">
        <el-table :data="PERMISSION_MATRIX" size="small" border>
          <el-table-column prop="feature" label="功能" min-width="96" fixed />
          <el-table-column prop="action" label="动作" min-width="110" fixed />
          <el-table-column
            v-for="item in ROLES"
            :key="item.key"
            :label="item.key === currentKey ? `${item.name}（你）` : item.name"
            min-width="104"
            align="center"
          >
            <template #default="{ row }">
              <span v-if="cellOf(row, item.key) === 'none'" class="muted">—</span>
              <el-tag v-else size="small" :type="CELL_TAG[cellOf(row, item.key)]" effect="plain" disable-transitions>
                {{ CELL_LABEL[cellOf(row, item.key)] }}
              </el-tag>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <div class="sec-block">
      <div class="row-between">
        <p class="sec-title">授权效果预览</p>
        <el-tag size="small" type="warning" effect="plain" disable-transitions>前端推演</el-tag>
      </div>
      <p class="t-sm">
        预览依据为当前角色矩阵（00-plan §1.1），<strong>实际以后端校验为准</strong>——后端按权限码与数据权限双重判定，
        矩阵里标「本组」的能力在跨组场景仍会被拒（1100009001 / 1100009002）。
      </p>
      <template v-if="currentKey">
        <div class="preview-row">
          <span class="preview-label">可写</span>
          <div class="preview-tags">
            <el-tag v-for="name in writable" :key="name" size="small" type="success" effect="plain" disable-transitions>
              {{ name }}
            </el-tag>
            <span v-if="writable.length === 0" class="muted">无</span>
          </div>
        </div>
        <div class="preview-row">
          <span class="preview-label">只读</span>
          <div class="preview-tags">
            <el-tag v-for="name in readOnly" :key="name" size="small" type="info" effect="plain" disable-transitions>
              {{ name }}
            </el-tag>
            <span v-if="readOnly.length === 0" class="muted">无</span>
          </div>
        </div>
        <div class="preview-row">
          <span class="preview-label">不可见</span>
          <div class="preview-tags">
            <span v-for="name in denied" :key="name" class="muted preview-denied">{{ name }}</span>
            <span v-if="denied.length === 0" class="muted">无</span>
          </div>
        </div>
      </template>
      <p v-else class="t-sm">没有已知角色（{{ role || "未返回" }}），无法推演。这不代表「无权限」。</p>
    </div>

    <div class="sec-block">
      <div class="row-between">
        <div class="stack sec-note">
          <p class="sec-title">变更记录</p>
          <p class="t-sm">角色与授权的每一次变更都会写进操作审计；前端不提供独立的历史视图，直接去审计表按 targetType 过滤。</p>
        </div>
        <el-button @click="emit('go', 'audit')">去操作审计</el-button>
      </div>
    </div>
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

.role-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(230px, 1fr));
  gap: var(--sp-3);
}

.role-card {
  display: grid;
  gap: var(--sp-2);
  padding: var(--sp-3);
  background: var(--c-paper);
  border: 1px solid var(--c-hidden);
  border-radius: var(--radius);
}

.role-card.is-current {
  background: var(--c-primary-soft);
  border-color: var(--c-primary-line);
}

.role-card p {
  margin: 0;
}

.role-scope {
  font-size: var(--fs-11);
}

.role-duty {
  line-height: 1.6;
}

.role-caps {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-1);
}

.matrix-wrap {
  overflow-x: auto;
}

.preview-row {
  display: grid;
  grid-template-columns: 64px minmax(0, 1fr);
  gap: var(--sp-2);
  align-items: start;
}

.preview-label {
  font-size: var(--fs-12);
  color: var(--c-text-3);
  padding-top: var(--sp-1);
}

.preview-tags {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-1);
}

.preview-denied {
  font-size: var(--fs-12);
  padding: var(--sp-1) 0;
}

.sec-note {
  gap: var(--sp-1);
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