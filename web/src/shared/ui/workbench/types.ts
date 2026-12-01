/** 工作台共享类型：角色、访问上下文、布局条目。 */

/** 角色取值与 /foray/me/groups 的 role 字段、后端 ForayRole 枚举对齐。 */
export type Role = "admin" | "maintainer" | "leader" | "member" | "guest";

/**
 * 一次「谁能看到什么」的快照。
 *
 * menus 来自 /foray/me/groups（一级页可见性），permissions 来自
 * /system/auth/get-permission-info（真实权限码）。两者都不在前端推导业务，
 * 只用来决定卡片能不能进候选目录。
 */
export interface WorkbenchAccess {
  role: Role;
  menus: string[];
  permissions: string[];
  /** server=账号真实权限；fallback=权限接口不可用，按角色矩阵兜底。 */
  source: "server" | "fallback";
  loadedAt: number;
}

/** 一张卡在布局里的位置与可见性。顺序即渲染顺序。 */
export interface LayoutEntry {
  id: string;
  visible: boolean;
}

/** 当前布局读自哪里：账号偏好 / 本机缓存 / 角色默认。 */
export type LayoutSource = "server" | "local" | "default";