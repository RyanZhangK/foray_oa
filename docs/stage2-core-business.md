# 阶段 2 核心业务：事项 / 项目 / 日程

本文件记录阶段 2 三项主体业务的落地方式、**字段口径与阶段 0 对照表的对应关系**、接口契约、
以及**真库实测回执**。命令均可复制执行，凭据一律走环境变量。

---

## 1. 本轮做了什么 / 没做什么

| 模块 | 解决 | 不解决（划界） |
| --- | --- | --- |
| 项目 | 建项目、主责组与协作组、多负责人、计划起止、四态状态、按事项实时算完成率 | 不做 WBS 拆解与资源排期 |
| 事项 | 建事项、多项目关联、优先级、纯日期/精确时刻两种截止、72h 临期与逾期、验收结论 | 验收不进 Flowable（本轮直接写 `accept_result`，审批流阶段 2 后续轮次接入 BPM） |
| 日程 | 建日程、按组/按人可见、跨天重叠查询、状态派生 | 不做日历订阅与提醒推送 |
| 里程碑 | 建里程碑（关键检查/交付节点）、可见性三态 | 不计入项目完成率（只做展示） |
| 数据权限 | Service 层按「组」过滤，写操作按「角色」分层 | 不接 yudao 部门数据权限注解（`@DataPermission`），也不做字段级权限 |

三项关系：**项目**是容器，**事项**是完成度的唯一计量单位，**日程/里程碑**是时间维度的旁支。
完成率只认事项的验收结论，日程与里程碑不参与计算。

---

## 2. 建表脚本与字段口径

### 2.1 脚本

| 项 | 说明 |
| --- | --- |
| 路径 | `sql/foray-schema.sql` |
| 表数 | 12 张（`foray_project`、`foray_project_collab`、`foray_project_owner`、`foray_task`、`foray_task_collab`、`foray_task_owner`、`foray_task_extra_project`、`foray_task_accept_log`、`foray_milestone`、`foray_schedule`、`foray_schedule_group`、`foray_schedule_participant`） |
| 幂等 | 全部 `CREATE TABLE IF NOT EXISTS`，索引内联建表；**不含** `DROP` / `ALTER` / 独立 `CREATE INDEX`，空库连跑两次不报错 |
| 字符集 | `ENGINE=InnoDB CHARSET=utf8mb4 COLLATE=utf8mb4_bin`（与 yudao 库一致，`utf8mb4_bin` 保证编号/编码大小写敏感比较） |
| 租户列 | **不带 `tenant_id`**——按阶段 0 对照表，`foray_*` 是战队单租户业务表，租户隔离由 `yudao.tenant.ignore-tables` 显式登记后跳过 |
| 公共列 | `creator` / `create_time` / `updater` / `update_time` / `deleted`（与 yudao `BaseDO` 对齐） |

执行方式见 §5.2，脚本可直接喂给 mysql 客户端。

### 2.2 事项表的关键列（口径必须逐字对齐阶段 0）

| 列 | 类型 | 口径 |
| --- | --- | --- |
| `exec_status` | `TINYINT NOT NULL DEFAULT 0` | 0 未开始 / 1 进行中 / 2 受阻 / 3 已完成 / 4 已取消 |
| `accept_result` | `TINYINT NULL DEFAULT NULL` | NULL 未验收 / 1 通过 / 2 退回 / 3 取消 |
| `final_status` | `TINYINT GENERATED ALWAYS AS (CASE WHEN accept_result = 1 THEN 3 WHEN accept_result = 3 THEN 4 ELSE exec_status END) STORED` | **最终状态唯一口径**；`GENERATED ... STORED` 保证任何写入路径都不可能绕过它 |
| `due_date` | `DATE` | 纯日期截止，**不得把时间补 00:00 塞进 `due_time`** |
| `due_time` | `DATETIME(3)` | 精确时刻截止 |
| `due_precision` | `TINYINT NOT NULL DEFAULT 2` | 1 纯日期（读 `due_date`）/ 2 精确时刻（读 `due_time`），默认 2 |
| `priority` | `VARCHAR(2) NOT NULL DEFAULT 'P2'` | P0 / P1 / P2 / P3 |

