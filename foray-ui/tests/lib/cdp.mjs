/**
 * 最小 Chrome DevTools Protocol 客户端（零 npm 依赖，Node 20 可用）。
 *
 * 走 `--remote-debugging-pipe`：给 Chrome 传 `--remote-debugging-pipe`，父进程用
 * child.stdio[3] 写、child.stdio[4] 读，消息以 `\0` 分隔（这不是 WebSocket，因此
 * 不依赖 Node 22 才有的全局 WebSocket，也不用装 Playwright / puppeteer）。
 */
import { spawn } from 'node:child_process'
import { existsSync, mkdtempSync, readdirSync, rmSync, statSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const CHROME_CANDIDATES = [
  'google-chrome',
  'google-chrome-stable',
  'chromium',
  'chromium-browser',
  'chrome',
]

function isExecutableFile(file) {
  try {
    const st = statSync(file)
    return st.isFile() && (st.mode & 0o111) !== 0
  } catch {
    return false
  }
}

/** 在 PATH 与常见安装位置里找 Chrome；找不到返回 null（由调用方按环境错误退出 2） */
export function findChrome(explicit) {
  const tried = []
  const check = (file) => {
    if (!file) return null
    tried.push(file)
    return isExecutableFile(file) ? file : null
  }
  const fromEnv = check(explicit || process.env.BROWSER_CHROME_BIN)
  if (fromEnv) return fromEnv
  for (const name of CHROME_CANDIDATES) {
    for (const dir of (process.env.PATH || '').split(':')) {
      if (!dir) continue
      const hit = check(join(dir, name))
      if (hit) return hit
    }
  }
  for (const file of [
    '/usr/bin/google-chrome',
    '/usr/bin/google-chrome-stable',
    '/usr/bin/chromium',
    '/usr/bin/chromium-browser',
    '/opt/google/chrome/chrome',
    '/snap/bin/chromium',
  ]) {
    const hit = check(file)
    if (hit) return hit
  }
  return null
}

/** 事件订阅：send / on / waitEvent 都按 sessionId 路由（flatten 模式） */
export class CdpConnection {
  constructor(child) {
    this.child = child
    this.nextId = 1
    this.pending = new Map()
    this.handlers = new Map()
    this.sessionHandlers = new Map()
    this.buffer = Buffer.alloc(0)
    this.closed = false
    this.closedError = null
    this.stderrTail = ''
    child.stderr.on('data', (chunk) => {
      this.stderrTail = (this.stderrTail + chunk.toString('utf8')).slice(-6000)
    })
    child.stdio[4].on('data', (chunk) => this.#onData(chunk))
    child.on('exit', (code, signal) => {
      this.closed = true
      this.closedError = new Error(`Chrome 已退出（code=${code}, signal=${signal}）`)
      for (const entry of this.pending.values()) entry.reject(this.closedError)
      this.pending.clear()
    })
    child.on('error', (err) => {
      this.closed = true
      this.closedError = new Error(`Chrome 启动失败：${err.message}`)
      for (const entry of this.pending.values()) entry.reject(this.closedError)
      this.pending.clear()
    })
  }

  #onData(chunk) {
    this.buffer = Buffer.concat([this.buffer, chunk])
    for (;;) {
      const end = this.buffer.indexOf(0)
      if (end === -1) break
      const raw = this.buffer.subarray(0, end).toString('utf8')
      this.buffer = this.buffer.subarray(end + 1)
      if (!raw.trim()) continue
      let message
      try {
        message = JSON.parse(raw)
      } catch {
        continue
      }
      this.#dispatch(message)
    }
  }

  #dispatch(message) {
    if (message.id !== undefined) {
      const entry = this.pending.get(message.id)
      if (!entry) return
      this.pending.delete(message.id)
      if (message.error) {
        entry.reject(new Error(`${entry.method}: ${message.error.message || 'CDP error'}`))
      } else {
        entry.resolve(message.result ?? {})
      }
      return
    }
    if (!message.method) return
    const target = message.sessionId
      ? this.sessionHandlers.get(message.sessionId)?.get(message.method)
      : this.handlers.get(message.method)
    if (!target) return
    for (const handler of [...target]) {
      try {
        handler(message.params ?? {})
      } catch (err) {
        // 事件处理器异常不能打断 CDP 读取循环，记录到 stderr 供排查
        console.error(`[cdp] 事件处理器异常 ${message.method}: ${err?.message || err}`)
      }
    }
  }

  send(method, params = {}, sessionId) {
    if (this.closed) return Promise.reject(this.closedError || new Error('CDP 连接已关闭'))
    const id = this.nextId++
    const payload = { id, method, params }
    if (sessionId) payload.sessionId = sessionId
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject, method })
      try {
        this.child.stdio[3].write(`${JSON.stringify(payload)}\0`)
      } catch (err) {
        this.pending.delete(id)
        reject(new Error(`CDP 写入失败：${err.message}`))
      }
    })
  }

  on(method, handler, sessionId) {
    let map
    if (sessionId) {
      if (!this.sessionHandlers.has(sessionId)) this.sessionHandlers.set(sessionId, new Map())
      map = this.sessionHandlers.get(sessionId)
    } else {
      map = this.handlers
    }
    if (!map.has(method)) map.set(method, new Set())
    map.get(method).add(handler)
    return () => map.get(method)?.delete(handler)
  }

  waitEvent(method, { sessionId, timeout = 15000, predicate = () => true, label } = {}) {
    return new Promise((resolve, reject) => {
      let off = () => {}
      const timer = setTimeout(() => {
        off()
        reject(new Error(`等待事件超时（${timeout}ms）：${label || method}`))
      }, timeout)
      off = this.on(
        method,
        (params) => {
          if (!predicate(params)) return
          clearTimeout(timer)
          off()
          resolve(params)
        },
        sessionId,
      )
    })
  }

  close() {
    try {
      this.child.stdio[3]?.end()
    } catch {
      // 已关闭
    }
    try {
      this.child.kill('SIGKILL')
    } catch {
      // 已退出
    }
  }
}

