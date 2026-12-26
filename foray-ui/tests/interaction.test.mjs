/**
 * 七单元真实交互测试（#6：08 / 09 / 10 / 11a / 11b / 15 / 18）
 *
 * 运行：npm --prefix foray-ui test（需要本机已安装 Chrome/Chromium）
 * 方式：真实 Vue 页面 + 真实 axios 拦截器 + 真实路由 + 真实 Vite 编译；
 *       /admin-api 由 tests/lib/mock.mjs 的假后端应答（不连任何数据库 / BPM / 远程服务）。
 *
 * 每个用例断言：
 *   - 真实接口路径、方法、参数 / 请求体形状（对齐契约与 API2 落盘口径）
 *   - 页面可见结果（含失败提示、重试、筛选、深链跳转）
 *   - 权限与归属：无权限 / 非本人时按钮不出现
 */
import { test, before, after, beforeEach } from 'node:test'
import assert from 'node:assert/strict'
import { startHarness, openAs, assertNoPageErrors, todayShanghai, mondayOf } from './lib/harness.mjs'
import { printPdf } from './lib/print.mjs'
import { sleep } from './lib/mock.mjs'
import {
  answerMessageBox,
  answerPopconfirm,
  attachFile,
  checkByText,
  chooseOption,
  click,
  clickRowAction,
  fillByLabel,
  fillPlaceholder,
  hasAction,
  hasRowAction,
  hasText,
  isVisible,
  waitUntil,
  waitVisible,
} from './lib/actions.mjs'

const TODAY = todayShanghai()
const MONDAY = mondayOf(TODAY)
const DAY = 86400000
const addDays = (dateStr, days) => new Date(new Date(`${dateStr}T00:00:00Z`).getTime() + days * DAY).toISOString().slice(0, 10)
const WEEK_END = addDays(MONDAY, 6)

let h
before(async () => {
  h = await startHarness()
})
after(async () => {
  await h.close()
})
beforeEach(() => {
  h.mock.reset()
  h.page.clearRequests()
})

function week(overrides = {}) {
  return {
    userId: 7,
    weekStartDate: MONDAY,
    weekEndDate: WEEK_END,
    settled: false,
    workedMinutes: 120,
    workedHours: 2,
    requiredMinutesPerWeek: 960,
    requiredHours: 16,
    metRequired: false,
    onLeave: false,
    leaveDays: 0,
    anomalyDays: 0,
    days: [],
    leaveDates: [],
    dutyUserIds: [],
    ...overrides,
  }
}

/** 概览页需要的全部接口（08 首页打卡 + 今日待办）；每个用例按需覆盖 */
function registerOverview(mock, options = {}) {
  const {
    weekData = week(),
    todoTotal = 3,
    todoError = false,
    punchPage = () => ({ list: [], total: 0 }),
    noticeError = false,
    notices = [],
  } = options
  mock.on('GET', '/foray/attendance/week/my', () => ({ data: weekData }))
  mock.on('GET', '/foray/schedule/list-by-user-and-period', () => ({ data: [] }))
  mock.on('GET', '/foray/procurement/application/page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/application/statistics', () => ({
    data: { totalCount: 0, inFlightCount: 0, approvedCount: 0, approvedAmount: 0, statusCounts: [] },
  }))
  mock.on('GET', '/bpm/task/todo-page', (req) => {
    if (req.query.processDefinitionKey === 'foray_procurement') return { data: { list: [], total: 0 } }
    if (todoError) return { error: { code: 500, msg: '待办服务不可用' } }
    return { data: { list: [], total: todoTotal } }
  })
  mock.on('GET', '/system/notice/my-page', () =>
    noticeError ? { error: { code: 500, msg: '公告服务不可用' } } : { data: { list: notices, total: notices.length } },
  )
  mock.on('GET', '/system/user/simple-list', () => ({ data: [] }))
  mock.on('GET', '/foray/attendance/punch/my-page', () => ({ data: punchPage() }))
}

function assertPunchBody(body) {
  assert.equal(body.punchType, 1)
  assert.equal(body.source, 1)
  assert.equal(body.deviceId, 'web')
  assert.match(body.clientRequestId, /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i)
}

/* ───────────────────────── 08 今日打卡（首页 TodayActions） ───────────────────────── */

test('08 首页：取消不提交；失败重试沿用同一 clientRequestId；成功后刷新今日记录与本周', async () => {
  const { mock, page } = h
  let punched = false
  registerOverview(mock, {
    punchPage: () =>
      punched
        ? { list: [{ id: 1, punchType: 1, punchTime: `${TODAY} 08:55:00`, source: 1, status: 0 }], total: 1 }
        : { list: [], total: 0 },
  })
  let attempt = 0
  mock.on('POST', '/foray/attendance/punch', () => {
    attempt += 1
    if (attempt === 1) return { error: { code: 500, msg: '打卡服务暂不可用' } }
    punched = true
    return { data: 1 }
  })

  await openAs(page, '/overview')

  // 首页真实展示：今日签到、待办数、本周缺口深链
  await waitUntil(() => hasAction(page, null, '今日签到', { includes: true }), { label: '今日签到按钮' })
  await waitUntil(() => hasText(page, null, '我的待办 3'), { label: '我的待办 3' })
  const gapHref = await page.eval(
    `Array.from(document.querySelectorAll('a')).find((a) => a.textContent.includes('看本周缺口'))?.getAttribute('href')`,
  )
  assert.equal(gapHref, `/attendance?weekStart=${MONDAY}`)

  // 1) 打开确认框后点「取消」：不发送打卡请求
  await click(page, null, '今日签到', { includes: true })
  await waitVisible(page, '.el-message-box', { includes: '确认签到？' })
  assert.ok(await hasText(page, '.el-message-box', TODAY), '确认框标题带今天')
  await answerMessageBox(page, false)
  await sleep(250)
  assert.equal(mock.calls('POST', '/foray/attendance/punch').length, 0)

  // 2) 确认打卡：首次失败 → 页面提示，按钮仍为「今日签到」
  await click(page, null, '今日签到', { includes: true })
  await waitVisible(page, '.el-message-box', { includes: '确认签到？' })
  await answerMessageBox(page, true)
  await waitUntil(() => mock.calls('POST', '/foray/attendance/punch').length === 1, { label: '第一次打卡请求' })
  await waitUntil(() => hasText(page, null, '打卡服务暂不可用，请重试'), { label: '失败提示' })
  assert.ok(await hasAction(page, null, '今日签到', { includes: true }), '失败后仍是签到按钮')

  // 3) 重试：确认框再次出现，请求体的 clientRequestId 与第一次相同
  await click(page, null, '今日签到', { includes: true })
  await waitVisible(page, '.el-message-box', { includes: '确认签到？' })
  await answerMessageBox(page, true)
  await waitUntil(() => mock.calls('POST', '/foray/attendance/punch').length === 2, { label: '重试打卡请求' })
  const [first, second] = mock.calls('POST', '/foray/attendance/punch')
  assertPunchBody(first.body)
  assertPunchBody(second.body)
  assert.equal(second.body.clientRequestId, first.body.clientRequestId, '重试沿用同一 clientRequestId')
  assert.deepEqual(second.body, first.body)

  // 4) 成功后：今日记录刷新为已签到 → 按钮变「今日签退」，并重新拉本周
  await waitUntil(() => hasAction(page, null, '今日签退', { includes: true }), { label: '签退按钮' })
  assert.ok(!(await hasText(page, null, '打卡服务暂不可用')), '成功后失败提示消失')
  assert.ok(mock.calls('GET', '/foray/attendance/week/my').length >= 2, '成功后重新拉本周')
  assert.ok(mock.calls('GET', '/foray/attendance/punch/my-page').length >= 2, '成功后重新拉今日记录')
  assertNoPageErrors(page)
})

test('08 首页：今日记录不完整与待办失败都给出重试；待办数不冒充 0', async () => {
  const { mock, page } = h
  let complete = false
  let todoDown = true
  registerOverview(mock, {
    punchPage: () =>
      complete
        ? { list: [{ id: 2, punchType: 1, punchTime: `${TODAY} 08:05:00`, source: 1, status: 0 }], total: 1 }
        : { list: [{ id: 2, punchType: 1, punchTime: `${TODAY} 08:05:00`, source: 1, status: 0 }], total: 5 },
    todoError: false,
  })
  mock.on('GET', '/bpm/task/todo-page', (req) => {
    if (req.query.processDefinitionKey === 'foray_procurement') return { data: { list: [], total: 0 } }
    if (todoDown) return { error: { code: 500, msg: '待办服务不可用' } }
    return { data: { list: [], total: 3 } }
  })

  await openAs(page, '/overview')

  await waitUntil(() => hasAction(page, null, '今日记录不完整 · 重试'), { label: '今日记录不完整提示' })
  assert.ok(!(await hasAction(page, null, '今日签到', { includes: true })), '记录不完整时不显示打卡按钮')
  assert.ok(!(await hasText(page, null, '我的待办 0')), '待办失败不冒充 0')
  assert.ok(await hasAction(page, null, '待办未知 · 重试'), '待办失败提供重试')

  // 两个重试按钮分别点击：今日记录恢复 → 显示签退；待办恢复 → 3
  complete = true
  todoDown = false
  await click(page, null, '今日记录不完整 · 重试')
  await waitUntil(() => hasAction(page, null, '今日签退', { includes: true }), { label: '重试后签退按钮' })
  await click(page, null, '待办未知 · 重试')
  await waitUntil(() => hasText(page, null, '我的待办 3'), { label: '待办重试后 3' })
  assert.ok(mock.calls('GET', '/foray/attendance/punch/my-page').length >= 2, '重试重新请求今日记录')
  const todoCalls = mock.calls('GET', '/bpm/task/todo-page')
  assert.ok(todoCalls.length >= 3, '重试重新请求待办')
  assert.equal(todoCalls[todoCalls.length - 1].query.processDefinitionKey, undefined, '重试的是本人全部待办')
  assertNoPageErrors(page)
})


/* ───────────────────────── 09 审批（四箱去重 / 审批动作 / 深链） ───────────────────────── */

const taskProc = {
  id: 'r1',
  taskId: 't-1',
  processInstanceId: 'pi-1',
  name: '采购申请 A',
  processInstance: { name: '采购申请', businessKey: 'PO-001', processDefinitionKey: 'foray_procurement' },
  assigneeUser: { id: 7, nickname: '陈小北' },
}
const taskAtt = {
  id: 'r2',
  taskId: 't-2',
  processInstanceId: 'pi-2',
  name: '补卡申请',
  processInstance: {
    name: '假勤申请',
    businessKey: '31',
    processDefinitionKey: 'foray_attendance_request',
  },
  assigneeUser: { id: 7, nickname: '陈小北' },
}

function registerApprovalHistory(mock) {
  mock.on('GET', '/bpm/task/list-by-process-instance-id', () => ({
    data: [
      {
        id: 'h1',
        name: '初审',
        status: 2,
        assigneeUser: { id: 8, nickname: '王五' },
        createTime: '2026-12-19 10:00:00',
        reason: '同意',
      },
    ],
  }))
  mock.on('GET', '/bpm/task/done-page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/bpm/process-instance/my-page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/bpm/process-instance/copy/page', () => ({ data: { list: [], total: 0 } }))
}

test('09 审批：taskId 去重、流程记录、通过 PUT、驳回失败重试', async () => {
  const { mock, page } = h
  let approved = false
  let rejectAttempt = 0
  registerApprovalHistory(mock)
  mock.on('GET', '/bpm/task/todo-page', (req) => {
    if (req.query.processDefinitionKey === 'foray_procurement') return { data: { list: [], total: 0 } }
    // 去重按 Map 后者覆盖前者：把重复行放前面，剩下来的应是 taskProc
    const rows = approved ? [taskProc] : [{ ...taskProc, id: 'r1-dup' }, taskProc]
    return { data: { list: rows, total: rows.length } }
  })
  mock.on('PUT', '/bpm/task/approve', () => {
    approved = true
    return { data: true }
  })
  mock.on('PUT', '/bpm/task/reject', () => {
    rejectAttempt += 1
    if (rejectAttempt === 1) return { error: { code: 403, msg: '没有驳回权限' } }
    return { data: true }
  })

  await openAs(page, '/approvals', {
    permissions: ['bpm:task:update', 'bpm:process-instance:query'],
  })
  // 同一 taskId 的两行只渲染一条
  await waitUntil(async () => (await page.count('article')) === 1, { label: 'taskId 去重后一条' })
  assert.ok(await hasText(page, null, '采购申请 #r1'))
  assert.ok(!(await hasText(page, null, 'r1-dup')), '重复行未渲染')
  assert.ok(mock.calls('GET', '/bpm/task/todo-page').length >= 1)

  // 打开抽屉：流程记录来自 list-by-process-instance-id；审批按钮按权限显示
  await click(page, null, '采购申请 #r1')
  await waitVisible(page, '.el-drawer', { includes: '流程记录' })
  await waitUntil(() => hasText(page, '.el-drawer', '2026-12-19T10:00:00 · 初审 · 王五 · 审批通过 同意'), {
    label: '流程记录',
  })
  assert.equal(
    mock.last('GET', '/bpm/task/list-by-process-instance-id').query.processInstanceId,
    'pi-1',
  )
  assert.ok(await hasAction(page, '.el-drawer', '通过'))
  assert.ok(await hasAction(page, '.el-drawer', '驳回'))

  // 通过：PUT /bpm/task/approve {id, reason}
  await fillPlaceholder(page, '审批意见', '同意采购', { within: '.el-drawer' })
  await click(page, '.el-drawer', '通过')
  await waitUntil(() => mock.calls('PUT', '/bpm/task/approve').length === 1, { label: '通过请求' })
  assert.deepEqual(mock.last('PUT', '/bpm/task/approve').body, { id: 'r1', reason: '同意采购' })
  await waitUntil(async () => !(await isVisible(page, '.el-drawer')), { label: '通过后抽屉关闭' })
  await waitUntil(() => mock.calls('GET', '/bpm/task/todo-page').length >= 2, { label: '通过后重拉待办' })
  assert.ok(await hasText(page, null, '采购申请 #r1'), '刷新后的待办仍在')

  // 驳回：第一次失败保留抽屉与原因，重试后同体成功
  await click(page, null, '采购申请 #r1')
  await waitVisible(page, '.el-drawer', { includes: '流程记录' })
  await fillPlaceholder(page, '审批意见', '预算不足', { within: '.el-drawer' })
  await click(page, '.el-drawer', '驳回')
  await waitUntil(() => mock.calls('PUT', '/bpm/task/reject').length === 1, { label: '第一次驳回请求' })
  await waitUntil(() => hasText(page, '.el-drawer', '没有驳回权限'), { label: '驳回失败提示' })
  assert.ok(await isVisible(page, '.el-drawer'), '失败后抽屉不关闭')
  await click(page, '.el-drawer', '驳回')
  await waitUntil(() => mock.calls('PUT', '/bpm/task/reject').length === 2, { label: '重试驳回请求' })
  const rejects = mock.calls('PUT', '/bpm/task/reject')
  assert.deepEqual(rejects[0].body, { id: 'r1', reason: '预算不足' })
  assert.deepEqual(rejects[1].body, rejects[0].body)
  await waitUntil(async () => !(await isVisible(page, '.el-drawer')), { label: '驳回后抽屉关闭' })
  assertNoPageErrors(page)
})

test('09 审批：无权限/非本人不显示审批按钮；抄送只读；关联流程与业务深链', async () => {
  const { mock, page } = h
  registerApprovalHistory(mock)
  let otherAssignee = false
  mock.on('GET', '/bpm/task/todo-page', (req) => {
    if (req.query.processDefinitionKey === 'foray_procurement') return { data: { list: [], total: 0 } }
    if (otherAssignee) {
      return { data: { list: [{ ...taskProc, assigneeUser: { id: 8, nickname: '王五' } }], total: 1 } }
    }
    return { data: { list: [taskProc, taskAtt], total: 2 } }
  })
  mock.on('GET', '/bpm/process-instance/copy/page', () => ({
    data: {
      list: [
        {
          id: 'c1',
          taskId: 't-9',
          processInstanceId: 'pi-9',
          name: '抄送查看',
          processInstance: {
            name: '公告审批',
            businessKey: 'N-1',
            processDefinitionKey: 'system_notice',
          },
          assigneeUser: { id: 8, nickname: '王五' },
        },
      ],
      total: 1,
    },
  }))

  // 1) 无 bpm:task:update：抽屉里只有记录，没有审批输入与按钮
  await openAs(page, '/approvals')
  await waitUntil(async () => (await page.count('article')) === 2, { label: '两条待办' })
  await click(page, null, '采购申请 #r1')
  await waitVisible(page, '.el-drawer', { includes: '流程记录' })
  await waitUntil(() => hasText(page, '.el-drawer', '初审 · 王五'), { label: '流程记录' })
  assert.ok(!(await hasAction(page, '.el-drawer', '通过')), '无权限不显示通过')
  assert.ok(!(await hasAction(page, '.el-drawer', '驳回')), '无权限不显示驳回')
  assert.equal(await page.count('.el-drawer textarea'), 0, '无权限不显示审批意见输入框')
  assert.ok(await hasAction(page, '.el-drawer', '采购详情'), '采购单给出详情入口')

  // 2) 任务指派给他人（assigneeUser.id 不是当前用户）也不显示审批按钮
  otherAssignee = true
  await openAs(page, '/approvals', { permissions: ['bpm:task:update', 'bpm:process-instance:query'] })
  await waitUntil(async () => (await page.count('article')) === 1, { label: '一条待办' })
  await click(page, null, '采购申请 #r1')
  await waitVisible(page, '.el-drawer', { includes: '流程记录' })
  assert.ok(!(await hasAction(page, '.el-drawer', '通过')), '非本人任务不显示通过')
  assert.ok(!(await hasAction(page, '.el-drawer', '驳回')), '非本人任务不显示驳回')

  // 3) 深链 ?processInstanceId=：页面顶部「关联流程」+ 拉取流程任务
  await page.goto('/approvals?processInstanceId=pi-9')
  await page.waitSettled()
  await waitUntil(() => hasText(page, null, '关联流程'), { label: '关联流程标题' })
  await waitUntil(() => hasText(page, null, '初审 · 王五'), { label: '关联流程记录' })
  assert.ok(
    mock
      .calls('GET', '/bpm/task/list-by-process-instance-id')
      .some((call) => call.query.processInstanceId === 'pi-9'),
  )

  // 4) 抄送箱：只读查看，没有审批动作
  await page.goto('/approvals?box=copy')
  await page.waitSettled()
  await waitUntil(async () => (await page.count('article')) === 1, { label: '抄送一条' })
  assert.ok(mock.calls('GET', '/bpm/process-instance/copy/page').length >= 1)
  await click(page, null, '公告审批 #c1')
  await waitVisible(page, '.el-drawer', { includes: '流程记录' })
  await waitUntil(() => hasText(page, '.el-drawer', '初审 · 王五'), { label: '抄送流程记录' })
  assert.ok(!(await hasAction(page, '.el-drawer', '通过')), '抄送无通过')
  assert.ok(!(await hasAction(page, '.el-drawer', '驳回')), '抄送无驳回')
  assert.ok(!(await hasText(page, '.el-drawer', '办理')), '抄送不出现办理按钮')

  // 5) 假勤详情深链 → /requests?id=31
  otherAssignee = false
  mock.on('GET', '/foray/attendance/request/my-page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/attendance/request/get', () => ({
    data: {
      id: 31,
      userId: 7,
      type: 'CORRECTION',
      status: 'PENDING',
      reason: '忘记打卡',
      punchTime: '2026-12-16 09:00:00',
      punchType: 1,
      currentHandlerId: 8,
    },
  }))
  await page.goto('/approvals')
  await page.waitSettled()
  await waitUntil(async () => (await page.count('article')) === 2, { label: '两条待办' })
  await click(page, null, '假勤申请 #r2')
  await waitVisible(page, '.el-drawer', { includes: '流程记录' })
  await click(page, '.el-drawer', '假勤详情')
  await page.waitFor(`location.pathname === '/requests' && location.search.includes('id=31')`, {
    label: '/requests?id=31',
  })
  await waitVisible(page, '.el-drawer', { includes: '申请详情' })
  await waitUntil(() => hasText(page, '.el-drawer', '当前处理人 #8'), { label: '申请详情内容' })

  // 6) 采购详情深链 → /procurement?id=55（随后 query 被摘掉），并拉取单据详情
  mock.on('GET', '/foray/procurement/application/page', () => ({
    data: {
      list: [
        {
          id: 55,
          applicationNo: 'PO-001',
          totalAmount: 0,
          businessStatus: 1,
          createTime: '2026-12-19 10:00:00',
        },
      ],
      total: 1,
    },
  }))
  mock.on('GET', '/foray/procurement/application/statistics', () => ({
    data: { totalCount: 1, inFlightCount: 1, approvedCount: 0, approvedAmount: 0, statusCounts: [] },
  }))
  mock.on('GET', '/foray/procurement/application/get', () => ({
    data: {
      id: 55,
      applicationNo: 'PO-001',
      season: '2026',
      category1: '',
      businessStatus: 1,
      totalAmount: 0,
      items: [],
      invoices: [],
      createTime: '2026-12-19 10:00:00',
      startUserId: 7,
      remark: '',
    },
  }))
  mock.on('GET', '/system/user/simple-list', () => ({
    data: [{ id: 7, nickname: '陈小北' }],
  }))
  await page.goto('/approvals')
  await page.waitSettled()
  await waitUntil(async () => (await page.count('article')) === 2, { label: '两条待办' })
  await click(page, null, '采购申请 #r1')
  await waitVisible(page, '.el-drawer', { includes: '流程记录' })
  await click(page, '.el-drawer', '采购详情')
  await page.waitFor(`location.pathname === '/procurement'`, { label: '跳转采购页' })
  await waitUntil(() => hasText(page, null, 'PO-001'), { label: '采购单展示' })
  const detailCall = mock
    .calls('GET', '/foray/procurement/application/get')
    .find((call) => call.query.id === '55')
  assert.ok(detailCall, '按 id=55 拉取采购单详情')
  assertNoPageErrors(page)
})

