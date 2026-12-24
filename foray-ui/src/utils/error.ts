/**
 * 错误文案归一化（A3 §7.2）—— 页面只展示用户可读中文，不渲染接口/堆栈/错误码。
 *
 * 优先级：
 *   1) 登录过期 / HTTP 5xx 等会话与网关类错误
 *   2) 资金错误码映射（A1 v3.4，数字 code；按 A3 §7.2 文案）
 *   3) 后端中文业务校验文案（短、纯中文语义安全）可透传
 *   4) 网络 / 超时 / 403 / 404 / 其余兜底
 */
const NETWORK_MESSAGE = '网络异常，请检查网络后重试'
const TIMEOUT_MESSAGE = '请求超时，请稍后重试'
const AUTH_MESSAGE = '登录已过期，请重新登录'
const FORBIDDEN_MESSAGE = '没有权限执行此操作'
const NOT_FOUND_MESSAGE = '记录不存在或已删除'
const SERVER_MESSAGE = '服务暂时不可用，请稍后重试'
const FALLBACK_MESSAGE = '操作失败，请重试'

/** 资金错误码（A1 v3.4，100–180）→ 用户文案；159 已废弃，不提供旧提示。 */
const FUND_MESSAGES: Record<number, string> = {
  100: '采购申请不存在或已删除',
  101: '该采购申请尚未批准',
  102: '采购金额超过可登记额度，请刷新后重试',
  111: '所选采购人已停用',
  134: '该对账处理方式不可用，请刷新后重试',
  140: '该流水存在未解除的退款、归还或对账记录，暂时不能冲销',
  144: '该操作已提交，请刷新查看最新结果',
  145: '操作正在处理中，请稍后重试',
  157: '操作信息不完整，请刷新后重试',
  158: '采购状态已变化，请刷新后重试',
  161: '退款冲销金额超过可冲销金额，请刷新后重试',
  162: '应退返还记录不存在或已删除',
  163: '应退返还状态已变化，请刷新后重试',
  164: '返还金额超过当前可返还金额，请刷新后重试',
  165: '应退返还存在冲突，请联系财务核对',
  166: '请选择要返还的支付记录',
  167: '同一支付记录不能重复填写',
  168: '返还合计与明细不一致，请刷新后重试',
  169: '返还人与支付记录不一致，请刷新后重试',
  170: '付款人已停用，无法登记返还',
  171: '请填写作废原因',
  172: '返还金额必须大于 0',
  173: '仅个人垫付的支付可登记应退返还',
  174: '请上传返还凭证',
  175: '当前没有有效的采购人指定，请刷新后重试',
  176: '采购人指定状态已变化，请刷新后重试',
  177: '请填写撤销原因',
  178: '所选采购人不存在或已停用',
  179: '该采购申请已关闭或取消，不能再登记实际采购',
  180: '所选采购人未开通采购登记权限，请先授权或改选',
}

interface ErrorShape {
  code?: unknown
  status?: unknown
  message?: unknown
  name?: unknown
  cause?: { code?: unknown; message?: unknown }
}

function textOf(value: unknown): string {
  return typeof value === 'string' ? value.trim() : ''
}

function codeOf(value: unknown): number | undefined {
  if (typeof value === 'number' && Number.isFinite(value)) return value
  if (typeof value === 'string' && value.trim() !== '') {
    const parsed = Number(value)
    if (Number.isFinite(parsed)) return parsed
  }
  return undefined
}

/** 只透传短的中文业务提示；含技术痕迹、URL、英文码、JSON、堆栈的一律不透传。 */
function isSafeBusinessMessage(message: string): boolean {
  if (!message || message.length > 120) return false
  if (!/[\u4e00-\u9fff]/.test(message)) return false
  if (/https?:\/\/|\/foray\/|\/admin-api|error|exception|stack|trace|\{|\}|\[|\]|=>|HTTP\s*\d{3}|code[:=]?\s*\d/i.test(message)) {
    return false
  }
  if (/[A-Z][A-Z0-9_]{3,}/.test(message)) return false
  if (/[A-Za-z]{4,}\s+[A-Za-z]{2,}/.test(message)) return false
  return true
}

function isTimeout(shape: ErrorShape, message: string): boolean {
  const code = textOf(shape.code) || textOf(shape.cause?.code)
  if (code === 'ECONNABORTED' || code === 'ETIMEDOUT') return true
  return /timeout|超时/i.test(message) || /timeout|超时/i.test(textOf(shape.cause?.message))
}

function isNetwork(shape: ErrorShape, message: string): boolean {
  const code = textOf(shape.code) || textOf(shape.cause?.code)
  if (code === 'ERR_NETWORK' || code === 'ENOTFOUND' || code === 'ECONNREFUSED') return true
  return /network error|failed to fetch|网络不通|网络异常|无法连接|econnrefused|enetunreach/i.test(message)
}

/**
 * 将任意抛出值归一为可展示文案。不读取/不渲染 response.data.stack 等原始负载。
 * @param error 抛出值（通常为 ApiError 或 Error）
 * @param fallback 无可用信息时的兜底文案
 */
export function toUserMessage(error: unknown, fallback: string = FALLBACK_MESSAGE): string {
  const shape: ErrorShape =
    error && typeof error === 'object' ? (error as ErrorShape) : { message: typeof error === 'string' ? error : '' }
  const message = textOf(shape.message)
  const status = codeOf(shape.status)
  const code = codeOf(shape.code)
  const safe = isSafeBusinessMessage(message)

  // 登录过期优先于一切（含后端 HTTP 200 + code 401）
  if (status === 401 || code === 401) return AUTH_MESSAGE

  // 超时/网络优先于后端原始文案
  if (isTimeout(shape, message)) return TIMEOUT_MESSAGE
  if (isNetwork(shape, message)) return NETWORK_MESSAGE

  // 资金错误码：即使后端 msg 是英文/技术串也按契约文案展示
  if (code !== undefined && FUND_MESSAGES[code]) return FUND_MESSAGES[code]

  // 网关/HTTP 5xx
  if (status !== undefined && status >= 500) return SERVER_MESSAGE

  // 安全的中文业务校验文案（含无 code/status 的页面校验错误）优先透传，保持既有页面提示
  if (safe) return message

  if (code === 403 || status === 403) return FORBIDDEN_MESSAGE
  if (code === 404 || status === 404) return NOT_FOUND_MESSAGE
  if (code === 500 || (code !== undefined && code >= 500)) return SERVER_MESSAGE

  return fallback || FALLBACK_MESSAGE
}

/** 兼容别名：部分调用方更习惯 errorText 命名。 */
export const errorText = toUserMessage