多项目关联存 `foray_task_extra_project(task_id, project_id)`，**主项目也写进去**，
保证「关联表 = 全部关联」这一不变式，查询侧才能用一条 `UNION` 同时覆盖主项目与附加项目。

### 2.3 日程表

`foray_schedule.status` 只有 `1 正常 / 2 已取消` 两个真实存库值。
界面上的「待进行 / 进行中 / 已结束」是**派生显示**（由 `start_time` / `end_time` 与当前时刻现算），
不落库——旧系统把别名混进枚举，导致状态判断分叉，本轮不再重复这个错误。

---

## 3. 模块划分与接口契约

### 3.1 文件分工

| 层 | 位置 | 职责 |
| --- | --- | --- |
| 纯规则 | `foray-module-core` 的 `cn.foray.oa.module.core.business` | 7 个枚举 + `ForayDueRule`（72h 边界）+ `ForayProjectProgressCalculator`（完成率），无 Spring 依赖 |
| 跨模块 API | `foray-module-core` 的 `business.api.CoreBusinessApi` + `business.dto.*` | `getProjectProgress` / `getTaskDue` / `getWorkbenchSummary`，供考勤与汇总模块消费 |
| 持久层 | `foray-server` 的 `dal.dataobject.{project,task,milestone,schedule}` / `dal.mysql.*` | 12 DO + 12 Mapper |
| 服务层 | `foray-server` 的 `service.{project,task,milestone,schedule}` + `service.support.ForayDataScopeHelper` | 业务编排与按组过滤 |
| 接口层 | `foray-server` 的 `controller.admin.core.Foray*Controller` | 4 个控制器，`@PreAuthorize` 权限码 + 登录用户上下文 |

`foray-module-core` 不得依赖 `foray-server`，也不得依赖另外两个 foray 模块——由
`tests/test_core_business.py` 的模块边界用例钉住。

### 3.2 端点

`/admin-api` 前缀由 yudao 按 `**.controller.admin.**` 规则自动加，控制器里只写 `/foray/...`。

| 方法 | 路径 | 权限码 |
| --- | --- | --- |
| POST / PUT / DELETE / GET | `/foray/project/{create,update,delete,get}` | `foray:project:{create,update,delete,query}` |
| GET | `/foray/project/page` | `foray:project:query` |
| POST / PUT / DELETE / GET | `/foray/task/{create,update,delete,get}` | `foray:task:{create,update,delete,query}` |
| GET | `/foray/task/page` | `foray:task:query` |
| POST | `/foray/task/accept?id=..` | `foray:task:accept` |
| GET | `/foray/task/due?id=..` | `foray:task:query` |
| POST / PUT / DELETE / GET | `/foray/milestone/{create,update,delete,get}` | `foray:milestone:{create,update,delete,query}` |
| GET | `/foray/milestone/page` | `foray:milestone:query` |
| POST / PUT / DELETE / GET | `/foray/schedule/{create,update,delete,get}` | `foray:schedule:{create,update,delete,query}` |
| GET | `/foray/schedule/page` | `foray:schedule:query` |
| GET | `/foray/schedule/overlapping?from=..&to=..` | `foray:schedule:query` |

验收请求体字段是 **`result`（1 通过 / 2 退回 / 3 取消）与 `comment`**，
写成 `acceptResult` / `acceptNote` 会直接 400（`验收结论不能为空`）。

### 3.3 权限码从哪来

16 个 `foray:*` 权限码由 `POST /admin-api/foray/group/seed` **幂等**落进 `system_menu`：
建 1 个目录（`Foray 业务`）+ 4 个功能菜单 + 17 个按钮，再按角色授权。

