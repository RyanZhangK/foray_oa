/**
 * 当前登录用户（Pinia）
 *
 * 只存"渲染需要的那几样"：id / 昵称 / 部门 / 角色 / 权限码 / 账号态。
 * token 由 request.ts 直接从 localStorage 读；这里只用一个响应式 ref 镜像"有没有 token"，
 * 供 isLoggedIn / 路由守卫跟着登录、登出即时变化（localStorage 本身不是响应式的）。
 */
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { getPermissionInfoApi, loginApi, logoutApi, type PermissionInfoUserVO } from '@/api/auth'
import { getDeptSimpleListApi } from '@/api/dept'
import { storageGet, storageRemove, storageSet, storageClearApp, STORAGE_KEYS } from '@/utils/storage'

export interface CurrentUser {
  id: number
  nickname: string
  deptId?: number
  deptName?: string
  avatar?: string
  /** 账号态：退休账号仍可登录，只可读本人数据（backend.md §3） */
  retired?: boolean
}

interface StoredUser extends CurrentUser {
  roles: string[]
  permissions: string[]
}

export const useUserStore = defineStore('user', () => {
  const stored = storageGet<StoredUser | null>(STORAGE_KEYS.user, null)

  /** token 的响应式镜像：初值来自 localStorage，登录成功后由 syncToken() 刷新 */
  const hasToken = ref(Boolean(storageGet<string>(STORAGE_KEYS.accessToken, '')))
  const user = ref<CurrentUser | null>(stored ? pickCurrentUser(stored) : null)
  const roles = ref<string[]>(stored?.roles ?? [])
  const permissions = ref<string[]>(normalizePermissions(stored?.permissions))
  const loading = ref(false)

  const isLoggedIn = computed(() => hasToken.value)
  const isRetired = computed(() => Boolean(user.value?.retired))
  const displayName = computed(() => user.value?.nickname || '未登录')

  /** 后端权限码数组可能带空串（空权限菜单会产生 ""）：过滤掉，hasPermission 的语义不变 */
  function normalizePermissions(codes: string[] | undefined): string[] {
    return (codes ?? []).filter((code) => code.length > 0)
  }

  function pickCurrentUser(u: PermissionInfoUserVO | StoredUser): CurrentUser {
    const status = 'status' in u ? u.status : undefined
    return {
      id: u.id,
      nickname: u.nickname,
      deptId: u.deptId,
      deptName: u.deptName,
      avatar: u.avatar,
      // 后端以 status 表达账号态；退休态标记随鉴权方案（Phase 5）落地，这里只透传
      retired: 'retired' in u ? Boolean(u.retired) : status === 4,
    }
  }

  function persist() {
    if (!user.value) {
      storageRemove(STORAGE_KEYS.user)
      return
    }
    storageSet(STORAGE_KEYS.user, {
      ...user.value,
      roles: roles.value,
      permissions: permissions.value,
    } satisfies StoredUser)
  }

  /** 登录 / 登出 / 清会话后同步 token 镜像（request.ts 的 401 处理走 clearSession，同样覆盖） */
  function syncToken() {
    hasToken.value = Boolean(storageGet<string>(STORAGE_KEYS.accessToken, ''))
  }

  function hasPermission(code: string): boolean {
    return (
      permissions.value.length === 0 ||
      permissions.value.includes(code) ||
      roles.value.includes('super_admin')
    )
  }

  /** 账号密码登录：成功后立即拉权限信息，保证首屏侧栏/按钮权限就位 */
  async function login(username: string, password: string) {
    loading.value = true
    try {
      const token = await loginApi({ username, password })
      storageSet(STORAGE_KEYS.accessToken, token.accessToken)
      storageSet(STORAGE_KEYS.refreshToken, token.refreshToken)
      syncToken()
      try {
        await fetchInfo()
      } catch (error) {
        // 拿不到权限信息就不算登录成功：清掉刚写的 token，让登录页显示原因
        clearSession()
        throw error
      }
    } finally {
      loading.value = false
    }
  }

  async function fetchInfo() {
    const info = await getPermissionInfoApi()
    user.value = pickCurrentUser(info.user)
    // yudao 的 get-permission-info 只回 deptId，没有 deptName（后端 VO 就这么定的），
    // 侧栏要显示「研发部门」就得自己补一次。这条查询失败不该阻断登录，
    // 拿不到就让它显示「未分配部门」，比整个登录失败有用。
    if (user.value && !user.value.deptName && user.value.deptId) {
      try {
        const depts = await getDeptSimpleListApi()
        user.value = { ...user.value, deptName: depts.find((d) => d.id === user.value?.deptId)?.name }
      } catch {
        // 忽略：部门名只是展示信息
      }
    }
    roles.value = info.roles ?? []
    permissions.value = normalizePermissions(info.permissions)
    persist()
  }

  /** 本地清会话（401 或退出时调用；失败也不抛） */
  function clearSession() {
    storageClearApp()
    syncToken()
    user.value = null
    roles.value = []
    permissions.value = []
  }

  async function logout() {
    try {
      await logoutApi()
    } catch {
      // 后端不可达也允许本地退出
    } finally {
      clearSession()
    }
  }

  return {
    user,
    roles,
    permissions,
    loading,
    hasToken,
    isLoggedIn,
    isRetired,
    displayName,
    hasPermission,
    login,
    fetchInfo,
    clearSession,
    logout,
  }
})
