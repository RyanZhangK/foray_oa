# Issue #5 可靠性与正确性契约（阶段 1/3）

> **2026-12-19 契约快照。** 保留需求裁决、权限、数据语义与验收口径；分支、人员、命令及「待证」只描述当时，不代表当前结果，也不是新的执行授权。当前操作与目标 SHA 的证据见[发布验证指南](release-verification.md)。

- 状态：**第 2 轮修订完成（2026-12-19）**：Captain 已就 B1 环境方案与 D2–D7 作出裁决并回填 §1.2；基线/分支/工具链/文件所有权见 §1–§4。实现可按裁决推进；本地仅允许工具链单测与前端验证，容器/DB/BPM/浏览器实测须在 Actions 隔离环境取得，**发布门禁未通过**（见 §7）
- 适用：仅 Issue #5（OA-03/04/05/12/13/06/07/01/02/19/14）；#6、#7 只作前置约束，不纳入本契约；不含第四阶段。
- 依据：`gh issue view 5 --comments`（当前 0 条评论）、`gh issue view 6`、`gh issue view 7`、`.dsh-tmp/oa-2979def-plan.md`、`docs/release-audit.md`、源码静态复核（HEAD `2979def`，工作树干净，分支 `fix/issue-5-reliability`）。
- 证据分级：**已证**=本次实际读到代码/命令输出；**待证**=需要运行（DB、BPM、容器、浏览器）或需要 Captain/负责人确认。未实测不标通过。
- 本文不记录任何真实口令、内网地址、凭证或个人数据（敏感值一律省略）。

## 1. 门禁结论与 Captain 裁决（第 2 轮已回填）

### 1.1 门禁结论

| 门禁 | 结论 | 依据 |
| --- | --- | --- |
| 基线/分支 | 通过 | `git status -sb` → `## fix/issue-5-reliability`；`git log -1` → `2979def`；clean；分支由 Captain 从最新 `origin/master` 创建（Captain 消息 m00147）；`gh issue view 5 --comments` 仍为 OPEN、0 评论 |
| 工具链 | 通过（本地已实测） | `JAVA_HOME="$PWD/.dsh-tmp/toolchain5/jdk"` + `PATH="$JAVA_HOME/bin:$PWD/.dsh-tmp/toolchain5/apache-maven-3.9.11/bin:$PATH"` 下 `java -version`=17.0.21.1 Temurin、`mvn -v`=3.9.11；`docker compose --env-file .env.example config -q` exit 0 |
| 唯一文件所有权 | 已确认（Captain m00482 裁决） | 见 §4；`docker/mysql/init/*.sql` 归 DevOps 同步，权限种子归 Backend 且不绑定真实角色 |
| 隔离运行环境 | 方案已定，**运行验证仍为硬门禁** | Captain m00482 + m00486：独立 GitHub Actions ubuntu runner 的临时 Docker Compose 项目（无生产 secrets、仅合成数据、禁部署）；t4 搭建/恢复演练、t5 独验；仅验证分支 push 触发，由 Captain 控制推送；Actions `enabled=true, allowed_actions=all`（`gh api .../actions/permissions`），历史成功不代表本次通过。本地仅允许工具链单测与前端验证；无可用 Actions 时实际验收阻塞。不得触碰 NAS/生产 |
| 发布边界 | 通过（未放行） | 见 §2.2 |
| 接口/权限/迁移 | 裁决已回填（D2–D7，见 §1.2） | 按裁决更新 §6.1/§6.3/§6.5/§6.6/§6.9 |
| 整体放行 | 契约层面：实现可按裁决执行；**发布门禁未通过** | 需按 §7 在 Actions/隔离环境取得实测证据（t4/t5），未实测项不得标通过；由 Captain 最终放行 |

### 1.2 Captain 裁决记录（m00482、m00486；后续以此为准）

| ID | 裁决（原文要点） | 契约落点 |
| --- | --- | --- |
| B1 | 独立 GitHub Actions ubuntu runner 临时 Docker Compose 项目；无生产 secrets、仅合成数据、禁部署；t4 搭建及恢复演练、t5 独验；当前只允许本地隔离工具链单测与前端验证，容器实测仍硬门禁；无可用 Actions 需阻塞实际验收。m00486 补充：Actions `enabled=true, allowed_actions=all`，最近 4 条前后端 Actions 均 success；t4 使用仅验证分支 push 触发临时 runner（不必等待 PR，Captain 控制推送），只读权限，禁生产配置。历史成功不代表本次通过 | §3、§6.8、§7 |
| D2 | 允许最小扩展，优先已有接口；核验租户、流程定义、业务键、实例代次及权限；歧义只报告；审计幂等；不自动授予权限 | §6.5、§5.3 |
| D3 | 仅测试夹具按此矩阵；复用现有权限不扩大生产授权；维护不含审批也不默认业务写 | §6.6 |
| D4 | 改完整自然周 `[周一00, 下周一00)`；今日独立过滤；保留既有提醒语义不可截断；校准端点含边界、参与人及旧数据 | §6.1 |
| D5 | 同意；3/6/7 须核对枚举；全量指同过滤范围、非跨权限 | §6.3 |
| D6 | 不批准「仅加场景列仍每分钟全量重算」；要求分离正常/漏算/变更调度；提醒保持分钟；优先不改表，若必须迁移须提供必要性和混合批次处理 | §6.9 |
| D7 | 同意；`docker/mysql/init` 归 DevOps，按 Backend `sql/mysql` 产物同步并比对；权限种子归 Backend，不绑定真实角色 | §4、§6.8、§5.3 |

## 2. 基线与发布边界

### 2.1 分支与提交

- 基线：`2979def`（`origin/master` 最新，Captain 已核对）。#5 全部工作基于 `fix/issue-5-reliability`；**只有 Captain 创建/切换分支、合并与发布**，实现成员不得切换基线或合并。
- 按 Issue 交付要求：每个子项独立提交/PR（至少独立 commit，PR 拆分由 Captain 定），每项附：测试/验证证据、回滚方式、未完成项与原因（明文列出，不把未测写成通过）。
- 现有 `.dsh-tmp/` 已被忽略（`git check-ignore` 命中），工具链、运行日志、截图与 QA 数据放 `.dsh-tmp/`，不得提交；PR 与文档中只放脱敏摘录。
- 验证用临时 Docker Compose 项目通过 GitHub Actions ubuntu runner 执行：仅由 t4 在**验证分支**上 push 触发（Captain 控制推送、无需等 PR），workflow 只读权限、无生产配置/secrets、仅合成数据、不部署；成员不得自行推送触发或改用 NAS/生产。

### 2.2 发布边界（禁止项）

- 不修改生产/NAS 环境、不连接生产库/Redis、不部署、不外发；不提交真实凭证、真实口令、内网地址、个人信息或未脱敏截图。
- 依赖项缺失或环境阻塞时不得用放宽验收标准（例如把「未测试」写为通过、把「未知」写为 0）替代。
- 发布前条件（由 Captain 在门禁汇总时执行）：OA-01/02 检查表各项有脱敏证据（含凭据轮换完成记录，不含口令值）；干净构建与版本清单；备份恢复与失败回滚演练记录；全部 P0 项已证或经 Captain 书面接受为已知未完成项；代码评审通过。
- 本轮明确不做：第四阶段、外部通知渠道、真实组织数据迁移、#6/#7 的页面改造；对 BPM 引擎只做查询/内部 API 的最小扩展（D2 已裁决为前提）。