| 角色 | 授权数 | 规则 |
| --- | --- | --- |
| `foray_admin` | 22 | 全部 |
| `foray_leader` | 18 | 全部，除删除 |
| `foray_maintainer` | 18 | 全部，除删除 |
| `foray_member` | 9 | 只读 |
| `foray_guest` | 3 | 只读 |

`system_menu.permission` **不唯一**（官方数据里 `bpm:process-instance:query` 就出现 3 次），
所以菜单幂等键只能用 `(type, parent_id, name)`；建完立刻回填进本轮快照，
否则同批次撞名会重复插入。

---

## 4. 规则口径

### 4.1 72h 临期与逾期

边界 `due_boundary` 按精度分流（时区固定 `Asia/Shanghai`）：

| 精度 | 边界 |
| --- | --- |
| 纯日期（`due_precision=1`） | **截止日的次日 00:00**（即当天整天仍未逾期） |
| 精确时刻（`due_precision=2`） | 时间戳本身 |

- 逾期 = `final_status IN (0,1,2)` 且 `NOW() >= 边界`
- 临期 = `final_status IN (0,1,2)` 且 `NOW() < 边界` 且 `边界 - NOW() <= 72h`

**两种精度都参与临期判定**，且都必须先排除已通过/已取消——旧系统曾对已完成事项无条件显示逾期。

### 4.2 完成判定与完成率

- 完成只认 `accept_result = 1`；把 `exec_status` 改成已完成但未验收，**不计入完成**。
- `accept_result = 3`（取消）退出分母。
- 有效事项 = 状态未取消 且 `project_id` ∈ {主项目} ∪ `foray_task_extra_project`。
- 百分比 = `(done * 200 + n) // (2 * n)`，整数 half-up；`n = 0` 返回 `percent=null` + 显示「暂无事项」。

### 4.3 验收流

| 结论 | 对执行状态的影响 | 落库 |
| --- | --- | --- |
| 1 通过 | `exec_status` → 3，补 `submit_time` / `done_time` | `foray_task_accept_log` 一条 |
| 2 退回 | **不动执行状态**，只清验收结论 | 同上 |
| 3 取消 | `exec_status` → 4 | 同上 |

已通过的事项再次验收返回错误码 `1100002005`（`该事项已验收通过，不能重复验收`）。

### 4.4 按组过滤与写权限

- Service 层用 `ForayDataScopeHelper.resolve(userId)` 拿到 `role / groups / deptIds`；
  组员只看「本组主责 ∪ 本组协作」的项目与事项，`admin` / `maintainer` 看全部。
- 写操作在进入持久层前校验：GUEST 一律拒绝（`1100009002`），组长只能写本组（`1100009001`）。
- **踩过的坑**：`ForayRoleEnum` 的等级是 ADMIN 50 > LEADER 40 > MAINTAINER 30，
  `atLeast(MAINTAINER)` 会把 LEADER 一起包含进来，导致组长能到别的组建项目（实测复现）。
  `canWriteAllGroups()` 必须显式写 `this == ADMIN || this == MAINTAINER`，不能用等级比较表达非连续集合。

### 4.5 租户

`yudao.tenant.enable=true`，12 张 `foray_*` 表登记进 `yudao.tenant.ignore-tables`。
`system_*` 表的 `tenant_id` 由 `TenantLineInnerInterceptor` 在 INSERT 时自动补列，
因此**不再需要**在 seed 之后手工纠正部门租户号，组解析也回到正常 ORM 读取（不再直读 SQL 兜底）。

---

## 5. 构建、建表与启动

### 5.1 依赖与构建

```bash
cd ~/Projects/foray_oa
export JAVA_HOME=$PWD/.ref/toolchain/jdk-21.0.13.1+2
export PATH=$JAVA_HOME/bin:$PWD/.ref/toolchain/apache-maven-3.9.9/bin:$PATH
mvn -B -o -Dmaven.repo.local=$PWD/.ref/m2 -DskipTests -pl foray-server -am install
```

`-am` 不可省：根 pom 的 `${revision}` 只有连同父 pom 一起构建时才解析得到。

