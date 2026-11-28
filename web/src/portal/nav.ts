/**
 * 导航契约：侧栏三段式结构（MANAGEMENT / PERSONAL / DIAGNOSTICS）。
 *
 * 来自旧门户 src/portal/nav.ts，差异只有一处：
 * 按 plan.md 第 9 节排除项，去掉了旧门户的「09 外部接入指南」页——本系统不对外提供集成端点。
 * 编号是全站唯一的主键式标识：页头页码、面包屑、跳转提示都读它，
 * 因此新增页面只能追加编号，不得重排既有编号（否则旧书签与截图全部错位）。
 */

export interface NavItem {
  /** 路由路径（Hash 路由，形如 "/attendance"） */
  href: string;
  /** 三段式编号（两位数序号，全站唯一） */
  no: string;
  /** 中文名 */
  name: string;
  /** 英文技术名（大写显示，字距放宽） */
  en: string;
}

export interface NavGroup {
  /** 大写技术标签，显示在分组标题 */
  label: string;
  items: NavItem[];
}

export const NAV: NavGroup[] = [
  {
    label: "MANAGEMENT",
    items: [
      { href: "/overview",     no: "01", name: "总览",     en: "OVERVIEW" },
      { href: "/attendance",   no: "02", name: "考勤",     en: "ATTENDANCE" },
      { href: "/projects",     no: "03", name: "项目",     en: "PROJECTS" },
      { href: "/tasks",        no: "04", name: "事项",     en: "TASKS" },
      { href: "/procurement",  no: "05", name: "物资采购", en: "PROCUREMENT" },
      { href: "/schedule",     no: "06", name: "日程",     en: "SCHEDULE" },
    ],
  },
  {
    label: "PERSONAL",
    items: [
      { href: "/",             no: "07", name: "工作台",   en: "WORKBENCH" },
    ],
  },
  {
    label: "DIAGNOSTICS",
    items: [
      { href: "/quality",      no: "08", name: "数据质量", en: "DATA QUALITY" },
    ],
  },
];

/** 按路径取编号；未命中返回空串（页头据此隐藏页码，而不是显示 00） */
export function navNo(href: string): string {
  for (const group of NAV) {
    for (const item of group.items) {
      if (item.href === href) return item.no;
    }
  }
  return "";
}

/** 按路径取页面条目；未命中返回 undefined */
export function navItem(href: string): NavItem | undefined {
  for (const group of NAV) {
    for (const item of group.items) {
      if (item.href === href) return item;
    }
  }
  return undefined;
}