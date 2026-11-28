# 阶段 1 底座：yudao-cloud 模块化单体骨架

本文件记录阶段 1 前半段（骨架）的目录形态、构建方式，以及每一步都是**实测**得到的坑。
plan.md 的硬约束在这里逐条对上，改结构前先读 §5。

---

## 1. 目录形态

```
foray_oa/
├── pom.xml                         # 聚合根 pom（cn.foray.oa:foray-oa，JDK 21 + Boot 3）
├── foray-module-core/              # 自建：事项 / 项目 / 日程
├── foray-module-attendance/        # 自建：考勤（>30h 口径）
├── foray-module-procurement/       # 自建：物资采购
├── foray-server/                   # 启动模块，唯一聚合点
│   └── src/main/
│       ├── java/cn/foray/oa/server/ForayServerApplication.java
│       └── resources/{application.yaml, application-local.yaml}
├── web/                            # Vite + Vue 3 前端脚手架
│   └── src/{main.ts, App.vue, shared/styles/, portal/nav.ts}
├── docs/                           # 阶段 0 对照表 + 设计系统 + 本文件
└── tests/                          # 结构 / 契约 / 口径测试（pytest）
```

三个自建模块**互不依赖**，也不依赖 `foray-server`；需要跨模块协作时，由 `foray-server`
聚合（对应 plan.md 3.1 的模块化单体）。这条边界由 `tests/test_skeleton_contract.py` 守着。

## 2. 依赖关系

```
foray-server
├── foray-module-core ──────┐
├── foray-module-attendance ┤—— 均依赖 cn.iocoder.cloud:yudao-common
├── foray-module-procurement┘
├── yudao-module-system-server  （复用：用户 / 部门 / 角色 / 权限）
└── yudao-module-infra-server   （复用：文件 / 定时任务 / 日志）
```

- **不引** `yudao-gateway`：单体不做网关拆分。
- **不引** `nacos-discovery` / `nacos-config`：单体不需要注册中心与配置中心，
  这两个是 yudao 各 `-server` 模块的 compile 依赖，必须在 `foray-server/pom.xml`
  里对每个引用的 `-server` 模块逐个 `<exclusion>` 掉，漏一个就会启动失败。
- **暂不引** `yudao-module-bpm-server`：Flowable 依赖重，阶段 2 做事项验收流时再加。

## 3. 构建与启动

工具链（本机已下载，放在 `.ref/`，不进版本库）：

```bash
export JAVA_HOME=$PWD/.ref/toolchain/jdk-21.0.13.1+2
export PATH=$JAVA_HOME/bin:$PWD/.ref/toolchain/apache-maven-3.9.9/bin:$PATH
```

首次构建前必须先把 yudao 的 BOM 与复用模块装进隔离仓库 `.ref/m2`
（`cn.iocoder.cloud:yudao-dependencies` **不在 Maven Central**，装不上就解析不了 BOM）：

```bash
# 1) 装 BOM（只能用 -f 的方式；install-file 会因 version 是 ${revision} 报 invalid characters）
mvn -B -q -U -f .ref/yudao-jdk17/yudao-dependencies/pom.xml -Dmaven.repo.local=.ref/m2 install

# 2) 装 yudao-common、system/infra 及其全部 starter
cd .ref/yudao-jdk17
mvn -B -Dmaven.repo.local=../../.ref/m2 -DskipTests \
    -pl yudao-module-system/yudao-module-system-server,yudao-module-infra/yudao-module-infra-server \
    -am install
cd ../..
```

构建与启动：

```bash
mvn -B -Dmaven.repo.local=$PWD/.ref/m2 -DskipTests package
java -jar foray-server/target/foray-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
```

前端：

```bash
cd web && npm install && npm run build     # vue-tsc --noEmit && vite build
```

## 4. 启动期踩过的坑（都已在配置里修掉）

