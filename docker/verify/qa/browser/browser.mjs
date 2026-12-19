#!/usr/bin/env node
/**
 * Issue #5 浏览器验收（A–F）：真实 UI + 真实后端 + 系统 Chrome。
 *
 * 零 npm 依赖（Node 20+ 内置 fetch；CDP 走 --remote-debugging-pipe），不启动/停止任何服务，
 * 不改库、不建身份；故障与乱序只用 CDP 拦截请求（暂停 / 延迟 / 伪造响应）模拟。
 *
 * 用法（仓库根）：
 *   FORAY_UI_URL=http://127.0.0.1:18080 \
 *   FORAY_API_URL=http://127.0.0.1:48080 \
 *   QA_EVIDENCE_DIR=artifacts/qa/browser \
 *   bash docker/verify/qa/browser/run.sh
 *
 * 可选参数：--scenarios=auth,overview,procurement,race,roles,faults（只跑指定场景，本地排查用）
 * 退出码：0 通过；1 断言失败（仍写报告与已采集截图）；2 环境未就绪（Node/Chrome/UI/API）。
 * 证据只写 QA_EVIDENCE_DIR：report.md、report.json、console.log、shots/*.png。
 */
import { appendFileSync, mkdirSync, writeFileSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { tmpdir } from 'node:os'
import { attachPage, findChrome, launchChrome } from './lib/cdp.mjs'
import { Page, redact, sleep } from './lib/page.mjs'
import { NetControl, createGate } from './lib/net.mjs'
import { createApiClient } from './lib/api.mjs'
import * as oracle from './lib/oracle.mjs'

/* ── 配置（全部来自环境变量，默认值与 docker/verify/qa/run.sh 约定一致） ── */
const UI_URL = (process.env.FORAY_UI_URL || 'http://127.0.0.1:18080').replace(/\/+$/, '')
const API_URL = (process.env.FORAY_API_URL || 'http://127.0.0.1:48080').replace(/\/+$/, '')
const EVIDENCE_DIR = resolve(
  process.env.QA_EVIDENCE_DIR ||
    (process.env.EVIDENCE_DIR ? join(process.env.EVIDENCE_DIR, 'browser') : join(tmpdir(), 'foray-qa-browser')),
)
const SHOTS_DIR = join(EVIDENCE_DIR, 'shots')
const DEFAULT_PASSWORD = process.env.BROWSER_DEFAULT_PASSWORD || 'admin123'
const HEADLESS = process.env.BROWSER_HEADLESS !== '0'
const TIMEOUT_MS = Number(process.env.BROWSER_TIMEOUT_MS || 25000)
const READY_TIMEOUT_MS = Number(process.env.BROWSER_READY_TIMEOUT_MS || 120000)
const ONLY = new Set(
  (process.argv.find((arg) => arg.startsWith('--scenarios='))?.slice('--scenarios='.length) || process.env.BROWSER_SCENARIOS || '')
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean),
)

const PROCUREMENT_PROCESS_KEY = 'foray_procurement'
const PAGE_SIZE = 20

/* 夹具账号（QA gen_fixtures）：默认 qa9001..qa9008（后端登录校验只允许字母数字）。
 * 可用 BROWSER_USERS=self=qa9001,dept=qa9002,... 覆盖。 */
const USERS = {
  self: 'qa9001',
  dept: 'qa9002',
  all: 'qa9003',
  finance: 'qa9004',
  maint: 'qa9005',
  recon: 'qa9006',
  app2: 'qa9007',
  mgr2: 'qa9008',
}
for (const pair of (process.env.BROWSER_USERS || '').split(',')) {
  const [key, value] = pair.split('=').map((x) => (x || '').trim())
  if (key && value && key in USERS) USERS[key] = value
}

let page = null
let net = null
let api = null
let envError = null

/* ── 结果记录 ─────────────────────────────────────────────────────────── */
const checks = []
const scenarios = []
const shots = []
let current = null

function log(line) {
  const text = redact(line)
  // eslint-disable-next-line no-console
  console.log(text)
  try {
    appendFileSync(join(EVIDENCE_DIR, 'console.log'), `${new Date().toISOString()} ${text}\n`)
  } catch {
    // 证据目录写不了不影响断言
  }
}