/* ───────────────────────── 10 公告（阅读 / 确认 / 附件 / 发布者管理） ───────────────────────── */

function registerNoticeRoutes(mock, options = {}) {
  const { manage = false } = options
  const state = {
    read: { 11: false, 12: false },
    confirmed: { 11: false, 12: false },
    archived: { 11: false },
    deleted: { 13: false },
    fail12: true,
  }
  const notice11 = () => ({
    id: 11,
    title: '重要通知',
    content: '请确认\n第二行',
    important: true,
    pinned: true,
    status: 0,
    archived: state.archived[11],
    read: state.read[11],
    confirmed: state.confirmed[11],
    attachments: [{ id: 3, name: '说明.txt' }],
    canViewReceipts: manage,
    publishAt: '2026-12-19 09:00:00',
    createTime: '2026-12-19 09:00:00',
    fileIds: [],
  })
  const notice12 = () => ({
    id: 12,
    title: '普通通知',
    content: '普通内容',
    important: false,
    read: state.read[12],
    confirmed: false,
    attachments: [],
    canViewReceipts: false,
    createTime: '2026-12-19 09:10:00',
  })
  const notice13 = () => ({
    id: 13,
    title: '草稿公告',
    content: '草稿内容',
    important: false,
    status: 1,
    archived: false,
    read: false,
    confirmed: false,
    attachments: [],
    canViewReceipts: false,
    createTime: '2026-12-19 09:20:00',
  })

  mock.on('GET', '/system/notice/my-page', () => ({
    data: {
      list: [
        {
          id: 11,
          title: '重要通知',
          important: true,
          pinned: true,
          read: state.read[11],
          confirmed: state.confirmed[11],
          publishAt: '2026-12-19 09:00:00',
          createTime: '2026-12-19 09:00:00',
        },
        {
          id: 12,
          title: '普通通知',
          important: false,
          read: state.read[12],
          confirmed: false,
          publishAt: '2026-12-19 09:10:00',
          createTime: '2026-12-19 09:10:00',
        },
      ],
      total: 2,
    },
  }))
  mock.on('GET', '/system/notice/page', () => ({
    data: {
      list: state.deleted[13] ? [notice11()] : [notice11(), notice13()],
      total: state.deleted[13] ? 1 : 2,
    },
  }))
  const getHandler = (req) => {
    const id = String(req.query.id)
    if (id === '11') return { data: notice11() }
    if (id === '12') {
      if (state.fail12) {
        state.fail12 = false
        return { error: { code: 404, msg: '公告不存在或无权限' } }
      }
      return { data: notice12() }
    }
    if (id === '13') return { data: notice13() }
    return { error: { code: 404, msg: '公告不存在或无权限' } }
  }
  mock.on('GET', '/system/notice/my-get', getHandler)
  mock.on('GET', '/system/notice/get', getHandler)
  mock.on('POST', '/system/notice/read', (req) => {
    state.read[req.body.id] = true
    return { data: true }
  })
  mock.on('POST', '/system/notice/confirm', (req) => {
    state.confirmed[req.body.id] = true
    return { data: true }
  })
  mock.on('GET', '/system/notice/download', () => ({
    raw: '附件内容',
    contentType: 'text/plain; charset=utf-8',
  }))
  mock.on('GET', '/system/notice/receipt-page', () => ({
    data: {
      list: [
        {
          id: 1,
          userId: 8,
          nickname: '王五',
          readTime: '2026-12-19 10:00:00',
          confirmTime: '2026-12-19 10:05:00',
        },
      ],
      total: 1,
    },
  }))
  mock.on('POST', '/system/notice/archive', (req) => {
    state.archived[req.body.id] = true
    return { data: true }
  })
  mock.on('DELETE', '/system/notice/delete', (req) => {
    state.deleted[req.query.id] = true
    return { data: true }
  })
  mock.on('PUT', '/system/notice/update', () => ({ data: true }))
  mock.on('POST', '/system/notice/create', () => ({ data: 99 }))
  mock.on('POST', '/system/notice/upload', () => ({ data: { id: 3 } }))
  return { state, manage }
}

test('10 公告（队员）：打开自动已读但仍需显式确认；附件下载；管理员入口不显示', async () => {
  const { mock, page } = h
  registerNoticeRoutes(mock)
  await openAs(page, '/notices')

  await waitUntil(async () => (await page.count('article')) === 2, { label: '我的公告两条' })
  assert.ok(await hasText(page, null, '未读'), '未读标态')
  assert.ok(!(await hasAction(page, null, '公告管理')), '普通队员无公告管理入口')
  assert.ok(!(await hasAction(page, null, '新建公告')), '普通队员无新建入口')

  // 打开公告：只自动记已读，不自动确认
  await click(page, null, '重要通知')
  await page.waitFor(`location.search.includes('id=11')`, { label: '公告 id=11 深链' })
  await waitVisible(page, '.el-drawer', { includes: '公告详情' })
  await waitUntil(() => hasText(page, '.el-drawer', '请确认'), { label: '公告正文' })
  await waitUntil(() => mock.calls('POST', '/system/notice/read').length === 1, { label: '阅读上报' })
  assert.deepEqual(mock.last('POST', '/system/notice/read').body, { id: 11 })
  assert.equal(mock.calls('POST', '/system/notice/confirm').length, 0, '打开不等于确认')
  assert.ok(await hasAction(page, '.el-drawer', '确认已阅'), '重要公告需要显式确认')
  assert.ok(!(await hasAction(page, '.el-drawer', '公告管理')))
  assert.ok(!(await hasAction(page, '.el-drawer', '实名回执')), '队员看不到实名回执')
  assert.ok(!(await hasAction(page, '.el-drawer', '归档')), '队员不能归档')

  // 附件下载：GET /system/notice/download?noticeId=11&fileId=3
  await click(page, '.el-drawer', '说明.txt')
  await waitUntil(() => mock.calls('GET', '/system/notice/download').length === 1, { label: '附件下载' })
  const download = mock.last('GET', '/system/notice/download')
  assert.equal(download.query.noticeId, '11')
  assert.equal(download.query.fileId, '3')
  await waitUntil(async () => !(await hasText(page, '.el-drawer', '附件不可用或无权限')), { label: '无下载错误' })

  // 显式确认：POST confirm {id:11}；成功后按钮变已确认且不再重复已读
  await click(page, '.el-drawer', '确认已阅')
  await waitUntil(() => mock.calls('POST', '/system/notice/confirm').length === 1, { label: '确认请求' })
  assert.deepEqual(mock.last('POST', '/system/notice/confirm').body, { id: 11 })
  await waitUntil(() => hasAction(page, '.el-drawer', '已确认'), { label: '已确认按钮' })
  await waitUntil(
    () => page.eval(`!!Array.from(document.querySelectorAll('.el-drawer button')).find((b) => b.textContent.replace(/\\s+/g, ' ').trim() === '已确认')?.disabled`),
    { label: '已确认按钮禁用' },
  )
  assert.equal(mock.calls('POST', '/system/notice/read').length, 1, '确认后不重复已读')
  assert.equal(mock.calls('POST', '/system/notice/confirm').length, 1, '确认只提交一次')
  assert.ok(mock.calls('GET', '/system/notice/my-get').length >= 2, '确认后重新拉取最新公告')
  assertNoPageErrors(page)
})

test('10 公告：不可见/无权限时隐藏存在性并可重试；普通公告无确认按钮', async () => {
  const { mock, page } = h
  registerNoticeRoutes(mock)
  await openAs(page, '/notices?id=12')

  // 第一次 my-get 返回 NOT_FOUND：抽屉内显示「公告不存在或无权限 · 重试」，不渲染标题，不上报已读
  await waitUntil(() => hasText(page, '.el-drawer', '公告不存在或无权限 · 重试'), {
    label: '不可见提示',
  })
  assert.ok(!(await hasText(page, '.el-drawer', '普通通知')), '错误时不显示标题')
  assert.equal(mock.calls('POST', '/system/notice/read').length, 0, '取不到公告不上报已读')
  assert.equal(await page.count('.el-drawer h2'), 0)

  // 重试成功 → 展示正文并自动已读；非重要公告不出现确认按钮
  await click(page, '.el-drawer', '公告不存在或无权限 · 重试')
  await waitUntil(() => hasText(page, '.el-drawer', '普通内容'), { label: '重试后正文' })
  await waitUntil(() => mock.calls('POST', '/system/notice/read').length === 1, { label: '重试后已读' })
  assert.equal(mock.last('POST', '/system/notice/read').body.id, 12)
  assert.ok(!(await hasAction(page, '.el-drawer', '确认已阅')), '普通公告不要求确认')
  assert.ok(!(await hasAction(page, '.el-drawer', '已确认')), '普通公告无确认态')
  assert.ok(mock.calls('GET', '/system/notice/my-get').length >= 2, '重试重新拉取')
  assertNoPageErrors(page)
})

test('10 公告（发布者）：管理列表只读最新、实名回执、归档与删除草稿、编辑更新', async () => {
  const { mock, page } = h
  registerNoticeRoutes(mock, { manage: true })
  await openAs(page, '/notices', {
    permissions: ['system:notice:query', 'system:notice:create', 'system:notice:update', 'system:notice:delete'],
  })

  await waitUntil(() => hasAction(page, null, '公告管理'), { label: '管理入口' })
  assert.ok(await hasAction(page, null, '新建公告'))
  await click(page, null, '公告管理')
  await waitUntil(() => hasText(page, null, '已发布/定时'), { label: '管理列表状态' })
  assert.ok(mock.calls('GET', '/system/notice/page').length >= 1)
  assert.ok(await hasText(page, null, '草稿'), '草稿状态显示')

  // 打开管理详情：走 /get，不上报已读
  await click(page, null, '重要通知')
  await waitVisible(page, '.el-drawer', { includes: '公告详情' })
  await waitUntil(async () => (await hasText(page, '.el-drawer', '已发布/定时')) || (await hasText(page, '.el-drawer', '请确认')), { label: '管理详情' })
  assert.equal(mock.calls('POST', '/system/notice/read').length, 0, '发布者查看不上报已读')
  assert.ok(
    mock.calls('GET', '/system/notice/get').some((call) => call.query.id === '11'),
    '管理详情走 get 而不是 my-get',
  )

  // 实名回执：receipt-page?noticeId=11&pageNo=1&pageSize=10
  await click(page, '.el-drawer', '实名回执')
  await waitUntil(() => hasText(page, '.el-drawer', '王五 #8'), { label: '实名回执行' })
  const receipt = mock.last('GET', '/system/notice/receipt-page')
  assert.equal(receipt.query.noticeId, '11')
  assert.equal(receipt.query.pageNo, '1')
  assert.equal(receipt.query.pageSize, '10')
  assert.ok(await hasText(page, '.el-drawer', '2026-12-19T10:00:00'), '阅读时间')

  // 编辑：PUT /system/notice/update（回填原字段，正文修改）
  await click(page, '.el-drawer', '编辑')
  await waitVisible(page, '.el-dialog', { includes: '公告编辑' })
  await fillByLabel(page, '正文', '修改后的正文', { within: '.el-dialog' })
  await click(page, '.el-dialog', '发布')
  await waitUntil(() => mock.calls('PUT', '/system/notice/update').length === 1, { label: '更新请求' })
  assert.deepEqual(mock.last('PUT', '/system/notice/update').body, {
    id: 11,
    title: '重要通知',
    content: '修改后的正文',
    type: 2,
    important: true,
    pinned: true,
    publishAt: '2026-12-19 09:00:00',
    fileIds: [],
    status: 0,
  })
  await waitUntil(async () => !(await isVisible(page, '.el-dialog')), { label: '更新后弹窗关闭' })
  await page.waitFor(`location.search === ''`, { label: '更新后清空 query' })
  await waitUntil(async () => !(await isVisible(page, '.el-drawer')), { label: '更新后抽屉关闭' })

  // 归档：二次确认 → POST archive {id:11} → 关闭抽屉并从地址栏移除 id
  await waitUntil(() => hasText(page, null, '重要通知'), { label: '列表回到重要通知' })
  await click(page, null, '重要通知')
  await waitVisible(page, '.el-drawer', { includes: '公告详情' })
  await waitUntil(() => hasAction(page, '.el-drawer', '归档'), { label: '归档按钮' })
  await click(page, '.el-drawer', '归档')
  await answerPopconfirm(page)
  await waitUntil(() => mock.calls('POST', '/system/notice/archive').length === 1, { label: '归档请求' })
  assert.deepEqual(mock.last('POST', '/system/notice/archive').body, { id: 11 })
  await page.waitFor(`location.search === ''`, { label: '归档后清空 query' })
  await waitUntil(async () => !(await isVisible(page, '.el-drawer')), { label: '归档后抽屉关闭' })

  // 删除草稿：Popconfirm → DELETE /system/notice/delete?id=13（query 参数）
  await waitUntil(() => hasText(page, null, '草稿公告'), { label: '草稿行' })
  await click(page, null, '草稿公告')
  await waitVisible(page, '.el-drawer', { includes: '公告详情' })
  await waitUntil(() => hasAction(page, '.el-drawer', '删除草稿'), { label: '删除草稿按钮' })
  await click(page, '.el-drawer', '删除草稿')
  await answerPopconfirm(page)
  await waitUntil(() => mock.calls('DELETE', '/system/notice/delete').length === 1, { label: '删除请求' })
  assert.equal(mock.last('DELETE', '/system/notice/delete').query.id, '13')
  assert.equal(mock.last('DELETE', '/system/notice/delete').body, undefined)
  await waitUntil(async () => !(await isVisible(page, '.el-drawer')), { label: '删除后抽屉关闭' })
  assertNoPageErrors(page)
})

test('10 公告（发布者）：新建含重要确认、附件上传与发布请求', async () => {
  const { mock, page } = h
  registerNoticeRoutes(mock)
  await openAs(page, '/notices', {
    permissions: ['system:notice:query', 'system:notice:create', 'system:notice:update', 'system:notice:delete'],
  })

  await waitUntil(() => hasAction(page, null, '新建公告'), { label: '新建按钮' })
  await click(page, null, '新建公告')
  await waitVisible(page, '.el-dialog', { includes: '公告编辑' })
  await fillByLabel(page, '标题', '新公告', { within: '.el-dialog' })
  await fillByLabel(page, '正文', '新公告正文', { within: '.el-dialog' })
  await checkByText(page, '重要 · 需要确认', { within: '.el-dialog' })
  assert.ok(await hasAction(page, '.el-dialog', '发布'))
  assert.ok(await hasAction(page, '.el-dialog', '存草稿'))

  // 附件：选择文件后 POST multipart，返回 {id:3} → 标签「附件 #3」
  await attachFile(page, '.el-dialog input[type=file]', '说明.txt', '附件内容')
  await waitUntil(() => mock.calls('POST', '/system/notice/upload').length === 1, { label: '附件上传' })
  assert.match(String(mock.last('POST', '/system/notice/upload').body), /filename="说明\.txt"/)
  await waitUntil(() => hasText(page, '.el-dialog', '附件 #3'), { label: '附件标签' })

  // 发布：POST create，带重要=true、附件 fileIds=[3]，无发布时间=null
  await click(page, '.el-dialog', '发布')
  await waitUntil(() => mock.calls('POST', '/system/notice/create').length === 1, { label: '发布请求' })
  assert.deepEqual(mock.last('POST', '/system/notice/create').body, {
    title: '新公告',
    content: '新公告正文',
    type: 2,
    important: true,
    pinned: false,
    publishAt: null,
    fileIds: [3],
    status: 0,
  })
  await waitUntil(async () => !(await isVisible(page, '.el-dialog')), { label: '发布后弹窗关闭' })
  assert.ok(mock.calls('GET', '/system/notice/my-page').length >= 2, '发布后刷新列表')
  assertNoPageErrors(page)
})


/* ───────────────────────── 11a 假勤申请（提交 / 撤回 / 重提 / 权限） ───────────────────────── */

