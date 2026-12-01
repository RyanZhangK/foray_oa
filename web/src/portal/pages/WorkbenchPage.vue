<script setup lang="ts">
/**
 * 个人工作台：自由组合的卡片墙。
 *
 * 数据分三层：
 * 1. 页面自己拉的三份数据（workbench summary / 今日打卡 / 本周考勤），供 W01–W05 使用；
 * 2. 卡片自取的数据（采购、日程、里程碑、质量、项目），走 useWorkbenchQuery 的缓存；
 * 3. 布局（哪些卡、什么顺序）来自 GET/PUT /foray/preference，读不到就本机缓存、再退回角色默认。
 *
 * 权限三态只在 WorkbenchCard 与卡片内部表达：无权限的卡不进布局与候选目录，
 * 有权限无数据给「为什么空 + 下一步」，取数失败给 inline 重试。
 */
import { computed, onBeforeUnmount, onMounted, ref } from "vue";
import {
  forayGet,
  formatHours,
  formatStamp,
  type AttendanceWeek,
  type MeGroups,
  type PunchRow,
  type WorkbenchResp,
} from "../../shared/api/foray";
import CardManagerDrawer from "../../shared/ui/workbench/CardManagerDrawer.vue";
import WeekHoursCard from "../../shared/ui/workbench/cards/WeekHoursCard.vue";
import { CARD_MAP, cardMeta } from "../../shared/ui/workbench/cards";
import { cardComponent } from "../../shared/ui/workbench/registry";
import { defaultLayout, knownCardIds, loadLayout, revalidateLayout, saveLayout } from "../../shared/ui/workbench/layout";
import {
  fallbackMenus,
  fallbackPermissions,
  fetchPermissionCodes,
  normalizeRole,
} from "../../shared/ui/workbench/permissions";
import { invalidateWorkbenchCache, useWorkbenchQuery } from "../../shared/ui/workbench/useWorkbenchQuery";
import { SIZE_TEXT, SIZE_ROWS } from "../../shared/ui/workbench/types";
import type { CardSize, LayoutEntry, LayoutSource, Role, WorkbenchAccess } from "../../shared/ui/workbench/types";

const ROLE_TEXT: Record<Role, string> = {
  admin: "站长",
  maintainer: "维护员",
  leader: "组长",
  member: "队员",
  guest: "访客",
};

const { data, error: summaryError, loading: summaryLoading, reload: reloadSummary } =
  useWorkbenchQuery<WorkbenchResp>("/workbench/summary");
const { data: punch, error: punchError, loading: punchLoading, loaded: punchLoaded, reload: reloadPunch } =
  useWorkbenchQuery<PunchRow | null>("/attendance/open");
const { data: attendance, error: attendanceError, loading: attendanceLoading, reload: reloadWeek } =
  useWorkbenchQuery<AttendanceWeek>("/attendance/my-week");

const access = ref<WorkbenchAccess | null>(null);
const entries = ref<LayoutEntry[]>([]);
const layoutSource = ref<LayoutSource>("default");
const layoutLoaded = ref(false);
const accessError = ref("");
const synced = ref(true);
const savedAt = ref(0);
const announcement = ref("");
const drawerOpen = ref(false);
const draggingId = ref<string | null>(null);
const dropTargetId = ref<string | null>(null);

const visibleEntries = computed(() => entries.value.filter((entry) => entry.visible));
const sampledAtText = computed(() =>
  data.value ? `数据截至 ${formatStamp(data.value.summary.sampledAt)}` : "",
);
const sourceText = computed(() => {
  if (layoutSource.value === "server") return "布局来自账号偏好";
  if (layoutSource.value === "local") return "布局来自本机缓存";
  const role = access.value?.role ?? "member";
  return `布局为${ROLE_TEXT[role]}默认`;
});
const permissionNote = computed(() =>
  access.value?.source === "fallback" ? "权限按角色估算（权限接口暂不可用）" : "",
);

