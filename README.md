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
## 部署到 NAS（RyanNAS）

目标主机 `10.126.126.5`（RyanNAS，Debian 12，fnOS），数据库、缓存与后端**全部跑在这台主机**上，
前端由同一台主机的 nginx 托管。与上面的 `docker-compose.yml` 相比，这里多一层 compose override：

| 项 | 仓库默认 `docker-compose.yml` | NAS 实际用法 |
| --- | --- | --- |
| 环境变量 | `.env`（仓库根，`cp .env.example`） | `.env.nas`（同样在仓库根，`cp .env.nas.example`） |
| 端口 | UI `8080` | UI `18080`（宿主 80/443 归 fnOS 面板，不能占） |
| MySQL 字符集 | `utf8mb4_unicode_ci` | `utf8mb4_bin`（yudao 平台表按 `utf8mb4_bin` 建的，两边不一致会让菜单名排序/比较漂移） |
| Redis | 无口令 | 带 `requirepass` |
| 数据卷 | 命名卷（跟着 compose 项目走，仓库一换目录就丢） | 宿主绑定挂载到 `/vol1/1000/foray-oa/data/` |
| 对外暴露的库端口 | 绑定 `127.0.0.1:3306` | 不暴露 |

### 0. 目录约定（在 NAS 上）

```text
/vol1/1000/foray-oa/
├── env/foray.env         真实口令（= .env.nas，权限 600，不进版本库）
├── compose/              仓库 docker-compose.yml + docker-compose.nas.yml 的副本
├── app/                  foray-server-v2.jar（旧 jar 方式留下的，接管后不再使用）
├── web/dist/             前端静态产物（ui 容器挂载）
├── logs/                 后端日志（server 容器挂载）
├── data/mysql/           MySQL 数据卷（必须先于旧容器备份！）
├── data/redis/           Redis 数据卷
├── .build-m2/            Maven 本地仓库缓存（可选，加速重建）
└── backup-*/             接管前的库与 jar 备份
```

### 1. 准备环境变量

```bash
cp .env.nas.example .env.nas
# 改掉里面的 CHANGE-ME；FORAY_MYBATIS_ENCRYPTOR_PASSWORD 一旦写进数据就不能再改
# 接管已有库的部署直接复用原 env/foray.env，不要新生成口令（新口令对不进旧库里的账号与密文）
```

### 2. 起库、建账号、导入 SQL

```bash
docker compose --env-file .env.nas -f docker-compose.yml -f docker-compose.nas.yml up -d mysql redis

# 平台表（yudao 上游，仓库不含）先导入
docker compose --env-file .env.nas -f docker-compose.yml -f docker-compose.nas.yml exec -T mysql \
  mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_ROOT_PASSWORD" foray_oa < ruoyi-vue-pro.sql

# Foray 三个业务域
cd sql/mysql
for f in foray_schedule.sql foray_attendance.sql foray_procurement.sql \
         foray_schedule_menu.sql foray_schedule_notify.sql foray_single_tenant_cleanup.sql; do
  docker exec -i foray-mysql mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_ROOT_PASSWORD" foray_oa < "$f"
done
```

> **已用「传统 jar 方式」手工建过库的旧部署不要重复走这一段。** 那套库的 `foray_*` 表已经齐全
> （其中 `foray_attendance_rule` 带档位列），重复导入 `foray_attendance.sql` 的 `CREATE TABLE IF NOT EXISTS`
> 不会改已有表，但后续运维容易误判库结构来源。这类部署只需按下面第 3–5 步**接管容器**。

### 3. 重建产物并接管容器

> json-file 日志轮转：本仓库 compose 未配置 `logging`，长期运行会把日志写满分区。
> `docker-compose.nas.yml` 已给四个服务加 `max-size=50m / max-file=3`；旧容器接管后同样生效。
> 另外，接管场景里旧的 `foray-nginx` 不在 compose 的容器标签下，`up -d` 不会替换它，
> 会先撞上 `Bind for 0.0.0.0:18080 failed: port is already allocated`，需要手工 `docker rm -f foray-nginx` 后再 `up -d`。

