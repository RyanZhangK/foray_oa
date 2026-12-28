import test from 'node:test'
import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fetchWithoutRedirect } from './phase3.mjs'
import { createApiClient } from '../../browser/lib/api.mjs'
import { observeUploadRequest, sanitizeUploadDiagnostic } from './upload-diagnostic.mjs'

class FakeConnection {
  handlers = new Map()
  calls = []
  body = { body: JSON.stringify({ code: 0, data: { fileId: 123, secret: 'must-not-leak' }, token: 'secret' }) }
  on(method, handler, session) {
    const key = `${session}:${method}`
    const set = this.handlers.get(key) || new Set()
    set.add(handler); this.handlers.set(key, set)
    return () => set.delete(handler)
  }
  emit(method, event, session = 's') {
    for (const handler of this.handlers.get(`${session}:${method}`) || []) handler(event)
  }
  async send(method, params, session) {
    this.calls.push([method, params, session])
    return this.body
  }
  count() { return [...this.handlers.values()].reduce((n, set) => n + set.size, 0) }
}

const respond = (conn, requestId = 'req-a', status = 200, session = 's') => {
  conn.emit('Network.responseReceived', { requestId, response: { status, headers: { token: 'private-header' } } }, session)
}
const load = (conn, requestId = 'req-a', session = 's') => conn.emit('Network.loadingFinished', { requestId }, session)

test('passively correlates only the same session and request, once', async () => {
  const conn = new FakeConnection()
  const one = observeUploadRequest(conn, 's', 'req-a', Date.now() - 12)
  const two = observeUploadRequest(conn, 's', 'req-b')
  const anotherSession = observeUploadRequest(conn, 'other-session', 'req-a')
  respond(conn, 'req-other', 500); load(conn, 'req-other')
  respond(conn, 'req-a', 201); respond(conn, 'req-a', 500)
  load(conn); load(conn)
  await one.finished
  const record = one.snapshot()
  assert.deepEqual(conn.calls, [['Network.getResponseBody', { requestId: 'req-a' }, 's']])
  assert.equal(record.observed, true)
  assert.ok(record.durationMs >= 0)
  assert.equal(record.httpStatus, 201)
  assert.equal(record.networkFailure, false)
  assert.equal(record.timedOut, false)
  assert.equal(record.bodyState, 'json')
  assert.equal(record.businessResult, 'success')
  assert.equal(record.businessCode, 0)
  assert.equal(record.fileIdPresent, true)
  assert.equal(one.matchesRegistration(['123']), true)
  for (const ids of [[], [124], [123, 123], ['0123'], ['123x'], [true]]) assert.equal(one.matchesRegistration(ids), false)
  assert.doesNotMatch(JSON.stringify(record), /123|secret|private-header|req-a/)
  assert.equal(two.snapshot().httpStatus, null)
  assert.equal(anotherSession.snapshot().httpStatus, null)
  one.dispose(); two.dispose(); anotherSession.dispose()
  assert.equal(one.matchesRegistration([123]), null)
  assert.equal(conn.count(), 0)
})