test('11a 申请：补卡预填与校验、失败重试同 requestKey、提交后深链、撤回后重拉', async () => {
  const { mock, page } = h
  const requests = new Map()
  mock.on('GET', '/foray/attendance/request/my-page', () => ({
    data: { list: Array.from(requests.values()), total: requests.size },
  }))
  mock.on('GET', '/foray/attendance/request/get', (req) => {
    const row = requests.get(Number(req.query.id))
    if (!row) return { error: { code: 404, msg: '申请不存在或无权限' } }
    return { data: row }
  })
  let submitAttempt = 0
  mock.on('POST', '/foray/attendance/request/submit', () => {
    submitAttempt += 1
    if (submitAttempt === 1) return { error: { code: 500, msg: '提交服务暂时不可用' } }
    requests.set(43, {
      id: 43,
      userId: 7,
      type: 'CORRECTION',
      status: 'PENDING',
      reason: '忘记打卡',
      punchTime: `${TODAY} 09:00:00`,
      punchType: 1,
      currentHandlerId: 8,
    })
    return { data: 43 }
  })
  mock.on('POST', '/foray/attendance/request/withdraw', (req) => {
    const row = requests.get(req.body.id)
    if (row) row.status = 'WITHDRAWN'
    return { data: true }
  })

  // ?date= 打开补卡弹窗并预填打卡时间；周起点保留在地址栏
  await openAs(page, `/requests?weekStart=${MONDAY}&date=${TODAY}`)
  await waitVisible(page, '.el-dialog', { includes: '提交申请 · 审批通过才生效' })
  await waitUntil(
    () =>
      page.eval(
        `(() => { const d = ${'document.querySelectorAll'}.call(document, '.el-dialog'); const el = Array.from(d).filter((n) => n.offsetParent !== null).pop(); const i = el && Array.from(el.querySelectorAll('.el-form-item')).find((n) => n.innerText.includes('打卡时间'))?.querySelector('input'); return i?.value === ${JSON.stringify(`${TODAY} 09:00:00`)}; })()`,
      ),
    { label: '补卡时间预填' },
  )

  // 缺原因：前端拦截，不请求
  await click(page, '.el-dialog', '提交申请')
  await waitUntil(() => hasText(page, '.el-dialog', '请输入原因'), { label: '缺原因提示' })
  assert.equal(mock.calls('POST', '/foray/attendance/request/submit').length, 0)

  // 填原因提交：第一次 500 失败，弹窗保留并提示
  await fillPlaceholder(page, '申请原因', '忘记打卡', { within: '.el-dialog' })
  await click(page, '.el-dialog', '提交申请')
  await waitUntil(() => mock.calls('POST', '/foray/attendance/request/submit').length === 1, { label: '第一次提交' })
  await waitUntil(() => hasText(page, '.el-dialog', '提交服务暂时不可用'), { label: '提交失败提示' })
  assert.ok(await isVisible(page, '.el-dialog'), '失败后弹窗不关闭')

  // 重试成功：两次 requestKey 相同；成功后弹窗关闭、地址栏得到 id、打开详情
  await click(page, '.el-dialog', '提交申请')
  await waitUntil(() => mock.calls('POST', '/foray/attendance/request/submit').length === 2, { label: '重试提交' })
  const submits = mock.calls('POST', '/foray/attendance/request/submit')
  for (const call of submits) {
    assert.equal(call.body.type, 'CORRECTION')
    assert.equal(call.body.reason, '忘记打卡')
    assert.equal(call.body.punchTime, `${TODAY} 09:00:00`)
    assert.equal(call.body.punchType, 1)
    assert.match(call.body.requestKey, /^[0-9a-f-]{36}$/i)
    assert.equal(call.body.punchId, undefined)
    assert.equal(call.body.originalId, undefined)
  }
  assert.equal(submits[0].body.requestKey, submits[1].body.requestKey, '重试沿用同一 requestKey')
  await waitUntil(async () => !(await isVisible(page, '.el-dialog')), { label: '成功后弹窗关闭' })
  await page.waitFor(`location.search.includes('id=43') && location.search.includes('weekStart=${MONDAY}') && !location.search.includes('date=')`, { label: '提交后深链' })
  await waitVisible(page, '.el-drawer', { includes: '申请详情' })
  await waitUntil(() => hasText(page, '.el-drawer', `补卡 ${TODAY}T09:00:00 签到`), { label: '详情标题' })
  assert.ok(await hasText(page, '.el-drawer', '审批中 · 忘记打卡'))
  assert.ok(await hasText(page, '.el-drawer', '当前处理人 #8'))
  assert.ok(await hasAction(page, '.el-drawer', '撤回'), '本人待审批可撤回')

  // 撤回：POST {id:43}，详情与列表都重拉
  const listBefore = mock.calls('GET', '/foray/attendance/request/my-page').length
  await click(page, '.el-drawer', '撤回')
  await waitUntil(() => mock.calls('POST', '/foray/attendance/request/withdraw').length === 1, { label: '撤回请求' })
  assert.deepEqual(mock.last('POST', '/foray/attendance/request/withdraw').body, { id: 43 })
  await waitUntil(() => hasText(page, '.el-drawer', '已撤回 · 忘记打卡'), { label: '撤回后状态' })
  assert.ok(!(await hasAction(page, '.el-drawer', '撤回')), '已撤回后不再显示撤回')
  await waitUntil(
    () => mock.calls('GET', '/foray/attendance/request/my-page').length > listBefore,
    { label: '撤回后刷新列表' },
  )
  assertNoPageErrors(page)
})

test('11a 申请：请假校验、驳回修改重提带 originalId、非本人无操作、不可见隐藏存在性', async () => {
  const { mock, page } = h
  const entries = {
    51: {
      id: 51,
      userId: 7,
      type: 'LEAVE',
      status: 'REJECTED',
      reason: '年假',
      startTime: '2026-12-18 09:00:00',
      endTime: '2026-12-18 18:00:00',
    },
    52: {
      id: 52,
      userId: 7,
      type: 'LEAVE',
      status: 'PENDING',
      reason: '年假（调整）',
      startTime: '2026-12-18 09:00:00',
      endTime: '2026-12-18 18:00:00',
      originalId: 51,
      currentHandlerId: 8,
    },
    53: {
      id: 53,
      userId: 8,
      type: 'CORRECTION',
      status: 'PENDING',
      reason: '别人补卡',
      punchTime: '2026-12-17 09:00:00',
      punchType: 1,
    },
  }
  mock.on('GET', '/foray/attendance/request/my-page', () => ({
    data: { list: [entries[51], entries[53]], total: 2 },
  }))
  mock.on('GET', '/foray/attendance/request/get', (req) => {
    const row = entries[Number(req.query.id)]
    if (!row) return { error: { code: 404, msg: '申请不存在或无权限' } }
    return { data: row }
  })
  mock.on('POST', '/foray/attendance/request/submit', () => ({ data: 52 }))

  await openAs(page, `/requests?weekStart=${MONDAY}`)
  await waitUntil(async () => (await page.count('article')) === 2, { label: '两条申请' })

  // 本人已驳回：可「修改重提」，无「撤回」
  await click(page, null, '#51', { includes: true })
  await waitVisible(page, '.el-drawer', { includes: '申请详情' })
  await waitUntil(() => hasText(page, '.el-drawer', '已驳回 · 年假'), { label: '驳回详情' })
  assert.ok(await hasAction(page, '.el-drawer', '修改重提'))
  assert.ok(!(await hasAction(page, '.el-drawer', '撤回')), '已驳回不能撤回')

  // 修改重提：回填原字段，originalId=51，提交后打开新单 52
  await click(page, '.el-drawer', '修改重提')
  await waitVisible(page, '.el-dialog', { includes: '提交申请 · 审批通过才生效' })
  await waitUntil(
    () =>
      page.eval(
        `(() => { const d = Array.from(document.querySelectorAll('.el-dialog')).filter((n) => n.offsetParent !== null).pop(); if (!d) return false; const items = Array.from(d.querySelectorAll('.el-form-item')); const val = (label) => items.find((n) => n.querySelector('.el-form-item__label')?.textContent.trim() === label)?.querySelector('input')?.value; return val('开始') === '2026-12-18 09:00:00' && val('结束') === '2026-12-18 18:00:00' && d.querySelector('textarea')?.value === '年假'; })()`,
      ),
    { label: '重提回填原字段' },
  )
  await fillPlaceholder(page, '申请原因', '年假（调整）', { within: '.el-dialog' })
  await click(page, '.el-dialog', '提交申请')
  await waitUntil(() => mock.calls('POST', '/foray/attendance/request/submit').length === 1, { label: '重提请求' })
  const resubmit = mock.last('POST', '/foray/attendance/request/submit')
  assert.equal(resubmit.body.originalId, 51)
  assert.equal(resubmit.body.type, 'LEAVE')
  assert.equal(resubmit.body.reason, '年假（调整）')
  assert.equal(resubmit.body.startTime, '2026-12-18 09:00:00')
  assert.equal(resubmit.body.endTime, '2026-12-18 18:00:00')
  assert.match(resubmit.body.requestKey, /^[0-9a-f-]{36}$/i)
  await waitUntil(async () => !(await isVisible(page, '.el-dialog')), { label: '重提后弹窗关闭' })
  await page.waitFor(`location.search.includes('id=52')`, { label: '重提后深链 id=52' })
  await waitUntil(() => hasText(page, '.el-drawer', '审批中 · 年假（调整）'), { label: '新单详情' })
  assert.ok(await hasText(page, '.el-drawer', '原申请 #51'))
  assert.ok(await hasAction(page, '.el-drawer', '撤回'), '新单可撤回')

  // 别人（userId=8）的待审批单：不显示撤回/修改重提
  await page.goto(`/requests?weekStart=${MONDAY}&id=53`)
  await page.waitSettled()
  await waitVisible(page, '.el-drawer', { includes: '申请详情' })
  await waitUntil(() => hasText(page, '.el-drawer', '审批中 · 别人补卡'), { label: '他人申请详情' })
  assert.ok(!(await hasAction(page, '.el-drawer', '撤回')), '非本人不能撤回')
  assert.ok(!(await hasAction(page, '.el-drawer', '修改重提')), '非本人不能重提')

  // 不可见：get 404 → 只显示错误与重试，不渲染标题/摘要/操作
  await page.goto(`/requests?id=999&weekStart=${MONDAY}`)
  await page.waitSettled()
  await waitUntil(() => hasText(page, '.el-drawer', '申请不存在或无权限 · 重试'), { label: '不可见提示' })
  assert.equal(await page.count('.el-drawer h2'), 0, '不可见不渲染标题')
  assert.ok(!(await hasAction(page, '.el-drawer', '撤回')))
  assert.ok(!(await hasAction(page, '.el-drawer', '修改重提')))

  // 新建请假：缺时间 / 结束早于开始都拦截；补齐后成功提交
  await page.goto(`/requests?weekStart=${MONDAY}`)
  await page.waitSettled()
  await click(page, null, '申请请假')
  await waitVisible(page, '.el-dialog', { includes: '提交申请 · 审批通过才生效' })
  await fillPlaceholder(page, '申请原因', '事假', { within: '.el-dialog' })
  await click(page, '.el-dialog', '提交申请')
  await waitUntil(() => hasText(page, '.el-dialog', '请检查起止或打卡时间'), { label: '缺时间提示' })
  assert.equal(mock.calls('POST', '/foray/attendance/request/submit').length, 1, '缺时间不提交')
  await fillByLabel(page, '开始', '2026-12-18 09:00:00', { within: '.el-dialog' })
  await fillByLabel(page, '结束', '2026-12-17 18:00:00', { within: '.el-dialog' })
  await click(page, '.el-dialog', '提交申请')
  await waitUntil(() => hasText(page, '.el-dialog', '请检查起止或打卡时间'), { label: '倒挂时间提示' })
  assert.equal(mock.calls('POST', '/foray/attendance/request/submit').length, 1, '结束早于开始不提交')
  await fillByLabel(page, '结束', '2026-12-18 18:00:00', { within: '.el-dialog' })
  await click(page, '.el-dialog', '提交申请')
  await waitUntil(() => mock.calls('POST', '/foray/attendance/request/submit').length === 2, { label: '补齐后提交' })
  const leave = mock.last('POST', '/foray/attendance/request/submit')
  assert.equal(leave.body.type, 'LEAVE')
  assert.equal(leave.body.reason, '事假')
  assert.equal(leave.body.startTime, '2026-12-18 09:00:00')
  assert.equal(leave.body.endTime, '2026-12-18 18:00:00')
  assertNoPageErrors(page)
})

/* ───────────────────────── 11b 考勤周结算（实际 / 有效 / 目标 / 缺口 / 版本） ───────────────────────── */

test('11b 考勤：实际、有效、目标、缺口与达标位；请假折算 20−4−15=1；版本历史', async () => {
  const { mock, page } = h
  const base = {
    userId: 7,
    weekStartDate: MONDAY,
    weekEndDate: WEEK_END,
    requiredMinutesPerWeek: 960,
    baseRequiredMinutes: 1200,
    leaveWorkdays: 1,
    workedMinutes: 900,
    workedHours: 15,
    effectiveMinutes: 900,
    actualMinutes: 900,
    targetMinutes: 960,
    gapMinutes: 60,
    qualified: false,
    metRequired: false,
    settled: true,
    days: [],
    leaveDates: [],
    dutyUserIds: [],
  }
  mock.on('GET', '/foray/attendance/week/my', () => ({ data: base }))
  mock.on('GET', '/foray/attendance/week/versions', () => ({
    data: [
      {
        ...base,
        summaryId: 2,
        calculationVersion: 2,
        settledAt: '2026-12-20 02:00:00',
        settlementSource: 1,
      },
      {
        ...base,
        summaryId: 1,
        calculationVersion: 1,
        settledAt: '2026-12-19 02:00:00',
        settlementSource: 1,
        workedMinutes: 0,
        workedHours: 0,
        effectiveMinutes: 0,
        actualMinutes: 0,
        gapMinutes: 960,
      },
    ],
  }))
  mock.on('GET', '/foray/attendance/punch/my-page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/attendance/duty/list', () => ({ data: [] }))
  mock.on('GET', '/foray/attendance/leave/my-page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/system/user/simple-list', () => ({ data: [{ id: 7, nickname: '陈小北' }] }))

  await openAs(page, `/attendance?weekStart=${MONDAY}`)
  await waitVisible(page, '[data-testid="settlement"]')
  await waitUntil(() => hasText(page, '[data-testid="settlement"]', '实际 15h'), { label: '实际' })
  await waitUntil(() => hasText(page, '[data-testid="settlement"]', '有效 15h'), { label: '有效' })
  await waitUntil(() => hasText(page, '[data-testid="settlement"]', '目标 16h'), { label: '目标' })
  await waitUntil(() => hasText(page, '[data-testid="settlement"]', '缺口 1h'), { label: '缺口' })
  await waitUntil(() => hasText(page, '[data-testid="settlement"]', '未达标'), { label: '达标位' })
  // 20h 档位 − 1 天请假 4h → 目标 16h；15h 实际 → 缺口 1h
  assert.ok(await hasText(page, null, '本周要求 20h（本周请假 1 天，折算为 16h）'), '档位折算说明')
  const versionsQuery = mock.calls('GET', '/foray/attendance/week/versions').map((call) => call.query)
  assert.ok(
    versionsQuery.some((query) => query.weekStart === MONDAY && query.userId === '7'),
    '按本人与周起点查询版本',
  )
  // 周结算历史：最新版本在前，旧版本保留
  await waitUntil(() => hasText(page, null, '版本 2'), { label: '版本 2' })
  await waitUntil(() => hasText(page, null, '版本 1'), { label: '版本 1' })
  assert.ok(await hasText(page, null, '结算于'), '结算时间')
  // 入口保留周起点
  const link = await page.eval(
    `(() => Array.from(document.querySelectorAll('a')).find((a) => a.textContent.trim() === '请假与补卡申请')?.getAttribute('href') || '')()`,
  )
  assert.equal(link, `/requests?weekStart=${MONDAY}`)
  assertNoPageErrors(page)
})

/* ───────────────────────── 15 组织通讯录（入队 / 转组 / 离队 / 交接） ───────────────────────── */

function registerMemberRoutes(mock, { deptFailOnce = false, rows = [] } = {}) {
  let deptFailed = !deptFailOnce
  mock.on('GET', '/system/dept/simple-list', () => {
    if (!deptFailed) {
      deptFailed = true
      return { error: { code: 500, msg: '部门服务不可用' } }
    }
    return {
      data: [
        { id: 10, name: '研发部', parentId: 0 },
        { id: 20, name: '财务部', parentId: 0 },
      ],
    }
  })
  mock.on('GET', '/system/member/page', () => ({ data: { list: rows, total: rows.length } }))
  mock.on('POST', '/system/member/join', () => ({ data: 9 }))
  let transferAttempt = 0
  mock.on('POST', '/system/member/transfer', () => {
    transferAttempt += 1
    if (transferAttempt === 1) return { error: { code: 403, msg: '没有组织管理权限' } }
    return { data: true }
  })
  mock.on('POST', '/system/member/leave', () => ({ data: true }))
  mock.on('POST', '/system/member/handover', () => ({ data: true }))
}

const memberRows = [
  { id: 7, userId: 7, nickname: '陈小北', deptId: 10, deptName: '研发部', mobile: '13800000000', email: 'a@example.com' },
  { id: 5, userId: 5, nickname: '王五', deptId: 20, deptName: '财务部', mobile: '', email: '' },
]

test('15 组织：普通队员只见目录（无管理按钮），部门失败可重试，筛选带 keyword/deptId', async () => {
  const { mock, page } = h
  registerMemberRoutes(mock, { deptFailOnce: true, rows: memberRows })
  await openAs(page, '/members')
  await waitUntil(() => hasText(page, 'article', '王五'), { label: '成员行' })
  await waitUntil(() => hasText(page, null, '#7'), { label: '成员编号' })
  assert.ok(!(await hasAction(page, null, '入队')), '普通队员无入队')
  assert.ok(!(await hasAction(page, null, '交接')), '普通队员无交接')
  assert.ok(!(await hasText(page, 'article', '转组')), '普通队员无转组')
  assert.ok(!(await hasText(page, 'article', '离队')), '普通队员无离队')

  // 部门加载失败：可重试，恢复后下拉可用
  await waitUntil(() => hasAction(page, null, '部门未知 · 重试'), { label: '部门重试按钮' })
  await click(page, null, '部门未知 · 重试')
  await waitUntil(async () => !(await hasAction(page, null, '部门未知 · 重试')), { label: '部门恢复' })

  // 关键词筛选：trim 后作为 keyword 下发；翻页重置
  await fillPlaceholder(page, '搜索成员', ' 王五 ')
  await waitUntil(
    () => mock.calls('GET', '/system/member/page').some((call) => call.query.keyword === '王五'),
    { label: 'keyword 筛选请求' },
  )
  // 部门筛选：deptId 下发
  await chooseOption(page, { kind: 'placeholder', value: '全部授权部门' }, '财务部')
  await waitUntil(
    () => mock.calls('GET', '/system/member/page').some((call) => call.query.deptId === '20' && call.query.keyword === '王五'),
    { label: 'deptId + keyword 筛选请求' },
  )
  assert.ok(!(await hasAction(page, null, '入队')), '筛选后仍无管理入口')
  assertNoPageErrors(page)
})

