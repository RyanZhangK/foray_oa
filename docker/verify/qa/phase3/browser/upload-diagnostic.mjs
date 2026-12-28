const SAFE_BUSINESS_RESULTS = new Set(['success', 'failure', 'malformed', 'unobserved'])
function safeDuration(value) { return Number.isFinite(value) && value >= 0 ? Math.round(value) : null }

export function sanitizeUploadDiagnostic(input = {}) {
  return {
    observed: input.observed === true,
    durationMs: safeDuration(input.durationMs),
    httpStatus: Number.isInteger(input.httpStatus) && input.httpStatus >= 100 && input.httpStatus <= 599 ? input.httpStatus : null,
    networkFailure: input.networkFailure === true,
    timedOut: input.timedOut === true,
    businessResult: SAFE_BUSINESS_RESULTS.has(input.businessResult) ? input.businessResult : 'unobserved',
    fileIdPresent: input.fileIdPresent === true ? true : input.fileIdPresent === false ? false : null,
  }
}

/** Observe one already-issued Network request; never returns response content. */
export function observeUploadRequest(conn, sessionId, requestId, startedAt = Date.now()) {
  const record = { observed: false, durationMs: null, httpStatus: null, networkFailure: false, timedOut: false, businessResult: 'unobserved', fileIdPresent: null }
  const started = Number.isFinite(startedAt) ? startedAt : Date.now()
  let done = false
  let responseSeen = false
  let bodyReadStarted = false
  let offResponse = () => {}
  let offFinished = () => {}
  let offFailed = () => {}
  let timer
  const cleanup = () => {
    if (done) return
    done = true
    clearTimeout(timer)
    offResponse(); offFinished(); offFailed()
  }
  const finish = () => { record.durationMs = safeDuration(Date.now() - started); cleanup() }
  offResponse = conn.on('Network.responseReceived', (event) => {
    if (event.requestId !== requestId || done || responseSeen) return
    responseSeen = true
    record.observed = true
    const status = event.response?.status
    record.httpStatus = Number.isInteger(status) && status >= 100 && status <= 599 ? status : null
    if (record.httpStatus !== null && (record.httpStatus < 200 || record.httpStatus >= 300)) record.businessResult = 'failure'
  }, sessionId)
  offFinished = conn.on('Network.loadingFinished', (event) => {
    if (event.requestId !== requestId || done || bodyReadStarted) return
    bodyReadStarted = true
    record.observed = true
    void (async () => {
      try {
        const result = await conn.send('Network.getResponseBody', { requestId }, sessionId)
        if (done) return
        if (typeof result?.body !== 'string' || result.base64Encoded === true) throw new Error('response body unavailable')
        let payload
        try { payload = JSON.parse(result.body) } catch { record.businessResult = 'malformed'; record.fileIdPresent = null; finish(); return }
        const validPayload = payload && typeof payload === 'object' && !Array.isArray(payload)
        if (!validPayload || (payload.code !== undefined && typeof payload.code !== 'number')) {
          record.businessResult = 'malformed'
          record.fileIdPresent = null
          finish()
          return
        }
        const data = validPayload && payload.data && typeof payload.data === 'object' && !Array.isArray(payload.data) ? payload.data : null
        const id = data?.fileId
        const fileIdPresent = (typeof id === 'string' && id.length > 0) || (typeof id === 'number' && Number.isFinite(id))
        record.businessResult = record.httpStatus !== null && record.httpStatus >= 200 && record.httpStatus < 300 && payload.code === 0 && fileIdPresent ? 'success' : 'failure'
        record.fileIdPresent = record.businessResult === 'success' ? true : fileIdPresent
      } catch {
        if (!done) {
          if (record.businessResult !== 'failure') record.businessResult = 'unobserved'
          record.fileIdPresent = null
        }
      }
      if (!done) finish()
    })()
  }, sessionId)
  offFailed = conn.on('Network.loadingFailed', (event) => {
    if (event.requestId !== requestId || done) return
    record.observed = true
    record.networkFailure = true
    record.timedOut = /timed.?out/i.test(String(event.blockedReason || event.errorText || ''))
    record.businessResult = 'failure'
    finish()
  }, sessionId)
  timer = setTimeout(() => { if (!done) { record.timedOut = true; finish() } }, 25000)
  void timer.unref?.()
  return {
    snapshot: () => sanitizeUploadDiagnostic(record),
    markUiTimedOut: () => { if (!done) { record.timedOut = true; finish() } },
    dispose: cleanup,
  }
}