## 3. 环境与工具链

- 本机（已验证）：JDK 17 / Maven 3.9.11 位于 `.dsh-tmp/toolchain5/`；`docker compose ... config -q` 可静态校验；Docker daemon 不可用（socket root:docker，Rootless 缺 uidmap），本机无 3306/6379/8080/48080 监听。**本地仅允许**工具链单测（无需 DB 的 Maven 测试）与前端 `typecheck/lint/build` 验证；不得用本地 mock 结果替代容器/DB/BPM 实测。
- 隔离运行环境（Captain 裁决）：独立 GitHub Actions `ubuntu` runner 上启动临时 Docker Compose 项目（独立 project name/卷/端口；无生产 secrets；仅合成数据；禁部署）；MySQL/Redis/容器健康检查/迁移/恢复演练在那里执行；BPM 实际流程在隔离库内导入上游基础表与流程定义；t4 负责搭建与恢复演练，t5 独立验证，Captain 控制验证分支推送。Actions 可用性：`gh api repos/RyanZhangK/foray_oa/actions/permissions` → `enabled=true, allowed_actions=all`（m00486），最近 4 条前后端 Actions 均 success——仅作环境可用性事实，**不代表本次通过**；每次验证以当次 run 日志/产物为准。若无可用 Actions，实际验收阻塞并上报 Captain，不得改用 NAS/生产。
- 浏览器验证：在隔离环境产出脱敏截图/步骤；前端无自动化测试基建时，明确记录 mock 与真实服务分别验证的结果，不得混写。
- 当前本地环境下，**所有涉及数据库、BPM 流程实例、容器健康检查、构建产物与浏览器行为的结论均为待证**（见 §7）；后端单元测试可在本机执行，但需 t2 实际运行后记录命令/退出码/摘要。
- 工具链使用（交接注明）：仓库根执行
  `export JAVA_HOME="$PWD/.dsh-tmp/toolchain5/jdk"; export PATH="$JAVA_HOME/bin:$PWD/.dsh-tmp/toolchain5/apache-maven-3.9.11/bin:$PATH"`

## 4. 唯一文件所有权（Captain 已确认）

| 成员 | 所有权（唯一写者） |
| --- | --- |
| Product（本任务） | `docs/issue-5-reliability-contract.md`；`.dsh-tmp/product-*` |
| 后端 t2 | `yudao-module-foray-procurement/**`、`yudao-module-foray-schedule/**`、`yudao-module-foray-attendance/**`、`yudao-module-bpm/**`（仅 D2 裁决后的最小查询扩展）、`foray-server/**`、`sql/mysql/**`（含权限/菜单种子） |
| 前端 t3 | `foray-ui/**` |
| DevOps t4 | `docker/**`（**含** `docker/mysql/init/*.sql`，按 Backend `sql/mysql` 基础脚本产物逐字同步并 `cmp` 比对）、`Dockerfile`、`docker-compose*.yml`、`.env*.example`、`.github/workflows/**`、`README.md`、`docs/**`（**不含**本契约文件）、验证用 Compose/脚本 |
| QA t5 | `.dsh-tmp/qa-*`（证据与隔离夹具脚本），不改源码；独立验证不依赖 t4 自证 |

- 确认边界（Captain m00482）：`docker/mysql/init` 归 DevOps，按 Backend 的 `sql/mysql` 产物同步并比对（Backend 只改 `sql/mysql/**`，不直接改 init 副本）；SQL 权限/菜单种子归 Backend，**不绑定真实角色**；QA 只读；前端本阶段不新增菜单按钮。
- 跨成员改动经 Captain 协调；任何人不改他人所有权下的文件；如需越界先报 Captain。

## 5. 通用契约（API/参数/响应/错误/权限/迁移/测试）

### 5.1 API 与参数

- 所有新参数向后兼容：旧客户端只传旧参数时行为不变；新旧参数同时出现时默认按最严格解释或返回 400（逐项写明于 §6）。
- 参数校验失败返回框架标准 400（`CommonResult` 错误码 + 可读 msg），不得 500；权限不足返回 403（框架行为），资源不存在/越权对非授权者按现有「不存在或不可见」语义（不泄露存在性）。
- 时间参数统一 `yyyy-MM-dd HH:mm:ss`（沿用现有 `@DateTimeFormat` 约定）；日期参数 `yyyy-MM-dd`；分页 `pageNo≥1`、`pageSize 1..200`（`PageParam` 校验 `@Min(1) @Max(200)`，`pageSize=-1` 仅导出场景使用；列表页不接受不限量分页）。
- 金额一律以字符串（2 位小数）传输与展示，服务端以 `BigDecimal` 计算与求和，禁止 JS 浮点汇总。

### 5.2 响应与「未知」语义

- 接口成功但无数据 = 空数组/0，可显示「0」；接口失败或权限不足 = 未知，**不得显示 0**。前端对每个独立数据块区分「加载中/成功/失败」，失败时展示明确失败态与重试入口，重试成功后必须清除先前错误（见 OA-13）。
- 新增/变更的响应字段只增不改语义；删除或改名需 Captain 批准（本契约内无删除）。

### 5.3 权限与数据范围

- 审批只发生在 BPM（任务候选/审批人），foray 模块不提供任何审批/状态直写接口；现有 `ProcurementPermissionMatrixTest` 保持并通过扩展（新增权限码要同步 SQL 种子）。
- 采购列表/详情/统计/发票共用同一数据范围判定函数；非授权用户伪造 `startUserId` 无效；统计不得比详情多暴露任何记录。
- 新权限码 `foray:procurement:reconcile`（D2 已裁决、D7 边界）以 SQL 种子定义且**不绑定真实角色**（不授予普通成员/财务/生产角色；测试夹具在隔离库按需授予维护身份）；该权限不是审批权，端点不包含 approve/audit 语义。种子文件由 Backend 写入 `sql/mysql/**`，DevOps 按产物同步 `docker/mysql/init` 副本并比对。

### 5.4 迁移与回滚（SQL）

- 遵循 `sql/mysql/README.md` §6：不改历史 `CREATE TABLE` 补列；新增增量文件 `foray_<domain>_<变更>.sql`，§1.1 登记；UP 用 information_schema + 存储态 PREPARE 幂等；文件末尾 `-- DOWN`（DOWN 可重复执行）；`SET NAMES utf8mb4`；单连接 `mysql < 文件` 执行。**OA-14 默认无 DDL/无增量文件**（D6 优先不改表，见 §6.9）；如按 §6.9 获批持久化场景才新增。
- `sql/mysql/` 基础建表脚本与 `docker/mysql/init/*.sql` 逐字同步（`cmp` 验证）；增量文件不放 `docker/mysql/init/`。
- 所有迁移在隔离库先备份（mysqldump），再 UP 两次（幂等）、DOWN、再 UP、clean 库全量重建对照，最后恢复备份并核对行数/金额/中文；任何一步失败即回滚并记录。不得对共享/生产库执行。