function check(name, ok, detail) {
  const scenario = current?.id || 'setup'
  const entry = { scenario, name, ok: Boolean(ok) }
  if (!ok && detail !== undefined && detail !== null) {
    entry.detail = typeof detail === 'string' ? detail : JSON.stringify(detail)
  }
  checks.push(entry)
  if (current) current.checks.push(entry)
  const suffix = entry.detail ? ` — ${entry.detail}` : ''
  log(`  ${entry.ok ? '✓' : '✗'} ${name}${entry.ok ? '' : suffix}`)
  return entry.ok
}

const show = (value) => (typeof value === 'string' ? value : JSON.stringify(value))
function eq(name, actual, expected, extra) {
  const ok = JSON.stringify(actual) === JSON.stringify(expected)
  return check(name, ok, ok ? undefined : { actual, expected, ...(extra || {}) })
}
function includes(name, haystack, needle) {
  const text = String(haystack ?? '')
  const ok = text.includes(needle)
  return check(name, ok, ok ? undefined : { actual: text.slice(0, 200), expectedIncludes: needle })
}
function truthy(name, value, detail) {
  return check(name, Boolean(value), detail ?? (value ? undefined : { actual: value }))
}

async function scenario(id, title, fn) {
  if (ONLY.size && !ONLY.has(id)) return
  current = { id, title, checks: [] }
  scenarios.push(current)
  if (page) page.clearApiRequests()
  log(`── ${id.toUpperCase()} ${title}`)
  const started = Date.now()
  try {
    await fn()
  } catch (error) {
    current.error = error instanceof Error ? error.message : String(error)
    check(`${id} 场景完整执行`, false, current.error)
  }
  current.ms = Date.now() - started
  current = null
}

/* ── 证据 ─────────────────────────────────────────────────────────────── */
async function shot(name) {
  await page.screenshot(join(SHOTS_DIR, name))
  shots.push(name)
}

/* ── 网络与断言小工具 ─────────────────────────────────────────────────── */
function reqs(fragment) {
  return page.apiRequests(fragment)
}
function searchParamsOf(url) {
  return new URL(url).searchParams
}
function clearRequests() {
  page.clearApiRequests()
}

function scheduleRequestWindows() {
  return reqs('/foray/schedule/list-by-user-and-period').map((item) => {
    const q = searchParamsOf(item.url)
    return { start: q.get('rangeStart'), end: q.get('rangeEnd') }
  })
}
function procurementPageRequests() {
  return reqs('/foray/procurement/application/page')
}
function statsRequests() {
  return reqs('/foray/procurement/application/statistics')
}
function todoRequests() {
  return reqs('/bpm/task/todo-page')
}

/* ── 就绪等待 ─────────────────────────────────────────────────────────── */
async function waitReady() {
  const probe = async (url, init, label) => {
    const deadline = Date.now() + READY_TIMEOUT_MS
    let last = ''
    for (;;) {
      try {
        const res = await fetch(url, { ...init, signal: AbortSignal.timeout(4000) })
        if (label === 'UI' ? res.ok : true) return
        last = `HTTP ${res.status}`
      } catch (error) {
        last = error instanceof Error ? error.message : String(error)
      }
      if (Date.now() > deadline) {
        throw new Error(`等待 ${label} 就绪超时（${READY_TIMEOUT_MS / 1000}s）：${url}（${last}）`)
      }
      await sleep(1000)
    }
  }
  await probe(`${UI_URL}/`, undefined, 'UI')
  await probe(`${API_URL}/admin-api/system/auth/login`, { method: 'POST', headers: { 'Content-Type': 'application/json', 'tenant-id': '1' }, body: '{}' }, 'API')
}

/* ── 页面操作 ─────────────────────────────────────────────────────────── */
async function loginAs(username, { password = DEFAULT_PASSWORD, screenshot = null } = {}) {
  // 先落在同源页面再清本地存储（about:blank 上读 localStorage 会被拒绝）
  await page.goto('/')
  await page.eval('localStorage.clear(); sessionStorage.clear();')
  await page.goto('/login')
  await page.waitFor(`!!document.querySelector('.login__form')`, { label: '登录页渲染' })
  if (screenshot) await shot(screenshot)
  const before = await page.eval(`localStorage.getItem('foray:accessToken')`)
  check(`${username} 登录前本地无 token`, before === null, before === null ? undefined : show(before))
  await page.fill('input[autocomplete="username"]', username)
  await page.fill('input[autocomplete="current-password"]', password)
  await page.click('.login__submit')
  await page.waitFor(`location.pathname === '/overview' && !!localStorage.getItem('foray:accessToken')`, {
    timeout: 25000,
    label: `${username} 登录成功进入概览`,
  })
  return page.eval(`localStorage.getItem('foray:accessToken')`)
}

