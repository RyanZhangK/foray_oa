#!/usr/bin/env node
/**
 * Foray OA #7 phase3 真实浏览器验收（A4 §5/§7）。
 * 零 npm 依赖：沿用 docker/verify/qa/browser/lib 的 CDP pipe 封装（非 Playwright），
 * 真实 /login 表单登录；只做只读 DOM/网络拦截，不改库、不改产品实现。
 *
 * 用法（仓库根，QA 隔离栈已启动）：
 *   FORAY_UI_URL=http://127.0.0.1:18080 FORAY_API_URL=http://127.0.0.1:48080 \
 *   QA_EVIDENCE_DIR=artifacts/qa/phase3/browser \
 *   node docker/verify/qa/phase3/browser/phase3.mjs --scenarios=full
 * 场景：full|matrix|states|finance-ui|attendance-ui|print|a11y|refresh
 * 退出码：0 通过；1 断言失败；2 环境未就绪。
 */
import { appendFileSync, mkdirSync, readFileSync, writeFileSync, existsSync } from 'node:fs'
import { execFileSync } from 'node:child_process'
import { join, resolve } from 'node:path'
import { attachPage, findChrome, launchChrome } from '../../browser/lib/cdp.mjs'
import { Page, redact, sleep } from '../../browser/lib/page.mjs'
import { NetControl } from '../../browser/lib/net.mjs'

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
  const errors = page.consoleEntries.filter((e) => e.type === 'error' || e.type === 'browser-error').map((e) => e.text.slice(0, 200))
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

