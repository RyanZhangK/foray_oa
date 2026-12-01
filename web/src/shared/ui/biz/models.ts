/**
 * 采购 / 日程 / 考勤三页用到的接口形状。
 *
 * <p>`web/src/shared/api/foray.ts` 是别处维护的只读文件，这批接口（审批记录、
 * 热力图、排行榜、发票、成员）大多还在另一条线上补齐，字段还没定稿，所以先在
 * 这里放本地类型 + 归一化函数：后端字段到了就少改一处，字段没到就拿到 null，
 * 页面据此渲染「待接通」而不是猜一个值。
 */

/**
 * 采购审批记录。
 *
 * <p>与 `ForayProcurementApproveLogRespVO` 对齐；接口还没切到这个 VO 时只会拿到
 * `result` / `comment` / `processInstanceId`，其余字段按缺失降级。
 */
export interface ApproveLog {
  id?: number | null;
  procurementId?: number | null;
  operatorId?: number | null;
  operatorName?: string | null;
  operateTime?: number | null;
  result?: number | null;
  /** 服务端给的中文结论文案；缺失时回落到本地枚举翻译 */
  resultText?: string | null;
  comment?: string | null;
  processInstanceId?: string | null;
  pending?: boolean | null;
}

/** 结论文案：优先用服务端给的，没有再按枚举翻译（1 通过 / 2 退回 / 3 取消）。 */
export function approveResultLabel(log: ApproveLog): string {
  if (log.resultText) return log.resultText;
  if (log.result === 3) return "已取消";
  return approveResultText(log.result);
}

/** 审批结果 → 展示用文案。仅翻译枚举，不推断状态。 */
export function approveResultText(result?: number | null): string {
  if (result === 1) return "已通过";
  if (result === 2) return "已退回";
  return "结果待确认";
}

export function approveResultTag(result?: number | null): "success" | "danger" | "info" {
  if (result === 1) return "success";
  if (result === 2) return "danger";
  return "info";
}

/** 热力图单元格。 */
export interface HeatCell {
  /** YYYY-MM-DD */
  date: string;
  /** 是否落在统计区间内（区间外的空格子只是占位） */
  inRange: boolean;
  hours: number | null;
  /** 0 = 无数据，1..4 = 由低到高 */
  level: number;
  onLeave: boolean;
  abnormal: boolean;
  /** 应当出勤但没有打卡记录 */
  missing: boolean;
  firstIn: number | null;
  lastOut: number | null;
  dutyUserIds: number[];
}

/** 一列 = 一周，固定 7 格（周一..周日）。 */
export interface HeatWeek {
  /** 周一日期 YYYY-MM-DD */
  start: string;
  cells: HeatCell[];
}

export const HEAT_LEGEND = [
  { level: 0, label: "无数据" },
  { level: 1, label: "低" },
  { level: 2, label: "中" },
  { level: 3, label: "高" },
  { level: 4, label: "满" }
] as const;

/** 请假记录（用于单日明细的请假栏）。 */
export interface LeaveRow {
  id?: number | null;
  userId?: number | null;
  leaveDate?: number[] | null;
  kind?: number | null;
  reason?: string | null;
}

/** 排行榜一行。字段名以后端为准，全部按可缺失处理。 */
export interface RankRow {
  rank?: number | null;
  userId?: number | null;
  nickname?: string | null;
  deptName?: string | null;
  totalHours?: number | null;
  weeksOk?: number | null;
  leaveDays?: number | null;
  anomalyCount?: number | null;
}

/** 排行榜接口整体返回。`rule` / `scope` 是服务端给的口径与可见范围。 */
export interface RankPayload {
  list?: RankRow[] | null;
  /** `ForayAttendanceRankRespVO` 用的是 items；两种都给解析器兜着。 */
  items?: RankRow[] | null;
  rule?: string | null;
  scope?: string | null;
}

/** 发票行，与 `ForayProcurementInvoiceRespVO` 对齐。 */
export interface InvoiceRow {
  id?: number | null;
  procurementId?: number | null;
  invoiceNo?: string | null;
  /** BigDecimal 序列化成字符串或数字 */
  amount?: number | string | null;
  issuedDate?: number[] | string | null;
  fileId?: number | null;
  remark?: string | null;
  createTime?: number | null;
}

/** 发票列表接口的壳：`ForayProcurementInvoiceListRespVO`。 */
export interface InvoiceListPayload {
  list?: InvoiceRow[] | null;
  totalAmount?: number | string | null;
  count?: number | null;
}

/** 成员最小信息（`GET /foray/member/list?deptIds=` 的返回形状未定）。 */
export interface MemberBrief {
  id: number;
  nickname?: string | null;
  deptId?: number | null;
}

function asFiniteNumber(input: unknown): number | null {
  return typeof input === "number" && Number.isFinite(input) ? input : null;
}

/** 兜一层：把接口返回的数组字段统一成数组（null / 非数组 → []）。 */
export function asArray<T>(input: unknown): T[] {
  return Array.isArray(input) ? (input as T[]) : [];
}