async function gotoProcurement() {
  await page.goto('/procurement')
  await page.waitFor(`document.querySelectorAll('.summary__item').length === 4`, { label: '采购页渲染' })
}

async function readSummary() {
  return page.eval(`(() => Array.from(document.querySelectorAll('.summary__item')).map((li) => {
    const t = (s) => (li.querySelector(s)?.textContent || '').replace(/\\s+/g, ' ').trim()
    return { value: t('.summary__value'), hint: t('.summary__hint') }
  }))()`)
}

async function readToolbar() {
  return page.eval(`(() => {
    const t = (s) => (document.querySelector(s)?.textContent || '').replace(/\\s+/g, ' ').trim()
    const retry = Array.from(document.querySelectorAll('.toolbar button')).find((b) => (b.textContent || '').includes('统计没取到'))
    return {
      count: t('.toolbar__count'),
      note: t('.toolbar__note'),
      error: t('.load-error__text'),
      retryVisible: !!retry,
      pager: !!document.querySelector('.pager'),
      activePage: t('.pager .el-pager li.is-active') || t('.pager .el-pager li.is-active') || t('.pager .el-pager li.active'),
      pages: Array.from(document.querySelectorAll('.pager .el-pager li')).map((li) => (li.textContent || '').trim()),
      totalText: t('.pager .el-pagination__total'),
    }
  })()`)
}

async function readRows() {
  return page.eval(`(() => {
    const table = Array.from(document.querySelectorAll('.plist .el-table__row')).map((tr) => ({
      no: (tr.querySelector('.plist__no-code')?.textContent || '').trim(),
    }))
    if (table.length) return table
    return Array.from(document.querySelectorAll('.plist .row')).map((el) => ({
      no: (el.querySelector('.row__no')?.textContent || '').trim(),
    }))
  })()`)
}

async function readActiveFilter() {
  return page.eval(`(() => {
    const active = document.querySelector('[aria-label="状态筛选"] .seg__item[aria-checked="true"]')
    return active ? (active.textContent || '').replace(/\\s+/g, ' ').trim() : ''
  })()`)
}

/** 概览里某张卡的结构化快照 */
async function readCard(key) {
  return page.eval(`(() => {
    const root = document.querySelector('[data-card="${key}"]')
    if (!root) return null
    const t = (s) => (root.querySelector(s)?.textContent || '').replace(/\\s+/g, ' ').trim()
    const rows = Array.from(root.querySelectorAll('.list__row')).map((li) => ({
      title: (li.querySelector('.list__title')?.textContent || '').trim(),
      meta: (li.querySelector('.list__meta')?.textContent || '').replace(/\\s+/g, ' ').trim(),
      no: (li.querySelector('.list__no')?.textContent || '').trim(),
      extra: (li.querySelector('.list__extra')?.textContent || '').trim(),
    }))
    return {
      meta: t('.bento__meta'),
      rows,
      emptyTitle: t('.empty__title'),
      emptyDesc: t('.empty__desc'),
      emptyAction: t('.empty__action'),
      footer: t('.bento__foot'),
      checked: Array.from(root.querySelectorAll('.seg__item[aria-checked="true"]')).map((el) => (el.textContent || '').trim()),
    }
  })()`)
}

async function readOverviewFooter() {
  return page.eval(`Array.from(document.querySelectorAll('.overview__foot .overview__count')).map((el) => (el.textContent || '').replace(/\\s+/g, ' ').trim())`)
}

async function clickSegment(label, text) {
  await page.clickText(`[aria-label="${label}"] .seg__item`, text)
}

async function overviewCardReady(key) {
  await page.waitFor(`!!document.querySelector('[data-card="${key}"]')`, { label: `概览卡片 ${key} 渲染` })
}

