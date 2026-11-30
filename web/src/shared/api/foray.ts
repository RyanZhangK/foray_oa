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

/** 总览：四块计数，口径见 docs/stage4-migration-and-overview.md §6.2。 */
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