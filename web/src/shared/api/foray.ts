/**
 * Foray 后端契约客户端：一个页面只关心「调哪个路径、拿到什么形状」。
 *
 * 为什么单独一层而不是每页各拼一次：
 * 1. 接口前缀 `/admin-api/foray` 只在 shared/element/theme.ts 里出现一次，
 *    阶段 1 的 MemberPage 已经在用 `forayFetch`，这里复用而不是另起一套；
 * 2. 总览、工作台、数据质量三页都要处理「加载中 / 失败 / 空数据」三种状态，
 *    把状态机收进一个 `useForayQuery`，页面模板只写成功分支 —— 否则每个页面
 *    都会长出一份几乎一样的手写 try/catch，出错时的提示口径还会不一致。
 */
import { ref, shallowRef, type Ref } from "vue";
import { forayFetch } from "../element/theme";

/** 总览：四块计数，口径见 阶段 4 迁移与总览 §6.2。 */
export interface OverviewResp {
  visibleDeptIds: number[] | null;
  allGroups: boolean;
  projects: {
    total: number;
    inProgress: number;
    preparing: number;
    finished: number;
    archived: number;
  };
  tasks: {
    total: number;
    notStarted: number;
    inProgress: number;
    blocked: number;
    done: number;
    cancelled: number;
    overdue: number;
    dueSoon: number;
    completionRate: number;
  };
  procurement: {
    total: number;
    pendingApproval: number;
    approved: number;
    purchased: number;
    /** 后端用 BigDecimal 序列化，金额是字符串；渲染前用 formatAmount 转数字。 */
    totalAmount: string | null;
  };
  attendance: {
    settledMembers: number;
    okMembers: number;
    onLeaveMembers: number;
    anomalyMembers: number;
    okRate: number;
  };
}

/** 工作台：我的待办 + 待批复 + 本周考勤 + 群体风险。 */
export interface WorkbenchResp {
  summary: {
    userId: number;
    openCount: number;
    overdueCount: number;
    dueSoonCount: number;
    missingDueCount: number;
    /** epoch 毫秒。 */
    nextDueBoundary: number | null;
    /** yudao 的 LocalDateTime 序列化为 epoch 毫秒。 */
    sampledAt: number;
  };
  items: WorkbenchItem[];
  pendingProcurementCount: number;
  attendance: {
    weekStart: string | null;
    /** BigDecimal → 字符串。 */
    hours: string | null;
    ok: boolean | null;
    onLeave: boolean | null;
    anomalyCount: number | null;
    settled: boolean;
  };
  risks: QualityCell[];
}

export interface WorkbenchItem {
  id: number;
  name: string;
  projectId: number | null;
  execStatusLabel: string | null;
  priority: string | null;
  dueBoundary: string | null;
  dueDateOnly: boolean;
  overdue: boolean;
  dueSoon: boolean;
}

/** 数据质量：七条口径 + 未解决条目分组。 */
export interface QualityResp {
  checks: QualityCheck[];
  unresolvedIssues: number;
  issues: QualityCell[];
  sampledAt: number;
}

export interface QualityCheck {
  key: string;
  label: string;
  count: number;
  passed: boolean;
}

export interface QualityCell {
  kind: string;
  kindLabel: string;
  count: number;
  hint: string;
}

/** 迁移报告：最近批次的表级计数与收口判定。 */
export interface MigrationReportResp {
  batchNo: string | null;
  settled: boolean;
  unresolvedIssues: number;
  mappedRows: number;
  failedRows: number;
  tables: MigrationTableRow[];
  issues: MigrationIssueRow[];
  sampledAt: number;
}

export interface MigrationTableRow {
  legacyTable: string;
  legacyTableLabel: string;
  targetTable: string;
  sourceCount: number;
  successCount: number;
  failedCount: number;
  droppedCount: number;
  insertedCount: number;
  updatedCount: number;
  issueCount: number;
  beforeRows: number | null;
  afterRows: number | null;
  conserved: boolean;
  status: number | null;
  startedAt: number | null;
  finishedAt: number | null;
}

export interface MigrationIssueRow {
  legacyTable: string;
  legacyId: string;
  kind: string;
  detail: string;
}

/** 页面状态：数据、失败原因、是否加载中。三态齐全，模板不必再判断 undefined。 */
export interface QueryState<T> {
  data: Ref<T | null>;
  error: Ref<string>;
  loading: Ref<boolean>;
  reload: () => Promise<void>;
}