function messageOf(error: unknown, fallback: string): string {
  return error instanceof Error ? error.message : fallback;
}

/**
 * 角色 + 权限 + 布局一次装配。
 *
 * 第二次进入（focus 回来、手动刷新）走「重校验」：移除失权卡片、保留其余顺序，
 * 新授权的卡只进候选目录，不插进布局。
 */
async function bootstrap(): Promise<void> {
  accessError.value = "";
  try {
    const groups = await forayGet<MeGroups>("/me/groups");
    const role = normalizeRole(groups.role);
    let permissions: string[] = fallbackPermissions(role);
    let permissionSource: "server" | "fallback" = "fallback";
    try {
      const info = await fetchPermissionCodes();
      permissions = info.permissions;
      permissionSource = "server";
    } catch {
      permissionSource = "fallback";
    }
    const serverMenus = Array.isArray(groups.menus) ? groups.menus.filter((menu) => typeof menu === "string") : [];
    const menus = serverMenus.length > 0 ? serverMenus : fallbackMenus(role);
    const next: WorkbenchAccess = {
      role,
      menus,
      permissions,
      source: permissionSource === "server" && serverMenus.length > 0 ? "server" : "fallback",
      loadedAt: Date.now(),
    };
    const first = access.value === null;
    access.value = next;
    if (first) {
      const loaded = await loadLayout(next, knownCardIds());
      entries.value = loaded.entries;
      layoutSource.value = loaded.source;
      layoutLoaded.value = true;
      return;
    }
    const checked = revalidateLayout(entries.value, next);
    entries.value = checked.entries;
    if (checked.dropped.length > 0) {
      announcement.value = `${checked.dropped.length} 张卡因权限变化已从布局中移除`;
      void persist();
    }
  } catch (error) {
    accessError.value = messageOf(error, "读取角色与权限失败");
    if (!access.value) {
      // 角色接口不可用：按队员兜底布局，页面仍然可用，但明说这是估算。
      const fallback: WorkbenchAccess = {
        role: "member",
        menus: fallbackMenus("member"),
        permissions: fallbackPermissions("member"),
        source: "fallback",
        loadedAt: Date.now(),
      };
      access.value = fallback;
      const loaded = await loadLayout(fallback, knownCardIds());
      entries.value = loaded.entries;
      layoutSource.value = loaded.source;
      layoutLoaded.value = true;
    }
  }
}

async function persist(): Promise<void> {
  const result = await saveLayout(entries.value);
  synced.value = result.synced;
  savedAt.value = result.savedAt;
}

/** 某张卡当前占几行——档位越大，列表类卡片一次多显示几条。 */
function rowsFor(id: string): number {
  const size = entries.value.find((entry) => entry.id === id)?.size ?? CARD_MAP[id]?.size ?? "md";
  return SIZE_ROWS[size];
}

/**
 * 页面代取的卡接 summary/考勤；其余卡自己取数，不额外传数据。
 *
 * rows 只传给「列表类」卡片：数字类卡片放大后是字号变大，不是多几行空白。
 */
const LIST_CARDS = new Set(["W01", "W02", "W06", "W08", "W09", "W11", "W13"]);

function propsFor(id: string): Record<string, unknown> {
  if (id === "W01" || id === "W02" || id === "W03") {
    return { summary: data.value, loading: summaryLoading.value, error: summaryError.value, rows: rowsFor(id) };
  }
  if (id === "W05") {
    return {
      punch: punch.value,
      week: attendance.value,
      loaded: punchLoaded.value || attendance.value !== null,
      loading: punchLoading.value || attendanceLoading.value,
      error: punchError.value || attendanceError.value,
    };
  }
  return LIST_CARDS.has(id) ? { rows: rowsFor(id) } : {};
}

