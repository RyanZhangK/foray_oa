/**
 * 真实的 /admin-api 调用（用于 oracle：与 UI 同一会话、同一数据源）。
 * 只读查询为主；登录用 UI 账号走真实接口，失败当环境错误抛出。
 */
export class ApiError extends Error {
  constructor(message, { status = 0, code, url = '' } = {}) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.url = url
  }
}

export function createApiClient({ baseUrl, timeoutMs = 20000 } = {}) {
  const base = String(baseUrl || '').replace(/\/+$/, '')

  async function request(method, path, { token, params, body } = {}) {
    const url = new URL(`${base}${path}`)
    if (params) {
      for (const [key, value] of Object.entries(params)) {
        if (value === undefined || value === null || value === '') continue
        if (Array.isArray(value)) {
          for (const item of value) url.searchParams.append(key, String(item))
        } else {
          url.searchParams.set(key, String(value))
        }
      }
    }
    const headers = { Accept: 'application/json', 'tenant-id': '1' }
    if (token) headers.Authorization = `Bearer ${token}`
    if (body !== undefined) headers['Content-Type'] = 'application/json'
    const controller = new AbortController()
    const timer = setTimeout(() => controller.abort(), timeoutMs)
    let response
    try {
      response = await fetch(url, {
        method,
        headers,
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: controller.signal,
        redirect: 'error',
      })
      if (response.status >= 300 && response.status < 400) throw new Error('redirect')
    } catch {
      throw new ApiError(`${method} ${path} 网络失败或禁止的重定向`, { url: String(url) })
    } finally {
      clearTimeout(timer)
    }
    /*
     * 只保留脱敏的响应元数据：HTTP status、content-type、字节长度、业务码。
     * 不返回也不落盘原始 body / token；空体时 length=0、code=undefined，调用方可据此断言。
     */
    const contentType = response.headers.get('content-type') || ''
    let text = null
    let length = null
    let payload = null
    try {
      text = await response.text()
      length = typeof Buffer !== 'undefined' ? Buffer.byteLength(text, 'utf8') : new TextEncoder().encode(text).length
      payload = text ? JSON.parse(text) : null
    } catch {
      payload = null
    }
    const code = typeof payload?.code === 'number' ? payload.code : undefined
    const ok = response.ok && code === 0
    return {
      ok,
      status: response.status,
      contentType,
      length,
      code,
      msg: payload?.msg || '',
      data: payload?.data,
      url: String(url),
    }
  }

  return {
    /** 真实登录：返回 accessToken（写进 UI 的同一份 token 由登录页完成） */
    async login(username, password) {
      const res = await request('POST', '/system/auth/login', {
        body: { username, password },
      })
      if (!res.ok || !res.data?.accessToken) {
        throw new ApiError(`登录取 token 失败（${username}）：${res.msg || `HTTP ${res.status}`}`, {
          status: res.status,
          code: res.code,
          url: res.url,
        })
      }
      return res.data.accessToken
    },
    get(path, token, params) {
      return request('GET', path, { token, params })
    },
    /** GET 并返回 data；业务失败抛错（由调用方决定是「403 预期」还是断言失败） */
    async getData(path, token, params) {
      const res = await request('GET', path, { token, params })
      if (!res.ok) {
        throw new ApiError(`${path} 失败（HTTP ${res.status}${res.code !== undefined ? `, code ${res.code}` : ''}）：${res.msg || '无 msg'}`, {
          status: res.status,
          code: res.code,
          url: res.url,
        })
      }
      return res.data
    },
    post(path, token, body) {
      return request('POST', path, { token, body })
    },
  }
}
