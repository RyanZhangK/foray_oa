# Foray OA

Foray 战队的队内 OA：把「谁什么时候在实验室、谁要去哪场赛事、谁垫钱买了什么」这三件事
放进一个系统里。后端是 yudao-cloud 基座上的 Java 单体，前端是一套暗色 Vue 3 界面。

<p>
  <img alt="backend CI" src="https://github.com/RyanZhangK/foray_oa/actions/workflows/backend-ci.yml/badge.svg">
  <img alt="frontend CI" src="https://github.com/RyanZhangK/foray_oa/actions/workflows/frontend-ci.yml/badge.svg">
  <img alt="license" src="https://img.shields.io/badge/license-MIT-blue.svg">
  <img alt="java" src="https://img.shields.io/badge/Java-17-orange.svg">
  <img alt="spring boot" src="https://img.shields.io/badge/Spring%20Boot-3.5.16-6DB33F.svg">
  <img alt="vue" src="https://img.shields.io/badge/Vue-3-42B883.svg">
  <img alt="release" src="https://img.shields.io/badge/version-0.1.0-informational.svg">
</p>

![概览页](docs/images/overview.png)

![考勤页](docs/images/attendance.png)

## 这是什么

战队不是公司，没人专职做行政。值日、备赛、采购这三件事一直散在群消息和表格里，
到结算周工时的时候就要靠回忆对账。Foray OA 把这些收进一个系统：

- **日程**：赛事、备赛、会议统一登记，支持提醒；
- **考勤**：签到签退记录工时，每周按门槛结算，请假与值日有独立口径；
- **采购**：申请、发票、审批一条链路，谁提交、谁审批、批到哪一步都有记录。

它是**给一个组织用**的系统（单租户、无 SaaS 多组织），适合战队、实验室、社团这类
「几十人、要管工时和报销」的场景。

## 功能特性

### 日程 `schedule`

- 日程增删改查，按时间区间 / 状态 / 项目筛选
- 「我的日程」与「日程列表」两套视图
- 日程提醒：按分钟扫描待提醒日程，到点推站内信
- 权限收敛：列表按可见范围过滤，不能看到无权访问的日程

### 考勤 `attendance`

- 签到 / 签退打卡，一天可分多段（中途离开再回来不会算错）
- 周工时统计：显示已记录时长 / 本周门槛 / 还差多少，周日 23:59 结算
- 周结算快照：按周留档，结算后数字不再变动；打过卡的改动会另存新版本
- 请假与值日：请假当天不计异常也不计缺勤；值日按周轮值
- **阈值分级**：不同档位（新兵 / 管理者 / 长期请假等）配不同周门槛，
  带优先级、挂靠目标与效果预览，请假按天折算

### 采购 `procurement`

- 采购申请与发票录入、查询
- 审批流接入 bpm 模块：提交 → 审批 → 通过 / 驳回，全程留痕
- 数据范围按角色收敛（维护员只看本部门）

### 前端

- 暗色卡片式概览页：本周工时、本周待办、采购在途、今日值日、最近提醒、战队动态
- 卡片可拖拽换位，也支持聚焦后 `Alt + 方向键` 调整；布局记在这台浏览器上
- 中文字体本地自带子集，不请求外部 CDN

## 技术栈