模块内纯规则的单测（纯 JUnit 5，不启 Spring）：

```bash
mvn -B -Dmaven.repo.local=$PWD/.ref/m2 -pl foray-module-core test
```

### 5.2 建表（幂等）

```bash
export LD_LIBRARY_PATH=$PWD/.ref/toolchain/lib/usr/lib/x86_64-linux-gnu
MYSQL="$PWD/.ref/toolchain/mysql/bin/mysql --protocol=TCP -h127.0.0.1 -P3306 -uroot -p"
$MYSQL foray_oa < sql/foray-schema.sql
$MYSQL foray_oa < sql/foray-schema.sql      # 第二次执行同样不报错
$MYSQL -N -e "SELECT table_name FROM information_schema.tables \
  WHERE table_schema='foray_oa' AND table_name LIKE 'foray\_%' ORDER BY 1"
```

### 5.3 启动与登录

```bash
bash /tmp/run-foray.sh     # 内含 pkill 旧进程、装载 docker/foray.env、起 jar
curl -s -X POST http://127.0.0.1:48080/admin-api/system/auth/login \
  -H 'Content-Type: application/json' -H 'tenant-id: 1' \
  -d '{"username":"admin","password":"<口令>"}'
```

---

## 6. 回归测试

| 文件 | 钉住什么 |
| --- | --- |
| `tests/test_core_business.py` | 12 张表与阶段 0 对照表逐列一致、无 `tenant_id`、`final_status` 三分支、纯日期必须 `DATE`、精确时刻必须 `DATETIME(3)`、脚本幂等、模块边界、core 纯函数口径 |
| `tests/test_group_filter.py` | 控制器权限码与 seed 授权一一对应、菜单 seed 幂等键、按组过滤在 Service 层、写权限分层、foray 租户过滤器归属、错误码分段 |
| `tests/test_core_api.py` | 跨模块 API 纯 Java 无 Spring/Feign、实现只在 server、端点方法/路径/权限码三处一致、验收 VO 字段名、错误码登记不重复、枚举是唯一口径来源 |
| `tests/test_group_scope.py` | 5 组与 5 档角色、菜单与 `nav.ts` 逐条一致、组长不能跨组写、seed 幂等 |
| `foray-module-core` 的 `ForayDueRuleTest` / `ForayProjectProgressCalculatorTest` | 两精度边界、恰好 72h、零分母、整数 half-up |
| `tests/test_data_scope_guards.py` | 协作可见（项目页与事项页同口径）、无组用户返回空页、可清空字段走显式 update、日程增改按组校验、事项挂项目校验、seed 需要权限码、里程碑读按项目过滤、日程状态不落库 |

```bash
python3 -m pytest tests -q
```

---

## 7. 实测回执（2026-11-29，真库）

