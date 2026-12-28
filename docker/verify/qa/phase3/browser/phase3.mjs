#!/usr/bin/env node
/**
 * Foray OA #7 phase3 真实浏览器验收（A4 §5/§7）。
 * 零 npm 依赖：沿用 docker/verify/qa/browser/lib 的 CDP pipe 封装（非 Playwright），
 * 真实 /login 表单登录；只做只读 DOM/网络拦截，不改库、不改产品实现。
 *
 * 真实入口仅限本轮 github-hosted QA 栈；本地使用 --gate-self-test。
 * 场景：full|matrix|states|finance-ui|finance-actions|attendance-ui|workbench|workbench-actions|print|a11y|refresh
 * workbench-actions 会通过真实接口修改 QA7 合成夹具；重跑前须重新准备夹具。
 * 退出码：0 通过；1 断言失败；2 环境未就绪。
 */
import { appendFileSync, mkdirSync, readFileSync, writeFileSync, existsSync, realpathSync } from 'node:fs'
import { execFileSync } from 'node:child_process'
import { join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { attachPage, findChrome, launchChrome } from '../../browser/lib/cdp.mjs'
import { Page, redact, sleep } from '../../browser/lib/page.mjs'
import { NetControl } from '../../browser/lib/net.mjs'
import { observeUploadRequest, sanitizeUploadDiagnostic } from './upload-diagnostic.mjs'

const UI_URL = (process.env.FORAY_UI_URL || 'http://127.0.0.1:18080').replace(/\/+$/, '')
const EVIDENCE_DIR = resolve(process.env.QA_EVIDENCE_DIR || 'artifacts/qa/phase3/browser')
const SHOTS_DIR = join(EVIDENCE_DIR, 'shots')
const PASSWORD = process.env.BROWSER_DEFAULT_PASSWORD || 'admin123'
const HEADLESS = process.env.BROWSER_HEADLESS !== '0'
const TIMEOUT_MS = Number(process.env.BROWSER_TIMEOUT_MS || 30000)
const READY_TIMEOUT_MS = Number(process.env.BROWSER_READY_TIMEOUT_MS || 120000)
const PRINT_LIST_WAIT_MS = Number(process.env.BROWSER_PRINT_LIST_WAIT_MS || 20000)
const PRINT_DETAIL_WAIT_MS = Number(process.env.BROWSER_PRINT_DETAIL_WAIT_MS || 12000)
const SLOW_REFRESH = process.env.QA_REFRESH_SLOW !== '0'
const MANIFEST = JSON.parse(readFileSync(join(import.meta.dirname, 'pages.json'), 'utf8'))
const ONLY = new Set((process.argv.find((a) => a.startsWith('--scenarios='))?.slice(12) || process.env.PHASE3_BROWSER_SCENARIOS || 'full')
  .split(',').map((s) => s.trim()).filter(Boolean))

const checks = []
const shots = []
const layouts = []
const a11yRows = []
const copyRows = []
let current = { scenario: 'setup' }
let page = null
let page2 = null
let net = null
let chrome = null
let currentUser = null

function log(line) {
  const text = redact(line)
  console.log(text)
  try { appendFileSync(join(EVIDENCE_DIR, 'console.log'), `${new Date().toISOString()} ${text}\n`) } catch { /* ignore */ }
}
function check(name, ok, detail) {
  const entry = { scenario: current.scenario, page: current.page || null, vp: current.vp || null, name, ok: Boolean(ok) }
  if (!ok && detail !== undefined && detail !== null) entry.detail = typeof detail === 'string' ? detail : JSON.stringify(detail)
  checks.push(entry)
  log(`  ${entry.ok ? '✓' : '✗'} ${name}${entry.ok ? '' : ` — ${entry.detail || ''}`}`)
  return entry.ok
}
function note(name, detail) {
  // Informational note: intentionally not an executed assertion. The gate still
  // fails any skipped entry that is NOT marked informational (required test skipped).
  checks.push({ scenario: current.scenario, page: current.page || null, vp: current.vp || null, name, ok: true, skipped: true, informational: true, detail })
  log(`  - 跳过 ${name}：${detail}`)
}
function shot(name) {
  const file = join(SHOTS_DIR, name)
  shots.push(name)
  return file
}
function meta() {
  const p = join(EVIDENCE_DIR, '..', 'fixture-meta.json')
  try { return JSON.parse(readFileSync(p, 'utf8')) } catch { return {} }
}
function resolveRoute(route) {
  const m = meta()
  return route.replace('{leave_day}', m.attendanceCalendar?.leave_day || m.leave_day || '')
}

const API_URL = (process.env.FORAY_API_URL || `http://127.0.0.1:${process.env.FORAY_SERVER_PORT || '48080'}`).replace(/\/+$/, '')
const SHANGHAI_TZ = 'Asia/Shanghai'
function shDate(ms) {
  const parts = new Intl.DateTimeFormat('en-US', { timeZone: SHANGHAI_TZ, year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(new Date(ms))
  const by = Object.fromEntries(parts.map((p) => [p.type, p.value]))
  return `${by.year}-${by.month}-${by.day}`
}
function shanghaiToday() { return shDate(Date.now()) }
function shanghaiNextDay(dateStr) { return shDate(new Date(`${dateStr}T12:00:00+08:00`).getTime() + 86400000) }
function getPath(obj, path) { return path.split('.').reduce((o, k) => (o === null || o === undefined ? undefined : o[k]), obj) }
const apiTokenCache = new Map()
async function apiLogin(user) {
  if (apiTokenCache.has(user)) return apiTokenCache.get(user)
  const r = await apiCall('POST', '/admin-api/system/auth/login', null, { body: { username: user, password: PASSWORD } })
  const token = r?.data?.accessToken
  if (r?.code !== 0 || !token) throw new Error(`API login ${user} failed: http=${r?.http} code=${r?.code} msg=${r?.msg}`)
  apiTokenCache.set(user, token)
  return token
}
async function apiCall(method, path, token, { params, body, idem } = {}) {
  const qs = params ? '?' + new URLSearchParams(params).toString() : ''
  const headers = { 'tenant-id': '1', 'Content-Type': 'application/json' }
  if (token) headers.Authorization = `Bearer ${token}`
  if (idem) headers['Idempotency-Key'] = idem
  const res = await phase3Fetch(`${API_URL}${path}${qs}`, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) })
  let data = null
  try { data = await res.json() } catch { /* non-json */ }
  return { http: res.status, code: data?.code, msg: data?.msg, data: data?.data }
}
// Do not expose an untrusted redirect Location or response body in evidence.
export async function fetchWithoutRedirect(fetcher, url, options) {
  try {
    const response = await fetcher(url, { ...options, redirect: 'error' })
    if (response.status >= 300 && response.status < 400) throw new Error('redirect')
    return response
  } catch {
    throw new Error('Phase3 QA HTTP request failed or redirected')
  }
}
const phase3Fetch = (url, options) => fetchWithoutRedirect(fetch, url, options)
function probeUi() {
  return phase3Fetch(`${UI_URL}/`, { signal: AbortSignal.timeout(5000) })
}
async function apiWait(fn, pred, timeout = 10000) {
  let last
  const deadline = Date.now() + timeout
  while (Date.now() < deadline) {
    last = await fn()
    if (pred(last)) return last
    await sleep(300)
  }
  return last
}
async function fillField(testid, value) {
  const selector = `[data-testid="${testid}"]`
  const result = await page.eval(`(() => {
    const root = document.querySelector(${JSON.stringify(selector)});
    if (!root) return 'missing';
    const el = root.matches('input,textarea,select') ? root : root.querySelector('input,textarea,select');
    if (!el) return 'missing-control';
    if (el.disabled) return 'disabled';
    const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype
      : el instanceof HTMLSelectElement ? HTMLSelectElement.prototype : HTMLInputElement.prototype;
    const setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
    el.focus();
    if (setter) setter.call(el, ${JSON.stringify(String(value))}); else el.value = ${JSON.stringify(String(value))};
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
    return 'filled';
  })()`)
  if (result !== 'filled') throw new Error(`填写失败（${result}）：${selector}`)
}
async function clickTestId(testid) {
  const selector = `[data-testid="${testid}"]`
  const result = await page.eval(`(() => {
    const visible = (el) => { const st = getComputedStyle(el); const r = el.getBoundingClientRect(); return st.display !== 'none' && st.visibility !== 'hidden' && r.width > 0 && r.height > 0; };
    const nodes = Array.from(document.querySelectorAll(${JSON.stringify(selector)}));
    const el = nodes.find(visible) || nodes[0];
    if (!el) return 'missing';
    const target = el.matches('input[type="radio"],input[type="checkbox"]') && !visible(el) ? (el.closest('label') || el) : el;
    if (target.disabled) return 'disabled';
    target.scrollIntoView({ block: 'center' });
    target.click();
    return 'clicked';
  })()`)
  if (result !== 'clicked') throw new Error(`点击失败（${result}）：${selector}`)
}
async function selectOption(testid, { value, label }) {
  const selector = `[data-testid="${testid}"]`
  const first = await page.eval(`(() => {
    const el = document.querySelector(${JSON.stringify(selector)});
    if (!el) return 'missing';
    if (el.tagName === 'SELECT') {
      const wanted = ${JSON.stringify(String(value))};
      const text = ${JSON.stringify(label || '')};
      const opt = Array.from(el.options).find((o) => o.value === wanted || (text && (o.textContent || '').includes(text)));
      if (!opt) return 'option-missing:' + Array.from(el.options).map((o) => o.value + ':' + (o.textContent || '').trim()).join('|');
      const setter = Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value').set;
      el.focus();
      if (setter) setter.call(el, opt.value); else el.value = opt.value;
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
      return 'selected';
    }
    const trigger = el.matches('input') ? el : (el.querySelector('input, .el-select__wrapper') || el);
    trigger.scrollIntoView({ block: 'center' });
    trigger.click();
    return 'opened';
  })()`)
  if (first === 'selected') return
  if (first === 'missing' || first.startsWith('option-missing')) throw new Error(`下拉选择失败（${first}）：${selector}`)
  await sleep(350)
  const picked = await page.eval(`(() => {
    const visible = (el) => { const st = getComputedStyle(el); const r = el.getBoundingClientRect(); return st.display !== 'none' && st.visibility !== 'hidden' && r.width > 0 && r.height > 0; };
    const items = Array.from(document.querySelectorAll('.el-select-dropdown__item, [role="option"], [data-testid^="purchase-application-option-"]')).filter(visible);
    const wantedTestid = ${JSON.stringify('purchase-application-option-' + value)};
    const wantedValue = ${JSON.stringify(String(value))};
    const text = ${JSON.stringify(label || '')};
    const el = items.find((x) => x.getAttribute('data-testid') === wantedTestid || x.getAttribute('data-value') === wantedValue
      || (text && (x.textContent || '').includes(text)));
    if (!el) return 'option-missing:' + items.map((x) => (x.textContent || '').trim()).slice(0, 8).join('|');
    el.scrollIntoView({ block: 'center' });
    el.click();
    return 'selected';
  })()`)
  if (picked !== 'selected') throw new Error(`下拉选择失败（${picked}）：${selector}`)
  await sleep(250)
}
async function clickRowAction(rowText, buttonText) {
  const attempt = () => page.eval(`(() => {
    const rows = Array.from(document.querySelectorAll('.el-table__row'));
    const row = rows.find((r) => (r.innerText || '').includes(${JSON.stringify(rowText)}));
    if (!row) return 'row-missing';
    const btn = Array.from(row.querySelectorAll('button, a')).find((b) => (b.innerText || '').trim().includes(${JSON.stringify(buttonText)}));
    if (!btn) return 'button-missing';
    btn.scrollIntoView({ block: 'center' });
    btn.click();
    return 'clicked';
  })()`)
  for (let pageNo = 0; pageNo < 20; pageNo++) {
    const result = await attempt()
    if (result !== 'row-missing') return result
    const advanced = await page.eval(`(() => {
      const btn = document.querySelector('.el-pagination .btn-next');
      if (!btn || btn.disabled || btn.classList.contains('disabled')) return false;
      btn.click(); return true;
    })()`)
    if (!advanced) return 'row-missing'
    await sleep(450)
    try { await page.waitSettled({ quietMs: 300, timeout: 6000 }) } catch { await sleep(500) }
  }
  return 'row-missing'
}

const viewports = MANIFEST.viewports
const pagesByKey = Object.fromEntries(MANIFEST.pages.map((p) => [p.key, p]))

async function setViewport(width, height) {
  await page.conn.send('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1, mobile: false }, page.sessionId)
}
async function setColorScheme(scheme) {
  await page.conn.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: scheme }] }, page.sessionId)
}
async function setTheme(theme) {
  await page.eval(`try { localStorage.setItem('foray:theme', ${JSON.stringify(theme)}) } catch (e) {}`)
}
async function clearSession() {
  currentUser = null
  const id = await page.addInitScript(`try { localStorage.clear(); sessionStorage.clear() } catch (e) {}`)
  try { await page.goto('/login') } finally { await page.removeInitScript(id) }
  await page.waitFor(`!!document.querySelector('.login__form')`, { label: '登录页渲染' })
}
async function loginAs(username) {
  const id = await page.addInitScript(`try { localStorage.clear(); sessionStorage.clear() } catch (e) {}`)
  try { await page.goto('/login') } finally { await page.removeInitScript(id) }
  await page.waitFor(`!!document.querySelector('.login__form')`, { label: '登录页渲染' })
  await page.fill('input[autocomplete="username"]', username)
  await page.fill('input[autocomplete="current-password"]', PASSWORD)
  await page.click('.login__submit')
  await page.waitFor(`location.pathname === '/overview' && !!localStorage.getItem('foray:accessToken')`, { timeout: 30000, label: `${username} 登录成功` })
  currentUser = username
}
async function ensureRole(role) {
  if (!role || role === 'anon') {
    if (currentUser !== null) await clearSession()
    return
  }
  if (currentUser !== role) await loginAs(role)
}
async function openPage(def, { theme = 'light', vp = { key: '1366', width: 1366, height: 768 }, scheme = null } = {}) {
  await ensureRole(def.role)
  await setViewport(vp.width, vp.height)
  await setTheme(theme)
  if (theme === 'system') await setColorScheme(scheme || 'light')
  else await setColorScheme('light')
  page.consoleEntries = []
  page.exceptions = []
  const route = resolveRoute(def.route)
  await page.goto(route)
  await sleep(350)
  if (def.actionText) {
    // 入口可能来自异步加载的列表行（如财务台账「登记归还」），先等可见入口出现再点击。
    try {
      await page.waitFor(`Array.from(document.querySelectorAll('button, a')).some((e) => {
        const st = getComputedStyle(e); const r = e.getBoundingClientRect();
        return st.display !== 'none' && st.visibility !== 'hidden' && r.width > 0 && r.height > 0 && (e.textContent || '').includes(${JSON.stringify(def.actionText)});
      })`, { timeout: 12000, label: `${def.key} 入口「${def.actionText}」` })
    } catch { /* 下面 check 会给出 missing 断言 */ }
    const act = await page.eval(`(() => {
      const wanted = ${JSON.stringify(def.actionText)};
      const el = Array.from(document.querySelectorAll('button, a')).find((e) => {
        const st = getComputedStyle(e); const r = e.getBoundingClientRect();
        return st.display !== 'none' && st.visibility !== 'hidden' && r.width > 0 && r.height > 0 && (e.textContent || '').includes(wanted);
      });
      if (el) { el.scrollIntoView({ block: 'center' }); el.click(); return 'clicked' }
      return 'missing'
    })()`).catch(() => 'error')
    check(`${def.key} 入口「${def.actionText}」可点击`, act === 'clicked', act)
    await sleep(500)
  }
  try { await page.waitSettled({ quietMs: 450, timeout: 12000 }) } catch { await sleep(800) }
  await sleep(250)
}

