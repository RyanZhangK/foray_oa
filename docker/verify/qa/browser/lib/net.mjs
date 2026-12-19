/**
 * 用 CDP Fetch 域拦截 /admin-api/ 请求：可放行、可暂停、可延迟、可伪造失败或旧响应。
 * 只用拦截器，不改数据库、不改服务端状态；每个 hook 只在浏览器会话内生效。
 */
import { sleep } from './page.mjs'

const JSON_HEADERS = [
  { name: 'Content-Type', value: 'application/json; charset=utf-8' },
  { name: 'Cache-Control', value: 'no-store' },
]

export function b64(text) {
  return Buffer.from(text, 'utf8').toString('base64')
}

/** 一个可等待、可手动放行的闸门（测试用它控制请求暂停与乱序） */
export function createGate() {
  let open
  const promise = new Promise((resolve) => {
    open = resolve
  })
  return { promise, open }
}

export class NetControl {
  constructor(page) {
    this.page = page
    this.hooks = []
    this.paused = []
    this.started = false
    this.log = page.log || (() => {})
  }

  async start() {
    if (this.started) return
    this.page.conn.on(
      'Fetch.requestPaused',
      (params) => {
        this.#handle(params)
      },
      this.page.sessionId,
    )
    await this.page.conn.send(
      'Fetch.enable',
      { patterns: [{ urlPattern: '*admin-api*', requestStage: 'Request' }] },
      this.page.sessionId,
    )
    this.started = true
  }

  /**
   * 注册拦截 hook：match(url, method) 为真时交给 handler。
   * handler 可以 async，返回：
   *   null / undefined / { continue: true } → 正常放行
   *   { fail: { msg, status?, code? } }    → 伪造错误响应（默认 HTTP 500）
   *   { body, status? }                    → 用给定 JSON 对象作为成功响应
   *   { delay: ms, then: 'continue'|'fail'|'fulfill', ...rest } → 延迟后再处理
   * hook 按注册顺序匹配，第一个返回「非 continue」结果的生效；全部放行则正常继续。
   */
  hook(match, handler) {
    const entry = { match, handler }
    this.hooks.push(entry)
    return () => {
      const idx = this.hooks.indexOf(entry)
      if (idx >= 0) this.hooks.splice(idx, 1)
    }
  }

  async #handle(paused) {
    const url = paused.request?.url || ''
    const method = paused.request?.method || 'GET'
    this.paused.push({ url, method, ts: Date.now() })
    for (const entry of [...this.hooks]) {
      let matched = false
      try {
        matched = entry.match(url, method, paused)
      } catch {
        matched = false
      }
      if (!matched) continue
      try {
        const action = await entry.handler(url, method, paused)
        if (action && !action.continue) {
          await this.#respond(paused.requestId, action)
          return
        }
      } catch (err) {
        this.log(`[net-hook-error] ${err?.message || err}`)
      }
      break
    }
    await this.#continue(paused.requestId)
  }

  async #respond(requestId, action) {
    let current = action
    while (current && typeof current.delay === 'number' && current.delay > 0) {
      await sleep(current.delay)
      current = { ...current, delay: 0 }
    }
    if (!current || current.continue) {
      await this.#continue(requestId)
      return
    }
    if (current.fail) {
      const status = current.fail.status ?? 500
      const code = current.fail.code ?? status
      const body = JSON.stringify({ code, msg: current.fail.msg ?? '模拟失败', data: null })
      await this.page.conn.send(
        'Fetch.fulfillRequest',
        {
          requestId,
          responseCode: status,
          responseHeaders: JSON_HEADERS,
          body: b64(body),
        },
        this.page.sessionId,
      )
      return
    }
    if (current.body !== undefined) {
      const body = JSON.stringify({ code: 0, msg: '', data: current.body })
      await this.page.conn.send(
        'Fetch.fulfillRequest',
        {
          requestId,
          responseCode: current.status ?? 200,
          responseHeaders: JSON_HEADERS,
          body: b64(body),
        },
        this.page.sessionId,
      )
      return
    }
    await this.#continue(requestId)
  }

  async #continue(requestId) {
    try {
      await this.page.conn.send('Fetch.continueRequest', { requestId }, this.page.sessionId)
    } catch (err) {
      // 请求可能已被页面取消（导航/超时），忽略
      this.log(`[net-continue-skip] ${err?.message || err}`)
    }
  }

  /** 清空 hook（每个场景开始前调用，保留 Fetch 域开启） */
  clear() {
    this.hooks = []
    this.paused = []
  }
}
