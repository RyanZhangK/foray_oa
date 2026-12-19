/**
 * 零依赖的本地假后端（仅交互测试使用，不连真实 DB / BPM / 服务）。
 *
 * Vite 开发服务器的 /admin-api 代理指向这里。每个用例自己注册路由，并在请求
 * 记录里断言"页面到底发了什么"——真实接口路径、参数形状、重复点击是否重发、
 * 失败后重试是否沿用同一 clientRequestId / requestKey 等。
 *
 * 路由处理函数签名：handler({ method, path, query, rawQuery, body, headers })
 * 返回值：
 *   - { data }                              → HTTP 200 + { code: 0, data, msg: '' }
 *   - { error: { code?, msg?, status? } }   → 业务错误（默认 HTTP 200 + code，可指定 status）
 *   - { raw, contentType?, status? }        → 原样返回（文件下载等）
 *   - { hold: Promise }                     → 等 hold 完成后再按上面的规则返回（并发/乱序场景）
 *   - Promise<上述任一种>                   → 支持异步
 */
import { createServer } from 'node:http'

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

function sendJson(res, status, payload) {
  const text = JSON.stringify(payload)
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(text),
    'Cache-Control': 'no-store',
  })
  res.end(text)
}

async function settle(result) {
  let value = await result
  if (value && value.hold) {
    await value.hold
    value = { ...value, hold: undefined }
  }
  return value
}

function respond(res, value) {
  if (value && value.raw !== undefined) {
    const status = value.status ?? 200
    const text = typeof value.raw === 'string' || Buffer.isBuffer(value.raw) ? value.raw : String(value.raw)
    res.writeHead(status, {
      'Content-Type': value.contentType || 'application/octet-stream',
      'Content-Length': Buffer.byteLength(text),
      'Cache-Control': 'no-store',
    })
    res.end(text)
    return
  }
  if (value && value.error) {
    const error = value.error
    const status = error.status ?? 200
    sendJson(res, status, { code: error.code ?? 500, msg: error.msg ?? '模拟错误', data: null })
    return
  }
  sendJson(res, 200, { code: 0, data: value ? (value.data ?? null) : null, msg: '' })
}

/** 启动假后端；返回 on/reset/requests/close */
export async function startMock() {
  /** @type {Map<string, (req: any) => any>} */
  const routes = new Map()
  /** @type {Array<{method: string, path: string, query: Record<string, string>, rawQuery: string, body: any, headers: Record<string, any>, ts: number}>} */
  const requests = []

  const server = createServer((req, res) => {
    const chunks = []
    req.on('data', (chunk) => chunks.push(chunk))
    req.on('end', async () => {
      const raw = Buffer.concat(chunks).toString('utf8')
      let body
      if (raw) {
        try {
          body = JSON.parse(raw)
        } catch {
          body = raw
        }
      }
      const url = new URL(req.url || '/', 'http://127.0.0.1')
      const path = url.pathname.replace(/^\/admin-api/, '')
      const query = Object.fromEntries(url.searchParams.entries())
      const record = {
        method: req.method || 'GET',
        path,
        query,
        rawQuery: url.searchParams.toString(),
        body,
        headers: req.headers,
        ts: Date.now(),
      }
      requests.push(record)
      const handler = routes.get(`${record.method} ${path}`)
      try {
        if (!handler) {
          sendJson(res, 404, { code: 404, msg: `未模拟接口：${record.method} ${path}`, data: null })
          return
        }
        respond(res, await settle(handler(record)))
      } catch (err) {
        sendJson(res, 500, { code: 500, msg: `模拟后端异常：${err?.message || err}`, data: null })
      }
    })
  })
  server.keepAliveTimeout = 1000
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve))
  const address = server.address()
  const port = typeof address === 'object' && address ? address.port : 0

  return {
    url: `http://127.0.0.1:${port}`,
    requests,
    /** 注册路由：on('GET', '/path', handler) 或 on('GET /path', handler) */
    on(methodOrKey, pathOrHandler, maybeHandler) {
      let method
      let path
      let handler
      if (typeof pathOrHandler === 'function') {
        const [m, p] = String(methodOrKey).split(' ')
        method = m
        path = p
        handler = pathOrHandler
      } else {
        method = methodOrKey
        path = pathOrHandler
        handler = maybeHandler
      }
      routes.set(`${String(method).toUpperCase()} ${path}`, handler)
    },
    reset() {
      routes.clear()
      requests.length = 0
    },
    /** 取某接口的全部请求记录（可按进一步条件过滤） */
    calls(method, path, predicate) {
      return requests.filter(
        (item) =>
          item.method === method.toUpperCase() && item.path === path && (!predicate || predicate(item)),
      )
    },
    last(method, path) {
      const list = requests.filter((item) => item.method === method.toUpperCase() && item.path === path)
      return list[list.length - 1]
    },
    async close() {
      await new Promise((resolve) => server.close(resolve))
    },
  }
}

export { sleep }