const LAYOUT_EXPR = `(() => {
  const de = document.documentElement, b = document.body;
  const internal = (el) => {
    let p = el.parentElement;
    while (p && p !== document.body) {
      const cs = getComputedStyle(p);
      if ((cs.overflowX === 'auto' || cs.overflowX === 'scroll') && p.scrollWidth > p.clientWidth + 1) return true;
      p = p.parentElement;
    }
    return false;
  };
  // 被 overflow:hidden/clip 祖先裁掉的装饰元素不是页面级横向溢出；可操作元素仍单独检查越界。
  const clipped = (el) => {
    const r = el.getBoundingClientRect();
    let p = el.parentElement;
    while (p && p !== document.body) {
      const cs = getComputedStyle(p);
      const pr = p.getBoundingClientRect();
      if ((cs.overflowX === 'hidden' || cs.overflowX === 'clip') && r.right > pr.right + 1) return true;
      p = p.parentElement;
    }
    return false;
  };
  const actionable = (el) => el.matches('button, a[href], input, select, textarea, [role="button"], [role="link"], [tabindex]:not([tabindex="-1"])');
  const overflow = [];
  const actionableOverflow = [];
  let clippedDecorative = 0;
  for (const el of document.querySelectorAll('body *')) {
    const cs = getComputedStyle(el);
    if (cs.display === 'none' || cs.visibility === 'hidden' || cs.position === 'fixed') continue;
    const r = el.getBoundingClientRect();
    if (r.width < 2 || r.height < 2) continue;
    if (r.right <= window.innerWidth + 2) continue;
    const isActionable = actionable(el);
    if (isActionable && !internal(el)) actionableOverflow.push({ tag: el.tagName, cls: String(el.className || '').slice(0, 80), right: Math.round(r.right) });
    if (internal(el)) continue;
    if (clipped(el) && !isActionable) { clippedDecorative++; continue; }
    overflow.push({ tag: el.tagName, cls: String(el.className || '').slice(0, 80), right: Math.round(r.right) });
  }
  const grids = Array.from(document.querySelectorAll('*')).filter((el) => getComputedStyle(el).display === 'grid').slice(0, 6)
    .map((el) => ({ cls: String(el.className || '').slice(0, 60), cols: getComputedStyle(el).gridTemplateColumns }));
  return {
    href: location.href, path: location.pathname + location.search, title: document.title, lang: de.lang,
    innerWidth: window.innerWidth, innerHeight: window.innerHeight,
    docScrollWidth: de.scrollWidth, bodyScrollWidth: b ? b.scrollWidth : 0,
    docScrollHeight: de.scrollHeight, h1: Array.from(document.querySelectorAll('h1')).map((x) => (x.textContent || '').trim().slice(0, 80)),
    theme: de.getAttribute('data-theme'), themePref: de.getAttribute('data-theme-pref'), dark: de.classList.contains('dark'),
    overflow: overflow.slice(0, 12), overflowCount: overflow.length,
    actionableOverflow: actionableOverflow.slice(0, 12), actionableOverflowCount: actionableOverflow.length,
    clippedDecorative, grids
  };
})()`

async function assertLayout(def, vpKey, label) {
  const m = await page.eval(LAYOUT_EXPR)
  layouts.push({ scenario: current.scenario, page: def.key, vp: vpKey, ...m })
  check(`${def.key} 无页面级横向溢出 (${vpKey})`, m.docScrollWidth <= m.innerWidth + 2 && m.overflowCount === 0 && m.actionableOverflowCount === 0, { innerWidth: m.innerWidth, docScrollWidth: m.docScrollWidth, overflow: m.overflow.slice(0, 5), actionableOverflow: m.actionableOverflow.slice(0, 5), clippedDecorative: m.clippedDecorative })
  check(`${def.key} 位于预期路由 (${vpKey})`, m.path === resolveRoute(def.route) || m.path.startsWith(resolveRoute(def.route).split('?')[0]), m.path)
  check(`${def.key} 标题/lang 存在 (${vpKey})`, m.title && m.lang === 'zh-CN', { title: m.title, lang: m.lang })
  return m
}

async function scanCopy(def, vpKey) {
  const text = await page.eval(`document.body ? document.body.innerText : ''`).catch(() => '')
  const hits = []
  for (const word of MANIFEST.forbiddenCopy) if (text.includes(word)) hits.push(word)
  copyRows.push({ page: def.key, vp: vpKey, hits })
  check(`${def.key} 文案扫描 (${vpKey})`, hits.length === 0, hits)
}

async function checkConsole(def, vpKey) {
  // 浏览器会自动请求 /favicon.ico；项目仓库本身没有该静态文件，此 404 不是页面错误。
  const faviconNoise = (e) => /Failed to load resource: the server responded with a status of 404 \(Not Found\) \([^)]*\/favicon\.ico\)/.test(e.text || '')
  const errors = page.consoleEntries.filter((e) => (e.type === 'error' || e.type === 'browser-error') && !faviconNoise(e)).map((e) => e.text.slice(0, 200))
  const exceptions = page.exceptions.map((e) => e.text.slice(0, 200))
  check(`${def.key} 无未捕获异常 (${vpKey})`, exceptions.length === 0, exceptions.slice(0, 3))
  check(`${def.key} console 无 error (${vpKey})`, errors.length === 0, errors.slice(0, 3))
}

async function capture(def, name, vpKey, { layout = true, copy = true, consoleCheck = true } = {}) {
  current.page = def.key; current.vp = vpKey
  const file = shot(name)
  try { await page.screenshot(file, { fullPage: true }) } catch (e) { check(`${def.key} 截图 ${name}`, false, String(e)) }
  if (layout) await assertLayout(def, vpKey, name)
  if (copy) await scanCopy(def, vpKey)
  if (consoleCheck) await checkConsole(def, vpKey)
}

async function runMatrix() {
  current.scenario = 'matrix'
  log('[matrix] 16 页 × 7 视口（浅色）')
  for (const def of MANIFEST.pages) {
    for (const vp of viewports) {
      await openPage(def, { theme: 'light', vp })
      await capture(def, `p-${def.key}-${vp.key}-light.png`, vp.key)
    }
  }
  log('[matrix] 深色：16 页 × 1366')
  for (const def of MANIFEST.pages) {
    const vp = viewports.find((v) => v.key === '1366')
    await openPage(def, { theme: 'dark', vp })
    await capture(def, `p-${def.key}-1366-dark.png`, '1366')
  }
  log('[matrix] 跟随系统：3 页 × 1366 × 浅/深')
  for (const key of ['overview', 'attendance-heatmap', 'procurement-list']) {
    const def = pagesByKey[key]
    const vp = viewports.find((v) => v.key === '1366')
    for (const scheme of ['light', 'dark']) {
      await openPage(def, { theme: 'system', vp, scheme })
      await capture(def, `p-${def.key}-1366-system-${scheme}.png`, '1366')
    }
  }
  log('[matrix] 深色核心页 390')
  for (const key of MANIFEST.core390Dark) {
    const def = pagesByKey[key]
    const vp = viewports.find((v) => v.key === '390')
    await openPage(def, { theme: 'dark', vp })
    await capture(def, `p-${def.key}-390-dark.png`, '390')
  }
  log('[matrix] 1280 补充断点')
  for (const key of MANIFEST.core1280) {
    const def = pagesByKey[key]
    await openPage(def, { theme: 'light', vp: { key: '1280', width: 1280, height: 800 } })
    current.page = def.key; current.vp = '1280'
    const m = await page.eval(LAYOUT_EXPR)
    layouts.push({ scenario: current.scenario, page: def.key, vp: '1280', supplementary: true, ...m })
    check(`${def.key} 1280 无页面级横向溢出`, m.docScrollWidth <= 1280 + 2 && m.overflowCount === 0, { docScrollWidth: m.docScrollWidth, overflow: m.overflow.slice(0, 4) })
    check(`${def.key} 1280 记录计算样式（grid/宽度）`, Array.isArray(m.grids), m.grids)
    await page.screenshot(shot(`p-${def.key}-1280-light.png`), { fullPage: true }).catch(() => {})
    await scanCopy(def, '1280')
    await checkConsole(def, '1280')
  }
}

