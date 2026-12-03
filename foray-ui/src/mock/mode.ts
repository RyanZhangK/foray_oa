/**
 * mock 开关（演示构建专用）
 *
 * 唯一的来源是构建时环境变量 `VITE_USE_MOCK=true`（见 .env.development 与 mock/index.ts 的 USE_MOCK）。
 * 刻意做成只读：真实模式下任何页面都不能在运行时"切"到演示数据，
 * 登录失败、接口报错一律是可见错误 + 空态（联调纪律，见 docs/dev/integration-report.md）。
 */
import { computed } from 'vue'
import { USE_MOCK } from './index'

export function useMockMode() {
  return {
    mockMode: computed(() => USE_MOCK),
  }
}