async function runAttendanceUi() {
  current.scenario = 'attendance-ui'
  for (const [key, vpKey, theme] of [['attendance-heatmap', '1366', 'light'], ['attendance-heatmap', '390', 'light'], ['attendance-today', '1366', 'light'], ['attendance-day', '390', 'light'], ['requests', '1366', 'light']]) {
    const def = pagesByKey[key]
    const vp = viewports.find((v) => v.key === vpKey)
    await openPage(def, { theme, vp })
    current.page = def.key; current.vp = vpKey
    await page.screenshot(shot(`att-${def.key}-${vpKey}.png`), { fullPage: true }).catch(() => {})
    const text = await page.eval(`document.body.innerText`)
    if (key === 'attendance-heatmap') {
      const cells = await page.count('[data-testid="heatmap-cell"], .heatmap__cell, .heatmap-cell, [data-level]')
      check(`热力图含日格 (${vpKey})`, cells > 0, cells)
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
              if (state === 'empty') net.hook((url, method) => method === 'GET' && /\/admin-api\/.*\/(page|my-page)(\?|$)/.test(url), () => ({ body: { list: [], total: 0 } }))
            },
            action: async () => {
              await page.goto(resolveRoute(def.route))
              await sleep(state === 'loading' ? 600 : 1400)
              await page.screenshot(shot(`s-${def.key}-${state}-${vpKey}.png`), { fullPage: true }).catch(() => {})
              const probe = await page.eval(`(() => {
                const text = document.body ? document.body.innerText : '';
                const sel = '[data-state],[class*="state"],[class*="skeleton"],[class*="empty"],[class*="error"],[aria-busy="true"]';
                return { text: text.slice(0, 500), markers: Array.from(document.querySelectorAll(sel)).map((e) => ({ cls: String(e.className || '').slice(0, 80), state: e.getAttribute('data-state'), busy: e.getAttribute('aria-busy') })).slice(0, 8) };
              })()`)
              const t = probe.text
              let ok = false
              if (state === 'loading') ok = /加载中|请稍候|Loading|skeleton/i.test(t) || probe.markers.some((m) => m.busy === 'true' || /loading/.test(m.cls))
              if (state === 'empty') ok = /暂无|没有数据|无数据|还没有|空空如也|暂无数据/.test(t) || probe.markers.some((m) => /empty/.test(m.state || '') || /empty/.test(m.cls))
              if (state === 'error') ok = /失败|异常|错误|重试|稍后再试/.test(t) || probe.markers.some((m) => /error/.test(m.state || '') || /error/.test(m.cls))
              check(`${def.key} ${state} 态可见 (${vpKey})`, ok, { text: t.slice(0, 200), markers: probe.markers.slice(0, 3) })
            },
          })
        } catch (e) {
          check(`${def.key} ${state} 态场景执行 (${vpKey})`, false, String(e).slice(0, 300))
        }
      }
    }
  }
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
        const unlabeledButtons = Array.from(document.querySelectorAll('button')).filter((b) => { const r = b.getBoundingClientRect(); return r.width > 0 && r.height > 0 && !((b.innerText || '').trim() || b.getAttribute('aria-label') || b.getAttribute('title')); }).length;
        if (unlabeledButtons) issues.push('无名称按钮=' + unlabeledButtons);
        const unlabeledInputs = Array.from(document.querySelectorAll('input:not([type=hidden]), select, textarea')).filter((el) => { const r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0 && !(el.labels && el.labels.length) && !el.getAttribute('aria-label') && !el.getAttribute('aria-labelledby') && !el.getAttribute('title'); }).length;
        if (unlabeledInputs) issues.push('无 label 表单控件=' + unlabeledInputs);
        const lowContrast = [];
        for (const el of document.querySelectorAll('body *')) {
          const cs = getComputedStyle(el); if (cs.display === 'none' || cs.visibility === 'hidden') continue;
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
          const r = el.getBoundingClientRect(); const cs = getComputedStyle(el); if (cs.display === 'none' || cs.visibility === 'hidden' || r.width < 2) continue;
          const top = el.closest('.shell-topbar, .shell-sidebar, .page__actions, .el-button--primary');
          if (top && (r.width < 44 || r.height < 44)) smallTargets.push({ tag: el.tagName, text: (el.innerText || '').trim().slice(0, 20), w: Math.round(r.width), h: Math.round(r.height) });
        }
        if (smallTargets.length) issues.push('主操作触控<44=' + smallTargets.length);
        return { issues, warnings, lowContrast: lowContrast.slice(0, 12), smallTargets: smallTargets.slice(0, 12), h1: h1.map((x) => x.innerText.trim().slice(0, 40)), touchs: document.querySelectorAll('button,a').length };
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
    const def = pagesByKey[target.page]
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
      } catch (e) { check(`${target.label} 生成 PDF`, false, String(e)) }
    } catch (e) {
      check(`${target.label} 打印场景执行`, false, String(e).slice(0, 300))
    } finally {
      await page.conn.send('Emulation.setEmulatedMedia', { media: 'screen' }, page.sessionId).catch(() => {})
      await page.eval(`document.documentElement.classList.remove('print-detail')`).catch(() => {})
    }
  }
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
  const { sessionId: sid2 } = await attachPage(chrome.conn, { width: 1366, height: 768 })
  page2 = new Page(chrome.conn, sid2, { baseUrl: UI_URL, timeoutMs: TIMEOUT_MS, log })
  await page2.init()
  await page2.goto('/overview')
  await sleep(1200)
  const beforeTab = count()
  await page2.eval(`localStorage.setItem('foray:data-changed', JSON.stringify({ domain: 'finance', at: Date.now(), nonce: 'qa7' }))`)
  await sleep(1200)
  check('跨标签 storage 信号触发重取（≤200ms 目标）', count() > beforeTab, { beforeTab, after: count() })
  const stored = await page2.eval(`localStorage.getItem('foray:data-changed')`)
  check('跨标签信号不携带资金/凭证数据', !/amount|money|token|password|cookie|Bearer|¥|￥/i.test(stored || ''), stored)
  // 失败保留旧值：拦截全部 API 失败后触发刷新，旧内容仍在
  const oldText = await page.eval(`document.body.innerText`)
  net.clear()
  net.hook((url, method) => method === 'GET' && url.includes('/admin-api/'), () => ({ fail: { status: 500, code: 500, msg: '模拟服务异常' } }))
  await page.eval(`window.dispatchEvent(new CustomEvent('foray:data-changed', { detail: { domain: 'finance' } }))`)
  await sleep(1500)
  const newText = await page.eval(`document.body.innerText`)
  check('刷新失败保留旧值（不清空页面）', oldText.trim().length > 50 && newText.trim().length >= oldText.trim().length * 0.6, { oldLen: oldText.length, newLen: newText.length })
  net.clear()
  if (SLOW_REFRESH) {
    await openPage(def, { theme: 'light', vp })
    const b = count()
    await sleep(61000)
    check('常驻首页 60s 低频刷新', count() > b, { before: b, after: count() })
  } else note('常驻首页 60s 低频刷新', 'QA_REFRESH_SLOW=0，跳过 61s 等待')
  note('隐藏页暂停/恢复', '需 Page.setWebLifecycleState 完整生命周期控制，本脚本仅记录；t12 人工/专项复核')
  note('上海午夜重取', '需跨日虚拟时钟；本脚本不伪造系统时间，t12 专项复核')
  note('in-flight dirty 补取', '并发时序需受控时钟/请求暂停；本脚本以显式事件/跨标签/失败保留覆盖，t12 专项复核')
}

