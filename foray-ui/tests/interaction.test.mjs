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

test('09 审批：权限码列表为空（角色只挂按钮菜单）时，本人待办仍显示审批意见与按钮', async () => {
  const { mock, page } = h
  registerApprovalHistory(mock)
  mock.on('GET', '/bpm/task/todo-page', () => ({ data: { list: [taskProc], total: 1 } }))
  mock.on('PUT', '/bpm/task/approve', () => ({ data: true }))
  // 真实 qa_dept 角色只授予 179/180 按钮菜单（未授父菜单），get-permission-info 经父菜单过滤后
  // 返回 permissions=[]，而后端 @ss.hasPermission 仍按 role_menu 放行。前端沿用 store.hasPermission
  // 的空列表语义（与 normalizePermissions 注释一致），由服务端做最终鉴权。
  await openAs(page, '/approvals', { permissions: [], roles: ['qa_dept'] })
  await waitUntil(async () => (await page.count('article')) === 1, { label: '待办一条' })
  await click(page, null, '采购申请 #r1')
  await waitVisible(page, '.el-drawer', { includes: '流程记录' })
  await waitUntil(() => hasText(page, '.el-drawer', '初审 · 王五'), { label: '流程记录' })
  await waitVisible(page, '.el-drawer textarea[placeholder="审批意见"]')
  assert.ok(await hasAction(page, '.el-drawer', '通过'), '空权限列表下显示通过')
  assert.ok(await hasAction(page, '.el-drawer', '驳回'), '空权限列表下显示驳回')
  await fillPlaceholder(page, '审批意见', '同意采购', { within: '.el-drawer' })
  await click(page, '.el-drawer', '通过')
  await waitUntil(() => mock.calls('PUT', '/bpm/task/approve').length === 1, { label: '通过请求' })
  assert.deepEqual(mock.last('PUT', '/bpm/task/approve').body, { id: 'r1', reason: '同意采购' })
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

  // 1) 有权限码但缺 bpm:task:update（如维护员的采购权限）：抽屉里只有记录，没有审批输入与按钮
  await openAs(page, '/approvals', { permissions: ['foray:procurement:query'] })
  await waitUntil(async () => (await page.count('article')) === 2, { label: '两条待办' })
  await click(page, null, '采购申请 #r1')
  await waitVisible(page, '.el-drawer', { includes: '流程记录' })
  await waitUntil(() => hasText(page, '.el-drawer', '初审 · 王五'), { label: '流程记录' })
  assert.ok(!(await hasAction(page, '.el-drawer', '通过')), '无权限不显示通过')
  assert.ok(!(await hasAction(page, '.el-drawer', '驳回')), '无权限不显示驳回')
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
