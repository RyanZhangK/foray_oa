<script setup lang="ts">
/**
 * 卡片管理抽屉：增删卡片的唯一入口。
 *
 * 只列「有权限的卡」——无权限的卡不进可选目录，抽屉里只给一行汇总说明，
 * 避免用户反复点一个注定失败的开关。同步状态如实显示：只有 PUT 成功才说
 * 「已同步到账号」，否则明确写「当前保存在本机」。
 */
import { computed } from "vue";
import { formatStamp } from "../../api/foray";
import { CARDS, cardMeta } from "./cards";
import { canSee } from "./permissions";
import type { CardMeta } from "./cards";
import type { LayoutEntry, WorkbenchAccess } from "./types";

const props = defineProps<{
  open: boolean;
  entries: LayoutEntry[];
  access: WorkbenchAccess | null;
  synced: boolean;
  savedAt: number;
}>();
const emit = defineEmits<{
  (event: "update:open", value: boolean): void;
  (event: "toggle", id: string, visible: boolean): void;
  (event: "reset"): void;
}>();

const visibleSet = computed(() => new Set(props.entries.filter((entry) => entry.visible).map((entry) => entry.id)));
const layoutIds = computed(() => new Set(props.entries.map((entry) => entry.id)));

const usable = computed<CardMeta[]>(() => (props.access ? CARDS.filter((card) => canSee(card, props.access as WorkbenchAccess)) : []));
const blockedCount = computed(() => CARDS.length - usable.value.length);

/** 顺序：布局里的卡按布局顺序，其余有权限的卡按目录顺序追加。 */
const ordered = computed<CardMeta[]>(() => {
  const head: CardMeta[] = [];
  for (const entry of props.entries) {
    const meta = cardMeta(entry.id);
    if (meta && canSee(meta, props.access as WorkbenchAccess)) head.push(meta);
  }
  const tail = usable.value.filter((card) => !layoutIds.value.has(card.id));
  return [...head, ...tail];
});

const syncText = computed(() => {
  if (props.synced && props.savedAt) return `已同步到账号（最后保存 ${formatStamp(props.savedAt)}）`;
  if (props.synced) return "当前使用默认布局，还没有需要同步的改动";
  return "当前保存在本机，偏好接口接通后自动同步";
});
</script>

<template>
  <el-drawer
    :model-value="open"
    title="卡片管理"
    size="min(520px, 96vw)"
    @update:model-value="emit('update:open', $event)"
  >
    <p class="t-sm">{{ syncText }}</p>
    <p class="t-sm wb-drawer-muted">
      勾选即加入工作台；取消勾选只隐藏、保留位置。拖动卡片可调整顺序，聚焦卡片后 Alt+↑/↓ 也能移动。
    </p>

    <ul class="wb-drawer-list">
      <!-- 数据来源放 title：抽屉是用户操作面，不为工程口径铺一整列小字。 -->
      <li v-for="card in ordered" :key="card.id" class="wb-drawer-item" :title="card.note">
        <el-checkbox
          :model-value="visibleSet.has(card.id)"
          @change="emit('toggle', card.id, $event === true)"
        >
          {{ card.id }} {{ card.name }}
        </el-checkbox>
      </li>
    </ul>

    <p v-if="blockedCount > 0" class="t-sm wb-drawer-muted">
      另有 {{ blockedCount }} 张卡需要更高权限（组长批复、数据迁移等）。角色或组别调整后，它们会自动出现在这里。
    </p>

    <div class="wb-drawer-foot">
      <el-button @click="emit('reset')">恢复默认布局</el-button>
    </div>
  </el-drawer>
</template>

<style scoped>
.wb-drawer-foot {
  display: flex;
  justify-content: flex-end;
  margin-top: var(--sp-3);
}
</style>