### 5.5 测试与证据规则

- 后端：`mvn -B -pl foray-server -am -Dtest="cn.iocoder.yudao.module.foray.**.*Test" -Dsurefire.failIfNoSpecifiedTests=false test`（t2 契约命令）；新增/修改测试与实现同 PR；数据库方言/SQL 相关行为须在 MySQL 隔离库验证（单元 mock 只能证明参数传递）。
- 前端：`npm --prefix foray-ui run typecheck`、`lint`、`build` 必须通过；交互验收用隔离数据+浏览器脚本/人工步骤，记录环境（真实服务/mock）、步骤、实际结果、截图（脱敏）；**区分 mock 验证与真实服务验证**，不得把 mock 结论写成真实服务已验证。
- 证据：命令原文、退出码、关键输出摘要、时间、执行人、环境标识；失败也记录并标明是否阻塞；不得只写「已测试」。

## 6. 逐项矩阵与验收契约

说明：状态「已证」指缺陷/现状已由代码核实；「待证」指实现后需运行验证。实现完成后由 QA/评审出具逐条证据，Product 不代替实现方自证。

| 项 | 现状（已证） | 必达契约（冻结） | 关键验收 | 状态 |
| --- | --- | --- | --- | --- |
| OA-03 | 首页 `OverviewView.vue` 调 `getSchedulePageApi` 取最近一页 50 条再前端筛日期/状态；分页按 start_time 升序（`OverviewView.vue` 内注释声称创建时间倒序，与实际 SQL 不符）；跨日按 `date` 字段判定、取消与 1000 条历史均会失准 | 见 §6.1 | 时间区间接口+跨日/取消/1000 条/早创建晚发生 | 待证 |
| OA-04 | 单状态参数 `businessStatus`；`selectPage` 有 createTime 范围、排序 id DESC；多状态由前端逐状态各取一页再合并，分页与总数失真 | 见 §6.2 | 138 条混合数据逐页无重漏；兼容旧参数 | 待证 |
| OA-05/12 | 采购页 8 次分页统计；`approvedAmount` 由当前页 JS 浮点汇总；待审批统计全部 BPM 待办；失败置 0 | 见 §6.3 | 单一聚合 SQL、范围一致、BigDecimal、失败未知 | 待证 |
| OA-13 | 筛选加载失败后 `loadError`/旧错误残留；并发 `load` 无请求序号，乱序响应覆盖 | 见 §6.4 | 失败→重试清除错误；乱序只采纳最新 | 待证 |
| OA-06 | 驳回单保留旧实例号，`submitApplication` 因 `processInstanceId != null` 直接抛 `APPLICATION_SUBMIT_PROCESS_EXISTS`（驳回重提不可行）；BPM 仅在流程完成时投递状态事件，`APPROVING` 无事件可驱动；无对账/修复路径 | 见 §6.5 | 重复提交/并发审批/撤回/驳回重提/改额再审批/事件重放/对账修复 | 待证 |
| OA-07 | 采购 `getApplicationPage` 非管理员强制自身、`query` 权限者/管理员看全部，未按角色 `data_scope`（SQL 中维护员 data_scope=3 注释「本部门」）生效；日程仅 SUPER_ADMIN/TENANT_ADMIN 全局，其余资源级；5 类身份无种子 | 见 §6.6 | 隔离夹具身份矩阵逐项通过；维护不含审批 | 待证（D3 已裁决，依赖隔离环境） |
| OA-01/02 | 仓库内无 HTTPS/TLS 配置（TLS 终止在外部反代）；无脱敏检查表；`docs/release-audit.md` 记录凭据曾在历史出现，需部署前轮换 | 见 §6.7 | 脱敏检查表逐项证据；轮换完成记录 | 待证 |
| OA-19 | README/环境模板/compose 健康检查缺失（仅 mysql/redis 有 healthcheck）；`.env.example` 不含全部变量；`.env.nas.example` 含真实内网地址；release-audit 记录 R3 未构建、R4 增量手动 | 见 §6.8 | 文实一致；隔离干净构建、版本清单、备份恢复、失败回滚 | 待证（依赖 Actions 隔离环境） |
| OA-14 | 结算入口按 source（定时/手动）区分，无场景字段；定时源与进程内源默认可同时启用（无互斥保护）；重复运行/并发幂等已由现有代码与指纹机制支撑待验证 | 见 §6.9 | 正常/漏算/变更调度分离、重复运行不增版本、调度源互斥、提醒精度不退化 | 待证（实现后依赖 Actions 隔离环境实测；D6 已裁决） |

### 6.1 OA-03 首页待办

**契约（按 Captain D4 裁决修订）**
- 首页不再调用 `/foray/schedule/page` 推算。改调既有 `GET /foray/schedule/list-by-user-and-period?rangeStart&rangeEnd`（`userId` 省略=当前用户；时间格式 `yyyy-MM-dd HH:mm:ss`；权限 `foray:schedule:query`），不设 50 条上限。该 SQL（`ForayScheduleMapper.selectListByUserAndTimeRange`，`ForayScheduleMapper.java:88-100`）实际按 `start_time/end_time` 重叠过滤并强制 `status=1`，新建日程的 `start_time/end_time` 均有值（`ForayScheduleServiceImpl.java:330`）；`foray-ui/src/api/overview.ts:158-166` 注释所称「区间查询用 startDate/endDate 且 create 不落该字段」与当前代码不符，属于过期注释，前端改造时须删除/更正（同时修正其中「page 按 createTime desc」的不实描述——实际排序为 `start_time ASC, id ASC`，`ForayScheduleMapper.java:51`）。
- **本周窗口 = 完整自然周** `[本周一 00:00:00, 下周一 00:00:00)`（左闭右开；周一为周首，按租户/浏览器本地时区口径与现有周计算一致）；首页以该窗口向端点取数，窗口内全部可见日程参与本周卡片的判定。
- **今日独立过滤** = `[今日 00:00:00, 明日 00:00:00)` 重叠判定（`startTime < 明日 00:00 && endTime >= 今日 00:00`）；今日卡片独立于「本周」卡片计算，不得用 `date === today` 或只按开始日；跨日日程在覆盖的每一天都命中（含昨日开始今日结束）。
- **提醒保持既有语义、不得截断**：既有语义为「全部未来节点」（不限本周）：`最近提醒` = `startTime >= 当前时刻` 的节点按开始时间升序取前 2；`后面还有 N 个节点` = 全部未来节点中剩余数量。实现用独立区间请求（`rangeStart = 当前时刻`/今日 00:00，`rangeEnd` 取足够覆盖全部未来的上界，如 `9999-12-31 23:59:59`；前端再按 `startTime >= 当前时刻` 过滤）或等价专用查询，**不得把提醒截断到本周**；取消/非可见日程不进入提醒。
- 取消日程（status=2）不进入待办；接口已按 `status=1` 过滤，前端需保留同等防御；已完成/已结束的展示状态沿用现有 `displayStatus` 规则（本周卡片含本周已过去的日期，按既有展示规则判定）。
- 参与人视图沿用 `list-by-user-and-period` 的 owner/participant（角色 1、2）可见性；首页只取当前用户可见日程，不查询他人日程；「全队」身份不因角色自动看到他人日程（D3）。
- 失败显示未知/失败态并可重试（不得显示「今日无待办」）；重试成功后清除失败态（与 OA-13 一致）。
- 前端请求序号：同 OA-13 规则，只采纳最新响应。

