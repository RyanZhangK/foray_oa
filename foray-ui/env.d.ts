/// <reference types="vite/client" />

declare module '*.vue' {
  import type { DefineComponent } from 'vue'
  const component: DefineComponent<object, object, unknown>
  export default component
}

interface ImportMetaEnv {
  /** API 前缀，默认 /admin-api（开发期由 vite proxy 转给后端） */
  readonly VITE_API_BASE_URL?: string
  /** 'true' 时才进演示数据（src/mock/index.ts 的 USE_MOCK）；其它值/缺省都是真实接口 */
  readonly VITE_USE_MOCK?: string
  /** 开发期 proxy 目标（vite.config.ts 用 process.env 读，不经过 import.meta.env） */
  readonly VITE_PROXY_TARGET?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}