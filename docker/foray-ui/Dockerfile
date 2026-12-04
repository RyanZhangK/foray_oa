# 注意：没有 '# syntax=' 指令 —— fnOS 的 registry 镜像 docker.fnnas.com 不代理 docker/dockerfile 前端镜像，
#       加上它会让 build 在解析阶段就 401。本项目只用基础 COPY/RUN，不需要额外语法特性。
# ---------------------------------------------------------------------------
# Foray OA 前端镜像（构建上下文是仓库根目录，不是 foray-ui/）
#   docker build -f docker/foray-ui/Dockerfile -t foray-oa-ui:local .
#
# 与 foray-ui/Dockerfile 的区别：上下文改成仓库根后，.dockerignore 里的
# node_modules / dist / .git / *.jar 才能真正生效（放在 foray-ui/ 里时镜像层
# 会把 200 MB 的 node_modules 一起装进去，只能靠再 COPY 覆盖）。两份产物等价：
# 都跑 npm ci → npm run build，再把 dist 与 nginx.conf 打进 nginx 镜像。
# ---------------------------------------------------------------------------

FROM node:20-alpine AS build
WORKDIR /ui

# 依赖层单独缓存：package*.json 没变就不重装
COPY foray-ui/package.json foray-ui/package-lock.json ./
RUN npm ci

COPY foray-ui/ ./
RUN npm run build

# ---------- 运行阶段 ----------
FROM nginx:1.27-alpine
COPY --from=build /ui/dist /usr/share/nginx/html
COPY docker/foray-ui/nginx.conf /etc/nginx/conf.d/default.conf
EXPOSE 80