**验收（校准端点：含边界、参与人与旧数据）**
- 边界：本周一 00:00:00 起算、下周一 00:00:00 不含；今日 00:00:00/明日 00:00:00 边界；`startTime` 恰为当前时刻、跨日（昨日起今日止、今日起次日止）、远未来节点；`rangeEnd` 远未来上界不截断提醒。
- 参与人：owner 可见；participant 角色 1/2 可见；角色 3 不可见；非参与人不可见；管理员在首页同样只看自己（或按既定首页口径）不泄漏他人。
- 旧数据：兼容改造前已存在的日程（其 `start_date/end_date` 可能为空，查询只用 `start_time/end_time`）；构造 1000 条历史日程（早于本周一）后，今日/本周/提醒均不受影响，不因条数漏任务；一条早创建但今日发生、另一条晚创建的旧任务不挤掉今日。
- 结果：今日、本周（完整自然周）、最近提醒（跨周未来节点存在时仍显示且计数包含）三块与期望一致；已取消/不可见不出现；接口失败显示未知并可重试。
- 自动化：前端无测试框架，采用隔离环境脚本化浏览器（或记录完整人工步骤）+ 接口直测（`curl` + 合成 SQL 夹具），记录环境（真实服务/mock）、命令、结果与脱敏截图；不得用 mock 结论替代真实服务验收。

### 6.2 OA-04 采购列表过滤与分页

**契约**
- `GET /admin-api/foray/procurement/application/page`：
  - 新增多值参数 `businessStatuses`（`List<Integer>`，如 `businessStatuses=1&businessStatuses=2`；兼容单值 `businessStatus`）。`businessStatus` 与 `businessStatuses` 同时出现且集合不同 → 400；单值旧客户端行为不变。
  - `applicationNo` 保持精确匹配（单号查询）；`season`、`category1`、`startUserId`（仅查询权限者/管理员生效）、`createTime` 范围不变。
  - 状态范围：`businessStatuses` 为空=不过滤；非空=IN 集合；值须为 0..7，非法值 400。
  - 稳定排序：`ORDER BY id DESC`（主排序），保证翻页无重漏；总数与列表使用同一 where 条件（同一参数对象）。
  - 数据范围与现有 `getApplicationPage` 一致（非管理员强制 `startUserId=loginUserId`；查询权限者/管理员可跨人），OA-07 的范围裁决（D3）落实后共用同一范围函数。
  - 前端不再逐状态多次请求后合并：一次请求 `pageNo/pageSize` 服务端返回 `{list,total}`，翻页直接使用；筛选多状态只改参数。
- 响应：沿用 `CommonResult<PageResult<ProcurementApplicationRespVO>>`，`total` 为过滤后总数，`list` 仅当前页；不得返回前端截断页。
- 迁移：无表结构变更。

**验收**
- 隔离库构造 138 条混合状态数据（覆盖 0..7 每种状态，含中文、不同金额、不同申请人；具体分布由 QA 固定并记录脚本）：逐页（`pageSize=20`）遍历全量，所有 id 并集=138、无重复、每页 ≤20、页间无重漏；`total=138`。
- 单状态过滤、多状态过滤（如 `{1,2}`、`{3,6,7}`、`{4}`）结果集合与 SQL 期望一致，总数=列表实际条数；翻页边界（最后一页、空页）正确。
- 旧客户端（仅 `businessStatus`）与 `applicationNo` 精确查询结果不变；非法状态、两参数冲突返回 400。
- 排序验证：同状态按 `id` 倒序且跨页连续（无重复/遗漏）。
- 证据：接口请求/响应摘录（脱敏 id 可用）、SQL 期望集合对照、命令与退出码；需真实 MySQL 隔离库（Actions 隔离环境）。

### 6.3 OA-05/12 采购统计、待审批与金额

**契约（D5 已确认）**
- 新端点 `GET /admin-api/foray/procurement/application/statistics`（权限与 `/page` 相同：`foray:procurement:query` 或 `foray:procurement:create`；数据范围与列表完全一致，支持 `startUserId` 仅对管理员/查询权限者生效）。
- 全量口径（D5）：**同一过滤/权限范围**内的全量，非跨权限；列表过滤参数（如 `startUserId`、状态过滤）不得扩大范围；`approvedCount/approvedAmount` 的「已审批」按 3/6/7 聚合前必须核对 `ProcurementBusinessStatusEnum` 枚举（3 已审批、6 已采购、7 已关闭；若枚举或业务定义调整，以代码枚举为准并在此记录核对结果）。
- 响应：
  ```json
  {
    "totalCount": 138,
    "statusCounts": [{"status": 0, "count": 1}, ..., {"status": 7, "count": 2}],
    "inFlightCount": 0,
    "approvedCount": 0,
    "approvedAmount": "0.00"
  }
  ```
  `statusCounts` 固定包含 0..7 八项（为 0 也返回）；`inFlightCount`=状态 1+2；`approvedCount`=状态 3+6+7；`approvedAmount`=状态 3+6+7 的 `total_amount` 之和，字符串 2 位小数；`totalCount`=范围内全部。**服务端单条聚合 SQL**（`SUM(CASE WHEN ...)`/`COUNT`），不得 8 次分页或多次往返；金额用 `BigDecimal`。
  - 范围失效/无权限：按框架 403/401，不返回部分数据。成功且范围内无数据时八项为 0、金额 `"0.00"`。
- 前端：采购页顶部统计只调用该端点一次；删除 8 路 `statusTotals` 与当前页 `approvedAmount` 累加；金额以字符串展示，不参与 JS 浮点求和。「待审批」数字只用 `GET /bpm/task/todo-page?pageNo=1&pageSize=1&processDefinitionKey=foray_procurement`（仅本人采购任务；权限 `bpm:task:query` 前置）；失败/无权限 → 未知（非 0），成功 → total（可为 0）。
- 首页概览卡片复用同一统计端点（在途/已审批/金额/分类计数口径一致）；其「待办」同理（本人采购待办=上面 todo-page；或按概览既有 BPM 待办口径，但必须标明是全部待办还是采购待办——本契约要求采购待办口径与采购页一致）。
- 加载/刷新状态区分：请求失败显示未知并标注失败原因/重试，重试成功清除；不把失败当 0。

