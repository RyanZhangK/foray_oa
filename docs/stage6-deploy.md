# 阶段 6：部署至局域网测试服务器

> 对应 plan.md 阶段表第 6 行「部署至局域网测试服务器，供战队成员试运行」，出口条件「局域网内可访问、账号可登录、核心页面可打开」。

## 1. 这一轮交付什么

- 一份局域网部署手册（本文）+ 一份 nginx 反代示例配置 [`deploy/nginx.conf.example`](../deploy/nginx.conf.example)。
- 前后端各自的可部署产物：后端 `foray-server/target/foray-server-0.1.0-SNAPSHOT.jar`、前端 `web/dist`。
- 阶段 5 验收已核过的内容（服务启动成功、账号可登录、核心页面可打开）直接复用为「部署后自检」清单。

不在这份文档里：在某台真实服务器上执行部署（属组织动作）、旧门户迁移与只读窗口、飞书应用正式回调地址（需真机器上的环境变量）。

## 2. 部署拓扑

单机即可，四大件：

- MySQL 8.0（数据）
- Redis 7（缓存 / 会话）
- foray-server（Java 单体，监听 `48080`，Spring Boot 默认绑 `0.0.0.0`）
- nginx（监听 `80`：服务 `web/dist` 静态文件，并把 `/admin-api` 反代到 `127.0.0.1:48080`）

为什么用 nginx 而不是把前端塞进 jar：前端是独立 Vite 构建，后端是 `java -jar` 单体，按 yudao 常规交付方式是「前端静态 + nginx 反代」分离部署。这也是 plan.md §9「按 yudao 常规部署方式交付」的落点。

## 3. 前置

- 一台局域网内可达的机器：JDK 21 + nginx。JDK 可用系统包，或复用本仓库开发用的 toolchain（`.ref/toolchain/jdk-21.0.13.1+2`）。
- MySQL 8.0.40 与 Redis 7。本地联调用 [`docker-compose.yml`](../docker-compose.yml) 起，但那份 compose 把 MySQL/Redis 端口都绑在 `127.0.0.1`（本机联调用）；单机部署时 java 连 `127.0.0.1` 即可，**无需**把数据库端口暴露到局域网，反而更安全。
- 初始化库与导入官方 SQL：`scripts/init-db.sh`。

## 4. 构建

- 后端：`bash /tmp/build-foray.sh`（离线 `mvn -B -o -Dmaven.repo.local=$PWD/.ref/m2 -DskipTests package`）→ 产出 `foray-server/target/foray-server-0.1.0-SNAPSHOT.jar`。（开发机上 `/tmp/build-foray.sh` 是固化脚本；部署机上直接跑 mvn 命令，或把开发机打好的 jar 拷过去。）
- 前端：`cd web && npx vite build` → 产出 `web/dist`（`index.html` + `assets/`）。

## 5. 启动

1. 数据层：`docker compose --env-file docker/foray.env up -d`，然后 `scripts/init-db.sh`（若目标机已有 MySQL/Redis，跳过这步，只需把连接信息写进环境变量）。
2. 后端：
   ```bash
   set -a; source docker/foray.env; set +a
   java -Xmx768m -jar foray-server/target/foray-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
   ```
   后端从环境变量读全部连接信息：`FORAY_DB_HOST/PORT/NAME/USERNAME/PASSWORD`、`FORAY_REDIS_HOST/PORT/PASSWORD/DATABASE`、`FORAY_TENANT_ENABLE`、`FORAY_FEISHU_*`。
3. 前端：把 [`deploy/nginx.conf.example`](../deploy/nginx.conf.example) 落到 nginx 并指向 `web/dist`，`sudo nginx -t && sudo systemctl reload nginx`。

## 6. 前端为什么需要 nginx 这步

这是阶段 6 补上的一个真缺口：`web/vite.config.ts` 里的 `server.proxy {"/admin-api": "http://127.0.0.1:48080"}` **只在 `npx vite` 开发态生效**；`npx vite build` 产出的 `web/dist` 本身只是一个静态目录，后端 `foray-server` 不服务静态资源（无 `addResourceHandlers`/`WebMvcConfigurer`）。所以在生产/试运行态，必须有 nginx 来服务 `web/dist` 并反代 `/admin-api`——这正是 [`deploy/nginx.conf.example`](../deploy/nginx.conf.example) 做的事。

## 7. 局域网注意事项

- foray-server 监听 `48080`（`0.0.0.0`），局域网内可直接访问；对外统一走 nginx 的 `80`。
- 防火墙只放行 `80`（必要时再加 `48080` 用于直连排查）；数据库/Redis 端口保持回环，不对外。
- 数据库密码等真实口令在本机 `docker/foray.env`（`.gitignore` 已排除）里，部署机上要换成该机的值，且**不得提交**；模板见 `docker/foray.env.example`。
- swagger 文档 `/doc.html` 挂在后端根路径（不在 `/admin-api` 下），nginx 配置里留了可选透传段。

## 8. 部署后自检（对齐阶段 5 验收）

- 浏览器打 `http://<服务器IP>/` 打开登录页。
- 用 `admin/admin123`（管理员）与 `mec001`/`alg001` 各登录一次，页头显示昵称、核心页面（总览/工作台/事项/采购/考勤/项目/日程）可打开。
- 后端健康探针 `http://<服务器IP>/actuator/info` 与 `/admin-api/foray/me/groups` 返回 `200`。

## 9. 已知缺口

- 未在真实局域网服务器上实测（等实际机器，本机 48080/5173 是开发态验证）。
- [`deploy/nginx.conf.example`](../deploy/nginx.conf.example) 是示例，`root` 路径、域名、端口按实际调整。
- 飞书登录的正式回调地址需在真服务器上配置 `FORAY_FEISHU_REDIRECT_URI`（本地缺 `FORAY_FEISHU_APP_ID/APP_SECRET/REDIRECT_URI` 时走 mock 降级）。
- 部署到新机器要做一遍「迁移 → 闸门 `unresolved_issues=0`」的收口（见 [`stage5-release.md`](./stage5-release.md)），否则 5 条未签认迁移条目会挡在准入闸门里。

## 10. 与 plan.md 及前序文档的对应

- plan.md §5.1 阶段 6 行、阶段表第 6 行（部署 / 出口条件）。
- plan.md §7 第 1 条「一次性迁移至新 SQL 库，旧门户保留只读窗口」：切流动作见 [`stage5-cutover-runbook.md`](./stage5-cutover-runbook.md)，准入闸门见 [`stage5-release.md`](./stage5-release.md)。
- plan.md §9「不做旧门户 portal.service / NAS compose 等价重建，新系统按 yudao 常规部署方式交付」。