/**
 * 布局持久化：账号偏好优先，本机缓存兜底，最后用角色默认。
 *
 * 约定（页面与抽屉的文案都以此为准）：
 * - 只要 PUT /foray/preference 成功，source 就是 server，UI 才能说「已同步到账号」；
 * - 失败一律写 localStorage["foray.workbenchLayout"]，UI 只说「本机」；
 * - 重校验（角色/权限变化）只删不加：新授权的卡进候选目录，不自动插进布局。
 */
import { forayFetch } from "../../element/theme";
import { forayGet } from "../../api/foray";
import { CARDS, CARD_MAP, DEFAULT_ORDER } from "./cards";
import { canSee } from "./permissions";
import { isCardSize } from "./types";
import type { CardSize, LayoutEntry, LayoutSource, Role, WorkbenchAccess } from "./types";

/** 与 01-product.md 约定的本机键名一致，方便灰度和排障时直接看。 */
const STORAGE_KEY = "foray.workbenchLayout";
/** v1 只有 id + visible；v2 起多一个宽度档位。读 v1 时档位回落到卡片默认值。 */
const LAYOUT_VERSION = 2;

interface StoredEntry {
  id: string;
  visible: boolean;
  size?: string;
}

interface StoredLayout {
  version?: number;
  cards?: StoredEntry[];
}

export function serializeLayout(entries: LayoutEntry[]): string {
  const payload: StoredLayout = {
    version: LAYOUT_VERSION,
    cards: entries.map((entry) => ({ id: entry.id, visible: entry.visible, size: entry.size })),
  };
  return JSON.stringify(payload);
}

/** 档位缺失或不认识时用卡片默认值，绝不让坏数据把整份布局丢掉。 */
function sizeOf(id: string, raw: unknown): CardSize {
  if (isCardSize(raw)) return raw;
  return CARD_MAP[id]?.size ?? "md";
}

/** 解析历史布局：未知 id 丢弃、重复 id 只留第一次出现，坏数据不抛错。 */
export function parseLayout(raw: string | null | undefined, knownIds: Set<string>): LayoutEntry[] | null {
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw) as unknown;
    const list: unknown[] | null = Array.isArray(parsed)
      ? parsed
      : Array.isArray((parsed as StoredLayout | null)?.cards)
        ? ((parsed as StoredLayout).cards as unknown[])
        : null;
    if (!list) return null;
    const seen = new Set<string>();
    const entries: LayoutEntry[] = [];
    for (const item of list) {
      const id = typeof item === "string" ? item : (item as Partial<StoredEntry> | null)?.id;
      const visible = typeof item === "string" ? true : (item as Partial<StoredEntry> | null)?.visible !== false;
      if (typeof id !== "string" || !knownIds.has(id) || seen.has(id)) continue;
      seen.add(id);
      const size = typeof item === "string" ? undefined : (item as Partial<StoredEntry> | null)?.size;
      entries.push({ id, visible, size: sizeOf(id, size) });
    }
    return entries.length > 0 ? entries : null;
  } catch {
    return null;
  }
}

/** 角色默认布局：按 DEFAULT_ORDER 取本角色可见的卡，其余可见卡按目录顺序补齐。 */
export function defaultLayout(role: Role, access: WorkbenchAccess): LayoutEntry[] {
  const order = DEFAULT_ORDER[role] ?? DEFAULT_ORDER.member;
  const visible = new Set(CARDS.filter((card) => canSee(card, access)).map((card) => card.id));
  const entries: LayoutEntry[] = [];
  for (const id of order) {
    if (visible.has(id) && !entries.some((entry) => entry.id === id)) {
      entries.push({ id, visible: true, size: CARD_MAP[id]?.size ?? "md" });
    }
  }
  for (const card of CARDS) {
    if (visible.has(card.id) && !entries.some((entry) => entry.id === card.id)) {
      entries.push({ id: card.id, visible: true, size: card.size });
    }
  }
  return entries;
}

/** 重新校验：移除已失权的卡（含隐藏项），保留其余顺序，绝不自动插入新卡。 */
export function revalidateLayout(
  entries: LayoutEntry[],
  access: WorkbenchAccess,
): { entries: LayoutEntry[]; dropped: string[] } {
  const kept: LayoutEntry[] = [];
  const dropped: string[] = [];
  for (const entry of entries) {
    const meta = CARD_MAP[entry.id];
    if (meta && canSee(meta, access)) {
      kept.push({ id: entry.id, visible: entry.visible, size: entry.size });
    } else {
      dropped.push(entry.id);
    }
  }
  return { entries: kept, dropped };
}

/** 后端可能返回字符串、对象或整份偏好记录，这里只做「取出布局串」。 */
function extractLayoutString(payload: unknown): string | null {
  if (typeof payload === "string") return payload;
  if (!payload || typeof payload !== "object") return null;
  const record = payload as Record<string, unknown>;
  for (const key of ["workbenchLayout", "layout", "workbench"]) {
    const value = record[key];
    if (typeof value === "string") return value;
    if (value && typeof value === "object") return JSON.stringify(value);
  }
  return null;
}

async function readServerLayout(knownIds: Set<string>): Promise<LayoutEntry[] | null> {
  try {
    const payload = await forayGet<unknown>("/preference");
    return parseLayout(extractLayoutString(payload), knownIds);
  } catch {
    // 接口尚未接通（当前 404）或读取失败：都不算错误，静默降级。
    return null;
  }
}

export function knownCardIds(): Set<string> {
  return new Set(CARDS.map((card) => card.id));
}

export async function loadLayout(
  access: WorkbenchAccess,
  knownIds: Set<string> = knownCardIds(),
): Promise<{ entries: LayoutEntry[]; source: LayoutSource }> {
  const server = await readServerLayout(knownIds);
  if (server) return { entries: revalidateLayout(server, access).entries, source: "server" };
  const local = parseLayout(localStorage.getItem(STORAGE_KEY), knownIds);
  if (local) return { entries: revalidateLayout(local, access).entries, source: "local" };
  return { entries: defaultLayout(access.role, access), source: "default" };
}

/** 写布局：先落本机，再尝试账号；返回值只描述「账号那一步成没成」。 */
export async function saveLayout(entries: LayoutEntry[]): Promise<{ synced: boolean; savedAt: number }> {
  const raw = serializeLayout(entries);
  localStorage.setItem(STORAGE_KEY, raw);
  try {
    await forayFetch<unknown>("/preference", {
      method: "PUT",
      body: JSON.stringify({ workbenchLayout: raw }),
    });
    return { synced: true, savedAt: Date.now() };
  } catch {
    return { synced: false, savedAt: Date.now() };
  }
}