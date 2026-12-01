/**
 * 五个战队角色与权限矩阵（静态事实，来源 docs/frontend-revamp/00-plan.md §1.1）。
 *
 * 为什么放前端常量：这是**文档口径**而不是服务端口径 —— 服务端目前只在
 * `/foray/me/groups` 回一个 role 字符串，没有「查角色能力」的接口。
 * 所以本文件渲染的表格一律标注「预览依据为当前角色矩阵，实际以后端校验为准」，
 * 界面上任何操作入口仍由后端裁决权限码，前端不据此放行写操作。
 */

export type RoleKey = "admin" | "leader" | "maintainer" | "member" | "guest";

/** 展示顺序：权限从高到低，和矩阵表头一致。 */
export const ROLE_ORDER: readonly RoleKey[] = ["admin", "leader", "maintainer", "member", "guest"] as const;

/** 三态：文档里写「待定」的项不能被渲染成 ✓ 或 ✗。 */
export type Cap = "yes" | "no" | "pending";

export interface RoleDef {
  key: RoleKey;
  name: string;
  /** 等级：admin 50 / leader 40 / maintainer 30 / member 20 / guest 10 */
  level: number;
  /** 数据可见范围的一句话描述 */
  scope: string;
  duty: string;
  crossRead: Cap;
  crossWrite: Cap;
  approve: Cap;
  migrate: Cap;
}

export const ROLES: readonly RoleDef[] = [
  {
    key: "admin",
    name: "站长",
    level: 50,
    scope: "全部组",
    duty: "组织与成员、角色授权、审批配置、通知发布、审计恢复；全量业务读写",
    crossRead: "yes",
    crossWrite: "yes",
    approve: "yes",
    migrate: "pending",
  },
  {
    key: "leader",
    name: "组长",
    level: 40,
    scope: "本组（采购额外可跨组只读）",
    duty: "本组事项/项目/日程的建改与验收、本组采购批复、本组考勤代录",
    crossRead: "no",
    crossWrite: "no",
    approve: "yes",
    migrate: "no",
  },
  {
    key: "maintainer",
    name: "维护员",
    level: 30,
    scope: "跨组只读 + 指定维护面",
    duty: "跨组数据读取、值日表维护、数据质量签认与切流；不参与业务写与批复",
    crossRead: "yes",
    crossWrite: "no",
    approve: "no",
    migrate: "pending",
  },
  {
    key: "member",
    name: "队员",
    level: 20,
    scope: "本组只读",
    duty: "本组只读；创建事项/项目/日程与采购申请，不能编辑他人数据",
    crossRead: "no",
    crossWrite: "no",
    approve: "no",
    migrate: "no",
  },
  {
    key: "guest",
    name: "访客",
    level: 10,
    scope: "仅工作台与日程",
    duty: "工作台与日程只读，无业务写、无考勤、无管理中心",
    crossRead: "no",
    crossWrite: "no",
    approve: "no",
    migrate: "no",
  },
] as const;

/**
 * 单元格口径：
 * - all       全部（可写）
 * - own       本组（可写）
 * - cross     跨组只读
 * - ownCross  本组可写 + 跨组只读（采购读对组长就是这一档）
 * - read      只读（不区分组）
 * - none      无
 * - pending   文档标「待定」
 */
export type MatrixCell = "all" | "own" | "cross" | "ownCross" | "read" | "none" | "pending";

export const CELL_LABEL: Record<MatrixCell, string> = {
  all: "全部",
  own: "本组",
  cross: "跨组只读",
  ownCross: "本组 + 跨组只读",
  read: "只读",
  none: "—",
  pending: "待定",
};

/** 单元格 → el-tag 的 type；none 用 plain 弱化，pending 用 warning 提醒。 */
export const CELL_TAG: Record<MatrixCell, "success" | "info" | "warning" | "primary"> = {
  all: "success",
  own: "primary",
  cross: "info",
  ownCross: "info",
  read: "info",
  none: "info",
  pending: "warning",
};