/* ── 场景 A：真实登录流程 ─────────────────────────────────────────────── */
async function scenarioAuth() {
  const token = await loginAs(USERS.self, { screenshot: '01-login.png' })
  await page.waitFor(`!!document.querySelector('.overview__foot')`, { label: '进入概览页' })
  truthy('登录拿到真实 accessToken', typeof token === 'string' && token.length >= 16, show(token ? `len=${token.length}` : token))
  eq('登录后落在概览', await page.eval('location.pathname'), '/overview')
  check('概览页可见', await page.eval(`!!document.querySelector('.bento-grid')`))
  const loginCalls = reqs('/system/auth/login').filter((r) => r.method === 'POST')
  check('真实调用了登录接口', loginCalls.length >= 1, loginCalls.length)
  await page.waitSettled({ quietMs: 500 })
  const summary = await readSummary()
  check('采购页尚未进入（此场景只看登录）', summary.length === 0, summary.length)
}

/* ── 场景 B：概览真实数据（OA-03 / OA-05 / OA-12） ────────────────────── */
async function scenarioOverview() {
  const before = new Date()
  const token = await loginAs(USERS.self)
  const now = new Date((before.getTime() + Date.now()) / 2)
  await page.waitFor(`!!document.querySelector('[data-card="procurement"]')`, { label: '概览采购卡渲染' })
  await page.waitSettled({ quietMs: 600 })
  await overviewCardReady('todo')
  await overviewCardReady('reminder')

  /* 请求形状 */
  const sched = scheduleRequestWindows()
  eq('日程区间请求恰好 3 次（本周/今日/提醒）', sched.length, 3)
  eq('不再调用旧 /foray/schedule/page', reqs('/foray/schedule/page').length, 0)
  const weekStart = oracle.startOfWeek(now)
  const weekStartStr = oracle.toLocalDateTime(weekStart)
  const weekEndStr = oracle.toLocalDateTime(oracle.addDays(weekStart, 7))
  const todayStart = oracle.startOfDay(now)
  const todayStartStr = oracle.toLocalDateTime(todayStart)
  const todayEndStr = oracle.toLocalDateTime(oracle.addDays(todayStart, 1))
  check(
    '本周窗口 = [周一 00:00, 下周一 00:00)',
    sched.some((w) => w.start === weekStartStr && w.end === weekEndStr),
    { want: [weekStartStr, weekEndStr], got: sched },
  )
  check(
    '今日窗口 = [今日 00:00, 明日 00:00)',
    sched.some((w) => w.start === todayStartStr && w.end === todayEndStr),
    { want: [todayStartStr, todayEndStr], got: sched },
  )
  const reminderWin = sched.find((w) => w.end === '9999-12-31 23:59:59')
  check('提醒窗口结束为 9999-12-31 23:59:59（不截断未来）', Boolean(reminderWin), sched)
  if (reminderWin) {
    check('提醒窗口起点是空格格式的当前时刻', /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/.test(reminderWin.start || ''), reminderWin.start)
    const startMs = new Date(String(reminderWin.start).replace(' ', 'T')).getTime()
    check('提醒窗口起点接近页面加载时刻（±120s）', Math.abs(startMs - now.getTime()) <= 120000, { start: reminderWin.start, now: now.toISOString() })
  }
  check(
    '所有时间参数均为空格格式（无 ISO T）',
    sched.every((w) => !String(w.start).includes('T') && !String(w.end).includes('T')),
    sched,
  )

  const pageReqs = procurementPageRequests()
  eq('概览在途列表只请求一次', pageReqs.length, 1)
  const statsReqs = statsRequests()
  eq('概览采购统计只请求一次（一次聚合）', statsReqs.length, 1)
  const todoReqs = todoRequests()
  eq('概览待办只请求一次', todoReqs.length, 1)
  if (pageReqs[0]) {
    const q = searchParamsOf(pageReqs[0].url)
    eq('在途列表 pageNo=1', q.get('pageNo'), '1')
    eq('在途列表 businessStatuses 多值重复 key', q.getAll('businessStatuses'), ['1', '2'])
    eq('在途列表不带单值 businessStatus', q.getAll('businessStatus').length, 0)
    eq('在途列表不带方括号数组参数', [...q.keys()].filter((k) => k.includes('[]')).length, 0)
    eq('在途列表一次取 5 条（展示上限按宽度 3/4）', q.get('pageSize'), '5')
  }
  if (todoReqs[0]) {
    const q = searchParamsOf(todoReqs[0].url)
    eq('概览待办限定采购流程', q.get('processDefinitionKey'), PROCUREMENT_PROCESS_KEY)
    eq('待办只取 1 条看总数', [q.get('pageNo'), q.get('pageSize')], ['1', '1'])
  }

  /* 数据对账：真实 API 值 == UI 显示 */
  const stats = await api.getData('/foray/procurement/application/statistics', token)
  const inFlight = await api.getData('/foray/procurement/application/page', token, {
    pageNo: 1,
    pageSize: 5,
    businessStatuses: [1, 2],
  })
  const todoRes = await api.get('/bpm/task/todo-page', token, {
    pageNo: 1,
    pageSize: 1,
    processDefinitionKey: PROCUREMENT_PROCESS_KEY,
  })
  const scheduleRaw = await api.getData('/foray/schedule/list-by-user-and-period', token, {
    rangeStart: oracle.toLocalDateTime(oracle.addDays(weekStart, -1)),
    rangeEnd: '9999-12-31 23:59:59',
  })
  const buckets = oracle.expectedScheduleBuckets(scheduleRaw, now)
  truthy('夹具存在本周/今日/未来日程（夹具未载入时断言无意义）', buckets.weekItems.length + buckets.todayItems.length + buckets.futureItems.length > 0, {
    week: buckets.weekItems.length,
    today: buckets.todayItems.length,
    future: buckets.futureItems.length,
  })

  /* 采购卡 */
  const procurement = await readCard('procurement')
  truthy('采购在途卡片存在', procurement)
  if (procurement) {
    eq('采购卡 meta == 统计聚合（含服务端金额字符串）', procurement.meta, oracle.procurementMeta(stats))
    const width = await page.eval('window.innerWidth')
    const limit = width < 1280 ? 3 : 4
    const wantNo = inFlight.list.slice(0, limit).map((r) => r.applicationNo)
    eq(`采购在途行 = 服务端多值分页前 ${limit} 条（单号）`, procurement.rows.map((r) => r.no), wantNo)
    eq('采购在途行金额 = 服务端 totalAmount 格式化', procurement.rows.map((r) => r.meta), inFlight.list.slice(0, limit).map((r) => oracle.formatAmount(r.totalAmount)))
    const hidden = Math.max(0, stats.inFlightCount - Math.min(inFlight.list.length, limit))
    eq('采购卡 footer 与未显示条数一致', procurement.footer, hidden > 0 ? `还有 ${hidden} 张，去采购看` : '')
  }

  /* 待办卡（本周，默认范围） */
  const todoCard = await readCard('todo')
  truthy('本周待办卡片存在', todoCard)
  if (todoCard) {
    eq('待办范围默认为本周', todoCard.checked, ['本周'])
    eq('待办卡 meta = 本周未完成数', todoCard.meta, oracle.todoMetaText(buckets.weekItems))
    const top = buckets.weekItems.slice(0, oracle.TODO_LIMIT.week)
    if (top.length) {
      eq('本周待办行 = 本周窗口前 3 条（名称）', todoCard.rows.map((r) => r.title), top.map((i) => i.name))
      eq('本周待办行时间 = 周几+时刻（含跨日/全天规则）', todoCard.rows.map((r) => r.meta), top.map((i) => oracle.scheduleWhen(i)))
    } else {
      check('本周无待办时显示空态', Boolean(todoCard.emptyTitle), todoCard)
      eq('本周空态标题', todoCard.emptyTitle, '本周没有待办。')
    }
    const hidden = Math.max(0, buckets.weekItems.length - oracle.TODO_LIMIT.week)
    eq('待办卡 footer = 还剩条数', todoCard.footer, hidden > 0 ? `还有 ${hidden} 个，去日程看` : '')
  }

  /* 切到「今天」：独立窗口，不重发请求 */
  clearRequests()
  await clickSegment('待办范围', '今天')
  await page.waitFor(`!!document.querySelector('[data-card="todo"] .seg__item[aria-checked="true"]')`, { label: '待办范围切换' })
  await page.waitSettled({ quietMs: 400 })
  const todayCard = await readCard('todo')
  if (todayCard) {
    eq('待办范围切到今天', todayCard.checked, ['今天'])
    eq('今天待办卡 meta = 今日未完成数', todayCard.meta, oracle.todoMetaText(buckets.todayItems))
    const top = buckets.todayItems.slice(0, oracle.TODO_LIMIT.today)
    if (top.length) {
      eq('今日待办行 = 今日窗口前 5 条（名称）', todayCard.rows.map((r) => r.title), top.map((i) => i.name))
      eq('今日待办行时间 = 周几+时刻', todayCard.rows.map((r) => r.meta), top.map((i) => oracle.scheduleWhen(i)))
    } else {
      eq('今日空态标题', todayCard.emptyTitle, '今天没有待办。')
      eq('今日空态动作=新建日程', todayCard.emptyAction, '新建日程')
    }
    const hidden = Math.max(0, buckets.todayItems.length - oracle.TODO_LIMIT.today)
    eq('今日待办 footer = 还剩条数', todayCard.footer, hidden > 0 ? `还有 ${hidden} 个，去日程看` : '')
  }
  eq('切待办范围不重发日程请求', reqs('/foray/schedule/list-by-user-and-period').length, 0)
  eq('切待办范围不重发采购请求', reqs('/foray/procurement/application').length, 0)
  await shot('03-overview-todo-today.png')

  /* 最近提醒卡 */
  const reminder = await readCard('reminder')
  truthy('最近提醒卡片存在', reminder)
  if (reminder) {
    const top = buckets.futureItems.slice(0, 2)
    if (top.length) {
      eq('最近提醒行 = 全部未来节点前 2 条（名称）', reminder.rows.map((r) => r.title), top.map((i) => i.name))
      eq('最近提醒行 = 周几 + 时刻 开始/全天', reminder.rows.map((r) => r.meta), top.map((i) => oracle.reminderText(i)))
    } else {
      check('无未来节点时显示空态', Boolean(reminder.emptyTitle), reminder)
    }
    const hidden = Math.max(0, buckets.futureItems.length - 2)
    eq('提醒卡 footer = 全部未来节点未显示数（不截断）', reminder.footer, hidden > 0 ? `后面还有 ${hidden} 个节点` : '')
  }

  /* 页脚：审批在途（统计）+ 我的采购待办（限定流程 todo-page，403 则 —） */
  const footer = await readOverviewFooter()
  eq('概览页脚两项', footer.length, 2)
  eq('页脚「审批在途」= 统计 inFlightCount', footer[0], `审批在途 ${stats.inFlightCount} 张`)
  const wantTodo = todoRes.ok ? String(todoRes.data?.total) : '—'
  eq('页脚「我的采购待办」= 限定采购流程待办总数（无权限显示 —）', footer[1], `我的采购待办 ${wantTodo} 个`)

  await shot('02-overview-self.png')
}