/**
 * 启动 Chrome 并返回连接 + 清理函数。
 * Chrome profile 放系统临时目录，退出时删除（不进证据目录）。
 */
export async function launchChrome({ executable, headless = true, width = 1440, height = 1000, timeoutMs = 15000 }) {
  const profileDir = mkdtempSync(join(tmpdir(), 'foray-qa-chrome-'))
  const args = [
    '--no-sandbox',
    '--disable-setuid-sandbox',
    '--disable-gpu',
    '--disable-dev-shm-usage',
    '--disable-extensions',
    '--disable-background-networking',
    '--disable-component-update',
    '--disable-default-apps',
    '--no-first-run',
    '--no-default-browser-check',
    '--hide-scrollbars',
    '--mute-audio',
    '--window-size=' + `${width},${height}`,
    '--user-data-dir=' + profileDir,
    '--remote-debugging-pipe',
  ]
  if (headless) args.unshift('--headless=new')
  args.push('about:blank')

  const child = spawn(executable, args, { stdio: ['ignore', 'ignore', 'pipe', 'pipe', 'pipe'] })
  const conn = new CdpConnection(child)
  const started = Date.now()
  let version = null
  while (!version) {
    if (conn.closed) throw new Error(`${conn.closedError?.message || 'Chrome 启动失败'}\n${conn.stderrTail}`)
    if (Date.now() - started > timeoutMs) {
      conn.close()
      throw new Error(`Chrome 启动超时（${timeoutMs}ms）\n${conn.stderrTail}`)
    }
    try {
      const res = await Promise.race([
        conn.send('Browser.getVersion'),
        new Promise((_, reject) => setTimeout(() => reject(new Error('probe timeout')), 1000)),
      ])
      version = res.product
    } catch {
      await new Promise((resolve) => setTimeout(resolve, 200))
    }
  }

  return {
    conn,
    child,
    profileDir,
    version,
    async close() {
      try {
        await Promise.race([conn.send('Browser.close'), new Promise((resolve) => setTimeout(resolve, 1500))])
      } catch {
        // 浏览器已退出
      }
      await new Promise((resolve) => setTimeout(resolve, 150))
      conn.close()
      for (let i = 0; i < 20; i++) {
        if (child.exitCode !== null || child.signalCode !== null) break
        await new Promise((resolve) => setTimeout(resolve, 100))
      }
      try {
        rmSync(profileDir, { recursive: true, force: true })
      } catch {
        // 临时 profile 删不掉不影响结果，但不要留在证据目录
      }
    },
  }
}

/** 在 target 上建立扁平会话（flatten: true，所有事件都带 sessionId） */
export async function attachPage(conn, { width = 1440, height = 1000 } = {}) {
  const { targetId } = await conn.send('Target.createTarget', { url: 'about:blank' })
  const { sessionId } = await conn.send('Target.attachToTarget', { targetId, flatten: true })
  await conn.send(
    'Emulation.setDeviceMetricsOverride',
    { width, height, deviceScaleFactor: 1, mobile: false },
    sessionId,
  )
  return { targetId, sessionId }
}

export { existsSync, readdirSync }
