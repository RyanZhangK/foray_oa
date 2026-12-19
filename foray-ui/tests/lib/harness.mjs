/**
 * 交互测试夹具：真实 Vite 开发服务器（编译真实 Vue 页面）+ 假后端 + 无头 Chrome。
 *
 * 不连接任何数据库 / BPM / 远程服务；/admin-api 全部由 tests/lib/mock.mjs 应答。
 * 页面身份通过在 localStorage 写入与登录后落盘相同的结构（foray:accessToken /
 * foray:user = 平铺用户字段 + roles + permissions）来切换，不绕过路由与请求拦截器。
 */
import { createServer as createNetServer } from 'node:net'
import { fileURLToPath } from 'node:url'
import { createServer } from 'vite'
import { attachPage, findChrome, launchChrome } from './cdp.mjs'
import { startMock } from './mock.mjs'
import { Page } from './page.mjs'

const ROOT = fileURLToPath(new URL('../..', import.meta.url))

/** 取一个空闲端口：Vite 会把 port: 0 当成缺省并回落到 5173，这里先借操作系统挑一个 */
async function freePort() {
  const probe = createNetServer()
  await new Promise((resolve, reject) => {
    probe.once('error', reject)
    probe.listen(0, '127.0.0.1', resolve)
  })
  const address = probe.address()
  const port = typeof address === 'object' && address ? address.port : 0
  await new Promise((resolve) => probe.close(resolve))
  return port
}

const DEFAULT_IDENTITY = {
  id: 7,
  nickname: '陈小北',
  deptId: 10,
  deptName: '研发部',
  roles: ['common'],
  permissions: [],
}

/**
 * 启动整套夹具。返回 { mock, page, baseUrl, close }。
 * 找不到 Chrome 时抛出带说明的错误（由测试入口跳过或失败）。
 */
export async function startHarness() {
  const executable = findChrome()
  if (!executable) {
    throw new Error(
      '交互测试需要本机或 CI 安装 Chrome/Chromium（可用 BROWSER_CHROME_BIN 指定可执行文件路径）',
    )
  }
  const mock = await startMock()
  // vite.config.ts 在加载时读取 VITE_PROXY_TARGET，必须在 createServer 之前写入
  process.env.VITE_PROXY_TARGET = mock.url
  const port = await freePort()
  const vite = await createServer({
    root: ROOT,
    logLevel: 'error',
    server: { port, strictPort: true, host: '127.0.0.1' },
  })
  await vite.listen()
  const address = vite.httpServer?.address()
  if (!address || typeof address === 'string') {
    await vite.close()
    await mock.close()
    throw new Error('Vite 开发服务器没有监听端口')
  }
  const baseUrl = `http://127.0.0.1:${address.port}`

  const browser = await launchChrome({ executable })
  try {
    const { sessionId } = await attachPage(browser.conn)
    // 页面里的「今天 / 本周」与检查日口径一致，避免宿主时区影响断言
    await browser.conn.send('Emulation.setTimezoneOverride', { timezoneId: 'Asia/Shanghai' }, sessionId)
    const page = new Page(browser.conn, sessionId, { baseUrl, timeoutMs: 20000 })
    await page.init()
    return {
      mock,
      page,
      baseUrl,
      async close() {
        await browser.close()
        await vite.close()
        await mock.close()
      },
    }
  } catch (err) {
    await browser.close()
    await vite.close()
    await mock.close()
    throw err
  }
}

/**
 * 以某个身份重新打开页面：清空本地存储 → 落 /login → 写入 token 与 foray:user → 完整加载目标路径。
 * 只做「登录后本地状态」的模拟，之后所有请求仍然走真实 axios 拦截器与 Vite 代理。
 */
export async function openAs(page, path, identity = {}) {
  const { id, nickname, deptId, deptName, roles, permissions } = {
    ...DEFAULT_IDENTITY,
    ...identity,
  }
  const clear = await page.addInitScript('try { localStorage.clear() } catch (error) {}')
  await page.goto('/login')
  await page.removeInitScript(clear)
  // 与 stores/user.ts persist() 落盘的结构一致：用户字段平铺 + roles + permissions
  const stored = { id, nickname, deptId, deptName, roles, permissions }
  const token = `test-token-${id}`
  await page.eval(
    `localStorage.setItem('foray:accessToken', ${JSON.stringify(token)});
     localStorage.setItem('foray:refreshToken', 'test-refresh');
     localStorage.setItem('foray:user', ${JSON.stringify(JSON.stringify(stored))});`,
  )
  await page.goto(path)
  await page.waitSettled()
}

/** 页面级未捕获异常必须在用例末尾清空（0 条） */
export function assertNoPageErrors(page) {
  if (page.exceptions.length > 0) {
    throw new Error(
      `页面出现未捕获异常：${page.exceptions.map((item) => item.text).join(' | ')}`,
    )
  }
}

/** 本地时区（Asia/Shanghai）下的今天 YYYY-MM-DD */
export function todayShanghai() {
  return new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' })
}

/** 以今天为基准（Asia/Shanghai）的周一 YYYY-MM-DD */
export function mondayOf(dateStr) {
  const date = new Date(`${dateStr}T00:00:00Z`)
  const day = date.getUTCDay() || 7
  return new Date(date.getTime() - (day - 1) * 86400000).toISOString().slice(0, 10)
}