/** W12 的「查看全部」指向 /admin，队员没有这个一级页入口时不渲染链接。 */
function extraPropsFor(id: string): Record<string, unknown> {
  if (id === "W12") return { href: access.value?.menus.includes("/admin") ? "/admin" : "" };
  return {};
}

/** 可视化顺序里移动第 from 张到第 to 张；布局里隐藏的卡保持它们彼此之间的相对位置。 */
function moveVisible(from: number, to: number): void {
  const list = visibleEntries.value;
  if (from < 0 || to < 0 || from >= list.length || to >= list.length) return;
  const sizes = new Map(entries.value.map((entry) => [entry.id, entry.size]));
  const ids = list.map((entry) => entry.id);
  const [moved] = ids.splice(from, 1);
  ids.splice(to, 0, moved);
  const next = [...entries.value];
  let cursor = 0;
  for (let index = 0; index < next.length; index += 1) {
    if (next[index].visible) {
      const id = ids[cursor];
      next[index] = { id, visible: true, size: sizes.get(id) ?? CARD_MAP[id]?.size ?? "md" };
      cursor += 1;
    }
  }
  entries.value = next;
  announcement.value = `「${cardMeta(moved)?.name ?? moved}」已移动到第 ${to + 1} 位，共 ${ids.length} 张`;
  void persist();
}

function moveBy(id: string, offset: number): void {
  const from = visibleEntries.value.findIndex((entry) => entry.id === id);
  if (from === -1) return;
  moveVisible(from, from + offset);
}

function onDragStart(event: DragEvent, id: string): void {
  const target = event.target instanceof HTMLElement ? event.target : null;
  if (target && target.closest("button, a, input, textarea, select")) {
    event.preventDefault();
    return;
  }
  draggingId.value = id;
  if (event.dataTransfer) {
    event.dataTransfer.effectAllowed = "move";
    event.dataTransfer.setData("text/plain", id);
  }
}

function onDragOver(event: DragEvent, id: string): void {
  if (!draggingId.value || draggingId.value === id) return;
  event.preventDefault();
  dropTargetId.value = id;
}

function resetDrag(): void {
  draggingId.value = null;
  dropTargetId.value = null;
}

function onDrop(event: DragEvent, id: string): void {
  event.preventDefault();
  const fromId = draggingId.value;
  resetDrag();
  if (!fromId || fromId === id) return;
  const from = visibleEntries.value.findIndex((entry) => entry.id === fromId);
  const to = visibleEntries.value.findIndex((entry) => entry.id === id);
  if (from === -1 || to === -1) return;
  moveVisible(from, to);
}

function toggleCard(id: string, visible: boolean): void {
  if (entries.value.some((entry) => entry.id === id)) {
    entries.value = entries.value.map((entry) => (entry.id === id ? { ...entry, visible } : entry));
  } else {
    entries.value = [...entries.value, { id, visible, size: CARD_MAP[id]?.size ?? "md" }];
  }
  announcement.value = visible
    ? `「${cardMeta(id)?.name ?? id}」已加入工作台`
    : `「${cardMeta(id)?.name ?? id}」已从工作台隐藏`;
  void persist();
}

/** 改档位：只动这一张卡的宽度，顺序不变；落盘走同一份偏好。 */
function setCardSize(id: string, size: CardSize): void {
  const meta = cardMeta(id);
  if (!meta || !entries.value.some((entry) => entry.id === id)) return;
  if (entries.value.some((entry) => entry.id === id && entry.size === size)) return;
  entries.value = entries.value.map((entry) => (entry.id === id ? { ...entry, size } : entry));
  announcement.value = `「${meta.name}」宽度已改为${SIZE_TEXT[size]}`;
  void persist();
}

function resetLayout(): void {
  if (!access.value) return;
  entries.value = defaultLayout(access.value.role, access.value);
  layoutSource.value = "default";
  announcement.value = "已恢复默认布局";
  void persist();
}

function refreshAll(): void {
  invalidateWorkbenchCache();
  reloadSummary();
  reloadPunch();
  reloadWeek();
}