test('classifies HTTP 200 JSON envelope and types without returning values other than code', async () => {
  const cases = [
    [{ code: 1003002, data: null }, 'business-rejected', 'number', 1003002, 'null', 'missing', false],
    [{ code: -1, data: { fileId: 42 } }, 'business-rejected', 'number', -1, 'object', 'number', true],
    [{ data: [] }, 'missing-code', 'missing', null, 'array', 'missing', false],
    [{ code: '0', data: 'sensitive' }, 'invalid-code', 'string', null, 'string', 'missing', false],
    [{ code: 1.25 }, 'invalid-code', 'number', null, 'missing', 'missing', false],
    [{ code: 2147483648 }, 'invalid-code', 'number', null, 'missing', 'missing', false],
    [{ code: 0 }, 'invalid-file-id', 'number', 0, 'missing', 'missing', false],
    [{ code: 0, data: { fileId: null } }, 'invalid-file-id', 'number', 0, 'object', 'null', false],
    [{ code: 0, data: { fileId: 0 } }, 'invalid-file-id', 'number', 0, 'object', 'number', false],
    [{ code: 0, data: { fileId: 9007199254740992 } }, 'invalid-file-id', 'number', 0, 'object', 'number', false],
    [{ code: 0, data: { fileId: '9223372036854775808' } }, 'invalid-file-id', 'number', 0, 'object', 'string', false],
    [{ code: 0, data: { fileId: '9223372036854775807' } }, 'success', 'number', 0, 'object', 'string', true],
  ]
  for (const [payload, result, codeShape, businessCode, dataShape, fileIdShape, fileIdPresent] of cases) {
    const conn = new FakeConnection()
    conn.body = { body: JSON.stringify({ ...payload, msg: 'sensitive', token: 'private-token' }) }
    const observation = observeUploadRequest(conn, 's', 'req-a')
    respond(conn); load(conn)
    await observation.finished
    const record = observation.snapshot()
    assert.equal(record.bodyState, 'json')
    assert.equal(record.rootShape, 'object')
    assert.deepEqual([record.businessResult, record.codeShape, record.businessCode, record.dataShape, record.fileIdShape, record.fileIdPresent],
      [result, codeShape, businessCode, dataShape, fileIdShape, fileIdPresent])
    assert.equal(observation.matchesRegistration(['9223372036854775807']), result === 'success' ? true : null)
    assert.doesNotMatch(JSON.stringify(record), /sensitive|private-token|9223372036854775807/)
    assert.equal(conn.count(), 0)
    observation.dispose()
  }
})

test('distinguishes non-JSON, wrong root shape, unavailable body and known HTTP failure', async () => {
  for (const [status, body, bodyState, rootShape, result] of [
    [200, { body: 'not-json secret' }, 'invalid-json', null, 'malformed'],
    [200, { body: '[]' }, 'json', 'array', 'malformed'],
    [200, { body: 'null' }, 'json', 'null', 'malformed'],
    [200, { body: 'secret', base64Encoded: true }, 'unavailable', null, 'unobserved'],
    [503, new Error('secret stale body'), 'unavailable', null, 'http-failure'],
    [500, { body: '{"code":0,"data":{"fileId":123}}' }, 'json', 'object', 'http-failure'],
  ]) {
    const conn = new FakeConnection()
    conn.body = body
    if (body instanceof Error) conn.send = async () => { throw body }
    const observation = observeUploadRequest(conn, 's', 'req-a')
    respond(conn, 'req-a', status); load(conn)
    await observation.finished
    const record = observation.snapshot()
    assert.deepEqual([record.httpStatus, record.bodyState, record.rootShape, record.businessResult], [status, bodyState, rootShape, result])
    assert.equal(observation.matchesRegistration([123]), null)
    assert.doesNotMatch(JSON.stringify(record), /secret|123/)
    assert.equal(conn.count(), 0)
  }
})

test('network failure and network timeout are distinct from UI timeout', async () => {
  for (const [errorText, timedOut] of [['net::ERR_CONNECTION_RESET secret', false], ['net::ERR_TIMED_OUT secret', true]]) {
    const conn = new FakeConnection()
    const observation = observeUploadRequest(conn, 's', 'req-a')
    respond(conn, 'req-a', 502)
    conn.emit('Network.loadingFailed', { requestId: 'req-a', errorText })
    await observation.finished
    const record = observation.snapshot()
    assert.equal(record.httpStatus, 502)
    assert.equal(record.networkFailure, true)
    assert.equal(record.timedOut, timedOut)
    assert.equal(record.uiTimedOut, false)
    assert.equal(record.businessResult, 'network-failure')
    assert.doesNotMatch(JSON.stringify(record), /secret|ERR_/)
    assert.equal(conn.count(), 0)
  }
})

