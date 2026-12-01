/** 卡片共用的小工具：时间戳/倒计时/状态归一。只做展示，不复制后端口径。 */
import { formatStamp } from "../../api/foray";

export type CardState = "loading" | "ready" | "empty" | "error";

/** 后端 LocalDateTime 序列化成毫秒；兼容字符串形式，坏值给破折号。 */
export function stamp(value: number | string | null | undefined): string {
  if (value === null || value === undefined || value === "") return "—";
  const millis = typeof value === "number" ? value : Number(value);
  return Number.isFinite(millis) ? formatStamp(millis) : String(value);
}

/** 距目标时间还有几天（负数=已过期）。只用于「还有 N 天」这类展示。 */
export function daysUntil(value: number | string | null | undefined, from = Date.now()): number | null {
  if (value === null || value === undefined || value === "") return null;
  const millis = typeof value === "number" ? value : Number(value);
  if (!Number.isFinite(millis)) return null;
  return Math.round((millis - from) / 86_400_000);
}

/** `<input type="datetime-local">` 与 yudao LocalDateTime 参数共用的本地时间串。 */
export function isoLocal(date: Date): string {
  const pad = (input: number) => String(input).padStart(2, "0");
  return (
    `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}` +
    `T${pad(date.getHours())}:${pad(date.getMinutes())}:00`
  );
}

/**
 * 卡片一次显示几行：跟着宽度档位走，缺省用该卡自己的默认值。
 * 上限 20 与后端列表页大小对齐，避免档位写坏时拉一整页。
 */
export function rowLimit(rows: number | undefined, fallback: number): number {
  const value = Number(rows);
  if (!Number.isFinite(value) || value < 1) return fallback;
  return Math.min(Math.floor(value), 20);
}

export function cardState(loading: boolean, error: string, hasContent: boolean): CardState {
  if (error) return "error";
  if (loading) return "loading";
  return hasContent ? "ready" : "empty";
}