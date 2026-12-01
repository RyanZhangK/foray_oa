<script setup lang="ts">
/**
 * W10 通知：读 `/foray/notice/my-page` 与 `/foray/notice/unread-count`。
 *
 * 两张接口合起来才够用：列表给内容，未读数给徽标。未读数单独一个接口，
 * 是因为通知中心要能在不拉列表的情况下刷新红点。
 */
import { computed } from "vue";
import { forayGet, type PageResult } from "../../../api/foray";
import WorkbenchCard from "../WorkbenchCard.vue";
import { cardState } from "../helpers";
import { useWorkbenchQuery } from "../useWorkbenchQuery";

interface NoticeRow {
  id: number;
  title: string;
  content: string;
  publishTime: number | null;
  readTime: number | null;
  read: boolean;
  publisherName: string | null;
}

const PAGE_SIZE = 4;
const { data, error, loading, reload } = useWorkbenchQuery<PageResult<NoticeRow>>(
  `/notice/my-page?pageNo=1&pageSize=${PAGE_SIZE}`,
);
const unread = useWorkbenchQuery<number>("/notice/unread-count");

const rows = computed(() => data.value?.list ?? []);
const unreadCount = computed(() => Number(unread.data.value ?? 0));
const state = computed(() => cardState(loading.value && !data.value, error.value, rows.value.length > 0));

/** 通知正文是富文本片段，卡片里只取纯文本前 48 字，避免撑破两行。 */
function preview(content: string): string {
  const flat = (content ?? "").replace(/<[^>]+>/g, "").replace(/\s+/g, " ").trim();
  return flat.length > 48 ? `${flat.slice(0, 48)}…` : flat;
}
</script>

<template>
  <WorkbenchCard
    id="W10"
    name="通知"
    href="/settings"
    :state="state"
    :error-text="error"
    :badge="unreadCount > 0 ? `${unreadCount} 未读` : ''"
    :badge-tone="unreadCount > 0 ? 'warn' : 'plain'"
    :tone="unreadCount > 0 ? 'soon' : 'plain'"
    loading-text="正在读取通知…"
    empty-title="还没有通知"
    empty-hint="站长在管理中心发布的通知会出现在这里；发布后红点会亮，读过就灭。"
    @retry="reload"
  >
    <ul class="wb-list">
      <li v-for="row in rows" :key="row.id" class="wb-row">
        <span class="wb-row__name">
          <span v-if="!row.read" class="wb-unread-dot" aria-label="未读"></span>{{ row.title }}
        </span>
        <span class="wb-row__meta">{{ preview(row.content) }}</span>
      </li>
    </ul>
    <p class="t-sub">
      共 {{ data?.total ?? 0 }} 条<template v-if="unreadCount > 0">，{{ unreadCount }} 条未读</template>
      <template v-if="data?.total && data.total > PAGE_SIZE">；这里显示最近 {{ PAGE_SIZE }} 条</template>
    </p>
  </WorkbenchCard>
</template>

<style scoped>
.wb-unread-dot {
  display: inline-block;
  width: 6px;
  height: 6px;
  margin-right: var(--sp-1);
  border-radius: 50%;
  background: var(--c-primary-text);
  vertical-align: middle;
}
</style>