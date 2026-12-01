/**
 * 标签（el-tag）的类型口径，全站唯一一份。
 *
 * 之前事项列表页、工作台、详情弹窗各写一遍同样的映射，改一处就漏一处。
 * 这里只做「状态/优先级 → Element Plus 的 type」这一件事，不碰文案：
 * 文案仍由 foray.ts 的 taskStatusText 提供，两边分别对应状态码与语义色。
 */
import type { TaskRow } from "../api/foray";

/** Element Plus el-tag 的 type 取值。 */
export type TagKind = "success" | "warning" | "danger" | "info" | "primary";

/**
 * 事项状态 → 标签色。
 *
 * 验收结论优先于执行状态：一旦有了验收结论（通过/退回/取消），列表上要看到的是
 * 「这件事验收得怎么样」，而不是「它现在还在不在做」。只有还没走验收时，
 * 才回落到执行状态（受阻最重、已完成次之、进行中再退一档）。
 */
export function statusTagType(row: TaskRow): TagKind {
  if (row.acceptResult === 1) return "success";
  if (row.acceptResult === 2) return "warning";
  if (row.acceptResult === 3) return "info";
  if (row.execStatus === 2) return "danger";
  if (row.execStatus === 3) return "success";
  if (row.execStatus === 1) return "primary";
  return "info";
}

/** 优先级归一：后端可能回空、回未知值，一律按 P2 展示，避免空标签。 */
export function priorityOf(row: Pick<TaskRow, "priority">): string {
  return ["P0", "P1", "P2", "P3"].includes(row.priority) ? row.priority : "P2";
}

/** 优先级 → 标签色：P0 最重，P3 最轻（与事项列表页、工作台同源）。 */
export function priorityTagType(priority: string): TagKind {
  if (priority === "P0") return "danger";
  if (priority === "P1") return "warning";
  if (priority === "P2") return "primary";
  return "info";
}