**验收**
- 138 条夹具：`statusCounts` 各项等于按状态分组计数，和=138；`approvedAmount` 等于 SQL 直接求和（2 位小数），与列表筛选状态下全量金额一致（不依赖分页）；非管理员仅统计本人、管理员/查询权限者按 `startUserId` 或全部，与列表同范围对照。
- 并发/多次刷新不出现旧响应覆盖（见 §6.4）。
- 权限/范围：普通成员看不到他人统计；财务/维护按 D3 矩阵。
- 待审批：构造采购任务与非采购任务待办，只计 `processDefinitionKey=foray_procurement` 的本人待办；无 `bpm:task:query` 时前端显示未知且不误报 0。
- 证据：请求响应、SQL 校验、浏览器截图（脱敏）；需真实服务与 DB（Actions 隔离环境）。

### 6.4 OA-13 错误残留与乱序响应

**契约**（适用于本次改动涉及的所有筛选/列表/统计加载；采购页为首要验收对象）
- 每次加载维护单调递增请求序号（token），响应（成功或失败）仅在 token 等于当前最新时才写入页面状态（记录、total、统计、待办、错误、loading）。
- 加载开始即清除上一轮错误（或标记为加载中）；失败显示错误与重试；重试请求成功（即使数据为空）后错误必须消失，显示空态/数据；**旧请求的迟到失败不得覆盖较新成功结果**，旧成功不得覆盖较新结果。
- 快速切换筛选/分页/状态标签：只采纳最后一次请求的响应；最终 loading 必须结束；不得出现「A 数据+B 总数」混合。
- 重试：错误态提供按钮重触发当前筛选的全部加载（列表+统计+待办），不得重复叠加并发请求。

**验收**
- 自动化/脚本化浏览器（mock 延迟可控）或可复现步骤：① 使加载失败→显示错误→网络恢复→重试成功→错误消失、数据正确；② 请求 A（慢）、B（快）→ 最终显示 B；③ A 失败晚于 B 成功→仍显示 B 且无错误；④ 快速连续切换 3 次筛选→只显示最后一次；⑤ 空结果成功→空态（非错误）。记录截图/视频或控制台断言与环境；真实服务下至少做①与④。

### 6.5 OA-06 采购审批状态机、驳回重提与对账修复

**现状（已证）**
- 业务状态 0 草稿/1 已提交/2 审批中/3 已审批/4 已驳回/5 已取消/6 已采购/7 已关闭；`isEditable`=0/4，`isInProcess`=1/2。状态只推进入口为条件更新（`updateBusinessStatusIfCurrent` 等）。
- `submitApplication` 当前拦截任何 `processInstanceId != null`，而驳回时保留旧实例号 → **驳回重提被 `APPLICATION_SUBMIT_PROCESS_EXISTS` 阻止**（违反「驳回→修改→重新审批」要求）。
- BPM 仅在流程结束投递 `BpmProcessInstanceStatusEvent`；`APPROVING(2)` 无 RUNNING 事件驱动（事件含 `processInstanceId, processDefinitionKey, businessKey, status, reason`）。撤回：本地先调 BPM 撤销成功后再条件置 CANCELLED；草稿/占位撤回直接清空。`purchase` 不校验本人（权限把关），`close` 校验本人。
- 无 BPM 实例查询/对账接口；`BpmProcessInstanceApi` 仅有 create/cancel；BPM 服务层有 `getHistoricProcessInstance(id)` 与分页查询（可按 processDefinitionKey/status/createTime/startUserId 过滤，无 businessKey 过滤）→ 可扩展。

**契约（D2 已裁决：允许最小扩展，优先已有接口）**
1. **D2 约束（贯穿全部）**：优先复用既有 BPM 服务接口（如 `getHistoricProcessInstance(id)` 与分页查询），仅当无法满足时才最小扩展 `BpmProcessInstanceApi`；任何 BPM 查询/对账必须核验**租户归属、流程定义键 `foray_procurement`、业务键 `applicationNo`、实例代次（新实例 vs 旧实例）**与调用权限；出现多个实例/跨租户/定义不符等**歧义只报告、不写库**；对账的审计记录幂等（同一 repair 重复执行无新增审计或按唯一键去重）；对账**不自动授予或绕过任何权限**（受 `foray:procurement:reconcile` 约束）。
2. **驳回重提**：`submitApplication` 允许 `DRAFT`（实例号必须空）与 `REJECTED`（允许保留旧实例号）提交；REJECTED 时原子条件更新为占位（`WHERE id=? AND business_status=4 AND process_instance_id=<旧值>`，旧值可为 NULL），成功后才占位；新流程变量使用服务端重算后的最新金额与明细；旧实例事件因实例号不匹配被忽略。提交失败/占位后异常回滚规则与现有事务保持一致。
3. **重复提交/并发**：同一单据并发提交只有一个成功（条件占位/更新），另一返回状态错误，不产生两个 BPM 实例；提交后状态为 1，BPM 运行中经对账或事件纠正为 2。
4. **审批/驳回/撤回并发**：终结状态只由条件更新写入一次；重复事件/重放返回未更新（幂等）；撤回仅本人+在途；`cancelApplication` 的 BPM 取消失败不落本地状态，重试可再执行；已取消/BPM 已终结时的撤回不产生双写。
5. **金额变更再审批**：驳回→修改金额/明细→重提→新实例审批→通过；新金额为审批依据与统计口径；旧审批历史保留；旧实例迟到事件不改变新状态。
6. **事件重放/丢失**：事件先于占位回填到达、或终结事件丢失，本地最多暂时停在 1/2，由对账修复到 BPM 真值；事件重复投递不越权推进（终态不覆盖、非终态不倒退）。
7. **对账端点** `POST /admin-api/foray/procurement/application/reconcile`（权限 `foray:procurement:reconcile`；仅维护角色；不调用任何 BPM 审批动作）：
   - 请求：`{ "id": 可选, "dryRun": false }`（`dryRun=true` 仅报告，默认执行修复；`id` 缺省扫描在途/占位/可疑记录，分页有界并返回是否还有剩余）。
   - 数据来源：优先用既有 BPM 服务查询，必要时最小扩展 `BpmProcessInstanceApi`（按实例 id、按 `(租户, processDefinitionKey=foray_procurement, businessKey=applicationNo)` 取实例，核验业务键与定义键匹配），返回实例 id/状态/业务键/定义键/租户/结束时间；BPM 状态→业务状态映射复用唯一函数，不得复制第二份；同一单据存在多个并行/历史多代实例时无法确定当前实例 → 报告 `AMBIGUOUS` 不写库（仅当新实例已由本地明确持有的实例号时按该实例号对账）。
   - 处理：
     a) 本地 1/2 且有真实实例号：查询 BPM；运行中且本地 1 → 置 2（补回丢失的 RUNNING 语义）；BPM 终态 → 按唯一映射置 3/4/5（条件更新，幂等）；BPM 查无 → 报告 `UNKNOWN` 不写。
     b) 本地实例号为占位且状态 1：按 businessKey 取最新 BPM 实例；存在 → 回填实例号并同步状态（运行中→2；终态→映射）；不存在 → 报告不写（不自动回退草稿，避免与在途提交竞争）。
     c) 本地为草稿/驳回/已取消，但 BPM 存在对应 businessKey 的运行中或已通过实例（孤儿实例）→ 仅报告 `ORPHAN_BPM_INSTANCE`，不自动挂接、不自动取消（取消动作留给流程管理员/经授权操作，D2 默认）。
     d) 本地终态与 BPM 终态不一致 → 报告 `CONFLICT` 不写。
   - 响应：`{checked, repaired, unchanged, unknown, conflicts, remaining, items:[{id, applicationNo, fromStatus, toStatus, processInstanceId, bpmProcessInstanceId, bpmStatus, result, message}]}`；结果幂等：再次执行 `repaired=0`；不产生新流程实例；不改金额；不绕过 owner/状态校验（修复对应的条件更新必须带当前状态与实例号前置条件）。
   - 对账不自动启动时执行；不提供定时自动修复（本阶段）；不改变现有审批/撤回/采购/关闭接口。
