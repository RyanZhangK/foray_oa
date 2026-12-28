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
import { execFileSync } from 'node:child_process'
import { appendFileSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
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
/** 直连 API 的脱敏响应元数据（status/content-type/字节长度/业务码；不存 body/token） */
const observations = []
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

/** 直连响应的脱敏元数据文本（status / content-type / 字节长度 / 业务码），用于断言详情与报告留证 */
function apiMeta(res) {
  return `status=${res.status} contentType=${res.contentType || '-'} length=${res.length ?? '-'} code=${res.code ?? '-'}`
}
/** 记录一条脱敏观测（只记 status/content-type/字节长度/业务码；不记 body 与 token） */
function observe(label, res) {
  const item = {
    label,
    ok: res.ok,
    status: res.status,
    contentType: res.contentType || '',
    length: res.length ?? null,
    code: res.code ?? null,
  }
  observations.push(item)
  log(`  · 观测 ${label}: ${apiMeta(res)}`)
  return item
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
const pageParamsOf = searchParamsOf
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
        const res = await fetch(url, { ...init, redirect: 'error', signal: AbortSignal.timeout(4000) })
        if (label === 'UI' ? res.ok : res.status < 300 || res.status >= 400) return
        last = `HTTP ${res.status}`
      } catch {
        last = 'HTTP 请求失败或被重定向'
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
  // 不能在还带着上一场景 token 时先 goto('/')：路由守卫会把 '/' 重定向到 /overview，
  // 先发出一整套概览请求（生产构建启动快于清理脚本时必现），把本场景的请求计数翻倍。
  // 改为在登录页文档创建前注入清理脚本：任何页面脚本执行前就清空本地存储，
  // '/login' 不会再被守卫送回 /overview；清完即卸下脚本，不影响后续文档。
  const initId = await page.addInitScript(
    `try { localStorage.clear(); sessionStorage.clear() } catch (e) {}`,
  )
  try {
    await page.goto('/login')
  } finally {
    await page.removeInitScript(initId)
  }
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

/* ── OA-15/18 页面操作（Element Plus 弹窗与表格行） ───────────────────── */
function visibleDialogExpr(title) {
  return `(() => {
    const visible = (el) => {
      if (!el || !el.isConnected) return false;
      const s = getComputedStyle(el);
      const r = el.getBoundingClientRect();
      return s.display !== 'none' && s.visibility !== 'hidden' && r.width > 0 && r.height > 0;
    };
    const title = ${JSON.stringify(title)};
    return Array.from(document.querySelectorAll('.el-dialog')).find((d) =>
      visible(d) && ((d.querySelector('.el-dialog__title')?.textContent || '').trim() === title)
    ) || null;
  })()`;
}

async function waitVisibleDialog(title) {
  await page.waitFor(`!!(${visibleDialogExpr(title)})`, { label: `${title}弹窗可见` })
}

async function waitDialogClosed(title) {
  await page.waitFor(`!(${visibleDialogExpr(title)})`, { label: `${title}弹窗关闭` })
}

function dialogFormItemExpr(title, label) {
  return `(() => {
    const d = ${visibleDialogExpr(title)};
    if (!d) return null;
    const wanted = ${JSON.stringify(label)};
    return Array.from(d.querySelectorAll('.el-form-item')).find((item) =>
      ((item.querySelector('.el-form-item__label')?.textContent || '').replace(/\\s+/g, ' ').trim() === wanted)
    ) || null;
  })()`;
}

async function fillDialogField(title, label, value) {
  const result = await page.eval(`(() => {
    const item = ${dialogFormItemExpr(title, label)};
    if (!item) return 'missing-item';
    const el = item.querySelector('input:not([disabled]), textarea:not([disabled])');
    if (!el) return 'missing-input';
    const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
    const setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
    el.focus();
    if (setter) setter.call(el, ${JSON.stringify(String(value))}); else el.value = ${JSON.stringify(String(value))};
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
    el.blur();
    return 'filled';
  })()`)
  if (result !== 'filled') throw new Error(`填写弹窗字段失败（${result}）：${title} / ${label}`)
}

async function fillDialogPlaceholder(title, placeholder, value) {
  const result = await page.eval(`(() => {
    const d = ${visibleDialogExpr(title)};
    if (!d) return 'missing-dialog';
    const el = d.querySelector('textarea[placeholder=' + JSON.stringify(${JSON.stringify(placeholder)}) + ']');
    if (!el) return 'missing-textarea';
    const setter = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value')?.set;
    el.focus();
    if (setter) setter.call(el, ${JSON.stringify(String(value))}); else el.value = ${JSON.stringify(String(value))};
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
    el.blur();
    return 'filled';
  })()`)
  if (result !== 'filled') throw new Error(`填写弹窗文本框失败（${result}）：${title} / ${placeholder}`)
}

async function selectDialogOption(title, label, optionText) {
  const opened = await page.eval(`(() => {
    const item = ${dialogFormItemExpr(title, label)};
    if (!item) return 'missing-item';
    const wrapper = item.querySelector('.el-select__wrapper');
    if (!wrapper) return 'missing-select';
    wrapper.click();
    return 'clicked';
  })()`)
  if (opened !== 'clicked') throw new Error(`打开弹窗下拉失败（${opened}）：${title} / ${label}`)
  await page.waitFor(`Array.from(document.querySelectorAll('.el-select-dropdown__item')).some((el) => {
    const r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0 && ((el.textContent || '').replace(/\\s+/g, ' ').trim() === ${JSON.stringify(optionText)});
  })`, { label: `${label}选项 ${optionText}` })
  const picked = await page.eval(`(() => {
    const el = Array.from(document.querySelectorAll('.el-select-dropdown__item')).find((node) => {
      const r = node.getBoundingClientRect();
      return r.width > 0 && r.height > 0 && ((node.textContent || '').replace(/\\s+/g, ' ').trim() === ${JSON.stringify(optionText)});
    });
    if (!el) return 'missing-option';
    el.click();
    return 'picked';
  })()`)
  if (picked !== 'picked') throw new Error(`选择弹窗下拉失败（${picked}）：${title} / ${label}`)
}

async function clickDialogButton(title, text) {
  const result = await page.eval(`(() => {
    const d = ${visibleDialogExpr(title)};
    if (!d) return 'missing-dialog';
    const b = Array.from(d.querySelectorAll('button')).find((btn) =>
      btn.getBoundingClientRect().width > 0 && ((btn.textContent || '').replace(/\\s+/g, ' ').trim() === ${JSON.stringify(text)}));
    if (!b) return 'missing-button';
    if (b.disabled) return 'disabled';
    b.click();
    return 'clicked';
  })()`)
  if (result !== 'clicked') throw new Error(`点击弹窗按钮失败（${result}）：${title} / ${text}`)
}

async function memberRowAction(userId, text) {
  const result = await page.eval(`(() => {
    const rows = Array.from(document.querySelectorAll('article')).filter((a) => (a.textContent || '').includes('#${userId}'));
    const row = rows.find((a) => a.getBoundingClientRect().width > 0);
    if (!row) return 'missing-row';
    const b = Array.from(row.querySelectorAll('button')).find((btn) =>
      (btn.textContent || '').replace(/\\s+/g, ' ').trim() === ${JSON.stringify(text)});
    if (!b) return 'missing-button';
    if (b.disabled) return 'disabled';
    b.click();
    return 'clicked';
  })()`)
  if (result !== 'clicked') throw new Error(`点击成员行操作失败（${result}）：${userId} / ${text}`)
}

async function readApiState(name) {
  return readFileSync(join(EVIDENCE_DIR, '..', 'api', name), 'utf8').trim()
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
  const allTodo = todoRequests()
  const todoReqs = allTodo.filter(r => searchParamsOf(r.url).has('processDefinitionKey'))
  eq('概览另查本人全部待办一次', allTodo.length - todoReqs.length, 1)
  eq('概览采购待办只请求一次', todoReqs.length, 1)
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
  observe('overview todo-page', todoRes)
  eq('概览：qa9001 无 bpm:task:query → 待办业务码 403（未知不是 0）', [todoRes.ok, todoRes.status, todoRes.code], [false, 200, 403], { meta: apiMeta(todoRes) })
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

  eq('待办范围默认为今天', (await readCard('todo')).checked, ['今天'])
  await clickSegment('待办范围', '本周')
  await page.waitSettled({ quietMs: 400 })
  const todoCard = await readCard('todo')
  truthy('本周待办卡片存在', todoCard)
  if (todoCard) {
    eq('待办范围切换到本周', todoCard.checked, ['本周'])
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

  /* OA-08 布局自定义：隐藏卡片 → 刷新后仍隐藏 → 两次确认重置恢复默认 */
  await page.clickText('summary.ov-btn--text', '布局')
  await page.waitFor(`!!document.querySelector('details.ov-details[open] .ov-panel')`, { label: '布局面板打开' })
  await page.eval(`(() => {
    const row = Array.from(document.querySelectorAll('.ov-row')).find((el) => (el.textContent || '').includes('最近提醒'));
    const input = row && row.querySelector('input.ov-row__check');
    if (!input) throw new Error('找不到最近提醒布局开关');
    input.click();
  })()`)
  await page.waitFor(`!document.querySelector('[data-card="reminder"]')`, { label: '隐藏最近提醒卡片' })
  const hiddenLayout = await page.eval(`JSON.parse(localStorage.getItem('foray:overview.layout') || 'null')`)
  check('OA08 隐藏最近提醒写入本地布局', Boolean(hiddenLayout && Array.isArray(hiddenLayout.hidden) && hiddenLayout.hidden.includes('reminder')), show(hiddenLayout))
  await shot('02b-overview-layout-hidden.png')

  await page.goto('/overview')
  await page.waitFor(`!!document.querySelector('[data-card="procurement"]')`, { label: '刷新后的概览渲染' })
  await page.waitFor(`!document.querySelector('[data-card="reminder"]')`, { label: '刷新后最近提醒仍隐藏' })
  const hiddenAfterReload = await page.eval(`!document.querySelector('[data-card="reminder"]')`)
  check('OA08 刷新后最近提醒仍隐藏', hiddenAfterReload === true)

  await page.clickText('summary.ov-btn--text', '布局')
  await page.waitFor(`!!document.querySelector('details.ov-details[open] .ov-panel')`, { label: '刷新后的布局面板打开' })
  await page.click('.ov-panel__foot .ov-reset')
  await page.waitFor(`(document.querySelector('.ov-panel__foot .ov-reset')?.textContent || '').includes('确认重置')`, { label: '布局重置二次确认' })
  await page.click('.ov-panel__foot .ov-reset')
  await page.waitFor(`!!document.querySelector('[data-card="reminder"]')`, { label: '重置后最近提醒恢复' })
  const resetLayout = await page.eval(`JSON.parse(localStorage.getItem('foray:overview.layout') || 'null')`)
  const defaultOrder = ['todayAttendance', 'hours', 'advance', 'heatmap', 'todo', 'duty', 'reminder', 'announcement', 'procurement']
  check('OA08 重置恢复默认布局（9 卡）并清空隐藏', Boolean(resetLayout && resetLayout.version === 2 && Array.isArray(resetLayout.hidden) && resetLayout.hidden.length === 0 && JSON.stringify(resetLayout.order) === JSON.stringify(defaultOrder)), show(resetLayout))
}


/* ── 采购页 oracle / 等待小工具 ───────────────────────────────────────── */
async function apiStats(token) {
  return api.getData('/foray/procurement/application/statistics', token)
}
async function apiProcPage(token, params = {}) {
  return api.getData('/foray/procurement/application/page', token, { pageNo: 1, pageSize: 20, ...params })
}
async function apiTodo(token) {
  return api.get('/bpm/task/todo-page', token, { pageNo: 1, pageSize: 1, processDefinitionKey: PROCUREMENT_PROCESS_KEY })
}
/**
 * 有权限身份（qa9002）的真实待办成功断言。
 * 要求 HTTP 200 + JSON + 非空响应 + 业务码 0 + total 为数字且非零；失败、空 body、非 JSON、缺 total
 * 一律判失败，不接受「待办未知（—/0）」的降级分支。只涉及脱敏元数据，不记录 body/token。
 */
function assertRealTodoSuccess(label, todoRes) {
  truthy(`${label} 真实采购待办接口成功（code 0）`, todoRes.ok, { meta: apiMeta(todoRes) })
  eq(`${label} 待办 HTTP 状态/业务码`, [todoRes.status, todoRes.code], [200, 0], { meta: apiMeta(todoRes) })
  check(`${label} 待办 content-type 为 JSON 且响应非空`, /^application\/json\b/i.test(todoRes.contentType) && typeof todoRes.length === 'number' && todoRes.length > 0, apiMeta(todoRes))
  truthy(`${label} 待办 total 为数字且非零`, typeof todoRes.data?.total === 'number' && todoRes.data.total > 0, { meta: apiMeta(todoRes), actual: todoRes.data?.total })
}
async function waitRequests(fn, label, timeout = 12000) {
  const deadline = Date.now() + timeout
  for (;;) {
    if (await fn()) return
    if (Date.now() > deadline) throw new Error(`等待请求超时：${label}`)
    await sleep(50)
  }
}
async function waitProcurementCount(total, { timeout = 20000 } = {}) {
  await page.waitFor(
    `(() => { const c = (document.querySelector('.toolbar__count')?.textContent || '').trim(); return c === ${JSON.stringify(`${total} 张`)}; })()`,
    { timeout, label: `采购列表总数 ${total} 张` },
  )
}
async function waitRows(list, { timeout = 20000 } = {}) {
  const wanted = list.map((item) => item.applicationNo)
  await page.waitFor(
    `(() => { const rows = Array.from(document.querySelectorAll('.plist .el-table__row, .plist .row')); const want = ${JSON.stringify(wanted)}; if (rows.length !== want.length) return false; return rows.every((tr, i) => ((tr.querySelector('.plist__no-code, .row__no')?.textContent || '').trim() === want[i])); })()`,
    { timeout, label: '采购行与服务端分页一致' },
  )
}
function summaryValues(sum) {
  return sum.map((x) => x.value)
}
function procSummaryHints(sum, todoOk) {
  return [todoOk ? '本人采购待办（仅采购流程）' : '待办没取到', sum[1].hint, sum[2].hint, sum[3].hint]
}
function expectedProcSummary(stats, todoRes) {
  const todoTotal = todoRes.ok ? (todoRes.data?.total ?? null) : null
  return oracle.procurementSummary(stats, todoTotal)
}
async function waitSummary(exp, { timeout = 20000 } = {}) {
  const want = [exp.todo, exp.inFlight, exp.change, exp.approved]
  try {
    await waitSummaryVals(want, { timeout })
  } catch (error) {
    const seen = await readSummary()
    throw new Error(`${error.message}；期望 ${JSON.stringify(want)} 实际 ${JSON.stringify(seen)}`)
  }
}
async function waitSummaryVals(vals, { timeout = 20000 } = {}) {
  await page.waitFor(
    `(() => { const want = ${JSON.stringify(vals)}; const v = Array.from(document.querySelectorAll('.summary__item .summary__value')).map((el) => (el.textContent || '').trim()); return v.length === want.length && v.every((x, i) => x === want[i]); })()`,
    { timeout, label: '采购摘要状态' },
  )
}
const isPageAll = (url) => url.includes('/foray/procurement/application/page') && !searchParamsOf(url).has('businessStatuses')
const isPageAny = (url) => url.includes('/foray/procurement/application/page')
const isStats = (url) => url.includes('/foray/procurement/application/statistics')
const isTodo = (url) => url.includes('/bpm/task/todo-page')

/* ── 场景 C：采购页真实列表 / 服务端分页 / 聚合统计 / 多值筛选 ─────────── */
async function scenarioProcurement() {
  net.clear()
  const token = await loginAs(USERS.self)
  const stats = await apiStats(token)
  const todoRes = await apiTodo(token)
  observe('procurement todo-page', todoRes)
  eq('采购：qa9001 无 bpm:task:query → 待办业务码 403（未知不是 0）', [todoRes.ok, todoRes.status, todoRes.code], [false, 200, 403], { meta: apiMeta(todoRes) })
  const exp = expectedProcSummary(stats, todoRes)
  const first = await apiProcPage(token)
  const total = first.total

  clearRequests()
  await gotoProcurement()
  await waitProcurementCount(total)
  await waitSummary(exp)
  await waitRows(first.list)
  await page.waitSettled()

  const sum = await readSummary()
  eq('采购页四项数值 = 统计聚合/待办（不拿本页加总）', summaryValues(sum), [exp.todo, exp.inFlight, exp.change, exp.approved])
  eq('待我审批 hint（无权限 403 显示 待办没取到）', sum[0].hint, '待办没取到', { meta: apiMeta(todoRes) })
  eq('在途 hint（已提交/审批中）', sum[1].hint, exp.inFlightHint)
  eq('待我改 hint（被驳回/草稿）', sum[2].hint, exp.changeHint)
  eq('已审批及以后 hint（服务端金额字符串）', sum[3].hint, exp.approvedHint)

  eq('首屏 page 请求数', procurementPageRequests().length, 1)
  eq('首屏 statistics 请求数', statsRequests().length, 1)
  eq('首屏 todo 请求数', todoRequests().length, 1)
  const pq0 = pageParamsOf(procurementPageRequests()[0].url)
  eq('首屏 pageNo=1', pq0.get('pageNo'), '1')
  eq('首屏 pageSize=20', pq0.get('pageSize'), '20')
  eq('首屏不带状态参数', pq0.getAll('businessStatuses').length, 0)
  eq('首屏无单值 businessStatus', pq0.get('businessStatus'), null)
  eq('待办限定采购流程', searchParamsOf(todoRequests()[0].url).get('processDefinitionKey'), PROCUREMENT_PROCESS_KEY)
  eq('待办只取 1 条看总数', searchParamsOf(todoRequests()[0].url).get('pageSize'), '1')

  const tb = await readToolbar()
  eq('总数来自服务端 total', tb.count, `${total} 张`)
  eq('默认筛选=全部', await readActiveFilter(), '全部')
  eq('无多状态说明', tb.note, '')
  eq('分页器总数文案', tb.totalText, `共 ${total} 条`)
  eq('分页页数 = ceil(total/20)', tb.pages.length, Math.ceil(total / 20))
  eq('当前页=1', tb.activePage, '1')
  eq('统计/待办失败时出现重试（待办 403 → 未知）', tb.retryVisible, true, { meta: apiMeta(todoRes) })
  eq('无列表错误条', tb.error, '')
  await shot('05-procurement-self.png')

  /* 全部：翻到第 2 页，不重发统计/待办 */
  clearRequests()
  await page.click('.pager .btn-next')
  await page.waitFor(`(document.querySelector('.pager .el-pager li.is-active')?.textContent || '').trim() === '2'`, { label: '第 2 页高亮' })
  const second = await apiProcPage(token, { pageNo: 2 })
  await waitRows(second.list)
  await page.waitSettled()
  eq('翻页只发一次 page', procurementPageRequests().length, 1)
  const pq1 = pageParamsOf(procurementPageRequests()[0].url)
  eq('第 2 页 pageNo', pq1.get('pageNo'), '2')
  eq('第 2 页 pageSize', pq1.get('pageSize'), '20')
  eq('翻页不带状态', pq1.getAll('businessStatuses').length, 0)
  eq('翻页不重发统计/待办', statsRequests().length + todoRequests().length, 0)
  const rows1 = await readRows()
  eq('第 2 页行 = 服务端第 2 页（单号）', rows1.map((r) => r.no), second.list.map((r) => r.applicationNo))
  eq('跨页无重复', rows1.filter((r) => first.list.some((x) => x.applicationNo === r.no)).length, 0)
  await shot('07-procurement-page2.png')

  /* 在途：多值重复 key，回第一页 */
  clearRequests()
  await clickSegment('状态筛选', '在途')
  await waitProcurementCount(stats.inFlightCount)
  const multi = await apiProcPage(token, { businessStatuses: [1, 2] })
  await waitRows(multi.list)
  await page.waitSettled()
  eq('筛选只发一次 page', procurementPageRequests().length, 1)
  eq('筛选不重发统计/待办', statsRequests().length + todoRequests().length, 0)
  const rawInFlight = procurementPageRequests()[0].url
  const pq2 = pageParamsOf(rawInFlight)
  eq('多值重复 key', pq2.getAll('businessStatuses'), ['1', '2'])
  check('原始查询 businessStatuses=1&businessStatuses=2', rawInFlight.includes('businessStatuses=1&businessStatuses=2'), rawInFlight)
  eq('无方括号数组参数', pq2.getAll('businessStatuses[]').length + pq2.getAll('businessStatuses%5B%5D').length, 0)
  eq('无单值 businessStatus 参数', pq2.get('businessStatus'), null)
  eq('筛选后 pageNo 回 1', pq2.get('pageNo'), '1')
  eq('筛选后 pageSize=20', pq2.get('pageSize'), '20')
  eq('在途总数 = 统计 inFlightCount', multi.total, stats.inFlightCount)
  eq('筛选高亮在途', await readActiveFilter(), '在途')
  const tb2 = await readToolbar()
  eq('筛选后计数', tb2.count, `${stats.inFlightCount} 张`)
  eq('多状态说明', tb2.note, oracle.multiStatusNote(2))
  eq('在途行 = 服务端多值分页（单号）', (await readRows()).map((r) => r.no), multi.list.map((r) => r.applicationNo))
  await shot('06-procurement-inflight.png')

  /* 回全部 → 第 2 页 → 切草稿（单值），回第 1 页 */
  clearRequests()
  await clickSegment('状态筛选', '全部')
  await waitProcurementCount(total)
  await page.click('.pager .btn-next')
  await page.waitFor(`(document.querySelector('.pager .el-pager li.is-active')?.textContent || '').trim() === '2'`, { label: '第 2 页高亮（全部）' })
  await page.waitSettled()
  clearRequests()
  await clickSegment('状态筛选', '草稿')
  const draftCount = (stats.statusCounts || []).find((x) => Number(x.status) === 0)?.count ?? 0
  await waitProcurementCount(draftCount)
  const draft = await apiProcPage(token, { businessStatuses: [0] })
  await waitRows(draft.list)
  await page.waitSettled()
  const pq3 = pageParamsOf(procurementPageRequests()[0].url)
  eq('单值也用 businessStatuses', pq3.getAll('businessStatuses'), ['0'])
  eq('单值不带 businessStatus', pq3.get('businessStatus'), null)
  eq('翻页后切筛选回第一页', pq3.get('pageNo'), '1')
  eq('草稿总数 = 统计 statusCounts[0]', draft.total, draftCount)
  eq('草稿行 = 服务端筛选分页', (await readRows()).map((r) => r.no), draft.list.map((r) => r.applicationNo))
  eq('当前页高亮 1', (await readToolbar()).activePage, '1')
  eq('切换筛选不重发统计/待办', statsRequests().length + todoRequests().length, 0)
}

/* ── 场景 D：乱序与竞态（CDP 拦截，只改浏览器会话内的响应） ───────────── */
async function scenarioRace() {
  net.clear()
  /* D1：旧「全部」成功延迟到达，不覆盖新「在途」 */
  {
    const token = await loginAs(USERS.self)
    const stats = await apiStats(token)
    const inFlight = await apiProcPage(token, { businessStatuses: [1, 2] })
    clearRequests()
    let firstAll = true
    const off = net.hook(
      (url) => isPageAll(url) && firstAll,
      async () => {
        firstAll = false
        return { delay: 1600, then: 'continue' }
      },
    )
    await gotoProcurement()
    await waitRequests(() => procurementPageRequests().length >= 1, '旧列表请求已发出')
    await clickSegment('状态筛选', '在途')
    await waitProcurementCount(stats.inFlightCount)
    await waitRows(inFlight.list)
    await sleep(2000)
    await page.waitSettled()
    const tb = await readToolbar()
    eq('旧成功不覆盖新行', (await readRows()).map((r) => r.no), inFlight.list.map((r) => r.applicationNo))
    eq('旧成功不覆盖新总数', tb.count, `${stats.inFlightCount} 张`)
    eq('旧成功不产生错误条', tb.error, '')
    eq('旧成功后筛选仍为在途', await readActiveFilter(), '在途')
    eq('旧成功到达后请求次数=2（未重复发请求）', procurementPageRequests().length, 2)
    await shot('10-procurement-race.png')
    off()
  }
  /* D2：旧「全部」失败延迟到达，不污染新「在途」 */
  {
    await loginAs(USERS.self)
    const token = await page.eval(`localStorage.getItem('foray:accessToken')`)
    const stats = await apiStats(token)
    const inFlight = await apiProcPage(token, { businessStatuses: [1, 2] })
    clearRequests()
    let firstAll = true
    const off = net.hook(
      (url) => isPageAll(url) && firstAll,
      async () => {
        firstAll = false
        return { delay: 1300, then: 'fail', fail: { msg: '旧列表失败' } }
      },
    )
    await gotoProcurement()
    await waitRequests(() => procurementPageRequests().length >= 1, '旧列表请求已发出')
    await clickSegment('状态筛选', '在途')
    await waitProcurementCount(stats.inFlightCount)
    await waitRows(inFlight.list)
    await sleep(1800)
    await page.waitSettled()
    const tb = await readToolbar()
    eq('旧失败不污染列表行', (await readRows()).map((r) => r.no), inFlight.list.map((r) => r.applicationNo))
    eq('旧失败不显示错误条', tb.error, '')
    eq('旧失败后计数仍为新结果', tb.count, `${stats.inFlightCount} 张`)
    eq('旧失败后无错误提示', await page.count('.el-message--error'), 0)
    await page.waitFor(`!document.querySelector('.load-error')`, { label: '无错误条' })
    off()
  }
  /* D3：最新失败覆盖旧成功（列表） */
  {
    await loginAs(USERS.self)
    const token = await page.eval(`localStorage.getItem('foray:accessToken')`)
    const stats = await apiStats(token)
    clearRequests()
    const off = net.hook(isPageAny, async (url) => {
      if (!searchParamsOf(url).has('businessStatuses')) return { delay: 1400, then: 'continue' }
      return { fail: { msg: '最新列表失败' } }
    })
    await gotoProcurement()
    await waitRequests(() => procurementPageRequests().length >= 1, '旧列表请求已发出')
    await clickSegment('状态筛选', '在途')
    await page.waitFor(`(document.querySelector('.load-error__text')?.textContent || '').includes('最新列表失败')`, { label: '最新列表失败展示' })
    await sleep(1800)
    await page.waitSettled()
    const tb = await readToolbar()
    eq('最新失败覆盖旧成功：错误仍显示', tb.error, '单据没取到：最新列表失败')
    eq('最新失败时计数为 —', tb.count, '—')
    eq('最新失败时不渲染旧列表', await page.count('.plist .el-table__row'), 0)
    eq('最新失败时筛选仍为在途', await readActiveFilter(), '在途')
    off()
    clearRequests()
    await page.clickText('.load-error button', '重试')
    const inFlight = await apiProcPage(token, { businessStatuses: [1, 2] })
    await waitProcurementCount(stats.inFlightCount)
    await waitRows(inFlight.list)
    await page.waitSettled()
    const tb2 = await readToolbar()
    eq('重试清错后无错误条', tb2.error, '')
    eq('重试成功恢复真实列表', (await readRows()).map((r) => r.no), inFlight.list.map((r) => r.applicationNo))
  }
  /* D4：旧统计/旧待办成功延迟到达，不覆盖最新成功（qa9002 有 todo 权限） */
  {
    net.clear()
    const token = await loginAs(USERS.dept)
    const stats = await apiStats(token)
    const todoRes = await apiTodo(token)
    observe('race/D4 todo-page', todoRes)
    assertRealTodoSuccess('D4', todoRes)
    const real = expectedProcSummary(stats, todoRes)
    const first = await apiProcPage(token)
    clearRequests()
    let statsCount = 0
    let todoCount = 0
    let pageCount = 0
    const offStats = net.hook(isStats, async () => {
      statsCount += 1
      if (statsCount === 1) {
        return {
          delay: 1600,
          body: {
            totalCount: 999,
            statusCounts: [0, 1, 2, 3, 4, 5, 6, 7].map((s) => ({ status: s, count: 99 })),
            inFlightCount: 999,
            approvedCount: 999,
            approvedAmount: '9999.99',
          },
        }
      }
      return null
    })
    const offTodo = net.hook(isTodo, async () => {
      todoCount += 1
      if (todoCount === 1) return { delay: 1900, body: { list: [], total: 77 } }
      return null
    })
    const offPage = net.hook(isPageAny, async () => {
      pageCount += 1
      if (pageCount === 1) return { fail: { msg: '列表先失败' } }
      return null
    })
    await gotoProcurement()
    await page.waitFor(`(document.querySelector('.load-error__text')?.textContent || '').includes('列表先失败')`, { label: '列表先失败' })
    await page.clickText('.load-error button', '重试')
    await waitProcurementCount(first.total)
    await waitSummary(real)
    await waitRows(first.list)
    await sleep(2300)
    await page.waitSettled()
    const sum = await readSummary()
    eq('旧统计成功不覆盖最新统计（值）', summaryValues(sum), [real.todo, real.inFlight, real.change, real.approved])
    eq('旧统计成功不覆盖最新统计（hint）', sum.map((x) => x.hint), [procSummaryHints(sum, todoRes.ok)[0], real.inFlightHint, real.changeHint, real.approvedHint])
    eq('旧待办成功不覆盖最新待办（值）', sum[0].value, real.todo)
    check('D4 UI 待我审批 = 真实待办 total（非零）', sum[0].value === String(todoRes.data?.total) && sum[0].value !== '0', { ui: sum[0].value, total: todoRes.data?.total, meta: apiMeta(todoRes) })
    const tb = await readToolbar()
    eq('旧响应后待办真实成功 → 无重试', tb.retryVisible, false, { meta: apiMeta(todoRes) })
    eq('旧响应后统计错误不残留', sum.map((x) => x.hint).some((h) => h === '统计没取到'), false)
    eq('旧响应后无错误条', tb.error, '')
    eq('统计请求次数=2', statsRequests().length, 2)
    eq('待办请求次数=2', todoRequests().length, 2)
    offStats()
    offTodo()
    offPage()
  }
  /* D5：最新统计失败覆盖旧成功；旧待办失败不污染最新待办 */
  {
    net.clear()
    const token = await loginAs(USERS.dept)
    const stats = await apiStats(token)
    const todoRes = await apiTodo(token)
    observe('race/D5 todo-page', todoRes)
    assertRealTodoSuccess('D5', todoRes)
    const real = expectedProcSummary(stats, todoRes)
    const first = await apiProcPage(token)
    clearRequests()
    let statsCount = 0
    let todoCount = 0
    let pageCount = 0
    const offStats = net.hook(isStats, async () => {
      statsCount += 1
      if (statsCount === 1) return { delay: 1700, then: 'continue' }
      return { fail: { msg: '最新统计失败' } }
    })
    const offTodo = net.hook(isTodo, async () => {
      todoCount += 1
      if (todoCount === 1) return { delay: 1500, then: 'fail', fail: { msg: '旧待办失败' } }
      return null
    })
    const offPage = net.hook(isPageAny, async () => {
      pageCount += 1
      if (pageCount === 1) return { fail: { msg: '列表先失败' } }
      return null
    })
    await gotoProcurement()
    await page.waitFor(`(document.querySelector('.load-error__text')?.textContent || '').includes('列表先失败')`, { label: '列表先失败' })
    await page.clickText('.load-error button', '重试')
    await waitProcurementCount(first.total)
    await waitRows(first.list)
    await page.waitFor(`(() => { const v = (document.querySelector('.summary__item .summary__value')?.textContent || '').trim(); return v === ${JSON.stringify(real.todo)}; })()`, { label: '待办最新成功' })
    await page.waitFor(`Array.from(document.querySelectorAll('.toolbar button')).some((b) => (b.textContent || '').includes('统计没取到'))`, { label: '统计失败重试按钮' })
    await sleep(2300)
    await page.waitSettled()
    const sum = await readSummary()
    eq('最新统计失败覆盖旧成功（在途 —）', sum[1].value, '—')
    eq('最新统计失败覆盖旧成功（已审批 —）', sum[3].value, '—')
    eq('最新统计失败：待我改 hint', sum[2].hint, '统计没取到')
    eq('最新统计失败：在途 hint', sum[1].hint, '已提交 — · 审批中 —')
    eq('旧待办失败不污染最新待办（值）', sum[0].value, real.todo)
    eq('旧待办失败不污染最新待办（hint）', sum[0].hint, '本人采购待办（仅采购流程）', { meta: apiMeta(todoRes) })
    check('D5 UI 待我审批 = 真实待办 total（非零）', sum[0].value === String(todoRes.data?.total) && sum[0].value !== '0', { ui: sum[0].value, total: todoRes.data?.total, meta: apiMeta(todoRes) })
    const tb = await readToolbar()
    eq('未知态显示重试按钮', tb.retryVisible, true)
    eq('旧失败后无列表错误条', tb.error, '')
    eq('统计请求次数=2', statsRequests().length, 2)
    eq('待办请求次数=2', todoRequests().length, 2)
    offStats()
    offTodo()
    offPage()
  }
  net.clear()
}

/* ── 场景 E：五身份实登 + 可见范围/分页（自/组/全/财务/维护） ──────────── */
async function scenarioRoles() {
  net.clear()
  const totals = {}
  const who = [
    ['self', USERS.self],
    ['dept', USERS.dept],
    ['all', USERS.all],
    ['finance', USERS.finance],
    ['maint', USERS.maint],
  ]
  for (const [key, user] of who) {
    const token = await loginAs(user)
    const stats = await apiStats(token)
    const todoRes = await apiTodo(token)
    observe(`roles/${key} todo-page`, todoRes)
    /* 只有 dept（qa9002）有 bpm:task:query。有权限者必须真实成功（QA 已预置一条采购待办），
     * 失败/空体/非 JSON/缺 total 直接判失败，不接受回落到「待办未知」的降级分支；
     * 无权限者必须业务码 403，UI 显示未知（— / 待办没取到），不是 0。 */
    const canQueryTodo = key === 'dept'
    if (canQueryTodo) {
      assertRealTodoSuccess(key, todoRes)
    } else {
      eq(`${key} 无 bpm:task:query → 业务码 403（不冒充 0）`, [todoRes.ok, todoRes.status, todoRes.code], [false, 200, 403], { meta: apiMeta(todoRes) })
    }
    const exp = expectedProcSummary(stats, todoRes)
    const first = await apiProcPage(token)
    const total = first.total
    totals[key] = total
    clearRequests()
    await gotoProcurement()
    await waitProcurementCount(total)
    await waitSummary(exp)
    await waitRows(first.list)
    await page.waitSettled()
    const sum = await readSummary()
    eq(`${key} 摘要 = 本人统计/待办聚合`, summaryValues(sum), [exp.todo, exp.inFlight, exp.change, exp.approved])
    eq(`${key} 待我审批 hint`, sum[0].hint, procSummaryHints(sum, todoRes.ok)[0])
    if (canQueryTodo) {
      check(`${key} UI 待我审批 = 真实待办 total`, sum[0].value === String(todoRes.data?.total), { ui: sum[0].value, total: todoRes.data?.total, meta: apiMeta(todoRes) })
      eq(`${key} 待我审批 hint（有权限真实待办）`, sum[0].hint, '本人采购待办（仅采购流程）', { meta: apiMeta(todoRes) })
    } else {
      eq(`${key} 待我审批显示未知 —（不是 0）`, sum[0].value, '—')
      eq(`${key} 待我审批 hint（无权限显示 待办没取到）`, sum[0].hint, '待办没取到')
    }
    const tb = await readToolbar()
    eq(`${key} 列表总数 = 服务端 total`, tb.count, `${total} 张`)
    eq(`${key} 行 = 服务端第一页`, (await readRows()).map((r) => r.no), first.list.map((r) => r.applicationNo))
    eq(`${key} 分页页数 = ceil(total/20)`, tb.pages.length, Math.ceil(total / 20))
    eq(`${key} 分页总数文案`, tb.totalText, `共 ${total} 条`)
    eq(`${key} 无错误条`, tb.error, '')
    eq(`${key} 统计重试按钮与权限一致`, tb.retryVisible, !canQueryTodo, { meta: apiMeta(todoRes) })
    eq(`${key} 默认筛选=全部`, await readActiveFilter(), '全部')
    await shot(`13-role-${key}.png`)
    if (key === 'all') {
      eq('QA 全队 138 张 = 7 页', [total, Math.ceil(total / 20)], [138, 7])
      clearRequests()
      await page.clickText('.pager .el-pager li', '7')
      const lastPage = await apiProcPage(token, { pageNo: 7 })
      await waitRows(lastPage.list)
      await page.waitFor(`(document.querySelector('.pager .el-pager li.is-active')?.textContent || '').trim() === '7'`, { label: '第 7 页高亮' })
      await page.waitSettled()
      eq('末页行数 18（138 = 7×20 余 18）', (await readRows()).length, 18)
      eq('末页行 = 服务端第 7 页', (await readRows()).map((r) => r.no), lastPage.list.map((r) => r.applicationNo))
      eq('末页请求 pageNo=7', pageParamsOf(procurementPageRequests()[0].url).get('pageNo'), '7')
      await shot('15-role-all-page7.png')
      clearRequests()
      await clickSegment('状态筛选', '在途')
      const inFlight = await apiProcPage(token, { businessStatuses: [1, 2] })
      await waitProcurementCount(stats.inFlightCount)
      await waitRows(inFlight.list)
      await page.waitSettled()
      eq('全队 在途 多值重复 key', pageParamsOf(procurementPageRequests()[0].url).getAll('businessStatuses'), ['1', '2'])
      eq('全队 在途 总数 = 统计', inFlight.total, stats.inFlightCount)
      eq('全队 在途 行 = 服务端', (await readRows()).map((r) => r.no), inFlight.list.map((r) => r.applicationNo))
      eq('全队 在途 多状态说明', (await readToolbar()).note, oracle.multiStatusNote(2))
      eq('全队 在途 筛选后回第一页', pageParamsOf(procurementPageRequests()[0].url).get('pageNo'), '1')
      await shot('16-role-all-inflight.png')
    }
  }
  eq('五身份列表总数（self/dept/all/finance/maint = 60/100/138/138/100）', [totals.self, totals.dept, totals.all, totals.finance, totals.maint], [60, 100, 138, 138, 100])
  truthy('可见范围有序 self < dept < all', totals.self < totals.dept && totals.dept < totals.all)
  eq('财务与全队同范围（138）', totals.finance, totals.all)
  eq('维护与本组同范围（DEPT=100）', totals.maint, totals.dept)
}

/* ── 场景 F：概览/采购失败态与重试清错（不冒充 0） ─────────────────────── */
async function scenarioFaults() {
  net.clear()
  /* F1：概览三块数据全失败 → 未知/没取到 + 重试；重试成功后旧错误不残留 */
  {
    const token = await loginAs(USERS.self)
    const stats = await apiStats(token)
    const todoRes = await apiTodo(token)
    const inFlight = await apiProcPage(token, { businessStatuses: [1, 2] })
    clearRequests()
    const off = net.hook(
      (url) => isStats(url) || isTodo(url) || isPageAny(url) || url.includes('/foray/schedule/list-by-user-and-period'),
      async (url) => {
        if (isStats(url)) return { fail: { msg: '统计接口挂了' } }
        if (isTodo(url)) return { fail: { msg: '待办接口挂了' } }
        if (isPageAny(url)) return { fail: { msg: '在途接口挂了' } }
        return { fail: { msg: '日程接口挂了' } }
      },
    )
    await page.goto('/overview')
    await overviewCardReady('procurement')
    await page.waitFor(`(document.querySelector('[data-card="procurement"] .bento__meta')?.textContent || '').trim() === '采购在途暂未取到'`, { label: '采购卡 meta 未取到' })
    /* DsEmptyState 是异步组件：卡片先渲染、空态稍后才挂载，meta 变成未取到不等于空态已渲染 */
    await page.waitFor(`(() => { const card = document.querySelector('[data-card="procurement"]'); return !!(card?.querySelector('.empty__title') && card?.querySelector('.empty__desc') && card?.querySelector('.empty__action')); })()`, { label: '采购卡失败空态渲染' })
    const proc = await readCard('procurement')
    eq('采购卡失败空态标题', proc.emptyTitle, '采购在途暂未取到。')
    eq('采购卡失败空态描述=统一降级模板（不泄漏后端原文）', proc.emptyDesc, '服务暂时不可用，请稍后重试（没取到不等于没有在途单据）')
    eq('采购卡失败空态动作=重试', proc.emptyAction, '重试')
    const todo = await readCard('todo')
    eq('待办卡失败 meta 不冒充 0', todo.meta, '— 个未完成')
    eq('待办卡失败空态标题', todo.emptyTitle, '今天待办暂未取到。')
    eq('待办卡失败空态描述=统一降级模板（不泄漏后端原文）', todo.emptyDesc, '服务暂时不可用，请稍后重试（没取到不等于没有待办）')
    eq('待办卡失败空态动作=重试', todo.emptyAction, '重试')
    const reminder = await readCard('reminder')
    eq('提醒卡失败空态标题', reminder.emptyTitle, '最近提醒暂未取到。')
    eq('提醒卡失败空态动作=重试', reminder.emptyAction, '重试')
    const footer = await readOverviewFooter()
    eq('概览页脚失败显示 —（不冒充 0）', footer, ['审批在途 — 张', '我的采购待办 — 个'])
    await shot('11-overview-fault.png')

    off()
    await page.click('[data-card="procurement"] .empty__action')
    await page.waitFor(`(document.querySelector('[data-card="procurement"] .bento__meta')?.textContent || '').trim() === ${JSON.stringify(oracle.procurementMeta(stats))}`, { label: '采购卡重试恢复' })
    const procOk = await readCard('procurement')
    eq('采购卡重试后行 = 在途前 4 条', procOk.rows.map((r) => r.no), inFlight.list.slice(0, 4).map((r) => r.applicationNo))
    eq('采购卡重试后空态消失', procOk.emptyTitle, '')
    await page.click('[data-card="todo"] .empty__action')
    await page.waitFor(`(document.querySelector('[data-card="todo"] .empty__title')?.textContent || '').trim() !== '今天待办暂未取到。'`, { label: '待办卡重试恢复' })
    await page.click('[data-card="reminder"] .empty__action')
    await page.waitFor(`(document.querySelector('[data-card="reminder"] .empty__title')?.textContent || '').trim() !== '最近提醒暂未取到。'`, { label: '提醒卡重试恢复' })
    await page.waitSettled({ quietMs: 500 })

    const now2 = new Date()
    const ws = oracle.startOfWeek(now2)
    const raw2 = await api.getData('/foray/schedule/list-by-user-and-period', token, {
      rangeStart: oracle.toLocalDateTime(oracle.addDays(ws, -1)),
      rangeEnd: '9999-12-31 23:59:59',
    })
    const b2 = oracle.expectedScheduleBuckets(raw2, now2)
    const todoCard = await readCard('todo')
    eq('待办卡重试后 meta = 今日未完成数', todoCard.meta, oracle.todoMetaText(b2.todayItems))
    eq('待办卡重试后空态消失', todoCard.emptyTitle, '')
    const remCard = await readCard('reminder')
    eq('提醒卡重试后行 = 全部未来前 2 条', remCard.rows.map((r) => r.title), b2.futureItems.slice(0, 2).map((i) => i.name))
    eq('提醒卡重试后空态消失', remCard.emptyTitle, '')
    const footer2 = await readOverviewFooter()
    const wantTodo = todoRes.ok ? String(todoRes.data?.total) : '—'
    eq('重试后页脚 = 统计 inFlightCount / 限定流程待办', footer2, [`审批在途 ${stats.inFlightCount} 张`, `我的采购待办 ${wantTodo} 个`])
    const gridText = await page.eval(`(document.querySelector('.bento-grid')?.textContent || '')`)
    check('重试后无「暂未取到」残留', !gridText.includes('暂未取到'), gridText.slice(0, 200))
    check('重试后无「没取到不等于」残留', !gridText.includes('没取到不等于'), gridText.slice(0, 200))
    await shot('12-overview-retry.png')
  }

  /* F2：采购页列表/统计/待办全失败 → 没取到 + 重试清错 */
  {
    net.clear()
    const token = await loginAs(USERS.self)
    const stats = await apiStats(token)
    const todoRes = await apiTodo(token)
    const real = expectedProcSummary(stats, todoRes)
    const first = await apiProcPage(token)
    clearRequests()
    const off = net.hook(
      (url) => isStats(url) || isTodo(url) || isPageAny(url),
      async (url) => {
        if (isStats(url)) return { fail: { msg: '统计接口挂了' } }
        if (isTodo(url)) return { fail: { msg: '待办接口挂了' } }
        return { fail: { msg: '列表接口挂了' } }
      },
    )
    await gotoProcurement()
    await page.waitFor(`(document.querySelector('.load-error__text')?.textContent || '').includes('列表接口挂了')`, { label: '列表失败错误条' })
    await waitSummaryVals(['—', '—', '—', '—'])
    const tb = await readToolbar()
    eq('列表失败错误条含后端原文', tb.error, '单据没取到：列表接口挂了')
    eq('列表失败计数 —', tb.count, '—')
    eq('列表失败不显示分页器', tb.pager, false)
    eq('列表失败时不渲染假列表', (await page.count('.plist .el-table__row')) + (await page.count('.plist .row')), 0)
    eq('统计/待办失败时重试可见', tb.retryVisible, true)
    const sumFail = await readSummary()
    eq('统计失败不冒充 0（在途/已审批 —）', [sumFail[1].value, sumFail[3].value], ['—', '—'])
    eq('统计失败 hint', [sumFail[1].hint, sumFail[2].hint], ['已提交 — · 审批中 —', '统计没取到'])
    eq('待办失败 hint', sumFail[0].hint, '待办没取到')
    await shot('08-procurement-fault.png')
    off()
    clearRequests()
    await page.clickText('.load-error button', '重试')
    await waitProcurementCount(first.total)
    await waitSummary(real)
    await waitRows(first.list)
    await page.waitSettled()
    const tb2 = await readToolbar()
    eq('重试后无错误条', tb2.error, '')
    eq('重试后列表恢复真实数据', (await readRows()).map((r) => r.no), first.list.map((r) => r.applicationNo))
    eq('重试后行数 20', (await readRows()).length, 20)
    const sum2 = await readSummary()
    eq('重试后摘要 = 真实聚合', summaryValues(sum2), [real.todo, real.inFlight, real.change, real.approved])
    eq('重试后旧错误不残留（待办 403 → 重试仍可见）', tb2.retryVisible, true, { meta: apiMeta(todoRes) })
    eq('重试后统计/待办各重新请求一次', [statsRequests().length, todoRequests().length], [1, 1])
    await shot('09-procurement-retry.png')
  }

  /* F3：仅统计失败 → 列表照常、摘要未知 + 重试恢复（不冒充 0） */
  {
    net.clear()
    const token = await loginAs(USERS.self)
    const stats = await apiStats(token)
    const todoRes = await apiTodo(token)
    const real = expectedProcSummary(stats, todoRes)
    const first = await apiProcPage(token)
    clearRequests()
    const off = net.hook(isStats, async () => ({ fail: { msg: '统计接口挂了' } }))
    await gotoProcurement()
    await waitProcurementCount(first.total)
    await waitRows(first.list)
    await waitSummaryVals(['—', '—', '—', '—'])
    await page.waitSettled()
    const tb = await readToolbar()
    eq('仅统计失败：列表照常展示', (await readRows()).map((r) => r.no), first.list.map((r) => r.applicationNo))
    eq('仅统计失败：计数仍为真实 total', tb.count, `${first.total} 张`)
    eq('仅统计失败：出现重试按钮', tb.retryVisible, true)
    const sum = await readSummary()
    eq('仅统计失败：摘要未知不冒充 0', summaryValues(sum), ['—', '—', '—', '—'])
    eq('仅统计失败：待我改 hint', sum[2].hint, '统计没取到')
    off()
    clearRequests()
    await page.clickText('.toolbar button', '统计没取到，重试')
    await waitSummary(real)
    await page.waitSettled()
    const tb2 = await readToolbar()
    eq('重试统计成功后清错（待办 403 → 重试仍可见）', tb2.retryVisible, true, { meta: apiMeta(todoRes) })
    const sum2 = await readSummary()
    eq('重试统计成功后无统计错误残留', sum2.map((x) => x.hint).includes('统计没取到'), false)
    eq('统计重试同时刷新列表/统计/待办', [procurementPageRequests().length, statsRequests().length, todoRequests().length], [1, 1, 1])
    eq('重试后摘要 = 真实聚合', summaryValues(await readSummary()), [real.todo, real.inFlight, real.change, real.approved])
  }
  net.clear()
}

/* ── 主流程 ───────────────────────────────────────────────────────────── */
async function scenarioWorkbench() {
  net.clear()
  clearRequests()
  const token = await loginAs(USERS.dept)
  const button = `Array.from(document.querySelectorAll('button')).find(b => /^今日签[到退]$/.test(b.textContent.trim()))`
  await page.waitFor(`!!(${button})`, { label: 'qa9002 今日打卡可用' })
  const text = await page.eval(`(${button}).textContent.trim()`)
  // 只认“当前可见”的确认框：取消后的旧弹窗可能仍在退场动画中，不能让它抢走下一次点击
  const visibleBoxes = `Array.from(document.querySelectorAll('.el-message-box')).filter((box) => {
    const style = getComputedStyle(box);
    const rect = box.getBoundingClientRect();
    return style.display !== 'none' && style.visibility !== 'hidden' && rect.width > 0 && rect.height > 0;
  })`
  await page.clickText('button', text)
  await page.waitFor(`(() => { const boxes = ${visibleBoxes}; return boxes.length === 1 && boxes[0].textContent.includes('确认${text.slice(2)}？'); })()`, { label: '明确确认动作' })
  await shot('oa08-confirm.png')
  await page.clickVisible('.el-message-box__btns button:not(.el-button--primary)')
  await page.waitFor(`(${visibleBoxes}).length === 0`, { label: '取消后旧弹窗退场' })
  await page.waitSettled({ quietMs: 500 })
  const posts = () => reqs('/foray/attendance/punch').filter(r => r.method === 'POST').length
  eq('取消不发打卡请求', posts(), 0)
  await page.clickText('button', text)
  await page.waitFor(`(() => { const boxes = ${visibleBoxes}; return boxes.length === 1 && boxes[0].textContent.includes('确认${text.slice(2)}？') && !!boxes[0].querySelector('.el-message-box__btns .el-button--primary'); })()`, { label: '再次确认' })
  await page.clickVisible('.el-message-box__btns .el-button--primary')
  await page.waitFor(() => posts() === 1, { label: '确认后发出打卡请求' })
  await page.waitFor(`(${visibleBoxes}).length === 0`, { label: '确认后弹窗退场' })
  await page.waitSettled({ quietMs: 800 })
  eq('确认仅发一次', posts(), 1)
  const monday = oracle.toLocalDateTime(oracle.startOfWeek(new Date())).slice(0, 10)
  clearRequests()
  await page.clickText('a', '看本周缺口')
  await page.waitFor(`location.pathname === '/attendance' && new URLSearchParams(location.search).get('weekStart') === '${monday}'`, { label: '落到本周考勤' })
  await page.waitSettled({ quietMs: 500 })
  check('周缺口按对应周查接口', reqs('/attendance/week/my').some(r => searchParamsOf(r.url).get('weekStart') === monday))
  await page.goto('/overview')
  const todos = await api.getData('/bpm/task/todo-page', token, { pageNo: 1, pageSize: 10 })
  truthy('qa9002 有在途任务', todos.list.length)
  await page.waitFor(`!!document.querySelector('a[href="/approvals?box=todo"]')`, { label: '我的待办入口' })
  await page.click('a[href="/approvals?box=todo"]')
  await page.waitFor(`location.pathname === '/approvals' && new URLSearchParams(location.search).get('box') === 'todo' && Array.from(document.querySelectorAll('[data-task-id]')).some(el => el.dataset.taskId === ${JSON.stringify(String(todos.list[0].id))})`, { label: '本人待办列表含真实任务' })
  await shot('oa08-todo.png')
  await page.click('[data-task-id]')
  await page.waitFor(`!!document.querySelector('.el-drawer ol li') && !!document.querySelector('.el-drawer textarea[placeholder="审批意见"]')`, { label: '处理人可见历史和审批意见' })
  await shot('oa09-history.png')
  /* OA-09：四箱逐一切换证据。只读访问，逐箱核对真实接口的请求参数、列表/空态与总数，全程不审批、不改派、不抄送。 */
  await page.click('.el-drawer__close-btn')
  await page.waitFor(`(() => { const d = document.querySelector('.el-drawer'); return !d || d.getBoundingClientRect().width === 0; })()`, { label: '关闭流程记录抽屉' })
  const readBox = () => page.eval(`(() => {
    const norm = (s) => (s || '').replace(/\\s+/g, ' ').trim();
    const nav = Array.from(document.querySelectorAll('a')).filter((a) => /^\\/approvals\\?box=(todo|done|mine|copy)$/.test(a.getAttribute('href') || ''));
    return {
      box: new URLSearchParams(location.search).get('box'),
      active: nav.filter((a) => a.querySelector('.el-button--primary')).map((a) => norm(a.textContent)),
      ids: Array.from(document.querySelectorAll('article [data-task-id]')).map((el) => el.dataset.taskId),
      labels: Array.from(document.querySelectorAll('article')).map((a) => norm(a.textContent)),
      empty: norm(document.querySelector('.empty__title, .el-empty__description')?.textContent),
      total: norm(document.querySelector('.el-pagination__total')?.textContent),
      alert: norm(document.querySelector('.el-alert')?.textContent),
    };
  })()`)
  const totalOf = (text) => {
    const m = String(text || '').replace(/,/g, '').match(/(\d+)/)
    return m ? Number(m[1]) : null
  }
  const boxRows = (rows, byTask) => Array.from(new Map((rows || []).map((row) => [byTask && row.taskId ? row.taskId : row.id, row])).values())
  const expectBox = async (def, response, label) => {
    const expected = boxRows(response.list, def.byTask)
    await page.waitFor(async () => {
      const dom = await readBox()
      if (dom.box !== def.key) return false
      if (!expected.length) return dom.empty === '暂无记录' && dom.ids.length === 0
      return dom.ids.length === expected.length && dom.ids.every((id, i) => id === String(expected[i].id))
    }, { label: `OA09 ${label}：页面数据/空态与接口一致` })
    const dom = await readBox()
    const ids = expected.map((row) => String(row.id))
    const names = expected.map((row) => row.processInstance?.name ?? row.processInstanceName ?? row.name).filter(Boolean)
    eq(`OA09 ${label}：URL 与激活箱一致`, [dom.box, dom.active], [def.key, [def.label]])
    eq(`OA09 ${label}：接口响应与页面行一致`, dom.ids, ids)
    eq(`OA09 ${label}：页面呈现接口任务编号`, ids.every((id) => dom.labels.some((t) => t.includes('#' + id))), true)
    eq(`OA09 ${label}：页面呈现接口任务名`, names.every((name) => dom.labels.join(' ').includes(String(name).replace(/\s+/g, ' ').trim())), true)
    eq(`OA09 ${label}：空态与接口一致`, [dom.empty === '暂无记录', dom.ids.length], [!ids.length, ids.length])
    /* WorkPage 空列表不渲染分页（DsEmptyState 接管空态），空态时 total=0 由接口契约保证 */
    eq(`OA09 ${label}：分页总数与接口一致`, ids.length ? totalOf(dom.total) : (dom.total ? totalOf(dom.total) : 0), response.total)
    check(`OA09 ${label}：无加载错误`, !dom.alert, dom.alert)
  }
  const firstTodoRequest = reqs('/bpm/task/todo-page').filter((r) => searchParamsOf(r.url).get('pageSize') === '10')
  eq('OA09 待办：首屏请求对应接口与首页参数', [firstTodoRequest.length, firstTodoRequest.map((r) => [searchParamsOf(r.url).get('pageNo'), searchParamsOf(r.url).get('pageSize'), r.method])], [1, [['1', '10', 'GET']]])
  await expectBox({ key: 'todo', label: '待办', byTask: true }, todos, '待办（首屏）')
  const boxes = [
    { key: 'done', label: '已办', path: '/bpm/task/done-page', byTask: false },
    { key: 'mine', label: '我发起的', path: '/bpm/process-instance/my-page', byTask: false },
    { key: 'copy', label: '抄送', path: '/bpm/process-instance/copy/page', byTask: false },
    { key: 'todo', label: '待办', path: '/bpm/task/todo-page', byTask: true },
  ]
  let firstTodo = todos.list[0]
  let todoAfter = null
  for (const def of boxes) {
    const response = await api.getData(def.path, token, { pageNo: 1, pageSize: 10 })
    clearRequests()
    await page.clickText('a', def.label)
    await page.waitFor(`location.pathname === '/approvals' && new URLSearchParams(location.search).get('box') === ${JSON.stringify(def.key)}`, { label: `切换到${def.label}` })
    await page.waitFor(() => reqs(def.path).length > 0, { label: `${def.label}请求对应接口` })
    await page.waitSettled({ quietMs: 350 })
    const sent = reqs(def.path)
    const query = sent.length ? searchParamsOf(sent[0].url) : null
    eq(`OA09 ${def.label}：切换请求唯一且分页参数正确`, [sent.length, sent.map((r) => r.method), query?.get('pageNo'), query?.get('pageSize')], [1, ['GET'], '1', '10'])
    eq(`OA09 ${def.label}：切换只读无审批写请求`, reqs('/bpm/').filter((r) => r.method !== 'GET').length, 0)
    await expectBox(def, response, def.label)
    await shot(`oa09-box-${def.key}.png`)
    if (def.key === 'todo') {
      firstTodo = response.list[0]
      todoAfter = response
    }
  }
  eq('OA09 四箱往返后待办列表与首屏一致', boxRows(todoAfter?.list, true).map((row) => String(row.id)), boxRows(todos.list, true).map((row) => String(row.id)))
  const history = await api.getData('/bpm/task/list-by-process-instance-id', token, { processInstanceId: firstTodo.processInstanceId })
  truthy('OA09 回待办后首条任务有流程历史', history.length)
  const opened = await page.eval(`(() => {
    const b = Array.from(document.querySelectorAll('article [data-task-id]')).find((el) => el.dataset.taskId === ${JSON.stringify(String(firstTodo.id))});
    if (!b) return 'missing';
    b.click();
    return 'clicked';
  })()`)
  if (opened !== 'clicked') throw new Error(`OA09 回待办后打开历史失败（${opened}）`)
  await page.waitFor(`(() => {
    const d = document.querySelector('.el-drawer');
    if (!d) return false;
    const r = d.getBoundingClientRect();
    return r.width > 0 && r.height > 0 && d.querySelectorAll('ol li').length === ${history.length};
  })()`, { label: 'OA09 回待办历史可见且条数与接口一致' })
  await page.waitFor(`!!document.querySelector('.el-drawer textarea[placeholder="审批意见"]')`, { label: 'OA09 回待办处理人仍可见审批意见' })
  await shot('oa09-box-todo-history.png')
}

async function scenarioNotice() {
  const token = await loginAs(USERS.self)
  const list = await api.getData('/system/notice/my-page', token, { pageNo: 1, pageSize: 10 })
  const notice = list.list.find(r => r.title === 'QA-OA10')
  await page.goto('/notices?id=' + notice.id)
  await page.waitFor(`document.querySelector('.el-drawer')?.textContent.includes('确认已阅')`, { label: '重要公告待确认' })
  check('普通成员无实名回执按钮', !(await page.eval(`document.querySelector('.el-drawer').textContent.includes('实名回执')`)))
  const read = await api.getData('/system/notice/my-get', token, { id: notice.id })
  eq('阅读不自动确认', [read.read, read.confirmed], [true, false])
  await page.clickText('.el-drawer button', '确认已阅')
  await page.waitFor(`document.querySelector('.el-drawer')?.textContent.includes('已确认')`, { label: '显式确认' })
  await shot('oa10-confirmed.png')
}

async function scenarioRequest() {
  const token = await loginAs(USERS.self)
  // before 已落盘唯一 QA-OA11a 申请 ID：浏览器只撤回该目标，不能按列表首条/任意 PENDING 命中别的申请。
  const tracked = Number(await readApiState('oa11a-rid'))
  truthy('OA11a 唯一申请 ID 已由 before 落盘', Number.isInteger(tracked) && tracked > 0, { tracked })
  const before = await api.getData('/foray/attendance/request/get', token, { id: tracked })
  eq('撤回前唯一申请为 QA-OA11a 待审批', [before.id, before.reason, before.status], [tracked, 'QA-OA11a', 'PENDING'])
  const list = await api.getData('/foray/attendance/request/my-page', token, { pageNo: 1, pageSize: 100 })
  const row = list.list.find(r => r.id === tracked)
  eq('本人分页含同一待审批申请', [row?.id, row?.status], [tracked, 'PENDING'])
  await page.goto('/requests?id=' + tracked)
  await page.waitFor(`document.querySelector('.el-drawer')?.textContent.includes('审批中')`, { label: '本人假勤待审批' })
  check('详情抽屉为同一申请', await page.eval(`document.querySelector('.el-drawer')?.textContent.includes('QA-OA11a')`))
  await shot('oa11a-before-withdraw.png')
  await page.clickText('.el-drawer button', '撤回')
  await page.waitSettled({ quietMs: 600 })
  await page.waitFor(`document.querySelector('.el-drawer')?.textContent.includes('已撤回')`, { label: '本人假勤申请显示已撤回' })
  await shot('oa11a-after-withdraw.png')
  const item = await api.getData('/foray/attendance/request/get', token, { id: tracked })
  eq('本人撤回同一申请', [item.id, item.status], [tracked, 'WITHDRAWN'])
  writeFileSync(join(EVIDENCE_DIR, '..', 'api', 'oa11a-browser-withdrawn'), String(tracked))
}

async function scenarioMembers() {
  net.clear()
  clearRequests()
  await loginAs('qa9010')
  await page.goto('/members')
  await page.waitFor(`!!document.querySelector('input[placeholder="搜索成员"]')`, { label: '通讯录页面' })
  await page.fill('input[placeholder="搜索成员"]', '9013')
  await page.waitFor(`document.body.textContent.includes('暂无记录')`, { label: '停用 9013 默认不可见' })

  await page.clickText('button', '入队')
  await waitVisibleDialog('入队')
  await fillDialogField('入队', '用户 ID', '9013')
  await selectDialogOption('入队', '目标部门', 'QA二部')
  await fillDialogPlaceholder('入队', '操作原因', 'QA-OA15UI入队')
  await shot('oa15-join-dialog.png')
  await clickDialogButton('入队', '确认办理')
  await waitDialogClosed('入队')
  await page.waitFor(`Array.from(document.querySelectorAll('article')).some((a) => (a.textContent || '').includes('#9013') && (a.textContent || '').includes('QA二部'))`, { label: '入队后 9013 出现在二部' })

  await memberRowAction(9013, '转组')
  await waitVisibleDialog('转组')
  await selectDialogOption('转组', '目标部门', 'QA一部')
  await fillDialogPlaceholder('转组', '操作原因', 'QA-OA15UI转组')
  await clickDialogButton('转组', '确认办理')
  await waitDialogClosed('转组')
  await page.waitFor(`Array.from(document.querySelectorAll('article')).some((a) => (a.textContent || '').includes('#9013') && (a.textContent || '').includes('QA一部'))`, { label: '转组后 9013 出现在一部' })

  await memberRowAction(9013, '离队')
  await waitVisibleDialog('离队')
  await fillDialogPlaceholder('离队', '操作原因', 'QA-OA15UI离队')
  await clickDialogButton('离队', '确认办理')
  await waitDialogClosed('离队')
  await page.waitFor(`!Array.from(document.querySelectorAll('article')).some((a) => (a.textContent || '').includes('#9013'))`, { label: '离队后 9013 离开通讯录' })
  await shot('oa15-after-leave.png')

  const selfToken = await api.login(USERS.self, DEFAULT_PASSWORD)
  const adminToken = await api.login('admin', DEFAULT_PASSWORD)
  const requests = await api.getData('/foray/attendance/request/my-page', selfToken, { pageNo: 1, pageSize: 100 })
  const pending = requests.list.find((r) => r.reason === 'QA-OA11a' && r.status === 'PENDING')
  truthy('OA11a 仍为待审批供交接', pending?.processInstanceId)
  const pid = pending.processInstanceId
  // 任务被 oa15.py 前置改派给 9004；qa9004 按契约无 BPM 任务查询权限，不能再用它的 token 查待办。
  // 这里用有 bpm:task:query + manager-query 的合成 admin 只读真实任务列表，核对当前处理人。
  const tasks = await api.getData('/bpm/task/list-by-process-instance-id', adminToken, { processInstanceId: pid })
  const task = tasks.find((t) => t.status === 1)
  truthy('待交接的在途任务存在', task?.id)
  check('浏览器交接前任务处理人为 9004', String(task.assigneeUser?.id) === '9004')

  await page.clickText('button', '交接')
  await waitVisibleDialog('交接')
  await fillDialogField('交接', '在途任务 ID', String(task.id))
  await fillDialogField('交接', '接收人 ID', '9002')
  await fillDialogPlaceholder('交接', '操作原因', 'QA-OA15UI交接')
  await shot('oa15-handover-dialog.png')
  await clickDialogButton('交接', '确认办理')
  await waitDialogClosed('交接')
  await page.waitSettled({ quietMs: 600 })

  const deptToken = await api.login(USERS.dept, DEFAULT_PASSWORD)
  const newTodo = await api.getData('/bpm/task/todo-page', deptToken, { pageNo: 1, pageSize: 100 })
  check('浏览器交接后 9002 持有任务', newTodo.list.some((t) => t.processInstanceId === pid && String(t.id) === String(task.id)))
  // 9004 无任务查询权不能由它验证“失去任务”；由 admin 读同一任务，确认处理人已从 9004 改派为 9002。
  const finalTasks = await api.getData('/bpm/task/list-by-process-instance-id', adminToken, { processInstanceId: pid })
  const finalTask = finalTasks.find((t) => String(t.id) === String(task.id))
  check('浏览器交接后任务处理人为 9002（9004 已失去任务）', String(finalTask?.assigneeUser?.id) === '9002' && finalTask?.status === 1)
  await shot('oa15-after-handover.png')
}

async function scenarioAttendanceSettlement() {
  net.clear()
  clearRequests()
  const week = await readApiState('.oa11b-week')
  await loginAs(USERS.self)
  await page.goto('/attendance?weekStart=' + week)
  await page.waitFor(`!!document.querySelector('[data-testid="settlement"]') && document.querySelector('[data-testid="settlement"]').textContent.includes('缺口 1h')`, { label: 'OA11b 结算条' })
  const text = await page.eval(`document.querySelector('[data-testid="settlement"]').textContent.replace(/\\s+/g, ' ').trim()`)
  for (const expected of ['实际 15h', '有效 15h', '目标 16h', '缺口 1h', '未达标']) {
    includes(`周结算条含 ${expected}`, text, expected)
  }
  check('历史周视图按 weekStart 查接口', reqs('/attendance/week/my').some((r) => searchParamsOf(r.url).get('weekStart') === week))
  await shot('oa11b-settlement.png')
}

async function scenarioMessages() {
  net.clear()
  clearRequests()
  const nid = await readApiState('.oa18-notice')
  await loginAs(USERS.self)
  await page.goto('/messages')
  await page.waitFor(`Array.from(document.querySelectorAll('article')).some((a) => (a.textContent || '').includes('QA-OA18') && (a.textContent || '').includes('公告') && Array.from(a.querySelectorAll('button')).some((b) => (b.textContent || '').trim() === '标为已读'))`, { label: 'OA18 未读公告消息' })
  await shot('oa18-messages-unread.png')
  const clicked = await page.eval(`(() => {
    const a = Array.from(document.querySelectorAll('article')).find((x) => (x.textContent || '').includes('QA-OA18'));
    const b = a && Array.from(a.querySelectorAll('button')).find((x) => (x.textContent || '').trim() === '标为已读');
    if (!b) return 'missing';
    b.click();
    return 'clicked';
  })()`)
  check('点击公告消息「标为已读」', clicked, 'clicked')
  await page.waitFor(`Array.from(document.querySelectorAll('article')).some((a) => (a.textContent || '').includes('QA-OA18') && (a.textContent || '').includes('已读') && !Array.from(a.querySelectorAll('button')).some((b) => (b.textContent || '').trim() === '标为已读'))`, { label: '消息变为已读' })
  await page.waitSettled({ quietMs: 500 })
  const linked = await page.eval(`(() => {
    const a = Array.from(document.querySelectorAll('article')).find((x) => (x.textContent || '').includes('QA-OA18'));
    const link = a && Array.from(a.querySelectorAll('a')).find((x) => (x.textContent || '').trim() === '业务详情');
    if (!link) return 'missing';
    link.click();
    return 'clicked';
  })()`)
  check('点击公告消息业务详情深链', linked, 'clicked')
  await page.waitFor(`location.pathname === '/notices' && new URLSearchParams(location.search).get('id') === '${nid}' && (document.querySelector('.el-drawer')?.textContent || '').includes('QA-OA18')`, { label: '公告深链打开正确公告' })
  await page.waitSettled({ quietMs: 500 })
  await shot('oa18-deeplink.png')
}

async function main() {
  // The CLI can be called without run.sh; attest before fetch, Chrome or evidence writes.
  try {
    execFileSync('python3', ['-B', fileURLToPath(new URL('../attachment_db.py', import.meta.url)), 'entry-check'], {
      timeout: 90000, stdio: 'ignore',
    })
  } catch {
    console.error('[browser] owned hosted QA stack required')
    process.exit(2)
  }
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
    await scenario('procurement', '采购页真实列表/分页/聚合/多值筛选', scenarioProcurement)
    await scenario('race', '乱序与竞态（CDP 拦截）', scenarioRace)
    await scenario('roles', '五身份实登与可见范围', scenarioRoles)
    await scenario('faults', '概览/采购失败态与重试清错', scenarioFaults)

    if (process.env.OA_QA === 'true') await scenario('oa08', '工作台打卡与回跳', scenarioWorkbench)
    if (process.env.OA_QA === 'true') await scenario('oa10', '公告显式确认', scenarioNotice)
    if (process.env.OA_QA === 'true') await scenario('oa11b', '周结算目标缺口与达标', scenarioAttendanceSettlement)
    if (process.env.OA_QA === 'true') await scenario('oa15', '通讯录入队转组离队与显式交接', scenarioMembers)
    if (process.env.OA_QA === 'true') await scenario('oa18', '站内消息已读与公告深链', scenarioMessages)
    if (process.env.OA_QA === 'true') await scenario('oa11a', '本人假勤申请与撤回', scenarioRequest)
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
  const json = { summary, checks, observations }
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
  lines.push('- 数据：全部为 QA 合成夹具；故障/乱序由 CDP 拦截请求模拟，OA-08 在旧只读场景后确认一次打卡。qa9002 的真实采购待办由 QA 前置 `prepare_browser.py` 预置（提交夹具单 30001 进审批中，见 QA 运行记录）。')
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
  if (observations.length) {
    lines.push('## 直连 API 脱敏响应元数据（status / content-type / 字节长度 / 业务码；不含 body、token）')
    lines.push('')
    for (const o of observations) {
      lines.push(`- ${o.label}: ok=${o.ok} status=${o.status} contentType=${o.contentType || '-'} length=${o.length ?? '-'} code=${o.code ?? '-'}`)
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
