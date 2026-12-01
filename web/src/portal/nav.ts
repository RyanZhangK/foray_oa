/**
 * 导航契约：侧栏分组结构（WORKSPACE / ADMIN）。
 *
 * 编号是全站唯一的主键式标识：页头页码、面包屑、跳转提示都读它。
 * 2026-12 改版把信息架构收敛为「成员侧 5 页 + 管理中心」，因此编号重排为 01~06；
 * 旧编号（01 总览 / 07 工作台 …）随页面退役作废，旧书签由 App.vue 的重定向兜住。
 *
 * 新增页面只能追加编号，不得插队重排；后端 ForayMenuCatalog.java 有一份逐条镜像，
 * 两边的 (href, no, name) 由 tests/test_group_scope.py 断言一致。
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
    label: "WORKSPACE",
    items: [
      { href: "/",            no: "01", name: "工作台", en: "WORKBENCH" },
      { href: "/procurement", no: "02", name: "采购",   en: "PROCUREMENT" },
      { href: "/schedule",    no: "03", name: "日程",   en: "SCHEDULE" },
      { href: "/attendance",  no: "04", name: "考勤",   en: "ATTENDANCE" },
      { href: "/settings",    no: "05", name: "设置",   en: "SETTINGS" },
    ],
  },
  {
    // 仅授权角色可见：可见性由服务端 /foray/me/groups 的 menus 决定，
    // 前端只负责不渲染；真正的数据与操作校验仍在各自的接口上。
    label: "ADMIN",
    items: [
      { href: "/admin",       no: "06", name: "管理中心", en: "ADMIN" },
    ],
  },
];

/**
 * 备用路由：不作为一级入口，但保留可达。
 *
 * 用途有两类：卡片与表格的「钻取」（事项、项目），以及旧书签的软着陆
 * （/overview 与 /quality 在改版后并入工作台与管理中心）。
 * 它们不进侧栏，因此不计入编号，也不在后端菜单目录里。
 */
export const DRILL_ROUTES: string[] = ["/tasks", "/projects", "/overview", "/quality"];

/** 改版后的旧路径重定向：旧书签不 404，落到新归属。 */
export const REDIRECTS: Record<string, string> = {
  "/overview": "/",
  "/quality": "/admin?tab=audit",
};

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