8. 修复后行为：撤回成功后 `CANCELLED`；驳回重提成功并产生新实例；任何时刻不存在两条并行在途实例对应同一单据；对账不制造「已通过」或「已驳回」以外的新终态。

**验收**
- 单元测试（无 DB 可跑部分）：REJECTED 重提参数/占位/回填/旧实例事件忽略；并发提交仅一胜（可用并发测试或条件更新 mock 验证）；事件重放/状态机不倒退；对账映射与幂等（mock BPM 查询）；权限矩阵含 reconcile 且不含审批编码。
- 集成（隔离 DB + BPM，Actions 隔离环境）：真实流程 `foray_procurement` 跑通：重复提交（双击/并发）；审批通过；审批驳回；撤回（草稿、审批中）；驳回→改金额→重提→通过；审批中并发撤回/审批；丢弃一次终态事件→本地停留→对账修复至与 BPM 一致；占位回填失败注入→对账挂接；重放旧事件无影响；再次对账 `repaired=0`。记录每一步时间线。
- 若 Actions 隔离环境不可用：上述集成结论标 `待证`，发布门禁不通过，不得以单元测试替代。

### 6.6 OA-07 权限矩阵

**已证现状**：采购列表对非管理员强制本人、对 `foray:procurement:query` 持有者视为可跨人（`hasPermission` 作为 admin 标志），未读取角色 `data_scope`；日程仅 SUPER_ADMIN/TENANT_ADMIN 可全局，其余仅 owner/participant 可见（`canRead`）；现有 SQL 中 `foray_procurement`/`foray_schedule` 维护员角色 `data_scope=3`（本部门/本组）未生效；财务、全队、本组无预置种子。

**契约（D3 已裁决：仅测试夹具按此矩阵）**：在隔离库构造 5 个测试身份（不用真实组织数据；角色/部门/用户均为测试夹具）并逐格验证；**复用现有权限码，不扩大生产授权**（本阶段不新增/不改生产角色授予；夹具角色按现有权限码组合构造；新增仅 `foray:procurement:reconcile` 等必要权限码且不绑定真实角色）：

| 身份（夹具角色） | 采购列表/详情/统计 | 采购写（草稿/提交/撤回/采购/关闭） | 采购待审批 | 日程可见 | 发票 |
| --- | --- | --- | --- | --- | --- |
| 本人（普通成员，含采购 create、日程 query） | 仅本人 | 仅本人可编辑单据（owner 校验保留，越权 400/403 不泄露） | 仅分配给本人的采购任务 | 仅本人拥有或参与（含部门内的他人日程不可见） | 无权限即 403 |
| 本组（部门负责人，采购 query + `data_scope=3`） | 本部门成员（含本人）的申请；伪造他部门 `startUserId` 无效 | 仅本人（或按其被授写权限，owner 校验不绕过） | 本部门采购任务（BPM 候选） | 仍仅本人/参与；不因组长自动看全组日程（D3） | 按授权 |
| 全队（采购 query + `data_scope=1`） | 全租户全部申请 | 按所授写权限+owner 规则 | 按其 BPM 候选 | 租户管理员全局；非管理员仍资源级，不因 data_scope 放开 | 按授权 |
| 财务（采购 query + `data_scope=1` + 发票 query，不含采购写/提交） | 全部（只读） | 拒绝 | 无（非候选） | 资源级 | 发票可读（按授权） |
| 系统维护（夹具：维护角色，`data_scope=3`） | 本部门（采购查询）/ 日程资源级；无权限码即 403 | **不默认业务写**：不含 submit/cancel/purchase/close；确需业务写按最小授权单独授予，且仍受 owner/状态校验、不绕过 | 不进审批候选人；无 `bpm:task:approve` 等 BPM 审批能力；**维护不含审批** | 按授权（不因维护身份自动全局） | 按授权 |

- 实现要求：采购引入统一 `data_scope` 判定（至少区分 1 全部、3 本部门、非授权者自身；部门范围默认含本部门、不含子部门，如需含子部门另行确认）；矩阵仅测试夹具，**复用现有权限码、不扩大生产授权**（不改生产角色授予）；列表/详情/统计/发票同一范围函数；越权详情按现有不可见语义；`startUserId` 过滤不得突破范围。日程维持资源级隐私（明确写入契约：本阶段不新增「全队看全部日程」）。
- 审批与维护隔离：foray 模块无审批/状态直写接口（矩阵测试保证）；维护角色不进入 BPM 审批候选（流程定义/节点配置与测试候选校验）；维护角色**不默认获得**提交/撤回/采购/关闭，若按最小授权被授予则沿用现有权限码且不产生审批结果、不绕过 owner/状态校验；BPM 审批动作只能经 BPM 任务接口且需 `bpm:task:*` 权限。
- 种子：测试夹具只在 `.dsh-tmp/qa-*` 或隔离库脚本；仓库 SQL 只新增必要的权限码（如 `foray:procurement:reconcile`）与**不绑定真实角色**的说明/种子，不改生产角色策略（复用现有权限码、不新增生产授权）。任何生产权限变更须 Captain/负责人审批，默认不改。

**验收**：上表逐格（5 身份 × 5 能力域）在隔离库以真实登录/鉴权接口执行并记录请求响应（脱敏）；含越权尝试（伪造 `startUserId`、直接改他人单据、调用不存在的审批接口、维护身份尝试审批）全部拒绝；无真实用户数据。依赖 Actions 隔离环境（D3 已裁决）。

### 6.7 OA-01/02 安全基线检查表（脱敏）

**交付**：`docs/security-baseline-checklist.md`（DevOps t4，或负责人指定）——只列检查项、状态（待核/通过/不适用）、证据位置与执行人、日期；**不写任何口令、密钥、令牌、真实内网地址或个人数据**。实际环境操作（改口令/轮换/改反代/重启）不在本仓库操作范围，另行授权执行，检查表只记录结果与证据摘要（如轮换时间、旧凭据失效验证方式、`curl -I` 响应头摘录脱敏）。

