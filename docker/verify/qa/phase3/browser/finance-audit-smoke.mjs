// Isolated Chrome contract smoke: serves the built UI with synthetic API responses only.
import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import { readFile } from 'node:fs/promises'
import { resolve, extname } from 'node:path'
import { attachPage, launchChrome } from '../../browser/lib/cdp.mjs'
import { Page } from '../../browser/lib/page.mjs'

const dist = resolve('foray-ui/dist')
const prefix = '/admin-api/foray/procurement/'
const calls = []
const rows = Object.fromEntries(['PENDING_CONFIRM', 'OBJECTED'].map((status, group) => [status,
  Array.from({ length: 21 }, (_, i) => ({ id: 71000 + group * 100 + i, repaymentNo: `QA-${group}-${i}`, status, totalAmount: '1.00' }))]))
const advances = [{ paymentId: 501, purchaseNo: 'QA-SETTLED', materialSummary: 'QA material', status: 'settled' },
  { paymentId: 502, purchaseNo: 'QA-OPEN', materialSummary: 'QA material', status: 'pending_return' }]
const server = createServer(async (req, res) => {
  const url = new URL(req.url, 'http://localhost')
  const { pathname: path } = url
  if (path.startsWith('/admin-api/')) {
    let raw = ''
    for await (const part of req) raw += part
    const query = Object.fromEntries(url.searchParams)
    const resource = path.startsWith(prefix) ? path.slice(prefix.length) : path
    const body = raw ? JSON.parse(raw) : null
    calls.push({ resource, query, body })
    let data = { list: [], total: 0 }
    if (resource.endsWith('/get-permission-info')) data = { user: { id: 9101, nickname: 'QA', deptName: 'QA' }, roles: ['super_admin'], permissions: [] }
    if (resource === 'repayment/page') {
      assert.ok(['pending_confirm', 'objected'].includes(query.status))
      const all = rows[query.status.toUpperCase()]
      const offset = (Number(query.pageNo) - 1) * Number(query.pageSize)
      data = { list: all.slice(offset, offset + Number(query.pageSize)), total: all.length }
    }
    for (const [action, from] of [['confirm', 'PENDING_CONFIRM'], ['objection/withdraw', 'OBJECTED']]) {
      if (resource !== `repayment/${action}`) continue
      const index = rows[from].findIndex(({ id }) => id === body?.repaymentId)
      if (index < 0) { res.writeHead(400); res.end(); return }
      rows[from].splice(index, 1)
    }
    const matches = advances.filter(row => (!query.settleStatus || row.status === query.settleStatus)
      && (!query.keyword || row.materialSummary.includes(query.keyword)))
    if (resource.startsWith('advance/') && resource.endsWith('page')) data = { list: matches, total: matches.length }
    if (resource === 'stats/breakdown') data = [{ key: 'qa', label: 'QA group', amount: 10, sharePercent: 50 }]
    if (['stats/trend', 'stats/aging'].includes(resource)) data = []
    if (resource.endsWith('export')) {
      res.setHeader('Content-Type', 'text/csv')
      res.end(['paymentId', ...matches.map(row => row.paymentId)].join('\n'))
      return
    }
    res.setHeader('Content-Type', 'application/json')
    res.end(JSON.stringify({ code: 0, data }))
    return
  }
  const asset = path.startsWith('/assets/') || path.startsWith('/fonts/') ? resolve(dist, '.' + path) : resolve(dist, 'index.html')
  if (!asset.startsWith(dist + '/')) { res.writeHead(404); res.end(); return }
  try {
    const bytes = await readFile(asset)
    res.setHeader('Content-Type', ({ '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css' })[extname(asset)] || 'application/octet-stream')
    res.end(bytes)
  } catch { res.writeHead(404); res.end() }
})
await new Promise((done, fail) => server.listen(0, '127.0.0.1', done).once('error', fail))
let chrome
try {
  const baseUrl = `http://127.0.0.1:${server.address().port}`
  chrome = await launchChrome({ executable: 'google-chrome' })
  const { sessionId } = await attachPage(chrome.conn, { width: 390, height: 844 })
  const page = new Page(chrome.conn, sessionId, { baseUrl })
  await page.init()
  await page.addInitScript(`localStorage.setItem('foray:accessToken', JSON.stringify('synthetic')); localStorage.setItem('foray:user', JSON.stringify({id:9101,nickname:'QA',roles:['super_admin'],permissions:[]}));`)
  await page.goto('/procurement?tab=advances')
  const click = async (selector, text) => assert.equal(await page.eval(`(() => {
    const el = [...document.querySelectorAll(${JSON.stringify(selector)})].find(e => e.offsetWidth && e.innerText.trim() === ${JSON.stringify(text)});
    if (!el) return false; el.click(); return true;
  })()`), true, `${selector}: ${text}`)
  const waitText = async (text) => page.waitFor(`document.body.innerText.includes(${JSON.stringify(text)})`, { timeout: 6000, label: text })
  const waitCall = async (predicate, since) => {
    for (let n = 0; n < 60; n++) {
      const call = calls.slice(since).find(predicate)
      if (call) return call
      await new Promise(r => setTimeout(r, 100))
    }
    assert.fail(`Expected request missing: ${JSON.stringify(calls.slice(since))}`)
  }
  const checkLabels = async () => {
    assert.equal(await page.eval(`Array.from(document.querySelectorAll('input:not([type=hidden]), select, textarea')).filter(el => el.offsetWidth && el.offsetHeight && !el.labels?.length && !el.getAttribute('aria-label') && !el.getAttribute('aria-labelledby') && !el.title).length`), 0)
    assert.equal(await page.eval(`document.querySelectorAll('.el-range-input').length`), 2)
  }
  await waitText('QA-SETTLED')
  await checkLabels()
  for (const [group, status, action, endpoint] of [[0, '待确认', '确认到账', 'repayment/confirm'], [1, '有异议', '撤回异议', 'repayment/objection/withdraw']]) {
    await click('[aria-label="垫付状态"] button', status)
    await waitText(`QA-${group}-0`)
    await click('[aria-label="资金记录分页"] li', '3')
    await waitText(`QA-${group}-20`)
    assert.equal(await page.eval(`document.documentElement.scrollWidth <= 392`), true, 'mobile viewport overflow')
    const since = calls.length
    await click('.el-table__row button', action)
    const request = await waitCall(c => c.resource === endpoint, since)
    assert.equal(request.body?.repaymentId, 71020 + group * 100)
    await waitText(`QA-${group}-10`)
    console.log(`PASS: 390px, 21 ${status}, page 3 action ID and page 2 fallback`)
  }
  await click('[aria-label="垫付状态"] button', '已结清')
  await page.waitFor(`document.body.innerText.includes('QA-SETTLED') && !document.body.innerText.includes('QA-OPEN')`, { timeout: 6000, label: 'settled row only' })
  const since = calls.length
  await click('button', '导出我的垫付')
  const exported = await waitCall(c => c.resource === 'advance/my-export', since)
  const { pageNo, pageSize, ...filtered } = calls.findLast(c => c.resource === 'advance/my-page').query
  assert.equal(filtered.settleStatus, 'settled')
  assert.deepEqual(exported.query, filtered)
  console.log('PASS: settled list/render and export filter parity without pagination')
  await page.goto('/procurement?tab=stats')
  await waitText('QA group')
  await checkLabels()
  const select = async (label, option) => {
    await page.eval(`document.querySelector('input[aria-label="${label}"]').closest('.el-select__wrapper').click()`)
    await page.waitFor(`Array.from(document.querySelectorAll('.el-select-dropdown__item')).some(e => e.offsetWidth && e.innerText.trim() === '${option}')`)
    await click('.el-select-dropdown__item', option)
  }
  const statsStart = calls.length
  await select('分类维度', '按组别分类')
  await waitCall(c => c.resource === 'stats/aging' && c.query.dimension === 'dept', statsStart)
  await select('趋势粒度', '按季')
  const chosen = c => c.query.dimension === 'dept' && c.query.granularity === 'quarter'
  await waitCall(c => c.resource === 'stats/aging' && chosen(c), statsStart)
  const beforeDate = calls.length
  await page.click('input[placeholder="统计开始日期"]')
  await page.waitFor(`!!document.querySelector('.el-date-range-picker__content td.available:not(.prev-month):not(.next-month)')`)
  const dayCell = '.el-date-range-picker__content.is-left td.available:not(.prev-month):not(.next-month)'
  for (const index of [0, 1]) {
    assert.equal(await page.eval(`(() => {
      const cell = document.querySelectorAll(${JSON.stringify(dayCell)})[${index}];
      if (!cell) return false;
      cell.querySelector('.el-date-table-cell__text').click(); return true;
    })()`), true)
  }
  await page.waitFor(`Array.from(document.querySelectorAll('.el-range-input')).every(e => e.value.length === 10)`)
  await waitCall(c => c.resource === 'stats/aging' && chosen(c) && c.query.startDate && c.query.endDate, statsStart)
  const dateOnly = await waitCall(c => c.resource === 'stats/aging' && chosen(c) && c.query.startDate && c.query.endDate, beforeDate)
  assert.equal(dateOnly.query.asOfDate, dateOnly.query.endDate)
  await select('趋势粒度', '按年')
  const dated = await waitCall(c => c.resource === 'stats/aging' && c.query.dimension === "dept" && c.query.granularity === "year" && c.query.startDate && c.query.endDate, statsStart)
  const { asOfDate, ...selection } = dated.query
  assert.equal(asOfDate, selection.endDate)
  assert.ok(selection.startDate < selection.endDate)
  assert.equal(selection.startDate, dateOnly.query.startDate)
  assert.equal(selection.endDate, dateOnly.query.endDate)
  for (const resource of ['stats/summary', 'stats/trend', 'stats/breakdown']) {
    await waitCall(c => c.resource === resource && Object.keys(selection).every(k => c.query[k] === selection[k]), statsStart)
  }
  await waitText('50%')
  await click('button', '导出统计')
  assert.deepEqual((await waitCall(c => c.resource === 'stats/export', statsStart)).query, selection)
  console.log('PASS: stats date range, quarter and year/dept, group share and identical export selection')

} finally {
  await chrome?.close()
  server.closeAllConnections()
  await new Promise(done => server.close(done))
}