async function runFinanceUi() {
  current.scenario = 'finance-ui'
  const vp = viewports.find((v) => v.key === '1366')
  for (const key of ['my-advances', 'finance-returns', 'fund-stats', 'procurement-list', 'procurement-register', 'payment-multi-payer']) {
    const def = pagesByKey[key]
    await openPage(def, { theme: 'light', vp })
    current.page = def.key; current.vp = '1366'
    await page.screenshot(shot(`f-${def.key}.png`), { fullPage: true }).catch(() => {})
    const m = await page.eval(LAYOUT_EXPR)
    check(`${def.key} 资金页可见内容`, (m.docScrollHeight > 200) && (m.path.startsWith('/procurement')), { path: m.path, height: m.docScrollHeight })
    const text = await page.eval(`document.body.innerText`)
    check(`${def.key} 金额两位小数或空态`, /(¥|￥)\s*\d[\d,]*(\.\d{2})?|\d+\.\d{2}|暂无|没有数据|无数据/.test(text), text.slice(0, 120))
    check(`${def.key} 无接口/模板泄漏`, !/admin-api|\/foray\/|\{\{|undefined|NaN/.test(text), text.slice(0, 120))
  }
}

async function openProcurementDetail(appNo, role = 'qa9102') {
  const vp = viewports.find((v) => v.key === '1366')
  await openPage({ ...pagesByKey['procurement-list'], role }, { theme: 'light', vp })
  await page.waitFor(`document.querySelectorAll('.el-table__row').length > 0`, { timeout: PRINT_LIST_WAIT_MS, label: '采购列表就绪' })
  const opened = await page.eval(`(() => {
    const rows = Array.from(document.querySelectorAll('.el-table__row'));
    const row = rows.find((r) => (r.innerText || '').includes(${JSON.stringify(appNo)}));
    if (!row) return 'row-missing';
    row.scrollIntoView({ block: 'center' });
    row.click();
    return 'clicked';
  })()`)
  check('采购列表含合成单并打开详情', opened === 'clicked', { rowMissing: opened === 'row-missing' })
  if (opened !== 'clicked') return false
  await page.waitFor(`!!document.querySelector('.pdetail__body')`, { timeout: PRINT_DETAIL_WAIT_MS, label: '采购详情抽屉打开' })
  await sleep(500)
  try { await page.waitSettled({ quietMs: 450, timeout: 10000 }) } catch { await sleep(600) }
  return true
}

async function setFileInput(testid, filePath) {
  const expr = `document.querySelector('[data-testid="${testid}"]')`
  const res = await page.conn.send('Runtime.evaluate', { expression: expr, returnByValue: false }, page.sessionId)
  const objectId = res.result?.objectId
  if (!objectId) throw new Error(`未找到文件输入：${testid}`)
  await page.conn.send('DOM.setFileInputFiles', { files: [filePath], objectId }, page.sessionId)
}

async function fillPurchaseForm({ actualAmount, date, payMethod, rows, remark = '' }) {
  await page.waitFor(`!!document.querySelector('[data-testid="purchase-actual-amount"]')`, { timeout: 8000, label: '采购登记表单出现' })
  await fillField('purchase-actual-amount', actualAmount)
  await fillField('purchase-date', date)
  if (remark) await fillField('purchase-remark', remark)
  await clickTestId(`purchase-pay-method-${payMethod}`)
  await sleep(300)
  const rowCount = async () => Number(await page.eval(`document.querySelectorAll('[data-testid^="purchase-payment-amount-"]').length`))
  let guard = 0
  while (await rowCount() < rows.length && guard++ < 8) { await clickTestId('purchase-add-payment'); await sleep(250) }
  guard = 0
  while (await rowCount() > rows.length && guard++ < 8) {
    const n = (await rowCount()) - 1
    await clickTestId(`purchase-payment-remove-${n}`)
    await sleep(250)
  }
  check(`采购表单支付行数=${rows.length}`, (await rowCount()) === rows.length, await rowCount())
  for (let i = 0; i < rows.length; i++) {
    const r = rows[i]
    await selectOption(`purchase-payment-source-${i}`, { value: r.source, label: r.source })
    if (r.source === 'PERSONAL') await selectOption(`purchase-payment-payer-${i}`, { value: String(r.payer), label: r.payerLabel })
    await fillField(`purchase-payment-amount-${i}`, r.amount)
  }
}

function registerCaptureHook(store) {
  return net.hook(
    (url, method) => method === 'POST' && url.includes('/foray/procurement/purchase/register'),
    (url, method, paused) => {
      const headers = paused.request?.headers || {}
      store.value = { url, headers, postData: paused.request?.postData || '' }
      return { continue: true }
    },
  )
}

function idemHeader(headers) {
  const hit = Object.entries(headers || {}).find(([k]) => k.toLowerCase() === 'idempotency-key')
  return hit ? hit[1] : null
}

async function closePurchaseDialog() {
  const open = await page.eval(`(() => {
    const el = document.querySelector('[data-testid="purchase-register-dialog"]');
    if (!el) return false;
    const st = getComputedStyle(el); const r = el.getBoundingClientRect();
    return st.display !== 'none' && st.visibility !== 'hidden' && r.width > 0 && r.height > 0;
  })()`)
  if (!open) return
  try { await clickTestId('purchase-cancel') } catch {
    await page.eval(`(() => { const b = document.querySelector('.el-dialog__headerbtn'); if (b) b.click() })()`)
  }
  await sleep(500)
}

const safeAmount = (value) => {
  if (typeof value !== 'number' && (typeof value !== 'string' || !/^-?\d{1,12}(?:\.\d{1,4})?$/.test(value))) return null
  const number = Number(value)
  return Number.isFinite(number) && Math.abs(number) <= 1e12 ? number : null
}
const safeCount = (value) => Number.isSafeInteger(value) && value >= 0 && value <= 1_000_000 ? value : null
const ledgerTotal = (value) => safeCount(typeof value === 'string' && /^\d{1,7}$/.test(value) ? Number(value) : value)
const dataKind = (value) => value === undefined ? 'missing' : value === null ? 'null' : Array.isArray(value) ? 'array' : typeof value

function purchaseLedgerDetail(data, payments) {
  return {
    total: ledgerTotal(data?.total),
    totalKind: dataKind(data?.total),
    listKind: dataKind(data?.list),
    payments: safeCount(payments),
  }
}

export function checkFirstPurchaseLedger(data) {
  check('首次登记后 API 落账 1 条购买/3 条支付', Number(data?.total) === 1 && (data?.list?.[0]?.payments || []).length === 3,
    purchaseLedgerDetail(data, Array.isArray(data?.list) && Array.isArray(data.list[0]?.payments) ? data.list[0].payments.length : null))
}

export function checkSecondPurchaseLedger(data) {
  const list = data?.list || []
  check('同单第二次登记 1380 落账（API 共 2 条/6 条支付）', Number(data?.total) === 2 && list.reduce((s, p) => s + ((p.payments || []).length), 0) === 6,
    purchaseLedgerDetail(data, Array.isArray(data?.list) && data.list.every(p => Array.isArray(p?.payments))
      ? data.list.reduce((s, p) => s + p.payments.length, 0) : null))
}
const financeResponseDetail = (result) => {
  const safe = sanitizeUploadDiagnostic({ httpStatus: result?.http, businessCode: result?.code })
  return { http: safe.httpStatus, code: safe.businessCode }
}

function advanceAmounts(result) {
  return {
    pending: safeAmount(result?.data?.pendingConfirmAmount),
    confirmed: safeAmount(result?.data?.confirmedReturnedAmount),
    outstanding: safeAmount(result?.data?.outstandingAmount),
  }
}

export function checkAdvanceAfterRepayment(adv) {
  check('归还 100 后 API 待确认=100/待归还=800', adv?.code === 0 && Math.abs(Number(adv.data?.pendingConfirmAmount) - 100) < 0.001 && Math.abs(Number(adv.data?.outstandingAmount) - 800) < 0.001,
    { ...financeResponseDetail(adv), ...advanceAmounts(adv) })
}

export function checkAdvanceAfterConfirmation(adv) {
  check('确认到账后 API 待确认=0/已确认=100/待归还=700',
    adv?.code === 0 && Math.abs(Number(adv.data?.pendingConfirmAmount)) < 0.001 && Math.abs(Number(adv.data?.confirmedReturnedAmount) - 100) < 0.001 && Math.abs(Number(adv.data?.outstandingAmount) - 700) < 0.001,
    { ...financeResponseDetail(adv), ...advanceAmounts(adv) })
}

export function checkAdvanceSummaryAfterConfirmation(before, after, expectedSummary) {
  const beforeAmount = safeAmount(before?.data?.pendingConfirmAmount)
  check('确认后我的垫付汇总待确认金额减少 100',
    before?.code === 0 && after?.code === 0 && Math.abs(Number(after.data?.pendingConfirmAmount) - expectedSummary) < 0.001,
    { before: beforeAmount, after: safeAmount(after?.data?.pendingConfirmAmount), expectedSummary: beforeAmount === null ? null : safeAmount(expectedSummary) })
}

const VOUCHER_CHECK = '首次登记请求体携带实际上传凭证 voucherFileIds'
const ATTACHMENT_DB_HELPER = fileURLToPath(new URL('../../attachment_db.py', import.meta.url))
const idDecimal = (value) => {
  if (typeof value === 'number') return Number.isSafeInteger(value) && value > 0 ? String(value) : null
  if (typeof value !== 'string' || !/^[1-9][0-9]{0,18}$/.test(value)) return null
  return value.length < 19 || value <= '9223372036854775807' ? value : null
}

export function attachmentDbVerified(stage, ids = [], execute = execFileSync) {
  if (stage !== 'active' && stage !== 'proof') return false
  const decimals = ids.map(idDecimal)
  if (decimals.length !== (stage === 'proof' ? 3 : 0) || decimals.some(id => id === null)) return false
  // No credentials needed: Python verifies the private Compose lineage and uses
  // the owned container's own MySQL credentials. Never relay child output/errors.
  const names = ['PATH', 'HOME', 'GITHUB_ACTIONS', 'RUNNER_ENVIRONMENT', 'GITHUB_RUN_ID',
    'GITHUB_RUN_ATTEMPT', 'GITHUB_WORKSPACE', 'RUNNER_TEMP', 'PROJECT', 'ENV_FILE',
    'COMPOSE_PROJECT_NAME', 'COMPOSE_FILE', 'FORAY_CONTAINER_PREFIX', 'FORAY_API_URL', 'FORAY_UI_URL']
  const env = Object.fromEntries(names.filter(name => name in process.env).map(name => [name, process.env[name]]))
  try {
    return execute('python3', ['-B', ATTACHMENT_DB_HELPER, stage], {
      input: decimals.join(' '), encoding: 'utf8', timeout: 60000, maxBuffer: 1024,
      env, stdio: ['pipe', 'pipe', 'pipe'],
    }) === `qa attachment db: ${stage}=ok\n`
  } catch { return false }
}

export function checkFirstPurchaseVoucher(voucherIds, diagnostic, app, purchase, verify = attachmentDbVerified) {
  const voucherCount = Array.isArray(voucherIds) ? voucherIds.length : 0
  const sameId = diagnostic.registrationHasSameFileId === true
  const uploaded = diagnostic.correlation === 'single' && diagnostic.businessCode === 0
    && diagnostic.businessResult === 'success' && diagnostic.fileIdPresent === true
  const downloaded = diagnostic.downloadRan === true && diagnostic.downloadHttp200 === true && diagnostic.downloadPdfHeader === true
  const ids = [voucherIds?.[0], app, purchase]
  const matchingEvidence = voucherCount === 1 && ids.every(id => idDecimal(id) !== null) && sameId && uploaded && downloaded
  const persistedInDb = matchingEvidence && verify('proof', ids) === true
  const evidence = { voucherCount, sameId, uploaded, downloaded, persistedInDb }
  log(`  首次采购凭证落库验证 ${JSON.stringify(evidence)}`)
  return check(VOUCHER_CHECK, persistedInDb, evidence)
}

export async function checkPurchaseVoucherDownload(response) {
  const body = Buffer.from(await response.arrayBuffer())
  const downloadHttp200 = response.status === 200
  const downloadPdfHeader = body.subarray(0, 5).toString('latin1') === '%PDF-'
  check('已登记凭证可按 fileId 下载合成 PDF', downloadHttp200 && downloadPdfHeader,
    { status: response.status, bytes: body.length })
  return { downloadHttp200, downloadPdfHeader }
}

export async function checkPurchaseReplay(replay, after1, readPurchaseCount) {
  const detail = financeResponseDetail(replay)
  check('首次请求同 Idempotency-Key 重放幂等', replay?.code === 0, { ...detail, responseReceived: replay != null })
  const afterReplay = await readPurchaseCount()
  check('幂等重放后仍只有 1 条购买', afterReplay === 1 && after1 === 1,
    { after1: safeCount(after1), after2: safeCount(afterReplay), replayCode: detail.code })
}

export function checkSecondPurchaseBody(captured, postData) {
  let body = null
  let parseFailed = false
  if (captured) {
    try { body = JSON.parse(postData || '{}') } catch { parseFailed = true }
  }
  check('第二次登记请求体正确', Boolean(body) && Math.abs(Number(body.actualAmount) - 1380) < 0.001 && (body.payments || []).length === 3,
    { captured, parseFailed, amount: safeAmount(body?.actualAmount), payments: Array.isArray(body?.payments) ? body.payments.length : null })
}

async function runFinanceActions() {
  current.scenario = 'finance-actions'
  const vp = viewports.find((v) => v.key === '1366')
  const m = meta()
  const fin = m.browserFinance
  if (!fin || !fin.approved || !fin.paid || !fin.purchaseNo || !fin.payments?.length) {
    check('browserFinance 合成夹具存在（已审批采购/已付款待归还行）', false,
      { approved: Boolean(fin?.approved), paid: Boolean(fin?.paid), purchaseNoPresent: Boolean(fin?.purchaseNo), paymentCount: safeCount(fin?.payments?.length) })
    return
  }
  if (!attachmentDbVerified('active')) {
    check(VOUCHER_CHECK, false, { isolatedDbMaster: false })
    return
  }
  const approvedId = fin.approved.id
  const approvedNo = fin.approved.applicationNo
  const today = shanghaiToday()
  const tokenApp = await apiLogin('qa9101')
  const tokenFin = await apiLogin('qa9104')
  const purchaseTotal = async (token, appId) => {
    const r = await apiCall('GET', '/admin-api/foray/procurement/purchase/page', token, { params: { applicationId: String(appId), pageNo: '1', pageSize: '20' } })
    return r?.code === 0 ? Number(r.data?.total || 0) : -1
  }
  const purchaseList = async (token, appId) => {
    const r = await apiCall('GET', '/admin-api/foray/procurement/purchase/page', token, { params: { applicationId: String(appId), pageNo: '1', pageSize: '20' } })
    return r?.code === 0 ? r.data : null
  }

  // 1) 真实详情入口：qa9101（申请人，有登记权限）打开已审批单，点“登记采购”直接出表单（无旧 confirm）。
  const detailOpened = await openProcurementDetail(approvedNo, 'qa9101')
  if (!detailOpened) return
  const beforeText = await page.eval(`document.querySelector('.pdetail__body')?.innerText || ''`)
  const approvedStatusPresent = /已审批|待采购|登记采购/.test(beforeText)
  check('详情展示已审批合成单', approvedStatusPresent && beforeText.includes(approvedNo), { approvedStatusPresent })
  const action = await page.eval(`(() => {
    const btns = Array.from(document.querySelectorAll('.pdetail__body button, .pdetail__actions button, [data-testid="purchase-register-action"]'));
    const el = btns.find((b) => b.getAttribute('data-testid') === 'purchase-register-action' || (b.innerText || '').trim() === '登记采购');
    if (!el) return 'missing';
    el.scrollIntoView({ block: 'center' }); el.click(); return 'clicked';
  })()`)
  check('详情「登记采购」动作存在并点击', action === 'clicked', action)
  if (action !== 'clicked') return
  await sleep(250)
  const confirmBox = await page.eval(`!!document.querySelector('.el-message-box')`)
  check('登记采购不再弹旧 confirm，直接显示表单', !confirmBox, { confirmBox })
  await page.waitFor(`!!document.querySelector('[data-testid="purchase-register-dialog"]') && !!document.querySelector('[data-testid="purchase-actual-amount"]')`, { timeout: 8000, label: '登记采购弹窗与表单' })
  const defaults = await page.eval(`(() => {
    const val = (id) => { const r = document.querySelector('[data-testid="' + id + '"]'); if (!r) return null; const el = r.matches('input,textarea,select') ? r : r.querySelector('input,textarea,select'); return el ? el.value : null; };
    return { actual: val('purchase-actual-amount'), date: val('purchase-date'), rows: document.querySelectorAll('[data-testid^="purchase-payment-amount-"]').length };
  })()`)
  check('详情表单默认实际金额=3000.00', Math.abs(Number(defaults.actual) - 3000) < 0.001, { amount: safeAmount(defaults.actual) })
  check('详情表单默认采购日期=上海今天', defaults.date === today, { datePresent: Boolean(defaults.date), today })
  check('详情表单默认至少 1 条支付行', defaults.rows >= 1, { rows: safeCount(defaults.rows) })

  const rows = [
    { source: 'PERSONAL', payer: 9101, payerLabel: fin.payerNames?.['9101'] || 'QA7申请人', amount: '800.00' },
    { source: 'PERSONAL', payer: 9102, payerLabel: fin.payerNames?.['9102'] || 'QA7成员甲', amount: '380.00' },
    { source: 'PUBLIC', amount: '200.00' },
  ]
  await fillPurchaseForm({ actualAmount: '1380.00', date: today, payMethod: 'MIXED', rows, remark: 'QA7 browser first registration (synthetic)' })
  const voucherDir = join(EVIDENCE_DIR, 'fixtures')
  mkdirSync(voucherDir, { recursive: true })
  const voucherPath = join(voucherDir, 'qa7-voucher.pdf')
  writeFileSync(voucherPath, '%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\nQA7 synthetic voucher\n')
  await page.conn.send('Network.enable', {}, page.sessionId)
  const upCap = { multipart: false, hasFixtureName: false, postDataBytes: 0 }
  const uploadObservations = new Map()
  let missingNetworkIds = 0
  const offU = net.hook(
    (url, method) => method === 'POST' && new URL(url).pathname.endsWith('/foray/procurement/attachment/upload'),
    (_url, _method, paused) => {
      const headers = paused.request?.headers || {}
      const ct = Object.entries(headers).find(([k]) => k.toLowerCase() === 'content-type')?.[1] || ''
      const postData = String(paused.request?.postData || '')
      upCap.multipart = String(ct).startsWith('multipart/form-data')
      upCap.hasFixtureName = postData.includes('qa7-voucher.pdf')
      upCap.postDataBytes = Buffer.byteLength(postData)
      if (!paused.networkId) missingNetworkIds++
      else if (!uploadObservations.has(paused.networkId)) {
        uploadObservations.set(paused.networkId, observeUploadRequest(page.conn, page.sessionId, paused.networkId))
      }
      return { continue: true }
    },
  )
  let uploadFailed = false
  let uiTimedOut = false
  const uploadLabel = '凭证上传并回显文件名'
  try {
    await setFileInput('purchase-voucher-file', voucherPath)
    await page.waitFor(`document.body.innerText.includes('qa7-voucher.pdf')`, { timeout: 20000, label: uploadLabel })
  } catch (e) {
    uploadFailed = true
    uiTimedOut = e instanceof Error && e.message.startsWith(`等待超时（20000ms）：${uploadLabel} @ `)
  } finally { offU() }
  const requestCount = missingNetworkIds + uploadObservations.size
  const correlation = requestCount > 1 ? 'multiple' : missingNetworkIds ? 'missing-network-id' : requestCount === 1 ? 'single' : 'none'
  const observation = correlation === 'single' ? uploadObservations.values().next().value : null
  const followup = { registrationHasSameFileId: null, downloadRan: false, downloadHttp200: null, downloadPdfHeader: null }
  check('凭证以 multipart 上传成功并回显（qa7-voucher.pdf）', !uploadFailed && upCap.multipart && upCap.hasFixtureName,
    { uploadFailed, uiTimedOut, ...upCap })
  let capBody1
  let idem1
  let voucherIds = null
  let uploadDiag
  try {
    const cap1 = { value: null }
    const off1 = registerCaptureHook(cap1)
    let submitFailed = false
    try {
      await clickTestId('purchase-submit')
      await page.waitFor(`document.body.innerText.includes('已登记采购，支付记录已写入资金台账。')`, { timeout: 20000, label: '登记采购成功提示' })
    } catch { submitFailed = true } finally { off1() }
    check('首次登记提交成功提示', !submitFailed, { submitFailed })
    try { await page.waitSettled({ quietMs: 450, timeout: 10000 }) } catch { await sleep(600) }
    if (submitFailed) return
    try { capBody1 = cap1.value ? JSON.parse(cap1.value.postData || '{}') : null } catch { throw new Error('首次登记请求 JSON 无法解析') }
    idem1 = cap1.value ? idemHeader(cap1.value.headers) : null
    check('首次登记请求捕获 Idempotency-Key', Boolean(cap1.value && idem1), { captured: Boolean(cap1.value), hasIdem: Boolean(idem1) })
    check('首次登记请求体为 MIXED 3 行 1380', Boolean(capBody1) && String(capBody1.applicationId) === String(approvedId)
      && Math.abs(Number(capBody1.actualAmount) - 1380) < 0.001 && capBody1.payMethod === 'MIXED'
      && (capBody1.payments || []).length === 3
      && Math.abs((capBody1.payments || []).reduce((s, p) => s + Number(p.amount), 0) - 1380) < 0.001,
    { captured: Boolean(capBody1), payments: Array.isArray(capBody1?.payments) ? capBody1.payments.length : null })
    voucherIds = Array.isArray(capBody1?.voucherFileIds) ? capBody1.voucherFileIds : []
    const downloadId = voucherIds.length === 1 ? idDecimal(voucherIds[0]) : null
    if (downloadId !== null) {
      followup.downloadRan = true
      try {
        const dl = await phase3Fetch(`${API_URL}/admin-api/foray/procurement/attachment/download?id=${downloadId}`, {
          headers: { 'tenant-id': '1', Authorization: `Bearer ${tokenApp}` },
          signal: AbortSignal.timeout(20000),
        })
        followup.downloadHttp200 = dl.status === 200
        Object.assign(followup, await checkPurchaseVoucherDownload(dl))
      } catch { throw new Error('已登记凭证下载请求或读取失败') }
    }
  } finally {
    // Give the already-issued getResponseBody a short bounded window after business actions; never retry.
    if (observation) {
      await Promise.race([observation.finished, sleep(500)])
      if (capBody1 && voucherIds) followup.registrationHasSameFileId = observation.matchesRegistration(voucherIds)
    }
    const snapshots = [...uploadObservations.values()].map((item) => item.snapshot())
    const transport = observation ? observation.snapshot() : {
      observed: snapshots.some((item) => item.observed),
      networkFailure: snapshots.some((item) => item.networkFailure),
      timedOut: snapshots.some((item) => item.timedOut),
    }
    uploadDiag = sanitizeUploadDiagnostic({ ...transport, correlation, uiTimedOut, ...followup })
    for (const item of uploadObservations.values()) item.dispose()
    log(`  凭证上传诊断 ${JSON.stringify(uploadDiag)}`)
  }
  const firstData = await apiWait(() => purchaseList(tokenApp, approvedId), (d) => d && Number(d.total) >= 1)
  checkFirstPurchaseLedger(firstData)
  const purchases = Array.isArray(firstData?.list) ? firstData.list : []
  checkFirstPurchaseVoucher(voucherIds, uploadDiag, approvedId, purchases.length === 1 ? purchases[0]?.id : null)
  const after1 = await purchaseTotal(tokenApp, approvedId)
  // 同 key 重放：第一次请求已消费 UI 生成的 key，用同一 key 重放必须幂等（成功且不新增）。
  let replaySameKey = null
  try {
    replaySameKey = await apiCall('POST', '/admin-api/foray/procurement/purchase/register', tokenApp, { body: capBody1, idem: idem1 })
  } catch { /* The replay assertion below records the unavailable response, without raw errors. */ }
  await checkPurchaseReplay(replaySameKey, after1, () => purchaseTotal(tokenApp, approvedId))
  await closePurchaseDialog()

  // 2) 资金台账顶层入口：qa9104（财务角色）看到「登记支付」入口，选同一张已审批单再登记第二笔 1380。
  //    UI 以角色区分文案：非财务=登记采购 / 财务=登记支付，两者打开同一个真实登记表单。
  await ensureRole('qa9104')
  await page.goto('/procurement?tab=finance')
  await sleep(900)
  try { await page.waitSettled({ quietMs: 450, timeout: 12000 }); } catch { await sleep(600) }
  const entryVisible = await page.eval(`(() => { const el = document.querySelector('[data-testid="payment-register-entry"]'); return !!el && !!el.offsetParent; })()`)
  check('资金页顶层「登记支付」入口可见（财务角色）', entryVisible, entryVisible)
  if (entryVisible) {
    await clickTestId('payment-register-entry')
    await page.waitFor(`!!document.querySelector('[data-testid="purchase-register-dialog"]')`, { timeout: 8000, label: '资金页登记采购弹窗' })
    await page.waitFor(`!!document.querySelector('[data-testid="purchase-application-option-${approvedId}"]')`, { timeout: 12000, label: '可登记申请选项加载' })
    await selectOption('purchase-application-select', { value: approvedId, label: approvedNo })
    await page.waitFor(`!!document.querySelector('[data-testid="purchase-actual-amount"]')`, { timeout: 8000, label: '选定申请后显示表单' })
    await fillPurchaseForm({
      actualAmount: '1380.00', date: today, payMethod: 'MIXED',
      rows: [
        { source: 'PERSONAL', payer: 9101, payerLabel: fin.payerNames?.['9101'] || 'QA7申请人', amount: '800.00' },
        { source: 'PERSONAL', payer: 9102, payerLabel: fin.payerNames?.['9102'] || 'QA7成员甲', amount: '380.00' },
        { source: 'PUBLIC', amount: '100.00' },
      ],
      remark: 'QA7 browser invalid split (synthetic)',
    })
    let invalidClicked = true
    const capInvalid = { value: null }
    const offInvalid = registerCaptureHook(capInvalid)
    try { await clickTestId('purchase-submit') } catch { invalidClicked = false }
    let invalidErrorPresent = false
    if (invalidClicked) {
      try {
        await page.waitFor(`(() => { const el = document.querySelector('[data-testid="purchase-register-error"]'); return !!el && (el.innerText || el.textContent || '').trim().length > 0; })()`, { timeout: 6000, label: '采购登记错误提示' })
        invalidErrorPresent = await page.eval(`Boolean(document.querySelector('[data-testid="purchase-register-error"]')?.innerText?.trim())`)
      } catch { /* Preserve the missing-error outcome. */ }
    }
    await sleep(700)
    offInvalid()
    const afterInvalid = await purchaseTotal(tokenFin, approvedId)
    check('金额不平被拒（表单保留且不落账）', afterInvalid === 1 && (!invalidClicked || invalidErrorPresent),
      { clicked: invalidClicked, errorPresent: invalidErrorPresent, total: safeCount(afterInvalid), dialog: await page.eval(`!!document.querySelector('[data-testid="purchase-register-dialog"]')`) })
    await fillField('purchase-payment-amount-2', '200.00')
    const cap2 = { value: null }
    const off2 = registerCaptureHook(cap2)
    try {
      await clickTestId('purchase-submit')
      await page.waitFor(`document.body.innerText.includes('已登记采购，支付记录已写入资金台账。')`, { timeout: 20000, label: '第二次登记成功提示' })
    } catch { check('第二次登记提交成功', false, { submitFailed: true }) } finally { off2() }
    try { await page.waitSettled({ quietMs: 450, timeout: 10000 }) } catch { await sleep(600) }
    const idem2 = cap2.value ? idemHeader(cap2.value.headers) : null
    check('第二次登记生成新 Idempotency-Key', Boolean(idem2 && idem2 !== idem1), { idem1: Boolean(idem1), idem2: Boolean(idem2) })
    const secondData = await apiWait(() => purchaseList(tokenFin, approvedId), (d) => d && Number(d.total) >= 2)
    checkSecondPurchaseLedger(secondData)
    checkSecondPurchaseBody(Boolean(cap2.value), cap2.value?.postData)
    await closePurchaseDialog()
  }

  // 3) 资金台账真实待归还行：qa9104 对 seed 采购行点“登记归还”，prompt 填 100，API 校验待确认/待归还。
  let newRepayment = null
  const paymentId = fin.payments[0]?.id
  const repaymentPending = async () => {
    const r = await apiCall('GET', '/admin-api/foray/procurement/repayment/page', tokenApp, { params: { status: 'PENDING_CONFIRM', pageNo: '1', pageSize: '100' } })
    return r?.code === 0 ? (r.data?.list || []) : []
  }
  const beforeRepayIds = new Set((await repaymentPending()).map((x) => x.id))
  await ensureRole('qa9104')
  await page.goto('/procurement?tab=finance')
  await sleep(900)
  try { await page.waitSettled({ quietMs: 450, timeout: 12000 }) } catch { await sleep(600) }
  const repayClick = await clickRowAction(fin.purchaseNo, '登记归还')
  check('资金台账含待归还行且“登记归还”可点', repayClick === 'clicked', { rowMissing: repayClick === 'row-missing', buttonMissing: repayClick === 'button-missing' })
  if (repayClick === 'clicked') {
    await page.waitFor(`!!document.querySelector('.el-message-box')`, { timeout: 8000, label: '登记归还弹窗' })
    const title = await page.eval(`document.querySelector('.el-message-box__title')?.innerText || ''`)
    check('归还弹窗 title 为「登记归还」', title.includes('登记归还'), { titlePresent: Boolean(title) })
    await page.fill('.el-message-box__input input', '100')
    await page.eval(`(() => { const b = document.querySelector('.el-message-box__btns .el-button--primary'); if (b) b.click() })()`)
    try {
      await page.waitFor(`document.body.innerText.includes('已登记，待付款人确认到账。')`, { timeout: 12000, label: '登记归还成功提示' })
      check('登记归还成功提示', true)
    } catch { check('登记归还成功提示', false, { successPromptPresent: false }) }
    try { await page.waitSettled({ quietMs: 450, timeout: 10000 }) } catch { await sleep(600) }
    const adv = await apiWait(() => apiCall('GET', '/admin-api/foray/procurement/advance/get', tokenFin, { params: { paymentId: String(paymentId) } }),
      (r) => r?.code === 0 && Math.abs(Number(r.data?.pendingConfirmAmount) - 100) < 0.001)
    // 登记归还后资金进入待确认；确认前 outstanding（净待归还）仍为原净额 800。
    checkAdvanceAfterRepayment(adv)
    const created = await apiWait(repaymentPending, (list) => list.some((x) => !beforeRepayIds.has(x.id)), 10000)
    newRepayment = created.find((x) => !beforeRepayIds.has(x.id)) || null
    check('登记归还生成新的待确认归还单', !!newRepayment, { pendingCount: safeCount(created.length) })
  }

  // 4) 拒绝反例：非申请人/非财务角色 qa9113 调用登记接口被拒，不产生新购买。
  const tokenNo = await apiLogin('qa9113')
  const beforeDeny = await purchaseTotal(tokenFin, approvedId)
  const deny = await apiCall('POST', '/admin-api/foray/procurement/purchase/register', tokenNo, {
    idem: `qa7-deny-${Date.now()}`,
    body: { applicationId: approvedId, actualAmount: '1380.00', purchaserUserId: 9101, purchaseDate: today, payMethod: 'MIXED', payments: [{ sourceType: 'PERSONAL', payerUserId: 9101, amount: '1380.00' }] },
  })
  const afterDeny = await purchaseTotal(tokenFin, approvedId)
  check('无权角色登记被拒（非 0 业务码/非 2xx 且不落账）', deny.http >= 400 || deny.code !== 0, financeResponseDetail(deny))
  check('无权登记不改变购买数', afterDeny === beforeDeny, { beforeDeny: safeCount(beforeDeny), afterDeny: safeCount(afterDeny) })

  // 5) 付款人真实点击确认到账：qa9101 在“我的垫付 → 待确认”点击新归还单的「确认到账」。
  //    确认动作只走真实 UI 点击（不走 API 代点）；随后用新幂等键重放确认，验证重复拒绝且金额不重复变化。
  current.page = 'my-advances'; current.vp = '1366'
  await openPage({ ...pagesByKey['my-advances'], role: 'qa9101' }, { theme: 'light', vp })
  const statusClicked = await page.eval(`(() => {
    const seg = document.querySelector('[role="radiogroup"][aria-label="垫付状态"]');
    if (!seg) return 'missing';
    const b = Array.from(seg.querySelectorAll('button')).find((x) => (x.innerText || '').trim() === '待确认');
    if (!b) return 'button-missing';
    b.scrollIntoView({ block: 'center' }); b.click(); return 'clicked';
  })()`)
  check('我的垫付状态筛选「待确认」可点', statusClicked === 'clicked', statusClicked)
  let rowReady = false
  if (newRepayment) {
    try {
      await page.waitFor(`Array.from(document.querySelectorAll('.el-table__row')).some((r) => (r.innerText || '').includes(${JSON.stringify(newRepayment.repaymentNo)}))`, { timeout: 12000, label: '付款人待确认归还行' })
      rowReady = true
    } catch { /* 下方 check 给出失败证据 */ }
  }
  check('付款人待确认列表含新归还单', !!newRepayment && rowReady, { repaymentPresent: !!newRepayment, rowReady })
  if (newRepayment && rowReady) {
    const tokenPayer = await apiLogin('qa9101')
    const summaryReq = () => apiCall('GET', '/admin-api/foray/procurement/advance/my-summary', tokenPayer)
    const beforeSummary = await summaryReq()
    const cardValue = () => page.eval(`(() => {
      const li = Array.from(document.querySelectorAll('.cards li')).find((x) => (x.innerText || '').includes('待确认到账'));
      return li ? (li.querySelector('b')?.textContent || '').trim() : null;
    })()`)
    const beforeCard = await cardValue()
    const confirmCap = { value: null }
    const offConfirm = net.hook(
      (url, method) => method === 'POST' && url.includes('/foray/procurement/repayment/confirm'),
      (url, method, paused) => {
        const headers = paused.request?.headers || {}
        let body = null
        try { body = JSON.parse(paused.request?.postData || '{}') } catch { body = paused.request?.postData || null }
        confirmCap.value = { body, idem: idemHeader(headers) }
        return { continue: true }
      },
    )
    let clickErr = null
    try {
      const clickRes = await page.eval(`(() => {
        const row = Array.from(document.querySelectorAll('.el-table__row')).find((r) => (r.innerText || '').includes(${JSON.stringify(newRepayment.repaymentNo)}));
        if (!row) return 'row-missing';
        const b = Array.from(row.querySelectorAll('button')).find((x) => (x.innerText || '').trim() === '确认到账');
        if (!b) return 'button-missing';
        b.scrollIntoView({ block: 'center' }); b.click(); return 'clicked';
      })()`)
      if (clickRes !== 'clicked') clickErr = 'target-unavailable'
      else await page.waitFor(`document.body.innerText.includes('已确认到账。')`, { timeout: 15000, label: '确认到账成功提示' })
    } catch { clickErr = 'action-failed' } finally { offConfirm() }
    check('付款人真实点击「确认到账」成功提示', !clickErr, { outcome: clickErr })
    const capBody = confirmCap.value?.body
    check('确认到账 UI 请求体携带 repaymentId（非错字段 id）',
      !!capBody && Number(capBody.repaymentId) === Number(newRepayment.id) && capBody.id === undefined,
      { captured: Boolean(confirmCap.value), repaymentIdPresent: capBody?.repaymentId !== undefined, wrongFieldPresent: capBody?.id !== undefined })
    check('确认到账 UI 请求带 Idempotency-Key', Boolean(confirmCap.value?.idem), confirmCap.value && { hasIdem: Boolean(confirmCap.value.idem) })
    const afterAdv = await apiWait(() => apiCall('GET', '/admin-api/foray/procurement/advance/get', tokenPayer, { params: { paymentId: String(paymentId) } }),
      (r) => r?.code === 0 && Math.abs(Number(r.data?.pendingConfirmAmount ?? -1)) < 0.001, 6000)
    checkAdvanceAfterConfirmation(afterAdv)
    const expectedSummary = Number(beforeSummary?.data?.pendingConfirmAmount) - 100
    const afterSummary = await apiWait(summaryReq, (r) => r?.code === 0 && Math.abs(Number(r.data?.pendingConfirmAmount) - expectedSummary) < 0.001, 6000)
    checkAdvanceSummaryAfterConfirmation(beforeSummary, afterSummary, expectedSummary)
    let rowGone = false
    try {
      await page.waitFor(`!Array.from(document.querySelectorAll('.el-table__row')).some((r) => (r.innerText || '').includes(${JSON.stringify(newRepayment.repaymentNo)}))`, { timeout: 10000, label: '确认后待确认行移除' })
      rowGone = true
    } catch { /* 下方 check 给出失败证据 */ }
    check('确认到账后 UI 待确认行移除', rowGone, { rowGone })
    const afterCard = await cardValue()
    const parseAmount = (text) => { if (!text) return null; const v = Number(String(text).replace(/[^\d.-]/g, '')); return Number.isFinite(v) ? v : null }
    const afterCardNum = parseAmount(afterCard)
    const expectedPending = afterSummary?.code === 0 ? Number(afterSummary.data?.pendingConfirmAmount) : null
    check('确认到账后 UI「待确认到账」卡片金额随刷新',
      afterCardNum !== null && expectedPending !== null && Math.abs(afterCardNum - expectedPending) < 0.001,
      { beforeCardPresent: Boolean(beforeCard), afterCardPresent: Boolean(afterCard), expectedPending: afterSummary?.code === 0 ? safeAmount(afterSummary.data?.pendingConfirmAmount) : null })
    const dup = await apiCall('POST', '/admin-api/foray/procurement/repayment/confirm', tokenPayer, {
      idem: `qa7-dup-confirm-${Date.now()}`,
      body: { repaymentId: newRepayment.id },
    })
    const dupAdv = await apiCall('GET', '/admin-api/foray/procurement/advance/get', tokenPayer, { params: { paymentId: String(paymentId) } })
    check('重复确认到账被拒（新幂等键）且金额不重复变化',
      (dup.http >= 400 || dup.code !== 0)
      && dupAdv?.code === 0 && Math.abs(Number(dupAdv.data?.pendingConfirmAmount)) < 0.001 && Math.abs(Number(dupAdv.data?.confirmedReturnedAmount) - 100) < 0.001 && Math.abs(Number(dupAdv.data?.outstandingAmount) - 700) < 0.001,
      { dup: financeResponseDetail(dup), ...advanceAmounts(dupAdv) })
  }
}

async function runAttendanceUi() {
  current.scenario = 'attendance-ui'
  const spanText = (minutes) => {
    if (minutes === null || minutes === undefined || Number.isNaN(minutes)) return '—'
    const total = Math.abs(Math.round(Number(minutes)))
    const hours = Math.floor(total / 60)
    const mins = total % 60
    if (!hours) return `${mins}m`
    if (!mins) return `${hours}h`
    return `${hours}h ${mins}m`
  }
  for (const [key, vpKey, theme] of [['attendance-heatmap', '1366', 'light'], ['attendance-heatmap', '390', 'light'], ['attendance-today', '1366', 'light'], ['attendance-day', '390', 'light'], ['requests', '1366', 'light']]) {
    const def = pagesByKey[key]
    const vp = viewports.find((v) => v.key === vpKey)
    await openPage(def, { theme, vp })
    current.page = def.key; current.vp = vpKey
    await page.screenshot(shot(`att-${def.key}-${vpKey}.png`), { fullPage: true }).catch(() => {})
    const text = await page.eval(`document.body.innerText`)
    if (key === 'attendance-heatmap') {
      // 候选 UI 日格为 button.hcell[data-date]；图例里的 .hcell 是 span，不计入日格。
      const dayCells = await page.eval(`(() => Array.from(document.querySelectorAll('button.hcell[data-date]')).map((el) => ({
        date: el.getAttribute('data-date') || '',
        label: (el.getAttribute('aria-label') || '').trim(),
        text: (el.innerText || '').trim(),
      })))()`)
      const validDates = dayCells.every((c) => /^\d{4}-\d{2}-\d{2}$/.test(c.date))
      check(`热力图含真实日格 (${vpKey})`, dayCells.length > 0 && validDates, { count: dayCells.length, sample: dayCells.slice(0, 3), invalid: dayCells.filter((c) => !/^\d{4}-\d{2}-\d{2}$/.test(c.date)).slice(0, 2) })
      const heat = await apiCall('GET', '/admin-api/foray/attendance/heatmap/my', await apiLogin(def.role))
      const byDate = new Map((heat?.data?.days || []).map((d) => [String(d.date), d]))
      const matched = dayCells.filter((c) => byDate.has(c.date))
      const sample = matched.find((c) => Number(byDate.get(c.date)?.actualMinutes) > 0) || matched[0]
      const d = sample ? byDate.get(sample.date) : null
      const expectedParts = d ? [`实际 ${spanText(d.actualMinutes)}`, `有效 ${spanText(d.effectiveMinutes)}`] : []
      check(`热力图日格内容与 API 真数据一致 (${vpKey})`,
        !!sample && heat?.code === 0 && expectedParts.every((p) => sample.label.includes(p)) && sample.label.includes(sample.date)
        && (!d.hasLeave || sample.label.includes('有请假')) && (!d.hasException || sample.label.includes('有异常')),
        { matched: matched.length, sample: sample && { date: sample.date, label: sample.label }, expectedParts, apiCode: heat?.code, day: d && { actualMinutes: d.actualMinutes, effectiveMinutes: d.effectiveMinutes, hasLeave: d.hasLeave, hasException: d.hasException } })
      check(`热力图图例五档文案 (${vpKey})`, /119|120|239|240|359|360|≥360/.test(text), text.slice(0, 160))
    }
    if (key === 'attendance-day') {
      check('日详情展开展示时间线/详情', /时间线|首签|末退|有效|异常|请假/.test(text), text.slice(0, 160))
    }
    check(`${def.key} 无接口/模板泄漏 (${vpKey})`, !/admin-api|\/foray\/|\{\{|undefined|NaN|todo-page|flow-page/.test(text), text.slice(0, 120))
  }
}

/**
 * 状态场景的网络钩子生命周期：ensureRole 前清空，无论 ensureRole/用例是否抛错都在 finally 清空。
 * 防止登录请求被上一场景的失败钩子拦截，或失败后污染后续页面。
 */
export async function withCleanHooks({ clearHook, ensure, hook, action }) {
  clearHook()
  try {
    await ensure()
    if (hook) hook()
    return await action()
  } finally {
    clearHook()
  }
}

async function runStates() {
  current.scenario = 'states'
  for (const state of ['loading', 'empty', 'error']) {
    for (const key of MANIFEST.statesPages) {
      const def = pagesByKey[key]
      if (!def.states.includes(state)) continue
      for (const vpKey of ['1366', '390']) {
        const vp = viewports.find((v) => v.key === vpKey)
        current.page = def.key; current.vp = vpKey
        try {
          await withCleanHooks({
            clearHook: () => net.clear(),
            ensure: async () => {
              await ensureRole(def.role)
              await setViewport(vp.width, vp.height)
              await setTheme('light')
            },
            hook: () => {
              if (state === 'loading') net.hook((url, method) => method === 'GET' && url.includes('/admin-api/'), async () => ({ delay: 2500, then: 'continue' }))
              if (state === 'error') net.hook((url, method) => method === 'GET' && url.includes('/admin-api/'), () => ({ fail: { status: 500, code: 500, msg: '模拟服务异常' } }))
              if (state === 'empty') net.hook(
                (url, method) => method === 'GET' && (/\/admin-api\/.*\/(page|my-page|todo-page)(\?|$)/.test(url) || /\/admin-api\/.*\/stats\/(summary|trend|breakdown|aging)(\?|$)/.test(url)),
                (url) => {
                  if (/\/stats\/summary(\?|$)/.test(url)) return { body: {} }
                  if (/\/stats\/(trend|breakdown|aging)(\?|$)/.test(url)) return { body: [] }
                  return { body: { list: [], total: 0 } }
                })
            },
            action: async () => {
              await page.goto(resolveRoute(def.route))
              await sleep(state === 'loading' ? 600 : 1400)
              await page.screenshot(shot(`s-${def.key}-${state}-${vpKey}.png`), { fullPage: true }).catch(() => {})
              // 采购页还有统计和待办，不能用旁边卡片的提示替代列表本身的状态。
              const listPage = key === 'procurement-list'
              const probe = await page.eval(`(() => {
                const root = document.querySelector('${listPage ? '.procurement__list-top' : 'body'}');
                if (!root) return { text: '', busyText: '' };
                const visible = (e) => {
                  const r = e.getBoundingClientRect();
                  return r.width > 0 && r.height > 0 && e.checkVisibility({ checkOpacity: true, checkVisibilityCSS: true });
                };
                const text = [], busyText = [];
                const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
                while (walker.nextNode()) {
                  const node = walker.currentNode, el = node.parentElement, value = node.data.trim();
                  if (!value || !visible(el)) continue;
                  text.push(value);
                  const busy = el.closest('[role="status"][aria-busy="true"]');
                  if (busy && visible(busy)) busyText.push(value);
                }
                return { text: text.join(' '), busyText: busyText.join(' ') };
              })()`)
              const t = probe.text
              const loading = /正在加载|加载中|请稍候|Loading/i
              const empty = /暂无|没有|无.{0,6}数据|空空如也/
              let ok = false
              if (state === 'loading') ok = listPage ? loading.test(probe.busyText) && !empty.test(t) : loading.test(t)
              if (state === 'empty') ok = empty.test(t) && (!listPage || !probe.busyText)
              if (state === 'error') ok = /失败|异常|错误|重试|稍后再试/.test(t)
              check(`${def.key} ${state} 态可见 (${vpKey})`, ok, { text: t.slice(0, 200), busyText: probe.busyText.slice(0, 200) })
            },
          })
        } catch (e) {
          check(`${def.key} ${state} 态场景执行 (${vpKey})`, false, String(e).slice(0, 300))
        }
      }
    }
  }
}

function hiddenByCollapsedDetails(el) {
  // 关闭的 <details> 只隐藏非首个 <summary> 的后代；summary 自身及其可见子控件仍在渲染。
  // 该函数会被 toString() 注入 page.eval，也由 gate self-test 用假 DOM 直接验证。
  for (let d = el.closest ? el.closest('details') : null; d; ) {
    const outer = d.parentElement ? d.parentElement.closest('details') : null;
    if (!d.open) {
      const summary = Array.from(d.children).find((c) => c.tagName === 'SUMMARY');
      if (!summary || !(summary === el || summary.contains(el))) return true;
    }
    d = outer;
  }
  return false;
}

async function runA11y() {
  current.scenario = 'a11y'
  const keys = ['overview', 'attendance-heatmap', 'procurement-list', 'fund-stats', 'finance-returns', 'approvals']
  for (const key of keys) {
    const def = pagesByKey[key]
    for (const vpKey of ['1366', '390']) {
      const vp = viewports.find((v) => v.key === vpKey)
      await openPage(def, { theme: 'light', vp })
      current.page = def.key; current.vp = vpKey
      const res = await page.eval(`(() => {
        const issues = []; const warnings = [];
        const rgb = (s) => { const m = String(s || '').match(/rgba?\\(([^)]+)\\)/); if (!m) return null; const p = m[1].split(',').map((x) => parseFloat(x)); return { r: p[0], g: p[1], b: p[2], a: p.length > 3 ? p[3] : 1 }; };
        const lum = (c) => { const f = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); }; return 0.2126 * f(c.r) + 0.7152 * f(c.g) + 0.0722 * f(c.b); };
        const ratio = (a, b) => { const l1 = lum(a), l2 = lum(b); return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05); };
        const bgOf = (el) => { for (let e = el; e; e = e.parentElement) { const c = rgb(getComputedStyle(e).backgroundColor); if (c && c.a > 0.5) return c; } return { r: 255, g: 255, b: 255, a: 1 }; };
        if (document.documentElement.lang !== 'zh-CN') issues.push('html lang 不是 zh-CN');
        const h1 = Array.from(document.querySelectorAll('h1'));
        if (h1.length !== 1) issues.push('h1 数量=' + h1.length);
        // 关闭的 <details> 内容仍会给出正尺寸 rect，但浏览器不渲染、innerText 为空；
        // 不能用 innerText 判它「无名称」。同理，只检查实际可见元素。
        const hiddenByCollapsedDetails = ${hiddenByCollapsedDetails.toString()};
        const rendered = (el) => {
          if (hiddenByCollapsedDetails(el)) return false;
          if (typeof el.checkVisibility === 'function') return el.checkVisibility({ checkOpacity: true, checkVisibilityCSS: true });
          const st = getComputedStyle(el), r = el.getBoundingClientRect();
          return st.display !== 'none' && st.visibility !== 'hidden' && r.width > 0 && r.height > 0;
        };
        // Real-browser regression fixture: native details visibility differs for summary vs content,
        // and nested closed details must respect every collapsed ancestor.
        const visibilityFixture = document.createElement('div');
        visibilityFixture.style.cssText = 'position:fixed;left:0;top:0;width:300px;z-index:999999;background:white';
        visibilityFixture.innerHTML = '<details id="qa-outer"><summary id="qa-summary"><button id="qa-summary-button">可见摘要控件</button></summary><div id="qa-content"><button id="qa-content-button">折叠内容控件</button><details id="qa-inner"><summary id="qa-inner-summary"><button id="qa-inner-summary-button">嵌套摘要控件</button></summary><div><button id="qa-inner-content-button">嵌套折叠内容</button></div></details></div></details>';
        document.body.append(visibilityFixture);
        const q = (id) => document.getElementById(id);
        const visibilityCases = {
          closedSummary: rendered(q('qa-summary')) && rendered(q('qa-summary-button')),
          closedContent: !rendered(q('qa-content-button')),
          closedNestedSummary: !rendered(q('qa-inner-summary-button')),
          openOuterNestedSummary: false,
          openOuterInnerContent: false,
          bothOpenNestedContent: false,
        };
        q('qa-outer').open = true;
        visibilityCases.openOuterNestedSummary = rendered(q('qa-inner-summary')) && rendered(q('qa-inner-summary-button'));
        visibilityCases.openOuterInnerContent = !rendered(q('qa-inner-content-button'));
        q('qa-inner').open = true;
        visibilityCases.bothOpenNestedContent = rendered(q('qa-inner-content-button'));
        visibilityFixture.remove();
        const visibilityOk = Object.values(visibilityCases).every(Boolean);
        const unlabeledButtons = Array.from(document.querySelectorAll('button')).filter((b) => { const r = b.getBoundingClientRect(); return r.width > 0 && r.height > 0 && rendered(b) && !((b.innerText || '').trim() || b.getAttribute('aria-label') || b.getAttribute('title')); }).length;
        if (!visibilityOk) issues.push('details 渲染可见性反例失败=' + JSON.stringify(visibilityCases));
        if (unlabeledButtons) issues.push('无名称按钮=' + unlabeledButtons);
        const unlabeledInputs = Array.from(document.querySelectorAll('input:not([type=hidden]), select, textarea')).filter((el) => { const r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0 && rendered(el) && !(el.labels && el.labels.length) && !el.getAttribute('aria-label') && !el.getAttribute('aria-labelledby') && !el.getAttribute('title'); }).length;
        if (unlabeledInputs) issues.push('无 label 表单控件=' + unlabeledInputs);
        const lowContrast = [];
        for (const el of document.querySelectorAll('body *')) {
          const cs = getComputedStyle(el); if (cs.display === 'none' || cs.visibility === 'hidden' || !rendered(el)) continue;
          const own = Array.from(el.childNodes).some((n) => n.nodeType === 3 && (n.textContent || '').trim().length > 1);
          if (!own) continue; const r = el.getBoundingClientRect(); if (r.width < 2 || r.height < 2) continue;
          const fg = rgb(cs.color), bg = bgOf(el); if (!fg) continue;
          const size = parseFloat(cs.fontSize) || 14; const bold = (parseInt(cs.fontWeight, 10) || 400) >= 700;
          const need = (size >= 24 || (bold && size >= 18.66)) ? 3 : 4.5; const cr = ratio(fg, bg);
          if (cr < need) lowContrast.push({ tag: el.tagName, cls: String(el.className || '').slice(0, 60), text: (el.innerText || '').trim().slice(0, 40), ratio: Math.round(cr * 100) / 100, need });
        }
        if (lowContrast.length) issues.push('对比度不足=' + lowContrast.length);
        const smallTargets = [];
        for (const el of document.querySelectorAll('button, a, .el-button')) {
          const r = el.getBoundingClientRect(); const cs = getComputedStyle(el); if (cs.display === 'none' || cs.visibility === 'hidden' || r.width < 2 || !rendered(el)) continue;
          const top = el.closest('.shell-topbar, .shell-sidebar, .page__actions, .el-button--primary');
          if (top && (r.width < 44 || r.height < 44)) smallTargets.push({ tag: el.tagName, text: (el.innerText || '').trim().slice(0, 20), w: Math.round(r.width), h: Math.round(r.height) });
        }
        if (smallTargets.length) issues.push('主操作触控<44=' + smallTargets.length);
        return { issues, warnings, lowContrast: lowContrast.slice(0, 12), smallTargets: smallTargets.slice(0, 12), visibilityCases, h1: h1.map((x) => x.innerText.trim().slice(0, 40)), touchs: document.querySelectorAll('button,a').length };
      })()`)
      a11yRows.push({ page: def.key, vp: vpKey, ...res })
      check(`${def.key} a11y 无阻断问题 (${vpKey})`, res.issues.length === 0, res.issues)
      await page.screenshot(shot(`a11y-${def.key}-${vpKey}.png`), { fullPage: true }).catch(() => {})
    }
  }
}

/**
 * Detail print is mandatory: a missing synthetic procurement application or a stale
 * list/detail/trigger selector is an explicit failure, never an informational skip.
 */
export function evaluatePrintReadiness({ label, mode, listReady, rowCount, opened, detailReady, triggerFound }) {
  const errors = []
  if (mode === 'detail') {
    if (!listReady) errors.push(`${label} 列表未就绪（等待超时）：未出现可点击的申请单行`)
    if (rowCount < 1) errors.push(`${label} 缺少合成申请记录：详情打印必测，不得跳过`)
    if (rowCount > 0 && !opened) errors.push(`${label} 详情选择器失效：找到列表行但未能打开申请单`)
    if (opened && !detailReady) errors.push(`${label} 详情选择器失效：.pdetail__body 未出现`)
  }
  if (!triggerFound) errors.push(`${label} 打印选择器失效：未找到可点击的打印入口`)
  return errors
}

async function runPrint() {
  current.scenario = 'print'
  const vp = viewports.find((v) => v.key === '1366')
  for (const target of MANIFEST.printTargets) {
    const baseDef = pagesByKey[target.page]
    const def = target.pageOverride ? { ...baseDef, ...target.pageOverride } : baseDef
    current.page = target.page; current.vp = '1366'
    try {
      await openPage(def, { theme: 'light', vp })
      const ready = { listReady: true, rowCount: 0, opened: false, detailReady: false }
      if (target.mode === 'detail') {
        // 采购详情打印默认必测：列表等待就绪（超时即失败），再打开一条合成记录；缺记录不得静默跳过。
        ready.listReady = false
        try {
          await page.waitFor(`document.querySelectorAll('.el-table__row').length > 0`, { timeout: PRINT_LIST_WAIT_MS, label: `${target.label} 列表就绪` })
          ready.listReady = true
        } catch (e) { log(`  ✗ ${target.label} 列表等待超时：${e instanceof Error ? e.message : String(e)}`) }
        ready.rowCount = Number(await page.eval(`document.querySelectorAll('.el-table__row').length`).catch(() => 0))
        if (ready.listReady && ready.rowCount > 0) {
          try {
            ready.opened = await page.eval(`(() => {
              const row = document.querySelector('.el-table__body-wrapper .el-table__row, .el-table__row');
              if (!row) return false; row.scrollIntoView({ block: 'center' }); row.click(); return true;
            })()`)
          } catch (e) { log(`  ✗ ${target.label} 申请单行点击异常：${e instanceof Error ? e.message : String(e)}`) }
          if (ready.opened) {
            try {
              await page.waitFor(`!!document.querySelector('.pdetail__body')`, { timeout: PRINT_DETAIL_WAIT_MS, label: `${target.label} 详情抽屉打开` })
              ready.detailReady = true
            } catch (e) { log(`  ✗ ${target.label} 详情等待超时：${e instanceof Error ? e.message : String(e)}`) }
            await sleep(400)
            try { await page.waitSettled({ quietMs: 400, timeout: 8000 }) } catch { /* ignore */ }
          }
        }
        const preErrors = evaluatePrintReadiness({ label: target.label, mode: target.mode, ...ready, triggerFound: true })
        if (preErrors.length) {
          check(`${target.label} 打印前置条件（列表就绪、合成记录、详情选择器）`, false, preErrors)
          continue
        }
        check(`${target.label} 打印前置条件（列表就绪、合成记录、详情选择器）`, true, { rows: ready.rowCount })
      }
      // 非阻塞钩子：真实点击打印入口，只覆盖 window.print，避免 Chrome 原生打印对话框锁住 CDP printToPDF。
      await page.eval(`(() => {
        window.__qaPrintCalls = 0; window.__qaPrintHtmlClass = '';
        window.__qaOriginalPrint = window.print;
        window.print = () => { window.__qaPrintCalls++; window.__qaPrintHtmlClass = document.documentElement.className || ''; };
      })()`)
      let clicked = false
      try {
        clicked = await page.eval(`(() => {
          const wanted = ${JSON.stringify(target.trigger)};
          const el = Array.from(document.querySelectorAll('button, a')).find((e) => { const st = getComputedStyle(e); const r = e.getBoundingClientRect(); return st.display !== 'none' && st.visibility !== 'hidden' && r.width > 0 && r.height > 0 && (e.textContent || '').trim().includes(wanted); });
          if (!el) return false; el.scrollIntoView({ block: 'center' }); el.click(); return true;
        })()`)
      } catch { clicked = false }
      await sleep(1000)
      if (clicked) { try { await page.waitSettled({ quietMs: 400, timeout: 8000 }) } catch { /* ignore */ } }
      const printed = await page.eval(`({ calls: window.__qaPrintCalls || 0, htmlClass: window.__qaPrintHtmlClass || '' })`)
      const triggerErrors = evaluatePrintReadiness({ label: target.label, mode: target.mode, listReady: true, rowCount: 1, opened: true, detailReady: true, triggerFound: clicked })
      check(`${target.label} 打印入口可触发 window.print`, clicked && printed.calls > 0, clicked ? { clicked, calls: printed.calls } : triggerErrors)
      if (triggerErrors.length) continue
      if (target.mode === 'detail') {
        check(`${target.label} 打印时带 print-detail 标记`, /(^|\s)print-detail(\s|$)/.test(printed.htmlClass), printed.htmlClass)
        // 原生对话框期间标记会保留到打印完成；mock 立即返回，这里按真实时序补回标记再检查打印媒体。
        await page.eval(`document.documentElement.classList.add('print-detail')`)
      }
      await page.conn.send('Emulation.setEmulatedMedia', { media: 'print' }, page.sessionId)
      await sleep(300)
      const info = await page.eval(`(() => {
        const body = document.body;
        const allText = body ? body.innerText : '';
        const area = document.querySelector('.print-area') || document.querySelector('.page') || body;
        const cs = getComputedStyle(body);
        const vis = Array.from(document.querySelectorAll('.no-print')).filter((e) => { const st = getComputedStyle(e); return st.display !== 'none' && st.visibility !== 'hidden'; }).length;
        return {
          bodyTextLen: allText.length, bodyText: allText.slice(0, 1500),
          areaText: (area ? area.innerText : '').slice(0, 800),
          hasPrintOnly: !!document.querySelector('.print-only'), hasPrintArea: !!document.querySelector('.print-area'),
          bg: cs.backgroundColor, visibleNoPrint: vis, htmlClass: document.documentElement.className
        };
      })()`)
      const bodyText = info.bodyText || ''
      check(`${target.label} 打印媒体页面正文可见`, info.bodyTextLen >= 20, { bodyTextLen: info.bodyTextLen, bodyText: bodyText.slice(0, 160) })
      check(`${target.label} 打印正文含真实业务内容`, new RegExp(target.bodyPattern).test(bodyText), bodyText.slice(0, 240))
      check(`${target.label} 打印隐藏 .no-print`, info.visibleNoPrint === 0, { visibleNoPrint: info.visibleNoPrint })
      if (target.fixtureMustInclude?.length) {
        const missing = target.fixtureMustInclude.filter((p) => {
          const v = getPath(meta(), p)
          return v === undefined || v === null || String(v).trim() === '' || !bodyText.includes(String(v))
        })
        check(`${target.label} 打印正文含真实资金行字段（采购单号/付款人/金额）`, missing.length === 0, { missing, values: target.fixtureMustInclude.map((p) => getPath(meta(), p)) })
      }
      check(`${target.label} 打印白底`, /rgb\(255,\s*255,\s*255\)|rgba\(255,\s*255,\s*255/i.test(info.bg), info.bg)
      const png = shot(`print-${target.key}.png`)
      try { await page.screenshot(png, { fullPage: true }) } catch { /* ignore */ }
      const pdfPath = join(SHOTS_DIR, `print-${target.key}.pdf`)
      try {
        await page.conn.send('Page.bringToFront', {}, page.sessionId).catch(() => {})
        const pdf = await page.conn.send('Page.printToPDF', { printBackground: true, preferCSSPageSize: true }, page.sessionId)
        writeFileSync(pdfPath, Buffer.from(pdf.data, 'base64'))
        shots.push(`print-${target.key}.pdf`)
        check(`${target.label} 生成 PDF`, pdf.data.length > 1000, pdf.data.length)
        let pdfText = ''
        try {
          pdfText = execFileSync('pdftotext', ['-layout', pdfPath, '-'], { encoding: 'utf8', timeout: 30000 })
          writeFileSync(join(SHOTS_DIR, `print-${target.key}.txt`), pdfText)
        } catch (e) {
          check(`${target.label} PDF 正文可提取（pdftotext）`, false, String(e).slice(0, 200))
        }
        const compact = pdfText.replace(/\s+/g, '')
        const pdfOk = compact.length >= 20 && new RegExp(target.pdfPattern).test(pdfText)
        check(`${target.label} 真实 PDF 正文非空且含业务内容`, pdfOk, { chars: compact.length, sample: pdfText.replace(/\s+/g, ' ').slice(0, 240) })
        if (target.fixtureMustInclude?.length) {
          const missingPdf = target.fixtureMustInclude.filter((p) => {
            const v = getPath(meta(), p)
            return v === undefined || v === null || String(v).trim() === '' || !compact.includes(String(v).replace(/\s+/g, ''))
          })
          check(`${target.label} 真实 PDF 含实际资金行字段（采购单号/付款人/金额）`, missingPdf.length === 0, missingPdf)
        }
      } catch (e) { check(`${target.label} 生成 PDF`, false, String(e)) }
    } catch (e) {
      check(`${target.label} 打印场景执行`, false, String(e).slice(0, 300))
    } finally {
      await page.conn.send('Emulation.setEmulatedMedia', { media: 'screen' }, page.sessionId).catch(() => {})
      await page.eval(`document.documentElement.classList.remove('print-detail')`).catch(() => {})
    }
  }
}

// OA-32: compare live API projections with the actual overview, not schedule cards.
async function runWorkbench() {
  current.scenario = 'workbench'; current.page = 'overview'; current.vp = '1366'
  const def = pagesByKey.overview
  const vp = viewports.find((v) => v.key === '1366')
  await openPage(def, { vp })
  const token = await apiLogin(def.role)
  const today = shanghaiToday()
  const start = shDate(new Date(`${today}T12:00:00+08:00`).getTime() - 84 * 86400000)
  const advance = await apiCall('GET', '/admin-api/foray/procurement/advance/my-summary', token)
  const heat = await apiCall('GET', '/admin-api/foray/attendance/heatmap/my', token, { params: { startDate: start, endDate: today } })
  check('OA32 advance live API succeeds', advance.code === 0, advance)
  check('OA32 heatmap live API succeeds', heat.code === 0, heat)
  const amount = String(advance.data?.pendingReturnAmount ?? '')
  const count = advance.data?.unsettledCount
  const summary = heat.data?.summary || {}
  const text = await page.eval('document.body.innerText')
  const displayed = await page.eval(`({ amount: document.querySelector('.advance__amount')?.textContent.trim(),
    columns: document.querySelectorAll('.hm__chart .hm__col').length,
    cells: Array.from(document.querySelectorAll('.hm__chart a'), (a) => ({
      date: new URL(a.href).searchParams.get('date'), classes: Array.from(a.classList), title: a.title,
    })) })`)
  check('OA32 own pending amount and count match API', amount !== '' && Number.isInteger(count) &&
    (count === 0 && Number(amount) === 0 ? text.includes('当前没有待归还') : Number(String(displayed.amount).replace(/[^0-9.-]/g, '')) === Number(amount) && text.includes('未结垫付 ' + count + ' 笔')), { shown: displayed.amount, amount, count })
  const days = heat.data?.days || []
  const mismatch = days.findIndex((day, i) => {
    const cell = displayed.cells[i]
    return cell?.date !== day.date || !cell.classes.includes(`hm__cell--l${day.level}`) || !cell.title.startsWith(day.date)
  })
  check('OA32 recent thirteen week heatmap matches API', heat.data?.startDate === start && heat.data?.endDate === today &&
    days.length === 85 && displayed.columns === 13 && displayed.cells.length === days.length && mismatch === -1,
    { columns: displayed.columns, cells: displayed.cells.length, mismatch, cell: displayed.cells[mismatch], day: days[mismatch] })
  check('OA32 month attendance summary matches API', Number.isInteger(summary.monthAttendanceDays) && Number.isInteger(summary.monthEffectiveMinutes) && text.includes(`本月出勤 ${summary.monthAttendanceDays} 天`) && text.includes(`有效工时 ${(summary.monthEffectiveMinutes / 60).toFixed(1)}h`), summary)
  // Follow actual anchors and require the receiving page to retain the filter/date.
  for (const [name, selector, path, query, ready] of [
    ['advance', 'a.advance__amount', '/procurement', { tab: 'advances', status: 'pending_return' },
      `document.querySelector('[aria-label="我的垫付概览"]') !== null`],
    ['day', `.hm__chart a[href*="date=${today}"]`, '/attendance', { view: 'heatmap', date: today },
      `document.querySelector('.day__date')?.textContent.includes('${today}')`],
    ['month', 'a.overview__title-link[href*="view=heatmap"]', '/attendance', { view: 'heatmap' },
      `document.querySelector('.hm-stats') !== null`],
  ]) {
    await openPage(def, { vp })
    const hasTarget = (url) => url.pathname === path && Object.entries(query).every(([key, value]) => url.searchParams.get(key) === value)
    const href = await page.eval(`document.querySelector(${JSON.stringify(selector)})?.href || ''`)
    if (!check('OA32 detail anchor exists ' + name, href && hasTarget(new URL(href)), href)) continue
    await page.clickVisible(selector)
    await page.waitFor(`location.pathname === ${JSON.stringify(path)} && (${ready})`, { label: 'OA32 detail navigation ' + name })
    const target = await page.eval('location.href')
    check('OA32 detail navigation preserves query ' + name, hasTarget(new URL(target)), target)
  }
  await openPage(def, { vp })
  await capture(def, 'workbench-live-1366.png', '1366')
}

// External API writes deliberately do not emit frontend events. The open overview
// must discover them through its real refresh subscription/polling, without goto/reload.
async function runWorkbenchActions() {
  current.scenario = 'workbench-actions'; current.page = 'overview'; current.vp = '1366'
  const vp = viewports.find((v) => v.key === '1366')
  const fin = meta().browserFinance
  const payer = await apiLogin('qa9101'), finance = await apiLogin('qa9104')
  const member = await apiLogin('qa9102'), leader = await apiLogin('qa9103'), admin = await apiLogin('admin')
  const today = shanghaiToday()
  const nonce = () => `qa7-wb-${Date.now()}-${Math.random().toString(36).slice(2)}`
  const must = (r, label) => { check(label, r?.code === 0, r); if (r?.code !== 0) throw new Error(label + ' failed'); return r.data }
  const summary = () => apiCall('GET', '/admin-api/foray/procurement/advance/my-summary', payer)
  const moneyDom = async (data) => {
    const state = await page.eval(`({text:document.body.innerText, amount:document.querySelector('.advance__amount')?.textContent || ''})`)
    return Number(String(state.amount).replace(/[^0-9.-]/g, '')) === Number(data.pendingReturnAmount) && state.text.includes(`未结垫付 ${data.unsettledCount} 笔`)
  }
  const observe = async (name, endpoint, read, matches, changed) => {
    const base = page.requests.filter((r) => r.url.includes(endpoint)).length
    const deadline = Date.now() + 75000
    let last, equal = false, hits = base
    while (Date.now() < deadline) {
      last = await read()
      hits = page.requests.filter((r) => r.url.includes(endpoint)).length
      if (last?.code === 0 && hits > base && changed(last.data) && await matches(last.data)) { equal = true; break }
      await sleep(500)
    }
    check(`OA32 API-triggered ${name}: open overview automatically refetches and matches changed API`, equal, { base, hits, code:last?.code })
  }
  if (!fin?.paid?.id || !fin?.payments?.[0]?.id) throw new Error('OA32 missing browserFinance paid payment fixture')
  const paymentId = fin.payments[0].id
  const repayment = must(await apiCall('POST', '/admin-api/foray/procurement/repayment/create', finance, {
    idem:nonce(), body:{payerUserId:9101, repaymentDate:today, totalAmount:'1.00', items:[{paymentId,amount:'1.00'}],remark:'QA7 workbench external action'}
  }), 'OA32 prepare real pending repayment')
  await openPage({...pagesByKey.overview,role:'qa9101'}, {vp})
  const before = must(await summary(), 'OA32 before confirmation summary')
  must(await apiCall('POST','/admin-api/foray/procurement/repayment/confirm',payer,{idem:nonce(),body:{repaymentId:repayment.id}}),'OA32 real external repayment confirmation')
  await observe('repayment confirmation','/advance/my-summary',summary,moneyDom,(d)=>Number(d.pendingReturnAmount)===Number(before.pendingReturnAmount)-1)
  const preRefund = must(await summary(), 'OA32 before refund summary')
  must(await apiCall('POST','/admin-api/foray/procurement/refund/create',finance,{idem:nonce(),body:{applicationId:fin.paid.id,refundDate:today,totalAmount:'1.00',reason:'QA7 external workbench refund',allocations:[{paymentId,amount:'1.00',sourceType:'PERSONAL'}]}}),'OA32 real external refund')
  await observe('refund','/advance/my-summary',summary,moneyDom,(d)=>Number(d.pendingReturnAmount)===Number(preRefund.pendingReturnAmount)-1)

  await openPage(pagesByKey.overview,{vp})
  // W-1 Thursday is the A3 fixture (09–11, 13–15). Correct two distinct
  // original punches, so each approval changes *visible* hours, even across months.
  const week = meta().attendanceCalendar?.w1
  if (!week) throw new Error('OA32 missing W-1 calendar fixture')
  const day = shDate(Date.parse(`${week}T12:00:00+08:00`) + 3 * 86400000)
  const detail = () => apiCall('GET', '/admin-api/foray/attendance/day/detail', member, { params: { date: day } })
  const initial = must(await detail(), 'OA32 original day detail')
  const originalId = (time, type) => initial.punches?.find((x) => x.status === 0 &&
    x.punchType === type && x.punchTime === `${day} ${time}`)?.id
  const heat = () => apiCall('GET','/admin-api/foray/attendance/heatmap/my',member,{params:{startDate:shDate(new Date(`${today}T12:00:00+08:00`).getTime()-84*86400000),endDate:today}})
  const dayRow = (d) => d.days?.find((x)=>x.date===day)
  const heatDom = async (d) => {
    const row = dayRow(d), sum = d.summary || {}
    const dom = await page.eval(`({cell:document.querySelector('.hm__chart a[href*="date=${day}"]')?.getAttribute('title'),text:document.body.innerText})`)
    const mins = row?.effectiveMinutes
    const duration = mins >= 60 ? `${Math.floor(mins/60)}h${mins%60 ? ' '+mins%60+'m' : ''}` : `${mins}m`
    return !!row && !!dom.cell && dom.cell.includes(duration) && dom.text.includes(`本月出勤 ${sum.monthAttendanceDays} 天`) && dom.text.includes(`有效工时 ${(sum.monthEffectiveMinutes/60).toFixed(1)}h`)
  }
  const correction = async (from, to, type) => {
    const punchId = originalId(from, type)
    if (!punchId) throw new Error(`OA32 missing original punch ${day} ${from}`)
    const rid = must(await apiCall('POST', '/admin-api/foray/attendance/request/submit', member, {
      body: { type: 'CORRECTION', punchId, punchType: type, punchTime: `${day} ${to}`,
        reason: 'QA7 workbench correction', requestKey: nonce() },
    }), 'OA32 submit real correction')
    const request = () => apiCall('GET', '/admin-api/foray/attendance/request/get', member, { params: { id: rid } })
    const { processInstanceId } = must(await request(), 'OA32 correction detail')
    const match = (r) => processInstanceId && r.data?.list?.find((t) => t.processInstanceId === processInstanceId)
    const tasks = await apiWait(() => apiCall('GET', '/admin-api/bpm/task/todo-page', leader,
      { params: { pageNo: 1, pageSize: 100 } }), (r) => r.code !== 0 || match(r), 20000)
    const task = match(tasks)
    if (!check('OA32 correction has matching real BPM task', tasks.code === 0 && task?.id,
      { rid, processInstanceId, code: tasks.code })) throw new Error('missing real correction task')
    must(await apiCall('PUT', '/admin-api/bpm/task/approve', leader,
      { body: { id: task.id, reason: 'QA7 workbench approval', variables: {} } }), 'OA32 real correction approval')
    const result = await apiWait(request, (r) => r.code !== 0 || r.data?.status !== 'PENDING')
    if (!check('OA32 correction reaches approved state', result.code === 0 && result.data?.status === 'APPROVED',
      { rid, code: result.code, status: result.data?.status })) throw new Error('correction was not approved')
  }
  const settle = () => apiCall('POST', '/admin-api/foray/attendance/week/settle', admin,
    { body: { weekStartDate: week, userId: 9102 } })
  const preCorrection = must(await heat(), 'OA32 before correction heatmap')
  check('OA32 original Thursday shows four hours', dayRow(preCorrection)?.effectiveMinutes === 240 &&
    await heatDom(preCorrection), dayRow(preCorrection))
  await correction('09:00:00', '08:00:00', 1)
  await observe('correction approval', '/attendance/heatmap/my', heat, heatDom,
    (d) => dayRow(d)?.hasCorrection === true && dayRow(d)?.effectiveMinutes === 300)
  must(await settle(), 'OA32 initial real settlement')
  const baseline = must(await detail(), 'OA32 before recalculation day detail')
  await correction('15:00:00', '16:00:00', 2)
  must(await settle(), 'OA32 real changed settlement recalculation')
  const recalculated = must(await detail(), 'OA32 recalculated day detail')
  check('OA32 settled version advances after changed punch', Number.isInteger(baseline.calculationVersion) &&
    recalculated.calculationVersion > baseline.calculationVersion,
    { before: baseline.calculationVersion, after: recalculated.calculationVersion })
  await observe('settlement recalculation', '/attendance/heatmap/my', heat, heatDom,
    (d) => dayRow(d)?.effectiveMinutes === 360 && dayRow(d)?.settled === true)
  await capture(pagesByKey.overview,'workbench-after-api-actions-1366.png','1366')
}

async function runRefresh() {
  current.scenario = 'refresh'
  const def = pagesByKey.overview
  const vp = viewports.find((v) => v.key === '1366')
  current.page = 'overview'; current.vp = '1366'
  await openPage(def, { theme: 'light', vp })
  const count = () => page.requests.filter((r) => r.url.includes('/admin-api/')).length
  const before = count()
  await page.eval(`window.dispatchEvent(new CustomEvent('foray:data-changed', { detail: { domain: 'finance', at: Date.now(), reason: 'qa' } }))`)
  await sleep(1200)
  check('显式 foray:data-changed 立即触发重取', count() > before, { before, after: count() })
  // 跨标签：第二个页面写 storage 信号，第一页应重取；storage 值只含域与失效标识
  // 注意：新开 target 会把第一页推到后台（visibilityState=hidden），而 refreshBus 在隐藏页只挂起不请求；
  // 这里必须先把第一页 bringToFront，才是「可见页 + 跨标签 storage」场景。
  const { targetId: tab2Target, sessionId: sid2 } = await attachPage(chrome.conn, { width: 1366, height: 768 })
  page2 = new Page(chrome.conn, sid2, { baseUrl: UI_URL, timeoutMs: TIMEOUT_MS, log })
  await page2.init()
  await page2.goto('/overview')
  await sleep(1200)
  await page.conn.send('Page.bringToFront', {}, page.sessionId)
  await sleep(300)
  const tabVisibility = await page.eval('document.visibilityState')
  const beforeTab = count()
  await page2.eval(`localStorage.setItem('foray:data-changed', JSON.stringify({ domain: 'finance', at: Date.now(), nonce: 'qa7' }))`)
  await sleep(1200)
  check('跨标签 storage 信号触发重取（≤200ms 目标）', count() > beforeTab, { visibility: tabVisibility, beforeTab, after: count() })
  const stored = await page2.eval(`localStorage.getItem('foray:data-changed')`)
  check('跨标签信号不携带资金/凭证数据', !/amount|money|token|password|cookie|Bearer|¥|￥/i.test(stored || ''), stored)
  await chrome.conn.send('Target.closeTarget', { targetId: tab2Target }).catch(() => {})
  page2 = null
  await page.conn.send('Page.bringToFront', {}, page.sessionId)
  await sleep(300)
  // 失败保留旧值：拦截全部 API 失败后触发刷新，旧内容仍在
  const oldText = await page.eval(`document.body.innerText`)
  net.clear()
  net.hook((url, method) => method === 'GET' && url.includes('/admin-api/'), () => ({ fail: { status: 500, code: 500, msg: '模拟服务异常' } }))
  await page.eval(`window.dispatchEvent(new CustomEvent('foray:data-changed', { detail: { domain: 'finance' } }))`)
  await sleep(1500)
  const newText = await page.eval(`document.body.innerText`)
  check('刷新失败保留旧值（不清空页面）', oldText.trim().length > 50 && newText.trim().length >= oldText.trim().length * 0.6, { oldLen: oldText.length, newLen: newText.length })
  net.clear()

  // 隐藏页：visibilityState=hidden 时显式事件只挂起，不请求；转可见后补取。
  await openPage(def, { theme: 'light', vp })
  const hiddenBase = count()
  await page.eval(`(() => { Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'hidden' }); document.dispatchEvent(new Event('visibilitychange')); })()`)
  await page.eval(`window.dispatchEvent(new CustomEvent('foray:data-changed', { detail: { domain: 'finance', at: Date.now(), reason: 'qa-hidden' } }))`)
  await sleep(1200)
  check('隐藏页暂停：显式事件不触发请求', count() === hiddenBase, { before: hiddenBase, after: count() })
  await page.eval(`(() => { Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'visible' }); document.dispatchEvent(new Event('visibilitychange')); })()`)
  const hiddenDeadline = Date.now() + 8000
  while (count() <= hiddenBase && Date.now() < hiddenDeadline) await sleep(200)
  check('转可见后补取隐藏期间的显式事件', count() > hiddenBase, { before: hiddenBase, after: count() })
  await page.eval(`(() => { try { delete document.visibilityState } catch (e) {} })()`).catch(() => {})
  await sleep(800)

  // in-flight：第一次重取挂起时第二次事件只标 dirty；放行后必须补取第二次（不并发）。
  await openPage(def, { theme: 'light', vp })
  const advanceHits = () => page.requests.filter((r) => r.url.includes('/admin-api/') && r.url.includes('/advance/my-summary')).length
  const advBase = advanceHits()
  let releaseGate
  const gate = new Promise((resolve) => { releaseGate = resolve })
  let firstSeenResolve
  const firstSeen = new Promise((resolve) => { firstSeenResolve = resolve })
  let delayedOnce = false
  const offInflight = net.hook(
    (url, method) => method === 'GET' && url.includes('/advance/my-summary'),
    async () => {
      if (!delayedOnce) { delayedOnce = true; firstSeenResolve(); await gate }
      return { continue: true }
    },
  )
  await page.eval(`window.dispatchEvent(new CustomEvent('foray:data-changed', { detail: { domain: 'finance', at: Date.now(), reason: 'qa-inflight' } }))`)
  const inflightEntered = await Promise.race([firstSeen.then(() => true), sleep(4000).then(() => false)])
  check('in-flight：首次重取请求进入挂起', inflightEntered, { advBase })
  const advDuring = advanceHits()
  await page.eval(`window.dispatchEvent(new CustomEvent('foray:data-changed', { detail: { domain: 'finance', at: Date.now(), reason: 'qa-inflight-dirty' } }))`)
  await sleep(600)
  check('in-flight 期间只标 dirty，不并发第二请求', advanceHits() === advDuring, { during: advDuring, now: advanceHits() })
  releaseGate()
  let inflightCaught = false
  const inflightDeadline = Date.now() + 10000
  while (Date.now() < inflightDeadline) { if (advanceHits() >= advBase + 2) { inflightCaught = true; break } await sleep(200) }
  check('in-flight 结束后补取第二次', inflightCaught, { advBase, final: advanceHits() })
  offInflight()
  net.clear()
  await sleep(600)

  // 上海午夜：页面时钟模拟上海 23:59:50，10 秒后跨到次日；首页必须强制重取。
  const shToday = shanghaiToday()
  const shNext = shanghaiNextDay(shToday)
  const fakeBaseIso = new Date(`${shToday}T23:59:50+08:00`).toISOString()
  const midInit = await page.addInitScript(`(() => {
    const RealDate = Date; const realBase = RealDate.now(); const fakeBase = RealDate.parse(${JSON.stringify(fakeBaseIso)});
    class FakeDate extends RealDate {
      constructor(...args) { if (args.length === 0) super(fakeBase + (RealDate.now() - realBase)); else super(...args); }
      static now() { return fakeBase + (RealDate.now() - realBase); }
    }
    window.Date = FakeDate;
  })()`)
  let midnightOk = false
  let dateNow = ''
  let midBase = 0
  let midAfter = 0
  try {
    await page.goto('/overview')
    await sleep(1200)
    midBase = count()
    const readDate = () => page.eval(`(() => { const p = new Intl.DateTimeFormat('en-US', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(new Date()); const m = Object.fromEntries(p.map((x) => [x.type, x.value])); return m.year + '-' + m.month + '-' + m.day })()`)
    const dateBefore = await readDate()
    const midDeadline = Date.now() + 16000
    while (Date.now() < midDeadline) {
      dateNow = await readDate()
      midAfter = count()
      if (dateNow === shNext && midAfter > midBase) { midnightOk = true; break }
      await sleep(300)
    }
    check('上海午夜跨日强制重取（页面时钟模拟）', midnightOk && dateBefore === shToday, { before: dateBefore, after: dateNow, expected: shNext, requestsBefore: midBase, requestsAfter: midAfter })
  } catch (e) {
    check('上海午夜跨日强制重取（页面时钟模拟）', false, e instanceof Error ? e.message : String(e))
  } finally {
    await page.removeInitScript(midInit)
    await page.goto('/overview')
    await sleep(1000)
  }

  if (SLOW_REFRESH) {
    await openPage(def, { theme: 'light', vp })
    const b = count()
    await sleep(61000)
    check('常驻首页 60s 低频刷新', count() > b, { before: b, after: count() })
  } else note('常驻首页 60s 低频刷新', 'QA_REFRESH_SLOW=0，跳过 61s 等待')
}

const SCENARIOS = {
  matrix: runMatrix, states: runStates, 'finance-ui': runFinanceUi, 'finance-actions': runFinanceActions,
  // Print the mixed-payment seed before the OA-32 refund changes its net amounts.
  'attendance-ui': runAttendanceUi, workbench: runWorkbench, print: runPrint,
  'workbench-actions': runWorkbenchActions, a11y: runA11y, refresh: runRefresh,
}

// Six required viewport widths for every manifest page in the matrix scenario.
const GATE_SIX_VIEWPORTS = ['360', '390', '430', '768', '1366', '1920']

/**
 * Independent browser gate: returns a list of human-readable errors.
 * Fails on zero execution, required skips, a selected scenario with no executed
 * check, and missing six-viewport matrix evidence for any manifest page.
 */
export function evaluateBrowserGate(allChecks, selected, manifest) {
  const errors = []
  const executed = allChecks.filter((c) => c && c.ok === true && !c.skipped)
  const requiredSkipped = allChecks.filter((c) => c && c.skipped && !c.informational)
  if (!allChecks.length) errors.push('零执行：未采集到任何断言')
  if (!executed.length) errors.push('零执行：无任何通过断言')
  if (requiredSkipped.length) {
    errors.push(`必测跳过 ${requiredSkipped.length} 项：` + requiredSkipped.slice(0, 3).map((c) => c.name).join('; '))
  }
  for (const s of selected) {
    if (!allChecks.some((c) => c.scenario === s && !c.skipped)) errors.push(`场景 ${s} 零执行`)
  }
  if (selected.includes('finance-actions') && !allChecks.some(c => c.scenario === 'finance-actions' && c.name === VOUCHER_CHECK && !c.skipped)) {
    errors.push('首次采购凭证落库/同 ID 下载证据未执行')
  }
  if (selected.includes('matrix')) {
    const pages = (manifest?.pages || []).map((p) => p.key)
    const vps = (manifest?.viewports || []).map((v) => v.key)
    if (!pages.length) errors.push('manifest.pages 为空')
    for (const vp of GATE_SIX_VIEWPORTS) {
      if (!vps.includes(vp)) errors.push(`manifest 缺少六尺寸视口 ${vp}`)
    }
    for (const pageKey of pages) {
      for (const vp of GATE_SIX_VIEWPORTS) {
        const ok = allChecks.some((c) => c.scenario === 'matrix' && c.page === pageKey && c.vp === vp &&
          c.ok === true && !c.skipped)
        if (!ok) errors.push(`六尺寸证据缺失 matrix/${pageKey}/${vp}`)
      }
    }
  }
  return errors
}

async function gateSelfTest() {
  const assert = (cond, msg) => { if (!cond) throw new Error('gate self-test: ' + msg) }
  const manifest = {
    pages: [{ key: 'p1' }, { key: 'p2' }],
    viewports: ['360', '390', '430', '768', '1366', '1440', '1920'].map((key) => ({ key })),
  }
  const full = []
  for (const p of manifest.pages) {
    for (const vp of ['360', '390', '430', '768', '1366', '1920']) {
      full.push({ scenario: 'matrix', page: p.key, vp, name: `m ${p.key} ${vp}`, ok: true })
    }
  }
  assert(evaluateBrowserGate(full, ['matrix'], manifest).length === 0, 'complete matrix must pass')
  let errs = evaluateBrowserGate([], ['matrix'], manifest)
  assert(errs.some((e) => e.includes('零执行')), 'zero execution must fail')
  errs = evaluateBrowserGate([{ scenario: 'matrix', page: 'p1', vp: '360', name: 'failed', ok: false }], ['matrix'], manifest)
  assert(errs.some((e) => e.includes('无任何通过断言')) && errs.some((e) => e.includes('六尺寸证据缺失')), 'failed/unexecuted must fail')
  errs = evaluateBrowserGate(full.filter((c) => !(c.page === 'p1' && c.vp === '360')), ['matrix'], manifest)
  assert(errs.some((e) => e.includes('matrix/p1/360')), 'missing viewport evidence must fail')
  errs = evaluateBrowserGate([...full, { scenario: 'matrix', page: 'p1', vp: '360', name: 'required', ok: true, skipped: true }], ['matrix'], manifest)
  assert(errs.some((e) => e.includes('必测跳过')), 'required skip must fail')
  errs = evaluateBrowserGate([...full, { scenario: 'matrix', page: 'p1', vp: '360', name: 'note', ok: true, skipped: true, informational: true }], ['matrix'], manifest)
  assert(errs.length === 0, 'informational note must not fail')
  errs = evaluateBrowserGate(full, ['matrix', 'states'], manifest)
  assert(errs.some((e) => e.includes('场景 states 零执行')), 'selected scenario zero execution must fail')

  // runStates 钩子生命周期：ensureRole 前先清空旧钩子；成功/ensureRole 失败/用例异常都在 finally 清空。
  const order = []
  const mk = (extra = {}) => ({
    clearHook: () => order.push('clear'),
    ensure: async () => { order.push('ensure'); await extra.ensure?.() },
    hook: () => order.push('hook'),
    action: async () => { order.push('action'); await extra.action?.() },
  })
  await withCleanHooks(mk())
  assert(order.join(',') === 'clear,ensure,hook,action,clear', 'state hook order must clear→ensure→hook→action→clear, got ' + order.join(','))
  order.length = 0
  let threw = false
  try { await withCleanHooks(mk({ ensure: async () => { throw new Error('ensureRole failed') } })) } catch { threw = true }
  assert(threw && order.join(',') === 'clear,ensure,clear', 'ensureRole failure must still clear hook, got ' + order.join(','))
  order.length = 0
  threw = false
  try { await withCleanHooks(mk({ action: async () => { throw new Error('case failed') } })) } catch { threw = true }
  assert(threw && order.join(',') === 'clear,ensure,hook,action,clear', 'case failure must still clear hook, got ' + order.join(','))

  // 折叠菜单可达性：关闭 details 只跳过内容，首个 summary 及其可见子控件仍被测；嵌套逐层判断。
  const fake = (tag, extra = {}) => {
    const n = { tagName: tag, children: [], parentElement: null, open: false, ...extra }
    n.contains = (x) => x === n || n.children.some((c) => c.contains(x))
    n.closest = (sel) => { for (let p = n; p; p = p.parentElement) if (sel === 'details' && p.tagName === 'DETAILS') return p; return null }
    n.append = (...cs) => { for (const c of cs) { c.parentElement = n; n.children.push(c) } return n }
    return n
  }
  const btn = () => fake('BUTTON')
  // 关闭：summary 及其子控件可见；内容不可见
  let summaryBtn = btn(), contentBtn = btn(), summary = fake('SUMMARY').append(summaryBtn), outer = fake('DETAILS').append(summary, fake('DIV').append(contentBtn))
  assert(!hiddenByCollapsedDetails(summary) && !hiddenByCollapsedDetails(summaryBtn), 'closed details summary and its child must remain visible')
  assert(hiddenByCollapsedDetails(contentBtn), 'closed details content must be hidden')
  // 展开：内容恢复可见
  outer.open = true
  assert(!hiddenByCollapsedDetails(contentBtn), 'open details content must be visible')
  // 嵌套：外层关闭时内层 summary/内容都隐藏；外层展开后内层 summary 可见、内容仍隐藏；两层都展开全部可见
  let innerContent = btn(), innerSummaryBtn = btn(), innerSummary = fake('SUMMARY').append(innerSummaryBtn)
  let inner = fake('DETAILS').append(innerSummary, fake('DIV').append(innerContent))
  let outerContent = btn(), outerSummaryBtn = btn(), outerSummary = fake('SUMMARY').append(outerSummaryBtn)
  let outerClosed = fake('DETAILS').append(outerSummary, fake('DIV').append(inner, outerContent))
  assert(hiddenByCollapsedDetails(innerSummary) && hiddenByCollapsedDetails(innerSummaryBtn) && hiddenByCollapsedDetails(innerContent), 'outer closed must hide nested summary and content')
  assert(!hiddenByCollapsedDetails(outerSummary) && !hiddenByCollapsedDetails(outerSummaryBtn), 'outer summary must remain visible')
  outerClosed.open = true
  assert(!hiddenByCollapsedDetails(innerSummary) && !hiddenByCollapsedDetails(innerSummaryBtn), 'open outer + closed inner must keep inner summary visible')
  assert(hiddenByCollapsedDetails(innerContent), 'open outer + closed inner must hide inner content')
  assert(!hiddenByCollapsedDetails(outerContent), 'open outer content must be visible')
  inner.open = true
  assert(!hiddenByCollapsedDetails(innerContent), 'both details open must show nested content')
  // 没有 summary 的关闭 details：所有内容都隐藏
  let noSummaryContent = btn(), noSummary = fake('DETAILS').append(fake('DIV').append(noSummaryContent))
  assert(hiddenByCollapsedDetails(noSummaryContent), 'closed details without summary must hide content')

  // 打印详情默认必测：覆盖「缺合成记录」与「选择器失效」两例，均须显式失败；全就绪才通过。
  let printErrs = evaluatePrintReadiness({ label: '采购申请单', mode: 'detail', listReady: false, rowCount: 0, opened: false, detailReady: false, triggerFound: true })
  assert(printErrs.some((e) => e.includes('列表未就绪')) && printErrs.some((e) => e.includes('缺少合成申请记录')), 'missing synthetic detail record must fail, got ' + printErrs.join('; '))
  printErrs = evaluatePrintReadiness({ label: '采购申请单', mode: 'detail', listReady: true, rowCount: 2, opened: false, detailReady: false, triggerFound: true })
  assert(printErrs.some((e) => e.includes('详情选择器失效')), 'stale detail selector must fail, got ' + printErrs.join('; '))
  printErrs = evaluatePrintReadiness({ label: '采购申请单', mode: 'detail', listReady: true, rowCount: 2, opened: true, detailReady: false, triggerFound: true })
  assert(printErrs.some((e) => e.includes('.pdetail__body 未出现')), 'detail drawer timeout must fail, got ' + printErrs.join('; '))
  printErrs = evaluatePrintReadiness({ label: '资金台账', mode: 'page', listReady: true, rowCount: 0, opened: false, detailReady: false, triggerFound: false })
  assert(printErrs.some((e) => e.includes('打印选择器失效')), 'stale print trigger must fail, got ' + printErrs.join('; '))
  assert(evaluatePrintReadiness({ label: '采购申请单', mode: 'detail', listReady: true, rowCount: 2, opened: true, detailReady: true, triggerFound: true }).length === 0, 'ready detail print must pass')
  console.log('browser gate self-test PASS')
}

async function main() {
  // Direct Node invocation is also an entrypoint; never probe HTTP/start Chrome
  // before validating the original environment and the owned stack.
  try {
    execFileSync('python3', ['-B', ATTACHMENT_DB_HELPER, 'entry-check'], {
      timeout: 90000, stdio: 'ignore',
    })
  } catch {
    console.error('[phase3-browser] owned hosted QA stack required')
    process.exit(2)
  }
  mkdirSync(SHOTS_DIR, { recursive: true })
  writeFileSync(join(EVIDENCE_DIR, 'console.log'), '')
  log(`[phase3-browser] UI=${UI_URL} 证据=${EVIDENCE_DIR} Node=${process.version} 场景=${[...ONLY].join(',') || 'full'}`)
  try {
    const res = await probeUi()
    if (!res.ok) throw new Error(`HTTP ${res.status}`)
  } catch (e) { log(`环境未就绪：${e.message}`); writeReports(2); process.exit(2) }
  try {
    const executable = findChrome(process.env.BROWSER_CHROME_BIN)
    if (!executable) throw new Error('找不到 Chrome；设置 BROWSER_CHROME_BIN')
    // These generated stack secrets are exported by the runner for other QA
    // tools; Chrome and its children must not inherit them.
    for (const name of ['MYSQL_ROOT_PASSWORD', 'MYSQL_PWD', 'FORAY_DB_PASSWORD', 'FORAY_REDIS_PASSWORD',
      'FORAY_ENCRYPTOR_PASSWORD', 'DRILL_ADMIN_PASSWORD']) delete process.env[name]
    chrome = await launchChrome({ executable, headless: HEADLESS, width: 1440, height: 1000 })
    log(`Chrome=${executable} version=${chrome.version}`)
    const { sessionId } = await attachPage(chrome.conn, { width: 1440, height: 1000 })
    page = new Page(chrome.conn, sessionId, { baseUrl: UI_URL, timeoutMs: TIMEOUT_MS, log })
    await page.init()
    net = new NetControl(page)
    await net.start()
  } catch (e) { log(`浏览器环境失败：${e.message}`); writeReports(2); process.exit(2) }

  const list = selectedBrowserScenarios(ONLY)
  await runBrowserScenarios(list)
  try { net.clear() } catch { /* ignore */ }
  try { chrome.close() } catch { /* ignore */ }
  process.exit(finishBrowserRun(list))
}

export async function runBrowserScenarios(list, scenarios = SCENARIOS) {
  for (const name of list) {
    const fn = scenarios[name]
    if (!fn) { check(`未知场景 ${name}`, false); continue }
    try { log(`\n[场景] ${name}`); await fn(check, current) } catch (e) {
      check(`场景 ${name} 执行`, false, name === 'finance-actions' ? { actionFailed: true } : e instanceof Error ? e.message : String(e))
    }
  }
}

export function selectedBrowserScenarios(selection) {
  return selection.has('full') ? Object.keys(SCENARIOS) : [...selection]
}

export function finishBrowserRun(list, manifest = MANIFEST) {
  const gateErrors = evaluateBrowserGate(checks, list, manifest)
  for (const message of gateErrors) {
    const entry = { scenario: 'gate', page: null, vp: null, name: `gate: ${message}`, ok: false, detail: message }
    checks.push(entry)
    log(`  ✗ ${entry.name}`)
  }
  const code = checks.some((c) => !c.ok && !c.skipped) ? 1 : 0
  writeReports(code)
  return code
}

function writeReports(code) {
  const now = new Date().toISOString()
  const failed = checks.filter((c) => !c.ok && !c.skipped)
  const skipped = checks.filter((c) => c.skipped)
  const report = {
    schema: 'phase3-browser/1.0', generatedAt: now, uiUrl: UI_URL, evidenceDir: EVIDENCE_DIR, exitCode: code,
    note: '7 个主视口 + 1280 补充断点均为 Chrome 模拟尺寸；不代表真机；加载/空/错态通过 CDP 拦截模拟。',
    summary: { total: checks.length, passed: checks.filter((c) => c.ok && !c.skipped).length, failed: failed.length, skipped: skipped.length, screenshots: shots.length, pages: MANIFEST.pages.length, viewports: viewports.map((v) => v.key) },
    manifest: { pages: MANIFEST.pages.map((p) => p.key), viewports: viewports.map((v) => v.key), requiredMatrixViewports: GATE_SIX_VIEWPORTS },
    checks, skipped, shots, layouts, a11y: a11yRows, copyScan: copyRows,
  }
  try {
    writeFileSync(join(EVIDENCE_DIR, 'report.json'), JSON.stringify(report, null, 1))
    writeFileSync(join(EVIDENCE_DIR, 'layout.json'), JSON.stringify({ generatedAt: now, viewports, rows: layouts }, null, 1))
    writeFileSync(join(EVIDENCE_DIR, 'a11y.json'), JSON.stringify({ generatedAt: now, rows: a11yRows }, null, 1))
    writeFileSync(join(EVIDENCE_DIR, 'copy-scan.json'), JSON.stringify({ generatedAt: now, rows: copyRows }, null, 1))
    const lines = [`# phase3 浏览器验收报告（${now}）`, '', `- 退出码：${code}`, `- UI：${UI_URL}`, `- 断言：${checks.length - failed.length - skipped.length}/${checks.length} 通过，失败 ${failed.length}，跳过 ${skipped.length}`, `- 截图/PDF：${shots.length}`, `- 说明：7 主视口 + 1280 补充；加载/空/错态为 CDP 拦截模拟；非真机。`, '']
    for (const c of failed) lines.push(`- ✗ [${c.scenario}] ${c.page || '-'} ${c.vp || ''} ${c.name}${c.detail ? ` — ${c.detail}` : ''}`)
    if (skipped.length) { lines.push('', '## 跳过项'); for (const c of skipped) lines.push(`- - ${c.name}：${c.detail || ''}`) }
    if (!failed.length) lines.push('', '全部断言通过。')
    writeFileSync(join(EVIDENCE_DIR, 'report.md'), lines.join('\n') + '\n')
  } catch (e) { console.error('写报告失败', e) }
  log(`[phase3-browser] ${code === 0 ? 'PASS' : code === 1 ? 'FAIL' : 'ENV-ERROR'}：${checks.length - failed.length - skipped.length} 通过 / ${failed.length} 失败 / ${skipped.length} 跳过，截图 ${shots.length}`)
}

if (process.argv[1] && existsSync(process.argv[1]) && realpathSync(process.argv[1]) === fileURLToPath(import.meta.url)) {
  if (process.argv.includes('--gate-self-test')) {
    try { await gateSelfTest() } catch (e) { console.error(e instanceof Error ? e.message : String(e)); process.exit(1) }
    process.exit(0)
  }
  main().catch((e) => { console.error(e); try { writeReports(2) } catch { /* ignore */ } process.exit(2) })
}