/** 热力图接口的一行（字段名未定稿，按常见写法兼容几种）。 */
export function normalizeHeatCell(raw: Record<string, unknown>): HeatCell | null {
  const date = typeof raw.date === "string" ? raw.date : typeof raw.day === "string" ? raw.day : "";
  if (!date) return null;
  const level = asFiniteNumber(raw.level);
  return {
    date,
    inRange: raw.inRange === undefined ? true : Boolean(raw.inRange),
    hours: asFiniteNumber(raw.hours),
    level: level === null ? 0 : Math.max(0, Math.min(4, Math.trunc(level))),
    onLeave: Boolean(raw.onLeave),
    abnormal: Boolean(raw.abnormal),
    missing: Boolean(raw.missing) || Boolean(raw.noPunch),
    firstIn: asFiniteNumber(raw.firstCheckInAt ?? raw.firstIn),
    lastOut: asFiniteNumber(raw.lastCheckOutAt ?? raw.lastOut),
    dutyUserIds: asArray<number>(raw.dutyUserIds).filter((id) => typeof id === "number")
  };
}

/** `[2026,9,1]` / "2026-09-01" / "2026-9-1" 统一成 `YYYY-MM-DD`；认不出返回空串。 */
export function dateKeyOf(input: unknown): string {
  if (Array.isArray(input) && input.length === 3) {
    const [year, month, day] = input.map(Number);
    if (!Number.isFinite(year) || !Number.isFinite(month) || !Number.isFinite(day)) return "";
    return `${year}-${String(month).padStart(2, "0")}-${String(day).padStart(2, "0")}`;
  }
  if (typeof input === "string") {
    const match = /^(\d{4})-(\d{1,2})-(\d{1,2})$/.exec(input.trim());
    if (!match) return "";
    return `${match[1]}-${String(Number(match[2])).padStart(2, "0")}-${String(Number(match[3])).padStart(2, "0")}`;
  }
  return "";
}

/** BigDecimal 字段可能是字符串也可能是数字；空串/缺省 → null。 */
export function hoursOf(input: unknown): number | null {
  if (typeof input === "number") return Number.isFinite(input) ? input : null;
  if (typeof input === "string" && input.trim() !== "") {
    const parsed = Number(input);
    return Number.isFinite(parsed) ? parsed : null;
  }
  return null;
}

/**
 * 热力图接口（`ForayAttendanceHeatmapRespVO`）整包 → 逐日格子。
 *
 * <p>`days[]` 的字段：date(LocalDate→三元数组) / hours(两位小数字符串) / ok / onLeave /
 * anomaly / closedSessions / openSessions / duty。没有 spans，时段要靠 `/attendance/my-week` 补，
 * 所以这里不假装有；`firstIn/lastOut` 留给调用方合并。
 */
export function normalizeHeatmapPayload(raw: unknown): HeatCell[] {
  if (!raw || typeof raw !== "object") return [];
  const days = asArray<Record<string, unknown>>((raw as Record<string, unknown>).days);
  return days
    .map((day) => {
      const date = dateKeyOf(day.date);
      if (!date) return null;
      const hours = hoursOf(day.hours);
      const closed = asFiniteNumber(day.closedSessions) ?? 0;
      const open = asFiniteNumber(day.openSessions) ?? 0;
      const onLeave = Boolean(day.onLeave);
      return {
        date,
        inRange: true,
        hours,
        level: 0,
        onLeave,
        abnormal: Boolean(day.anomaly ?? day.abnormal),
        missing: !onLeave && closed + open === 0,
        firstIn: null,
        lastOut: null,
        dutyUserIds: day.duty ? [] : []
      } as HeatCell;
    })
    .filter((cell): cell is HeatCell => cell !== null);
}

/** 排行榜一行归一化；接口字段名未定稿，兼容 totalHours/total 与 weeksOk/okWeeks。 */
export function normalizeRankRow(raw: Record<string, unknown>, index: number): RankRow {
  return {
    rank: asFiniteNumber(raw.rank) ?? index + 1,
    userId: asFiniteNumber(raw.userId ?? raw.id),
    nickname: typeof raw.nickname === "string" ? raw.nickname : typeof raw.name === "string" ? raw.name : null,
    deptName: typeof raw.deptName === "string" ? raw.deptName : null,
    totalHours: asFiniteNumber(raw.totalHours ?? raw.hours ?? raw.total),
    weeksOk: asFiniteNumber(raw.weeksOk ?? raw.okWeeks),
    leaveDays: asFiniteNumber(raw.leaveDays ?? raw.leaveCount),
    anomalyCount: asFiniteNumber(raw.anomalyCount ?? raw.abnormalCount ?? raw.anomalyDays)
  };
}

/** 把异常折成一行可读文案：后端 msg 原样透出，前端不重写话术。 */
export function errText(caught: unknown): string {
  if (caught instanceof Error && caught.message) {
    const message = caught.message;
    // 实测：写接口在权限不足时回的是 HTTP 200 + 空 body，`forayFetch` 会在 JSON.parse 炸掉。
    if (/Unexpected end of JSON input/i.test(message) || /JSON/i.test(message)) {
      return "服务端返回了空响应（通常是该账号没有这个操作的权限），请确认角色后再试。";
    }
    return message;
  }
  return String(caught ?? "请求失败");
}
