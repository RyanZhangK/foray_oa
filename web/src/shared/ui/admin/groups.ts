/**
 * 组口径的前端翻译层：组代号 ↔ 中文名 ↔ 部门编号。
 *
 * 三套东西在后端是分开的：`viewableGroups` 是代号（MECHANICAL…）、部门表用的是
 * system_dept.id、界面上写的是中文名。任何一处用错都会让「按组筛选」静默失效，
 * 所以映射只在这里做，页面不自己拼。
 */
import { FORAY_GROUPS } from "../../api/foray";
import { seesAllGroups } from "./roles";

/** 组代号 → 中文名。 */
export const GROUP_NAME: Record<string, string> = Object.fromEntries(
  FORAY_GROUPS.map((group) => [group.code, group.name]),
);

/** 全部组代号，按固定展示顺序（机械→运营）。 */
export const ALL_GROUP_CODES: string[] = FORAY_GROUPS.map((group) => group.code);

/**
 * 当前账号可操作的组代号。
 *
 * 站长/维护员回空数组 —— 那表示「全部组」（canViewAllGroups），
 * 不是「一个组都看不见」；队员/组长/访客则是后端给的那一份。
 */
export function visibleGroupCodes(role: string | null | undefined, viewable: string[] | null | undefined): string[] {
  if (seesAllGroups(role)) return [...ALL_GROUP_CODES];
  const own = (viewable ?? []).filter((code) => code in GROUP_NAME);
  return ALL_GROUP_CODES.filter((code) => own.includes(code));
}

/** 组代号 → 展示名；未知代号原样显示，不编一个中文名出来。 */
export function groupLabel(code: string): string {
  return GROUP_NAME[code] ?? code;
}

/** 后端 role → 中文角色名（管理中心页头用）。 */
export const ROLE_TEXT: Record<string, string> = {
  admin: "站长",
  leader: "组长",
  maintainer: "维护员",
  member: "队员",
  guest: "访客",
};

export function roleText(role: string | null | undefined): string {
  if (!role) return "未知角色";
  return ROLE_TEXT[role.trim().toLowerCase()] ?? role;
}