test('15 组织：管理员入队校验、转组失败重试、离队不传 deptId、交接需任务 ID', async () => {
  const { mock, page } = h
  registerMemberRoutes(mock, { rows: memberRows })
  await openAs(page, '/members', { permissions: ['system:member:manage'] })
  await waitUntil(() => hasAction(page, null, '入队'), { label: '管理入口' })
  assert.ok(await hasAction(page, null, '交接'))
  await waitUntil(() => hasText(page, 'article', '王五'), { label: '成员行' })
  await waitUntil(() => hasText(page, null, '#7'), { label: '成员编号' })

  // 入队：缺目标部门先被拦截，补齐后 POST {userId, deptId, reason}
  await click(page, null, '入队')
  await waitVisible(page, '.el-dialog', { includes: '入队' })
  await fillByLabel(page, '用户 ID', '9', { within: '.el-dialog' })
  await fillPlaceholder(page, '操作原因', '新同事入职', { within: '.el-dialog' })
  await click(page, '.el-dialog', '确认办理')
  await waitUntil(() => hasText(page, '.el-dialog', '请补全交接任务或目标部门'), { label: '缺目标部门提示' })
  assert.equal(mock.calls('POST', '/system/member/join').length, 0)
  await chooseOption(page, { kind: 'label', value: '目标部门' }, '财务部', { within: '.el-dialog' })
  await click(page, '.el-dialog', '确认办理')
  await waitUntil(() => mock.calls('POST', '/system/member/join').length === 1, { label: '入队请求' })
  assert.deepEqual(mock.last('POST', '/system/member/join').body, {
    userId: 9,
    deptId: 20,
    reason: '新同事入职',
  })
  await waitUntil(async () => !(await isVisible(page, '.el-dialog')), { label: '入队后弹窗关闭' })

  // 转组：用户 ID 锁定为行内 userId，失败保留弹窗，重试同体成功
  await waitUntil(() => hasRowAction(page, '王五', '转组'), { label: '王五转组按钮' })
  await clickRowAction(page, '王五', '转组')
  await waitVisible(page, '.el-dialog', { includes: '转组' })
  await waitUntil(
    () => page.eval(`(() => { const d = Array.from(document.querySelectorAll('.el-dialog')).filter((n) => n.offsetParent !== null).pop(); const item = Array.from(d.querySelectorAll('.el-form-item')).find((n) => n.querySelector('.el-form-item__label')?.textContent.includes('用户 ID')); const input = item?.querySelector('input'); return input?.value === '5' && input?.disabled === true; })()`),
    { label: '转组用户 ID 锁定' },
  )
  await fillPlaceholder(page, '操作原因', '组织调整', { within: '.el-dialog' })
  await chooseOption(page, { kind: 'label', value: '目标部门' }, '研发部', { within: '.el-dialog' })
  await click(page, '.el-dialog', '确认办理')
  await waitUntil(() => mock.calls('POST', '/system/member/transfer').length === 1, { label: '第一次转组' })
  await waitUntil(() => hasText(page, '.el-dialog', '没有组织管理权限'), { label: '转组失败提示' })
  assert.ok(await isVisible(page, '.el-dialog'), '失败保留弹窗')
  await click(page, '.el-dialog', '确认办理')
  await waitUntil(() => mock.calls('POST', '/system/member/transfer').length === 2, { label: '重试转组' })
  const transfers = mock.calls('POST', '/system/member/transfer')
  for (const call of transfers) {
    assert.deepEqual(call.body, { userId: 5, deptId: 10, reason: '组织调整' })
  }
  await waitUntil(async () => !(await isVisible(page, '.el-dialog')), { label: '转组后弹窗关闭' })

  // 离队：用户 ID 锁定，不出现目标部门，body 只有 {userId, reason}
  await waitUntil(() => hasRowAction(page, '王五', '离队'), { label: '王五离队按钮' })
  await clickRowAction(page, '王五', '离队')
  await waitVisible(page, '.el-dialog', { includes: '离队' })
  assert.ok(!(await hasText(page, '.el-dialog', '目标部门')), '离队不询问目标部门')
  await fillPlaceholder(page, '操作原因', '离职', { within: '.el-dialog' })
  await click(page, '.el-dialog', '确认办理')
  await waitUntil(() => mock.calls('POST', '/system/member/leave').length === 1, { label: '离队请求' })
  assert.deepEqual(mock.last('POST', '/system/member/leave').body, { userId: 5, reason: '离职' })
  await waitUntil(async () => !(await isVisible(page, '.el-dialog')), { label: '离队后弹窗关闭' })

  // 交接：缺任务 ID 拦截；补齐后 POST {assigneeUserId, taskId, reason}
  await click(page, null, '交接')
  await waitVisible(page, '.el-dialog', { includes: '交接' })
  await fillByLabel(page, '接收人 ID', '12', { within: '.el-dialog' })
  await fillPlaceholder(page, '操作原因', '休假交接', { within: '.el-dialog' })
  await click(page, '.el-dialog', '确认办理')
  await waitUntil(() => hasText(page, '.el-dialog', '请补全交接任务或目标部门'), { label: '缺任务 ID 提示' })
  assert.equal(mock.calls('POST', '/system/member/handover').length, 0)
  await fillByLabel(page, '在途任务 ID', 'task-123', { within: '.el-dialog' })
  await click(page, '.el-dialog', '确认办理')
  await waitUntil(() => mock.calls('POST', '/system/member/handover').length === 1, { label: '交接请求' })
  assert.deepEqual(mock.last('POST', '/system/member/handover').body, {
    assigneeUserId: 12,
    taskId: 'task-123',
    reason: '休假交接',
  })
  await waitUntil(async () => !(await isVisible(page, '.el-dialog')), { label: '交接后弹窗关闭' })
  assertNoPageErrors(page)
})

/* ───────────────────────── 18 站内消息（分类/已读筛选、已读幂等提交、白名单深链） ───────────────────────── */

test('18 消息：分类/已读筛选、标为已读失败重试与状态刷新、白名单深链只对合法字段渲染', async () => {
  const { mock, page } = h
  const messages = [
    { id: 1, category: 'NOTICE', businessType: 'NOTICE', businessId: '5', templateContent: '公告发布', createTime: '2026-12-19 10:00:00', readStatus: false },
    { id: 2, category: 'TODO', businessType: 'REQUEST', businessId: '31', templateContent: '请假审批结果', createTime: '2026-12-19 09:00:00', readStatus: true },
    { id: 3, category: 'REMINDER', businessType: 'PROCESS_INSTANCE', businessId: 'pi-9', templateContent: '流程提醒', createTime: '2026-12-19 08:00:00', readStatus: true },
    { id: 4, category: null, businessType: null, businessId: null, templateContent: '历史消息', createTime: '2026-12-18 08:00:00', readStatus: null },
    { id: 5, category: 'NOTICE', businessType: 'NOTICE', businessId: '../5', templateContent: '不可信深链', createTime: '2026-12-18 07:00:00', readStatus: true },
    { id: 6, category: 'NOTICE', businessType: 'NOTICE', businessId: '0', templateContent: '零编号', createTime: '2026-12-18 06:00:00', readStatus: true },
  ]
  mock.on('GET', '/system/notify-message/my-page', (req) => {
    const category = req.query.category
    const readStatus = req.query.readStatus
    const filtered = messages.filter((m) => {
      if (category && m.category !== category) return false
      if (readStatus === 'true' && m.readStatus !== true) return false
      if (readStatus === 'false' && m.readStatus !== false) return false
      return true
    })
    return { data: { list: filtered.map((m) => ({ ...m })), total: filtered.length } }
  })
  let readAttempt = 0
  mock.on('PUT', '/system/notify-message/update-read', (req) => {
    readAttempt += 1
    if (readAttempt === 1) return { error: { code: 500, msg: '消息服务不可用' } }
    const ids = String(req.query.ids ?? '')
      .split(',')
      .map(Number)
    for (const message of messages) if (ids.includes(message.id)) message.readStatus = true
    return { data: true }
  })

  await openAs(page, '/messages')
  await waitUntil(async () => (await page.count('article')) === 6, { label: '六条消息' })
  assert.ok(await hasText(page, null, '已读不代表已办理或确认'), '已读不等于办结提示')

  // 深链：仅当 businessType/businessId 合法才渲染链接
  const rows = JSON.parse(
    await page.eval(
      `JSON.stringify(Array.from(document.querySelectorAll('article')).map((el) => ({ text: el.innerText, links: Array.from(el.querySelectorAll('a')).map((a) => a.getAttribute('href')) })))`,
    ),
  )
  const linkOf = (needle) => rows.find((row) => row.text.includes(needle))?.links ?? []
  assert.deepEqual(linkOf('公告发布'), ['/notices?id=5'], 'NOTICE 深链')
  assert.deepEqual(linkOf('请假审批结果'), ['/requests?id=31'], 'REQUEST 深链')
  assert.deepEqual(linkOf('流程提醒'), ['/approvals?box=todo&processInstanceId=pi-9'], 'PROCESS_INSTANCE 深链')
  assert.deepEqual(linkOf('历史消息'), [], '空字段不渲染链接')
  assert.deepEqual(linkOf('不可信深链'), [], '非法 id 不渲染链接')
  assert.deepEqual(linkOf('零编号'), [], '0 编号不渲染链接')
  // 历史消息：分类/状态缺失时显示兜底，不冒充
  const historyRow = rows.find((row) => row.text.includes('历史消息'))
  assert.ok(historyRow.text.includes('其他'), '历史分类显示其他')
  assert.ok(historyRow.text.includes('状态未知'), '未知状态显示状态未知')

  // 标为已读：第一次失败提示且按钮仍在；重试成功后才变成已读
  await clickRowAction(page, '公告发布', '标为已读')
  await waitUntil(() => mock.calls('PUT', '/system/notify-message/update-read').length === 1, { label: '第一次已读请求' })
  await waitUntil(() => hasText(page, null, '消息服务不可用'), { label: '已读失败提示' })
  assert.equal(mock.calls('PUT', '/system/notify-message/update-read')[0].query.ids, '1')
  assert.ok(await hasRowAction(page, '公告发布', '标为已读'), '失败后仍可重试')
  await clickRowAction(page, '公告发布', '标为已读')
  await waitUntil(() => mock.calls('PUT', '/system/notify-message/update-read').length === 2, { label: '重试已读' })
  assert.equal(mock.calls('PUT', '/system/notify-message/update-read')[1].query.ids, '1')
  await waitUntil(async () => !(await hasRowAction(page, '公告发布', '标为已读')), { label: '成功后按钮消失' })
  await waitUntil(() => hasText(page, 'article', '已读'), { label: '状态刷新为已读' })

  // 分类筛选：category=REMINDER
  await chooseOption(page, { kind: 'index', index: 0 }, '提醒')
  await waitUntil(
    () => mock.calls('GET', '/system/notify-message/my-page').some((call) => call.query.category === 'REMINDER'),
    { label: '分类筛选请求' },
  )
  await waitUntil(async () => (await page.count('article')) === 1, { label: '提醒一条' })
  assert.ok(await hasText(page, 'article', '流程提醒'))

  // 已读筛选：readStatus=false（提醒是已读 → 0 条）
  await chooseOption(page, { kind: 'index', index: 1 }, '未读')
  await waitUntil(
    () =>
      mock.calls('GET', '/system/notify-message/my-page').some(
        (call) => call.query.category === 'REMINDER' && call.query.readStatus === 'false',
      ),
    { label: '分类+未读筛选请求' },
  )
  await waitUntil(async () => (await page.count('article')) === 0, { label: '提醒未读为空' })
  assert.ok(await hasText(page, null, '暂无记录'), '空态')

  // 切换已读：category=REMINDER & readStatus=true → 流程提醒回来
  await chooseOption(page, { kind: 'index', index: 1 }, '已读')
  await waitUntil(
    () =>
      mock.calls('GET', '/system/notify-message/my-page').some(
        (call) => call.query.category === 'REMINDER' && call.query.readStatus === 'true',
      ),
    { label: '分类+已读筛选请求' },
  )
  await waitUntil(async () => (await page.count('article')) === 1, { label: '已读一条' })
  assert.ok(await hasText(page, 'article', '流程提醒'))

  // 换分类：待办 + 已读 → 请假审批结果
  await chooseOption(page, { kind: 'index', index: 0 }, '待办')
  await waitUntil(
    () =>
      mock.calls('GET', '/system/notify-message/my-page').some(
        (call) => call.query.category === 'TODO' && call.query.readStatus === 'true',
      ),
    { label: '待办+已读筛选请求' },
  )
  await waitUntil(async () => (await page.count('article')) === 1, { label: '待办一条' })
  assert.ok(await hasText(page, 'article', '请假审批结果'))
  assertNoPageErrors(page)
})


/* ───────────────────────── A #17 前端体验（t6）：热力图 / 资金 / 采购 / 主题 / 打印 / 触控 ───────────────────────── */

function shiftDate(iso, days) {
  return new Date(new Date(`${iso}T00:00:00Z`).getTime() + days * 86400000).toISOString().slice(0, 10)
}

function heatmapDay(date, overrides = {}) {
  return {
    date,
    weekday: 1,
    actualMinutes: 120,
    effectiveMinutes: 120,
    effectiveSeconds: 7200,
    level: 2,
    punchCount: 2,
    status: 'PRESENT',
    hasLeave: false,
    hasCorrection: false,
    hasException: false,
    restDay: false,
    settled: false,
    dataSource: 'REALTIME',
    firstCheckInAt: `${date} 09:00:00`,
    lastCheckOutAt: `${date} 11:00:00`,
    realtimeEffectiveSeconds: 7200,
    reconciled: null,
    ...overrides,
  }
}

async function statsText(page) {
  return page.eval(`(document.querySelector('.hm-stats')?.innerText || '').replace(/\\s+/g, ' ')`)
}

function heatmapSummary(overrides = {}) {
  return {
    attendanceDays: 3,
    effectiveSeconds: 28800,
    effectiveMinutes: 480,
    actualMinutes: 500,
    currentStreak: 2,
    currentStreakEndDate: TODAY,
    longestStreak: 5,
    averageDailyMinutes: 160,
    qualifiedWeeks: 1,
    settledWeeks: 1,
    unsettledWeeks: 1,
    unfinishedWeeks: 0,
    leaveDays: 0,
    month: TODAY.slice(0, 7),
    monthAttendanceDays: 2,
    monthEffectiveSeconds: 18000,
    monthEffectiveMinutes: 300,
    ...overrides,
  }
}

function heatmapResp(startDate, endDate, overrides = {}) {
  return {
    startDate,
    endDate,
    today: TODAY,
    timezone: 'Asia/Shanghai',
    userId: 7,
    dataSource: 'REALTIME',
    membership: { status: 'ACTIVE', joinedAt: '2026-01-01', leftAt: null, source: 'AUDIT' },
    dataQuality: { degradedWeeks: [], realtimeDiffDates: [] },
    summary: heatmapSummary(),
    days: [heatmapDay(TODAY, { hasException: true, status: 'EXCEPTION', lastCheckOutAt: null }), heatmapDay(shiftDate(TODAY, -1), { restDay: true, status: 'REST_DAY', effectiveMinutes: 0, effectiveSeconds: 0, level: 0, punchCount: 0, firstCheckInAt: null, lastCheckOutAt: null, actualMinutes: 0 }), heatmapDay(shiftDate(TODAY, -2), { level: 3, effectiveMinutes: 240, effectiveSeconds: 14400 })],
    ...overrides,
  }
}

function registerHeatmapRoutes(mock, handler) {
  mock.on('GET', '/foray/attendance/heatmap/members', () => ({
    data: [{ userId: 7, nickname: '陈小北', deptId: 10, deptName: '研发部', userStatus: 0, self: true }],
  }))
  mock.on('GET', '/foray/attendance/heatmap/my', (req) => {
    const startDate = req.query.startDate || shiftDate(TODAY, -90)
    const endDate = req.query.endDate || TODAY
    return handler ? handler(req, startDate, endDate) : { data: heatmapResp(startDate, endDate) }
  })
  mock.on('GET', '/foray/attendance/day/detail', (req) => ({
    data: {
      ...heatmapDay(req.query.date || TODAY),
      today: TODAY,
      timezone: 'Asia/Shanghai',
      week: {
        weekStartDate: MONDAY,
        weekEndDate: WEEK_END,
        settled: false,
        dataSource: 'REALTIME',
        calculationVersion: null,
        settledAt: null,
      },
      membership: { status: 'ACTIVE', joinedAt: '2026-01-01', leftAt: null, source: 'AUDIT' },
      punches: [],
      sessions: [],
      leaves: [],
      corrections: [],
      exceptions: [],
      exception: null,
    },
  }))
}

function dispatchDataChanged(mock, domain, nonce) {
  return h.page.eval(
    `window.dispatchEvent(new CustomEvent('foray:data-changed', { detail: ${JSON.stringify({ domain, at: Date.now(), reason: 'mutation', source: 'test', nonce })} }))`,
  )
}

test('A17 热力图：365天/本年/指定年/自定义范围、独立日均、未签退与休息日标记、悬停摘要、无障碍', async () => {
  const { mock, page } = h
  registerHeatmapRoutes(mock)
  await openAs(page, '/attendance?view=heatmap')
  await waitUntil(() => hasText(page, null, '日均有效工时'), { label: '独立日均指标' })
  await waitUntil(async () => (await statsText(page)).includes('出勤天数 3 天'), { label: '统计区数据' })
  assert.ok(await hasText(page, null, '2h 40m'), '日均按独立指标显示')
  const firstCall = mock.calls('GET', '/foray/attendance/heatmap/my').at(-1)
  assert.equal(firstCall.query.startDate, shiftDate(TODAY, -90), '默认近 13 周')
  assert.equal(firstCall.query.endDate, TODAY)

  // 未签退独立标记 + 休息日类 + aria 摘要含首签/末签/打卡次数
  const todayCell = `.hgrid button[data-date="${TODAY}"]`
  assert.equal(await page.eval(`document.querySelector(${JSON.stringify(todayCell)})?.querySelector('.hcell__mark')?.textContent`), '未')
  assert.ok(await page.eval(`document.querySelector(${JSON.stringify(todayCell)})?.classList.contains('hcell--open')`))
  const todayAria = await page.eval(`document.querySelector(${JSON.stringify(todayCell)})?.getAttribute('aria-label')`)
  assert.ok(todayAria.includes('首次签到 09:00') && todayAria.includes('无最后签退') && todayAria.includes('打卡 2 次'), todayAria)
  const restCell = `.hgrid button[data-date="${shiftDate(TODAY, -1)}"]`
  assert.ok(await page.eval(`document.querySelector(${JSON.stringify(restCell)})?.classList.contains('hcell--rest')`), '休息日有独立类')

  // 悬停/聚焦摘要层
  await page.eval(`document.querySelector(${JSON.stringify(todayCell)})?.focus()`)
  const tipText = async () => page.eval(`document.querySelector('.hm-tip')?.innerText || ''`)
  await waitUntil(async () => (await tipText()).includes(TODAY), { label: '悬停摘要出现' })
  assert.ok((await tipText()).includes('首签 09:00'))
  assert.ok((await tipText()).includes('末签 —'))
  assert.ok((await tipText()).includes('未签退'))
  await page.eval(`document.querySelector(${JSON.stringify(todayCell)})?.blur()`)

  // 近 365 天
  await click(page, null, '近 365 天')
  await waitUntil(() => {
    const c = mock.calls('GET', '/foray/attendance/heatmap/my').at(-1)
    return c.query.startDate === shiftDate(TODAY, -365) && c.query.endDate === TODAY
  }, { label: '近 365 天请求' })

  // 本年
  await click(page, null, '本年')
  await waitUntil(() => {
    const c = mock.calls('GET', '/foray/attendance/heatmap/my').at(-1)
    return c.query.startDate === `${TODAY.slice(0, 4)}-01-01` && c.query.endDate === `${TODAY.slice(0, 4)}-12-31`
  }, { label: '本年请求' })

  // 指定年（通过年份面板选上一个年度）
  const lastYear = String(Number(TODAY.slice(0, 4)) - 1)
  await click(page, null, '指定年')
  await waitVisible(page, '.hm-month')
  await page.click('.hm-month')
  await waitUntil(() => page.eval(`Array.from(document.querySelectorAll('.el-year-table td, .el-year-table .el-date-table-cell')).some((el) => (el.textContent || '').trim() === ${JSON.stringify(lastYear)})`), { label: '年份面板' })
  await page.eval(`(() => { const el = Array.from(document.querySelectorAll('.el-year-table td, .el-year-table .el-date-table-cell')).find((n) => (n.textContent || '').trim() === ${JSON.stringify(lastYear)}); el?.click() })()`)
  await waitUntil(() => {
    const c = mock.calls('GET', '/foray/attendance/heatmap/my').at(-1)
    return c.query.startDate === `${lastYear}-01-01` && c.query.endDate === `${lastYear}-12-31`
  }, { label: '指定年请求' })

  // 自定义：默认近 30 天，并可通过日期面板改选
  await click(page, null, '自定义')
  await waitUntil(() => {
    const c = mock.calls('GET', '/foray/attendance/heatmap/my').at(-1)
    return c.query.startDate === shiftDate(TODAY, -29) && c.query.endDate === TODAY
  }, { label: '自定义默认范围' })
  await page.click('.hm-daterange')
  await waitUntil(() => page.eval(`!!document.querySelector('.el-picker-panel')`), { label: '日期面板' })
  const pickDay = (day) => page.eval(`(() => {
    const cells = Array.from(document.querySelectorAll('.el-picker-panel .el-date-table td.available:not(.prev-month):not(.next-month)'))
      .filter((td) => td.getBoundingClientRect().width > 0 && (td.textContent || '').trim() === ${JSON.stringify(day)});
    const el = cells[0];
    if (!el) return false;
    el.click();
    return true;
  })()`)
  const todayDay = Number(TODAY.slice(8, 10))
  if (todayDay > 5) {
    assert.ok(await pickDay('1'), '选择开始日')
    await sleep(150)
    assert.ok(await pickDay('5'), '选择结束日')
    await sleep(400)
    const c = mock.calls('GET', '/foray/attendance/heatmap/my').at(-1)
    assert.ok(c.query.startDate.endsWith('-01'), `自定义开始日生效：${c.query.startDate}`)
    assert.ok(c.query.endDate.endsWith('-05'), `自定义结束日生效：${c.query.endDate}`)
    assert.ok(c.query.startDate <= c.query.endDate, '自定义结束日不早于开始日')
  }
  assertNoPageErrors(page)
})