| 层 | 选型 | 版本 |
| --- | --- | --- |
| 语言 | Java | 17 |
| 框架 | Spring Boot | 3.5.16 |
| 微服务组件 | Spring Cloud / Spring Cloud Alibaba | 2025.0.3 / 2025.0.0.0（单体部署，注册与配置中心关闭） |
| 工作流 | Flowable | 8.0.0 |
| ORM | MyBatis-Plus | 3.5.18.1 |
| 构建 | Maven | 3.9+ |
| 数据库 | MySQL | 8.0 |
| 缓存 / 分布式锁 | Redis | 6+ / 7 |
| 前端框架 | Vue 3 + TypeScript | 3.5 / 5.6 |
| 前端构建 | Vite | 5 |
| 组件库 | Element Plus | 2.14 |
| 状态管理 / 请求 | Pinia 2 / axios | — |
| 基座 | [yudao-cloud](https://github.com/YunaiV/yudao-cloud) `master-jdk17` | — |

版本细节以 [`docs/architecture/baseline.md`](docs/architecture/baseline.md) 和根 `pom.xml` 为准。

## 快速开始

### 环境要求

- JDK 17（Temurin；CI 使用 17）
- Maven 3.9.11（契约固定版本；发布验证 workflow 会安装并记录 `mvn -v`）
- Node.js 20 与 npm（CI 锁定 Node 20；`package-lock.json` 固定依赖）
- MySQL 8.0（库名 `foray_oa`，字符集 `utf8mb4` / `utf8mb4_unicode_ci`）
- Redis 6+

> 想跳过手工准备数据库与依赖，直接用 [Docker 方式](#docker方式) 起全套。

### 1. 建库与导入 SQL

```bash
# 建库
mysql -uroot -p -e "
CREATE DATABASE IF NOT EXISTS foray_oa
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
```

**平台表**（`system_*` / `infra_*`，含 `system_users`、`system_menu`、`system_role`）
由 yudao 基座提供，本仓库不含这部分建表脚本。请从 yudao 上游对应的初始化 SQL 导入到
`foray_oa` 库，例如：

```bash
mysql --default-character-set=utf8mb4 -uroot -p foray_oa < ruoyi-vue-pro.sql
```

> **BPM 表是单独补的**：上游 `ruoyi-vue-pro.sql` 只有 `system_*` / `infra_*`，**没有 `bpm_*` 表**。
> Foray 采购审批用到的 8 张 BPM 表（定义、实例、任务、表单、监听器、用户组、分类、OA 请假）
> 由本仓库 [`docker/mysql/init/01-yudao-bpm-schema.sql`](docker/mysql/init/01-yudao-bpm-schema.sql)
> 提供最小兼容表；它不是完整 BPM 模块，若使用上游完整 BPM 能力请改用上游官方 BPM 建表脚本。
> 手工建库时，导入平台 SQL 后再导入该文件。

**Foray 三个业务域**的表与种子：

```bash
cd sql/mysql
for f in foray_schedule.sql foray_attendance.sql foray_procurement.sql \
         foray_schedule_menu.sql foray_schedule_notify.sql \
         foray_single_tenant_cleanup.sql; do
  mysql --default-character-set=utf8mb4 -uroot -p foray_oa < "$f"
done
```

`--default-character-set=utf8mb4` 不能省，否则中文注释与菜单名会被写成乱码。
基础建表/种子脚本可重复执行（`CREATE TABLE IF NOT EXISTS` / `INSERT IGNORE`），重复导入无副作用。
表结构约定与增量迁移写法见 [`sql/mysql/README.md`](sql/mysql/README.md)。

**增量迁移** `sql/mysql/foray_attendance_rule_grades.sql`、`sql/mysql/foray_attendance_week_team_menu.sql`
末尾带 `-- DOWN` 回滚段，**不能把整个文件直接重定向进 mysql**（否则会把刚执行的 UP 又撤掉）。只执行 UP 段：

```bash
for f in sql/mysql/foray_attendance_rule_grades.sql sql/mysql/foray_attendance_week_team_menu.sql; do
  sed '/^-- DOWN/,$d' "$f" | mysql --default-character-set=utf8mb4 -uroot -p foray_oa
done
```

`foray_attendance_week_team_menu.sql` 只为旧库补 3043（`foray:attendance:week:team:query`）权限定义，
不授予任何角色、不触碰 25710；已存在同权限有效行时跳过并保留原行与授权，若 3043 被占用为其它权限/已删除
或同权限码已在其它有效菜单下，脚本会显式报错中止（`SIGNAL 45000`），需人工核对后重跑。
DOWN 只删除本迁移创建（`creator='foray_attendance_week_team_menu_migration'`）的 3043 及其关联，
预存菜单（`creator='system'`）和全部授权无损。

需要回滚时单独切出 `-- DOWN` 段并确认其中步骤；完整的 UP → DOWN → 再 UP、失败回滚与恢复演练见
[`docs/release-verification.md`](docs/release-verification.md)。新库的基础建表已包含三列、新表与 3043 菜单；
两个迁移脚本再次执行都是幂等的（补示例档位种子/补缺失 3043）。

### 2. 后端

`foray-server` 是本工程唯一的可执行单体，`-am` 会把依赖模块一起编进来：

```bash
export JAVA_HOME=/path/to/jdk-17
export PATH=$JAVA_HOME/bin:/path/to/maven/bin:$PATH

mvn -B -pl foray-server -am -DskipTests package
java -jar foray-server/target/foray-server.jar --spring.profiles.active=local
```

- 端口固定 **48080**（只在 `application.yaml` 里定义，profile 不得覆盖）
- 健康检查：`curl http://127.0.0.1:48080/actuator/health`
- 接口文档（knife4j）：`http://127.0.0.1:48080/doc.html`
- 本地默认配置在 `foray-server/src/main/resources/application-local.yaml`：
  MySQL `127.0.0.1:3306/foray_oa`、Redis `127.0.0.1:6379`、`mock-enable: true`。
  数据库/Redis 口令分别由 `FORAY_DB_PASSWORD` / `FORAY_REDIS_PASSWORD` 注入（本机无口令时可留空），
  不要再把弱口令写进配置文件；也可另建未跟踪的 `application-local.local.yaml` 覆盖
  （`*.local.*` 已在 `.gitignore` 里，不会误提交）。
- 本地启动前必须提供合法的加密密钥；新库可用一次性随机值，连接已有库时须与库中密文匹配：

```bash
FORAY_ENCRYPTOR_PASSWORD="$(openssl rand -hex 16)" \
  java -jar foray-server/target/foray-server.jar --spring.profiles.active=local
```

  启动校验会拒绝空值、`change-me`/`change_me` 占位和非 16/24/32 字节值（不输出密钥）；
  `FORAY_XXL_JOB_ACCESS_TOKEN` 仅在 `FORAY_XXL_JOB_ENABLED=true` 时校验。

### 3. 前端

```bash
cd foray-ui
npm ci

# 开发：Vite 跑在 3000，/admin-api 代理到后端
npm run dev

# 生产构建：产物在 foray-ui/dist
npm run build
```

开发期代理目标默认 `http://localhost:48080`。要连其它环境，在 `foray-ui/` 下建
`.env.development.local`（已忽略，不会入库）：

```bash
VITE_PROXY_TARGET=http://<server-host>:48080   # 换成你自己的地址（占位）
```

> 在 inotify 数用满的 Linux 机器上，`npm run dev` 可能报 `EMFILE`，
> 用 `CHOKIDAR_USEPOLLING=1 npm run dev` 绕开。

### 4. 质量门

提交 PR 前，下面几条都要绿（CI 也跑同一套）：

```bash
# 后端：本项目自有域用例
mvn -B -pl foray-server -am \
  -Dtest='cn.iocoder.yudao.module.foray.**.*Test' \
  -Dsurefire.failIfNoSpecifiedTests=false test

# 前端
cd foray-ui
npm run typecheck   # vue-tsc --noEmit
npm run lint        # eslint . --max-warnings 0
npm run build       # vue-tsc --noEmit && vite build
```

## 项目结构

```text
foray_oa/
├── foray-server/                  # 唯一可执行单体（端口 48080，打 fat jar）
├── foray-ui/                      # Vue 3 + TS + Vite 5 + Element Plus 前端
├── yudao-module-foray-schedule/       # 日程：-api / -server
├── yudao-module-foray-attendance/     # 考勤：打卡、周结算、阈值分级
├── yudao-module-foray-procurement/    # 采购：申请、发票、审批
├── yudao-dependencies/            # 版本表（BOM）
├── yudao-framework/               # 框架 starter（web / mybatis / redis / security …）
├── yudao-module-system/           # 上游平台模块：用户、角色、菜单、租户
├── yudao-module-infra/            # 上游平台模块：文件、配置、代码生成、日志
├── yudao-module-bpm/              # 上游平台模块：工作流（采购审批用）
├── sql/mysql/                     # 建表脚本、增量迁移与脚本约定
├── docker/mysql/init/             # compose 首次启动时自动执行的脚本（sql/mysql 的基础建表副本）
├── docker/foray-ui/               # 前端镜像（仓库根上下文构建）与 nginx 配置
├── docker/foray-server/           # 后端镜像的预构建 jar 版本（手工发版备用）
├── docs/                          # 架构基线、设计说明、规格与接口契约
├── Dockerfile                     # 后端镜像（多阶段）
├── docker-compose.yml             # MySQL + Redis + server + ui 一键起
├── docker-compose.nas.yml         # NAS 覆盖层（18080、utf8mb4_bin、Redis 口令、绑定数据卷）
├── .env.nas.example               # NAS 部署的环境变量样例
└── pom.xml                        # 根 POM（revision = 2026.11-SNAPSHOT）
```

模块规则（详见 [`docs/architecture/baseline.md`](docs/architecture/baseline.md)）：

- 三个自建域的 `-server` **互不依赖**，跨域调用只走对方的 `-api`；
- 只有 `foray-server` 依赖各 `-server` 并打可执行 jar；
- `yudao-*` 是上游基座模块，尽量不改，改了就写清理由。

## 部署

### Docker 方式

```bash
cp .env.example .env      # 先改掉里面的口令与端口；.env 不入库
bash docker/fetch-platform-schema.sh   # 下载上游平台表 SQL（固定 commit + SHA256 校验）
docker compose up -d --build
# 前端 http://localhost:8080   后端直连 http://localhost:48080
# 健康检查：curl -fsS http://127.0.0.1:48080/actuator/health   # {"status":"UP"}
```

- **首次启动自动建库**：MySQL 数据卷为空时，`/docker-entrypoint-initdb.d` 按文件名字母序执行
  `00-yudao-schema.sql`（上游平台表）→ `01-yudao-bpm-schema.sql`（8 张 BPM 最小兼容表）
  → `foray_*.sql`（三个业务域基础表与种子）。
  `00-yudao-schema.sql` 由上面的脚本从固定 commit 下载并校验 SHA256，是本地生成文件，不入库；
  没有它 MySQL 会在种子引用 `system_menu` 等表时失败。执行顺序与约束见
  [`docker/mysql/init/README.md`](docker/mysql/init/README.md)。
- 增量迁移 `foray_attendance_rule_grades.sql` 与 `foray_attendance_week_team_menu.sql` **都不放进 initdb**
  （都带 DOWN 段）；新库基础表已含对应列、表与 3043 菜单，旧库升级时按上一节只执行 UP 段。
- 后端容器用 `nas` profile（`SPRING_PROFILES_ACTIVE=nas` 可覆盖），所有连接参数走环境变量
  （`FORAY_DB_*` / `FORAY_REDIS_*`）；mock 登录在 compose 中**固定关闭**，容器内不读取
  `FORAY_SECURITY_MOCK_ENABLE=true`；日志挂在宿主 `./logs`。
- 健康检查：后端 `/actuator/health` 需返回 `"status":"UP"`，前端 `/` 返回 200；`ui` 通过
  `depends_on: condition: service_healthy` 等后端健康后才启动。`docker compose ps` 应显示
  mysql/redis/server/ui 全部 healthy。
- 备份恢复、失败回滚与升级演练见 [`docs/release-verification.md`](docs/release-verification.md)。
- 前端由 nginx 托管，`/admin-api` 反代到后端容器，`index.html` 不缓存、带 hash 的
  assets 长缓存。
- 首次登录后立刻修改管理员口令；不要把真实 `.env`、真实口令或真实主机地址写进仓库或文档。

### 传统 jar 方式

```bash
mvn -B -pl foray-server -am -DskipTests package
# 产物约 200 MB（fat jar）
java -jar foray-server/target/foray-server.jar --spring.profiles.active=nas
```

`nas` profile 与 `local` 的区别只有连接目标与生产开关，全部从环境变量读取：

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `FORAY_CONTAINER_PREFIX` | `foray-` | compose 容器名前缀；隔离演练设不同前缀避免重名 |
| `FORAY_HTTP_BIND` / `FORAY_HTTP_PORT` | `0.0.0.0` / `8080` | 前端 nginx 入口；TLS 由外部反向代理终止 |
| `FORAY_SERVER_BIND` / `FORAY_SERVER_PORT` | `127.0.0.1` / `48080` | 后端直连（默认仅本机）；NAS 覆盖层禁用 |
| `FORAY_MYSQL_BIND` / `FORAY_MYSQL_PORT` | `127.0.0.1` / `3306` | MySQL 宿主映射；NAS 覆盖层不暴露 |
| `SPRING_PROFILES_ACTIVE` | `nas` | 后端 Spring profile |
| `MYSQL_ROOT_PASSWORD` | 必填 | MySQL root 口令（compose 强制要求，示例值必须改） |
| `FORAY_DB_NAME` | `foray_oa` | 库名 |
| `FORAY_DB_USERNAME` / `FORAY_DB_PASSWORD` | `foray` / 空 | 数据库账号；compose 注入给后端 |
| `FORAY_REDIS_PASSWORD` | 空 | Redis 口令；基础模板非空时启用 requirepass，留空仅限本机/内网调试；NAS 覆盖层强制要求 |
| `FORAY_ENCRYPTOR_PASSWORD` | 必填 | MyBatis 加密字段 AES 密钥；非空、非占位，UTF-8 字节长度 16/24/32；须与库中既有密文匹配，轮换前先重写密文 |
| `FORAY_XXL_JOB_ACCESS_TOKEN` | 空（仅禁用时） | XXL-Job 通讯令牌；`FORAY_XXL_JOB_ENABLED=true` 时必填，拒绝空值、示例占位与上游历史公开默认值 |
| `FORAY_XXL_JOB_ENABLED` | `false` | XXL-Job 调度中心；默认关闭 |
| `FORAY_IN_PROCESS_JOB_ENABLED` | `true` | 进程内调度器（提醒与周结算） |
| `FORAY_DEPLOY_ROOT` | 仅 NAS | NAS 覆盖层的数据卷/日志宿主根目录；基础 compose 不读取 |
| `FORAY_DB_HOST` / `FORAY_DB_PORT` | `mysql` / `3306` | 后端连接地址（compose 服务名，非宿主变量） |
| `FORAY_REDIS_HOST` / `FORAY_REDIS_PORT` / `FORAY_REDIS_DATABASE` | `redis` / `6379` / `0` | 后端 Redis 连接（compose 服务名） |
| `FORAY_SECURITY_MOCK_ENABLE` | `false` | mock 登录开关；**compose 中固定为 false**，仅传统 jar 运行时可配，生产必须关 |

> **安全边界与已知限制**：`docker-compose.yml` 将 `FORAY_SECURITY_MOCK_ENABLE` 硬编码为 `false`，
> 避免通过 `.env` 误开。`foray-server` 已不内置加密密钥/XXL 令牌：`FORAY_ENCRYPTOR_PASSWORD` 为启动必填
> （非空、非占位，UTF-8 字节长度 16/24/32）；`FORAY_XXL_JOB_ACCESS_TOKEN` 仅在启用 XXL-Job 时必填
> （拒绝空值、示例占位与上游历史公开默认值）。校验失败只报告属性名/长度，不回显值。
> 上游基座模块（`yudao-module-system`/`infra`/`bpm`）的模板 `application.yaml` 仍保留上游模板默认值；
> 运行入口 `foray-server` 使用自己的外置配置，部署不得把这些模板默认值当作运行配置。
>
> **密文兼容与轮换前置**：库中既有加密字段若由原密钥（含历史上游默认密钥）加密，更换
> `FORAY_ENCRYPTOR_PASSWORD` 前必须先用原密钥解密并用新密钥重写这些字段（或在维护窗口保持原密钥启动），
> 否则旧密文将无法解密；框架没有自动轮换。新密钥生成示例：`openssl rand -hex 16`（32 个 ASCII 字符），
> 只写入权限 600 的未跟踪部署文件并单独保管。`docker-compose.yml` 只做透传、不内置默认值；
> NAS 模板 `.env.nas.example` 尚未列出该变量，升级前必须在实际部署 env 中补齐（避免空值启动失败，
> 且须与库中密文匹配）。本次验证只使用合成数据，不读取真实库。
>
> 真实口令、真实主机名/内网地址、真实部署根目录只写入未跟踪的 `.env` / `.env.nas` / 部署文件
> （权限 600），**不要**写进 README、示例模板或提交记录。`FORAY_SECURITY_MOCK_ENABLE` 等变量
> 与 `application-nas.yaml` 的 `FORAY_*` 占位一一对应；compose 额外注入了 `FORAY_DB_HOST=mysql`、
> `FORAY_DB_PORT=3306`、`FORAY_REDIS_HOST=redis` 等容器内地址。

反向代理到单个后端实例时，只需把 `/admin-api/` 转给 `127.0.0.1:48080`。

## 文档

| 文档 | 内容 |
| --- | --- |
| [`docs/architecture/baseline.md`](docs/architecture/baseline.md) | 版本矩阵、模块结构、依赖硬约束、构建与启动 |
| [`docs/design/designers-note.md`](docs/design/designers-note.md) | 界面设计的取舍与理由 |
| [`docs/dev/threshold-grades-spec.md`](docs/dev/threshold-grades-spec.md) | 考勤阈值分级的设计规格 |
| [`docs/dev/threshold-grades-api-contract.md`](docs/dev/threshold-grades-api-contract.md) | 阈值分级接口契约 |
| [`sql/mysql/README.md`](sql/mysql/README.md) | 建表约定、索引命名、增量迁移写法 |
| [`docker/mysql/init/README.md`](docker/mysql/init/README.md) | Docker 首次启动脚本顺序、平台表与 BPM 表来源、迁移不进 initdb 的理由 |
| [`docs/release-verification.md`](docs/release-verification.md) | 隔离发布验证：干净构建、Compose 栈、备份恢复/迁移/失败回滚演练、证据与限制 |
| [`docs/security-baseline-checklist.md`](docs/security-baseline-checklist.md) | 脱敏、初始化、口令轮换、HTTPS/反代与运行边界检查清单 |
| [`docs/issue-5-reliability-contract.md`](docs/issue-5-reliability-contract.md) | Issue #5 可靠性契约（需求裁决与验收口径） |
| [`docs/release-audit.md`](docs/release-audit.md) | 首次开源发布的安全与规范审计记录（2026-12-04，历史记录） |

## 参与贡献

欢迎 Issue 与 PR。先读 [贡献指南](CONTRIBUTING.md)（分支模型、提交规范、质量门）
与 [行为准则](CODE_OF_CONDUCT.md)。变更记录见 [CHANGELOG](CHANGELOG.md)。

## 致谢

- 本项目基于 **[yudao-cloud](https://github.com/YunaiV/yudao-cloud)**（芋道源码）的
  `master-jdk17` 基座构建：平台模块（system / infra / bpm）与框架 starter 直接复用上游代码。
  上游以 **MIT** 协议开源，本项目同样以 MIT 协议发布并保留其版权声明。
- 数据库初始化与平台表结构参考上游配套项目 [ruoyi-vue-pro](https://github.com/YunaiV/ruoyi-vue-pro)（MIT）。
- 感谢 [Spring Boot](https://spring.io/projects/spring-boot)、[Vue](https://cn.vuejs.org/)、
  [Vite](https://cn.vite.dev/)、[Element Plus](https://element-plus.org/zh-CN/)、
  [Flowable](https://www.flowable.com/) 等开源项目。
- 字体为思源宋体（Noto Serif SC，SIL Open Font License）子集，随前端产物本地分发。

## License

[MIT](LICENSE) © 2026 Foray
## 部署到 NAS

目标主机记为 `<NAS_HOST>`（把 `<NAS_HOST>` 换成你的 NAS 主机名或地址；真实值只存未跟踪的部署文件），
数据库、缓存与后端全部跑在这台主机上，前端由同一台主机的 nginx 托管。与上面的 `docker-compose.yml`
相比，这里多一层 compose override。以下路径均以占位 `/path/to/foray-oa` 表示部署根目录。

| 项 | 仓库默认 `docker-compose.yml` | NAS 覆盖层 `docker-compose.nas.yml` |
| --- | --- | --- |
| 环境变量 | `.env`（仓库根，`cp .env.example`） | `.env.nas`（同样在仓库根，`cp .env.nas.example`） |
| 端口 | UI `8080` | UI `18080`（宿主 80/443 归面板，不能占） |
| MySQL 字符集 | `utf8mb4_unicode_ci` | `utf8mb4_bin`（平台表按 `utf8mb4_bin` 建；两边不一致会让菜单名排序/比较漂移） |
| Redis | 无口令 | 带 `requirepass`（由 `FORAY_REDIS_PASSWORD` 注入） |
| 数据卷 | 命名卷（跟着 compose 项目走，换目录会丢） | 宿主绑定挂载到 `FORAY_DEPLOY_ROOT/data/` |
| 对外暴露的库/Redis 端口 | 仅本机映射（默认 127.0.0.1） | 不暴露 |
| 日志 | 容器 json-file 默认 | 轮转 `max-size=50m / max-file=3` |

### 0. 目录约定（在 NAS 上）

```text
/path/to/foray-oa/
├── env/foray.env         真实口令（权限 600，不进版本库；内容等价于 .env.nas）
├── compose/              仓库 docker-compose.yml + docker-compose.nas.yml 的副本
├── app/                  旧 jar 方式留下的产物（接管后不再使用）
├── web/dist/             前端静态产物（旧部署可能挂载）
├── logs/                 后端日志（server 容器挂载）
├── data/mysql/           MySQL 数据卷（必须先于旧容器备份！）
├── data/redis/           Redis 数据卷
└── backup-*/             接管前的库与 jar 备份
```

### 1. 准备环境变量

```bash
cp .env.nas.example .env.nas
# 把 change-me-* 换成强口令，FORAY_DEPLOY_ROOT 改成实际部署根目录
# 接管已有库的部署直接复用原部署 env/foray.env，不要新生成口令（新口令对不进旧库的账号与密文）
```

`.env.nas` 被 `.gitignore` 的 `.env.*` 规则排除，不要提交；模板里的 `FORAY_DEPLOY_ROOT` 只是占位。
**管理员初始口令与真实库口令不在模板中**：部署后立即修改管理员口令，轮换后的值只写入权限 600 的部署文件。

### 2. 起库、初始化

平台表由上游 SQL 提供，首次启动前必须下载并校验（固定 commit + SHA256），否则 MySQL initdb 会在
`foray_*` 种子引用 `system_menu` 等表时失败。`docker/mysql/init/` 顺序为
`00-yudao-schema.sql` → `01-yudao-bpm-schema.sql` → `foray_*.sql`：

```bash
bash docker/fetch-platform-schema.sh
docker compose --env-file .env.nas -f docker-compose.yml -f docker-compose.nas.yml up -d mysql redis
```

- `00-yudao-schema.sql` 是下载产物，不入库；不要把上游全量 SQL 提交到仓库。
- 首次启动自动创建三个业务域的表与种子；`foray_attendance_rule_grades.sql` **不在 initdb 中**，
  新库基础表已含对应列与表，需要示例档位时只执行其 UP 段（见「快速开始 → 建库与导入 SQL」）。
- 仅当使用「旧 jar 方式手工建过库」的部署才跳过这一步，直接复用已有库（见下一节）。

### 3. 重建产物并接管容器

> json-file 日志轮转：基础 compose 未配置 `logging`，长期运行会写满分区；`docker-compose.nas.yml`
> 已给四个服务加 `max-size=50m / max-file=3`。旧容器接管后同样生效。
>
> 接管旧部署前先备份库（`mysqldump --routines --triggers --single-transaction ... | gzip`）
> 并保留旧 `app/` 与 `compose/` 以便回滚。旧的 nginx 容器若不在 compose 标签下，`up -d` 不会替换它，
> 会先撞上端口占用（`port is already allocated`），需要手工停止/移除旧容器后再 `up -d`。

```bash
# 仅接管旧部署时需要：确认旧 nginx 容器名后停止它，避免占着 18080
docker stop <old-nginx-container> 2>/dev/null || true

docker compose --env-file .env.nas -f docker-compose.yml -f docker-compose.nas.yml up -d --build
```

`--build` 会用本仓库 `Dockerfile` 重建 `server` / `ui` 并替换旧容器；库与 Redis 容器配置不变。
不要在有旧数据卷的库上重新执行 initdb（只有数据卷为空时才会执行）。

### 4. 验证

```bash
# NAS 覆盖层不映射 48080，后端健康检查从容器内执行（镜像自带 curl）
docker compose --env-file .env.nas -f docker-compose.yml -f docker-compose.nas.yml \\
  exec -T server curl -fsS http://127.0.0.1:48080/actuator/health   # {"status":"UP"}
curl -fsS -o /dev/null -w '%{http_code}\n' http://127.0.0.1:18080/  # 前端 200
# 容器健康状态
docker compose --env-file .env.nas -f docker-compose.yml -f docker-compose.nas.yml ps
# 登录接口冒烟：账号 admin / 口令见部署方的保密渠道（不要写进仓库）
curl -fsS -X POST http://127.0.0.1:18080/admin-api/system/auth/login \
  -H 'Content-Type: application/json' -H 'tenant-id: 1' \
  -d '{"username":"admin","password":"<admin-pass>"}'
```

访问地址：`http://<NAS_HOST>:18080/`，接口文档 `http://<NAS_HOST>:18080/doc.html`。
HTTPS 由外部反向代理（nginx/Caddy/面板）终止并转发到 `18080`；容器本身不直接提供 TLS。
后端直连端口在 NAS 覆盖层被禁用（仅容器网络内 `server:48080` 可达），不要为方便调试把它暴露到公网。

#### 排障：构建阶段的已知坑

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| `load metadata ... docker.fnnas.com ... 401 Unauthorized`（基础镜像探测） | fnOS 给 dockerd 配的 `registry-mirrors` 来自面板内核模块，不在 `daemon.json` 里；对 BuildKit 的 HEAD 探测返回 401 | ① 本仓库 Dockerfile 不写 `# syntax=` 指令；② 先手动 `docker pull` 全部基础镜像（`maven:3.9-eclipse-temurin-17`、`eclipse-temurin:17-jre`、`node:20-alpine`、`nginx:1.27-alpine`、`mysql:8.0`、`redis:7-alpine`），本地有镜像后 build 不再探测 |
| `void cannot be dereferenced`（`ApiAccessLogFilter`） | 根 `lombok.config` 的 `config.stopBubbling = true` 与 `lombok.accessors.chain = true` 依赖构建目录层级 | 用源码根目录构建（compose 会把 `.` COPY 进去）；手工编译必须 `-w` 到源码根 |
| 源码编译太慢/太占内存 | 4 核 7 GB 机器 maven 编译约 4 分钟 | 用预构建 jar 镜像：`docker build -f docker/foray-server/Dockerfile.prebuilt -t foray-oa-server:local <临时目录>` |
| MySQL 日志报 `Table 'system_menu' doesn't exist` | 没有先执行 `docker/fetch-platform-schema.sh`，`docker/mysql/init/` 缺少 `00-yudao-schema.sql` | 下载平台表 SQL 后 `docker compose down -v` 再 `up -d`（空卷才会跑 initdb）；或按上一节手工导入 |

> 管理员账号密码只从部署方保密渠道获取；**不要把真实口令写进 README、工单或提交记录**。
> 业务接口前缀是 `/admin-api/foray/...`（如 `/admin-api/foray/schedule/page`），不是按模块名分的前缀。

### 5. 升级、备份恢复与回滚

```bash
# 升级前先备份（示例；把 <root-pass> 换成从部署文件读取的值，避免写入 shell 历史）
docker compose --env-file .env.nas -f docker-compose.yml -f docker-compose.nas.yml exec -T mysql \
  sh -c 'mysqldump --default-character-set=utf8mb4 -uroot -p"$MYSQL_ROOT_PASSWORD" --routines --triggers --single-transaction foray_oa' \
  | gzip > db-backup/foray_oa-$(date +%Y%m%d).sql.gz

git pull
docker compose --env-file .env.nas -f docker-compose.yml -f docker-compose.nas.yml up -d --build
```

- 增量迁移（带 `-- DOWN` 段的脚本，如 `foray_attendance_rule_grades.sql`、`foray_attendance_week_team_menu.sql`）不能整文件执行：先只执行 UP 段，
  验证通过后再继续；失败则执行 DOWN 并恢复备份。完整的备份 → UP → 校验 → 失败注入 → DOWN →
  再 UP → 旧镜像回退演练与证据要求见 [`docs/release-verification.md`](docs/release-verification.md)。
- 容器失败或升级后不健康：保留日志并回到旧镜像（回滚前先确认 DB 迁移已按 DOWN 回退或备份已恢复）；
  数据卷备份保留到验证通过后再清理。
- 验证/演练必须在**隔离环境**（临时 Compose project、临时卷、合成数据）进行，不改生产、不使用生产
  secrets；生产上的执行仍需人工按变更单确认。

### 6. 已知限制与 CI 覆盖

- 现有 `backend-ci.yml` 只跑本项目自有域单测（`cn.iocoder.yudao.module.foray.**.*Test`），不跑全量
  `mvn test`：上游 `yudao-codegen` 的 3 个红用例与本次改动无关，但不能因此认为全部模块有回归保护；
  改 `yudao-framework` 时需自行补验证。
- `foray-server` 的 MyBatis 加密密钥已改为 `FORAY_ENCRYPTOR_PASSWORD` 注入并在启动时校验（见上文
  「安全边界与已知限制」）；升级既有库前必须确认该环境变量与库中既有密文匹配，轮换前先重写密文。
- Docker 构建与 Compose 栈由 `.github/workflows/release-verify.yml` 在 Actions 的临时隔离环境验证；
  本机若没有 docker 组权限则不能以本机结果替代，详见 `docs/release-verification.md` 的「待证」清单。