export interface MatrixRow {
  feature: string;
  action: string;
  cells: Record<RoleKey, MatrixCell>;
}

function row(
  feature: string,
  action: string,
  admin: MatrixCell,
  leader: MatrixCell,
  maintainer: MatrixCell,
  member: MatrixCell,
  guest: MatrixCell,
): MatrixRow {
  return { feature, action, cells: { admin, leader, maintainer, member, guest } };
}

/** 功能 × 动作矩阵。奇数行只标「读」，写操作一律单列 —— 「能看」和「能改」不能合成一格。 */
export const PERMISSION_MATRIX: readonly MatrixRow[] = [
  row("工作台", "待办 / 周工时", "all", "all", "all", "all", "read"),
  row("事项", "读取", "all", "own", "cross", "own", "none"),
  row("事项", "新建", "all", "all", "all", "all", "none"),
  row("事项", "编辑 / 删除", "all", "all", "all", "none", "none"),
  row("事项", "验收", "all", "all", "all", "none", "none"),
  row("项目", "读取", "all", "own", "cross", "own", "none"),
  row("项目", "新建", "all", "all", "all", "all", "none"),
  row("项目", "编辑 / 删除", "all", "all", "all", "none", "none"),
  row("里程碑", "读取", "all", "own", "cross", "own", "none"),
  row("里程碑", "新建", "all", "all", "all", "all", "none"),
  row("里程碑", "编辑 / 删除", "all", "all", "all", "none", "none"),
  row("日程", "读取", "all", "own", "cross", "own", "read"),
  row("日程", "新建", "all", "all", "all", "all", "none"),
  row("日程", "编辑 / 删除", "all", "all", "all", "none", "none"),
  row("采购", "读取", "all", "ownCross", "cross", "own", "none"),
  row("采购", "申请", "all", "all", "all", "all", "none"),
  row("采购", "编辑 / 删除", "all", "all", "all", "none", "none"),
  row("采购", "批复", "all", "all", "none", "none", "none"),
  row("考勤", "打卡", "all", "all", "all", "all", "none"),
  row("考勤", "查看本人", "all", "all", "all", "all", "none"),
  row("考勤", "查看团队", "all", "all", "all", "none", "none"),
  row("考勤", "代录请假", "all", "all", "all", "none", "none"),
  row("值日表", "读取", "all", "all", "all", "all", "none"),
  row("值日表", "维护", "all", "none", "all", "none", "none"),
  row("数据质量", "读取", "all", "none", "all", "none", "none"),
  row("数据质量", "签认", "all", "none", "all", "none", "none"),
  row("数据中心", "切流", "pending", "none", "pending", "none", "none"),
  row("管理中心", "五个分区", "all", "none", "none", "none", "none"),
] as const;

/** 后端 role 字符串 → 展示用角色定义；未知角色返回 null（不猜）。 */
export function roleOf(role: string | null | undefined): RoleDef | null {
  if (!role) return null;
  const normalized = role.trim().toLowerCase();
  return ROLES.find((item) => item.key === normalized) ?? null;
}

/**
 * 是否属于「全部组可见」的那一档（canViewAllGroups：站长 / 维护员）。
 * 站长登录时 `/foray/me/groups` 回的 viewableGroups 是空数组 —— 那是「全部」而不是「没有」，
 * 所以这里必须按角色判断，不能拿空数组直接当「无可见组」。
 */
export function seesAllGroups(role: string | null | undefined): boolean {
  const key = roleOf(role)?.key;
  return key === "admin" || key === "maintainer";
}

/** 某角色在矩阵里能写的功能名（去重），给「授权效果预览」用。 */
export function writableFeatures(role: RoleKey): string[] {
  const names: string[] = [];
  for (const item of PERMISSION_MATRIX) {
    const cell = item.cells[role];
    if ((cell === "all" || cell === "own" || cell === "ownCross") && !names.includes(item.feature)) {
      names.push(item.feature);
    }
  }
  return names;
}