test('A17 热力图：身份不可用不冒充权威零；打印媒体下只剩打印版；悬停提示说明不确定', async () => {
  const { mock, page } = h
  registerHeatmapRoutes(mock, (_req, startDate, endDate) => ({
    data: heatmapResp(startDate, endDate, {
      membership: { status: 'UNKNOWN', joinedAt: null, leftAt: null, source: 'UNAVAILABLE' },
      summary: heatmapSummary({ attendanceDays: 0, effectiveMinutes: 0, averageDailyMinutes: 0, currentStreak: 0, longestStreak: 0, qualifiedWeeks: 0, monthAttendanceDays: 0, monthEffectiveMinutes: 0 }),
      days: [heatmapDay(TODAY, { status: 'NO_DATA', dataSource: 'NONE', effectiveMinutes: 0, effectiveSeconds: 0, level: 0, punchCount: 0, firstCheckInAt: null, lastCheckOutAt: null, actualMinutes: 0, hasException: false })],
    }),
  }))
  await openAs(page, '/attendance?view=heatmap')
  await waitUntil(() => hasText(page, null, '成员身份信息暂不可用'), { label: '降级提示' })
  assert.ok(await hasText(page, null, '标「?」的日期不是确定的无出勤记录'), '说明不是确定无记录')
  const degradedStats = await statsText(page)
  assert.ok(degradedStats.includes('—'), `降级零值显示为破折号而非 0：${degradedStats}`)
  assert.ok(!degradedStats.includes('0 天'), `不确定零值不显示 0 天：${degradedStats}`)
  assert.ok(!degradedStats.includes('暂无连续出勤'), `不确定连续天数不显示权威无记录：${degradedStats}`)
  const cell = `.hgrid button[data-date="${TODAY}"]`
  assert.equal(await page.eval(`document.querySelector(${JSON.stringify(cell)})?.querySelector('.hcell__mark')?.textContent`), '?')
  assert.ok(await page.eval(`document.querySelector(${JSON.stringify(cell)})?.classList.contains('hcell--unknown')`))
  assert.ok((await page.eval(`document.querySelector(${JSON.stringify(cell)})?.getAttribute('aria-label')`)).includes('数据可能不完整'))
  await page.eval(`document.querySelector(${JSON.stringify(cell)})?.focus()`)
  await waitUntil(async () => ((await page.eval(`document.querySelector('.hm-tip')?.innerText || ''`)).includes('不是确定的无记录')), { label: '悬停降级说明' })

  // 打印媒体：打印版出现，操作条与悬停层隐藏，打印表含标记列与降级说明
  await page.conn.send('Emulation.setEmulatedMedia', { media: 'print' }, page.sessionId)
  await sleep(150)
  const printState = await page.eval(`(() => {
    const pick = (sel) => document.querySelector(sel);
    const display = (el) => el ? getComputedStyle(el).display : 'missing';
    return {
      printBlock: display(pick('.hm-print')),
      actionsHidden: display(pick('.hm-actions')),
      tipHidden: display(pick('.hm-tip')),
      tableText: (pick('.hm-print')?.innerText || '').replace(/\\\\s+/g, ' '),
    };
  })()`)
  await page.conn.send('Emulation.setEmulatedMedia', { media: '' }, page.sessionId)
  assert.notEqual(printState.printBlock, 'none', '打印版可见')
  assert.equal(printState.actionsHidden, 'none', '操作条打印隐藏')
  assert.equal(printState.tipHidden, 'none', '悬停层打印隐藏')
  assert.ok(printState.tableText.includes('标记'), '打印表含标记列')
  assert.ok(printState.tableText.includes('身份不可用') || printState.tableText.includes('成员身份信息暂不可用'), '打印含降级说明')
  assertNoPageErrors(page)
})

test('A17 热力图：写后刷新旧响应不覆盖新数据；同条件刷新失败保留旧值可重试', async () => {
  const { mock, page } = h
  let mode = 'first'
  const calls = () => mock.calls('GET', '/foray/attendance/heatmap/my')
  registerHeatmapRoutes(mock, async (_req, startDate, endDate) => {
    if (mode === 'first') {
      return { data: heatmapResp(startDate, endDate, { summary: heatmapSummary({ attendanceDays: 2, effectiveMinutes: 120, averageDailyMinutes: 60 }) }) }
    }
    if (mode === 'old') {
      await sleep(1200)
      return { data: heatmapResp(startDate, endDate, { summary: heatmapSummary({ attendanceDays: 1, effectiveMinutes: 60, averageDailyMinutes: 60 }) }) }
    }
    if (mode === 'new') {
      return { data: heatmapResp(startDate, endDate, { summary: heatmapSummary({ attendanceDays: 5, effectiveMinutes: 300, averageDailyMinutes: 60 }) }) }
    }
    if (mode === 'fail') return { error: { code: 500, msg: '服务暂时不可用' } }
    return { data: heatmapResp(startDate, endDate, { summary: heatmapSummary({ attendanceDays: 6, effectiveMinutes: 360, averageDailyMinutes: 60 }) }) }
  })
  await openAs(page, '/attendance?view=heatmap')
  await waitUntil(async () => (await statsText(page)).includes('出勤天数 2 天'), { label: '首屏数据' })

  // 第一次刷新被挂起（旧响应），第二次刷新先返回新值
  mode = 'old'
  await dispatchDataChanged(mock, 'attendance', 'heat-old')
  await waitUntil(() => calls().length >= 2, { label: '旧请求发出' })
  mode = 'new'
  await dispatchDataChanged(mock, 'attendance', 'heat-new')
  await waitUntil(() => calls().length >= 3, { label: '新请求发出' })
  await waitUntil(async () => (await statsText(page)).includes('出勤天数 5 天'), { label: '新数据落盘' })
  await sleep(1400)
  assert.ok((await statsText(page)).includes('出勤天数 5 天'), '旧响应晚到不覆盖新数据')
  assert.ok(!(await statsText(page)).includes('出勤天数 1 天'), '旧响应被丢弃')

  // 同条件刷新失败：保留旧值 + 可重试提示
  mode = 'fail'
  await dispatchDataChanged(mock, 'attendance', 'heat-fail')
  await waitUntil(() => hasText(page, null, '更新失败，当前显示的是上次数据。'), { label: '刷新失败提示' })
  assert.ok((await statsText(page)).includes('出勤天数 5 天'), '刷新失败保留旧值')
  mode = 'recovered'
  await click(page, null, '重试')
  await waitUntil(async () => (await statsText(page)).includes('出勤天数 6 天'), { label: '重试后新数据' })
  assert.ok(!(await hasText(page, null, '更新失败，当前显示的是上次数据。')), '重试成功后提示消失')
  assertNoPageErrors(page)
})

test('A17 资金：错误文案不泄露技术细节可重试；写后事件触发重载；打印头与触控换行', async () => {
  const { mock, page } = h
  let fail = true
  mock.on('GET', '/foray/procurement/advance/my-summary', () => fail
    ? { error: { code: 500, msg: 'HTTP 500 /foray/internal exception at backend' } }
    : { data: { pendingReturnAmount: 100, unsettledCount: 1, pendingConfirmAmount: 0, pendingConfirmCount: 0, confirmedReturnedAmount: 0, netAdvance: 100, disputedAmount: 0, refundTotal: 0, repaidAmount: 0 } })
  mock.on('GET', '/foray/procurement/advance/my-page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/receivable/return/my-page', () => ({ data: { list: [], total: 0 } }))
  await openAs(page, '/procurement?tab=advances')
  await waitUntil(() => hasText(page, null, '资金信息没取到'), { label: '资金失败提示' })
  const errTextAll = await page.eval(`document.querySelector('.err')?.innerText || ''`)
  assert.ok(errTextAll.includes('服务暂时不可用') || errTextAll.includes('操作失败'), `归一化错误文案：${errTextAll}`)
  assert.ok(!/foray|HTTP 500|exception|backend/.test(errTextAll), `不泄露技术细节：${errTextAll}`)
  fail = false
  await click(page, null, '重试')
  await waitUntil(() => hasText(page, null, '待归还'), { label: '重试后资金概览' })
  assert.ok((await mock.calls('GET', '/foray/procurement/advance/my-summary')).length >= 2, '重试重新请求')
  const before = mock.calls('GET', '/foray/procurement/advance/my-summary').length
  await dispatchDataChanged(mock, 'finance', 'fin-refresh')
  await waitUntil(() => mock.calls('GET', '/foray/procurement/advance/my-summary').length > before, { label: '写后刷新资金页' })

  // 390px 视口：分段控件换行、命中高度 ≥44、页面不横向溢出
  await page.conn.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: true }, page.sessionId)
  await sleep(300)
  const mobile = await page.eval(`(() => {
    const segItems = Array.from(document.querySelectorAll('.finance__bar .seg__item')).filter((el) => el.getBoundingClientRect().width > 0);
    const heights = segItems.map((el) => el.getBoundingClientRect().height);
    return {
      overflow: document.documentElement.scrollWidth - window.innerWidth,
      minHeight: heights.length ? Math.min(...heights) : 0,
      count: segItems.length,
    };
  })()`)
  assert.ok(mobile.count >= 3, '分段控件有选项')
  assert.ok(mobile.minHeight >= 44, `分段控件命中高度 ≥44，实际 ${mobile.minHeight}`)
  assert.ok(mobile.overflow <= 1, `390px 无横向溢出，实际 ${mobile.overflow}`)
  // 打印媒体：打印头可见、操作条隐藏
  await page.conn.send('Emulation.setEmulatedMedia', { media: 'print' }, page.sessionId)
  await sleep(150)
  const printState = await page.eval(`(() => {
    const head = Array.from(document.querySelectorAll('.print-only')).find((el) => getComputedStyle(el).display !== 'none');
    const bar = document.querySelector('.finance__bar');
    return { headText: (head?.innerText || '').replace(/\\\\s+/g, ' '), barDisplay: bar ? getComputedStyle(bar).display : 'missing' };
  })()`)
  await page.conn.send('Emulation.setEmulatedMedia', { media: '' }, page.sessionId)
  await page.conn.send('Emulation.clearDeviceMetricsOverride', {}, page.sessionId)
  assert.ok(printState.headText.includes('我的垫付'), '打印头显示标题')
  assert.equal(printState.barDisplay, 'none', '打印隐藏操作条')
  assertNoPageErrors(page)
})

test('A17 资金打印：真实 Chrome PDF 含标题/日期/金额；只隐藏父级统计与页脚，保留 .procurement 祖先', async () => {
  const { mock, page } = h
  mock.on('GET', '/foray/procurement/advance/page', () => ({
    data: {
      list: [{
        id: 1,
        paymentId: 101,
        purchaseNo: 'CG-2026-001',
        payerName: '陈小北',
        materialSummary: '打印纸',
        originalAmount: '1234.56',
        netAmount: '1234.56',
        confirmedReturnedAmount: '1000.00',
        outstandingAmount: '234.56',
        receivableAmount: '0',
        status: 'partial',
        payerUserId: 7,
      }],
      total: 1,
    },
  }))
  mock.on('GET', '/foray/procurement/reconciliation/page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/receivable/return/page', () => ({ data: { list: [], total: 0 } }))
  await openAs(page, '/procurement?tab=finance')
  await waitUntil(() => hasText(page, null, 'CG-2026-001'), { label: '资金台账数据' })

  await page.eval(`window.__printCalled = false; window.print = () => { window.__printCalled = true }`)
  await click(page, null, '打印明细')
  await waitUntil(() => page.eval('window.__printCalled === true'), { label: '调用打印' })
  await page.conn.send('Emulation.setEmulatedMedia', { media: 'print' }, page.sessionId)
  const visibility = await page.eval(`(() => {
    const pick = (s) => document.querySelector(s);
    const display = (s) => { const el = pick(s); return el ? getComputedStyle(el).display : 'missing'; };
    const chainVisible = (s) => {
      let el = pick(s);
      if (!el) return false;
      while (el && el.nodeType === 1) {
        const cs = getComputedStyle(el);
        if (cs.display === 'none' || cs.visibility === 'hidden') return false;
        el = el.parentElement;
      }
      return true;
    };
    return {
      procurement: display('.procurement'),
      summary: display('.procurement > .summary'),
      foot: display('.procurement > .procurement__foot'),
      financeVisible: chainVisible('.finance.print-area'),
      headVisible: chainVisible('.finance .print-only'),
      headText: (pick('.finance .print-only')?.innerText || '').replace(/\\s+/g, ' '),
    };
  })()`)
  assert.notEqual(visibility.procurement, 'none', '.procurement 祖先在打印媒体下不得隐藏')
  assert.equal(visibility.summary, 'none', '只隐藏采购页统计卡')
  assert.equal(visibility.foot, 'none', '只隐藏采购页页脚')
  assert.equal(visibility.financeVisible, true, '资金台账打印区可见')
  assert.equal(visibility.headVisible, true, '资金打印头可见')
  assert.ok(visibility.headText.includes('资金台账'), '打印头标题')
  assert.ok(visibility.headText.includes(todayShanghai()), '打印头日期')

  const pdf = await printPdf(page, 'finance-ledger')
  assert.ok(pdf.bytes > 1000, `PDF 有内容（${pdf.bytes} bytes）`)
  assert.ok(pdf.text.includes('资金台账'), 'PDF 正文含标题')
  assert.ok(pdf.text.includes(todayShanghai()), 'PDF 正文含打印日期')
  assert.ok(pdf.text.includes('1,234.56'), 'PDF 正文含金额')
  assert.ok(pdf.text.includes('CG-2026-001'), 'PDF 正文含台账明细')
  await page.conn.send('Emulation.setEmulatedMedia', { media: '' }, page.sessionId)
  assertNoPageErrors(page)
})

test('A17 采购：详情打印调用与打印态、错误文案归一化；主题切换持久化', async () => {
  const { mock, page } = h
  mock.on('GET', '/foray/procurement/application/page', () => ({
    data: {
      list: [{ id: 55, applicationNo: 'PO-001', totalAmount: 0, businessStatus: 1, createTime: '2026-12-19 10:00:00' }],
      total: 1,
    },
  }))
  mock.on('GET', '/foray/procurement/application/statistics', () => ({
    data: { totalCount: 1, inFlightCount: 1, approvedCount: 0, approvedAmount: 0, statusCounts: [] },
  }))
  mock.on('GET', '/foray/procurement/application/get', () => ({
    data: {
      id: 55,
      applicationNo: 'PO-001',
      season: '2026',
      category1: '',
      businessStatus: 1,
      totalAmount: 0,
      items: [],
      invoices: [],
      createTime: '2026-12-19 10:00:00',
      startUserId: 7,
      remark: '',
    },
  }))
  mock.on('GET', '/system/user/simple-list', () => ({ data: [{ id: 7, nickname: '陈小北' }] }))
  await openAs(page, '/procurement?id=55')
  await waitUntil(() => hasText(page, null, 'PO-001'), { label: '采购详情打开' })
  await page.conn.send('Emulation.setEmulatedMedia', { media: 'print' }, page.sessionId)
  await page.eval(`window.__printHadClass = null; window.__printCalled = false; window.__printHeadDisplay = null; window.print = () => { window.__printCalled = true; window.__printHadClass = document.documentElement.classList.contains('print-detail'); const head = document.querySelector('.print-only'); window.__printHeadDisplay = head ? getComputedStyle(head).display : 'missing'; }`)
  await page.eval(`Array.from(document.querySelectorAll('button')).find((b) => (b.textContent || '').includes('打印申请单'))?.click()`)
  await waitUntil(() => page.eval('window.__printCalled === true'), { label: '调用打印' })
  assert.equal(await page.eval('window.__printHadClass'), true, '打印期间带 print-detail 类以隐藏壳层')
  assert.notEqual(await page.eval('window.__printHeadDisplay'), 'none', '打印期间打印头部可见')
  const printHeadText = await page.eval(`(document.querySelector('.print-only')?.innerText || '').replace(/\\s+/g, ' ')`)
  assert.ok(printHeadText.includes('采购申请单'), '打印标题')
  await page.conn.send('Emulation.setEmulatedMedia', { media: '' }, page.sessionId)
  await page.eval(`document.querySelector('.el-overlay')?.click()`)

  // 主题切换：DPR 数据落地并恢复
  const themeResult = await page.eval(`(async () => {
    const before = document.documentElement.getAttribute('data-theme');
    const btn = document.querySelector('.theme-switch__trigger');
    if (!btn) return { skipped: true, before };
    btn.click();
    await new Promise((r) => setTimeout(r, 100));
    const opts = Array.from(document.querySelectorAll('.theme-switch__item'));
    const target = opts.find((el) => (el.textContent || '').trim() === '浅色');
    if (!target) return { skipped: true, before };
    target.click();
    await new Promise((r) => setTimeout(r, 150));
    const after = document.documentElement.getAttribute('data-theme');
    const stored = localStorage.getItem('foray:theme') || localStorage.getItem('foray-theme') || '';
    return { before, after, stored };
  })()`)
  if (!themeResult.skipped) {
    assert.notEqual(themeResult.after, themeResult.before, '主题切换改变 data-theme')
    assert.ok(themeResult.stored, '主题写入本地存储')
  }
  assertNoPageErrors(page)
})