> 接管旧容器前先备份库：`docker exec foray-mysql mysqldump --default-character-set=utf8mb4 \
>   -uroot -p"$ROOT_PASSWORD" --routines --triggers --single-transaction foray_oa | gzip > db-backup/foray_oa-$(date +%Y%m%d).sql.gz`，
> 并保留 `app/foray-server-v2.jar` 与旧 `compose/`，以便回滚。

```bash
docker rm -f foray-nginx 2>/dev/null || true   # 仅接管旧部署时需要：旧 nginx 不在 compose 标签下，会占着 18080
docker compose --env-file .env.nas -f docker-compose.yml -f docker-compose.nas.yml up -d --build
```

`--build` 会以 NAS 上的新 compose 重建 `foray-server` / `foray-ui` 两个容器，**连同接管的旧容器一起替换**：
旧容器（`eclipse-temurin:21-jre` + `java -jar /app/foray-server-v2.jar` + 宿主挂载）被换成本仓库
`Dockerfile` 打出的镜像；库与 Redis 容器配置不变，要重启也是在 `up -d` 里原地重建。

### 4. 验证

```bash
curl -fsS http://127.0.0.1:48080/actuator/health     # {"status":"UP"}
curl -fsS -o /dev/null -w '%{http_code}\n' http://127.0.0.1:18080/  # 前端 200
# 登录接口冒烟：账号 admin / 口令见 README「测试账号」或运维发放
curl -fsS -X POST http://127.0.0.1:18080/admin-api/system/auth/login \
  -H 'Content-Type: application/json' -H 'tenant-id: 1' \
  -d '{"username":"admin","password":"<pass>"}'
```

访问地址：`http://10.126.126.5:18080/`，后端直连 `http://10.126.126.5:48080/`，
接口文档 `http://10.126.126.5:18080/doc.html`。

#### 排障：构建阶段的三个已知坑（fnOS 上的 on-site 记录）

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| `load metadata ... docker.fnnas.com ... 401 Unauthorized`（`docker/dockerfile` 或基础镜像） | fnOS 给 dockerd 配的 `registry-mirrors`（`docker.fnnas.com`）来自 fnOS 内核模块，**不在** `daemon.json` 里，改不了；它对 BuildKit 的 HEAD 探测返回 401 | ① Dockerfile 不要写 `# syntax=` 指令（本仓库已去掉）；② 先手动 `docker pull` 一遍全部基础镜像（`maven:3.9-eclipse-temurin-17`、`eclipse-temurin:17-jre`、`node:20-alpine`、`nginx:1.27-alpine`、`mysql:8.0`、`redis:7-alpine`），本地有镜像后 build 不再探测 |
| `void cannot be dereferenced`（`ApiAccessLogFilter`） | 根 `lombok.config` 的 `config.stopBubbling = true` 与 `lombok.accessors.chain = true` 就是靠构建目录层级生效；如果用 `docker run -v <源码>:/build` 这类方式在容器里编译，源码没进镜像层，请确认工作目录是**源码根目录**（含 `lombok.config`） | 正常 `docker compose build` 会把源码与 `lombok.config` 一起 COPY，不受影响；手工编译必须 `-w` 到源码根 |
| 源码编译在 NAS 上太慢/太占内存 | 4 核 7 GB，maven 编译约 4 分钟 | 用预构建 jar 镜像：先把 `foray-server/target/foray-server.jar` 放进一个只含它的临时目录，再 `docker build -f docker/foray-server/Dockerfile.prebuilt -t foray-oa-server:local <临时目录>` |

> 登录冒烟：`admin` / `admin123`（上游种子账号，**部署后应立即改口令**）。
> 业务接口前缀是 `/admin-api/foray/...`（如 `/admin-api/foray/schedule/page`），不是按模块名分的前缀。

### 5. 升级

```bash
git pull
docker compose --env-file .env.nas -f docker-compose.yml -f docker-compose.nas.yml up -d --build
```

数据库有增量迁移时（`sql/mysql/*_rule_grades.sql` 这类带 `-- DOWN` 段的文件），先 `head -N` 切出 UP 段再执行，
**不要**整个文件重定向进 mysql。