let lastFocusRefresh = 0;
function onWindowFocus(): void {
  const now = Date.now();
  if (now - lastFocusRefresh < 60_000) return;
  lastFocusRefresh = now;
  refreshAll();
  void bootstrap();
}

onMounted(() => {
  void bootstrap();
  window.addEventListener("focus", onWindowFocus);
});
onBeforeUnmount(() => {
  window.removeEventListener("focus", onWindowFocus);
});
</script>

<template>
  <main class="page-stack">
    <section class="row row-between">
      <div class="row">
        <h2 class="module-title">个人工作台</h2>
        <span class="t-sm">{{ sourceText }}</span>
        <span v-if="sampledAtText" class="t-sm">{{ sampledAtText }}</span>
      </div>
      <div class="row">
        <span v-if="permissionNote" class="t-sm">{{ permissionNote }}</span>
        <button type="button" class="wb-icon-btn" @click="drawerOpen = true">卡片管理</button>
        <button type="button" class="wb-icon-btn" :disabled="summaryLoading" @click="refreshAll">刷新</button>
      </div>
    </section>

    <p v-if="accessError" class="t-sm" role="alert">角色与权限读取失败：{{ accessError }}。卡片按队员默认布局展示，可稍后重试。</p>

    <p class="t-sm">拖动卡片或聚焦后按 Alt+↑/↓ 调整顺序；改动立即保存。{{ synced ? "" : "当前保存在本机，偏好接口接通后自动同步。" }}</p>

    <div v-if="layoutLoaded && access" class="wb-grid">
      <div
        v-for="entry in visibleEntries"
        :key="entry.id"
        class="wb-slot"
        :class="[
          `size-${entry.size}`,
          { 'is-dragging': draggingId === entry.id, 'is-drop-target': dropTargetId === entry.id && draggingId !== entry.id },
        ]"
        tabindex="0"
        role="group"
        :aria-label="`${cardMeta(entry.id)?.name ?? entry.id}，第 ${visibleEntries.indexOf(entry) + 1} 张，共 ${visibleEntries.length} 张`"
        draggable="true"
        @dragstart="onDragStart($event, entry.id)"
        @dragover="onDragOver($event, entry.id)"
        @dragend="resetDrag"
        @drop="onDrop($event, entry.id)"
        @keydown.alt.up.prevent="moveBy(entry.id, -1)"
        @keydown.alt.down.prevent="moveBy(entry.id, 1)"
      >
        <template v-if="entry.id === 'W04' && data">
          <WeekHoursCard
            :hours="formatHours(data.attendance.hours)"
            :week="attendance"
            :week-loading="attendanceLoading"
            :week-error="attendanceError"
            :updated-at="sampledAtText"
            :refreshing="summaryLoading"
            @retry="reloadWeek"
          />
        </template>
        <template v-else-if="entry.id === 'W04'">
          <WeekHoursCard
            hours="—"
            :week="null"
            :week-loading="summaryLoading || attendanceLoading"
            :week-error="summaryError"
            :updated-at="''"
            :refreshing="summaryLoading"
            @retry="refreshAll"
          />
        </template>
        <component :is="cardComponent(entry.id)" v-else v-bind="{ ...propsFor(entry.id), ...extraPropsFor(entry.id) }" />
      </div>
    </div>

    <p v-else-if="accessError" class="t-sm">正在重试读取角色与权限…</p>
    <p v-else-if="!layoutLoaded" class="t-sm">正在准备卡片…</p>

    <p class="t-sm wb-live" aria-live="polite">{{ announcement }}</p>

    <CardManagerDrawer
      :open="drawerOpen"
      :entries="entries"
      :access="access"
      :synced="synced"
      :saved-at="savedAt"
      @update:open="drawerOpen = $event"
      @toggle="toggleCard"
      @size="setCardSize"
      @reset="resetLayout"
    />
  </main>
</template>