test('A17 采购详情打印：真实 Chrome PDF 含标题/日期/金额/明细，祖先可见', async () => {
  const { mock, page } = h
  mock.on('GET', '/foray/procurement/application/page', () => ({
    data: {
      list: [{ id: 55, applicationNo: 'PO-001', totalAmount: 1234.56, businessStatus: 1, createTime: '2026-12-19 10:00:00' }],
      total: 1,
    },
  }))
  mock.on('GET', '/foray/procurement/application/statistics', () => ({
    data: { totalCount: 1, inFlightCount: 1, approvedCount: 0, approvedAmount: 0, statusCounts: [] },
  }))
  mock.on('GET', '/foray/procurement/application/get', () => ({
    data: {
      id: 55,
      applicationNo: 'PO-001',
      season: '2026',
      category1: '',
      businessStatus: 1,
      totalAmount: 1234.56,
      items: [{ id: 1, materialName: '打印纸', spec: 'A4 70g', quantity: 2, unit: '包', unitPrice: 617.28, amount: 1234.56 }],
      invoices: [],
      createTime: '2026-12-19 10:00:00',
      startUserId: 7,
      remark: '',
    },
  }))
  mock.on('GET', '/system/user/simple-list', () => ({ data: [{ id: 7, nickname: '陈小北' }] }))
  await openAs(page, '/procurement?id=55')
  await waitUntil(() => hasText(page, null, '打印纸'), { label: '采购详情打开' })

  await page.conn.send('Emulation.setEmulatedMedia', { media: 'print' }, page.sessionId)
  await page.eval(`window.__printCalled = false; window.print = () => {
    window.__printCalled = true;
    queueMicrotask(() => document.documentElement.classList.add('print-detail'));
  }`)
  await page.eval(`Array.from(document.querySelectorAll('button')).find((b) => (b.textContent || '').includes('打印申请单'))?.click()`)
  await waitUntil(() => page.eval('window.__printCalled === true'), { label: '调用打印' })
  assert.equal(await page.eval('window.__printCalled'), true, '点击调用了 window.print')
  await waitUntil(() => page.eval(`document.documentElement.classList.contains('print-detail')`), { label: '打印态保持' })
  await sleep(400)
  const visibility = await page.eval(`(() => {
    const pick = (s) => document.querySelector(s);
    const display = (s) => { const el = pick(s); return el ? getComputedStyle(el).display : 'missing'; };
    const chainVisible = (s) => {
      let el = pick(s);
      if (!el) return false;
      while (el && el.nodeType === 1) {
        const cs = getComputedStyle(el);
        if (cs.display === 'none' || cs.visibility === 'hidden') return false;
        el = el.parentElement;
      }
      return true;
    };
    return {
      shell: display('.shell'),
      drawer: display('.el-drawer.pdetail'),
      bodyVisible: chainVisible('.pdetail__body'),
      headVisible: chainVisible('.pdetail .print-only'),
      headText: (pick('.pdetail .print-only')?.innerText || '').replace(/\\s+/g, ' '),
    };
  })()`)
  assert.equal(visibility.shell, 'none', '打印时隐藏应用壳层')
  assert.notEqual(visibility.drawer, 'none', '详情抽屉打印时可见')
  assert.equal(visibility.bodyVisible, true, '详情正文可见')
  assert.equal(visibility.headVisible, true, '详情打印头可见')
  const monthDay = `${Number(TODAY.slice(5, 7))}月${Number(TODAY.slice(8, 10))}日`
  assert.ok(visibility.headText.includes('采购申请单'), '打印头标题')
  assert.ok(visibility.headText.includes(monthDay), '打印头日期')

  const pdf = await printPdf(page, 'procurement-detail')
  assert.ok(pdf.bytes > 1000, `PDF 有内容（${pdf.bytes} bytes）`)
  assert.ok(pdf.text.includes('采购申请单'), 'PDF 正文含标题')
  assert.ok(pdf.text.includes(monthDay), 'PDF 正文含打印日期')
  assert.ok(pdf.text.includes('1,234.56'), 'PDF 正文含金额')
  assert.ok(pdf.text.includes('打印纸'), 'PDF 正文含明细')
  await page.eval(`document.documentElement.classList.remove('print-detail')`)
  await page.conn.send('Emulation.setEmulatedMedia', { media: '' }, page.sessionId)
  await page.eval(`document.querySelector('.el-overlay')?.click()`)
  assertNoPageErrors(page)
})

test('A17 触控：320px 视口资金分段控件换行且无横向溢出', async () => {
  const { mock, page } = h
  mock.on('GET', '/foray/procurement/advance/my-summary', () => ({
    data: { pendingReturnAmount: 100, unsettledCount: 1, pendingConfirmAmount: 0, pendingConfirmCount: 0, confirmedReturnedAmount: 0, netAdvance: 100, disputedAmount: 0, refundTotal: 0, repaidAmount: 0 },
  }))
  mock.on('GET', '/foray/procurement/advance/my-page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/receivable/return/my-page', () => ({ data: { list: [], total: 0 } }))
  await openAs(page, '/procurement?tab=advances')
  await page.conn.send('Emulation.setDeviceMetricsOverride', { width: 320, height: 720, deviceScaleFactor: 1, mobile: true }, page.sessionId)
  await sleep(300)
  const state = await page.eval(`(() => {
    const seg = document.querySelector('.finance__bar .seg');
    const rects = Array.from(seg?.querySelectorAll('.seg__item') || []).map((el) => el.getBoundingClientRect());
    const rows = new Set(rects.map((r) => Math.round(r.top)));
    return { overflow: document.documentElement.scrollWidth - window.innerWidth, rows: rows.size, items: rects.length, flexWrap: seg ? getComputedStyle(seg).flexWrap : '' };
  })()`)
  await page.conn.send('Emulation.clearDeviceMetricsOverride', {}, page.sessionId)
  assert.ok(state.items >= 3)
  assert.equal(state.flexWrap, 'wrap', '分段控件允许换行而非横向撑破')
  assert.ok(state.overflow <= 1, `320px 无横向溢出，实际 ${state.overflow}`)
  assertNoPageErrors(page)
})

/* ───────────────────────── A31 采购登记（t31）与热力图回归 ───────────────────────── */

const VIS_TESTID = `(el) => {
  if (!el || !el.isConnected) return false;
  const style = getComputedStyle(el);
  if (style.display === 'none' || style.visibility === 'hidden' || style.pointerEvents === 'none') return false;
  const rect = el.getBoundingClientRect();
  return rect.width > 0 && rect.height > 0;
}`

async function testIdVisible(page, id) {
  return page.eval(
    `Array.from(document.querySelectorAll('[data-testid=${JSON.stringify(id)}]')).filter(${VIS_TESTID}).length > 0`,
  )
}

async function clickTestId(page, id) {
  const result = await page.eval(`(() => {
    const vis = ${VIS_TESTID};
    const el = Array.from(document.querySelectorAll('[data-testid=${JSON.stringify(id)}]')).filter(vis).pop();
    if (!el) return 'missing';
    if (el.disabled || el.getAttribute('aria-disabled') === 'true') return 'disabled';
    el.scrollIntoView({ block: 'center', inline: 'center' });
    el.click();
    return 'clicked';
  })()`)
  if (result !== 'clicked') throw new Error(`点击 data-testid=${id} 失败（${result}）`)
}

async function setTestIdValue(page, id, value, { select = false } = {}) {
  const result = await page.eval(`(() => {
    const vis = ${VIS_TESTID};
    const el = Array.from(document.querySelectorAll('[data-testid=${JSON.stringify(id)}]')).filter(vis).pop();
    if (!el) return 'missing';
    if (el.disabled) return 'disabled';
    el.focus();
    if (${select ? 'true' : 'false'} && el instanceof HTMLSelectElement) {
      const opt = Array.from(el.options).find((o) => String(o._value ?? o.value) === String(${JSON.stringify(String(value))}));
      if (!opt) return 'no-option';
      el.value = opt.value;
      el.dispatchEvent(new Event('change', { bubbles: true }));
      return 'set';
    }
    const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
    const setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
    if (setter) setter.call(el, ${JSON.stringify(String(value))}); else el.value = ${JSON.stringify(String(value))};
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
    el.blur();
    return 'set';
  })()`)
  if (result !== 'set') throw new Error(`设置 data-testid=${id} 失败（${result}）`)
}

async function testIdValue(page, id) {
  return page.eval(`(() => {
    const vis = ${VIS_TESTID};
    const el = Array.from(document.querySelectorAll('[data-testid=${JSON.stringify(id)}]')).filter(vis).pop();
    return el ? String(el.value ?? '') : null;
  })()`)
}

function procurementApp(overrides = {}) {
  return {
    id: 55,
    applicationNo: '2027-BZJ-0003',
    season: '2027',
    category1: '',
    businessStatus: 3,
    totalAmount: '3000.00',
    items: [],
    createTime: '2026-12-20 10:00:00',
    startUserId: 7,
    remark: '',
    ...overrides,
  }
}

test('A31 采购登记：详情入口 MIXED 多付款人落盘、幂等键、已采购再登记、失败保留弹窗', async () => {
  const { mock, page } = h
  let status = 3
  let failNext = false
  let purchaseId = 0
  mock.on('GET', '/foray/procurement/application/page', () => ({
    data: { list: [procurementApp({ businessStatus: status })], total: 1 },
  }))
  mock.on('GET', '/foray/procurement/application/statistics', () => ({
    data: { totalCount: 1, inFlightCount: 0, approvedCount: status === 3 ? 1 : 0, approvedAmount: 3000, statusCounts: [] },
  }))
  mock.on('GET', '/foray/procurement/application/get', () => ({
    data: procurementApp({ businessStatus: status }),
  }))
  mock.on('GET', '/foray/procurement/invoice/page', () => ({
    data: { list: [{ id: 501, invoiceNo: 'FP-501', amount: '100.00' }], total: 1 },
  }))
  mock.on('GET', '/system/user/simple-list', () => ({
    data: [
      { id: 7, nickname: '陈小北' },
      { id: 8, nickname: '李四' },
    ],
  }))
  mock.on('POST', '/foray/procurement/attachment/upload', () => ({ data: { fileId: 9001 } }))
  mock.on('POST', '/foray/procurement/purchase/register', ({ body }) => {
    if (failNext) return { error: { code: 1020000102, msg: '登记金额超过申请可登记额度' } }
    purchaseId += 1
    status = 6
    void body
    return {
      data: {
        purchaseId,
        application: {
          id: 55,
          businessStatus: 6,
          totalAmount: '3000.00',
          remainingApprovableAmount: purchaseId === 1 ? '1620.00' : '240.00',
        },
      },
    }
  })

  await openAs(page, '/procurement?id=55')
  await waitUntil(() => hasText(page, null, '2027-BZJ-0003'), { label: '采购详情打开' })
  await waitVisible(page, '[data-testid="purchase-register-action"]')

  await clickTestId(page, 'purchase-register-action')
  await waitVisible(page, '[data-testid="purchase-register-dialog"]')
  assert.equal(await testIdValue(page, 'purchase-actual-amount'), '3000.00', '默认实际金额为申请金额')
  assert.equal(await testIdValue(page, 'purchase-date'), TODAY, '默认采购日期为上海今天')

  // 分摊不等：实际金额与支付合计不一致时客户端拒绝，不发 POST
  await setTestIdValue(page, 'purchase-actual-amount', '1380.00')
  await clickTestId(page, 'purchase-submit')
  await waitVisible(page, '[data-testid="purchase-register-error"]')
  const mismatchText = await page.eval(`document.querySelector('[data-testid="purchase-register-error"]')?.innerText || ''`)
  assert.ok(mismatchText.includes('实际金额与支付金额合计不一致'), `分摊不等拒绝：${mismatchText}`)
  assert.equal(mock.calls('POST', '/foray/procurement/purchase/register').length, 0, '分摊不等不发登记请求')

  await clickTestId(page, 'purchase-pay-method-MIXED')
  await setTestIdValue(page, 'purchase-payment-amount-0', '800')
  await clickTestId(page, 'purchase-add-payment')
  await clickTestId(page, 'purchase-add-payment')
  await setTestIdValue(page, 'purchase-payment-payer-1', '8', { select: true })
  await setTestIdValue(page, 'purchase-payment-amount-1', '380')
  await setTestIdValue(page, 'purchase-payment-source-2', 'PUBLIC', { select: true })
  await setTestIdValue(page, 'purchase-payment-amount-2', '200')
  await waitUntil(async () => (await testIdValue(page, 'purchase-actual-amount')) === '1380.00', {
    label: '支付合计回填实际金额',
  })
  const payerDisabled = await page.eval(`(() => {
    const vis = ${VIS_TESTID};
    const el = Array.from(document.querySelectorAll('[data-testid="purchase-payment-payer-2"]')).filter(vis).pop();
    return Boolean(el?.disabled);
  })()`)
  assert.equal(payerDisabled, true, '公费支付付款人清空并禁用')

  // 关联发票 + PURCHASE 凭证：凭证上传返回 fileId 后随登记写入 voucherFileIds
  await waitVisible(page, '[data-testid="purchase-invoice-501"]')
  await clickTestId(page, 'purchase-invoice-501')
  await attachFile(page, '[data-testid="purchase-voucher-file"]', '采购凭证.txt', 'voucher-content')
  await waitUntil(() => mock.calls('POST', '/foray/procurement/attachment/upload').length === 1, {
    label: '凭证上传请求',
  })
  const uploadBody = String(mock.last('POST', '/foray/procurement/attachment/upload').body)
  assert.ok(uploadBody.includes('PURCHASE'), '凭证上传 bizType=PURCHASE')
  assert.ok(uploadBody.includes('采购凭证.txt'), '凭证上传文件名')
  await waitUntil(() => hasText(page, null, '凭证 #9001'), { label: '凭证 fileId 回显' })
  assert.equal(await testIdValue(page, 'purchase-actual-amount'), '1380.00', '上传凭证/勾发票不改变实际金额')

  await clickTestId(page, 'purchase-submit')
  await waitUntil(() => mock.calls('POST', '/foray/procurement/purchase/register').length === 1, {
    label: '第一次登记请求',
  })
  const first = mock.calls('POST', '/foray/procurement/purchase/register')[0]
  assert.equal(first.body.applicationId, 55)
  assert.equal(first.body.actualAmount, 1380)
  assert.equal(first.body.purchaseDate, TODAY)
  assert.equal(first.body.payMethod, 'MIXED')
  assert.deepEqual(first.body.payments, [
    { sourceType: 'PERSONAL', payerUserId: 7, amount: 800 },
    { sourceType: 'PERSONAL', payerUserId: 8, amount: 380 },
    { sourceType: 'PUBLIC', amount: 200 },
  ])
  assert.deepEqual(first.body.invoiceIds, [501], '登记关联发票 id')
  assert.deepEqual(first.body.voucherFileIds, [9001], '登记凭证 fileId')
  assert.ok(first.headers['idempotency-key'], '写请求带 Idempotency-Key')
  assert.ok(String(first.headers['idempotency-key']).length <= 64)
  await waitUntil(() => hasText(page, null, '已登记采购，支付记录已写入资金台账。'), {
    label: '成功提示',
  })
  await waitUntil(() => mock.calls('GET', '/foray/procurement/application/get').length >= 2, {
    label: '登记后刷新详情',
  })
  assert.equal(await testIdVisible(page, 'purchase-register-dialog'), true, '成功后弹窗可继续展示')
  await clickTestId(page, 'purchase-cancel')
  await waitUntil(async () => !(await testIdVisible(page, 'purchase-register-dialog')), { label: '关闭弹窗' })

  // 已采购（status=6）仍可再次登记同一申请；实际金额/支付行按新一次登记重置
  await waitVisible(page, '[data-testid="purchase-register-action"]')
  await clickTestId(page, 'purchase-register-action')
  await waitVisible(page, '[data-testid="purchase-register-dialog"]')
  await waitUntil(async () => (await testIdValue(page, 'purchase-actual-amount')) === '3000.00', {
    label: '第二笔重新初始化',
  })
  await setTestIdValue(page, 'purchase-actual-amount', '1380')
  await setTestIdValue(page, 'purchase-payment-amount-0', '1380')
  await clickTestId(page, 'purchase-submit')
  await waitUntil(() => mock.calls('POST', '/foray/procurement/purchase/register').length === 2, {
    label: '第二次登记请求',
  })
  const second = mock.calls('POST', '/foray/procurement/purchase/register')[1]
  assert.equal(second.body.applicationId, 55)
  assert.equal(second.body.actualAmount, 1380)
  assert.equal(second.body.payMethod, 'PERSONAL')
  await clickTestId(page, 'purchase-cancel')
  await waitUntil(async () => !(await testIdVisible(page, 'purchase-register-dialog')), { label: '关闭第二次弹窗' })

  // 服务端拒绝：保留弹窗与错误，不伪装成功
  failNext = true
  await clickTestId(page, 'purchase-register-action')
  await waitVisible(page, '[data-testid="purchase-register-dialog"]')
  await waitUntil(async () => (await testIdValue(page, 'purchase-actual-amount')) === '3000.00', {
    label: '失败前重新初始化',
  })
  await clickTestId(page, 'purchase-submit')
  await waitUntil(() => mock.calls('POST', '/foray/procurement/purchase/register').length === 3, {
    label: '失败登记请求',
  })
  await waitVisible(page, '[data-testid="purchase-register-error"]')
  const errorText = await page.eval(
    `Array.from(document.querySelectorAll('[data-testid="purchase-register-error"]')).filter(${VIS_TESTID}).pop()?.innerText || ''`,
  )
  assert.ok(errorText.includes('登记金额超过申请可登记额度'), `失败原因可见：${errorText}`)
  assert.equal(await testIdVisible(page, 'purchase-register-dialog'), true, '失败保留弹窗')
  failNext = false
  await clickTestId(page, 'purchase-cancel')
  assertNoPageErrors(page)
})

