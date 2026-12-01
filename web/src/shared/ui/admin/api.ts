/**
 * 设置页与管理中心的接口层：拼地址、拆信封、把失败翻译成「缺接口 / 无权 / 其它」。
 *
 * 为什么不直接用 foray.ts 的 forayGet/forayPost：
 * 1. 那一层只认 `/admin-api/foray/**`（前缀写死在 shared/element/theme.ts 的 forayApi 里），
 *    而账号资料与密码改的是 yudao 原生 `/admin-api/system/**`；
 * 2. 它没有 PUT 封装，而本页几乎全是 PUT（改资料、改密、存偏好）。
 * 这里补的正是这两个缺口，页面组件里仍然不出现裸路径。
 *
 * 「缺接口」必须能和「无权」「密码错」区分开：三者在界面上的形态完全不同
 * （待接入说明 / 无权空态 / 字段旁报错），混成一个红条就会把后端未完成的
 * 功能说成用户自己的操作失误。
 */
import { getToken } from "../../element/session";
import { forayFetch } from "../../element/theme";

/** yudao 原生 system 模块前缀。本文件是唯一拼它的地方。 */
const SYSTEM_BASE = "/admin-api/system";

/** 失败分类：页面据此决定形态，而不是一律当错误处理。 */
export type ApiFailureKind = "pending" | "denied" | "expired" | "other";

export interface ApiFailure {
  kind: ApiFailureKind;
  /** 后端业务码；HTTP 层失败（响应不是 JSON）时为 HTTP 状态码 */
  code: number | null;
  /** 后端 msg 原文，已剥掉 `[code]` 前缀 */
  message: string;
}

/** forayFetch 用 `[code] msg` 表达失败；这里把这两段拆回来。 */
export function failureOf(error: unknown): ApiFailure {
  const raw = error instanceof Error ? error.message : String(error);
  const matched = /^\[(-?\d+)\]\s*([\s\S]*)$/.exec(raw);
  const code = matched ? Number(matched[1]) : null;
  const message = (matched ? matched[2] : raw).trim();
  // 404/405 与「请求地址不存在」都表示后端还没有这个端点 —— 这是「待接入」，不是报错。
  if (code === 404 || code === 405 || message.includes("请求地址不存在")) {
    return { kind: "pending", code, message: message || "接口尚未提供" };
  }
  if (code === 401) return { kind: "expired", code, message: message || "登录状态已失效" };
  if (code === 403) return { kind: "denied", code, message: message || "当前角色没有这个权限" };
  return { kind: "other", code, message: message || "请求失败" };
}

/** 失败是否等于「后端还没做这个接口」。 */
export function isPending(error: unknown): boolean {
  return failureOf(error).kind === "pending";
}

/** 后端 msg 原文（不含业务码），给字段旁 inline 提示用。 */
export function messageOf(error: unknown): string {
  return failureOf(error).message;
}

/** yudao 统一信封：{code,msg,data}；非 0 抛 `[code] msg`。 */
async function systemFetch<T>(path: string, init: RequestInit = {}): Promise<T> {
  const token = getToken();
  const headers: Record<string, string> = {
    "Content-Type": "application/json",
    "tenant-id": "1",
    ...(init.headers as Record<string, string> | undefined),
  };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }
  const response = await fetch(`${SYSTEM_BASE}${path}`, { ...init, headers });
  let body: { code: number; msg: string; data: T };
  try {
    body = (await response.json()) as { code: number; msg: string; data: T };
  } catch {
    // 网关 502 / 后端崩了会回 HTML：这里不能假装是业务错误，直接带 HTTP 码抛出。
    throw new Error(`[${response.status}] 服务返回了非 JSON 响应（HTTP ${response.status}）`);
  }
  if (body.code !== 0) {
    throw new Error(`[${body.code}] ${body.msg}`);
  }
  return body.data;
}

function systemGet<T>(path: string): Promise<T> {
  return systemFetch<T>(path);
}

function systemPut<T>(path: string, body?: unknown): Promise<T> {
  return systemFetch<T>(path, {
    method: "PUT",
    body: body === undefined ? undefined : JSON.stringify(body),
  });
}

/** foray 侧的 PUT：前缀与鉴权沿用 forayFetch，只是补上 method。 */
export function forayPut<T>(path: string, body?: unknown): Promise<T> {
  return forayFetch<T>(path, {
    method: "PUT",
    body: body === undefined ? undefined : JSON.stringify(body),
  });
}

/* -------------------------------------------------------------------------- */
/* 账号资料                                                                    */
/* -------------------------------------------------------------------------- */

/** `GET /system/user/profile/get` 的 data：只列本页真正会用到/展示的字段。 */
export interface UserProfile {
  id: number;
  username: string;
  nickname?: string | null;
  email?: string | null;
  mobile?: string | null;
  /** 0 未知 / 1 男 / 2 女（yudao SystemUserSexEnum） */
  sex?: number | null;
  avatar?: string | null;
  loginIp?: string | null;
  /** 毫秒时间戳（LocalDateTime 已按上海时区转毫秒） */
  loginDate?: number | null;
  createTime?: number | null;
  roles?: Array<{ id: number; name: string }> | null;
  dept?: { id: number; name: string } | null;
}

export const SEX_OPTIONS: Array<{ value: number; label: string }> = [
  { value: 0, label: "未设置" },
  { value: 1, label: "男" },
  { value: 2, label: "女" },
];

