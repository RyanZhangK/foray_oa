# Foray 战队 OA

基于 [yudao-cloud](https://github.com/YudaoCloud/yudao-cloud) 的战队内部 OA，替换旧的飞书多维表格。**模块化单体**（一个 `java -jar` 起全部业务），不是微服务。

整体规划见 [plan.md](<plan.md>)：九章，涵盖取舍、模块映射、字段口径、阶段计划与风险。

## 先跑自检

```bash
./run-tests.sh
```

数百条静态契约测试，约 3 秒。不连后端、不连数据库，只检查「这棵树现在是不是自洽的」——脚本里的路径真实存在、接口签名与实现对得上、前端页面没有自己重算后端口径。

这是改完任何东西后第一个该跑的命令。

## 技术栈与目录

| 路径 | 说明 |
| --- | --- |
| `plan.md` | 整体规划（九章） |
| `foray-module-core/` | 事项 / 项目 / 里程碑 / 日程 |
| `foray-module-attendance/` | 打卡、周结算纯函数、请假、值日 |
| `foray-module-procurement/` | 物资采购：编号、金额、批复 |
| `foray-server/` | 单体启动入口、数据层、控制器、BPM 接入、迁移命令 |
| `web/` | 门户前端（Vue 3 + Vite + Element Plus） |
| `sql/` | 建表脚本，全部 `CREATE TABLE IF NOT EXISTS`，可重复执行 |
| `docker/` | 环境变量样例与容器编排 |
| `deploy/` | nginx 反代示例配置 |

## 本地起服务

需要 MySQL 8 与 Redis 7。

```bash
# 1. 环境变量（照 docker/foray.env.example 填）
cp docker/foray.env.example docker/foray.env

# 2. 建表（可重复执行）
mysql -u... -p... foray_oa < sql/foray-schema.sql
mysql -u... -p... foray_oa < sql/foray-procurement-schema.sql
mysql -u... -p... foray_oa < sql/foray-attendance-schema.sql
mysql -u... -p... foray_oa < sql/foray-bpm-schema.sql
mysql -u... -p... foray_oa < sql/foray-migration-schema.sql
mysql -u... -p... foray_oa < sql/foray-legacy-cutover-schema.sql

# 3. 后端（默认 48080）
mvn -DskipTests package -pl foray-server -am
java -jar foray-server/target/foray-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=local

# 4. 前端（默认 5173，/admin-api 代理到 48080）
cd web && npm install && npm run dev
```

首次启动会自动部署两条 BPM 流程（事项验收、采购批复）；之后每次启动会比对部署产物内容，BPMN 改了就重新部署。环境变量里的连接信息以 `FORAY_DB_*` / `FORAY_REDIS_*` 开头，启动时从环境读取。

## 迁移旧数据

旧门户（飞书多维表格）的数据通过一次性迁移导入，`foray.migration.run` 默认关闭，只有显式打开才执行。

```bash
java -jar foray-server/target/foray-server-0.1.0-SNAPSHOT.jar \
  --spring.profiles.active=local \
  --server.port=0 \
  --foray.migration.run=true \
  --foray.migration.sample-enabled=true \
  --foray.migration.batch-no=rel-1
```

`--server.port=0` 是必须的：迁移命令会完整启动一次应用，端口冲突会直接起不来（不要换成 `--spring.main.web-application-type=none`，那会让 Spring Security 装配失败）。真实数据到手后把 `--foray.migration.source-path` 指到导出目录，先跑 `--dry-run` 看差异。

幂等靠 `foray_legacy_id_map` 的 `(legacy_table, legacy_id)` 唯一键 + 每条旧记录的 `checksum` 漂移检测：重跑同一份样本不会插重复行，旧记录被改过只会进人工确认清单、绝不静默覆盖。

跑完盯住两个数：`unresolved`（未签认条目）与 `failedRows`（失败行数）。两者任一不为 0，说明这次迁移还没收口。

## 上线准入

切流之前先看准入闸门——它只读，没有「强制放行」：

```bash
curl -H "Authorization: Bearer <token>" -H 'tenant-id: 1' \
  http://127.0.0.1:48080/admin-api/foray/migration/gate
```

`ready: true` 才允许下线旧门户。五条判据，四条阻断、一条只提示：

| key | 判据 | 阻断 |
| --- | --- | --- |
| `migration_ran` | 至少跑过一次迁移 | 是 |
| `unresolved_issues` | 人工确认条目已清零 | 是 |
| `batch_rows` | 最近批次没有失败行 | 是 |
| `row_conservation` | 目标表行数不减少 | 是 |
| `rollback_rehearsed` | 回滚演练已做（人工确认） | 否，仅提示 |

放行的唯一方式是把剩余条目逐条签认掉，而不是把闸门标绿。当前剩 5 条待业务侧定口径：项目状态「延期」的归类、「张伟」重名绑定、离职同学建档还是 dropped、一条失效项目关联的落点。

切流清单（按顺序，每步做完再进下一步）：迁移数据签字 → 全量冷备**并试恢复一次** → 预发库回滚演练（L1）→ 灰度让组长先用 → 全员开放 → 旧门户转只读（保留 2 周）→ 关旧门户。冷备必须真的恢复到一个临时库跑过 `SELECT COUNT(*)`，才算验证过。

## 切流开关

正式切流前，先用一条**只切断自己可见性**的只读探针，验证「旧门户读网关 → 进新系统」这条路通不通：

```
GET  /admin-api/foray/legacy/readonly?userId={用户编号}   # 给旧门户用：只有台账最新一行 cutover=true 才返回 readOnly
GET  /admin-api/foray/legacy/cutover                        # 台账：谁已切、之前是什么状态
PUT  /admin-api/foray/legacy/cutover                        # 改某人状态（cutover true/false + note）
POST /admin-api/foray/legacy/cutover/rehearse               # 反悔演练：从最后切的一个人开始逐个回退
```

`cutover: true` 表示「这个人在旧门户只读」。台账是**只追加表**，每次改动插一行、不覆盖，`prev_cutover` 存上一次的状态，反悔时据此回退。反悔演练逐个回退而不是一次全撤——真出事时要能停在任何一步。

## 部署

单机四大件：MySQL 8（数据）+ Redis 7（缓存/会话）+ foray-server（Java 单体，监听 `48080` 绑 `0.0.0.0`）+ nginx（监听 `80`：服务 `web/dist` 静态文件并把 `/admin-api` 反代到 `127.0.0.1:48080`）。

```bash
# 后端
bash /tmp/build-foray.sh   # 或 mvn -DskipTests package -pl foray-server -am
java -Xmx768m -jar foray-server/target/foray-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=local

# 前端构建产物
cd web && npx vite build     # 产出 web/dist

# 把 deploy/nginx.conf.example 落到 nginx 并指向 web/dist，再 reload
```

前端是独立 Vite 构建、后端是 `java -jar` 单体，按 yudao 常规方式「前端静态 + nginx 反代」分离部署——`web/vite.config.ts` 里的 `/admin-api` 代理只在开发态生效，生产态必须由 nginx 来服务 `web/dist`（后端不服务静态资源）。示例配置见 [deploy/nginx.conf.example](<deploy/nginx.conf.example>)。

局域网注意：防火墙只放行 `80`，数据库/Redis 端口保持回环不对外；真实口令放在 `docker/foray.env`（`.gitignore` 已排除，不得提交）。

部署后自检：`http://<服务器IP>/` 能打开登录页，`adminadmin123` / `mec001` 各自的账号能登录、核心页面（总览/工作台/事项/采购/考勤/项目/日程）能打开，后端 `/actuator/info` 返回 200。

## 约定

- **权限与数据范围由服务层负责**，前端只决定显示什么，不做越权判断。
- **口径只在一个地方实现**：72 小时临期、周结算达标、项目完成率、采购总价都在后端算好，前端只格式化。
- **迁移幂等**：按 `(legacy_table, legacy_id)` 唯一键登记，重跑不会插重复行。
- 新增权限码要同步 `ForayGroupMappingServiceImpl` 的菜单登记；`foray_*` 业务表不带 `tenant_id`（租户隔离在 yudao 侧）。

## 许可证

[Apache License 2.0](<LICENSE>)。基于 yudao-cloud（MIT）、Element Plus、Flowable 等开源项目构建。