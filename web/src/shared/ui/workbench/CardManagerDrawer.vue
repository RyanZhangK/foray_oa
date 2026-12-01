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
import { CARD_SIZES, SIZE_TEXT } from "./types";
import type { CardMeta } from "./cards";
import type { CardSize, LayoutEntry, WorkbenchAccess } from "./types";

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
  (event: "size", id: string, size: CardSize): void;
  (event: "reset"): void;
}>();

const visibleSet = computed(() => new Set(props.entries.filter((entry) => entry.visible).map((entry) => entry.id)));
const sizeMap = computed(() => new Map(props.entries.map((entry) => [entry.id, entry.size])));

/** 未加入工作台的卡不显示档位选择——对着一张不在墙上的卡调宽度没有意义。 */
function sizeOf(card: CardMeta): CardSize {
  return sizeMap.value.get(card.id) ?? card.size;
}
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
        <div class="wb-drawer-row">
          <el-checkbox
            :model-value="visibleSet.has(card.id)"
            @change="emit('toggle', card.id, $event === true)"
          >
            {{ card.id }} {{ card.name }}
          </el-checkbox>
          <div v-if="visibleSet.has(card.id)" class="wb-size-pick" role="group" :aria-label="`${card.name} 宽度`">
            <button
              v-for="size in CARD_SIZES"
              :key="size"
              type="button"
              class="wb-size-btn"
              :class="{ 'is-active': sizeOf(card) === size }"
              :aria-pressed="sizeOf(card) === size"
              @click="emit('size', card.id, size)"
            >
              {{ SIZE_TEXT[size] }}
            </button>
          </div>
        </div>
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
.wb-drawer-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  flex-wrap: wrap;
  width: 100%;
}

/* 四档宽度用一排小按钮，键盘 Tab 即可逐档切换，不依赖鼠标拖拽把手。 */
.wb-size-pick {
  display: flex;
  gap: 2px;
  padding: 2px;
  border: 1px solid var(--c-divider);
  border-radius: var(--radius-xs);
}

.wb-size-btn {
  min-width: 40px;
  min-height: 28px;
  padding: 0 var(--sp-2);
  border: 0;
  border-radius: 2px;
  background: transparent;
  color: var(--c-text-3);
  font: inherit;
  font-size: var(--fs-12);
  cursor: pointer;
  transition:
    background-color var(--t-fast) var(--ease-soft),
    color var(--t-fast) var(--ease-soft);
}

.wb-size-btn:hover {
  background: var(--c-hover);
  color: var(--c-ink);
}

.wb-size-btn.is-active {
  background: var(--c-primary-soft);
  color: var(--c-primary-text);
  font-weight: 600;
}

.wb-size-btn:focus-visible {
  outline: 2px solid var(--c-primary-line);
  outline-offset: 1px;
}

@media (prefers-reduced-motion: reduce) {
  .wb-size-btn {
    transition: none;
  }
}

.wb-drawer-foot {
  display: flex;
  justify-content: flex-end;
  margin-top: var(--sp-3);
}
</style>