test('responded but pending body remains unobserved; late completion cannot overwrite disposal', async () => {
  const conn = new FakeConnection()
  let releaseBody
  conn.send = () => new Promise((resolve) => { releaseBody = resolve })
  const observation = observeUploadRequest(conn, 's', 'req-a')
  respond(conn); load(conn)
  const pending = sanitizeUploadDiagnostic({ ...observation.snapshot(), uiTimedOut: true })
  assert.equal(pending.httpStatus, 200)
  assert.equal(pending.bodyState, 'pending')
  assert.equal(pending.businessResult, 'unobserved')
  assert.equal(pending.uiTimedOut, true)
  assert.equal(pending.timedOut, false)
  observation.dispose()
  await observation.finished
  releaseBody({ body: '{"code":0,"data":{"fileId":123}}' })
  await new Promise((resolve) => setImmediate(resolve))
  assert.equal(observation.snapshot().businessResult, 'unobserved')
  assert.equal(observation.matchesRegistration([123]), null)
  assert.equal(conn.count(), 0)
})

test('typed allowlist strips content, secrets and nonconforming values', () => {
  const safe = sanitizeUploadDiagnostic({
    correlation: 'multiple', bodyState: 'bad-secret', businessCode: '999', fileIdPresent: 1,
    fileIdShape: 'secret-shape', httpStatus: 600, durationMs: -2, businessResult: 'secret-text',
    registrationHasSameFileId: '123', downloadRan: 1, downloadHttp200: true, downloadPdfHeader: false,
    url: 'http://secret', body: 'secret', token: 'secret', error: 'secret', requestId: 'private',
    headers: { Authorization: 'secret', Cookie: 'private' }, fileId: 123, file: 'secret',
  })
  assert.deepEqual(safe, {
    correlation: 'multiple', observed: false, durationMs: null, httpStatus: null, networkFailure: false, timedOut: false,
    uiTimedOut: false, bodyState: 'pending', rootShape: null, codeShape: null, businessCode: null,
    businessResult: 'unobserved', dataShape: null, fileIdShape: null, fileIdPresent: null,
    registrationHasSameFileId: null, downloadRan: false, downloadHttp200: true, downloadPdfHeader: false,
  })
  assert.doesNotMatch(JSON.stringify(safe), /secret|private|123/)
})

const privateFixture = /PRIVATE-(?:TOKEN|IDEM|MESSAGE|FILE|REQUEST|MALFORMED|LEDGER|AMOUNT)|987654321201|987654321202/
const voucherCheck = '首次登记请求体携带实际上传凭证 voucherFileIds'
const downloadCheck = '已登记凭证可按 fileId 下载合成 PDF'
const replayCheck = '首次请求同 Idempotency-Key 重放幂等'
const countCheck = '幂等重放后仍只有 1 条购买'
const bodyCheck = '第二次登记请求体正确'

