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

# ---------- 公共运行基础阶段 ----------
FROM nginx:1.27-alpine AS runtime-base
COPY nginx.conf /etc/nginx/conf.d/default.conf
EXPOSE 80

# ---------- CI 已校验 artifact 运行阶段 ----------
FROM runtime-base AS ci-artifact
COPY --from=ci_payload dist /usr/share/nginx/html

# ---------- 本地源码构建运行阶段（默认构建目标） ----------
FROM runtime-base AS runtime
COPY --from=build /ui/dist /usr/share/nginx/html
