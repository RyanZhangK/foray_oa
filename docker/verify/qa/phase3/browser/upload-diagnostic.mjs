const SAFE_BUSINESS_RESULTS = new Set(['success', 'business-rejected', 'missing-code', 'invalid-code', 'invalid-file-id', 'http-failure', 'network-failure', 'malformed', 'unobserved'])
const SAFE_BODY_STATES = new Set(['pending', 'unavailable', 'invalid-json', 'json'])
const SAFE_SHAPES = new Set(['missing', 'null', 'array', 'object', 'string', 'number', 'boolean'])
const SAFE_CORRELATIONS = new Set(['none', 'single', 'missing-network-id', 'multiple'])
const shape = (value) => value === undefined ? 'missing' : value === null ? 'null' : Array.isArray(value) ? 'array' : typeof value
const oneOf = (allowed, value, fallback = null) => allowed.has(value) ? value : fallback
const triState = (value) => typeof value === 'boolean' ? value : null
const safeDuration = (value) => Number.isFinite(value) && value >= 0 ? Math.round(value) : null
const safeHttpStatus = (value) => Number.isInteger(value) && value >= 100 && value <= 599 ? value : null
// CommonResult.code is a Java Integer, never a string or an arbitrary JSON number.
const safeBusinessCode = (value) => Number.isInteger(value) && value >= -2147483648 && value <= 2147483647 ? value : null
const positiveId = (value) => {
  if (typeof value === 'number') return Number.isSafeInteger(value) && value > 0 ? String(value) : null
  // Accept canonical decimal strings in the Long range without coercion or rounding.
  if (typeof value !== 'string' || value.length > 19 || !/^[1-9][0-9]*$/.test(value)) return null
  return value.length < 19 || value <= '9223372036854775807' ? value : null
}

export function sanitizeUploadDiagnostic(input = {}) {
  return {
    correlation: oneOf(SAFE_CORRELATIONS, input.correlation, 'none'),
    observed: input.observed === true,
    durationMs: safeDuration(input.durationMs),
    httpStatus: safeHttpStatus(input.httpStatus),
    networkFailure: input.networkFailure === true,
    timedOut: input.timedOut === true,
    uiTimedOut: input.uiTimedOut === true,
    bodyState: oneOf(SAFE_BODY_STATES, input.bodyState, 'pending'),
    rootShape: oneOf(SAFE_SHAPES, input.rootShape),
    codeShape: oneOf(SAFE_SHAPES, input.codeShape),
    businessCode: safeBusinessCode(input.businessCode),
    businessResult: oneOf(SAFE_BUSINESS_RESULTS, input.businessResult, 'unobserved'),
    dataShape: oneOf(SAFE_SHAPES, input.dataShape),
    fileIdShape: oneOf(SAFE_SHAPES, input.fileIdShape),
    fileIdPresent: triState(input.fileIdPresent),
    registrationHasSameFileId: triState(input.registrationHasSameFileId),
    downloadRan: input.downloadRan === true,
    downloadHttp200: triState(input.downloadHttp200),
    downloadPdfHeader: triState(input.downloadPdfHeader),
  }
}

/** Observe one already-issued Network request; only allowlisted metadata leaves this closure. */
export function observeUploadRequest(conn, sessionId, requestId, startedAt = Date.now()) {
  const record = sanitizeUploadDiagnostic({ correlation: 'single' })
  const started = Number.isFinite(startedAt) ? startedAt : Date.now()
  let done = false
  let responseSeen = false
  let bodyReadStarted = false
  let uploadedId = null
  let offResponse = () => {}
  let offFinished = () => {}
  let offFailed = () => {}
  let timer
  let resolveFinished
  const finished = new Promise((resolve) => { resolveFinished = resolve })
  const cleanup = () => {
    if (done) return
    done = true
    clearTimeout(timer)
    offResponse(); offFinished(); offFailed()
    resolveFinished()
  }
  const finish = () => { record.durationMs = safeDuration(Date.now() - started); cleanup() }
  const httpFailed = () => record.httpStatus !== null && (record.httpStatus < 200 || record.httpStatus >= 300)
  offResponse = conn.on('Network.responseReceived', (event) => {
    if (event.requestId !== requestId || done || responseSeen) return
    responseSeen = true
    record.observed = true
    record.httpStatus = safeHttpStatus(event.response?.status)
    if (httpFailed()) record.businessResult = 'http-failure'
  }, sessionId)
  offFinished = conn.on('Network.loadingFinished', (event) => {
    if (event.requestId !== requestId || done || bodyReadStarted) return
    bodyReadStarted = true
    record.observed = true
    void (async () => {
      try {
        const result = await conn.send('Network.getResponseBody', { requestId }, sessionId)
        if (done) return
        if (typeof result?.body !== 'string' || result.base64Encoded === true) {
          record.bodyState = 'unavailable'
          return
        }
        let payload
        try { payload = JSON.parse(result.body) } catch {
          record.bodyState = 'invalid-json'
          if (!httpFailed()) record.businessResult = 'malformed'
          return
        }
        record.bodyState = 'json'
        record.rootShape = shape(payload)
        if (record.rootShape !== 'object') {
          if (!httpFailed()) record.businessResult = 'malformed'
          return
        }
        const data = payload.data
        const id = shape(data) === 'object' ? data.fileId : undefined
        record.codeShape = shape(payload.code)
        record.businessCode = safeBusinessCode(payload.code)
        record.dataShape = shape(data)
        record.fileIdShape = shape(id)
        const validId = positiveId(id)
        record.fileIdPresent = validId !== null
        if (!httpFailed() && record.httpStatus !== null) {
          if (record.codeShape === 'missing') record.businessResult = 'missing-code'
          else if (record.businessCode === null) record.businessResult = 'invalid-code'
          else if (record.businessCode !== 0) record.businessResult = 'business-rejected'
          else if (validId === null) record.businessResult = 'invalid-file-id'
          else {
            record.businessResult = 'success'
            uploadedId = validId
          }
        }
      } catch {
        if (!done) record.bodyState = 'unavailable'
      } finally {
        if (!done) finish()
      }
    })()
  }, sessionId)
  offFailed = conn.on('Network.loadingFailed', (event) => {
    if (event.requestId !== requestId || done) return
    record.observed = true
    record.networkFailure = true
    record.timedOut = /timed.?out/i.test(String(event.blockedReason || event.errorText || ''))
    record.businessResult = 'network-failure'
    finish()
  }, sessionId)
  timer = setTimeout(() => { if (!done) { record.timedOut = true; finish() } }, 25000)
  void timer.unref?.()
  return {
    finished,
    snapshot: () => sanitizeUploadDiagnostic(record),
    matchesRegistration: (ids) => uploadedId === null ? null : Array.isArray(ids) && ids.length === 1 && positiveId(ids[0]) === uploadedId,
    dispose: () => { uploadedId = null; cleanup() },
  }
}
