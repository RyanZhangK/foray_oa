/**
 * 卡片目录：编号、名称、数据来源说明、钻取路径与可见性要求都在这里登记。
 *
 * 增加一张卡 = 在这里加一条 + 在 registry.ts 里挂组件，页面不感知。
 * 编号沿用个人工作台卡片表（W01~W13），编号同时是布局持久化的主键。
 */
import type { CardSize, Role } from "./types";

export interface CardMeta {
  /** W01~W13，同时是布局序列化里的 id，不要改。 */
  id: string;
  name: string;
  /** 卡片管理抽屉里的一句说明：数据从哪来、什么时候会空。 */
  note: string;
  /** 「查看全部」目标：一级页或隐藏钻取路由的纯路径。 */
  href?: string;
  /** 该链接只在某个一级页可见时给出（例如 /settings）。 */
  hrefNeedsMenu?: string;
  /** 至少要有一个一级页入口才可选。 */
  menus?: string[];
  /** 必须同时具备的权限码（真实权限码，来自 /system/auth）。 */
  perms?: string[];
  /** 额外角色限制；一般不用，权限码足够表达时优先用权限码。 */
  roles?: Role[];
  /**
   * 默认宽度档位（12 列基数）。用户可在卡片管理里改，这里只给「这张卡默认该多大」：
   * 列表类给宽或中，单数字类给小，跨全组汇总给通栏。
   */
  size: CardSize;
}

export const CARDS: CardMeta[] = [
  {
    id: "W01",
    name: "我的待办",
    note: "数据来源：/foray/workbench/summary 的未完成事项；没有待办或还没接活时为空。",
    href: "/tasks",
    perms: ["foray:task:query"],
    size: "md",
  },
  {
    id: "W02",
    name: "逾期与临期",
    note: "数据来源：/foray/workbench/summary 的逾期/临期口径；两个数字都是 0 时为空。",
    href: "/tasks",
    perms: ["foray:task:query"],
    size: "md",
  },
  {
    id: "W03",
    name: "下一个截止",
    note: "数据来源：/foray/workbench/summary 的 nextDueBoundary；没有带截止时间的事实时为空。",
    href: "/tasks",
    perms: ["foray:task:query"],
    size: "sm",
  },
  {
    id: "W04",
    name: "本周工时",
    note: "数据来源：/foray/workbench/summary 的工时 + /foray/attendance/my-week 的阈值与达标判定。",
    href: "/attendance",
    menus: ["/attendance"],
    perms: ["foray:attendance:query"],
    size: "sm",
  },
  {
    id: "W05",
    name: "考勤打卡",
    note: "数据来源：/foray/attendance/open（未签到返回 null）与 /foray/attendance/my-week。",
    href: "/attendance",
    menus: ["/attendance"],
    perms: ["foray:attendance:punch", "foray:attendance:query"],
    size: "sm",
  },
  {
    id: "W06",
    name: "待批复采购",
    note: "数据来源：/foray/procurement/page 里 leaderApproval 为空的行；需要批复权限，候选仅当前页。",
    href: "/procurement",
    menus: ["/procurement"],
    perms: ["foray:procurement:approve"],
    size: "md",
  },
  {
    id: "W07",
    name: "采购进度",
    note: "数据来源：/foray/overview/summary 的采购汇总；金额只用后端 totalAmount，不在前端求和。",
    href: "/procurement",
    menus: ["/procurement"],
    perms: ["foray:procurement:query"],
    size: "md",
  },
  {
    id: "W08",
    name: "近期日程",
    note: "数据来源：/foray/schedule/page 未来 7 天窗口；窗口内没有日程时为空。",
    href: "/schedule",
    menus: ["/schedule"],
    perms: ["foray:schedule:query"],
    size: "md",
  },
  {
    id: "W09",
    name: "里程碑倒计时",
    note: "数据来源：/foray/milestone/page（按目标时间升序展示）；没有里程碑时为空。",
    href: "/projects",
    perms: ["foray:milestone:query"],
    size: "sm",
  },
  {
    id: "W10",
    name: "通知",
    note: "通知服务未接通：没有对应只读接口，卡片只放入口说明，不编造未读消息。",
    href: "/settings",
    hrefNeedsMenu: "/settings",
    size: "sm",
  },
  {
    id: "W11",
    name: "数据质量提醒",
    note: "数据来源：/foray/migration/quality；只有站长的运维权限能看，队员与组长不可选。",
    href: "/settings",
    hrefNeedsMenu: "/settings",
    perms: ["foray:migration:query"],
    size: "md",
  },
  {
    id: "W12",
    name: "团队概览",
    note: "数据来源：/foray/overview/summary（本组可见范围）；可见范围内没有数据时为空。",
    href: "/admin",
    hrefNeedsMenu: "/admin",
    perms: ["foray:project:query"],
    size: "xl",
  },
  {
    id: "W13",
    name: "我的项目",
    note: "数据来源：/foray/project/page?status=进行中 的前 5 个项目；本组没有在研项目时为空。",
    href: "/projects",
    perms: ["foray:project:query"],
    size: "md",
  },
];

export const CARD_MAP: Record<string, CardMeta> = Object.fromEntries(
  CARDS.map((card) => [card.id, card]),
);

/** 默认顺序：先出现的是这个角色最该先看到的。权限过滤在 defaultLayout 里做。 */
export const DEFAULT_ORDER: Record<Role, string[]> = {
  admin: ["W12", "W11", "W06", "W02", "W01", "W07", "W08", "W04", "W09", "W13", "W05", "W10", "W03"],
  maintainer: ["W02", "W12", "W01", "W07", "W08", "W04", "W13", "W05", "W03", "W10"],
  leader: ["W06", "W02", "W12", "W01", "W07", "W08", "W04", "W09", "W13", "W05", "W03", "W10"],
  member: ["W01", "W04", "W05", "W08", "W02", "W09", "W13", "W07", "W03", "W10"],
  guest: ["W08", "W10"],
};

export function cardMeta(id: string): CardMeta | undefined {
  return CARD_MAP[id];
}

/** 钻取链接：需要一级页时才给，避免把用户点到无权页面。 */
export function effectiveHref(meta: CardMeta, menus: string[]): string {
  if (!meta.href) return "";
  if (meta.hrefNeedsMenu && !menus.includes(meta.hrefNeedsMenu)) return "";
  return meta.href;
}