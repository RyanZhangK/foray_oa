# Foray 战队 OA

基于 yudao-cloud 的战队内部 OA，替换旧的飞书多维表格。**模块化单体**，不是微服务。

规划原文见 [plan.md](<plan.md>)，各阶段的实际交付与踩坑记录见 `docs/stage*.md`。

## 先跑自检

```bash
./run-tests.sh
```

43x 条静态契约测试，约 3 秒。不连后端、不连数据库，只检查「这棵树现在是不是自洽的」——脚本里的路径真实存在、接口签名与文档对得上、前端页面没有自己重算后端口径。

这是改完任何东西后第一个该跑的命令。

## 目录

| 路径 | 说明 |
| --- | --- |
| `plan.md` | 整体规划（九章）：取舍、模块映射、字段口径、阶段与风险 |
| `docs/` | 各阶段的设计与交付记录，从 `stage0-field-mapping.md` 读起 |
| `foray-module-core/` | 事项 / 项目 / 里程碑 / 日程 |
| `foray-module-attendance/` | 打卡、周结算纯函数、请假、值日 |
| `foray-module-procurement/` | 物资采购：编号、金额、批复 |
| `foray-server/` | 单体启动入口、数据层、控制器、BPM 接入、迁移命令 |
| `web/` | 门户前端（Vue 3 + Vite + Element Plus，白标主题） |
| `sql/` | 建表脚本，全部 `CREATE TABLE IF NOT EXISTS`，可重复执行 |
| `docker/` | 环境变量样例与容器编排 |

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

# 3. 后端（默认 48080）
mvn -DskipTests package -pl foray-server -am
java -jar foray-server/target/foray-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=local

# 4. 前端（默认 5173，/admin-api 代理到 48080）
cd web && npm install && npm run dev
```

首次启动会自动部署两条 BPM 流程（事项验收、采购批复），之后每次启动会比对部署产物内容，BPMN 改了就重新部署。

## 迁移旧数据

```bash
java -jar foray-server/target/foray-server-0.1.0-SNAPSHOT.jar \
  --spring.profiles.active=local \
  --server.port=0 \
  --foray.migration.run=true \
  --foray.migration.sample-enabled=true \
  --foray.migration.batch-no=rel-1
```

`--server.port=0` 是必须的：迁移命令会完整启动一次应用，端口冲突会直接起不来。默认不跑（`foray.migration.run` 为 false），只有显式打开才执行。

跑完之后盯住两个数：`unresolved`（未签认条目）与失败行数。两者任一不为 0，说明这次迁移还没收口。

## 能不能切流

```bash
curl -H "Authorization: Bearer <token>" -H 'tenant-id: 1' \
  http://127.0.0.1:48080/admin-api/foray/migration/gate
```

返回 `ready: true` 才允许下线旧门户。这个接口只读，没有「强制放行」——放行的方式是把剩下的条目逐条签认掉，而不是把闸门标成通过。判据与切流清单见 [docs/stage5-release.md](<docs/stage5-release.md>)。

## 约定

- **权限与数据范围由服务层负责**，前端只决定显示什么，不做越权判断。
- **口径只在一个地方实现**：72 小时临期、周结算达标、项目完成率、采购总价都在后端算好，前端只格式化。
- **库存幂等**：迁移按 `(legacy_table, legacy_id)` 唯一键登记，重跑不会插重复行。
- 新增权限码要同步 `ForayGroupMappingServiceImpl` 的菜单登记，并且 `foray_*` 表不带 `tenant_id`。