**检查项（覆盖）**
- 账号初始化：默认/初始管理员口令已改且非弱口令；测试/演示账号已删除或禁用；`FORAY_SECURITY_MOCK_ENABLE=false` 在部署环境生效；最小账号清单与角色分级；登录失败/审计或既有策略记录；无共享账号。
- 凭据轮换：`docs/release-audit.md` 记载历史中出现过的凭据已轮换（含 DB 口令；若历史有 Redis/对象存储/第三方 key 一并轮换）；旧凭据验证失效；新凭据仅存未跟踪部署文件/密钥管理；仓库与构建产物再次扫描无真实凭据（`git grep`/工具输出脱敏）。
- HTTPS 基线：公网入口 TLS 终止于反代，HTTP→HTTPS 重定向；证书链有效、有效期与自动续期有记录；浏览器地址为 https 且无混合内容/弱协议；Cookie/令牌不通过明文传输（按现有登录机制核验）；`/admin-api` 不暴露明文入口；仅检查表与脱敏 `curl -I` 摘录。
- 结论：每项写「已核验/不适用/未核验」；未核验项不得标通过；检查表由 Captain 复核后进入发布门禁。

### 6.8 OA-19 文档、环境模板、构建与恢复

**交付与契约**（DevOps t4；表结构增量与 SQL 同步归后端）
- 文档校正：`README.md` 与实码/实配一致——启动依赖与端口、环境变量全集（含默认值，与 `.env.example` 对齐）、构建命令（JDK 17/Maven 3.9.11、Node 版本要求以 `foray-ui` 实际锁定为准）、迁移执行步骤（基础→增量，`init` 只放基础副本、增量不放 init）、健康检查语义、部署拓扑（TLS 在外部反代）、CI 覆盖范围（仅 foray 测试，不掩盖上游 codegen 既有失败）、已知限制。`docs/release-audit.md` 中已过时状态（如「R3 未构建」）更新为带日期与证据的现况，不删历史。
- 环境模板：`.env.example` 列全部必需变量（含生产/部署需覆盖项，占位值）；`.env.nas.example` 中真实内网地址/主机名改占位（真实值只存未跟踪部署文件）；两个模板不含任何真实口令/密钥。
- 容器健康检查：`docker-compose.yml` 为 server 与 ui 增加 healthcheck（server 可用容器内 `bash /dev/tcp/127.0.0.1/48080` 或等效 HTTP 探活；ui 用 HTTP 探活 `/`），合理 `interval/timeout/retries/start_period`；`ui.depends_on.server` 使用 `condition: service_healthy`（mysql/redis 保持 healthy 依赖）；不得要求真实业务数据或外部网络；探活端点/命令不引入新密钥。`docker compose config -q` 必须通过（当前已通过，改动后复验）。
- 版本清单（发布时生成，随发布记录/PR 保存，不提交密钥）：commit SHA、分支/tag、构建时间、JDK/Maven/Node 版本、后端 jar 与前端 dist 的名称+SHA256、镜像标签与 digest（Docker 可用后）、已应用迁移文件清单（含 `rule_grades` 等）、环境模板版本。
- 干净构建验证（Actions 隔离环境；由 t4 在验证分支 push 触发，Captain 控制推送，workflow 只读权限、无生产配置/secrets、仅合成数据、不部署）：从干净检出（`git clean` 或新克隆到隔离目录）+ 工具链 + 空本地仓库执行后端测试/打包与前端 `ci/typecheck/lint/build`；记录命令、退出码、摘要与产物校验；`docker compose build` 与 `up` 在临时 Compose 项目执行（独立 project name/卷/端口）；保留当次 run 日志/产物作为证据，历史成功 run 不替代本次。本地当前仅能证明 `docker compose config -q`。
- 备份/恢复/回滚演练（隔离库，绝不触碰 NAS/生产）：
  1) 准备含数据（日程、采购含中文与金额、考勤周版本）的隔离库，`mysqldump` 全库备份；
  2) 执行全部增量 UP 两次（幂等）+ DOWN（回滚）+ 再 UP，记录每步输出；验证旧数据行数/金额/中文/周版本指纹不变；旧版本行未被 UPDATE/DELETE；
  3) 将备份恢复到全新隔离库，核对表结构、行数、关键金额合计、中文注释与数据、外键/索引、与备份前一致；
  4) 失败回滚：模拟迁移/升级失败，回退到旧镜像/旧应用版本与 DOWN 后数据仍可读（口径与步骤写入 README/文档）；
  5) 记录命令与结果、时间、环境标识；任何一步不可执行要写明原因与补做条件。
- 容器健康检查「验证」：`docker compose config` 通过；容器 `up` 后 `docker inspect` Health=healthy（Docker 可用后）；不得以静态配置替代运行验证。

### 6.9 OA-14 考勤结算幂等、场景拆分、调度源互斥与提醒精度

**现状（已证）**
- 结算入口：`ForayAttendanceWeekController`（GET /my、/page、/versions；POST /settle 手动整租户或单用户；GET /settlement-log/page）；`ForayAttendanceSettleJob`（定时整租户上一周或指定周/单用户）；`ForayAttendanceWeekServiceImpl.getMyWeek` 读时按指纹变化自动结算（MANUAL）。
- 周表有 `punch_fingerprint`、`calculation_version`（从 1 递增）、`settlement_source`（1 定时/2 手动）、唯一键 `(tenant,user,week,calculation_version)`、旧版本永不 U/D；日志仅记录 source 与汇总计数（`createdVersions/reusedVersions/failedUsers` 等）。**无场景字段**。
- 两个调度源可同时启用：`ForayInProcessJobScheduler` 的 `foray.scheduler.in-process.enabled` 默认 true；`xxl.job.enabled` 在 nas profile 默认 false、其他 profile 未强制；无启动互斥校验 → 存在重复执行风险。
- 提醒：`ForayScheduleReminderJob` 每分钟（`0 * * * * ?`）抢占 + 重试退避 + 最大 3 次 + 卡死重置；触发时刻由 `ForayDueRule.reminderTriggerTime(boundary, advanceMinutes)` 按 `precision`（纯日期/精确时刻）计算；频控 `trigger_time` 为分钟级；前端无结算/日志调用（改返回字段不破坏 UI）。

**契约（D6 已裁决：不批准「仅加场景列仍每分钟全量重算」；分离正常/漏算/变更调度；提醒保持分钟；优先不改表）**
- **调度分离（核心必达）**：把现「每分钟整租户重算上一周」的结算 Job 拆成三类独立入口，各类不得互相替代或合并回每分钟全量：
  1. **正常周结算（NORMAL）**：每周一次、在自然周边界后执行（建议 cron `0 5 0 ? * MON`，按租户/服务器时区与此前周计算一致；可配置），仅结算「上一自然周」、整租户；不每分钟跑、不扫描更早周；重复触发幂等（指纹不变=复用，`created=0`）。
  2. **漏算补偿（COMPENSATION）**：低频有界补偿调度（建议每日一次，如 `0 30 1 * * ?`；可配置），仅扫描最近 N 周回看窗口（默认 8 周、可配置）内「有考勤数据但尚无任何结算版本」的用户周并补算；**不重算已有版本**、不扩大为全量历史扫描；每批有界并记录剩余/失败。管理员手动 `POST /settle` 保留为人工入口（见下），不承担常态全量重算。
  3. **变更重算（CHANGE_RECALC）**：由数据变更驱动（打卡/请假/规则变更事务提交后，对受影响的已结算用户周触发重算；规则变更按受影响范围异步/分批）；读时 `getMyWeek` 指纹变化自动结算保留为兜底。**不得**以每分钟全租户扫描指纹替代变更触发；变更重算只产生新版本，旧版本只读。
  - 三类入口在进程内调度与 xxl-job 两种源下都必须是独立任务（独立 bean/handler/参数/日志标识），cron 与目标范围可分别配置；README/运行说明由 t4 按 t2 实际配置更新。