test('A31 采购登记入口：资金台账顶部按权限显示登记采购/登记支付，可重选已采购单', async () => {
  const { mock, page } = h
  const candidates = [
    procurementApp({ id: 55, applicationNo: '2027-BZJ-0003', businessStatus: 3, totalAmount: '3000.00' }),
    procurementApp({ id: 56, applicationNo: '2027-BZJ-0004', businessStatus: 6, totalAmount: '2000.00' }),
  ]
  mock.on('GET', '/foray/procurement/advance/my-summary', () => ({
    data: { pendingReturnAmount: 0, unsettledCount: 0, pendingConfirmAmount: 0, pendingConfirmCount: 0, confirmedReturnedAmount: 0, netAdvance: 0, disputedAmount: 0, refundTotal: 0, repaidAmount: 0 },
  }))
  mock.on('GET', '/foray/procurement/advance/my-page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/receivable/return/my-page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/advance/page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/reconciliation/page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/receivable/return/page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/application/page', ({ rawQuery }) => {
    const filtered = rawQuery.includes('businessStatuses')
    const list = filtered ? candidates : candidates.slice(0, 1)
    return { data: { list, total: list.length } }
  })
  mock.on('GET', '/foray/procurement/invoice/page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/system/user/simple-list', () => ({ data: [{ id: 7, nickname: '陈小北' }] }))

  await openAs(page, '/procurement?tab=finance')
  await waitVisible(page, '[data-testid="purchase-register-entry"]')
  assert.ok(await hasAction(page, null, '登记采购'), '普通角色显示登记采购')
  await clickTestId(page, 'purchase-register-entry')
  await waitVisible(page, '[data-testid="purchase-register-dialog"]')
  await waitUntil(
    () => mock.calls('GET', '/foray/procurement/application/page').some((call) => call.rawQuery.includes('businessStatuses')),
    { label: '顶部入口按 3/6 查询候选申请' },
  )
  await waitUntil(
    () => page.eval(`(() => {
      const sel = document.querySelector('[data-testid="purchase-application-select"]');
      return Boolean(sel && Array.from(sel.options).some((o) => o.value === '56'));
    })()`),
    { label: '候选含已采购单据' },
  )
  await setTestIdValue(page, 'purchase-application-select', '56', { select: true })
  await waitUntil(async () => (await testIdValue(page, 'purchase-actual-amount')) === '2000.00', {
    label: '选中已采购单后显示表单',
  })
  assert.ok(await hasText(page, '[data-testid="purchase-register-dialog"]', '已采购'), '状态显示已采购')
  await clickTestId(page, 'purchase-cancel')
  await waitUntil(async () => !(await testIdVisible(page, 'purchase-register-dialog')), { label: '关闭弹窗' })

  await openAs(page, '/procurement?tab=finance', { id: 8, nickname: '财务小周', roles: ['foray_finance'] })
  await waitVisible(page, '[data-testid="payment-register-entry"]')
  assert.ok(await hasAction(page, null, '登记支付'), '财务角色显示登记支付')
  assertNoPageErrors(page)
})

test('t45 概览：桌面与手机的签到、签退按钮触控至少 44×44，亮暗主题文字达到 AA', async () => {
  const { mock, page } = h
  let punched = false
  registerOverview(mock, {
    punchPage: () => punched
      ? { list: [{ id: 1, punchType: 1, punchTime: `${TODAY} 08:55:00`, source: 1, status: 0 }], total: 1 }
      : { list: [], total: 0 },
  })
  try {
    for (const width of [1366, 390]) {
      await page.conn.send('Emulation.setDeviceMetricsOverride', { width, height: 844, deviceScaleFactor: 1, mobile: width === 390 }, page.sessionId)
      for (const action of ['今日签到', '今日签退']) {
        punched = action === '今日签退'
        await openAs(page, '/overview')
        await waitUntil(() => hasAction(page, null, action), { label: action })
        for (const dark of [false, true]) {
          const target = await page.eval(`(() => {
            document.documentElement.classList.toggle('dark', ${dark})
            const b = Array.from(document.querySelectorAll('button')).find(el => el.innerText.trim() === '${action}')
            b.getAnimations().forEach(animation => animation.finish())
            const rect = b.getBoundingClientRect()
            const rgb = color => color.match(/[\\d.]+/g).map(Number)
            const lum = channels => {
              const [r, g, b] = channels.map(n => n / 255).map(n => n <= .04045 ? n / 12.92 : ((n + .055) / 1.055) ** 2.4)
              return .2126 * r + .7152 * g + .0722 * b
            }
            const base = rgb(getComputedStyle(document.body).backgroundColor)
            const bg = rgb(getComputedStyle(b).backgroundColor)
            const alpha = bg[3] ?? 1
            const surface = lum(bg.slice(0, 3).map((n, i) => n * alpha + base[i] * (1 - alpha)))
            const text = lum(rgb(getComputedStyle(b.querySelector('span') || b).color))
            return { w: rect.width, h: rect.height, ratio: (Math.max(surface, text) + .05) / (Math.min(surface, text) + .05) }
          })()`)
          assert.ok(target.w >= 44 && target.h >= 44 && target.ratio >= 4.5, `${width}px ${action} dark=${dark}: ${JSON.stringify(target)}`)
        }
      }
    }
    assertNoPageErrors(page)
  } finally {
    await page.conn.send('Emulation.clearDeviceMetricsOverride', {}, page.sessionId)
  }
})

test('t45 概览：待办与最近提醒的空态重试至少 44×44，点击后独立恢复', async () => {
  const { mock, page } = h
  const schedulePath = '/foray/schedule/list-by-user-and-period'
  mock.on('GET', schedulePath, () => ({ error: { code: 403, msg: '没有该操作权限' } }))
  await page.conn.send('Emulation.setDeviceMetricsOverride', { width: 1366, height: 768, deviceScaleFactor: 1, mobile: false }, page.sessionId)
  try {
    await openAs(page, '/overview')
    await waitUntil(() => page.eval(`['待办暂未取到', '最近提醒暂未取到'].every(title => document.body.innerText.includes(title))`), { label: '两张日程卡加载失败' })
    const buttons = await page.eval(`Array.from(document.querySelectorAll('.empty__action.el-button--primary'))
      .filter(b => b.innerText.trim() === '重试').map(b => {
        const r = b.getBoundingClientRect()
        return { title: b.closest('.empty').querySelector('.empty__title').innerText, w: r.width, h: r.height }
      })`)
    for (const label of ['待办暂未取到', '最近提醒暂未取到']) {
      const target = buttons.find(b => b.title.includes(label))
      assert.ok(target && target.w >= 44 && target.h >= 44, `概览 ${label} 触控: ${JSON.stringify(buttons)}`)
    }
    mock.on('GET', schedulePath, () => ({ data: [] }))
    for (const [label, recovered] of [['待办暂未取到', '新建日程'], ['最近提醒暂未取到', '这几天没有节点']]) {
      const before = mock.calls('GET', schedulePath).length
      await page.eval(`Array.from(document.querySelectorAll('.empty')).find(el => el.innerText.includes('${label}')).querySelector('button').click()`)
      await waitUntil(() => mock.calls('GET', schedulePath).length > before && hasText(page, null, recovered), { label: `${label} 重试成功` })
    }
    assertNoPageErrors(page)
  } finally {
    await page.conn.send('Emulation.clearDeviceMetricsOverride', {}, page.sessionId)
  }
})

test('t45 公共失败重试与 body 归还弹窗：触控、对比度和真实提交', async () => {
  const { mock, page } = h
  mock.on('GET', '/bpm/task/todo-page', () => ({ error: { code: 500, msg: '暂不可用' } }))
  await openAs(page, '/approvals')
  await waitVisible(page, '.state-block__retry')
  const retry = await page.eval(`(() => { const r=document.querySelector('.state-block__retry').getBoundingClientRect(); return {w:r.width,h:r.height} })()`)
  assert.ok(retry.w >= 44 && retry.h >= 44, `公共重试触控: ${JSON.stringify(retry)}`)
  mock.on('GET', '/bpm/task/todo-page', () => ({ data: { list: [], total: 0 } }))
  await click(page, '.state-block', '重试')
  await waitUntil(() => page.eval(`!document.querySelector('.state-block__retry')`), { label: '公共重试恢复列表' })

  mock.on('GET', '/foray/procurement/advance/page', () => ({ data: { list: [{ paymentId: 81, payerUserId: 7, outstandingAmount: 50, purchaseNo: 'ADV-81' }], total: 1 } }))
  mock.on('GET', '/foray/procurement/reconciliation/page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/receivable/return/page', () => ({ data: { list: [], total: 0 } }))
  mock.on('POST', '/foray/procurement/repayment/create', () => ({ data: 82 }))
  await page.conn.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: true }, page.sessionId)
  await openAs(page, '/procurement?tab=finance', { permissions: ['foray:procurement:repayment:create'], roles: ['foray_finance'] })
  await waitUntil(() => hasText(page, '.finance', 'ADV-81'), { label: '待归还支付就绪' })
  await click(page, '.finance', '登记归还')
  await waitVisible(page, '.finance-repayment-prompt')
  for (const dark of [false, true]) {
    const measured = await page.eval(`(() => {
      document.documentElement.classList.toggle('dark', ${dark});
      const box=document.querySelector('.finance-repayment-prompt');
      const b=box.querySelector('.el-button--primary'), r=b.getBoundingClientRect(), cs=getComputedStyle(b);
      const rgb=x=>(x.match(/[\\d.]+/g)||[]).slice(0,3).map(Number);
      const lum=x=>{const q=rgb(x).map(v=>v/255).map(v=>v<=.04045?v/12.92:((v+.055)/1.055)**2.4);return .2126*q[0]+.7152*q[1]+.0722*q[2]};
      const bg=lum(cs.backgroundColor), fg=lum(getComputedStyle(b.querySelector('span')||b).color);
      return {w:r.width,h:r.height,ratio:(Math.max(bg,fg)+.05)/(Math.min(bg,fg)+.05),outsideFinance:!box.closest('.finance'),inBody:document.body.contains(box),overflow:document.documentElement.scrollWidth-window.innerWidth};
    })()`)
    assert.ok(measured.inBody && measured.outsideFinance, '弹窗挂在 body 而非资金页后代')
    assert.ok(measured.w >= 44 && measured.h >= 44, `确定触控: ${JSON.stringify(measured)}`)
    assert.ok(measured.ratio >= 4.5, `确定对比度 dark=${dark}: ${JSON.stringify(measured)}`)
    assert.ok(measured.overflow <= 1, '390px弹窗无页面横溢')
  }
  await fillPlaceholder(page, '可用 50', '25')
  await answerMessageBox(page, true)
  await waitUntil(() => mock.calls('POST', '/foray/procurement/repayment/create').length === 1, { label: '归还真实提交' })
  const body = mock.calls('POST', '/foray/procurement/repayment/create')[0].body
  assert.equal(body.totalAmount, 25)
  assert.equal(body.payerUserId, 7)
  assert.deepEqual(body.items, [{ paymentId: 81, amount: 25 }])
  await waitUntil(() => mock.calls('GET', '/foray/procurement/advance/page').length >= 2, { label: '归还写后刷新' })
  await page.conn.send('Emulation.clearDeviceMetricsOverride', {}, page.sessionId)
  assertNoPageErrors(page)
})

test('t40 采购：360/390/430 多页可分页，触屏命中可用且空态可辨', async () => {
  const { mock, page } = h
  const rows = Array.from({ length: 47 }, (_, i) => ({
    id: i + 1,
    applicationNo: `P-${String(i + 1).padStart(3, '0')}`,
    title: `移动采购单据 ${String(i + 1).padStart(2, '0')}`,
    businessStatus: 1,
    totalAmount: 1200 + i,
    startUserId: 7,
    startUserName: '陈小北',
    createTime: '2026-06-01 10:00:00',
  }))
  const pageCalls = []
  mock.on('GET', '/foray/procurement/application/page', ({ query }) => {
    pageCalls.push(Number(query.pageNo || 1))
    const no = Number(query.pageNo || 1), size = Number(query.pageSize || 20)
    return { data: { list: rows.slice((no - 1) * size, no * size), total: rows.length } }
  })
  mock.on('GET', '/foray/procurement/application/stats', () => ({ data: {} }))
  for (const width of [360, 390, 430]) {
    await page.conn.send('Emulation.setDeviceMetricsOverride', { width, height: 844, deviceScaleFactor: 1, mobile: true }, page.sessionId)
    await openAs(page, '/procurement')
    await waitUntil(() => hasText(page, '.procurement', 'P-001'), { label: `${width}px采购页` })
    const before = await page.eval(`(() => ({ overflow: document.documentElement.scrollWidth - window.innerWidth, pager: !!document.querySelector('.pager'), buttons: Array.from(document.querySelectorAll('.pager button, .pager .el-pager li')).filter(x => x.getBoundingClientRect().width > 0).map(x => x.getBoundingClientRect().height) }))()`)
    assert.ok(before.overflow <= 1, `${width}px第一页无横向溢出: ${before.overflow}`)
    assert.ok(before.pager, `${width}px多页有分页`)
    assert.ok(before.buttons.length && Math.min(...before.buttons) >= 44, `${width}px分页触控高度≥44: ${before.buttons}`)
    const clickedPageTwo = await page.eval(`(() => { const pager = document.querySelector('.pager'); const target = Array.from(pager?.querySelectorAll('button,[role=button],li') || []).find(el => (el.innerText || '').trim() === '2' && el.getBoundingClientRect().width > 0); if (!target) return false; target.click(); return true })()`)
    assert.ok(clickedPageTwo, `${width}px找到第二页按钮`)
    await waitUntil(() => hasText(page, '.procurement', 'P-021'), { label: `${width}px切至第二页` })
    assert.ok(pageCalls.includes(2), `${width}px第二页向服务端请求`)
    const after = await page.eval(`document.documentElement.scrollWidth - window.innerWidth`)
    assert.ok(after <= 1, `${width}px第二页无横向溢出: ${after}`)
    await page.conn.send('Emulation.clearDeviceMetricsOverride', {}, page.sessionId)
  }
  mock.on('GET', '/foray/procurement/application/page', () => ({ data: { list: [], total: 0 } }))
  await page.conn.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: true }, page.sessionId)
  await openAs(page, '/procurement')
  await waitUntil(() => hasText(page, '.procurement', '本周还没有采购单'), { label: '采购空态可辨' })
  const empty = await page.eval(`(() => ({ text: document.querySelector('.procurement')?.innerText || '', overflow: document.documentElement.scrollWidth - window.innerWidth }))()`)
  assert.match(empty.text, /本周还没有采购单/)
  assert.ok(empty.overflow <= 1, `390px采购空态无横向溢出: ${empty.overflow}`)
  await page.conn.send('Emulation.clearDeviceMetricsOverride', {}, page.sessionId)
  assertNoPageErrors(page)
})

test('t57 采购：390/1366 首屏加载与空态互斥，翻页更新期间保留单据', async () => {
  const { page, mock } = h
  mock.on('GET', '/bpm/task/todo-page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/application/statistics', () => ({ data: { statusCounts: [] } }))
  await openAs(page, '/approvals') // 预置身份；hold 阶段只等待目标 DOM，不等网络空闲。
  const path = '/foray/procurement/application/page'
  const busy = '.plist [role="status"][aria-busy="true"]'
  const empty = '本周还没有采购单'
  async function pendingList(start, list, updating = false) {
    let release
    const hold = new Promise((resolve) => { release = resolve })
    const before = mock.calls('GET', path).length
    mock.on('GET', path, () => ({ hold, data: { list, total: list.length ? 21 : 0 } }))
    try {
      await start()
      await waitUntil(() => mock.calls('GET', path).length > before, { label: '列表请求已挂起' })
      await waitVisible(page, busy, { includes: updating ? '正在更新采购单据' : '正在加载采购单据' })
      const title = await page.eval(`(() => {
        const el = document.querySelector('${busy} p')
        const r = el.getBoundingClientRect()
        return { visible: el.checkVisibility({ opacityProperty: true, visibilityProperty: true }),
          width: r.width, height: r.height, text: el.innerText }
      })()`)
      assert.ok(title.visible && title.width > 0 && title.height > 0 && title.text.trim(), JSON.stringify(title))
      assert.doesNotMatch(await page.eval(`document.querySelector('.plist').innerText`), /没有单据|没有采购单/)
      if (updating) assert.ok(await hasText(page, '.plist', 'PO-FIRST'))
    } finally {
      release()
    }
    await waitUntil(() => hasText(page, '.plist', list[0]?.applicationNo ?? empty), { label: '挂起结束后呈现采购结果' })
    assert.equal(await page.count(busy), 0)
    assert.equal(await hasText(page, '.plist', empty), !list.length)
  }
  for (const width of [390, 1366]) {
    await page.conn.send('Emulation.setDeviceMetricsOverride', { width, height: 844, deviceScaleFactor: 1, mobile: width === 390 }, page.sessionId)
    try {
      await pendingList(() => page.goto('/procurement'), [])
      await pendingList(() => page.goto('/procurement'), [procurementApp({ applicationNo: 'PO-FIRST' })])
      await pendingList(() => page.eval(`document.querySelector('.pager .btn-next').click()`),
        [procurementApp({ id: 56, applicationNo: 'PO-NEXT' })], true)
      assert.equal(mock.last('GET', path).query.pageNo, '2')
      assert.ok(!(await hasText(page, '.plist', 'PO-FIRST')))
    } finally {
      await page.conn.send('Emulation.clearDeviceMetricsOverride', {}, page.sessionId)
    }
  }
  assertNoPageErrors(page)
})

