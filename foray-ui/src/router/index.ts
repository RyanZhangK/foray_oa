import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { storageGet, STORAGE_KEYS } from '@/utils/storage'

/**
 * 路由
 *
 * 三模块（日程 / 考勤 / 采购）是 t3 的页面骨架：能进、能看空态与 mock、能带出导航态。
 * 详情页挂在模块下（/schedule/:id 等），骨架阶段不做表单页。
 */
const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/login/LoginView.vue'),
    meta: { title: '登录', public: true },
  },
  {
    path: '/',
    component: () => import('@/layout/AppShell.vue'),
    redirect: '/overview',
    children: [
      { path: 'messages', component: () => import('@/views/work/MessagesView.vue'), meta: { title: '消息', nav: 'messages' } },
      { path: 'members', component: () => import('@/views/work/MembersView.vue'), meta: { title: '组织', nav: 'members' } },
      { path: 'requests', component: () => import('@/views/work/RequestsView.vue'), meta: { title: '假勤申请', nav: 'attendance' } },
      { path: 'notices', component: () => import('@/views/work/NoticesView.vue'), meta: { title: '公告', nav: 'notices' } },
      { path: 'approvals', component: () => import('@/views/work/ApprovalsView.vue'), meta: { title: '审批', nav: 'approvals' } },
      {
        path: 'overview',
        name: 'Overview',
        component: () => import('@/views/overview/OverviewView.vue'),
        meta: { title: '概览', nav: 'overview' },
      },
      {
        path: 'schedule',
        name: 'Schedule',
        component: () => import('@/views/schedule/ScheduleView.vue'),
        meta: { title: '日程', nav: 'schedule' },
      },
      {
        path: 'attendance',
        name: 'Attendance',
        component: () => import('@/views/attendance/AttendanceView.vue'),
        meta: { title: '考勤', nav: 'attendance' },
      },
      {
        // 档位管理：阈值按人 / 部门分级配置。写权限（读写接口共用）与查询权限由后端校验，
        // 前端只把查询权限写进 meta，供后续按钮级显隐使用。
        path: 'attendance/rule',
        name: 'AttendanceRule',
        component: () => import('@/views/attendance/rule/RuleListView.vue'),
        meta: { title: '出勤阈值档位', nav: 'attendance', permission: 'foray:attendance:rule:query' },
      },
      {
        path: 'procurement',
        name: 'Procurement',
        component: () => import('@/views/procurement/ProcurementView.vue'),
        meta: { title: '采购', nav: 'procurement' },
      },
    ],
  },
  {
    path: '/:pathMatch(.*)*',
    name: 'NotFound',
    component: () => import('@/views/error/NotFoundView.vue'),
    meta: { title: '页面不存在', public: true },
  },
]

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes,
  scrollBehavior: () => ({ top: 0 }),
})

router.beforeEach((to) => {
  if (to.meta.public) {
    // 已登录访问登录页 → 回概览
    if (to.name === 'Login' && storageGet<string>(STORAGE_KEYS.accessToken, '')) {
      return { path: '/overview' }
    }
    return true
  }

  if (!storageGet<string>(STORAGE_KEYS.accessToken, '')) {
    return { name: 'Login', query: to.fullPath === '/overview' ? undefined : { redirect: to.fullPath } }
  }

  // 冷启动后第一次进入：补拉用户信息（token 在但 store 空的）
  // 放在 AppShell 里做：守卫在路由文件里 async 会让"首次进入的选中态"晚一帧，
  // 而且骨架阶段后端未起时 mock 需要能直接进入。
  return true
})

router.afterEach((to) => {
  const title = (to.meta.title as string | undefined) ?? ''
  document.title = title ? `${title} - Foray OA` : 'Foray OA'
})

export default router
