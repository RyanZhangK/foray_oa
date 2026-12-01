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

/**
 * 卡片宽度档位。栅格是 12 列基数（与 01-product.md 的桌面网格一致），档位决定占几列。
 *
 * 只分宽度不分高度：高度交给内容，同一行的卡片各自按内容撑开（align-items: start），
 * 否则要么留白要么溢出。档位是「这张卡的信息量有多大」的表达，不是装饰。
 */
export type CardSize = "sm" | "md" | "lg" | "xl";

export const CARD_SIZES: CardSize[] = ["sm", "md", "lg", "xl"];

/** 占几列（12 列基数）：小 4 / 中 6 / 宽 8 / 通栏 12。 */
export const SIZE_SPAN: Record<CardSize, number> = { sm: 4, md: 6, lg: 8, xl: 12 };

/** 档位在界面上的说法，与 05-deliverables 的用词一致。 */
export const SIZE_TEXT: Record<CardSize, string> = { sm: "小", md: "中", lg: "宽", xl: "通栏" };

/** 一条列表类卡片的可见行数，跟着档位走：卡越大越该多看几行。 */
export const SIZE_ROWS: Record<CardSize, number> = { sm: 3, md: 4, lg: 6, xl: 8 };

export function isCardSize(value: unknown): value is CardSize {
  return typeof value === "string" && (CARD_SIZES as string[]).includes(value);
}

/** 一张卡在布局里的位置、可见性与宽度档位。顺序即渲染顺序。 */
export interface LayoutEntry {
  id: string;
  visible: boolean;
  size: CardSize;
}

/** 当前布局读自哪里：账号偏好 / 本机缓存 / 角色默认。 */
export type LayoutSource = "server" | "local" | "default";