export function sexText(value: number | null | undefined): string {
  return SEX_OPTIONS.find((item) => item.value === value)?.label ?? "未设置";
}

/**
 * 本人资料。为什么不用 `/system/user/get`：后者要 `system:user:query` 权限，
 * 普通队员调用会 403 —— 设置页一旦这样接，队员就看不到自己的手机号。
 */
export function fetchProfile(): Promise<UserProfile> {
  return systemGet<UserProfile>("/user/profile/get");
}

/** 改资料：后端只接受这几个字段，传 username/roles 会被忽略，所以这里也不拼。 */
export interface ProfileUpdateReq {
  nickname: string;
  mobile?: string;
  email?: string;
  sex?: number;
  avatar?: string;
}

export function updateProfile(body: ProfileUpdateReq): Promise<boolean> {
  return systemPut<boolean>("/user/profile/update", body);
}

/** 改密码：后端拿 oldPassword 比对，成功后不吊销当前令牌。 */
export function updatePassword(body: { oldPassword: string; newPassword: string }): Promise<boolean> {
  return systemPut<boolean>("/user/profile/update-password", body);
}

/* -------------------------------------------------------------------------- */
/* 个性化偏好                                                                  */
/* -------------------------------------------------------------------------- */

/** 偏好口径。服务端接口未接通时，这份结构原样落到 localStorage 的同名键里。 */
export interface PreferencePayload {
  theme: string;
  density: string;
  motion: string;
  noticePrefs: Record<string, boolean>;
}

export const PREFERENCE_STORAGE_KEY = "foray.preference";

/** 读偏好。失败不抛：调用方统一按 `{ payload, source }` 处理降级。 */
export async function readPreference(fallback: PreferencePayload): Promise<{
  payload: PreferencePayload;
  source: "server" | "local";
}> {
  try {
    const remote = await forayFetch<Partial<PreferencePayload> | null>("/preference");
    return { payload: { ...fallback, ...(remote ?? {}) }, source: "server" };
  } catch {
    return { payload: readLocalPreference(fallback), source: "local" };
  }
}

/** 存偏好。返回实际落到了哪里 —— 界面必须照这个说，不能一律说「已保存」。 */
export async function writePreference(payload: PreferencePayload): Promise<"server" | "local"> {
  try {
    await forayPut<unknown>("/preference", payload);
    writeLocalPreference(payload);
    return "server";
  } catch {
    writeLocalPreference(payload);
    return "local";
  }
}

export function readLocalPreference(fallback: PreferencePayload): PreferencePayload {
  const raw = localStorage.getItem(PREFERENCE_STORAGE_KEY);
  if (!raw) return { ...fallback };
  try {
    const parsed = JSON.parse(raw) as Partial<PreferencePayload>;
    return { ...fallback, ...parsed, noticePrefs: { ...fallback.noticePrefs, ...(parsed.noticePrefs ?? {}) } };
  } catch {
    // 存储被手工改坏：丢掉这一份，用默认值，不要让设置页白屏。
    localStorage.removeItem(PREFERENCE_STORAGE_KEY);
    return { ...fallback };
  }
}

export function writeLocalPreference(payload: PreferencePayload): void {
  localStorage.setItem(PREFERENCE_STORAGE_KEY, JSON.stringify(payload));
}

/* -------------------------------------------------------------------------- */
/* 管理中心：组口径                                                             */
/* -------------------------------------------------------------------------- */

/** `GET /foray/me/depts` 的 data：组名（中文）→ system_dept.id，只含可见组。 */
export type MyDeptIds = Record<string, number>;

export function fetchMyDeptIds(): Promise<MyDeptIds> {
  return forayFetch<MyDeptIds>("/me/depts");
}

/** `GET /foray/member/list?deptIds=` 的行。接口未接通时拿不到，故字段全部可选。 */
export interface MemberRow {
  userId?: number | null;
  username?: string | null;
  nickname?: string | null;
  deptName?: string | null;
  role?: string | null;
  status?: number | null;
  lastLoginAt?: number | null;
}

export const MEMBER_STATUS_TEXT: Record<number, string> = {
  0: "开启",
  1: "停用",
};

/** 组内成员。deptIds 为空表示「全部可见组」——由后端按调用者的数据权限兜底。 */
export function fetchMemberList(deptIds: number[]): Promise<MemberRow[]> {
  const query = deptIds.length > 0 ? `?deptIds=${deptIds.join(",")}` : "";
  return forayFetch<MemberRow[]>(`/member/list${query}`);
}

/* -------------------------------------------------------------------------- */
/* 「待接入」区块的接口说明书                                                   */
/* -------------------------------------------------------------------------- */

/**
 * 一条缺失接口的说明。界面上每个「待接入」块都必须能回答三件事：
 * 缺的是哪个接口、它打算干什么、接通后这一块会变成什么样子。
 */
export interface PendingApi {
  method: "GET" | "POST" | "PUT" | "DELETE";
  /** 完整路径（含 /admin-api 前缀），便于后端同学直接对照 */
  path: string;
  /** 入参 / 查询参数（一句话，写清必填与语义） */
  params?: string;
  /** 语义：这个接口要解决什么问题，调用方与数据来源是什么 */
  semantics: string;
  /** 权限码或前置条件（没有就省略，不要写一个猜测的权限码） */
  permission?: string;
}