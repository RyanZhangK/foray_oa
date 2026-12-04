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

- JDK 17（Temurin 已验证）
- Maven 3.9+
- Node.js 20+ 与 npm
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

**平台表**（`system_*` / `infra_*` / `bpm_*`，含 `system_users`、`system_menu`、`system_role`）
由 yudao 基座提供，本仓库不含这部分建表脚本。请从 yudao 上游对应的初始化 SQL 导入到
`foray_oa` 库，例如：

```bash
mysql --default-character-set=utf8mb4 -uroot -p foray_oa < ruoyi-vue-pro.sql
```

**Foray 三个业务域**的表与种子：

```bash
cd sql/mysql
for f in foray_schedule.sql foray_attendance.sql foray_procurement.sql \
         foray_schedule_menu.sql foray_schedule_notify.sql; do
  mysql --default-character-set=utf8mb4 -uroot -p foray_oa < "$f"
done
```

`--default-character-set=utf8mb4` 不能省，否则中文注释与菜单名会被写成乱码。
脚本都是可重复执行的（`CREATE TABLE IF NOT EXISTS` / `INSERT IGNORE`），重复导入无副作用。
表结构约定与增量迁移写法见 [`sql/mysql/README.md`](sql/mysql/README.md)。

> `sql/mysql/foray_attendance_rule_grades.sql` 是**增量迁移**（文件末尾带 `-- DOWN` 回滚段），
> 不要整个文件丢进去执行，先切出 UP 段，写法见上面那份 README。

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
  **若本机 MySQL 口令不是 `123456`，请改这个文件，或另建 `application-local.local.yaml` 覆盖**
  （`*.local.*` 已在 `.gitignore` 里，不会误提交）。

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
VITE_PROXY_TARGET=http://192.0.2.10:48080   # 换成你自己的地址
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
├── docs/                          # 架构基线、设计说明、规格与接口契约
├── Dockerfile                     # 后端镜像（多阶段）
├── docker-compose.yml             # MySQL + Redis + server + ui 一键起
└── pom.xml                        # 根 POM（revision = 2026.11-SNAPSHOT）
```

模块规则（详见 [`docs/architecture/baseline.md`](docs/architecture/baseline.md)）：

- 三个自建域的 `-server` **互不依赖**，跨域调用只走对方的 `-api`；
- 只有 `foray-server` 依赖各 `-server` 并打可执行 jar；
- `yudao-*` 是上游基座模块，尽量不改，改了就写清理由。

## 部署

### Docker 方式

```bash
cp .env.example .env      # 改掉里面的口令，.env 不入库
docker compose up -d --build
# 前端 http://localhost:8080   后端直连 http://localhost:48080
```

- MySQL 首次启动时会自动执行 `docker/mysql/init/` 下的脚本；
  **平台表仍需先导入**（见 `docker/mysql/init/README.md`）；
- 后端容器用 `nas` profile，所有连接参数走环境变量（`FORAY_DB_*` / `FORAY_REDIS_*`），
  日志挂在宿主 `./logs`；
- 前端由 nginx 托管，`/admin-api` 反代到后端容器，`index.html` 不缓存、带 hash 的
  assets 长缓存。

### 传统 jar 方式

```bash
mvn -B -pl foray-server -am -DskipTests package
# 产物约 200 MB（fat jar）
java -jar foray-server/target/foray-server.jar --spring.profiles.active=nas
```

`nas` profile 与 `local` 的区别只有连接目标与生产开关，全部从环境变量读取：

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `FORAY_DB_HOST` / `FORAY_DB_PORT` | `mysql` / `3306` | 数据库地址 |
| `FORAY_DB_NAME` | `foray_oa` | 库名 |
| `FORAY_DB_USERNAME` / `FORAY_DB_PASSWORD` | `foray` / 空 | 数据库账号 |
| `FORAY_REDIS_HOST` / `FORAY_REDIS_PORT` | `redis` / `6379` | Redis 地址 |
| `FORAY_REDIS_PASSWORD` / `FORAY_REDIS_DATABASE` | 空 / `0` | Redis 口令与库号 |
| `FORAY_SECURITY_MOCK_ENABLE` | `false` | mock 登录开关，生产必须关 |
| `FORAY_IN_PROCESS_JOB_ENABLED` | `true` | 进程内调度器（提醒与周结算） |

反向代理到单个后端实例时，只需把 `/admin-api/` 转给 `127.0.0.1:48080`。

## 文档

| 文档 | 内容 |
| --- | --- |
| [`docs/architecture/baseline.md`](docs/architecture/baseline.md) | 版本矩阵、模块结构、依赖硬约束、构建与启动 |
| [`docs/design/designers-note.md`](docs/design/designers-note.md) | 界面设计的取舍与理由 |
| [`docs/dev/threshold-grades-spec.md`](docs/dev/threshold-grades-spec.md) | 考勤阈值分级的设计规格 |
| [`docs/dev/threshold-grades-api-contract.md`](docs/dev/threshold-grades-api-contract.md) | 阈值分级接口契约 |
| [`sql/mysql/README.md`](sql/mysql/README.md) | 建表约定、索引命名、增量迁移写法 |
| [`docs/release-audit.md`](release-audit.md) | 首次开源发布的安全与规范审计记录 |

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