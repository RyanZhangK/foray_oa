/**
 * 「谁能看到哪张卡」的唯一判定点。
 *
 * 判据只用两类后端事实：
 * 1. /foray/me/groups 的 menus —— 一级页可见性；
 * 2. /system/auth/get-permission-info 的 permissions —— 真实权限码。
 *
 * 权限接口不可用时用 fallbackPermissions(role) 兜底，并在 access.source 上
 * 标明 fallback，让 UI 能说清「这是按角色估的」而不是假装查到了。
 */
import { getToken } from "../../element/session";
import type { CardMeta } from "./cards";
import type { Role, WorkbenchAccess } from "./types";

const ROLE_ALIASES: Record<string, Role> = {
  admin: "admin",
  foray_admin: "admin",
  super_admin: "admin",
  maintainer: "maintainer",
  foray_maintainer: "maintainer",
  leader: "leader",
  foray_leader: "leader",
  member: "member",
  foray_member: "member",
  guest: "guest",
  foray_guest: "guest",
};

/** 把 role 字符串收敛到五档；未知值按 member 处理（保守，不放大权限）。 */
export function normalizeRole(raw: string | null | undefined): Role {
  if (!raw) return "member";
  return ROLE_ALIASES[raw.trim().toLowerCase()] ?? "member";
}

/** 卡片判定会用到的权限码，按角色给出兜底集合。真实判权仍在后端。 */
const BASE_PERMISSIONS = [
  "foray:task:query",
  "foray:project:query",
  "foray:schedule:query",
  "foray:attendance:query",
  "foray:attendance:punch",
  "foray:milestone:query",
  "foray:procurement:query",
  "foray:duty:query",
  "foray:preference:query",
  "foray:preference:update",
];

const LEADER_EXTRA = ["foray:attendance:team", "foray:procurement:approve", "foray:task:accept"];

const MAINTAINER_EXTRA = [
  "foray:attendance:team",
  "foray:migration:query",
  "foray:migration:resolve",
  "foray:migration:write",
  "foray:duty:write",
];

const ADMIN_EXTRA = ["foray:admin:audit", "foray:admin:org", "foray:admin:role", "foray:admin:approval"];

export function fallbackPermissions(role: Role): string[] {
  if (role === "guest") return ["foray:schedule:query"];
  if (role === "admin") return [...BASE_PERMISSIONS, ...LEADER_EXTRA, ...MAINTAINER_EXTRA, ...ADMIN_EXTRA];
  if (role === "maintainer") return [...BASE_PERMISSIONS, ...MAINTAINER_EXTRA];
  if (role === "leader") return [...BASE_PERMISSIONS, ...LEADER_EXTRA];
  return [...BASE_PERMISSIONS];
}

/** /me/groups 拿不到时的降级菜单（与后端 ForayMenuCatalog 同构）。 */
export function fallbackMenus(role: Role): string[] {
  if (role === "guest") return ["/", "/schedule"];
  if (role === "admin" || role === "leader" || role === "maintainer") {
    return ["/", "/procurement", "/schedule", "/attendance", "/settings", "/admin"];
  }
  return ["/", "/procurement", "/schedule", "/attendance", "/settings"];
}

interface PermissionInfo {
  roles?: string[];
  permissions?: string[];
}

/** 读当前账号的真实权限码。system 域接口不属于 foray 前缀，因此不走 forayFetch。 */
export async function fetchPermissionCodes(): Promise<{ permissions: string[]; roles: string[] }> {
  const token = getToken();
  const response = await fetch("/admin-api/system/auth/get-permission-info", {
    headers: {
      "Content-Type": "application/json",
      "tenant-id": "1",
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
  });
  const body = (await response.json()) as { code: number; msg: string; data?: PermissionInfo };
  if (body.code !== 0 || !body.data) {
    throw new Error(`权限信息读取失败（code=${body.code}）`);
  }
  return { permissions: body.data.permissions ?? [], roles: body.data.roles ?? [] };
}

/** 三态里的第一态：这张卡该不该出现在候选目录。 */
export function canSee(meta: CardMeta, access: WorkbenchAccess): boolean {
  if (meta.menus && meta.menus.length > 0 && !meta.menus.some((menu) => access.menus.includes(menu))) {
    return false;
  }
  if (meta.perms && meta.perms.length > 0 && !meta.perms.every((code) => access.permissions.includes(code))) {
    return false;
  }
  if (meta.roles && meta.roles.length > 0 && !meta.roles.includes(access.role)) {
    return false;
  }
  return true;
}

/** 抽屉里给出「为什么不可选」，避免只显示一行灰字。 */
export function denyReason(meta: CardMeta, access: WorkbenchAccess): string {
  const missingMenu = meta.menus?.find((menu) => !access.menus.includes(menu));
  if (missingMenu) return `没有 ${missingMenu} 的一级页入口`;
  const missingCode = meta.perms?.find((code) => !access.permissions.includes(code));
  if (missingCode) return `缺少权限 ${missingCode}`;
  if (meta.roles && meta.roles.length > 0 && !meta.roles.includes(access.role)) {
    return `角色 ${access.role} 不可见`;
  }
  return "";
}