// 由 CDP 在页面内执行。透明链接、半透明信号按钮都须从根到文字逐层合成，不能假设白底。
async function buttonContrast(selector) {
  const button = document.querySelector(selector)
  const label = button.querySelector('span') || button
  const over = (css, base) => {
    const [r, g, b, a = 1] = css.match(/[\d.]+/g).map(Number)
    return [r, g, b].map((v, i) => v * a + base[i] * (1 - a))
  }
  const lum = (color) => {
    const [r, g, b] = color.map((v) => v / 255).map((v) => v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
  }
  await Promise.all(button.getAnimations({ subtree: true }).map((a) => a.finished))
  const layers = []
  for (let el = label; el; el = el.parentElement) layers.unshift(getComputedStyle(el).backgroundColor)
  const bg = layers.reduce((color, layer) => over(layer, color), [255, 255, 255])
  const fg = over(getComputedStyle(label).color, bg)
  const r = button.getBoundingClientRect()
  return {
    width: r.width, height: r.height, x: r.x + r.width / 2, y: r.y + r.height / 2,
    visible: label.checkVisibility({ opacityProperty: true, visibilityProperty: true }) && !!label.innerText.trim(),
    hover: button.matches(':hover'), focus: button.matches(':focus'), fg, bg,
    ratio: (Math.max(lum(bg), lum(fg)) + 0.05) / (Math.min(lum(bg), lum(fg)) + 0.05),
  }
}

async function checkButtonStates(page, selector, theme) {
  const target = `document.querySelector(${JSON.stringify(selector)})`
  const move = (x, y) => page.conn.send('Input.dispatchMouseEvent', { type: 'mouseMoved', x, y }, page.sessionId)
  await page.eval(`window.dispatchEvent(new StorageEvent('storage', { key: 'foray:theme', newValue: '${theme}' }))`)
  assert.equal(await page.eval('document.documentElement.dataset.theme'), theme)
  await page.eval(`${target}.scrollIntoView({ block: 'center' }); ${target}.blur()`)
  await move(0, 0)
  let point
  for (const state of ['rest', 'hover', 'focus']) {
    if (state === 'hover') await move(point.x, point.y)
    if (state === 'focus') {
      await move(0, 0)
      await page.eval(`${target}.focus()`)
    }
    const result = await page.eval(`(${buttonContrast})(${JSON.stringify(selector)})`)
    const message = `${selector} ${theme} ${state}: ${JSON.stringify(result)}`
    assert.equal(result.hover, state === 'hover', message)
    assert.equal(result.focus, state === 'focus', message)
    assert.ok(result.visible && result.width >= 44 && result.height >= 44, message)
    assert.ok(result.ratio >= 4.5, message)
    point = { x: result.x, y: result.y }
  }
  return point
}

test('t57 审批：亮暗主题实心按钮、透明任务链接对比度及鼠标和键盘打开流程', async () => {
  const { page, mock } = h
  registerApprovalHistory(mock)
  const task = { ...taskProc, id: '123', taskId: '123', processInstanceId: '456' }
  mock.on('GET', '/bpm/task/todo-page', () => ({ data: { list: [task], total: 1 } }))
  const history = '/bpm/task/list-by-process-instance-id'
  for (const theme of ['light', 'dark']) {
    await openAs(page, '/approvals', { permissions: ['bpm:process-instance:query'] })
    await waitVisible(page, 'h1', { includes: '审批中心' })
    const link = '[data-task-id="123"]'
    await waitVisible(page, link, { includes: '采购申请 #123' })
    await checkButtonStates(page, '[aria-label="待办审批"]', theme)
    const point = await checkButtonStates(page, link, theme)
    const count = mock.calls('GET', history).length
    if (theme === 'light') {
      for (const type of ['mousePressed', 'mouseReleased']) {
        await page.conn.send('Input.dispatchMouseEvent', { type, ...point, button: 'left', clickCount: 1 }, page.sessionId)
      }
    } else {
      const enter = { key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13 }
      await page.conn.send('Input.dispatchKeyEvent', { ...enter, type: 'keyDown', text: '\r' }, page.sessionId)
      await page.conn.send('Input.dispatchKeyEvent', { ...enter, type: 'keyUp' }, page.sessionId)
    }
    await waitVisible(page, '.el-drawer', { includes: '初审' })
    assert.equal(mock.calls('GET', history).length, count + 1)
    assert.equal(mock.last('GET', history).query.processInstanceId, '456')
  }
  assertNoPageErrors(page)
})

test('t40 无障碍：九项目标逐项验证标签、触控和对比度', async () => {
  const { mock, page } = h
  mock.on('GET', '/foray/procurement/advance/my-summary', () => ({ data: { pendingReturnAmount: 0, unsettledCount: 0, pendingConfirmAmount: 0, pendingConfirmCount: 0, confirmedReturnedAmount: 0, netAdvance: 0, disputedAmount: 0, refundTotal: 0, repaidAmount: 0 } }))
  mock.on('GET', '/foray/procurement/advance/my-page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/advance/page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/stats/summary', () => ({ data: {} }))
  mock.on('GET', '/foray/procurement/stats/trend', () => ({ data: [] }))
  mock.on('GET', '/foray/procurement/stats/breakdown', () => ({ data: [] }))
  mock.on('GET', '/foray/procurement/stats/aging', () => ({ data: [] }))
  mock.on('GET', '/foray/procurement/repayment/page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/receivable/return/my-page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/receivable/return/page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/stats/summary', () => ({ data: {} }))
  mock.on('GET', '/foray/procurement/stats/trend', () => ({ data: [] }))
  mock.on('GET', '/foray/procurement/stats/breakdown', () => ({ data: [] }))
  mock.on('GET', '/foray/procurement/stats/aging', () => ({ data: [] }))

  mock.on('GET', '/foray/procurement/application/statistics', () => ({ error: { code: 500, msg: '故障注入：采购概览失败' } }))
  await openAs(page, '/overview')
  await waitUntil(() => hasText(page, 'h1', '概览'), { label: '工作台就绪' })
  const overview = await page.eval(`(() => { const b = Array.from(document.querySelectorAll('button')).find(x => x.getAttribute('aria-label') === '重新加载考勤热力图'); if (!b) return null; const r=b.getBoundingClientRect(); return { h:r.height, label:b.getAttribute('aria-label') } })()`)
  assert.ok(overview && overview.h >= 44 && overview.label, `overview retry: ${JSON.stringify(overview)}`)
  const overviewPrimaryActions = await page.eval(`Array.from(document.querySelectorAll('.overview__retry')).map((b) => ({ label: b.getAttribute('aria-label'), width: b.getBoundingClientRect().width, height: b.getBoundingClientRect().height }))`)
  assert.ok(overviewPrimaryActions.length && overviewPrimaryActions.every((b) => b.width >= 44 && b.height >= 44), `overview retry targets: ${JSON.stringify(overviewPrimaryActions)}`)
  mock.on('GET', '/foray/procurement/application/statistics', () => ({ data: { totalCount: 0, inFlightCount: 0, approvedCount: 0, approvedAmount: 0, statusCounts: [] } }))

  await openAs(page, '/procurement?view=finance&tab=stats', { permissions: ['foray:procurement:payment:register'], roles: ['foray_finance'] })
  await waitUntil(() => hasText(page, '.finance', '采购支付'), { label: '资金统计就绪' })
  await waitVisible(page, '.finance__bar .el-button--primary', { includes: '登记支付' })
  for (const theme of ['light', 'dark']) {
    await checkButtonStates(page, '.finance__bar .el-button--primary', theme)
  }

  mock.on('GET', '/foray/procurement/advance/my-summary', () => ({ data: {} }))
  mock.on('GET', '/foray/procurement/advance/my-page', () => ({ data: { list: [{ id: 81, payerUserId: 7, receivableAmount: 50, purchaseNo: 'ADV-81' }], total: 1 } }))
  mock.on('GET', '/foray/procurement/receivable/return/page', () => ({ data: { list: [], total: 0 } }))
  await openAs(page, '/procurement?tab=advances', { permissions: ['foray:procurement:receivable:return:create'], id: 7 })
  await waitUntil(() => hasText(page, '.finance', 'ADV-81'), { label: '返还表格就绪' })
  for (const theme of ['light', 'dark']) {
    await checkButtonStates(page, '.finance .el-table__body .el-button--primary', theme)
  }
  await click(page, null, '登记应退返还')
  const returns = await page.eval(`Array.from(document.querySelectorAll('.el-dialog input')).map(x => x.getAttribute('aria-label'))`)
  assert.ok(returns.includes('应退返还金额') && returns.includes('应退返还凭证文件') && returns.includes('应退返还备注'), `actual return controls labels: ${JSON.stringify(returns)}`)
  // 审批按钮与任务入口在 t57 非空待办中一起验证。
  assertNoPageErrors(page)
})

test('A17 热力图降级：不把不确定连续天数显示成「暂无连续出勤」', async () => {
  const { mock, page } = h
  registerHeatmapRoutes(mock, (_req, startDate, endDate) => ({ data: heatmapResp(startDate, endDate, {
    membership: { status: 'UNKNOWN', joinedAt: null, leftAt: null, source: 'UNAVAILABLE' },
    summary: heatmapSummary({
      attendanceDays: 0,
      effectiveSeconds: 0,
      effectiveMinutes: 0,
      currentStreak: 0,
      longestStreak: 0,
      averageDailyMinutes: 0,
      currentStreakEndDate: null,
    }),
    dataQuality: { degradedWeeks: [startDate], realtimeDiffDates: [] },
  }) }))
  await openAs(page, '/attendance?view=heatmap')
  await waitUntil(async () => (await statsText(page)).includes('数据不完整'), { label: '降级提示' })
  const stats = await statsText(page)
  assert.ok(!stats.includes('暂无连续出勤'), `不确定连续天数不显示权威无记录：${stats}`)
  assert.ok(stats.includes('—'), `降级零值显示为破折号：${stats}`)
  assertNoPageErrors(page)
})

test('A17 热力图：thisYear 下打开另一年份日期切到指定年并重新取该年范围', async () => {
  const { mock, page } = h
  const calls = []
  registerHeatmapRoutes(mock, (_req, startDate, endDate) => {
    calls.push({ startDate, endDate })
    return { data: heatmapResp(startDate, endDate) }
  })
  await openAs(page, '/attendance?view=heatmap')
  await waitUntil(async () => (await statsText(page)).includes('出勤天数 3 天'), { label: '首屏数据' })
  await click(page, null, '本年')
  await waitUntil(
    () => calls.some((item) => item.startDate.endsWith('-01-01') && item.startDate.startsWith(TODAY.slice(0, 4))),
    { label: '本年范围请求' },
  )
  const otherYear = String(Number(TODAY.slice(0, 4)) - 1)
  const otherDate = `${otherYear}-06-15`
  await page.eval(`(() => {
    const url = new URL(location.href);
    url.searchParams.set('date', ${JSON.stringify(otherDate)});
    url.searchParams.set('view', 'heatmap');
    history.pushState({}, '', url.pathname + url.search);
    window.dispatchEvent(new PopStateEvent('popstate'));
  })()`)
  await waitUntil(
    () => calls.some((item) => item.startDate === `${otherYear}-01-01` && item.endDate === `${otherYear}-12-31`),
    { label: '跨年日期切换后请求指定年范围' },
  )
  await waitUntil(
    () => page.eval(`(() => {
      const active = Array.from(document.querySelectorAll('.hm-actions .seg__item')).find((el) => el.getAttribute('aria-checked') === 'true');
      return ((active?.textContent || '').includes('指定年'));
    })()`),
    { label: '切换到指定年模式' },
  )
  const query = await page.eval(`new URL(location.href).searchParams.get('date')`)
  assert.equal(query, otherDate, '日期仍保留在路由中')
  assertNoPageErrors(page)
})

/* ───────────────────────── A37 归还确认 / 异议 / 撤回（repaymentId 契约） ───────────────────────── */

function registerRepaymentRoutes(mock, state) {
  mock.on('GET', '/foray/procurement/advance/my-summary', () => ({
    data: {
      pendingReturnAmount: 0,
      unsettledCount: 0,
      pendingConfirmAmount: 100,
      pendingConfirmCount: 1,
      confirmedReturnedAmount: 0,
      netAdvance: 0,
      disputedAmount: 0,
      refundTotal: 0,
      repaidAmount: 0,
    },
  }))
  mock.on('GET', '/foray/procurement/advance/my-page', () => ({ data: { list: [], total: 0 } }))
  // 默认身份 permissions 为空时 hasPermission 为 true，归还页会走管理列表接口。
  mock.on('GET', '/foray/procurement/receivable/return/page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/receivable/return/my-page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/application/page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/foray/procurement/application/statistics', () => ({
    data: { totalCount: 0, inFlightCount: 0, approvedCount: 0, approvedAmount: 0, statusCounts: [] },
  }))
  mock.on('GET', '/bpm/task/todo-page', () => ({ data: { list: [], total: 0 } }))
  mock.on('GET', '/system/user/simple-list', () => ({ data: [] }))
  mock.on('GET', '/foray/procurement/repayment/page', (req) => {
    const status = req.query.status
    const rowStatus = state.row.status
    const match =
      status === 'pending_confirm'
        ? rowStatus === 'PENDING_CONFIRM' || rowStatus === 'PARTIAL_CONFIRM'
        : status === 'objected'
          ? rowStatus === 'OBJECTED'
          : true
    return { data: { list: match ? [{ ...state.row }] : [], total: match ? 1 : 0 } }
  })
  mock.on('GET', '/foray/procurement/repayment/get', () => ({ data: { ...state.row } }))
}

function repaymentRow(overrides = {}) {
  return {
    id: 701,
    repaymentNo: 'GH-701',
    totalAmount: '100.00',
    pendingAmount: '100.00',
    status: 'PENDING_CONFIRM',
    ...overrides,
  }
}

test('A37 归还确认：列表与详情入口均 POST repaymentId，成功后重载并更新状态', async () => {
  const { mock, page } = h
  const listState = { row: repaymentRow({ id: 701, repaymentNo: 'GH-701' }) }
  registerRepaymentRoutes(mock, listState)
  mock.on('POST', '/foray/procurement/repayment/confirm', () => {
    listState.row.status = 'CONFIRMED'
    return { data: {} }
  })

  await openAs(page, '/procurement?tab=advances&status=pending_confirm')
  await waitUntil(() => hasText(page, null, 'GH-701'), { label: '待确认归还列表' })
  const listCalls = mock.calls('GET', '/foray/procurement/repayment/page').length
  await clickRowAction(page, 'GH-701', '确认到账', { selector: '.el-table__body tr' })
  await waitUntil(() => mock.calls('POST', '/foray/procurement/repayment/confirm').length === 1, {
    label: '列表确认到账请求',
  })
  const listPost = mock.calls('POST', '/foray/procurement/repayment/confirm')[0]
  assert.deepEqual(listPost.body, { repaymentId: 701 }, '确认请求体发送 repaymentId')
  assert.ok(!Object.prototype.hasOwnProperty.call(listPost.body, 'id'), '确认请求体不再发送旧 id 字段')
  await waitUntil(() => hasText(page, null, '已确认到账。'), { label: '列表确认成功提示' })
  await waitUntil(() => mock.calls('GET', '/foray/procurement/repayment/page').length > listCalls, {
    label: '确认后重载归还列表',
  })
  await waitUntil(() => hasText(page, null, '没有待确认/异议的归还单'), { label: '确认后列表移除已确认单' })
  assertNoPageErrors(page)

  // 详情入口：同一接口与同一处理器，POST body 也必须是 repaymentId；成功后重载详情并更新状态
  mock.reset()
  const detailState = { row: repaymentRow({ id: 702, repaymentNo: 'GH-702' }) }
  registerRepaymentRoutes(mock, detailState)
  mock.on('POST', '/foray/procurement/repayment/confirm', () => {
    detailState.row.status = 'CONFIRMED'
    return { data: {} }
  })
  await openAs(page, '/procurement?tab=advances&returnId=702')
  await waitVisible(page, '.el-dialog', { includes: '归还详情' })
  await waitUntil(() => hasText(page, '.el-dialog', 'GH-702'), { label: '归还详情内容' })
  const detailCalls = mock.calls('GET', '/foray/procurement/repayment/get').length
  await click(page, '.el-dialog', '确认到账')
  await waitUntil(() => mock.calls('POST', '/foray/procurement/repayment/confirm').length === 1, {
    label: '详情确认到账请求',
  })
  const detailPost = mock.calls('POST', '/foray/procurement/repayment/confirm')[0]
  assert.deepEqual(detailPost.body, { repaymentId: 702 }, '详情确认请求体发送 repaymentId')
  await waitUntil(() => hasText(page, null, '已确认到账。'), { label: '详情确认成功提示' })
  await waitUntil(() => mock.calls('GET', '/foray/procurement/repayment/get').length > detailCalls, {
    label: '确认后重载归还详情',
  })
  await waitUntil(() => hasText(page, '.el-dialog', '状态 已确认'), { label: '详情状态更新为已确认' })
  assert.ok(!(await hasAction(page, '.el-dialog', '确认到账')), '已确认详情不再显示确认按钮')
  assertNoPageErrors(page)
})

test('A37 归还异议与撤回：列表入口 POST repaymentId+reason，成功后刷新并由有异议列表撤回', async () => {
  const { mock, page } = h
  const state = { row: repaymentRow({ id: 703, repaymentNo: 'GH-703' }) }
  registerRepaymentRoutes(mock, state)
  mock.on('POST', '/foray/procurement/repayment/object', () => {
    state.row.status = 'OBJECTED'
    return { data: {} }
  })
  mock.on('POST', '/foray/procurement/repayment/objection/withdraw', () => {
    state.row.status = 'PENDING_CONFIRM'
    return { data: {} }
  })

  await openAs(page, '/procurement?tab=advances&status=pending_confirm')
  await waitUntil(() => hasText(page, null, 'GH-703'), { label: '待确认归还列表' })
  const listCalls = mock.calls('GET', '/foray/procurement/repayment/page').length
  await clickRowAction(page, 'GH-703', '有异议', { selector: '.el-table__body tr' })
  await waitVisible(page, '.el-message-box', { includes: '提出异议' })
  await fillPlaceholder(page, '原因', '金额有误', { within: '.el-message-box' })
  await answerMessageBox(page, true)
  await waitUntil(() => mock.calls('POST', '/foray/procurement/repayment/object').length === 1, {
    label: '列表提出异议请求',
  })
  const objectPost = mock.calls('POST', '/foray/procurement/repayment/object')[0]
  assert.deepEqual(objectPost.body, { repaymentId: 703, reason: '金额有误' }, '异议请求体发送 repaymentId 与原因')
  await waitUntil(() => hasText(page, null, '已提出异议，待财务核对。'), { label: '异议成功提示' })
  await waitUntil(() => mock.calls('GET', '/foray/procurement/repayment/page').length > listCalls, {
    label: '异议后重载归还列表',
  })
  await waitUntil(() => hasText(page, null, '没有待确认/异议的归还单'), { label: '异议单离开待确认筛选' })

  // 切到有异议筛选，同一行显示撤回按钮；撤回同样必须发送 repaymentId 并刷新
  await click(page, '.toolbar.no-print', '有异议')
  await waitUntil(() => hasText(page, null, 'GH-703'), { label: '有异议列表显示该归还单' })
  const objectedCalls = mock.calls('GET', '/foray/procurement/repayment/page').length
  await clickRowAction(page, 'GH-703', '撤回异议', { selector: '.el-table__body tr' })
  await waitUntil(() => mock.calls('POST', '/foray/procurement/repayment/objection/withdraw').length === 1, {
    label: '列表撤回异议请求',
  })
  const withdrawPost = mock.calls('POST', '/foray/procurement/repayment/objection/withdraw')[0]
  assert.deepEqual(withdrawPost.body, { repaymentId: 703 }, '撤回异议请求体发送 repaymentId')
  assert.ok(!Object.prototype.hasOwnProperty.call(withdrawPost.body, 'id'), '撤回异议不再发送旧 id 字段')
  await waitUntil(() => hasText(page, null, '异议已撤回。'), { label: '撤回成功提示' })
  await waitUntil(() => mock.calls('GET', '/foray/procurement/repayment/page').length > objectedCalls, {
    label: '撤回后重载归还列表',
  })
  await waitUntil(() => hasText(page, null, '没有待确认/异议的归还单'), { label: '撤回单离开有异议筛选' })
  assertNoPageErrors(page)
})

test('A37 归还异议与撤回：详情入口撤回 POST repaymentId，成功后重载详情并切换按钮', async () => {
  const { mock, page } = h
  const state = { row: repaymentRow({ id: 704, repaymentNo: 'GH-704', status: 'OBJECTED' }) }
  registerRepaymentRoutes(mock, state)
  mock.on('POST', '/foray/procurement/repayment/objection/withdraw', () => {
    state.row.status = 'PENDING_CONFIRM'
    return { data: {} }
  })

  await openAs(page, '/procurement?tab=advances&returnId=704')
  await waitVisible(page, '.el-dialog', { includes: '归还详情' })
  await waitUntil(() => hasText(page, '.el-dialog', 'GH-704'), { label: '归还详情内容' })
  await waitUntil(() => hasText(page, '.el-dialog', '已提出异议，等待核对。'), { label: '详情显示异议状态' })
  assert.ok(await hasAction(page, '.el-dialog', '撤回异议'), '异议详情显示撤回按钮')
  const getCalls = mock.calls('GET', '/foray/procurement/repayment/get').length

  await click(page, '.el-dialog', '撤回异议')
  await waitUntil(() => mock.calls('POST', '/foray/procurement/repayment/objection/withdraw').length === 1, {
    label: '详情撤回异议请求',
  })
  const withdrawPost = mock.calls('POST', '/foray/procurement/repayment/objection/withdraw')[0]
  assert.deepEqual(withdrawPost.body, { repaymentId: 704 }, '详情撤回请求体发送 repaymentId')
  await waitUntil(() => hasText(page, null, '异议已撤回。'), { label: '详情撤回成功提示' })
  await waitUntil(() => mock.calls('GET', '/foray/procurement/repayment/get').length > getCalls, {
    label: '撤回后重载归还详情',
  })
  await waitUntil(() => hasAction(page, '.el-dialog', '确认到账'), { label: '撤回后详情恢复确认按钮' })
  assert.ok(!(await hasText(page, '.el-dialog', '已提出异议，等待核对。')), '撤回后详情不再显示异议提示')
  assertNoPageErrors(page)
})
