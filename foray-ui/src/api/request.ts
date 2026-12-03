/**
 * Axios 封装（对齐 yudao 后端约定）
 *
 * 请求：baseURL = /admin-api（前端→后端前缀，开发期由 vite proxy 转给 VITE_PROXY_TARGET）
 *   - Authorization: Bearer <token>
 *   - tenant-id: 1（后端 yudao.tenant.enable=false 时整类租户装配不加载，这个头被忽略；
 *     保留只为将来打开多租户时不用改调用方）
 * 响应：yudao 的 CommonResult { code, data, msg }
 *   - code === 0 → 解出 data
 *   - 未认证的实际形态：HTTP 200 + body { code: 401 }（见下方注释），
 *     此时清会话、回登录页（带 redirect）
 *   - 其它（含 code 401 以外的业务码、HTTP 5xx）→ 抛出统一错误（message 用后端 msg，
 *     页面自己决定 toast 还是内联；登录页直接展示 msg，不降级）
 *
 * 页面不许直接 import axios：统一走这里，才能保证头、错误、登录跳转只有一份实现。
 */
import axios, { type AxiosError, type AxiosRequestConfig, type AxiosResponse } from 'axios'
import { storageGet, STORAGE_KEYS } from '@/utils/storage'

export interface CommonResult<T> {
  code: number
  data: T
  msg: string
}

/** 统一错误：页面 catch 后读 message 即可 */
export class ApiError extends Error {
  readonly code: number | undefined
  readonly status: number | undefined

  constructor(message: string, code?: number, status?: number) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.status = status
  }
}

const BASE_URL = import.meta.env.VITE_API_BASE_URL || '/admin-api'
/** 单组织部署，租户恒为 1（backend.md §5）；租户功能的完整前端不在本次范围内 */
const TENANT_ID = '1'

let unauthorizedHandler: (() => void) | null = null

/** 由 main.ts 注入"401 时怎么办"（跳登录），避免 request.ts 反向依赖 router */
export function setUnauthorizedHandler(handler: () => void): void {
  unauthorizedHandler = handler
}

const service = axios.create({
  baseURL: BASE_URL,
  timeout: 15_000,
  headers: { 'Content-Type': 'application/json' },
})

service.interceptors.request.use((config) => {
  const token = storageGet<string>(STORAGE_KEYS.accessToken, '')
  if (token) config.headers.set('Authorization', `Bearer ${token}`)
  config.headers.set('tenant-id', TENANT_ID)
  return config
})

function handleUnauthorized() {
  unauthorizedHandler?.()
}

service.interceptors.response.use(
  (response: AxiosResponse<CommonResult<unknown>>) => {
    const body = response.data
    // 非 CommonResult（文件流 / 第三方接口）原样返回
    if (!body || typeof body !== 'object' || typeof body.code !== 'number') return response
    if (body.code === 0) {
      return { ...response, data: body.data }
    }
    // yudao 未认证走这里：HTTP 状态是 200，靠 body.code 区分
    if (body.code === 401) handleUnauthorized()
    // msg 为空时也要说清是哪类失败（尤其 5xx：后端 500 常常 body 为空）
    const status = response.status
    const fallback = status >= 500 ? `服务端出错（HTTP ${status}），稍后再试。` : '请求失败，稍后再试。'
    return Promise.reject(new ApiError(body.msg || fallback, body.code, status))
  },
  (error: AxiosError<CommonResult<unknown>>) => {
    const status = error.response?.status
    // HTTP 401 分支保留兜底，但 yudao 下不会触发：未认证是 HTTP 200 + body.code = 401（见上）
    if (status === 401) {
      handleUnauthorized()
      return Promise.reject(new ApiError('登录已过期，重新登录后继续。', 401, 401))
    }
    const msg =
      error.response?.data?.msg ||
      (status ? `请求失败（HTTP ${status}）` : '网络不通，检查后端是否已启动')
    return Promise.reject(new ApiError(msg, error.response?.data?.code, status))
  },
)

/** GET：返回已解包的数据（CommonResult.data 或原始 body） */
export async function get<T>(url: string, params?: Record<string, unknown>, config?: AxiosRequestConfig) {
  const res = await service.get<T>(url, { ...config, params })
  return res.data as T
}

export async function post<T>(url: string, data?: unknown, config?: AxiosRequestConfig) {
  const res = await service.post<T>(url, data, config)
  return res.data as T
}

export async function put<T>(url: string, data?: unknown, config?: AxiosRequestConfig) {
  const res = await service.put<T>(url, data, config)
  return res.data as T
}

export async function del<T>(url: string, params?: Record<string, unknown>, config?: AxiosRequestConfig) {
  const res = await service.delete<T>(url, { ...config, params })
  return res.data as T
}

export default service
