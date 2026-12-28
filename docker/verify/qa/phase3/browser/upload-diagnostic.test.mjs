import test from 'node:test'
import assert from 'node:assert/strict'
import { observeUploadRequest, sanitizeUploadDiagnostic } from './upload-diagnostic.mjs'

class FakeConnection {
  handlers = new Map()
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
    assert.equal(method, 'Network.getResponseBody')
    if (this.expectedRequestId) assert.equal(params.requestId, this.expectedRequestId)
    if (this.expectedSession) assert.equal(session, this.expectedSession)
    return this.body
  }
  count() { return [...this.handlers.values()].reduce((n, set) => n + set.size, 0) }
}

test('same request correlates response and body while concurrent request is ignored', async () => {
  const conn = new FakeConnection()
  conn.expectedRequestId = 'req-a'
  conn.expectedSession = 's'
  const one = observeUploadRequest(conn, 's', 'req-a', Date.now() - 12)
  const two = observeUploadRequest(conn, 's', 'req-b')
  const anotherSession = observeUploadRequest(conn, 'other-session', 'req-a')
  conn.emit('Network.responseReceived', { requestId: 'req-other', response: { status: 500 } })
  conn.emit('Network.responseReceived', { requestId: 'req-a', response: { status: 201, headers: { token: 'not-consumed' } } })
  conn.emit('Network.responseReceived', { requestId: 'req-a', response: { status: 500 } })
  conn.emit('Network.loadingFinished', { requestId: 'req-a' })
  await new Promise((resolve) => setImmediate(resolve))
  const record = one.snapshot()
  assert.equal(record.observed, true)
  assert.ok(record.durationMs >= 0)
  assert.equal(record.httpStatus, 201)
  assert.equal(record.networkFailure, false)
  assert.equal(record.timedOut, false)
  assert.equal(record.businessResult, 'success')
  assert.equal(record.fileIdPresent, true)
  assert.equal(record.httpStatus, 201)
  assert.equal(JSON.stringify(one.snapshot()).includes('secret'), false)
  assert.equal(two.snapshot().httpStatus, null)
  assert.equal(anotherSession.snapshot().httpStatus, null)
  one.dispose(); two.dispose(); anotherSession.dispose()
  assert.equal(conn.count(), 0)
})

test('non-2xx, malformed body, and missing file id fail without leaking body', async () => {
  const conn = new FakeConnection()
  const failed = observeUploadRequest(conn, 's', 'req-a')
  conn.emit('Network.responseReceived', { requestId: 'req-a', response: { status: 500 } })
  conn.emit('Network.loadingFinished', { requestId: 'req-a' })
  await new Promise((resolve) => setImmediate(resolve))
  assert.equal(failed.snapshot().businessResult, 'failure')
  assert.equal(failed.snapshot().httpStatus, 500)
  failed.dispose()

  conn.expectedRequestId = 'req-a'
  conn.body = { body: '{bad-json secret password}' }
  const malformed = observeUploadRequest(conn, 's', 'req-a')
  conn.emit('Network.responseReceived', { requestId: 'req-a', response: { status: 200 } })
  conn.emit('Network.loadingFinished', { requestId: 'req-a' })
  await new Promise((resolve) => setImmediate(resolve))
  assert.equal(malformed.snapshot().businessResult, 'malformed')
  assert.equal(malformed.snapshot().fileIdPresent, null)
  malformed.dispose()

  conn.expectedRequestId = 'req-a'
  conn.body = { body: JSON.stringify({ code: 0, data: { fileId: null, accessToken: 'private' } }) }
  const noId = observeUploadRequest(conn, 's', 'req-a')
  conn.emit('Network.responseReceived', { requestId: 'req-a', response: { status: 200 } })
  conn.emit('Network.loadingFinished', { requestId: 'req-a' })
  await new Promise((resolve) => setImmediate(resolve))
  assert.equal(noId.snapshot().businessResult, 'failure')
  assert.equal(noId.snapshot().fileIdPresent, false)
  assert.equal(JSON.stringify(noId.snapshot()).includes('private'), false)
  noId.dispose()

  conn.body = { body: JSON.stringify({ code: '0', data: ['bad-shape'] }) }
  const malformedShape = observeUploadRequest(conn, 's', 'req-a')
  conn.emit('Network.responseReceived', { requestId: 'req-a', response: { status: 200 } })
  conn.emit('Network.loadingFinished', { requestId: 'req-a' })
  await new Promise((resolve) => setImmediate(resolve))
  assert.equal(malformedShape.snapshot().businessResult, 'malformed')
  assert.equal(malformedShape.snapshot().fileIdPresent, null)
  malformedShape.dispose()
})