| 项 | 命令 | 结果 |
| --- | --- | --- |
| 建表幂等 | `mysql foray_oa < sql/foray-schema.sql` ×2 | 两次均无错，12 张 `foray_*` 表建成 |
| `final_status` 生成列 | SQL 直接写四种 `accept_result` | 未验收 1 / 已通过 3 / 已退回 1 / 已取消 4（符合三分支口径） |
| 后端打包 | `mvn -B -o ... -pl foray-server -am install` | BUILD SUCCESS |
| 单体启动 | `java -jar ... --spring.profiles.active=local` | `Started ForayServerApplication`，Tomcat 48080 |
| 组初始化 | `POST /admin-api/foray/group/seed` | 建 22 条 foray 菜单并授权；重复执行 `createdDepts=[] createdPosts=[] createdRoles=[]` |
| 建项目 | `POST /foray/project/create`（ownerDeptId=155） | `code=0`，返回 id |
| 建事项（精确时刻） | `POST /foray/task/create`（P0，`dueTime` 2026-11-30 10:00） | `code=0`；`GET /foray/task/due?id=..` → `overdue=false`、`dueSoon=true` |
| 未验收不计完成 | 事项 `exec_status` 改 3 但不验收 | 项目 `done=0 total=3 percent=0` |
| 验收通过 | `POST /foray/task/accept?id=..` body `{"result":1,"comment":"通过"}` | `code=0`；项目变为 `done=1 total=3 percent=33`（整数 half-up） |
| 验收取消 | 同上 body `{"result":3,...}` | 项目变为 `done=1 total=2 percent=50`（取消退出分母） |
| 重复验收 | 同上 | `1100002005`（该事项已验收通过，不能重复验收） |
| 里程碑 | `POST /foray/milestone/create` → `/page` | `code=0`，列表回填 `projectName` |
| 日程状态派生 | `POST /foray/schedule/create` → `/page` | `statusText=待进行`（由起止时间现算，未落库） |
| 跨天重叠 | `GET /foray/schedule/overlapping?from=..&to=..` | 命中跨天日程（`start < to AND end >= from`） |
| 按组过滤 · admin | `GET /foray/project/page`（admin） | 项目 4 / 事项 3 / 里程碑 1 / 日程 2（全部） |
| 按组过滤 · 机械组 | 同上（mec001，组长） | 项目 4（全部 owner_dept_id=155）/ 事项 3；跨组建项目被拒 `1100009001` |
| 按组过滤 · 算法组 | 同上（alg001，队员） | 四类列表均 0；读他组项目 `1100009001`；建项目 403（权限层） |
| 协作可见 · 事项页 | mec001 建事项时把算法组设为协作组 | 机械组事项页能查到该事项（`ownerDeptIds` ∪ `collabTaskIds`），算法组看不到 |
| 跨组挂项目被拒 | mec001 `POST /foray/task/create` 挂算法组项目（owner_dept_id=158） | `1100009001` 无权访问该组的数据；挂本组项目放行 |
| 跨组建日程被拒 | mec001 `POST /foray/schedule/create` `groupDeptIds=[158]` | `1100009001`；改他组日程同样 `1100009001`；删他组日程 403（权限层） |
| 清空字段生效 | `PUT /foray/task/update` 把 `exec_status` 从 3 改回 1、`due_precision` 改 2 且不给 `dueTime` | `doneTime=null`、`dueTime=null` 均被真正清空（`updateById` 跳 null，必须走 update wrapper） |
| `due_date` 清空生效 | 事项 12 先建 `duePrecision=1` + `dueDate=2026-12-20`，再 `PUT /foray/task/update` 改 `duePrecision=2` + `dueTime=2026-12-21T10:00:00` | `GET /foray/task/get?id=12` 返回 `dueDate=null`、`dueTime=1797818400000`、`duePrecision=2`（旧日期未残留） |
| seed 需要权限 | mec001 调 `POST /foray/group/seed` | 该接口写 `system_*` 表，已挂 `foray:project:create` 权限码；无权限账号 403 |
| 回归测试 | `python3 -m pytest tests -q` | 见 §6 |

> 授权后立刻请求仍可能 403：yudao 的权限缓存是 1 分钟 TTL，改完授权至少等 60s 再验。

---

## 8. 坑（均为实测）

1. **`system_menu.permission` 不唯一**，幂等只能靠 `(type, parent_id, name)`；
   建完菜单必须回填进本轮快照，否则同批次撞名会重复插入。
2. **`@PreAuthorize` 先于 Service 生效**。权限码没入库时，非超管一律 403，
   Service 层的按组过滤根本执行不到——先落权限码，再判断过滤是否有效。
3. **等级比较表达不了非连续集合**。`atLeast(MAINTAINER)` 含 LEADER，见 §4.4。
4. **子模块构建必须带 `-am`**，否则 `cn.foray.oa:foray-oa:pom:${revision}` 解析失败。
5. **枚举访问器是 `getValue()`**，`getValue()` 返回 `int`，不能直接 `.equals(...)`，
   需要 `Integer.valueOf(...).equals(...)` 或先装箱。
