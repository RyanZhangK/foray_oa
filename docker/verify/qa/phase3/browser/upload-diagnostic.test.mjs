import test from 'node:test'
import assert from 'node:assert/strict'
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