test('network failure and timeout are distinct from unobserved response', async () => {
  const conn = new FakeConnection()
  const failed = observeUploadRequest(conn, 's', 'req-a')
  conn.emit('Network.loadingFailed', { requestId: 'req-a', errorText: 'net::ERR_CONNECTION_RESET' })
  assert.equal(failed.snapshot().networkFailure, true)
  assert.equal(failed.snapshot().businessResult, 'failure')
  failed.dispose()

  const timed = observeUploadRequest(conn, 's', 'req-b')
  conn.emit('Network.loadingFailed', { requestId: 'req-b', errorText: 'net::ERR_TIMED_OUT' })
  assert.equal(timed.snapshot().timedOut, true)
  assert.equal(timed.snapshot().networkFailure, true)
  timed.dispose()

  const unknown = observeUploadRequest(conn, 's', 'req-c')
  assert.deepEqual(unknown.snapshot(), { observed: false, durationMs: null, httpStatus: null, networkFailure: false, timedOut: false, businessResult: 'unobserved', fileIdPresent: null })
  unknown.markUiTimedOut()
  assert.equal(unknown.snapshot().timedOut, true)
  assert.equal(unknown.snapshot().networkFailure, false)
  assert.equal(unknown.snapshot().businessResult, 'unobserved')
  assert.equal(conn.count(), 0)
})

test('late response-body completion cannot overwrite UI timeout and handlers are removed', async () => {
  const conn = new FakeConnection()
  let releaseBody
  conn.send = () => new Promise((resolve) => { releaseBody = resolve })
  const observation = observeUploadRequest(conn, 's', 'req-late')
  conn.emit('Network.responseReceived', { requestId: 'req-late', response: { status: 200 } })
  conn.emit('Network.loadingFinished', { requestId: 'req-late' })
  await new Promise((resolve) => setImmediate(resolve))
  assert.equal(typeof releaseBody, 'function')
  observation.markUiTimedOut()
  releaseBody({ body: JSON.stringify({ code: 0, data: { fileId: 'late-id' } }) })
  await new Promise((resolve) => setImmediate(resolve))
  assert.equal(observation.snapshot().timedOut, true)
  assert.equal(observation.snapshot().businessResult, 'unobserved')
  assert.equal(observation.snapshot().fileIdPresent, null)
  assert.equal(conn.count(), 0)
  observation.dispose()
  assert.equal(conn.count(), 0)
})

test('loading failure retains status and listener cleanup', async () => {
  const conn = new FakeConnection()
  const observation = observeUploadRequest(conn, 's', 'req-known-fail')
  conn.emit('Network.responseReceived', { requestId: 'req-known-fail', response: { status: 502 } })
  conn.emit('Network.loadingFailed', { requestId: 'req-known-fail', errorText: 'net::ERR_CONNECTION_RESET' })
  assert.equal(observation.snapshot().httpStatus, 502)
  assert.equal(observation.snapshot().networkFailure, true)
  assert.equal(observation.snapshot().businessResult, 'failure')
  assert.equal(conn.count(), 0)
})

test('response-body observation error does not erase known HTTP failure', async () => {
  const conn = new FakeConnection()
  conn.send = async () => { throw new Error('secret diagnostic exception') }
  const observation = observeUploadRequest(conn, 's', 'req-fail')
  conn.emit('Network.responseReceived', { requestId: 'req-fail', response: { status: 503 } })
  conn.emit('Network.loadingFinished', { requestId: 'req-fail' })
  await new Promise((resolve) => setImmediate(resolve))
  assert.equal(observation.snapshot().httpStatus, 503)
  assert.equal(observation.snapshot().businessResult, 'failure')
  assert.equal(JSON.stringify(observation.snapshot()).includes('secret'), false)
  observation.dispose()
  assert.equal(conn.count(), 0)
})

test('success status without completed business payload remains unobserved', async () => {
  const conn = new FakeConnection()
  const observation = observeUploadRequest(conn, 's', 'req-no-body')
  conn.emit('Network.responseReceived', { requestId: 'req-no-body', response: { status: 200 } })
  assert.deepEqual(observation.snapshot(), { observed: true, durationMs: null, httpStatus: 200, networkFailure: false, timedOut: false, businessResult: 'unobserved', fileIdPresent: null })
  observation.markUiTimedOut()
  assert.equal(observation.snapshot().timedOut, true)
  assert.equal(observation.snapshot().businessResult, 'unobserved')
  assert.equal(conn.count(), 0)
})

test('allowlist strips sensitive and malformed fields', () => {
  const safe = sanitizeUploadDiagnostic({ observed: true, httpStatus: 200, businessResult: 'success', fileIdPresent: true, url: 'http://secret', body: 'secret', token: 'secret', durationMs: -2, headers: { Authorization: 'secret' } })
  assert.deepEqual(safe, { observed: true, durationMs: null, httpStatus: 200, networkFailure: false, timedOut: false, businessResult: 'success', fileIdPresent: true })
  assert.deepEqual(sanitizeUploadDiagnostic({ status: 201, durationMs: Infinity, businessResult: 'token-secret', fileIdPresent: '123', requestId: 'private' }), {
    observed: false, durationMs: null, httpStatus: null, networkFailure: false, timedOut: false, businessResult: 'unobserved', fileIdPresent: null,
  })
  assert.equal(JSON.stringify(safe).includes('secret'), false)
})
