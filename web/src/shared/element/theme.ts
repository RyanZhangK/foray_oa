/**
 * Element Plus 接入的唯一入口。
 *
 * 为什么集中在这里：
 * 1. 主题层（element/index.css）必须在 Element 自己的基础样式之后加载，
 *    否则我们写的 --el-* 变量会被组件库内置的 :root 覆盖掉 —— 这是白标最常见的翻车点；
 * 2. 后端契约（/admin-api/foray/**）只在这一处拼，页面组件里不出现裸路径，
 *    接口前缀变了只改这里。
 *
 * 样式顺序由 web/src/shared/styles/index.css 保证：element 层排在最后。
 */
import ElementPlus from "element-plus";
import "element-plus/dist/index.css";
import "element-plus/theme-chalk/dark/css-vars.css";
import { App } from "vue";

/** 后端 foray 端点的公共前缀。 */
export const FORAY_API_BASE = "/admin-api/foray";

/** 拼一个 foray 接口地址。 */
export function forayApi(path: string): string {
  return `${FORAY_API_BASE}${path.startsWith("/") ? path : `/${path}`}`;
}

/** 带登录态的 fetch：自动附上 Authorization 与 tenant-id。 */
export async function forayFetch<T>(path: string, init: RequestInit = {}): Promise<T> {
  const token = localStorage.getItem("foray.accessToken") ?? "";
  const headers: Record<string, string> = {
    "Content-Type": "application/json",
    "tenant-id": "1",
    ...(init.headers as Record<string, string> | undefined),
  };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }
  const response = await fetch(forayApi(path), { ...init, headers });
  const body = (await response.json()) as { code: number; msg: string; data: T };
  if (body.code !== 0) {
    throw new Error(`[${body.code}] ${body.msg}`);
  }
  return body.data;
}

/** 注册 Element Plus（全局组件 + 中文文案由浏览器 locale 决定，这里不做 i18n 层）。 */
export function setupElementPlus(app: App): void {
  app.use(ElementPlus);
}