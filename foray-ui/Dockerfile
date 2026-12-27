# syntax=docker/dockerfile:1
# Foray OA 前端：构建静态资源后用 nginx 托管
#   docker build -t foray-oa-ui:local ./foray-ui
#   （构建上下文是 foray-ui/ 目录，所以下面的路径都相对它）

FROM node:20-alpine AS build
WORKDIR /ui

# 依赖层单独缓存：package*.json 没变就不重装
COPY package.json package-lock.json ./
RUN npm ci

COPY . .
RUN npm run build

# ---------- 运行阶段 ----------
FROM nginx:1.27-alpine AS runtime
COPY nginx.conf /etc/nginx/conf.d/default.conf
EXPOSE 80

# 仅 CI 使用同轮校验过的 dist；默认生产目标仍从源码编译。
FROM runtime AS ci-artifact
COPY --from=ci_payload /dist /usr/share/nginx/html

FROM runtime AS source-runtime
COPY --from=build /ui/dist /usr/share/nginx/html