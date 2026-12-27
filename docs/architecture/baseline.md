# Foray OA 后端基线

## 1. 版本矩阵

| 组件 | 版本 | 说明 |
| --- | --- | --- |
| 上游基座 | [yudao-cloud](https://github.com/YunaiV/yudao-cloud) `master-jdk17` | 工程起点参考提交 `762b2531a2c6431a9d8cd589eaf72b2939dcf4c6`；平台 SQL 另按[初始化说明](../../docker/mysql/init/README.md)固定并校验 |
| 本工程 | `cn.iocoder.cloud:foray:${revision}`，`revision=2026.11-SNAPSHOT` | 根 pom |
| JDK | 17 | `java.version=17`，编译 `-parameters` |
| Spring Boot | 3.5.16 | `spring-boot-dependencies` |
| Spring Cloud | 2025.0.3 | `spring-cloud-dependencies` |
| Spring Cloud Alibaba | 2025.0.0.0 | 仅版本对齐（运行时 nacos 已关闭） |
| Flowable | 8.0.0 | bpm 模块工作流引擎 |
| MyBatis-Plus | 3.5.18.1 | `yudao-spring-boot-starter-mybatis` |
| JustAuth | 1.16.7 | 上游社交登录依赖，不代表部署已启用 |
| Maven 插件 | compiler 3.14.0 / surefire 3.5.3 / flatten 1.7.2 / spring-boot 3.5.16 | 与上游一致 |

## 2. 工程结构与聚合范围

[根 POM](../../pom.xml) 的 `modules` 聚合如下；实际启用和依赖以各 POM 与运行配置为准：

```
foray (cn.iocoder.cloud:foray:${revision})
├── yudao-dependencies            # 聚合入口（版本表 BOM，坐标与上游一致）
├── yudao-framework               # 聚合 yudao-common 和框架 starter
├── yudao-module-system           # 本仓库保留上游 -api / -server 源码
├── yudao-module-infra            # 本仓库保留上游 -api / -server 源码
├── yudao-module-bpm              # 本仓库保留上游 -api / -server 源码
├── yudao-module-foray-schedule      # foray 日程（-api / -server）
├── yudao-module-foray-attendance    # foray 考勤（-api / -server）
├── yudao-module-foray-procurement   # foray 采购（-api / -server）
└── foray-server                  # 唯一可执行单体（fat jar，端口 48080）
```

- `yudao-dependencies` 为版本 BOM；`yudao-framework`、`system`、`infra`、`bpm` 的 reactor 子模块有本仓库维护的源码，不要求先安装一套外部 `2026.11-SNAPSHOT`。
- 不聚合独立的 `yudao-gateway` / `yudao-module-oa` / `yudao-server`；复用系统、基础设施和工作流模块不意味着部署成多服务。

## 3. 模块依赖规则（硬约束）

1. 跨模块调用**只依赖对方 `-api`**，禁止引用对方 `-server` 的实现类、DO、Mapper。
2. 各 `-server` 之间**零依赖**（schedule / attendance / procurement 互不 import）。
3. 禁止依赖 `yudao-module-oa-*`（不做 OA 平台二次开发）。
4. `foray-server` 是**唯一聚合点**：只它依赖各 `-server` 并打 fat jar；模块 `-server` 不加 `spring-boot-maven-plugin`。
5. `foray-server` 不直接使用 `-api` 的 Feign 客户端（单体部署，已排除 `spring-cloud-starter-openfeign`）。
6. 三个 Foray `-server` 的 `@AutoConfiguration` 入口登记在
   `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`：

| 模块 | AutoConfiguration 全名 |
| --- | --- |
| schedule | `cn.iocoder.yudao.module.foray.schedule.framework.config.ForayScheduleConfiguration` |
| attendance | `cn.iocoder.yudao.module.foray.attendance.framework.config.ForayAttendanceConfiguration` |
| procurement | `cn.iocoder.yudao.module.foray.procurement.framework.config.ForayProcurementConfiguration` |

## 4. 构建命令

```bash
export JAVA_HOME=/path/to/jdk17
export PATH="$JAVA_HOME/bin:/path/to/maven/bin:$PATH"
export MAVEN_OPTS=-Xmx2g

# 只构建可执行单体（含依赖模块）
mvn -B -pl foray-server -am -DskipTests package

# 全量构建
mvn -B -DskipTests package
```

产物：`foray-server/target/foray-server.jar`。上述命令只构建；[质量门](../../README.md#4-质量门)另运行自有域测试。

## 5. 本地运行

按[后端快速开始](../../README.md#2-后端)准备 MySQL、Redis、合法的加密密钥与经验证的库后启动；`local` 含 mock 登录，仅用于本机。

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
| `xxl.job.enabled`（local） | `false` | XXL-Job 本地关闭；进程内调度另由 `foray.scheduler.in-process.enabled` 控制，不同时启用两套调度源 |

- 鉴权统一：接口方法上 `@PreAuthorize("@ss.hasPermission('foray:xxx:yyy')")`，权限标识按 `foray:<模块>:<动作>` 命名。
- 数据库脚本约定（租户 / 审计字段、索引命名、可重复执行）见 [sql/mysql/README.md](../../sql/mysql/README.md)。

## 7. 上游扩展阅读

以下为原芋道模块导读的外部链接，供追溯框架约定与学习参考。它们不描述 Foray 的启用状态、部署方式、权限或版本兼容性；这些以本仓库配置、代码和操作手册为准。

- 通用与任务：[Validation](http://www.iocoder.cn/Spring-Boot/Validation/?yudao)、[定时任务](http://www.iocoder.cn/Spring-Boot/Job/?yudao)、[异步任务](http://www.iocoder.cn/Spring-Boot/Async-Job/?yudao)、[单元测试](https://www.iocoder.cn/Spring-Boot/Unit-Test/?yudao)、[MapStruct](http://www.iocoder.cn/Spring-Boot/MapStruct/?yudao)（BPM、infra、system 原共用）。
- 监控：[Spring Boot Admin](https://www.iocoder.cn/Spring-Boot/Admin/?yudao)（[infra 原链接](http://www.iocoder.cn/Spring-Boot/Admin/?yudao)）、[Actuator](https://www.iocoder.cn/Spring-Boot/Actuator/?yudao)、[SkyWalking](http://www.iocoder.cn/Spring-Boot/SkyWalking/?yudao)。
- 消息：[RocketMQ（原 Event 导读也指向此处）](http://www.iocoder.cn/Spring-Boot/RocketMQ/?yudao)、[Kafka](http://www.iocoder.cn/Spring-Boot/Kafka/?yudao)、[RabbitMQ](http://www.iocoder.cn/Spring-Boot/RabbitMQ/?yudao)。
- 数据与缓存：[MyBatis](http://www.iocoder.cn/Spring-Boot/MyBatis/?yudao)、[多数据源](http://www.iocoder.cn/Spring-Boot/dynamic-datasource/?yudao)、[数据库连接池](http://www.iocoder.cn/Spring-Boot/datasource-pool/?yudao)、[Cache](http://www.iocoder.cn/Spring-Boot/Cache/?yudao)、[Redis](http://www.iocoder.cn/Spring-Boot/Redis/?yudao)。
- 调用与 Web：[Spring Boot Feign](http://www.iocoder.cn/Spring-Boot/Feign/?yudao)、[Spring Cloud Feign](http://www.iocoder.cn/Spring-Cloud/Feign/?yudao)、[Swagger](http://www.iocoder.cn/Spring-Boot/Swagger/?yudao)、[Spring MVC](http://www.iocoder.cn/Spring-Boot/SpringMVC/?yudao)、[WebSocket](http://www.iocoder.cn/Spring-Boot/WebSocket/?yudao)。
- 安全：[Spring Security 入门](http://www.iocoder.cn/Spring-Boot/Spring-Security/?yudao)、[Spring Security 基本概念](http://www.iocoder.cn/Fight/Spring-Security-4-1-0-Basic-concept-description/?yudao)。