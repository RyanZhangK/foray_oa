import { computed, type ComputedRef, type Ref } from "vue";

import { useForayQuery } from "../../api/foray";

/** `/foray/me/groups` 的返回：角色 + 可见菜单 + 可见分组。 */
export interface ViewerGroups {
  userId?: number | null;
  role?: string | null;
  viewableGroups?: string[] | null;
  menus?: string[] | null;
}

export interface Viewer {
  userId: ComputedRef<number | null>;
  role: ComputedRef<string | null>;
  menus: ComputedRef<string[]>;
  isLead: ComputedRef<boolean>;
  canPublish: ComputedRef<boolean>;
  loading: Ref<boolean>;
  error: Ref<string>;
  reload: () => Promise<void>;
}

/**
 * 当前登录人是谁、能看到什么。
 *
 * <p>`menus` 含 `/admin` 说明授权到了管理中心；`role` 为 leader 及以上说明是带组的负责人。
 * 这两者只决定「界面要不要渲染入口」，真正的权限仍在各接口上校验。
 */
export function useViewer(): Viewer {
  const query = useForayQuery<ViewerGroups>(() => "/me/groups");

  const userId = computed(() => query.data.value?.userId ?? null);
  const role = computed(() => query.data.value?.role ?? null);
  const menus = computed(() => {
    const raw = query.data.value?.menus;
    return Array.isArray(raw) ? raw : [];
  });
  const LEAD_ROLES = ["admin", "maintainer", "leader"];
  const isLead = computed(() => role.value !== null && LEAD_ROLES.includes(role.value));
  const canPublish = computed(() => isLead.value || menus.value.includes("/admin"));

  return {
    userId,
    role,
    menus,
    isLead,
    canPublish,
    loading: query.loading,
    error: query.error,
    reload: query.reload
  };
}

/** `/foray/me/depts` 返回 `{ 组名: deptId }`，转成下拉用的选项。 */
export interface DeptOption {
  name: string;
  id: number;
}

export function toDeptOptions(input: unknown): DeptOption[] {
  if (!input || typeof input !== "object") return [];
  return Object.entries(input as Record<string, unknown>)
    .filter((entry): entry is [string, number] => typeof entry[1] === "number")
    .map(([name, id]) => ({ name, id }));
}