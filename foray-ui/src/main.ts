import { createApp } from 'vue'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { createPinia } from 'pinia'
import App from './App.vue'
import router from './router'
import { setUnauthorizedHandler } from './api/request'
import { useUserStore } from './stores/user'

/**
 * 样式引入顺序（element-theme.css 头部的约定，不要调换）：
 *   1. element-plus 组件 CSS
 *   2. element 暗色变量（提供 EP 的 --el-bg-color 等基础变量）
 *   3. foray 字体（vendored 子集，无外链）
 *   4. design-tokens.css —— 唯一真源
 *   5. element-theme.css —— token → EP 变量映射 + 组件外观
 */
import 'element-plus/dist/index.css'
import 'element-plus/theme-chalk/dark/css-vars.css'
import '@/styles/fonts.css'
import '@/styles/design-tokens.css'
import '@/styles/element-theme.css'
import '@/styles/app.css'

// 暗色优先：index.html 的内联脚本已先写入，这里再确保一次（幂等）
const root = document.documentElement
root.classList.add('dark')
root.style.colorScheme = 'dark'

const app = createApp(App)
const pinia = createPinia()

app.use(pinia)
app.use(router)
app.use(ElementPlus, { locale: zhCn })

// 401 统一处理：清会话后回登录页（避免每个请求各自跳转）
// 必须在 app.use(pinia) 之后调用 useUserStore()，否则拿不到已激活的 pinia
const userStore = useUserStore()
setUnauthorizedHandler(() => {
  userStore.clearSession()
  const current = router.currentRoute.value
  if (current.name !== 'Login') {
    void router.replace({ name: 'Login', query: { redirect: current.fullPath } })
  }
})

app.mount('#app')