/**
 * 声明一个只读查询。
 *
 * `path` 用一个函数传入而不是字符串，是为了让参数（例如批次号）变化时
 * 直接重新声明一次查询；Vue 的响应式会跟着走，不需要在页面里手写 watch。
 */
export function useForayQuery<T>(path: () => string, options: { immediate?: boolean } = {}): QueryState<T> {
  const data = shallowRef<T | null>(null) as Ref<T | null>;
  const error = ref("");
  const loading = ref(false);

  async function reload(): Promise<void> {
    loading.value = true;
    error.value = "";
    try {
      data.value = await forayFetch<T>(path());
    } catch (caught) {
      // 失败时清掉旧数据：留着上一版数字和「加载失败」同时出现在页面上，
      // 比空白更危险 —— 用户会以为看到的是最新口径。
      data.value = null;
      error.value = caught instanceof Error ? caught.message : String(caught);
    } finally {
      loading.value = false;
    }
  }

  if (options.immediate !== false) {
    void reload();
  }
  return { data, error, loading, reload };
}

/** 把毫秒时间戳渲染成 `MM-DD HH:mm`，时区固定上海（后台全是这一刻度）。 */
export function formatStamp(value: number | null | undefined): string {
  if (value === null || value === undefined) return "—";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "—";
  const pad = (input: number) => String(input).padStart(2, "0");
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

/** 把 `YYYY-MM-DD` 原样显示；空值给一个破折号，避免页面上出现 "null"。 */
export function formatDate(value: string | null | undefined): string {
  return value ? value.slice(0, 10) : "—";
}

/** 整数百分比；后端已经算好整数，这里只负责补符号。 */
export function formatPercent(value: number | null | undefined): string {
  return value === null || value === undefined ? "—" : `${value}%`;
}

/** 金额：两位小数 + 千分位，单位元。后端发的是金额字符串，这里统一转数字再排版。 */
export function formatAmount(value: string | number | null | undefined): string {
  if (value === null || value === undefined || value === "") return "—";
  const amount = typeof value === "number" ? value : Number(value);
  if (Number.isNaN(amount)) return String(value);
  return amount.toLocaleString("zh-CN", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
}

/** 工时：后端 BigDecimal → 字符串，保留两位小数展示（判达标仍以后端为准）。 */
export function formatHours(value: string | number | null | undefined): string {
  if (value === null || value === undefined || value === "") return "—";
  const hours = typeof value === "number" ? value : Number(value);
  if (Number.isNaN(hours)) return String(value);
  return `${hours.toFixed(2)} h`;
}
// --- 事项与采购：列表页需要的形状 -----------------------------------------

/** 事项分页的一行。字段名与 ForayTaskRespVO 一一对应，不要在这里改名。 */
export interface TaskRow {
  id: number;
  name: string;
  projectId: number | null;
  projectName: string | null;
  ownerDeptId: number | null;
  ownerDeptName: string | null;
  priority: string;
  execStatus: number;
  acceptResult: number | null;
  finalStatus: number;
  startTime: number | null;
  /** 精确时刻：duePrecision=2 时后端给这个。 */
  dueTime: number | null;
  /** 纯日期：后端序列化成 [年, 月, 日] 数组，不是字符串。 */
  dueDate: number[] | null;
  duePrecision: number | null;
  /** 临期 / 逾期都由后端按 72 小时口径算好，页面不重算。 */
  overdue: boolean;
  dueSoon: boolean;
  doneTime: number | null;
  ownerUserIds: number[];
  description: string | null;
  blockerNote: string | null;
  /** 来源：旧飞书记录编号；为空表示新系统内新建（后端 legacy_id，NULL 保留语义） */
  legacyId: string | null;
  createTime: number;
}

/** 采购分页的一行。金额三兄弟是 BigDecimal 序列化的字符串或数字，统一走 formatAmount。 */
export interface ProcurementRow {
  id: number;
  name: string;
  code: string | null;
  season: string | null;
  category1: string | null;
  category2: string | null;
  purpose: string | null;
  purchaseLink: string | null;
  leaderApproval: boolean | null;
  purchased: boolean;
  invoiceDone: boolean;
  unitPrice: number | string | null;
  quantity: number | null;
  totalPrice: number | string | null;
  purchaserName: string | null;
  groupNames: string[];
  /** 后端已按「组长且本组」判定过，页面只用来决定按钮显不显示。 */
  canApprove: boolean;
  /** 来源：旧飞书记录编号；为空表示新系统内新建（后端 legacy_id，NULL 保留语义） */
  legacyId: string | null;
  createTime: number;
}

/** yudao 分页壳。 */
export interface PageResult<T> {
  total: number;
  list: T[];
}

/** 事项与采购的状态文案。数字与后端枚举对齐，改枚举时这里要跟着改（有测试盯着）。 */
export const TASK_STATUS_TEXT: Record<number, string> = {
  0: "未开始",
  1: "进行中",
  2: "受阻",
  3: "已完成",
  4: "已取消",
};

/** 事项的「实际状态」：通过验收优先于执行状态，与后端 final_status 生成列同口径。 */
export function taskStatusText(row: TaskRow): string {
  if (row.acceptResult === 1) return "已通过";
  if (row.acceptResult === 3) return "已取消";
  if (row.acceptResult === 2) return "已退回";
  return TASK_STATUS_TEXT[row.execStatus] ?? `状态 ${row.execStatus}`;
}

/** 截止时间统一成一行：精确时刻显示到分钟，纯日期只显示日期。 */
export function dueText(row: TaskRow): string {
  if (row.dueTime !== null) return formatStamp(row.dueTime);
  if (row.dueDate && row.dueDate.length === 3) {
    const [year, month, day] = row.dueDate;
    return `${year}-${String(month).padStart(2, "0")}-${String(day).padStart(2, "0")}`;
  }
  return "—";
}

/** 采购批复状态：未批复 / 已通过 / 已退回 / 已取消。 */
export function procurementApprovalText(row: ProcurementRow): string {
  if (row.leaderApproval === true) return "已批复";
  if (row.leaderApproval === false) return "已退回";
  return "待批复";
}

// --- 考勤：打卡页需要的形状 -----------------------------------------------

/** `[年, 月, 日]`：后端 LocalDate 一律序列化成三元数组，不是字符串。 */
export type DateArray = [number, number, number] | number[];

export interface PunchRow {
  id: number;
  userId: number;
  /** LocalDateTime 序列化成毫秒时间戳。 */
  checkInAt: number | null;
  checkOutAt: number | null;
  remark: string | null;
  closed: boolean;
}

export interface AttendanceDay {
  day: DateArray;
  weekday: number;
  /** BigDecimal → 字符串，保留四位小数。 */
  hours: string;
  spans: (string | number)[];
  closedSessions: number;
  openSessions: number;
  firstCheckInAt: number | null;
  lastCheckOutAt: number | null;
  onLeave: boolean;
  /** 后端判定：缺一端签到签退就是 true，当天计 0 小时且不允许补录。 */
  abnormal: boolean;
  dutyUserIds: number[];
}

export interface AttendanceWeek {
  userId: number;
  weekStart: DateArray;
  weekEnd: DateArray;
  hours: string;
  weekBase: string;
  weekHours: string;
  threshold: string | number;
  /** 达标判定只在后端算（严格大于阈值，恰好 30h 不算）。 */
  ok: boolean;
  onLeave: boolean;
  leaveDays: number;
  anomalyCount: number;
  lastWeekHours: string;
  lastWeekOk: boolean;
  settledHours: string | null;
  days: AttendanceDay[];
}

export interface TeamWeek {
  deptId: number;
  weekStart: DateArray;
  weekEnd: DateArray;
  threshold: string | number;
  members: AttendanceWeek[];
}

/** DateArray → `YYYY-MM-DD`。 */
export function dateArrayText(value: DateArray | null | undefined): string {
  if (!value || value.length !== 3) return "—";
  const [year, month, day] = value;
  return `${year}-${String(month).padStart(2, "0")}-${String(day).padStart(2, "0")}`;
}

/** 加减若干天，返回 `YYYY-MM-DD`；日期导航按钮共用，避免三处各写一遍。 */
export function shiftDate(text: string, days: number): string {
  const base = new Date(`${text}T00:00:00`);
  base.setDate(base.getDate() + days);
  const year = base.getFullYear();
  const month = String(base.getMonth() + 1).padStart(2, "0");
  const day = String(base.getDate()).padStart(2, "0");
  return `${year}-${month}-${day}`;
}

/** 今天（本地时区）的 `YYYY-MM-DD`，用于「回到本周」。 */
export function todayText(): string {
  const now = new Date();
  const year = now.getFullYear();
  const month = String(now.getMonth() + 1).padStart(2, "0");
  const day = String(now.getDate()).padStart(2, "0");
  return `${year}-${month}-${day}`;
}

/** 星期一到星期日的中文简称，下标 1~7。 */
export const WEEKDAY_TEXT: Record<number, string> = {
  1: "周一",
  2: "周二",
  3: "周三",
  4: "周四",
  5: "周五",
  6: "周六",
  7: "周日",
};

/** 一次性的只读查询：给「按编号取一条」这类场景用，失败时把后端 msg 原样抛出。 */
export async function forayGet<T>(path: string): Promise<T> {
  return forayFetch<T>(path);
}

/** 写操作：与只读查询分开，失败时把后端 msg 原样抛出。 */
export async function forayPost<T>(path: string, body?: unknown): Promise<T> {
  return forayFetch<T>(path, {
    method: "POST",
    body: body === undefined ? undefined : JSON.stringify(body),
  });
}

/**
 * 流程实例 → 业务对象。
 *
 * yudao 的待办 VO 不带 businessKey，所以「从待办点进去看那一条」只能靠这个接口反查。
 * 换思路之前先看这里为什么不用 businessKey：它没被序列化出来。
 */
export interface ProcessTarget {
  processInstanceId: string;
  processDefinitionKey: string | null;
  businessKey: string | null;
  /** task / procurement / unknown */
  bizType: string;
  businessId: number | null;
}

export async function fetchProcessTarget(processInstanceId: string): Promise<ProcessTarget> {
  return forayFetch<ProcessTarget>(
    `/process/target?processInstanceId=${encodeURIComponent(processInstanceId)}`,
  );
}

/** 当前地址栏里的 ?id=，用于「从待办跳过来直接打开那一条」。 */
export function requestedId(): number | null {
  const raw = new URLSearchParams(window.location.search).get("id");
  if (!raw) return null;
  const id = Number(raw);
  return Number.isInteger(id) && id > 0 ? id : null;
}

/** 详情看完关掉时把 ?id= 从地址栏移除，刷新不会再次弹出。 */
export function clearRequestedId(): void {
  const url = new URL(window.location.href);
  if (!url.searchParams.has("id")) return;
  url.searchParams.delete("id");
  window.history.replaceState(null, "", url.pathname + url.search);
}

/** 删除：路径带编号，后端是软删除（deleted=1），所以误删可以从库里找回。 */
export async function forayDelete<T = boolean>(path: string): Promise<T> {
  return forayFetch<T>(path, { method: "DELETE" });
}

// --- 项目与日程 -----------------------------------------------------------

export interface ProjectRow {
  id: number;
  name: string;
  description: string | null;
  ownerDeptId: number | null;
  ownerDeptName: string | null;
  planStart: DateArray | null;
  planEnd: DateArray | null;
  /** 筹备中 / 进行中 / 已结束 / 已归档 —— 字符串枚举，不是数字。 */
  status: string;
  collabDeptIds: number[];
  ownerUserIds: number[];
  done: number;
  total: number;
  /** 整数百分比；零分母时后端给 null，页面显示「暂无事项」而不是 0%。 */
  percent: number | null;
  /** 后端已经算好「3/8」或「暂无事项」这类展示串，页面直接显示。 */
  progressDisplay: string;
  /** 来源：旧飞书记录编号；为空表示新系统内新建（后端 legacy_id，NULL 保留语义） */
  legacyId: string | null;
  createTime: number;
}

export interface ScheduleRow {
  id: number;
  name: string;
  startTime: number | null;
  endTime: number | null;
  allDay: boolean | null;
  kind: string | null;
  location: string | null;
  projectId: number | null;
  projectName: string | null;
  status: number;
  /** 后端已把 正常/已取消 等字样算好，页面不自己映射。 */
  statusText: string;
  groupDeptIds: number[];
  participantUserIds: number[];
  description: string | null;
  /** 来源：旧飞书记录编号；为空表示新系统内新建（后端 legacy_id，NULL 保留语义） */
  legacyId: string | null;
  createTime: number;
}

/** 项目状态对应的徽标色；未知状态一律 neutral，不要静默当「进行中」。 */
export function projectStatusClass(status: string): string {
  if (status === "进行中") return "ok";
  if (status === "筹备中") return "warn";
  if (status === "已归档") return "neutral";
  return "neutral";
}

/** 日程时间段：整天日程只显示日期，否则显示到分钟。 */
export function scheduleSpanText(row: ScheduleRow): string {
  if (row.allDay) {
    return `${formatStamp(row.startTime)} 全天`;
  }
  return `${formatStamp(row.startTime)} → ${formatStamp(row.endTime)}`;
}

// --- 组与表单选项 ---------------------------------------------------------

/** 五个固定组。组名就是部门名（阶段 0 对照表 §1.1），英文代号只给 CSS 用。 */
export const FORAY_GROUPS = [
  { name: "机械", code: "MECHANICAL" },
  { name: "硬件", code: "HARDWARE" },
  { name: "电控", code: "CONTROL" },
  { name: "算法", code: "ALGORITHM" },
  { name: "运营", code: "OPERATION" },
] as const;

export const TASK_PRIORITIES = ["P0", "P1", "P2", "P3"] as const;

/** 采购一级分类与编号缩写（阶段 0 对照表 §2.8 七类）。 */
export const PROCUREMENT_CATEGORIES = [
  { name: "电机", abbr: "DJ" },
  { name: "标准件", abbr: "BZJ" },
  { name: "加工件", abbr: "JGJ" },
  { name: "电子元器件", abbr: "DZ" },
  { name: "线材接插件", abbr: "XC" },
  { name: "工具耗材", abbr: "GJ" },
  { name: "其他", abbr: "QT" },
] as const;

/** 当前登录者：角色与可见组由 `/foray/me/groups` 给，表单的默认主责组用它。 */
export interface MeGroups {
  userId: number;
  role: string;
  viewableGroups: string[];
  menus: string[];
}

/** 组名（中文）→ 组代号；未知返回 null，调用方须显式处理而不是猜。 */
export function groupCodeOf(me: MeGroups | null, name: string): string | null {
  const code = FORAY_GROUPS.find((group) => group.name === name)?.code ?? null;
  if (!me || !code) return null;
  return me.viewableGroups.includes(code) ? code : null;
}

/** 把 `datetime-local` 的 "2026-11-30T18:30" 转成本工程约定的毫秒时间戳；空串返回 null。 */
export function localInputToMillis(value: string): number | null {
  if (!value) return null;
  const parsed = new Date(value);
  const millis = parsed.getTime();
  return Number.isFinite(millis) ? millis : null;
}

/** 反向：毫秒 → `datetime-local` 需要的本地字符串。 */
export function millisToLocalInput(value: number | null): string {
  if (value === null || value === undefined) return "";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "";
  const pad = (n: number): string => String(n).padStart(2, "0");
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

/** `[年,月,日]` → `<input type="date">` 要的 "YYYY-MM-DD"。 */
export function dateArrayToInput(value: DateArray | null): string {
  if (!value || value.length < 3) return "";
  const pad = (n: number): string => String(n).padStart(2, "0");
  return `${value[0]}-${pad(value[1])}-${pad(value[2])}`;
}

/** "YYYY-MM-DD" → 后端认的 `[年,月,日]`；空串返回 null。 */
export function inputToDateArray(value: string): DateArray | null {
  if (!value) return null;
  const parts = value.split("-").map((part) => Number(part));
  if (parts.length !== 3 || parts.some((part) => !Number.isFinite(part))) return null;
  return [parts[0], parts[1], parts[2]];
}

/** 采购金额填写：空串按「未填」处理（后端 quantity 空按 1、unitPrice 空则总价为空）。 */
export function amountInput(value: string): string | null {
  const trimmed = value.trim();
  return trimmed === "" ? null : trimmed;
}

/** 服务端给出的可见页面与角色：前端只按它渲染入口，不自己推断。 */
export interface MyMenus {
  userId?: number | null;
  role?: string | null;
  viewableGroups?: string[] | null;
  menus?: string[] | null;
  items?: Array<{ href: string; no?: string | null; name?: string | null; en?: string | null }> | null;
}

export async function fetchMyMenus(): Promise<MyMenus> {
  return forayGet<MyMenus>("/me/groups");
}