/* ── 主流程 ───────────────────────────────────────────────────────────── */
async function main() {
  mkdirSync(SHOTS_DIR, { recursive: true })
  log(`[browser] 开始：UI=${UI_URL} API=${API_URL} 证据目录=${EVIDENCE_DIR} Node=${process.version}`)
  try {
    await waitReady()
  } catch (error) {
    envError = error instanceof Error ? error.message : String(error)
    log(`[browser] 环境未就绪：${envError}`)
    writeReports(2)
    process.exit(2)
  }

  let chrome = null
  try {
    const executable = findChrome(process.env.BROWSER_CHROME_BIN)
    log(`[browser] Chrome=${executable}`)
    try {
      chrome = await launchChrome({ executable, headless: HEADLESS, width: 1440, height: 1000 })
    } catch (error) {
      envError = `Chrome 启动失败：${error instanceof Error ? error.message : String(error)}`
      log(`[browser] ${envError}`)
      writeReports(2)
      process.exit(2)
    }
    log(`[browser] Chrome 版本=${chrome.version}`)
    const { sessionId } = await attachPage(chrome.conn, { width: 1440, height: 1000 })
    page = new Page(chrome.conn, sessionId, { baseUrl: UI_URL, timeoutMs: TIMEOUT_MS, log })
    await page.init()
    net = new NetControl(page)
    await net.start()
    api = createApiClient({ baseUrl: `${API_URL}/admin-api`, timeoutMs: TIMEOUT_MS })

    await scenario('auth', '真实登录流程', scenarioAuth)
    await scenario('overview', '概览真实数据：区间/聚合/待办/提醒', scenarioOverview)

    if (failedCount() === 0) log('\n====================================\nALL CHECKS PASSED')
    else log(`\n====================================\nFAILED CHECKS: ${failedCount()}`)
  } catch (error) {
    check('浏览器会话未中断', false, error instanceof Error ? error.stack || error.message : String(error))
  } finally {
    if (chrome) {
      try {
        await chrome.close()
      } catch {
        // 关闭失败不影响结论
      }
    }
  }

  const exitCode = failedCount() > 0 ? 1 : 0
  writeReports(exitCode)
  process.exit(exitCode)
}