- **调度源互斥（OA-14 必达）**：启动时校验 `xxl.job.enabled` 与 `foray.scheduler.in-process.enabled` 不得同时为 true；同时为 true → 启动失败并输出明确错误（指明两个属性名与处理建议），不得静默双跑；任一为 true 按对应源运行；均 false 不调度（允许但文档提示）。校验覆盖所有 profile 与容器环境变量；`application-nas.yaml` 保持 in-process=true/xxl=false。
- **提醒保持分钟、不退化**：`ForayScheduleReminderJob` 维持 `0 * * * * ?` 每分钟（不因结算拆分改为更高/更低频）；`ForayDueRule` 的纯日期/精确时刻边界、`advanceMinutes` 0..43200、触发时刻精确到分钟、抢占/重试（1/5/15 分钟退避，3 次放弃）/卡死重置、时区/租户作用域保持不变；已有提醒测试全绿 + 精度边界回归（跨日、提前 0/1 分钟、提前至前一天、精确时刻 vs 纯日期）。
- **场景语义与持久化（优先不改表）**：场景 `1 正常周结算 / 2 漏算补偿 / 3 变更重算` 作为**本次结算操作**的语义，由服务端入口与目标唯一确定，客户端不可指定；默认**不新增表列/不改表**：保留 `settlement_source`（1 定时/2 手动）与现有日志/版本字段不变，历史行不补写、不冒充场景；操作响应返回 `settleScene`（手动多用户/多周混合批次：按用户明细返回各自场景，或拒绝混合请求，绝不能错标）。若实现评审认为场景必须持久化用于审计，须先向 Captain 提交**必要性说明 + 混合批次处理方案**（同一批次内复用/新建/不同场景的标注规则）+ 增量迁移（UP 幂等/DOWN 可执行、基础 SQL 与 init 副本同步），经批准后才可加列；无批准不改表。手动 `/settle` 场景判定：目标周早于上一自然周且无版本 → 2；已有版本且指纹变化 → 3；其余（上一周无版本/正常补跑）→ 1；指纹不变 → 复用不新建版本（场景无）。读时自动结算：无版本 → 1；已有版本且指纹变化 → 3。
- **幂等与并发（不得回归）**：同周同用户指纹未变重复执行不新增版本（`created=0, reused 计数`）；指纹变化才新增版本且旧版本保持只读；并发依赖唯一键兜底与既有冲突处理，不出现重复版本号；`createdVersions+reusedVersions+failedUsers == userTotal` 逐行校验；日志保留 source 与计数。
- **迁移**：默认无 DDL。不改 `punch_fingerprint`/版本唯一键；不改变「上一周」窗口=当前周前一周（周一至周日）及既有周计算；如按上条批准加列，则同步 `sql/mysql/foray_attendance.sql` 与 `docker/mysql/init/foray_attendance.sql` 并新增增量文件。
- **API**：`ForayAttendanceWeekSettleReqVO` 不新增客户端 `scene` 字段；`ForayAttendanceSettleResultRespVO` 增加 `settleScene`（及按用户明细场景字段）；`/versions`、`/settlement-log/page` 的 VO 仅在获批持久化时增加可空 `settleScene`，否则不变（前端无结算/日志调用，不破坏 UI）。

**验收**
- 单元/服务测试（无 DB 可跑部分）：三类入口目标选择表驱动（正常=仅上一周整租户；补偿=仅回看窗口内无版本周；变更=仅受影响且已有版本/指纹变化的用户周）且互不越界；场景映射（手动/读时/定时）；互斥校验（两真启动失败/一真一假可启动，Spring 上下文或配置校验单测）；提醒边界用例与既有提醒测试全绿；确认不存在「每分钟整租户结算」的调度配置。
- 集成（隔离 MySQL，Actions 隔离环境）：构造用户周数据：正常 Job 首次结算=正常、重复跑 `created=0`；3 周前无版本周被补偿 Job 补算=漏算补偿，已有版本周不被补偿 Job 重算；修改打卡/请假/规则后受影响已结算周产生新版本=变更重算且旧版本完整保留；读时指纹变化=变更重算；`created+reused+failed=total`；并发触发不产生重复版本号；两个调度源同时为 true 启动失败（真实启动记录）；仅进程内源时提醒按分钟执行，结算仅在各自 cron/触发点执行（观察日志/表记录）；提醒边界时刻符合 `ForayDueRule` 期望且精度未退化。
- 无法运行的部分标注 `待证`，发布门禁保持不通过。

## 7. 待证清单（本地环境不可执行；须在 Actions 隔离环境由对应成员补证，历史成功不代表本次通过）

1. 138 条混合数据 OA-04 分页/总数/排序/多状态（MySQL 集成；前端 mock 只能证交互）。
2. OA-05/12 聚合 SQL 结果与范围对照、权限/未知态、待审批仅采购。
3. OA-06 BPM 真实流程全路径与对账修复（DB+BPM）；无 DB 时仅参数/状态机单测。
4. OA-07 五身份真实鉴权矩阵（隔离库角色/部门/用户夹具，BPM 候选校验）。
5. OA-14 迁移幂等/DOWN、重复运行不增版本、场景、互斥启动、提醒精度真实执行。
6. OA-19 干净构建、镜像/容器健康检查、备份恢复与失败回滚（Docker/隔离环境）。
7. OA-01/02 脱敏检查表中的实际核验项（轮换、HTTPS）需另行授权执行后才有证据。
8. OA-03 1000 条/跨日/取消/时间窗在真实数据与真实服务下的验收（前端无自动化测试基建，需脚本化浏览器或人工步骤）。

## 8. 交接备注

- 工具链命令见 §3（交接必带）。分支由 Captain 控制，成员不切换/不合并。
- 实现顺序建议（不改变门禁）：后端先落 API/SQL/测试（t2）→ 前端适配（t3）→ DevOps 文档/模板/健康检查与 Actions 验证环境（t4）→ QA 在隔离环境执行并出逐项证据（t5）；D2–D7 已裁决并回填（§1.2），涉及接口/权限/迁移/调度的改动按 §6 执行；如实现中发现与裁决冲突，先报 Captain，不自行放宽。
- 任何实现与本文冲突时以 Captain 裁决后的更新版本文为准；更新本文由 Product 执行并记录修订。
- 质量门（第 2 轮）：requirements 在本轮逐项回填 Captain 裁决、F1–F3 关闭、契约与所有权冻结后判 pass；实现/实测证据由后续阶段（t2–t5）出具，不由 Product 自证。当前发布门禁仍以 §7 实测通过为准，**未放行发布**。