function fixtureReport(t, mode) {
  const dir = mkdtempSync(join(tmpdir(), 'foray-phase3-finance-'))
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const program = `
    import { attachmentDbVerified, checkFirstPurchaseVoucher, checkPurchaseVoucherDownload, checkPurchaseReplay,
      checkSecondPurchaseBody, checkFirstPurchaseLedger, checkSecondPurchaseLedger, checkAdvanceAfterRepayment,
      checkAdvanceAfterConfirmation, checkAdvanceSummaryAfterConfirmation, runBrowserScenarios, selectedBrowserScenarios, finishBrowserRun }
      from ${JSON.stringify(new URL('./phase3.mjs', import.meta.url).href)}
    import { observeUploadRequest } from ${JSON.stringify(new URL('./upload-diagnostic.mjs', import.meta.url).href)}
    ${FakeConnection.toString()}
    const [mode] = process.argv.slice(1)
    const manifest = { pages: [{ key: 'test-page' }], viewports: ['360', '390', '430', '768', '1366', '1920'].map(key => ({ key })) }
    const full = selectedBrowserScenarios(new Set(['full']))
    const fixtures = Object.fromEntries(full.map(scenario => [scenario, (check, current) => {
      Object.assign(current, { scenario, page: null, vp: null })
      if (scenario === 'matrix') {
        current.page = 'test-page'
        for (const { key } of manifest.viewports) { current.vp = key; check('fixture matrix', true) }
      } else check('fixture ' + scenario, true)
    }]))
    fixtures['finance-actions'] = async (check, current) => {
      Object.assign(current, { scenario: 'finance-actions', page: null, vp: null })
      check('fixture multipart/UI', true)
      check('fixture registration success', true)
      const conn = new FakeConnection()
      const uploadedId = '987654321201'
      const registeredId = mode === 'wrong-id' ? '987654321202' : uploadedId
      const observation = observeUploadRequest(conn, 's', 'PRIVATE-REQUEST')
      conn.body = { body: JSON.stringify({ code: 0, data: { fileId: uploadedId, token: 'PRIVATE-TOKEN' }, msg: 'PRIVATE-MESSAGE' }) }
      if (mode !== 'unobserved') {
        conn.emit('Network.responseReceived', { requestId: 'PRIVATE-REQUEST', response: { status: 200 } })
        conn.emit('Network.loadingFinished', { requestId: 'PRIVATE-REQUEST' })
        await observation.finished
      }
      const download = await checkPurchaseVoucherDownload(new Response(
        mode === 'wrong-pdf' ? 'PRIVATE-FILE' : '%PDF-PRIVATE-FILE', { status: 200 }))
      if (mode !== 'missing-proof') checkFirstPurchaseVoucher([registeredId], {
        ...observation.snapshot(), registrationHasSameFileId: observation.matchesRegistration([registeredId]),
        downloadRan: mode !== 'missing-download', ...download,
      }, mode === 'unsafe-id' ? 'PRIVATE-MESSAGE' : '987654321203', '987654321204', (stage, ids) =>
        attachmentDbVerified(stage, ids, (file, args, options) => {
          if (file !== 'python3' || args.at(-1) !== 'proof' || args.some(arg => arg.includes('987654321')) ||
              options.input !== [uploadedId, '987654321203', '987654321204'].join(' ') ||
              Object.keys(options.env).some(name => /PASSWORD|TOKEN/.test(name))) throw new Error('PRIVATE-HELPER-ARGUMENTS')
          if (mode === 'proof-error') throw new Error('PRIVATE-HELPER-ERROR')
          if (mode === 'proof-noisy') return 'qa attachment db: proof=ok\\nPRIVATE-HELPER-OUTPUT'
          return 'qa attachment db: proof=ok\\n'
        }))
      observation.dispose()
      const replay = { http: 200, code: 0, msg: 'PRIVATE-MESSAGE', data: { fileId: uploadedId, token: 'PRIVATE-TOKEN' } }
      const body = { actualAmount: 1380, applicationId: registeredId, voucherFileIds: [uploadedId], payments: [{}, {}, {}], remark: 'PRIVATE-IDEM' }
      const goodPayments = { payments: [{}, {}, {}] }
      if (mode === 'privacy') {
        checkFirstPurchaseLedger({ total: { detail: 'PRIVATE-LEDGER-TOTAL' }, list: [goodPayments] })
        checkFirstPurchaseLedger({ total: 1, list: [{ payments: { length: 'PRIVATE-LEDGER-LENGTH' } }] })
        checkFirstPurchaseLedger({ total: '1', list: 'PRIVATE-LEDGER-LIST' })
        checkSecondPurchaseLedger({ total: 'PRIVATE-LEDGER-TOTAL', list: [goodPayments, goodPayments] })
        checkSecondPurchaseLedger({ total: 2, list: [goodPayments, { payments: { length: 'PRIVATE-LEDGER-LENGTH' } }] })
        const malformedAdvance = { http: 200, code: 0, data: {
          pendingConfirmAmount: { amount: 'PRIVATE-AMOUNT-PENDING' },
          confirmedReturnedAmount: ['PRIVATE-AMOUNT-CONFIRMED'],
          outstandingAmount: 'PRIVATE-AMOUNT-OUTSTANDING', paymentId: registeredId,
        } }
        checkAdvanceAfterRepayment(malformedAdvance)
        checkAdvanceAfterConfirmation(malformedAdvance)
        checkAdvanceSummaryAfterConfirmation(malformedAdvance, { http: 200, code: 0, data: { pendingConfirmAmount: '17.50' } }, NaN)
        await checkPurchaseReplay({ ...replay, code: 1701 }, 1, async () => 2)
        await checkPurchaseReplay({ ...replay, code: 'PRIVATE-MESSAGE' }, 1, async () => 1)
        await checkPurchaseReplay({ ...replay, code: '0' }, 1, async () => 1)
        await checkPurchaseReplay(null, 1, async () => 1)
        checkSecondPurchaseBody(true, JSON.stringify({ ...body, actualAmount: 'PRIVATE-MESSAGE', payments: [{}] }))
        checkSecondPurchaseBody(true, 'PRIVATE-MALFORMED')
        throw new Error('PRIVATE-MESSAGE')
      }
      await checkPurchaseReplay(replay, 1, async () => 1)
      checkSecondPurchaseBody(true, JSON.stringify(body))
      checkFirstPurchaseLedger({ total: '1', list: [goodPayments] })
      checkSecondPurchaseLedger({ total: 2, list: [goodPayments, goodPayments] })
      checkAdvanceAfterRepayment({ http: 200, code: 0, data: { pendingConfirmAmount: '100.00', outstandingAmount: 800 } })
      checkAdvanceAfterConfirmation({ http: 200, code: 0, data: { pendingConfirmAmount: 0, confirmedReturnedAmount: 100, outstandingAmount: 700 } })
      checkAdvanceSummaryAfterConfirmation({ code: 0, data: { pendingConfirmAmount: '117.50' } }, { code: 0, data: { pendingConfirmAmount: '17.50' } }, 17.5)
    }
    await runBrowserScenarios(full, fixtures)
    process.exit(finishBrowserRun(full, manifest))
  `
  const result = spawnSync(process.execPath, ['--input-type=module', '-e', program, mode], {
    encoding: 'utf8', timeout: 10000, env: { ...process.env, QA_EVIDENCE_DIR: dir },
  })
  assert.ifError(result.error)
  assert.equal(result.signal, null)
  assert.equal(result.stderr, '')
  const report = readFileSync(join(dir, 'report.json'), 'utf8')
  const log = readFileSync(join(dir, 'console.log'), 'utf8')
  const markdown = readFileSync(join(dir, 'report.md'), 'utf8')
  for (const output of [result.stdout, log, report, markdown]) assert.doesNotMatch(output, privateFixture)
  const data = JSON.parse(report)
  assert.equal(data.exitCode, result.status)
  return { result, data, log }
}