function passedCount() {
  return checks.filter((c) => c.ok).length
}
function failedCount() {
  return checks.filter((c) => !c.ok).length
}

function writeReports(exitCode) {
  const summary = {
    exitCode,
    passed: passedCount(),
    failed: failedCount(),
    total: checks.length,
    envError,
    ui: UI_URL,
    api: API_URL,
    startedAt: new Date().toISOString(),
    node: process.version,
    scenarios: scenarios.map((s) => ({ id: s.id, title: s.title, ms: s.ms, error: s.error || null, passed: s.checks.filter((c) => c.ok).length, failed: s.checks.filter((c) => !c.ok).length })),
    shots,
  }
  const json = { summary, checks }
  try {
    writeFileSync(join(EVIDENCE_DIR, 'report.json'), `${JSON.stringify(json, null, 2)}\n`)
  } catch {
    // 忽略
  }
  const lines = []
  lines.push('# Issue #5 浏览器验收报告（A–F）')
  lines.push('')
  lines.push(`- 生成时间：${summary.startedAt}`)
  lines.push(`- 环境：UI=${UI_URL}，API=${API_URL}，Node=${process.version}`)
  lines.push(`- 结果：${exitCode === 0 ? '通过' : exitCode === 2 ? '环境未就绪（未执行断言）' : '有断言失败'} · 通过 ${summary.passed} / 失败 ${summary.failed} / 共 ${summary.total}`)
  if (envError) lines.push(`- 环境错误：${envError}`)
  lines.push('- 数据：全部为 QA 合成夹具；故障/乱序由 CDP 拦截请求模拟，未改库、未建身份。')
  lines.push('')
  if (scenarios.length === 0) {
    lines.push('> 未执行任何场景（环境未就绪或致命错误），见 console.log。')
  }
  for (const s of scenarios) {
    lines.push(`## ${s.id.toUpperCase()} ${s.title}`)
    lines.push('')
    lines.push(`- 通过 ${s.checks.filter((c) => c.ok).length} · 失败 ${s.checks.filter((c) => !c.ok).length} · 用时 ${s.ms ?? 0}ms`)
    if (s.error) lines.push(`- 场景异常：${s.error}`)
    for (const c of s.checks) {
      if (c.ok) lines.push(`- [x] ${c.name}`)
      else lines.push(`- [ ] ${c.name}${c.detail ? ` — \`${String(c.detail).replace(/`/g, "'").slice(0, 400)}\`` : ''}`)
    }
    lines.push('')
  }
  if (shots.length) {
    lines.push('## 截图（脱敏：合成账号/合成数据，不含 token、Cookie、密码）')
    lines.push('')
    for (const name of shots) lines.push(`- shots/${name}`)
    lines.push('')
  }
  try {
    writeFileSync(join(EVIDENCE_DIR, 'report.md'), `${lines.join('\n')}\n`)
  } catch {
    // 忽略
  }
}

main().catch((error) => {
  // 兜底：任何未捕获错误都写日志，按失败退出
  try {
    log(`[browser] 未捕获错误：${error instanceof Error ? error.stack || error.message : String(error)}`)
    check('浏览器验收未抛出未捕获错误', false, error instanceof Error ? error.message : String(error))
    writeReports(1)
  } catch {
    // 忽略
  }
  process.exit(1)
})
