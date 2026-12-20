/**
 * 页面会话封装：导航、求值、等待、点击、填写、截图、请求/控制台记录。
 * 只依赖 lib/cdp.mjs 的 CDP 连接；不引入任何第三方库。
 */
import { writeFileSync } from 'node:fs'

export const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

/** 证据与日志里的 token / 凭据一律脱敏；只用于文本，不用于断言值 */
export function redact(text) {
  return String(text ?? '')
    .replace(/Bearer\s+[A-Za-z0-9._\-]+/gi, 'Bearer ***')
    .replace(/((?:accessToken|refreshToken|authorization|password|cookie|token)["'\s:=]+)([A-Za-z0-9._\-%+/=]{6,})/gi, '$1***')
    .replace(/([?&](?:accessToken|token|password)=)([^&\s]+)/gi, '$1***')
}

export function norm(text) {
  return String(text ?? '').replace(/\s+/g, ' ').trim()
}

export class Page {
  constructor(conn, sessionId, { baseUrl, timeoutMs = 20000, log } = {}) {
    this.conn = conn
    this.sessionId = sessionId
    this.baseUrl = baseUrl.replace(/\/+$/, '')
    this.timeoutMs = timeoutMs
    this.log = log || (() => {})
    this.requests = []
    this.responses = []
    this.consoleEntries = []
    this.exceptions = []
    this.inflight = new Map()
    this.lastNetActivity = Date.now()
  }

  async init() {
    await this.conn.send('Page.enable', {}, this.sessionId)
    await this.conn.send('Runtime.enable', {}, this.sessionId)
    await this.conn.send('Network.enable', {}, this.sessionId)
    try {
      await this.conn.send('Log.enable', {}, this.sessionId)
    } catch {
      // 旧 Chrome 没有 Log 域也不影响主流程
    }
    this.conn.on(
      'Network.requestWillBeSent',
      (params) => {
        const url = params.request?.url
        if (!url || url.startsWith('data:')) return
        // 静默等待只看后端 API；Vite dev 模块/字体请求可能长期挂起，不应阻塞断言
        if (url.includes('/admin-api/')) {
          this.lastNetActivity = Date.now()
          this.inflight.set(params.requestId, url)
        }
        this.requests.push({ url, method: params.request?.method || 'GET', ts: Date.now() })
      },
      this.sessionId,
    )
    this.conn.on(
      'Network.responseReceived',
      (params) => {
        const url = params.response?.url
        if (!url || url.startsWith('data:')) return
        if (url.includes('/admin-api/')) this.lastNetActivity = Date.now()
        this.responses.push({ url, status: params.response?.status, ts: Date.now() })
      },
      this.sessionId,
    )
    this.conn.on(
      'Network.loadingFinished',
      (params) => {
        if (this.inflight.delete(params.requestId)) this.lastNetActivity = Date.now()
      },
      this.sessionId,
    )
    this.conn.on(
      'Page.frameNavigated',
      (params) => {
        // 新文档替换旧文档时，旧页面被中断的请求不会再收到 loadingFinished/Failed；
        // 清掉在途表，避免 waitSettled 被上一次导航的请求永久卡住。
        if (!params.frame?.parentId) {
          this.inflight.clear()
          this.lastNetActivity = Date.now()
        }
      },
      this.sessionId,
    )
    this.conn.on(
      'Network.loadingFailed',
      (params) => {
        if (this.inflight.delete(params.requestId)) this.lastNetActivity = Date.now()
      },
      this.sessionId,
    )
    this.conn.on(
      'Runtime.consoleAPICalled',
      (params) => {
        const text = (params.args || [])
          .map((arg) => (arg.value !== undefined ? String(arg.value) : arg.description ?? arg.type ?? ''))
          .join(' ')
        this.consoleEntries.push({ type: params.type || 'log', text, ts: Date.now() })
        const line = `[page-console.${params.type || 'log'}] ${redact(text)}`
        this.log(line)
      },
      this.sessionId,
    )
    this.conn.on(
      'Runtime.exceptionThrown',
      (params) => {
        const details = params.exceptionDetails || {}
        const text = details.exception?.description || details.text || 'unknown exception'
        this.exceptions.push({ text, ts: Date.now() })
        this.log(`[page-exception] ${redact(text)}`)
      },
      this.sessionId,
    )
    this.conn.on(
      'Log.entryAdded',
      (params) => {
        const entry = params.entry || {}
        if (entry.level !== 'error') return
        const text = `${entry.text || ''}${entry.url ? ` (${entry.url})` : ''}`.trim()
        this.consoleEntries.push({ type: 'browser-error', text, ts: Date.now() })
        this.log(`[browser-error] ${redact(text)}`)
      },
      this.sessionId,
    )
  }

  clearRequests() {
    this.requests = []
    this.responses = []
  }

  /**
   * 在下次文档创建、任何页面脚本执行之前注入一段脚本（CDP Page.addScriptToEvaluateOnNewDocument）。
   * 登录前用它清空本地存储：带着上一身份的 token 落到 '/' 会被路由守卫送进 /overview，
   * 先发一整套概览请求，污染后续场景的请求计数断言。
   * 返回 identifier，用 removeInitScript 卸下。
   */
  async addInitScript(source) {
    const result = await this.conn.send('Page.addScriptToEvaluateOnNewDocument', { source }, this.sessionId)
    return result?.identifier
  }

  async removeInitScript(identifier) {
    if (!identifier) return
    await this.conn.send('Page.removeScriptToEvaluateOnNewDocument', { identifier }, this.sessionId)
  }

  /** 完整加载到指定路径；支持绝对 URL（用于复用同一页面切换身份） */
  async goto(path, { timeout = 30000 } = {}) {
    const url = /^https?:\/\//.test(path) ? path : `${this.baseUrl}${path}`
    const loaded = this.conn.waitEvent('Page.loadEventFired', {
      sessionId: this.sessionId,
      timeout,
      label: `页面加载 ${path}`,
    })
    await this.conn.send('Page.navigate', { url }, this.sessionId)
    await loaded
    await this.waitFor('document.readyState === "complete"', {
      timeout: 10000,
      label: `document.readyState complete (${path})`,
    })
    return url
  }

  async eval(expression, { awaitPromise = true, label } = {}) {
    const result = await this.conn.send(
      'Runtime.evaluate',
      { expression, returnByValue: true, awaitPromise, userGesture: true },
      this.sessionId,
    )
    if (result.exceptionDetails) {
      const details = result.exceptionDetails
      throw new Error(`页面脚本出错（${label || 'eval'}）：${details.exception?.description || details.text || 'unknown'}`)
    }
    return result.result?.value
  }

  /** 当前 query 里的请求 URL（不含 origin），便于断言参数格式 */
  apiRequests(pathFragment) {
    return this.requests.filter((item) => item.url.includes('/admin-api/') && item.url.includes(pathFragment))
  }

  clearApiRequests() {
    this.requests = this.requests.filter((item) => !item.url.includes('/admin-api/'))
    this.responses = this.responses.filter((item) => !item.url.includes('/admin-api/'))
  }

  async waitFor(condition, { timeout = this.timeoutMs, interval = 150, label = 'condition' } = {}) {
    const started = Date.now()
    let lastError = null
    for (;;) {
      try {
        const value =
          typeof condition === 'function' ? await condition() : await this.eval(condition, { label })
        if (value) return value
        lastError = null
      } catch (err) {
        lastError = err
      }
      if (Date.now() - started > timeout) {
        const where = await this.eval('location.pathname + location.search').catch(() => '?')
        throw new Error(
          `等待超时（${timeout}ms）：${label} @ ${where}${lastError ? `；最后错误：${lastError.message}` : ''}`,
        )
      }
      await sleep(interval)
    }
  }

  /**
   * 等网络静下来：没有在途 /admin-api 请求，且最近 quietMs 内没有新的请求/响应。
   * 有 hook 故意 hold 的请求时不会静下来 —— 那种场景应改用明确的 DOM 条件等待。
   */
  async waitSettled({ quietMs = 350, timeout = this.timeoutMs } = {}) {
    const started = Date.now()
    for (;;) {
      const now = Date.now()
      if (this.inflight.size === 0 && now - this.lastNetActivity >= quietMs) return
      if (now - started > timeout) {
        const pending = [...this.inflight.values()].map((u) => u.split('/admin-api/')[1] || u).slice(0, 5)
        throw new Error(`等待网络静默超时（${timeout}ms），在途请求：${pending.join(', ') || '无'}`)
      }
      await sleep(100)
    }
  }

  async text(selector) {
    const value = await this.eval(
      `(() => { const el = document.querySelector(${JSON.stringify(selector)}); return el ? el.textContent : null })()`,
    )
    return value === null || value === undefined ? null : norm(value)
  }

  async texts(selector) {
    const values = await this.eval(
      `Array.from(document.querySelectorAll(${JSON.stringify(selector)})).map((el) => el.textContent)`,
    )
    return (values || []).map(norm)
  }

  async count(selector) {
    return this.eval(`document.querySelectorAll(${JSON.stringify(selector)}).length`)
  }

  async click(selector) {
    const result = await this.eval(
      `(() => {
        const el = document.querySelector(${JSON.stringify(selector)});
        if (!el) return 'missing';
        if (el.disabled) return 'disabled';
        el.scrollIntoView({ block: 'center', inline: 'center' });
        el.click();
        return 'clicked';
      })()`,
    )
    if (result !== 'clicked') throw new Error(`点击失败（${result}）：${selector}`)
  }

  /** 点击第一个可见元素：跳过正在退场/隐藏的旧节点（如 Element Plus 旧弹窗） */
  async clickVisible(selector) {
    const result = await this.eval(
      `(() => {
        const el = Array.from(document.querySelectorAll(${JSON.stringify(selector)})).find((node) => {
          if (!node.isConnected) return false;
          const style = getComputedStyle(node);
          if (style.display === 'none' || style.visibility === 'hidden' || style.pointerEvents === 'none') return false;
          const rect = node.getBoundingClientRect();
          return rect.width > 0 && rect.height > 0;
        });
        if (!el) return 'missing';
        if (el.disabled) return 'disabled';
        el.scrollIntoView({ block: 'center', inline: 'center' });
        el.click();
        return 'clicked';
      })()`,
    )
    if (result !== 'clicked') throw new Error(`点击可见元素失败（${result}）：${selector}`)
  }

  /** 按文字点击：selector 找候选，文本规范化后精确相等 */
  async clickText(selector, text) {
    const result = await this.eval(
      `(() => {
        const wanted = ${JSON.stringify(norm(text))};
        const els = Array.from(document.querySelectorAll(${JSON.stringify(selector)}));
        const target = els.find((el) => (el.textContent || '').replace(/\\s+/g, ' ').trim() === wanted
          || (el.getAttribute('aria-label') || '').trim() === wanted
          || (el.getAttribute('title') || '').trim() === wanted);
        if (!target) return 'missing';
        if (target.disabled) return 'disabled';
        target.scrollIntoView({ block: 'center', inline: 'center' });
        target.click();
        return 'clicked';
      })()`,
    )
    if (result !== 'clicked') throw new Error(`按文字点击失败（${result}）：${selector} "${text}"`)
  }

  async fill(selector, value) {
    const result = await this.eval(
      `(() => {
        const el = document.querySelector(${JSON.stringify(selector)});
        if (!el) return 'missing';
        if (el.disabled) return 'disabled';
        const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype
          : el instanceof HTMLSelectElement ? HTMLSelectElement.prototype
          : HTMLInputElement.prototype;
        const setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
        el.focus();
        if (setter) setter.call(el, ${JSON.stringify(value)}); else el.value = ${JSON.stringify(value)};
        el.dispatchEvent(new Event('input', { bubbles: true }));
        el.dispatchEvent(new Event('change', { bubbles: true }));
        return 'filled';
      })()`,
    )
    if (result !== 'filled') throw new Error(`填写失败（${result}）：${selector}`)
  }

  async screenshot(filePath, { fullPage = true } = {}) {
    let clip
    if (fullPage) {
      const dims = await this.eval(
        `(() => ({ w: window.innerWidth, h: Math.max(document.documentElement.scrollHeight, document.body ? document.body.scrollHeight : 0) }))()`,
      )
      clip = { x: 0, y: 0, width: Math.max(1, dims.w), height: Math.max(1, Math.min(dims.h, 6000)), scale: 1 }
    }
    const params = { format: 'png', fromSurface: true, captureBeyondViewport: fullPage }
    if (clip) params.clip = clip
    const result = await this.conn.send('Page.captureScreenshot', params, this.sessionId)
    writeFileSync(filePath, Buffer.from(result.data, 'base64'))
  }

  async url() {
    return this.eval('location.href')
  }
}
