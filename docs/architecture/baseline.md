# Foray OA 后端基线（Phase 1 工程骨架）

## 1. 版本矩阵

| 组件 | 版本 | 说明 |
| --- | --- | --- |
| 上游基座 | yudao-cloud `master-jdk17@762b2531a2c6431a9d8cd589eaf72b2939dcf4c6` | 只读复用，不复刻源码 |
| 本工程 | `cn.iocoder.cloud:foray:${revision}`，`revision=2026.11-SNAPSHOT` | 根 pom |
| JDK | 17 | `java.version=17`，编译 `-parameters` |
| Spring Boot | 3.5.16 | `spring-boot-dependencies` |
| Spring Cloud | 2025.0.3 | `spring-cloud-dependencies` |
| Spring Cloud Alibaba | 2025.0.0.0 | 仅版本对齐（运行时 nacos 已关闭） |
| Flowable | 8.0.0 | bpm 模块工作流引擎 |
| MyBatis-Plus | 3.5.18.1 | `yudao-spring-boot-starter-mybatis` |
| JustAuth | 1.16.7 | 社交登录（飞书走 OAuth2 授权码） |
| Maven 插件 | compiler 3.14.0 / surefire 3.5.3 / flatten 1.7.2 / spring-boot 3.5.16 | 与上游一致 |

## 2. 工程结构与聚合范围

根 pom `modules` 恰好 9 个：

```
foray (cn.iocoder.cloud:foray:${revision})
├── yudao-dependencies            # 聚合入口（版本表 BOM，坐标与上游一致）
├── yudao-framework               # 聚合入口（yudao-common / 各 starter 由本地仓库提供）
├── yudao-module-system           # 聚合入口（-api / -server 复用不改）
├── yudao-module-infra            # 聚合入口（-api / -server 复用不改）
├── yudao-module-bpm              # 聚合入口（-api / -server 复用不改）
├── yudao-module-foray-schedule      # foray 日程（-api / -server）
├── yudao-module-foray-attendance    # foray 考勤（-api / -server）
├── yudao-module-foray-procurement   # foray 采购（-api / -server）
└── foray-server                  # 唯一可执行单体（fat jar，端口 48080）
```

- 五个 `yudao-*` 目录只是**聚合入口**（`packaging=pom`，不含上游源码）：对应构件由 toolchain 预装到本地仓库的 2026.11-SNAPSHOT 提供，根 pom 不做 `<scope>import</scope>` 自引用（同坐标 import 会被 Maven 判为 BOM 循环）。
- **不聚合** `yudao-gateway` / `yudao-module-oa` / `yudao-server`，也不引入任何上游业务模块。

## 3. 模块依赖规则（硬约束）

1. 跨模块调用**只依赖对方 `-api`**，禁止引用对方 `-server` 的实现类、DO、Mapper。
2. 各 `-server` 之间**零依赖**（schedule / attendance / procurement 互不 import）。
3. 禁止依赖 `yudao-module-oa-*`（不做 OA 平台二次开发）。
4. `foray-server` 是**唯一聚合点**：只它依赖各 `-server` 并打 fat jar；模块 `-server` 不加 `spring-boot-maven-plugin`。
5. `foray-server` 不直接使用 `-api` 的 Feign 客户端（单体部署，已排除 `spring-cloud-starter-openfeign`）。
6. 各 `-server` 提供且仅提供一个占位 `@AutoConfiguration`，并登记在
   `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`：

| 模块 | AutoConfiguration 全名 |
| --- | --- |
| schedule | `cn.iocoder.yudao.module.foray.schedule.framework.config.ForayScheduleConfiguration` |
| attendance | `cn.iocoder.yudao.module.foray.attendance.framework.config.ForayAttendanceConfiguration` |
| procurement | `cn.iocoder.yudao.module.foray.procurement.framework.config.ForayProcurementConfiguration` |

## 4. 构建命令

```bash
export JAVA_HOME=/path/to/jdk17
export PATH=$JAVA_HOME/bin:/path/to/maven/bin:$PATH
export MAVEN_OPTS=-Xmx2g

# 只构建可执行单体（含依赖模块）
mvn -B -Dmaven.repo.local=.dsh-tmp/fory-repo -pl foray-server -am -DskipTests package

# 全量构建
mvn -B -Dmaven.repo.local=.dsh-tmp/fory-repo -DskipTests package
```

产物：`foray-server/target/foray-server.jar`。

## 5. 启动命令

```bash
java -jar foray-server/target/foray-server.jar --spring.profiles.active=local
```

- 端口：**48080**（仅 `application.yaml` 定义，profile 不得覆盖）。
- 本地依赖：MySQL `127.0.0.1:3306/foray_oa`、Redis `127.0.0.1:6379`（见 `application-local.yaml`），建库建表见 [sql/mysql/README.md](../../sql/mysql/README.md)。
- 健康检查：`http://127.0.0.1:48080/actuator/health`。

## 6. 配置要点

| 配置 | 值 | 说明 |
| --- | --- | --- |
| `server.port` | `48080` | 唯一生效端口 |
| `spring.application.name` | `foray-server` | |
| `yudao.info.base-package` | `cn.iocoder.yudao` | 启动类扫描 `.server` + `.module`，覆盖 `cn.iocoder.yudao.module.foray.*` |
| `yudao.tenant.enable` | `false` | 单组织；表内 `tenant_id` 固定 `1` |
| `spring.cloud.nacos.discovery.enabled` / `spring.cloud.nacos.config.enabled` | `false` | 单体部署，不起注册中心/配置中心 |
| `xxl.job.enabled`（local） | `false` | 提醒类定时任务本地关闭，部署时再开 |

- 鉴权统一：接口方法上 `@PreAuthorize("@ss.hasPermission('foray:xxx:yyy')")`，权限标识按 `foray:<模块>:<动作>` 命名。
- 数据库脚本约定（租户 / 审计字段、索引命名、可重复执行）见 [sql/mysql/README.md](../../sql/mysql/README.md)。