6. **`ForayProjectProgressCalculator.TaskRow#belongsTo` 必须先判空**：`Set.of(...).contains(null)` 会抛 NPE。
7. **`ForayTenantContextFilter` 已被 `ForayTokenAuthenticationFilter` 取代**；
   foray 前缀走「高权限上下文」，避免租户校验把业务请求挡在 403。
8. **`updateById` 会跳过 null 字段**。想把 `done_time` / `blocker_note` / `due_time` 清成 null，
   必须 `update(null, new LambdaUpdateWrapper<DO>().eq(...).set(...))`；
   直接 `setXxx(null)` + `updateById` 是静默失效，测试断言和肉眼都看不出来。
9. **组过滤条件必须整体包进 `and(...)`**。用 `LambdaQueryWrapperX` 的 `*IfPresent` 逐个拼，
   会和前端筛选条件并联成 `A or B or C`，等于把别组数据一起捞出来；
   空部门集合还要显式 `inner.apply("1 = 0")`，否则退化成查全部。
10. **`@PreAuthorize` 与 Service 层过滤是两层，都要有**。日程的改 / 删、事项挂项目、
    日程挂组这些动作，权限码只能管「有没有这个动作」，管不了「这条数据是不是你的」。
11. **精确时刻精度下 `due_date` 也会被 `updateById` 跳过**。`due_precision=2` 只给 `due_time`
    的时候，上一轮留存的 `due_date` 不会自动消失；它同样必须由 `clearNullableFields`
    一并 `set(ForayTaskDO::getDueDate, null)`，否则同一个事项会同时挂着旧日期与新时刻。

---

## 9. 未联调项（如实标注）

| 项 | 状态 | 原因 / 后续 |
| --- | --- | --- |
| Flowable 验收审批流 | 未开始 | 本轮按拍板直接写 `accept_result`，BPM 接入排在阶段 2 后续轮次 |
| 物资采购模块（4 张表） | 未开始 | 下一轮 |
| 前端页面 | 仅接口可联调 | 4 个控制器已可用，正式页面与路由在后续轮次 |
| `docker compose` 路径 | 未实测 | 本机 docker socket 权限受限，见 `docs/stage1-data.md` §8 |
| 里程碑计入计划 | 未做 | 里程碑当前只做展示与可见性，不参与完成率 |

---

## 10. 与 plan.md 的对应

| plan.md 条目 | 本轮落实 |
| --- | --- |
| 阶段 2「核心业务」：事项 / 项目 / 日程可用 | 12 张表 + 4 组 REST 接口 + 真库实测 |
| 2.x「完成判定只看验收结论」 | `final_status` 生成列 + `accept_result` 三分支 |
| 2.x「72h 临期」「纯日期不补零」 | `ForayDueRule` + `due_precision` 分流 |
| 2.x「多项目关联」 | `foray_task_extra_project` 存全集 + `UNION` 查询 |
| 3.3「foray-module-core 承载事项/项目/日程」 | 纯规则与跨模块 API 落在 `foray-module-core`，持久层与接口落在 `foray-server` |
| 阶段 2 出口「权限与规则有单测」 | `test_core_business.py` / `test_group_filter.py` / `test_core_api.py` + 两个 JUnit |
---

## 11. 收口：物资采购与 Flowable 流程

本文件覆盖的事项 / 项目 / 日程 / 里程碑只是阶段 2 的前半段。后半段——**物资采购**
与**把验收 / 批复改成走 Flowable 流程实例**——单独记在
`docs/stage2-procurement-and-bpm.md`，包括采购 5 张表、编号与金额规则、两条 BPMN
的部署方式、监听器回写口径，以及 `ACT_HI_COMMENT` 的列陷阱。

分工上要注意一处**已经变了**的行为：本文件 §5 描述的 `POST /foray/task/accept`
现在**只负责发起流程实例**，`accept_result` / `exec_status` / `done_time` 与
`foray_task_accept_log` 由流程结束事件回写（`ForayBpmProcessStatusListener`）。
直接写业务列的旧路径已经删除——保留两条路径会让"流程还挂着、业务已通过"成为可能。