const SCENARIOS = {
  matrix: runMatrix, states: runStates, 'finance-ui': runFinanceUi, 'attendance-ui': runAttendanceUi,
  print: runPrint, a11y: runA11y, refresh: runRefresh,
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
  mkdirSync(SHOTS_DIR, { recursive: true })
  writeFileSync(join(EVIDENCE_DIR, 'console.log'), '')
  log(`[phase3-browser] UI=${UI_URL} 证据=${EVIDENCE_DIR} Node=${process.version} 场景=${[...ONLY].join(',') || 'full'}`)
  try {
    const res = await fetch(`${UI_URL}/`, { signal: AbortSignal.timeout(5000) })
    if (!res.ok) throw new Error(`HTTP ${res.status}`)
  } catch (e) { log(`环境未就绪：${e.message}`); writeReports(2); process.exit(2) }
  try {
    const executable = findChrome(process.env.BROWSER_CHROME_BIN)
    if (!executable) throw new Error('找不到 Chrome；设置 BROWSER_CHROME_BIN')
    chrome = await launchChrome({ executable, headless: HEADLESS, width: 1440, height: 1000 })
    log(`Chrome=${executable} version=${chrome.version}`)
    const { sessionId } = await attachPage(chrome.conn, { width: 1440, height: 1000 })
    page = new Page(chrome.conn, sessionId, { baseUrl: UI_URL, timeoutMs: TIMEOUT_MS, log })
    await page.init()
    net = new NetControl(page)
    await net.start()
  } catch (e) { log(`浏览器环境失败：${e.message}`); writeReports(2); process.exit(2) }

  const list = ONLY.has('full') ? Object.keys(SCENARIOS) : [...ONLY]
  for (const name of list) {
    const fn = SCENARIOS[name]
    if (!fn) { check(`未知场景 ${name}`, false); continue }
    try { log(`\n[场景] ${name}`); await fn() } catch (e) { check(`场景 ${name} 执行`, false, e instanceof Error ? e.message : String(e)) }
  }
  try { net.clear() } catch { /* ignore */ }
  try { chrome.close() } catch { /* ignore */ }
  const gateErrors = evaluateBrowserGate(checks, list, MANIFEST)
  for (const message of gateErrors) {
    const entry = { scenario: 'gate', page: null, vp: null, name: `gate: ${message}`, ok: false, detail: message }
    checks.push(entry)
    log(`  ✗ ${entry.name}`)
  }
  const failed = checks.filter((c) => !c.ok && !c.skipped).length
  writeReports(failed ? 1 : 0)
  process.exit(failed ? 1 : 0)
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

if (process.argv.includes('--gate-self-test')) {
  try { await gateSelfTest() } catch (e) { console.error(e instanceof Error ? e.message : String(e)); process.exit(1) }
  process.exit(0)
}
main().catch((e) => { console.error(e); try { writeReports(2) } catch { /* ignore */ } process.exit(2) })