test('full gate requires single successful upload, same positive ID, PDF download and DB proof', (t) => {
  for (const mode of ['same-id', 'wrong-id', 'unobserved', 'proof-error', 'proof-noisy',
    'unsafe-id', 'missing-download', 'wrong-pdf', 'missing-proof']) {
    const { result, data } = fixtureReport(t, mode)
    assert.equal(result.status, mode === 'same-id' ? 0 : 1, mode)
    assert.equal(data.checks.find(c => c.name === downloadCheck)?.ok, mode !== 'wrong-pdf', mode)
    if (mode === 'missing-proof') {
      assert.ok(data.checks.some(c => c.name === 'gate: 首次采购凭证落库/同 ID 下载证据未执行' && !c.ok))
    } else {
      const record = data.checks.find(c => c.name === voucherCheck)
      assert.equal(record?.ok, mode === 'same-id', mode)
      if (mode === 'wrong-id') assert.deepEqual(JSON.parse(record.detail),
        { voucherCount: 1, sameId: false, uploaded: true, downloaded: true, persistedInDb: false })
    }
  }
})

test('actual console and reports retain only whitelisted finance failure detail', (t) => {
  const { result, data, log } = fixtureReport(t, 'privacy')
  assert.equal(result.status, 1)
  const details = name => data.checks.filter(c => c.name === name && !c.ok).map(c => JSON.parse(c.detail))
  assert.deepEqual(details(replayCheck), [
    { http: 200, code: 1701, responseReceived: true },
    { http: 200, code: null, responseReceived: true },
    { http: 200, code: null, responseReceived: true },
    { http: null, code: null, responseReceived: false },
  ])
  assert.deepEqual(details(countCheck), [{ after1: 1, after2: 2, replayCode: 1701 }])
  assert.deepEqual(details(bodyCheck), [
    { captured: true, parseFailed: false, amount: null, payments: 1 },
    { captured: true, parseFailed: true, amount: null, payments: null },
  ])
  assert.deepEqual(details('首次登记后 API 落账 1 条购买/3 条支付'), [
    { total: null, totalKind: 'object', listKind: 'array', payments: 3 },
    { total: 1, totalKind: 'number', listKind: 'array', payments: null },
    { total: 1, totalKind: 'string', listKind: 'string', payments: null },
  ])
  assert.deepEqual(details('同单第二次登记 1380 落账（API 共 2 条/6 条支付）'), [
    { total: null, totalKind: 'string', listKind: 'array', payments: 6 },
    { total: 2, totalKind: 'number', listKind: 'array', payments: null },
  ])
  assert.deepEqual(details('归还 100 后 API 待确认=100/待归还=800'), [
    { http: 200, code: 0, pending: null, confirmed: null, outstanding: null },
  ])
  assert.deepEqual(details('确认到账后 API 待确认=0/已确认=100/待归还=700'), [
    { http: 200, code: 0, pending: null, confirmed: null, outstanding: null },
  ])
  assert.deepEqual(details('确认后我的垫付汇总待确认金额减少 100'), [{ before: null, after: 17.5, expectedSummary: null }])
  assert.deepEqual(details('场景 finance-actions 执行'), [{ actionFailed: true }])
  assert.match(log, /"http":200,"code":1701/)
  assert.match(log, /"parseFailed":true/)
})


test('QA fetch requests refuse redirects without forwarding or exposing response metadata', async (t) => {
  const marker = 'SYNTHETIC_SECRET'
  const calls = []
  const redirects = []
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    calls.push(String(url))
    redirects.push(options.redirect)
    // Model a mixed set of fetch results: rejected redirect or bare 3xx.
    if (calls.length === 2) return { status: 304 }
    throw new Error(marker)
  })
  for (const fn of [() => fetchWithoutRedirect(fetch, 'http://127.0.0.1:48080/admin-api/test', { headers: { Authorization: `Bearer ${marker}` } }),
    () => fetchWithoutRedirect(fetch, 'http://127.0.0.1:18080/', {}),
    () => createApiClient({ baseUrl: 'http://127.0.0.1:48080/admin-api' }).get('/test', marker)]) {
    await assert.rejects(fn, (err) => /failed or redirected|禁止的重定向/.test(err.message) && !String(err).includes(marker))
  }
  assert.deepEqual(redirects, ['error', 'error', 'error'])
  assert.deepEqual(calls, ['http://127.0.0.1:48080/admin-api/test', 'http://127.0.0.1:18080/', 'http://127.0.0.1:48080/admin-api/test'])
})
