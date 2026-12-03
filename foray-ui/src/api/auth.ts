/**
 * 鉴权接口（复用具下 yudao system 模块）
 *
 *   POST /system/auth/login          { username, password, tenantName?, captchaVerification? }
 *                                    → { accessToken, refreshToken, expiresTime, userId }
 *   POST /system/auth/refresh-token  { refreshToken } → 同上
 *   POST /system/auth/logout
 *   GET  /system/auth/get-permission-info → { user, roles, permissions, menus }
 *
 * backend.md：单组织、租户常量 1、账号密码登录；"退休"账号仍可登录，只可读本人数据 ——
 * 退休态的展示交给后端返回的账号状态，前端只负责把 state 原样带出去。
 */
import { get, post } from './request'

export interface AuthLoginVO {
  username: string
  password: string
  captchaVerification?: string
}

export interface AuthTokenVO {
  userId: number
  accessToken: string
  refreshToken: string
  expiresTime: number
}

export interface PermissionInfoUserVO {
  id: number
  nickname: string
  deptId?: number
  deptName?: string
  avatar?: string
  /** 账号态：退体账号带 retired 标记（后端契约见 backend.md §3） */
  status?: number
}

export interface PermissionInfoVO {
  user: PermissionInfoUserVO
  roles: string[]
  permissions: string[]
  menus: unknown[]
}

export function loginApi(data: AuthLoginVO) {
  return post<AuthTokenVO>('/system/auth/login', data)
}

export function refreshTokenApi(refreshToken: string) {
  return post<AuthTokenVO>('/system/auth/refresh-token', { refreshToken })
}

export function logoutApi() {
  return post<boolean>('/system/auth/logout')
}

export function getPermissionInfoApi() {
  return get<PermissionInfoVO>('/system/auth/get-permission-info')
}