| 现象 | 原因 | 处置 |
| --- | --- | --- |
| `No spring.config.import property has been defined` | nacos-config 在 classpath | `foray-server/pom.xml` 逐个 exclusion |
| `bean 'infra-server.FeignClientSpecification' ... overriding is disabled` | 两个 `-server` 模块同名 Feign 配置 | `spring.main.allow-bean-definition-overriding: true` |
| `Could not resolve placeholder 'yudao.info.base-package'` | yudao 自动配置读这个前缀做 Mapper 扫描 | 配 `cn.iocoder.yudao`（**官方包根**，不是 `cn.foray.oa`） |
| `yudao.web.adminUi ... Admin UI 不能为空` | `WebProperties.adminUi` 带 `@NotNull` | 配 `yudao.web.admin-ui.url` |
| `Unable to connect to Redis server` → 之后连环缺 bean | yudao 的 Redis / MQ / XXL-Job / 多租户自动配置都要 `RedisTemplate` | 见 §4.1，local 档临时摘掉这些自动配置 |
| `Knife4jOpenApiCustomizer required Knife4jProperties` | knife4j 的自动配置带 `@ConditionalOnProperty(knife4j.enable=true)`，yudao 的自定义器无条件 `@Import` | 配 `knife4j.enable: true` |
| `Failed to instantiate WxMpService ... appid不能设置为null` | `SocialClientServiceImpl` 强制注入 `WxMpService`，starter 无条件建 bean | 补 `wx-java-*-spring-boot-starter` 依赖 + local 档占位 appId |

### 4.1 骨架期的临时开关（必须有计划地清掉）

`application-local.yaml` 目前用 `spring.autoconfigure.exclude` 摘掉：

- `RedissonAutoConfigurationV2`、`YudaoRedisAutoConfiguration`、`YudaoCacheAutoConfiguration`
- `YudaoRedisMQProducerAutoConfiguration`、`YudaoRedisMQConsumerAutoConfiguration`
- `YudaoXxlJobAutoConfiguration`（缺 `xxl.job.executor` 配置）
- `YudaoTenantAutoConfiguration`（同样依赖 `RedisTemplate`）

**这不是最终形态**：本机没有 Redis / MySQL 实例，骨架期只验证「能编译、能启动、模块边界成立」。
接数据的那一轮要删掉整段 `exclude`，补 `datasource` / `redis` / `xxl` 配置，同时把
`yudao-spring-boot-starter-mybatis`、`yudao-spring-boot-starter-redis` 的依赖补回。
`tests/test_skeleton_contract.py::test_local_profile_does_not_shadow_production_datasource`
会阻止这份黑名单渗进 `application.yaml`。

## 5. 与 plan.md 硬约束的对应

| plan.md 约束 | 落地方式 | 守护测试 |
| --- | --- | --- |
| 模块化单体，不做微服务 | 单 `foray-server` 进程聚合，无 gateway 模块 | `test_no_microservice_gateway_module` |
| 不引注册 / 配置中心 | 对两个 `-server` 依赖逐个 exclusion | `test_foray_server_excludes_nacos_registry_and_config` |
| 复用 system / infra，bpm 延后 | `foray-server` 依赖清单 | `test_foray_server_aggregates_modules_and_reuses_yudao` |
| 自建三模块互不依赖 | 模块 pom 无相互依赖 | `test_foray_modules_do_not_depend_on_each_other` |
| JDK 21 / Boot 3 | 根 pom properties | `test_root_pom_targets_jdk21_and_boot3` |
| 前端接入设计系统 | `web/src/shared/styles/index.css` 四层顺序 | `test_entry_imports_full_style_stack_in_order` |
| 导航单一来源 | `portal/nav.ts` 唯一菜单 | `test_navigation_comes_from_single_source` |

## 6. 实测回执（2026-11-28）

| 检查 | 命令 | 结果 |
| --- | --- | --- |
| 后端构建 | `mvn -B -Dmaven.repo.local=$PWD/.ref/m2 -DskipTests package` | BUILD SUCCESS，5 个模块（首次 32.1 s，增量 2.4 s） |
| 单体启动 | `java -jar foray-server/target/foray-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=local` | `Started ForayServerApplication in 8.1 seconds`，Tomcat 48080 |
| 接口文档 | `curl -o /dev/null -w '%{http_code}' :48080/doc.html` / `/v3/api-docs` | 200 / 200 |
| 复用模块路由 | `curl :48080/admin-api/system/auth/get-permission-info` | `{"code":401,"msg":"账号未登录"}` —— 控制器已挂载，安全链正常拦截 |
| 前端类型检查 | `npx vue-tsc --noEmit` | exit 0 |
| 前端构建 | `npx vite build` | 成功，CSS 33.40 kB / JS 69.49 kB |
| 契约测试 | `python3 -m pytest tests -q` | 66 passed |

## 7. 下一轮（阶段 1 后半段）

1. 接 MySQL 8 + Redis 实例，删掉 `application-local.yaml` 的 autoconfigure 黑名单。
2. 飞书 SSO（tenant_key → 部门的映射）与登录后按组出菜单。
3. 部门 / 角色 / 数据权限落库，对照 `docs/stage0-field-mapping.md` 的分组与花名册。
4. Element Plus 白标主题（plan.md 4.3-1）与 `web/src/shared/styles` 对接。