/**
 * Foray OA · Vite 配置
 *
 * 结构参考 yudao-ui-admin-vue3，但只保留 foray 需要的部分：
 *   - 后端统一前缀 /admin-api（yudao 约定），开发期代理到 VITE_PROXY_TARGET
 *     （默认 http://192.168.15.163:18080，即 NAS 上的 foray-server；
 *     要连本机后端就写 `.env.development.local`：VITE_PROXY_TARGET=http://localhost:48080）
 *   - @ 别名指向 src
 *   - sass 每个 <style lang="scss"> 自动注入 tokens.scss（只做"从 CSS 变量转成 scss 变量"的桥，见该文件注释）
 *   - Element Plus 全量引入（见 main.ts 的引入顺序说明），不走 unplugin 自动引入：
 *     插件把注入样式排在最后，会盖掉 element-theme.css 的覆盖（docs/design/design-brief.md §11.1）
 */
import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

/** 开发期代理目标：优先读环境变量（shell 或 .env.development.local 均可），否则指向 NAS */
const PROXY_TARGET = process.env.VITE_PROXY_TARGET || 'http://192.168.15.163:18080'

export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  css: {
    preprocessorOptions: {
      scss: {
        // 只注入"引用层"，不注入任何产生 CSS 输出的代码（否则会被复制进每个组件）
        additionalData: `@use "@/styles/tokens.scss" as *;\n`,
      },
    },
  },
  server: {
    port: 3000,
    proxy: {
      '/admin-api': {
        target: PROXY_TARGET,
        changeOrigin: true,
      },
    },
  },
  build: {
    target: 'es2020',
    chunkSizeWarningLimit: 1200,
  },
})
