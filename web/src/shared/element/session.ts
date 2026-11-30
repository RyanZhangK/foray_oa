/**
 * 登录态：把 yudao 原生登录接口的令牌存进 localStorage，供 forayFetch 使用。
 *
 * 为什么单独一个文件：
 * 1. 令牌的读写必须只有一个来源。之前 forayFetch 从 localStorage 取
 *    `foray.accessToken`，但全工程没有任何地方写入它——页面一律 401，
 *    而且报错是「账号未登录」，看起来像后端问题。
 * 2. 登出要能一次清干净（令牌 + 用户信息），否则换人会看到上一个人的数据。
 *
 * 不用 Element 的存储键（yudao 官方前端用 ACCESS_TOKEN 等）的原因是本工程
 * 是白标门户，不与官方前端共用浏览器存储，避免两套前端在同一域下互相踩。
 */

const TOKEN_KEY = "foray.accessToken";
const USER_KEY = "foray.user";

/** 登录接口的公共前缀（yudao 原生 system 模块，不在 /foray 下）。 */
const LOGIN_PATH = "/admin-api/system/auth/login";

/** 当前登录用户（够页头显示用，不做权限判断——权限一律由后端裁决）。 */
export interface LoginUser {
  userId: number;
  nickname?: string;
  username?: string;
}

export function getToken(): string {
  return localStorage.getItem(TOKEN_KEY) ?? "";
}

export function getLoginUser(): LoginUser | null {
  const raw = localStorage.getItem(USER_KEY);
  if (!raw) return null;
  try {
    return JSON.parse(raw) as LoginUser;
  } catch {
    // 存储被手工改坏时不要让整个应用白屏，清掉重新登录即可
    localStorage.removeItem(USER_KEY);
    return null;
  }
}

export function clearSession(): void {
  localStorage.removeItem(TOKEN_KEY);
  localStorage.removeItem(USER_KEY);
}

/**
 * 登录。失败时抛出的 Error 里带后端原始 msg（例如「登录失败，账号密码不正确」），
 * 页面直接展示这句话，不再自己编一套错误文案。
 */
export async function login(username: string, password: string): Promise<LoginUser> {
  const response = await fetch(LOGIN_PATH, {
    method: "POST",
    headers: { "Content-Type": "application/json", "tenant-id": "1" },
    body: JSON.stringify({ username, password }),
  });
  const body = (await response.json()) as {
    code: number;
    msg: string;
    data?: { userId: number; accessToken: string };
  };
  if (body.code !== 0 || !body.data) {
    throw new Error(body.msg || `登录失败（HTTP ${response.status}）`);
  }
  localStorage.setItem(TOKEN_KEY, body.data.accessToken);
  const user: LoginUser = { userId: body.data.userId, username };
  localStorage.setItem(USER_KEY, JSON.stringify(user));
  return user;
}

/** 补齐昵称：登录响应只有 userId，页头想显示中文名就得再查一次。 */
export async function loadProfile(): Promise<LoginUser | null> {
  const token = getToken();
  if (!token) return null;
  // 用「本人资料」接口而不是 /system/user/get：后者要 system:user:query 权限，
  // 普通队员调用会 403，页头就会退化成只显示登录名。
  const response = await fetch("/admin-api/system/user/profile/get", {
    headers: { Authorization: `Bearer ${token}`, "tenant-id": "1" },
  });
  const body = (await response.json()) as {
    code: number;
    data?: { id: number; nickname?: string; username?: string };
  };
  if (body.code !== 0 || !body.data) return getLoginUser();
  const user: LoginUser = {
    userId: body.data.id,
    nickname: body.data.nickname,
    username: body.data.username,
  };
  localStorage.setItem(USER_KEY, JSON.stringify(user));
  return user;
}