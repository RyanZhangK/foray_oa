# Foray OA

Foray 战队的队内 OA：把「谁什么时候在实验室、谁要去哪场赛事、谁垫钱买了什么」这三件事
放进一个系统里。后端是 yudao-cloud 基座上的 Java 单体，前端是一套暗色 Vue 3 界面。

<p>
  <img alt="license" src="https://img.shields.io/badge/license-MIT-blue.svg">
  <img alt="java" src="https://img.shields.io/badge/Java-17-orange.svg">
  <img alt="spring boot" src="https://img.shields.io/badge/Spring%20Boot-3.5.16-6DB33F.svg">
  <img alt="vue" src="https://img.shields.io/badge/Vue-3-42B883.svg">
  <img alt="release" src="https://img.shields.io/badge/version-0.1.0-informational.svg">
</p>

![概览页](docs/images/overview.png)

![考勤页](docs/images/attendance.png)

构建与测试状态：[仓库 Actions 总览](https://github.com/RyanZhangK/foray_oa/actions) · [本地质量门](#4-质量门)。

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

- 日程增删改查；接口支持时间区间、状态与 `projectId` 条件。独立项目筛选入口及「项目」与「赛季」的产品区分仍待决，不能把赛季筛选当作项目筛选已交付。
- 「我的日程」与「日程列表」两套视图
- 日程提醒：按分钟扫描待提醒日程，到点推站内信
- 权限收敛：列表按可见范围过滤，不能看到无权访问的日程

### 考勤 `attendance`

- 签到 / 签退记录支持一天多段；不在本轮文档维护中更改网页签到签退入口、计时或权限。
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

> 想跳过手工准备数据库与依赖，直接用 [Docker 方式](#docker-方式) 起全套。

### 1. 建库与导入 SQL

- **全新隔离库**：从仓库根按[手工初始化](sql/mysql/README.md#新库手工初始化)建空库 `foray_oa`，用 `bash docker/fetch-platform-schema.sh` 下载或核验固定提交的上游平台 SQL，再依次导入平台表、[8 张最小 BPM 兼容表](docker/mysql/init/README.md#执行顺序)和七个 Foray 基础文件。采购资金文件 `foray_procurement_finance.sql` 必须紧跟采购基础文件，不能漏导；保持 `utf8mb4` 客户端编码。
- **首次启动应用前**：检查并应用[缺失的增量 UP](sql/mysql/README.md#首次启动前的增量清单)。基础考勤脚本已有阈值结构和 3043，但不覆盖采购对账、公告、假勤申请、组织、通知所需的全部增量。
- **已有库**：不要重放平台/基础建表和种子。先停写、备份、在隔离副本实测恢复并核对已应用项，再选择已审核的增量；合并文件按第一个 `-- DOWN` 切分，**禁止整文件导入**。3043 只定义权限、不授角色；财务/维护角色和 25710 的权限变化、资金无 DOWN 的恢复约束见[迁移说明](sql/mysql/README.md#6-增量迁移)。

### 2. 后端

`foray-server` 是本工程唯一的可执行单体，`-am` 会把依赖模块一起编进来：

```bash
export JAVA_HOME=/path/to/jdk-17
export PATH="$JAVA_HOME/bin:/path/to/maven/bin:$PATH"

mvn -B -pl foray-server -am -DskipTests package
```

- 端口固定 **48080**（只在 `application.yaml` 里定义，profile 不得覆盖）
- 健康检查：`curl http://127.0.0.1:48080/actuator/health`
- 接口文档（knife4j）：`http://127.0.0.1:48080/doc.html`
- 本地默认配置在 `foray-server/src/main/resources/application-local.yaml`：
  MySQL `127.0.0.1:3306/foray_oa`、Redis `127.0.0.1:6379`、`mock-enable: true`。
  `local` 的数据库用户名默认是 `root`；在隔离库为应用准备专用账号，再用外置配置覆盖 `spring.datasource.dynamic.datasource.master.username`。数据库口令可用 `FORAY_DB_PASSWORD`；Redis 有密码时给 `local` 显式配置 `spring.data.redis.password`（例如 `SPRING_DATA_REDIS_PASSWORD`），`FORAY_REDIS_PASSWORD` 的映射在 `nas`。外置文件通过 `SPRING_CONFIG_ADDITIONAL_LOCATION` 指定实际 `file:` 路径，不会自动读取 `.env` 或任意 `*.local.yaml`。
- 本地启动前通过受控环境或权限 600 外置配置提供合法密钥。以下一次性示例只用于可丢弃的新库；要保留数据或连接已有库，必须保留并复用匹配密文的原密钥：

```bash
FORAY_ENCRYPTOR_PASSWORD="$(openssl rand -hex 16)" \
  java -jar foray-server/target/foray-server.jar --spring.profiles.active=local
```

  启动校验会拒绝空值、`change-me`/`change_me` 占位和非 16/24/32 字节值（不输出密钥）；
  `FORAY_XXL_JOB_ACCESS_TOKEN` 仅在 `FORAY_XXL_JOB_ENABLED=true` 时校验。

### 3. 前端

```bash
(cd foray-ui && npm ci)

# 开发：Vite 跑在 3000，/admin-api 代理到后端；另开终端运行构建
(cd foray-ui && npm run dev)

# 生产构建：产物在 foray-ui/dist
(cd foray-ui && npm run build)
```

开发期 `/admin-api` 默认代理到 `http://localhost:48080`。当前 Vite 配置在求值时直接读取进程的 `process.env.VITE_PROXY_TARGET`，**不会从 `.env.development.local` 读取代理目标**。如需切换，从仓库根显式给启动进程传值：

```bash
VITE_PROXY_TARGET=http://127.0.0.1:49081 npm --prefix foray-ui run dev
```

`49081` 只是非默认回环示例；先换成已确认的、获授权隔离后端实际端口，不连接生产。

> 在 inotify 数用满的 Linux 机器上，`npm run dev` 可能报 `EMFILE`，
> 用 `CHOKIDAR_USEPOLLING=1 npm run dev` 绕开。

### 4. 质量门

提交 PR 前，从仓库根跑下列最低本地检查；CI 可能另含真实数据库、浏览器和发布门禁，不能用本地通过代替：

```bash
# 后端：本项目自有域用例
mvn -B -pl foray-server -am \
  -Dtest='cn.iocoder.yudao.module.foray.**.*Test' \
  -Dsurefire.failIfNoSpecifiedTests=false test

# 前端（交互测试需要 Chrome/Chromium；不能把跳过当通过）
(cd foray-ui && npm ci && npm run typecheck && npm run lint && npm test && npm run build)
```

在 PR 的 **Checks** 里确认 **Maven 构建 + 单元测试（Java 17）** 与 **类型检查 + Lint + 构建（Node 20）**；发布验证、业务 QA 与实跑证据入口见[发布验证指南](docs/release-verification.md#1-自动验证入口)。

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

以下只适用于自有、获授权的隔离栈，从仓库根运行。在同一 Bash 中，先按[锁定隔离 Compose 目标](docs/release-verification.md#锁定隔离-compose-目标)准备并核验 `source_compose` 数组：明确项目名、专用环境文件、基础/覆盖文件；逐项确认容器名、宿主端口、卷、绑定目录、Docker context 与镜像标签（项目名不隔离固定镜像标签）。以下步骤沿用该目标，不用隐式 `.env` 或默认项目。只用权限 600 的未跟踪合成环境文件，不覆盖已有部署文件。

```bash
bash docker/fetch-platform-schema.sh && "${source_compose[@]}" up -d --wait mysql redis
```

- **仅新数据目录**会自动执行 `00-yudao-schema.sql`（固定上游平台表，脚本校验 SHA256）→ `01-yudao-bpm-schema.sql`（最小 BPM 表）→ 七份 Foray 初始 SQL（含采购资金）。核对 MySQL 日志，并按[初始化说明](docker/mysql/init/README.md)及[增量清单](sql/mysql/README.md#首次启动前的增量清单)在启动应用前补所需 UP。卷已初始化或仅部分导入时不得假定重新 `up` 会重新导入。
- 确认迁移完成后执行 `"${source_compose[@]}" up -d --build --wait`。用 `"${source_compose[@]}" port ui 80` 核对 UI 的隔离宿主地址和端口后再访问；后端直连默认仅本机；`"${source_compose[@]}" ps` 应显示四个服务 `healthy`，`"${source_compose[@]}" exec -T server curl -fsS http://127.0.0.1:48080/actuator/health` 应返回 `"status":"UP"`，并验证 BPM 和关键业务，不以健康探针替代。
- 使用 `nas` profile，且无更高优先级的 Spring 配置覆盖时，Compose 设置的 `FORAY_SECURITY_MOCK_ENABLE=false` 会关闭 mock 登录；核验实际 profile、有效属性及[授权负例](docs/security-baseline-checklist.md#1-账号初始化)，未确认则停止。禁止将 `local` 用作部署或对其它机器可达的 profile。nginx 托管前端，`/admin-api/` 代理到容器，`index.html` 不缓存、带 hash 的静态资源长缓存。只在授权目标初始化管理员并更换初始口令；真实 `.env`、主机地址和口令不进仓库、日志或工单。
- 已有库按[备份与恢复](docs/release-verification.md#已有库升级前置)，不是新建库流程；禁止把带 DOWN 的整份 SQL 导入。

### 传统 jar 方式

先按[数据库说明](sql/mysql/README.md)准备新库或已升级的库及运行账号，并从受控环境注入连接地址、口令与合法密钥，再构建和启动：

```bash
mvn -B -pl foray-server -am -DskipTests package
# 产物约 200 MB（fat jar）
java -jar foray-server/target/foray-server.jar --spring.profiles.active=nas
```

`nas` profile 默认连接 Compose 服务名；传统 jar 不在 Compose 网络时须配置实际连接地址。下表混合了 Compose 变量与应用变量，绑定/映射只影响 Compose，不会改变 jar 的 48080 监听端口：

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `FORAY_CONTAINER_PREFIX` | `foray-` | compose 容器名前缀；隔离演练设不同前缀避免重名 |
| `FORAY_HTTP_BIND` / `FORAY_HTTP_PORT` | `0.0.0.0` / `8080` | 前端 nginx 入口；TLS 由外部反向代理终止 |
| `FORAY_SERVER_BIND` / `FORAY_SERVER_PORT` | `127.0.0.1` / `48080` | 后端直连（默认仅本机）；NAS 覆盖层禁用 |
| `FORAY_MYSQL_BIND` / `FORAY_MYSQL_PORT` | `127.0.0.1` / `3306` | MySQL 宿主映射；NAS 覆盖层不暴露 |
| `SPRING_PROFILES_ACTIVE` | `nas` | 后端 Spring profile |
| `MYSQL_ROOT_PASSWORD` | 必填 | MySQL root 口令（compose 强制要求，示例值必须改） |
| `FORAY_DB_NAME` | `foray_oa` | 保持默认库名；部分 SQL 有 `USE foray_oa;` |
| `FORAY_DB_USERNAME` / `FORAY_DB_PASSWORD` | `foray` / Compose 必填 | 使用应用账号；不要使用 root |
| `FORAY_REDIS_PASSWORD` | 空 | Redis 口令；基础模板非空时启用 requirepass，留空仅限本机/内网调试；NAS 覆盖层强制要求 |
| `FORAY_ENCRYPTOR_PASSWORD` | 必填 | MyBatis 加密字段 AES 密钥；非空、非占位，UTF-8 字节长度 16/24/32；须与库中既有密文匹配；轮换须另行规划与验证 |
| `FORAY_XXL_JOB_ACCESS_TOKEN` | 空（仅禁用时） | XXL-Job 通讯令牌；`FORAY_XXL_JOB_ENABLED=true` 时必填，拒绝空值、示例占位与上游历史公开默认值 |
| `FORAY_XXL_JOB_ENABLED` | `false` | XXL-Job 调度中心；默认关闭 |
| `FORAY_IN_PROCESS_JOB_ENABLED` | `true` | 进程内调度器（提醒与周结算），不能与 XXL-Job 同时开启 |
| `FORAY_DEPLOY_ROOT` | 仅 NAS | NAS 覆盖层的数据卷/日志宿主根目录；基础 compose 不读取 |
| `FORAY_DB_HOST` / `FORAY_DB_PORT` | `mysql` / `3306` | 后端连接地址（compose 服务名，非宿主变量） |
| `FORAY_REDIS_HOST` / `FORAY_REDIS_PORT` / `FORAY_REDIS_DATABASE` | `redis` / `6379` / `0` | 后端 Redis 连接（compose 服务名） |
| `FORAY_SECURITY_MOCK_ENABLE` | `false` | Compose 向容器设置为 `false`；正常 `nas` 且无更高优先级覆盖才据此判定，部署必须关 |

> **安全边界与已知限制**：Compose 模板固定注入 `FORAY_SECURITY_MOCK_ENABLE=false`，
> 但实际 Spring 属性受 profile 和覆盖配置影响。`nas` 映射该变量；`local` 文件直接设置 `mock-enable: true`，
> 不得用于部署或任何外部可达实例。放行前核对生效值，并在授权隔离实例验证伪造身份请求被拒绝；检查方式见[安全基线](docs/security-baseline-checklist.md#1-账号初始化)。
> `foray-server` 已不内置加密密钥/XXL 令牌：`FORAY_ENCRYPTOR_PASSWORD` 为启动必填
> （非空、非占位，UTF-8 字节长度 16/24/32）；`FORAY_XXL_JOB_ACCESS_TOKEN` 仅在启用 XXL-Job 时必填
> （拒绝空值、示例占位与上游历史公开默认值）。校验失败只报告属性名/长度，不回显值。
> 上游基座模块（`yudao-module-system`/`infra`/`bpm`）的模板 `application.yaml` 仍保留上游模板默认值；
> 运行入口 `foray-server` 使用自己的外置配置，部署不得把这些模板默认值当作运行配置。
>
> **密文兼容与轮换前置**：库中既有加密字段若由原密钥加密，直接更换
> `FORAY_ENCRYPTOR_PASSWORD` 会让旧密文无法解密；框架没有自动轮换。升级应保持匹配的密钥，
> 任何密钥轮换需独立批准、备份和兼容演练。仅在新库生成随机密钥：`openssl rand -hex 16`（32 个 ASCII 字符），
> 只写入权限 600 的未跟踪部署文件并单独保管。`docker-compose.yml` 只做透传、不内置默认值；
> NAS 模板 `.env.nas.example` 尚未列出该变量，升级前必须在实际部署 env 中补齐（避免空值启动失败，
> 且须与库中密文匹配）。验证只用合成数据，不读取真实库。
>
> 真实口令、真实主机名/内网地址、真实部署根目录只写入未跟踪的 `.env` / `.env.nas` / 部署文件
> （权限 600），**不要**写进 README、示例模板或提交记录。`FORAY_SECURITY_MOCK_ENABLE` 等变量
> 与 `application-nas.yaml` 的 `FORAY_*` 占位一一对应；compose 额外注入了 `FORAY_DB_HOST=mysql`、
> `FORAY_DB_PORT=3306`、`FORAY_REDIS_HOST=redis` 等容器内地址。

单独部署 jar 时，前端静态服务需将 `/admin-api/` 转发至后端（同机示例 `127.0.0.1:48080`）；保留 TLS、认证及最小暴露边界。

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
| [`docs/issue-5-reliability-contract.md`](docs/issue-5-reliability-contract.md) | Issue #5 可靠性契约（保留裁决与验收口径；原时点状态） |
| [`docs/issue-6-business-loop-contract.md`](docs/issue-6-business-loop-contract.md) | Issue #6 业务闭环契约（公告、两期假勤、权限与验收；原时点状态） |
| [前端交互测试](foray-ui/tests/README.md) | Chrome/mock 本地测试入口；不代替隔离业务 QA |
| [`docs/release-audit.md`](docs/release-audit.md) | 首次开源发布的安全与规范审计记录（2026-12-04，历史记录） |

网页签到签退与 Phase 4 不在本轮清洗或交付范围。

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

数据库、缓存、后端与 UI nginx 同机运行，外部反向代理终止 TLS。访问示例用 `<NAS_HOST>` 占位。下文仅写配置差异和核对步骤，不构成执行授权；升级/接管既有库先按[发布恢复流程](docs/release-verification.md#已有库升级前置)验证。路径以 `/path/to/foray-oa` 占位。

| 项 | 仓库默认 `docker-compose.yml` | NAS 覆盖层 `docker-compose.nas.yml` |
| --- | --- | --- |
| 环境变量 | `.env`（仓库根，`cp .env.example`） | `.env.nas`（同样在仓库根，`cp .env.nas.example`） |
| 端口 | UI `8080` | UI `18080`（宿主 80/443 归面板，不能占） |
| MySQL 字符集 | `utf8mb4_unicode_ci` | `utf8mb4_bin`（平台表按 `utf8mb4_bin` 建；两边不一致会让菜单名排序/比较漂移） |
| Redis | 可选口令；留空仅限自用本地 | 带 `requirepass`（由 `FORAY_REDIS_PASSWORD` 注入） |
| 数据卷 | 命名卷（跟随 Compose 项目身份；切项目可能挂到新空卷） | 宿主绑定挂载到 `FORAY_DEPLOY_ROOT/data/` |
| 宿主 MySQL / Redis 端口 | MySQL 默认仅本机映射；Redis 不映射 | 均不映射 |
| 日志 | 容器 json-file 默认 | 轮转 `max-size=50m / max-file=3` |

### 0. 目录约定（在 NAS 上）

Compose 文件及构建上下文保留在仓库根；`FORAY_DEPLOY_ROOT` 指向另行核对的持久化根目录，其下使用 `data/mysql`、`data/redis`、`logs`。`.env.nas` 用权限 600 保存，不入库。已有部署可能另有旧 jar、静态产物及挂载，先盘点、备份，不按新路径覆写。

### 1. 准备环境变量

首次部署按 [`.env.nas.example`](.env.nas.example) 准备权限 600 的 `.env.nas`，替换占位值，补 `FORAY_ENCRYPTOR_PASSWORD`（模板未列）；启用 XXL-Job 时还须补 `FORAY_XXL_JOB_ACCESS_TOKEN`。已有部署不要覆盖 env/挂载，不要生成与旧密文不匹配的密钥。管理员与真实库口令通过部署方的保密渠道管理；不要提交、回显或把真实地址写进文档。

### 2. 起库、初始化

以下在获授权的**独立本地或专属 runner** 用 NAS 覆盖层预演，不执行真实 NAS 操作。用[锁定隔离 Compose 目标](docs/release-verification.md#锁定隔离-compose-目标)的 NAS 组合设置 `source_compose`；确认 `FORAY_DEPLOY_ROOT` 是隔离目录，且所有卷、绑定目录、容器名、端口和镜像标签均不与其它栈共用：

```bash
bash docker/fetch-platform-schema.sh &&
  "${source_compose[@]}" up -d --wait mysql redis
```

首次起库按[初始化顺序](docker/mysql/init/README.md#执行顺序)执行至采购资金和各基础表。应用启动前按[增量清单](sql/mysql/README.md#首次启动前的增量清单)执行审核后的缺失 UP，使用同一组 NAS Compose 参数。已有卷不要重放基础种子或删卷重来。

### 3. 重建产物并接管容器

NAS 覆盖层为四个服务加日志轮转（`50m` / `3`），前端镜像以仓库根为构建上下文。仅在新隔离栈初始化完毕后执行下例。接管既有部署须先标记旧镜像/卷、隔离恢复演练并获授权；端口冲突时确认所属项目并协调窗口，不自动停止或移除现有容器。

```bash
"${source_compose[@]}" up -d --build --wait
```

### 4. 验证

```bash
# 用已核对的同一目标。ui 绑定的宿主端口从该项目的实际映射读取。
"${source_compose[@]}" exec -T server curl -fsS http://127.0.0.1:48080/actuator/health
"${source_compose[@]}" port ui 80
"${source_compose[@]}" ps
```

后端应为 `UP`；用上一步核对的隔离宿主地址和端口访问 UI 并确认 HTTP 200、四个服务均 `healthy`；再用受控测试账号验证登录、权限和 BPM，日志和截图不含口令。访问 `http://<NAS_HOST>:18080/`（以实际映射为准），外部反向代理负责 HTTPS；容器本身不提供 TLS。UI nginx 代理 `/admin-api/`，不通过它公开后端 `/doc.html`；不要为调试开放后端、数据库或 Redis 到公网。

#### 排障：构建阶段的已知坑

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| `load metadata ... docker.fnnas.com ... 401 Unauthorized`（基础镜像探测） | fnOS 给 dockerd 配的 `registry-mirrors` 来自面板内核模块，不在 `daemon.json` 里；对 BuildKit 的 HEAD 探测返回 401 | ① 本仓库 Dockerfile 不写 `# syntax=` 指令；② 先手动 `docker pull` 全部基础镜像（`maven:3.9-eclipse-temurin-17`、`eclipse-temurin:17-jre`、`node:20-alpine`、`nginx:1.27-alpine`、`mysql:8.0`、`redis:7-alpine`），本地有镜像后 build 不再探测 |
| `void cannot be dereferenced`（`ApiAccessLogFilter`） | 根 `lombok.config` 的 `config.stopBubbling = true` 与 `lombok.accessors.chain = true` 依赖构建目录层级 | 用源码根目录构建（compose 会把 `.` COPY 进去）；手工编译必须 `-w` 到源码根 |
| 源码编译太慢/太占内存 | 4 核 7 GB 机器 maven 编译约 4 分钟 | 可用预构建 jar 的 `docker/foray-server/Dockerfile.prebuilt`；仍须在专属 daemon/runner 或使用已核验的独立标签，不能覆盖共享标签 |
| MySQL 日志报 `Table 'system_menu' doesn't exist` | 没有先执行 `docker/fetch-platform-schema.sh`，`docker/mysql/init/` 缺少 `00-yudao-schema.sql` | 保留日志并确认卷归属、是否有数据；补验平台 SQL。只对明确可丢弃的隔离环境换空卷重试；已有库走恢复或专项修复，不删卷、不盲目重放 |

> 管理员账号密码只从部署方保密渠道获取；**不要把真实口令写进 README、工单或提交记录**。
> 业务接口前缀是 `/admin-api/foray/...`（如 `/admin-api/foray/schedule/page`），不是按模块名分的前缀。

### 5. 升级、备份恢复与回滚

不要用 `git pull && compose up` 代替升级方案。先固定目标提交、旧镜像和配置，核对挂载与数据库身份、密文兼容、权限种子及 BPM 在途任务；停写、备份并在独立实例验证可恢复。按[发布验证指南](docs/release-verification.md#3-备份恢复迁移与失败回滚演练)选择已演练的 UP、反向迁移或备份恢复；失败先保全数据和日志，不自动 DOWN，不删除数据卷。只有数据库与配置兼容后才启动真实旧镜像复验。

### 6. 已知限制与 CI 覆盖

- Foray 自有域测试不等于全量上游测试或真实 MySQL 并发；不要把跳过视为通过。查[实际自动验证入口和证据](docs/release-verification.md#1-自动验证入口)，以本次 SHA/尝试对应的运行结果为准。
- 基础/NAS `config -q` 只是静态检查。无 Docker 权限不能声明 Compose 启动、真实业务、迁移或镜像回退已验证；目标环境的轮换与 HTTPS 仍需授权核对，见[安全基线检查表](docs/security-baseline-checklist.md)。
