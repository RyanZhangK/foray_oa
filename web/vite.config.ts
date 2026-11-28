import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";

/**
 * 阶段 1 骨架的构建配置。
 *
 * 只做两件事：把 Vue SFC 编译出来、把 shared/styles/index.css 打成单一产物。
 * 不引 Element Plus——白标换肤（plan.md 4.3-1）属于阶段 1 后半段，
 * 现在先把设计系统的层叠顺序（tokens → base → shell → components）钉死。
 */
export default defineConfig({
  plugins: [vue()],
  base: "/",
  build: {
    outDir: "dist",
    emptyOutDir: true,
    sourcemap: false,
  },
  server: {
    port: 5173,
    proxy: {
      // 单体后端（foray-server）后续挂在同一端口下，先留出代理位
      "/admin-api": "http://127.0.0.1:48080",
    },
  },
});