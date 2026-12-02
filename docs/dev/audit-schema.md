# 数据模型审计

- 审计对象：`/home/ryanz/Projects/foray_oa`，分支 `feature/foray-backend`（工作区当前状态）
- 审计时间：2026-12-02
- 范围：`sql/mysql/foray_*.sql` 定义的 14 张 `foray_*` 表，以及对应 14 个 `*DO.java` / `*Mapper.java` / 写库的 Service 实现
- 只读声明：未修改任何 `.java` / `.sql` / 配置文件，未执行任何 git 操作。本文件是本轮唯一的写操作。连库只执行 `SELECT` / `SHOW`。

---

## 0. 审计方法

### 0.1 方法与证据等级

| 手段 | 用途 | 证据强度 |
| --- | --- | --- |
| 读 DDL | 14 张表的列类型、可空性、默认值、索引 | 源码字面 |
| 读 `*DO.java` | 字段、`@TableId`、`@TableField`、父类（`BaseDO` / `TenantBaseDO`） | 源码字面 |
| 读 `*Mapper.java` | 实际 `WHERE` / `ORDER BY` / 状态条件更新语句 | 源码字面 |
| 读写库 Service | 决定「哪个不变量靠代码、哪个靠库」 | 源码字面 |
| **连库核对**（`ssh RyanZ@RyanNAS` → `docker exec foray-mysql`，只读） | 线上真实 `SHOW CREATE TABLE`、`information_schema.COLUMNS` / `.STATISTICS`、实测 `tenant_id` 分布 | 运行时刻的真实结构 |
| 索引有效性推理 | 按「租户拦截器是否生效 → SQL 里到底有没有 `tenant_id` 谓词」判断最左前缀是否可用 | 推理，已给出依据 |

**线上核对结论先行**：线上 DDL 与仓库 `sql/mysql/*.sql` 完全一致（列类型、默认值、索引名与列序全部匹配），因此本文的静态结论全部成立，不存在「仓库 SQL 落库走样」的问题。唯一差异是 **attendance 7 张表的排序规则是 `utf8mb4_0900_ai_ci`，其余 foray 表是 `utf8mb4_unicode_ci`**（见 §4.5）。

### 0.2 路径前缀约定

为便于阅读，三个业务模块的 Java 路径统一用 `<server>` 指代：

```
yudao-module-foray-<module>/yudao-module-foray-<module>-server/src/main/java/cn/iocoder/yudao/module/foray/<module>/
```

例：`<server>/service/leave/ForayAttendanceLeaveServiceImpl.java:107` 展开为
`yudao-module-foray-attendance/yudao-module-foray-attendance-server/src/main/java/cn/iocoder/yudao/module/foray/attendance/service/leave/ForayAttendanceLeaveServiceImpl.java:107`。

### 0.3 严重度定义

| 级别 | 含义 |
| --- | --- |
| **P0 阻断** | 外部可稳定触发、且会造成错误业务结论或数据永久不可用 |
| **P1 严重** | 特定操作序列（改两次、删了再建）必然 500，或核心链路静默失效 |
| **P2 一般** | 索引失效、语义不一致、边界未校验，不必然出错但会积累 |
| **P3 建议** | 规范、可维护性、冗余设计 |

### 0.4 已采信、不重复审计的既有修复

用户已实测并修复的 5 项（`precision` 保留字反引号、幽灵列 `deletedAt`、`deleted` bit→tinyint、采购 4 个 DO 缺 `@TableId(AUTO)`、提醒 `uk_schedule_advance` 冲突加 `#时间戳#id`）本文不重复验证，仅作为「同类问题模式」的判别基准（§3.1）。

---

## 1. 总体结论

**一句话**：14 张表的**结构层**已经干净——DDL 列 ↔ DO 字段 1:1 完全对齐，主键、审计列、逻辑删除列、租户列齐备，没有第二处遗留的「幽灵列 / 缺 `@TableId` / 类型错配」；真正的问题全部集中在**约束策略**与**租户语义**上，共 **26 项**，其中 2 项 P0、5 项 P1：这些问题的共同特征是「静态看单条 SQL 都对，放进真实操作序列就断」。

### 1.1 三个根因

| 根因 | 表现 | 波及表 |
| --- | --- | --- |
| **R1 逻辑删除与唯一键的三种策略混用，且都没兜住「删两次」** | 唯一键含 `deleted` 的表（participant / reminder）在「删除→重建→再删除→再重建」时攒出第二行 `deleted=1` → 撞键；唯一键**不含** `deleted` 的表（leave / punch / summary / code_seq / process_instance_id）在「删除→重建」时直接撞键 | 4 个唯一键含 `deleted`、5 个不含 |
| **R2 单租户下 `tenant_id` 既没人写、又被写进索引首列** | 拦截器整体未装配 → DO 不写 `tenant_id`、手写 SQL 却带 `AND tenant_id = #{tenantId}`（传 null）→ 查询恒空；同时所有 `idx_*_tenant_*` 索引首列恒为 NULL 参数而失效 | attendance 7 表 + 手写 SQL |
| **R3 注释/规格与实现不一致** | DDL 注释、DO javadoc、`README.md` 三处互相矛盾（优先级枚举、`rule_id` 哨兵、`deleted` 类型、`userKey` 改写、负责人唯一键） | 跨表 |

### 1.2 严重度分布

| 级别 | 数量 | 编号 |
| --- | --- | --- |
| P0 | 2 | S-01、S-02 |
| P1 | 5 | S-03 ~ S-07 |
| P2 | 11 | S-08 ~ S-18 |
| P3 | 8 | S-19 ~ S-26 |
| 合计 | **26** | — |

### 1.3 与既有修复的同族但未修项（重点）

用户修复的「提醒唯一键冲突」只覆盖了 `cancelReminderByScheduleId` 这一条路径。同一个 bug 还有 **3 条未覆盖的入口**，且都能由前端正常按钮触发：

1. `DELETE /foray/schedule/reminder/delete` → `deleteReminder`（只改 status，不改 `sequence_key`）→ 再 `POST /create` 同提前量 → 撞键（S-03）。
2. `POST /create` 带 `enabled=false` → 写一条 `status=CANCELLED`、`sequence_key` 未改写；下次任何「重建提醒」调用都换不到新的 `sequence_key`（重建每次只加一个 `#时间戳#id`，第二次踩到第一行的新键还需要额外分析，见 S-03 附注）→ 实际表现为「停用后再启用可能 500」。
3. 参与人表 `uk_participant_schedule_user(user_key, deleted)` 是**同一模式的复制品**，Service 层没有 `#时间戳` 改写（S-04）——「改两次参与人必然 500」。

---

## 2. 逐表对照（14 张表）

判定图例：`✓` 完全一致；`△` 一致但有语义/规格偏差（见备注列编号）；`✗` 不一致。

所有 14 个 DO 实测情况：全部 `@TableId(type = IdType.AUTO)` + `@KeySequence`；14 张表都有 `creator` / `updater` / `create_time` / `update_time` / `deleted` / `tenant_id` 六列，DO 侧由 `BaseDO` / `TenantBaseDO` 统一提供，无缺列。

### 2.1 `foray_schedule`（`sql/mysql/foray_schedule.sql:31-59`）

| 列名 | DDL 类型 | DO 字段（`ForayScheduleDO`） | 判定 |
| --- | --- | --- | --- |
| id | bigint AI | Long id / AUTO | ✓ |
| type | tinyint NN dflt 1 | Integer type | ✓ |
| name | varchar(128) NN | String name | ✓ |
| description | varchar(1024) | String description | ✓ |
| project_id | bigint NULL | Long projectId | ✓ |
| start_time / end_time | datetime NN | LocalDateTime | ✓ |
| all_day | **bit(1)** NN dflt b'0' | Boolean allDay | △ 与 `precision` 完全冗余（S-17）、bit 类型不统一（S-15） |
| \`precision\` | tinyint NN dflt 2 | Integer precision + `@TableField("`precision`")` | ✓ |
| status | tinyint dflt 1 | Integer status | ✓ |
| priority | varchar(16) NN dflt **'NORMAL'** | String priority | △ 枚举口径三方冲突（S-12） |
| owner_user_id | bigint NULL | Long ownerUserId | ✓ |
| sort | int | Integer sort | ✓ |
| creator/updater/create_time/update_time/deleted/tenant_id | 见 §0.1 | BaseDO | ✓（`create_time` 为 `DEFAULT CURRENT_TIMESTAMP`，非 yudao 标准的冗余写法，S-19） |

索引：PK(id)、`idx_schedule_start_time(start_time)`、`idx_schedule_end_time(end_time)`、`idx_schedule_owner(owner_user_id,status,deleted)`、`idx_schedule_project(project_id,status,deleted)`、`idx_schedule_tenant_status(tenant_id,status,deleted)`。**无任何唯一键**。

### 2.2 `foray_schedule_participant`（`foray_schedule.sql:64-84`）

| 列名 | DDL 类型 | DO 字段（`ForayScheduleParticipantDO`） | 判定 |
| --- | --- | --- | --- |
| id | bigint AI | Long id | ✓ |
| schedule_id | bigint NN | Long scheduleId | ✓ |
| user_id | bigint NN | Long userId | ✓ |
| role | tinyint dflt 2 | Integer role | ✓ |
| primary_owner | bigint NN dflt 0 | Long primaryOwner | ✓ |
| user_key | varchar(64) NN | String userKey | △ DO javadoc 声称「删除时改写 user_key」，实现没有（S-04） |
| 六列骨架 | — | BaseDO | ✓ |

索引：`uk_participant_schedule_user(user_key, deleted)`（:79）、`idx_participant_schedule(schedule_id,deleted)`、`idx_participant_user(user_id,deleted)`、`idx_participant_primary_owner(primary_owner,deleted)`。**DO javadoc 声称的 `uk_participant_primary_owner` 实际是非唯一 KEY**（S-05）。

### 2.3 `foray_schedule_reminder`（`foray_schedule.sql:89-113`）

| 列名 | DDL 类型 | DO 字段 | 判定 |
| --- | --- | --- | --- |
| id | bigint AI | Long id | ✓ |
| schedule_id / advance_minutes | bigint / int | Long / Integer | ✓ |
| trigger_time | datetime NN | LocalDateTime | ✓ |
| status | tinyint dflt 0（0待发 1发送中 2已发 3失败 4已取消） | Integer status | ✓ |
| retry_count / next_retry_time | int dflt 0 / datetime NULL | Integer / LocalDateTime | ✓ |
| last_error | varchar(512) | String lastError | △ 异常消息不截断，S-20 |
| sent_time | datetime NULL | LocalDateTime | ✓ |
| sequence_key | varchar(64) NN | String sequenceKey | △ 仅 `cancelByScheduleId` 一条路径会改写（S-03） |

索引：`uk_schedule_advance(sequence_key, deleted)`（:108）、`idx_reminder_due(status,trigger_time)`、`idx_reminder_retry(status,next_retry_time)`、`idx_reminder_schedule(schedule_id,deleted)`。

### 2.4 `foray_attendance_punch`（`sql/mysql/foray_attendance.sql:25-48`）

| 列名 | DDL 类型 | DO 字段（`ForayAttendancePunchDO`） | 判定 |
| --- | --- | --- | --- |
| id | bigint AI | Long id | ✓ |
| user_id | bigint NN | Long userId | ✓ |
| punch_time | datetime NN | LocalDateTime | ✓ |
| punch_type | tinyint NN | Integer punchType | ✓ |
| source | tinyint dflt 1 | Integer source | ✓ |
| device_id | varchar(128) | String deviceId | ✓ |
| client_request_id | varchar(64) NN | String clientRequestId | ✓ |
| corrected_from_id | bigint NULL | Long correctedFromId | △ 无索引无约束，链式更正只能靠代码拦（S-21） |
| correction_note | varchar(255) | String correctionNote | ✓ |
| status | tinyint dflt 0 | Integer status | ✓ |
| **tenant_id** | bigint NN **DEFAULT 0** | BaseDO 无字段 | △ 默认值与「固定 1」矛盾（S-02 同族） |

索引：`uk_punch_tenant_user_request(tenant_id,user_id,client_request_id)`（:44）、`idx_punch_tenant_user_time(tenant_id,user_id,punch_time)`、`idx_punch_tenant_time(tenant_id,punch_time)`。**DO 类注释声称的唯一键 `(user_id, punch_time, punch_type)` 不存在**（S-13）。

### 2.5 `foray_attendance_rule`（`foray_attendance.sql:55-71`）

| 列名 | DDL 类型 | DO 字段 | 判定 |
| --- | --- | --- | --- |
| id | bigint AI | Long id | ✓ |
| name | varchar(64) | String name | ✓ |
| required_minutes_per_week | int NN dflt 1800 | Integer | ✓ |
| status | tinyint dflt 0 | Integer | ✓ |
| remark | varchar(255) | String remark | ✓ |
| tenant_id | bigint NN **DEFAULT 0** | — | △ 全局默认行故意为 0，其余 attendance 表也是 0（S-02） |

索引仅 `idx_rule_tenant(tenant_id,status)`。种子行 `FORAY_L244-246`：`INSERT IGNORE ... (1,'default',1800,0,...,0)`，**全局默认规则 `tenant_id=0`**。

### 2.6 `foray_attendance_weekly_summary`（`foray_attendance.sql:76-105`）

| 列名 | DDL 类型 | DO 字段 | 判定 |
| --- | --- | --- | --- |
| user_id / week_start_date / week_end_date | bigint / date / date | — | ✓ |
| calculation_version | int dflt 1 | Integer | ✓ |
| rule_id | bigint NN **dflt 0**（0=内置兜底哨兵） | Long ruleId | △ DO javadoc 说「规则缺失时为 null」，代码显式写 0 哨兵（S-11） |
| required_minutes_per_week | int NN | Integer | ✓ |
| worked_minutes / worked_hours / anomaly_* / leave_days | int / decimal(10,4) / int | — | ✓ |
| on_leave / met_required | **bit(1)** NN dflt b'0' | Boolean | △ 与 `deleted` 的 bit→tinyint 修复不同步（S-15） |
| punch_fingerprint | varchar(64) NN | String | ✓ |
| settlement_source | tinyint dflt 1 | Integer | ✓ |

索引：`uk_summary_tenant_user_week_version(tenant_id,user_id,week_start_date,calculation_version)`、`idx_summary_tenant_week`、`idx_summary_user_week(user_id,week_start_date)`。

### 2.7 `foray_attendance_day_row`（`foray_attendance.sql:110-131`）

| 列名 | DDL 类型 | DO 字段 | 判定 |
| --- | --- | --- | --- |
| summary_id | bigint NN | Long summaryId | △ 唯一键以 `tenant_id` 开头 → 按 `summary_id` 查无索引可用（S-09） |
| user_id / work_date | bigint / date | — | ✓ |
| worked_hours / worked_seconds / anomaly_sessions | decimal(10,4) / int / int | — | ✓ |
| first_check_in_at / last_check_out_at | datetime NULL | LocalDateTime | ✓ |

索引：`uk_day_row_tenant_summary_date(tenant_id,summary_id,work_date)`、`idx_day_row_user_date(user_id,work_date)`。

### 2.8 `foray_attendance_leave`（`foray_attendance.sql:136-153`）

| 列名 | DDL 类型 | DO 字段 | 判定 |
| --- | --- | --- | --- |
| user_id / leave_date | bigint / date | Long / LocalDate | ✓ |
| leave_kind | tinyint dflt 1 | Integer | ✓ |
| reason | varchar(255) | String | ✓ |

索引：`uk_leave_tenant_user_date(tenant_id,user_id,leave_date)` **不含 `deleted`**（S-06）、`idx_leave_tenant_date(tenant_id,leave_date)`。

### 2.9 `foray_attendance_duty`（`foray_attendance.sql:161-181`）

| 列名 | DDL 类型 | DO 字段（`ForayAttendanceDutyDO`） | 判定 |
| --- | --- | --- | --- |
| duty_date | date NULL | LocalDate | ✓（`duty_date`/`weekday` 二选一，靠代码保证） |
| weekday | tinyint NULL | Integer | ✓ |
| user_id | bigint NN | Long | ✓ |
| duty_key | varchar(32) NN | String | ✓ |
| sort / remark | int / varchar(255) | — | ✓ |

索引：`uk_duty_tenant_key_user(tenant_id,duty_key,user_id,deleted)`、`idx_duty_tenant_date`、`idx_duty_tenant_weekday`。幂等补丁 `FORAY_L213-238`（补列 + 回填 + 补唯一键）写法正确。

### 2.10 `foray_attendance_settlement_log`（`foray_attendance.sql:187-207`）

| 列名 | DDL 类型 | DO 字段 | 判定 |
| --- | --- | --- | --- |
| week_start_date / trigger_source | date / tinyint | — | ✓ |
| user_total / created_versions / reused_versions | int | — | ✓ |
| failed_user_ids | varchar(1024) | String | △ 逗号拼接无长度保护（S-22） |
| start_time / end_time | datetime NN / NULL | — | ✓ |

索引：`idx_settlement_log_tenant_week(tenant_id,week_start_date)`。**设计意图正确**（每次结算留一行，用 `user_total=0` 区分「跑了没数据」和「根本没跑」），但**线上 0 行**且 S-01 让 `user_total` 恒为 0，该设计意图实际失效。

### 2.11 `foray_procurement_application`（`sql/mysql/foray_procurement.sql:28-55`）

| 列名 | DDL 类型 | DO 字段（`ProcurementApplicationDO`） | 判定 |
| --- | --- | --- | --- |
| application_no | varchar(64) NN | String | ✓ |
| season / category1 | varchar(32) NN | String | △ 无长度校验，超长由 MySQL STRICT 抛 500（S-14） |
| remark / reason | varchar(500) NULL | String | ✓（两列语义重叠，S-23） |
| total_amount | decimal(18,2) **NULL** | BigDecimal | △ 代码恒写 `0.00`，NULL 分支不可达（S-16） |
| business_status | tinyint dflt 0 | Integer | ✓ |
| start_user_id / dept_id / dept_leader_user_id | bigint NN / NULL / NULL | Long | ✓ |
| process_instance_id | varchar(64) NULL | String | △ 哨兵 `"SUBMITTING"` 与全局唯一键冲突（S-07） |

索引：`uk_application_no(application_no,deleted)`、**`UNIQUE uk_process_instance_id(process_instance_id)`**、`idx_application_start_user(start_user_id,business_status,deleted)`、`idx_application_status(business_status,deleted)`、`idx_application_create_time(create_time)`。

### 2.12 `foray_procurement_item`（`foray_procurement.sql:60-81`）

| 列名 | DDL 类型 | DO 字段 | 判定 |
| --- | --- | --- | --- |
| application_id | bigint NN | Long | ✓ |
| material_name | varchar(128) NN | String | △ VO 无 `@Size`（S-14） |
| spec | varchar(255) | String | △ 同上 |
| unit | varchar(32) | String | △ 同上 |
| quantity | decimal(18,4) NN dflt 1.0000 | BigDecimal | ✓（`ForayProcurementAmount.MAX_QUANTITY` 与之匹配） |
| unit_price / amount | decimal(18,2) NULL | BigDecimal | △ `amount` 反范式存储，无触发器约束（S-24） |
| remark / sort | varchar(500) / int | — | ✓ |

索引：`idx_item_application(application_id,deleted)`。

### 2.13 `foray_procurement_invoice`（`foray_procurement.sql:86-109`）

| 列名 | DDL 类型 | DO 字段 | 判定 |
| --- | --- | --- | --- |
| application_id | bigint NN | Long | ✓ |
| invoice_type / invoice_no / invoice_date | tinyint NULL / varchar(64) NULL / date NULL | — | △ `invoice_no` 非唯一（S-25） |
| amount / file_size | decimal(18,2) / bigint | — | ✓ |
| file_name / file_url / content_type | varchar(255) / varchar(512) NN / varchar(128) | — | ✓ |
| remark | varchar(500) | — | ✓ |

索引：`idx_invoice_application(application_id,deleted)`、`idx_invoice_no(invoice_no)`。

### 2.14 `foray_procurement_code_seq`（`foray_procurement.sql:114-129`）

| 列名 | DDL 类型 | DO 字段（`ProcurementCodeSeqDO`） | 判定 |
| --- | --- | --- | --- |
| season / cat_abbr | varchar(32) NN / varchar(8) NN | String | ✓ |
| current_seq | int NN dflt 0 | Integer | ✓ |
| tenant_id | bigint NN **DEFAULT 1** | BaseDO | ✗ 实际落库的是 **0**（S-02） |

索引：`uk_code_seq_season_abbr(season,cat_abbr,**tenant_id**)` 不含 `deleted`。**线上实测 `tenant_id=0`**（`SELECT id,season,cat_abbr,current_seq,tenant_id FROM foray_procurement_code_seq` → `2, 2027, BZJ, 8, 0`），而 `foray_procurement_application` 8 行全部 `tenant_id=1` —— 同一业务域两张表租户值不同，坐实 S-02。

---

## 3. 索引与约束问题

### 3.1 「唯一键带 deleted」这个模式到底安不安全 —— 逐键结论

这是本轮最需要正面回答的问题。结论：**`(业务键, deleted)` 是半安全的模式，只在「同一业务键最多被删一次」时成立；MP 逻辑删除不保证这一点，所以默认不安全。**

失效机制（以参与人表为例，`foray_schedule.sql:79`）：

```
新建  schedule=4, user=1 → (user_key='4_1', deleted=0)   ← 落库
删除  deleteByScheduleId(4) → (user_key='4_1', deleted=1)  ← MP 只改 deleted
重建  insertParticipants → (user_key='4_1', deleted=0)      ← 成功，两行并存
再删  deleteByScheduleId(4) → 两行 deleted=0 的都被置 1
重建  insert → (user_key='4_1', deleted=0)
      └─ 但 uk 里已经有两条 ('4_1', 1) → ERROR 1062 Duplicate entry '4_1-1'
```

即：**第 2 次删除 + 第 3 次新建必然失败**。用户对 `foray_schedule_reminder` 的修复（取消时把 `sequence_key` 拼成 `原值#时间戳#id`）之所以有效，是因为它让被作废的行**离开了业务键空间**；这是「改写键」而非「靠 deleted 区分」，属于正确解法。

逐键判定：

| 表 | 唯一键 | 含 deleted | 同一键能否被删两次 | 安全？ |
| --- | --- | --- | --- | --- |
| schedule_participant | `(user_key, deleted)` | 是 | **能**（每次改参与人都删） | ✗ S-04 |
| schedule_reminder | `(sequence_key, deleted)` | 是 | 能（`deleteReminder` 只改 status 不删行，但重建会插同键） | ✗ S-03 |
| attendance_duty | `(tenant,duty_key,user,deleted)` | 是 | 能（每人可删可重建） | ✗ S-08 |
| procurement_application | `(application_no, deleted)` | 是 | **不能**：`deleteApplication` 存在（`<server>/service/application/ProcurementApplicationServiceImpl.java:117-145`），但准入条件是 `!ProcurementBusinessStatusEnum.isSubmitted(status)`（见 `.../enums/ProcurementBusinessStatusEnum.java:69-72`：只有 `DRAFT` / `REJECTED` 可删），而这两态**不可能**持有 `application_no` 之外的流程实例号；编号由 `code_seq` 单调递增不会复用 | ✓ 安全（`deleted` 冗余，S-18） |
| attendance_leave | `(tenant,user,leave_date)` | **否** | — | ✗ 删一次后即永久冲突（S-06） |
| attendance_punch | `(tenant,user,client_request_id)` | 否 | — | ✓ 有意为之：重放必须幂等，删了也不能重放 |
| weekly_summary | `(tenant,user,week,version)` | 否 | — | ✓ 只有 insert 调用，无逻辑删除 |
| procurement_code_seq | `(season,cat_abbr,tenant)` | 否 | — | △ `bumpSeq` 强制 `deleted=0`，把逻辑删除「复活」，S-18 |
| procurement_application | `UNIQUE(process_instance_id)` | 否 | — | ✗ 见 S-07，哨兵值全局只有一个 |

**修复建议（统一口径）**：不要依赖 `deleted` 参与唯一键。二选一：
- (a) 业务键列在删除时改写成「唯一后缀」，与用户对 reminder 的修复保持同一种做法（参与人 `user_key`、值日 `duty_key` 都适用）；
- (b) 用 `deleted` 存「行 id」而不是 0/1（`deleted = id` 时天然唯一），但这与 `logic-delete-value: 1 / logic-not-delete-value: 0`（`foray-server/src/main/resources/application.yaml:81-82`）冲突，需要自研 `LogicDeleteByUniqueKey` 处理器，成本高。

推荐 (a)，改动面最小且与已修好的 reminder 一致。

### 3.2 高频查询的索引有效性（按 Mapper 实际 WHERE 判断）

**前提事实（决定一切）**：`yudao-framework/yudao-spring-boot-starter-biz-tenant/.../config/YudaoTenantAutoConfiguration.java` 的装配条件是
`@ConditionalOnProperty(prefix = "yudao.tenant", value = "enable", matchIfMissing = true)`；
`foray-server/src/main/resources/application.yaml:168-169` 是 `tenant: enable: false`。
⇒ **`TenantLineInnerInterceptor`、`TenantContextWebFilter`、`TenantJobAspect` 全部不存在**，任何 SQL 都不会被自动加 `tenant_id = ?`。

由此推出两条结论：

1. **所有以 `tenant_id` 为首列的索引对业务查询全部失效**（SQL 里根本没这个谓词）。
2. **所有手写 SQL 里显式写 `AND tenant_id = #{tenantId}` 的语句恒返回空**（调用方传的是 null，S-01）。

逐条核对：

| Mapper 方法 | 实际 WHERE | 可用索引 | 结论 |
| --- | --- | --- | --- |
| `ForayAttendancePunchMapper.selectByUserIdAndClientRequestId` | `user_id, client_request_id` | 无（uk 首列是 tenant_id） | ✗ 每次打卡都快路径全表扫，S-09 |
| `...selectByUserIdAndPunchTimeAndPunchType` | `user_id, punch_time, punch_type` | `idx_punch_tenant_user_time` 首列 tenant_id | ✗ 同上 |
| `...selectListByUserIdAndTimeRange`（周结算热路径） | `user_id, status IN (0), punch_time BETWEEN` | 同上 | ✗ 每周结算 × 人数次全表扫 |
| `...selectDistinctUserIdsByTimeRange` | `deleted=0 AND status=0 AND punch_time>=? AND < ? AND tenant_id=?` | `idx_punch_tenant_time(tenant_id,punch_time)` 可用 | ✓ 索引可用，**但谓词恒 false，返回空集（S-01）** |
| `ForayAttendanceDayRowMapper.selectListBySummaryId` | `summary_id` | uk 首列 tenant_id | ✗ 应为 `idx_day_row_summary(summary_id)` |
| `ForayAttendanceLeaveMapper.selectByUserIdAndLeaveDate` | `user_id, leave_date` | uk 首列 tenant_id | ✗ |
| `ForayAttendanceDutyMapper.selectByDutyDateAndUserId` | `duty_date, user_id` | `idx_duty_tenant_date` 首列 tenant_id | ✗ |
| `ForayAttendanceWeeklySummaryMapper.selectByFingerprint` | `user_id, week_start, required_minutes, punch_fingerprint` | `idx_summary_user_week(user_id,week_start)` 前缀命中 | ✓ |
| `ForayAttendanceRuleMapper.selectEnabledRule` | `deleted=0 ORDER BY id LIMIT 1` | PK | ✓ |
| `ForayScheduleMapper.selectPageByVisible / selectCountByVisible` | `s.deleted=0` + 10 个可选条件 + `EXISTS`（参与人）+ `ORDER BY s.start_time, s.id` | `idx_schedule_start_time` 可服务排序；`name LIKE '%x%'` 前导通配无法用索引 | △ 日程量小（线上 3 行）可接受，量级上来后 `status` 未入任何可用索引（`idx_schedule_tenant_status` 首列 tenant_id） |
| `ForayScheduleMapper.selectListByUserAndTimeRange` | `status=1 AND start_time<=? AND end_time>=? AND (owner=? OR EXISTS ...)` | 无复合索引 | △ 范围重叠查询无法走单索引，属业务固有 |
| `ForayScheduleParticipantMapper.selectReadableScheduleIds` | `deleted=0 AND user_id=?` | `idx_participant_user(user_id,deleted)` | ✓ |
| `ProcurementApplicationMapper.selectByApplicationNo` | `application_no` | `uk_application_no` 前缀 | ✓ |
| `ProcurementItemMapper / InvoiceMapper.selectListByApplicationId` | `application_id` | `idx_*_application(application_id,deleted)` | ✓ |
| `ForayScheduleReminderMapper.selectDueIds` | `status=0 AND trigger_time<=? OR status=3 AND ...` | `idx_reminder_due` / `idx_reminder_retry` 需 index merge | ✓ 可接受 |

**缺失索引清单（与租户无关、建议补）**：

```sql
ALTER TABLE foray_attendance_punch     ADD INDEX idx_punch_user_time (user_id, punch_time);
ALTER TABLE foray_attendance_punch     ADD INDEX idx_punch_user_request (user_id, client_request_id);
ALTER TABLE foray_attendance_day_row   ADD INDEX idx_day_row_summary (summary_id);
ALTER TABLE foray_attendance_leave     ADD INDEX idx_leave_user_date (user_id, leave_date);
ALTER TABLE foray_schedule_participant ADD INDEX idx_participant_user_sched (user_id, schedule_id, deleted);
```

（本轮只读，未执行；且线上 `foray_attendance_punch` 仅 2 行，性能问题尚未显现，属「部署前应补齐」而非「当前告警」。）

### 3.3 外键列索引覆盖

| 外键列 | 表 | 是否有索引 | 判定 |
| --- | --- | --- | --- |
| schedule_id | foray_schedule_participant | `idx_participant_schedule(schedule_id,deleted)` | ✓ |
| schedule_id | foray_schedule_reminder | `idx_reminder_schedule(schedule_id,deleted)` | ✓ |
| application_id | foray_procurement_item | `idx_item_application` | ✓ |
| application_id | foray_procurement_invoice | `idx_invoice_application` | ✓ |
| summary_id | foray_attendance_day_row | 仅 uk 第 2 列 | ✗ |
| corrected_from_id | foray_attendance_punch | 无 | △ 低频，可接受 |
| user_id | 所有 user_id 列 | 各表 index 首列多为 tenant_id | △ 见 §3.2 |

### 3.4 索引顺序（最左前缀）

attendance 7 张表的结构化索引**一律把 `tenant_id` 放在最左列**，而在单租户（无拦截器）下 SQL 从不带 `tenant_id` 谓词 ⇒ **这些索引的最左前缀整体不可用**，等价于「按 `(user_id, punch_time)` 建的索引按 `(punch_time)` 才能用」。这是「照搬多租户模板」的直接代价。

两条可选路线：
- **路线 A（推荐，改动小）**：把 attendance 表的索引改成不带头 `tenant_id` 的形式（`(user_id,punch_time)`、`(user_id,client_request_id)`、`(user_id,leave_date)`），唯一键保留 `tenant_id` 但改成 `(user_id, client_request_id, tenant_id)` 让业务前缀可用；
- **路线 B**：恢复单租户常量上下文——启动时 `TenantContextHolder.setTenantId(1L)` 并由过滤器/job 兜底传播，让拦截器重新生效（与用户 S-01 的修复方向一致，见 §6.1）。

---

## 4. 字段设计问题

### 4.1 金额精度

| 字段 | 类型 | 判定 |
| --- | --- | --- |
| `foray_procurement_item.quantity` | decimal(18,4) | ✓ 与 `ForayProcurementAmount.MAX_QUANTITY`（4 位小数上限）一致 |
| `foray_procurement_item.unit_price` | decimal(18,2) | ✓ |
| `foray_procurement_item.amount` | decimal(18,2) | ✓ 服务端 `HALF_UP` scale 2 计算，`MAX_TOTAL` 有上下界保护 |
| `foray_procurement_application.total_amount` | decimal(18,2) NULL | △ NULL 分支不可达（S-16） |
| `foray_procurement_invoice.amount` | decimal(18,2) NULL | ✓ 发票金额可为空 |

**没有 double/float 参与任何金额字段**，这一点是干净的。缺口在于：`amount` 是反范式存储（`quantity × unit_price` 的服务端结果），库层没有触发器或生成列保证一致性，只有 `replaceItems` 一条写入路径保证；若未来出现直连修数（运维 SQL），库不会报警（S-24，P3）。

### 4.2 时间字段

- 全部 `datetime`（无 `timestamp`、无 `TIMESTAMP` 时区语义），Java 侧全部 `LocalDateTime`：**统一，无缺口**。
- 业务归一化时区 `Asia/Shanghai` 集中在 `ForayAttendanceCalculator.ZONE`；`ForayScheduleTimeCalculator` 的 `ScheduleTime` 记录也用同一常量。
- 线上 `foray_attendance_punch.punch_time` 注释为「Asia/Shanghai」且由 `LocalDateTime.now(clock)` 产生（`<server>/service/punch/ForayAttendancePunchServiceImpl.java:72`），**没有跨时区换算**。
- 唯一的隐患是 `foray_schedule_reminder.trigger_time` 由 `ForayDueRule.reminderTriggerTime(boundary, advanceMinutes)` 从毫秒时间戳换算回 `LocalDateTime`，若 JVM 默认时区不是 `Asia/Shanghai`，`Instant → LocalDateTime` 换算会偏移 8 小时。**无法确认**部署机的 JVM 时区设置（`TZ` 环境变量不在仓库内）——见 §8。

### 4.3 枚举字段用 tinyint 还是 varchar

**混用且无一致策略**：

| 表 | 枚举列 | 类型 | 规范 |
| --- | --- | --- | --- |
| foray_schedule | type / status | tinyint | tinyint |
| foray_schedule | **priority** | **varchar(16)** | varchar |
| foray_schedule_participant | role | tinyint | tinyint |
| foray_schedule_reminder | status | tinyint | tinyint |
| attendance 全表 | punch_type / source / status / leave_kind / trigger_source / settlement_source / calculation_version | tinyint | tinyint |
| foray_procurement_application | business_status | tinyint | tinyint |
| foray_procurement_invoice | invoice_type | tinyint | tinyint |

`priority` 是唯一一张「同表内两种枚举风格并存」的表：`type`/`status` 用 tinyint，`priority` 用 varchar。它既没有 `CHECK` 约束、也没有对应的字典表，取值合法性完全靠 Service 的正则/长度校验（`validateNameAndPriority` 只校验长度）。

### 4.4 超长字段

| 字段 | 长度 | 是否够 | 依据 |
| --- | --- | --- | --- |
| `foray_procurement_application.remark` / `.reason` | 500 | ✓ | 审批理由 + 备注，500 中文足够 |
| `foray_procurement_item.remark` | 500 | ✓ | |
| `foray_procurement_invoice.remark` | 500 | ✓ | |
| `foray_schedule_reminder.last_error` | 512 | △ | 异常消息不截断写入（S-20） |
| `foray_attendance_settlement_log.failed_user_ids` | 1024 | △ | 逗号拼接，1 个 id 约 4~20 字符，约 50~250 个失败用户就会溢出（S-22） |
| `foray_schedule.description` | 1024 | ✓ | |
| `foray_attendance_leave.reason` / `duty.remark` / `rule.remark` | 255 | ✓ | 单行简短理由 |
| `foray_procurement_invoice.file_url` | 512 | ✓ | 内部 infra 相对路径 |

### 4.5 字符集与排序规则（线上实测）

| 表 | collation |
| --- | --- |
| foray_attendance_*（7 张） | `utf8mb4_0900_ai_ci` |
| foray_schedule_*（3 张）+ foray_procurement_*（4 张） | `utf8mb4_unicode_ci` |

`sql/mysql/README.md` 明确要求「字符集 utf8mb4 / utf8mb4_unicode_ci，与上游 `ruoyi-vue-pro.sql` 一致」，attendance 的建表语句（`foray_attendance.sql:47-48` 等）只写了 `DEFAULT CHARSET=utf8mb4` 而**没有写 `COLLATE`**，于是取服务器默认值。后果：未来若有 `foray_attendance_punch.user_id` 与 `system_users.id` 之间的字符串 JOIN（如按用户名搜索打卡）、或 attendance 表与 schedule 表的 `name`/`description` 参与同一查询，MySQL 会因排序规则不一致抛 `Illegal mix of collations`（S-10）。当前代码没有跨表 JOIN，故尚未暴露。

### 4.6 表结构与需求对照：缺失字段

对照 `docs/dev/demand/backend.md` 的功能点，**没有发现「需求要求、表里没有」的字段**。三处「看起来很缺」其实是有意设计：

| 看起来缺 | 实际 | 判定 |
| --- | --- | --- |
| 打卡表无 `punch_source_ip` / `ua` | `device_id` 已覆盖审计需要 | ✓ |
| 日程无 `recurrence_rule`（重复日程） | 需求未要求重复日程 | ✓ |
| 采购单无 `approver_user_id` | 审批人在 BPM 事实源，`dept_leader_user_id` 只存发起时的部门负责人快照 | ✓ |

真正的「设计缺陷」不是缺字段，而是**冗余字段同源不同步**：`all_day` 与 `precision` 双写（S-17）。

---

## 5. 数据完整性缺口

### 5.1 写入代码、未入库的不变量

| 业务不变量 | 保证方式 | 库层是否有约束 | 缺口 |
| --- | --- | --- | --- |
| 「一个日程只有一个负责人（role=1）」 | `primary_owner` 写 `schedule_id` 或 `0` + `selectOwnerParticipant` 取第一条 | **无**（`idx_participant_primary_owner` 非唯一） | 可以插入两条 role=1 的参与人；S-05 |
| 「参与人列表不含重复用户」 | `normalizeParticipants` 去重 + `uk_participant_schedule_user` | 有（但见 §3.1 的安全性） | S-04 |
| 「同一日程同一提前量只有一条有效提醒」 | `doCreateReminder` 先查 `selectPendingList` | `uk_schedule_advance(sequence_key,deleted)` 只保证 `sequence_key` 唯一 | S-03 |
| 「同一人同一天只能有一条请假」 | 先查后插 | 有（不含 deleted） | S-06 |
| 「值日 date/weekday 二选一」 | `ForayAttendanceDutyModeEnum.of` | 无 CHECK | P3，可接受 |
| 「采购单金额 = 明细合计」 | `sumAmount` 服务端重算，客户端传值忽略 | 无触发器 | S-24 |
| 「采购单编号单调递增且不复用」 | `code_seq` 原子取号 | UK(season,cat_abbr,tenant) | ✓（但租户值为 0，S-02） |
| 「提交时占位防重复提交」 | `updateProcessInstanceIdIfAbsent` 条件更新 `pid IS NULL`（行内 CAS，单行有效） | `UNIQUE(process_instance_id)`（**全局**，跨行有效） | 单行防重已经够用；这条全局唯一键不仅多余，还让不同单据的占位互相冲突（S-07） |
| 「打卡更正只能更正一次」 | 查 `correctedFromId` 非空则拒绝 | 无 | S-21，P3 |
| 「周结算版本只增不改」 | 只 insert，`calculation_version+1` | `uk_summary_tenant_user_week_version` | ✓ |

### 5.2 并发场景

| 场景 | 现状 | 判定 |
| --- | --- | --- |
| 采购编号并发取号 | `INSERT IGNORE` + `UPDATE ... LAST_INSERT_ID(current_seq+1)` + `SELECT LAST_INSERT_ID()` 同一事务同一连接（`ProcurementCodeSeqMapper.java`，`ProcurementApplicationServiceImpl.createApplication` 有 `@Transactional(rollbackFor=Exception.class)` 于 :62） | ✓ 逻辑正确；但依赖「同一 JDBC 连接」这一隐式契约，且 `tenant_id=0`（S-02） |
| 采购重复提交 | 条件更新 `pid IS NULL → "SUBMITTING"`，CAS 语义正确 | ✓ |
| 采购**不同单据并发提交** | 都写同一个字面量 `"SUBMITTING"`，撞 `UNIQUE(process_instance_id)` | ✗ S-07/P0 |
| 打卡幂等 | 唯一键 + 捕获 `DuplicateKeyException` 后回查赢家（`ForayAttendancePunchServiceImpl.java:100-118`） | ✓ 正确示例 |
| 值日并发登记 | 唯一键 + `catch → continue`；因 `createDuty` **无 `@Transactional`**（每条 insert 自动提交），单条失败不影响其他 | ✓（但删后重建仍失败，S-08） |
| 请假并发 | 唯一键 + `catch → 抛 LEAVE_ALREADY_EXISTS`，外层事务回滚 | ✓ |

**结论**：并发路径本身设计得相当扎实（条件更新 + 唯一键 + 幂等回查三件套齐全），真正的漏洞不在并发，而在**「删除后重建」这一串行路径**（R1）。

### 5.3 事务边界

| 方法 | 事务 | 影响 |
| --- | --- | --- |
| `ProcurementApplicationServiceImpl.createApplication` | `@Transactional`（:62） | ✓ 取号与插入同事务 |
| `ProcurementApplicationServiceImpl.submitApplication` | `@Transactional`（:174 附近，L174-227 主体） | ✓ BPM 失败回滚占位 |
| `ForayScheduleServiceImpl.updateSchedule / updateScheduleTime / updateParticipants / deleteSchedule` | `@Transactional(rollbackFor=Exception.class)` | ✓ |
| `ForayAttendanceLeaveServiceImpl.createLeave / deleteLeave` | `@Transactional` | ✓ |
| `ForayAttendanceDutyServiceImpl.createDuty` | **无事务** | 有意为之（每条独立提交，让内层 `catch` 生效）——但 `deleteDuty` 也同等处理，导致删/建不在一个事务里，S-08 的失败无法回滚 |
| `ForayAttendanceWeekServiceImpl.settleWeek` | `@Transactional` | ✓ 单周事务 |

---

## 6. 多租户与单组织

### 6.1 「`tenant_id` 固定为 1」只是一个愿望，不是事实

三方证据：

1. **配置**：`foray-server/src/main/resources/application.yaml:168` 注释「Foray 为单组织，关闭多租户，表内 tenant_id 固定为 1」，:169 `enable: false`。
2. **框架**：`YudaoTenantAutoConfiguration` 用 `matchIfMissing = true` 的 `@ConditionalOnProperty(prefix="yudao.tenant", value="enable")`，`false` ⇒ **整份多租户自动装配（拦截器、Web 过滤器、Job 切面）都不注册**。
3. **上下文**：`yudao-framework/.../tenant/core/context/TenantContextHolder.java:31-33` 是裸 `TransmittableThreadLocal`（无默认值、无兜底），生产代码里唯一写入点是 `TenantRedisMessageInterceptor.java:32`（Redis 消息场景）。正常 HTTP 请求和 XXL-Job 执行中 `getTenantId()` 恒为 `null`。

⇒ **没人写 `tenant_id`**。于是插入时取 DDL 默认值，而默认值分两派：

| 表族 | DDL 默认 | 线上实测 | 与「固定 1」 |
| --- | --- | --- | --- |
| foray_schedule_*（3） | `DEFAULT 1` | 1 | ✓ 巧合正确 |
| foray_procurement_application/item/invoice（3） | `DEFAULT 1` | 1 | ✓ 巧合正确 |
| **foray_procurement_code_seq** | `DEFAULT 1` | **0** | ✗ 代码显式写 0（S-02） |
| **foray_attendance_*（7）** | `DEFAULT 0` | punch 2 行、summary 1 行、day_row 7 行均为 **0** | ✗ 分裂 |

### 6.2 直接后果：周结算候选名单恒空（S-01）

`<server>/service/week/ForayAttendanceWeekServiceImpl.java:206`：

```java
return settleWeekForTenant(weekStart, source, TenantContextHolder.getTenantId());
```

`:278` 与 `:283` 把该值传给两条手写 SQL：

```java
punchMapper.selectDistinctUserIdsByTimeRange(tenantId, from, to)   // ... AND tenant_id = #{tenantId}
leaveMapper.selectDistinctUserIdsByDateRange(tenantId, ...)        // ... AND tenant_id = #{tenantId}
```

`tenantId == null` ⇒ 谓词 `tenant_id = NULL` 恒为 UNKNOWN ⇒ **候选集恒为空**。随后 `:266` 仍然写一条 `settlement_log`（`user_total = 0`），前端看到「本周无需结算」，而所有人都没有周汇总行。`job/ForayAttendanceSettleJob.java:51` 上的 `@TenantJob` 因为没有注册 `TenantJobAspect` 而成为纯装饰。

> 这条路径的**单用户**入口（`getMyWeek`）走 `settleUserWeek`，不经过候选集，因此「我自己看本周」是正常的 —— 这解释了为什么该 bug 至今没被察觉。

### 6.3 唯一键里的 `tenant_id` 是冗余还是有害

| 唯一键 | 含 `tenant_id` | 判定 |
| --- | --- | --- |
| `uk_punch_tenant_user_request` | 是 | 冗余（单租户下恒为同值），**但有害**：它把 `user_id, client_request_id` 挤到第 2、3 列，导致幂等快路径查询无法用索引（§3.2） |
| `uk_summary_tenant_user_week_version` | 是 | 冗余；`user_id` 被挤到第 2 列，`selectByFingerprint` 只能靠 `idx_summary_user_week` 补救 |
| `uk_day_row_tenant_summary_date` | 是 | 冗余且有害：`summary_id` 第 2 列 ⇒ `selectListBySummaryId` 无可用索引 |
| `uk_leave_tenant_user_date` | 是 | 冗余 |
| `uk_duty_tenant_key_user` | 是 | 冗余 |
| `uk_code_seq_season_abbr` | 是 | 冗余，且与代码写入的 0 相互作用（S-02） |
| `uk_participant_schedule_user` / `uk_schedule_advance` / `uk_application_no` / `uk_process_instance_id` | 否 | 与 attendance 口径不一致 |

**建议**：既然确定单组织，就应明确二选一并写进 `README.md`：
- 要么保留 `tenant_id` 列（为将来多组织留路），但**索引/唯一键一律不带 `tenant_id` 前缀**；
- 要么删掉 `tenant_id` 列并让 DO 不再继承 `TenantBaseDO`。

当前「列留着 + 索引带前缀 + 拦截器关掉 + 默认值两派」是四种做法里最糟的组合。

### 6.4 有无漏掉的租户过滤

反向问题：**关掉拦截器后，所有原本依赖自动过滤的跨租户隔离全部消失**。当前单组织无所谓，但代码里有两处「显式忽略租户」的写法已经无法验证其意义：

- `<server>/service/rule/ForayAttendanceRuleServiceImpl.java:55` 的 `TenantUtils.executeIgnore(ruleMapper::selectDefaultGlobalRule)` 加注释「否则拦截器会把 tenant_id=0 过滤掉，永远查不到默认规则」——拦截器已不存在，这层包裹是死代码，且掩盖了 `:49` 的 `selectEnabledRule()` 本来就**不带任何租户条件**（会把任意租户的启用规则当本租户规则）。
- `ProcurementCodeSeqMapper` 三个方法上的 `@InterceptorIgnore(tenantLine = "true", dataPermission = "true")` 同样已无对象。

### 6.5 `foray_single_tenant_cleanup.sql` 到底做什么、是否必要

**是必要的，且不能删。** 脚本 `sql/mysql/foray_single_tenant_cleanup.sql:24-28`：

```sql
UPDATE system_users SET deleted = 1, update_time = CURRENT_TIMESTAMP
WHERE tenant_id <> 1 AND deleted = 0;
```

原因：yudao 基础库自带演示租户 118/119/120/121/122/165，其中 `tenant_id=121` 也有一条 `username='test'`。`yudao.tenant.enable=false` 之后，`SystemUserServiceImpl#getUserByUsername` 不再按 `tenant_id` 过滤，`selectOne` 命中两行 → `TooManyResultsException` → 登录 500。

执行时机（脚本头部注释）：**导入 `00-yudao-schema.sql` 之后、开通任何账号之前**，可重复执行。

**残余风险（S-26）**：脚本只是逻辑删除，被删掉的 `username` 仍留在唯一键里。若将来需要重建同名账号（例如演示租户里也有 `test`），会命中 `system_users` 的唯一键而无法新建。此风险在「单组织、只有 1 个租户」的部署下不会触发，属记录项。

---

## 7. 问题清单（按严重度排序）

### P0 — 阻断

#### S-01 周结算候选名单恒为空（`tenant_id = NULL`）
- **位置**：`<server>/service/week/ForayAttendanceWeekServiceImpl.java:206`（`TenantContextHolder.getTenantId()`）；`:278`、`:283` 传入；`dal/mysql/ForayAttendancePunchMapper.java:95-99`、`dal/mysql/ForayAttendanceLeaveMapper.java:40-43` 的 `AND tenant_id = #{tenantId}`
- **根因**：`yudao.tenant.enable=false`（`foray-server/src/main/resources/application.yaml:169`）使 `YudaoTenantAutoConfiguration` 整体不装配，`TenantContextHolder` 恒为 null（`yudao-framework/.../tenant/core/context/TenantContextHolder.java:31-33`）；而两条手写 SQL 又把 `tenant_id` 当硬谓词。
- **判定**：静默失败，无异常、无日志。结算日志照写 `user_total=0`，前端显示「本周无需结算」。**所有用户永远拿不到周汇总**，且「本周有异常」永远不会出现。
- **修复建议**（任一）：
  1. 去掉两条手写 SQL 的 `AND tenant_id = #{tenantId}`（单组织下它就是噪音），`resolveSettleUserIds` 不再传参；
  2. 或在 `ForayAttendanceSettleJob` / `settleWeek` 入口用常量 `TenantContextHolder.setTenantId(1L)` 显式设定，再在 `finally` 中清除；
  3. 无论选哪个，都要给 `resolveSettleUserIds` 加一行「候选为空时 warn」的日志，避免再次静默。

#### S-07 采购并发提交共用一个 `"SUBMITTING"` 字面量，撞全局唯一键
- **位置**：`<server>/service/application/ProcurementBpmGateway.java:51` `PROCESS_INSTANCE_PLACEHOLDER = "SUBMITTING"`；写入点 `<server>/service/application/ProcurementApplicationServiceImpl.java:209-212`；条件更新 `dal/mysql/application/ProcurementApplicationMapper.java:49-58`（`set(pid,"SUBMITTING").isNull(pid)`）；唯一键 `sql/mysql/foray_procurement.sql:50` `UNIQUE KEY uk_process_instance_id (process_instance_id)`
- **判定**：**任意两张单据不能同时处于「提交中」**。A 单据提交时写入 `SUBMITTING`，B 单据随后提交时条件更新把 B 也写成 `SUBMITTING` → 1062 `Duplicate entry 'SUBMITTING' for key 'uk_process_instance_id'` → 500（`APPLICATION_SUBMIT_PROCESS_EXISTS` 的语义是「你已提交过」，这里却变成了「别人提交过」）。因为在同一事务里，B 会回滚，用户看到 500；重试仍可能失败（A 仍在提交中）。
- **补充**：`updateProcessInstanceIdIfAbsent` 的 `WHERE process_instance_id IS NULL` 本身**已经完成了防重复提交的 CAS**，全局唯一键完全是多余的，反而制造了这个冲突。
- **修复建议**：删掉 `uk_process_instance_id`（改为普通索引 `idx_process_instance_id` 用于 `selectByProcessInstanceId` 回查）；或把哨兵改成带主键的值 `CONCAT('SUBMITTING:', id)`，但那样就得同时改 `clearProcessInstanceId` 的匹配逻辑。**推荐前者**，改动只有一个 DDL 语句。

### P1 — 严重

#### S-02 同一业务域内 `tenant_id` 值分裂：采购流水表是 0，采购主表是 1
- **位置**：`<server>/service/code/ProcurementCodeServiceImpl.java:39,43`（`tenantId != null ? tenantId : 0L`）；`dal/mysql/code/ProcurementCodeSeqMapper.java`（`INSERT IGNORE ... VALUES (..., #{tenantId}, ...)`）；DDL `sql/mysql/foray_procurement.sql:125`（`DEFAULT 1`）、`sql/mysql/foray_attendance.sql:42,67,99,126,148,175,203`（7 张全 `DEFAULT 0`）
- **线上实证**：`foray_procurement_code_seq` → `(2, '2027', 'BZJ', 8, tenant_id=0)`；`foray_procurement_application` 8 行全部 `tenant_id=1`；`foray_attendance_punch` 2 行、`foray_attendance_weekly_summary` 1 行、`foray_attendance_day_row` 7 行全部 `tenant_id=0`；`foray_schedule` 3 行全部 `tenant_id=1`。
- **判定**：配置注释承诺的「固定为 1」在 14 张表里只对 6 张成立。将来若按 `tenant_id` 做数据隔离/迁移/统计，会得到互相矛盾的结果。
- **修复建议**：统一 `DEFAULT 1`，并把 `ProcurementCodeServiceImpl:43` 的兜底改成 `TenantContextHolder.getTenantId() != null ? ... : 1L`（或直接常量 `SINGLE_TENANT_ID = 1L` 提取到公共常量类）；对已存在的 attendance 7 表 + code_seq 做一次性 `UPDATE ... SET tenant_id = 1 WHERE tenant_id = 0 AND deleted = 0`（注意 rule 的全局默认行 `id=1` 是有意 `tenant_id=0`，不应改；改为「按 `tenant_id=0` 找全局默认」的语义后需同步调整 `getEffectiveRule`）。

#### S-03 删除提醒后再建同提前量 → `Duplicate entry`
- **位置**：`<server>/service/reminder/ForayScheduleReminderServiceImpl.java:108-117`（`deleteReminder` 只 `setStatus(CANCELLED)`，**不改 `sequence_key`**）；`:163`（`setSequenceKey(scheduleId + "_" + advanceMinutes)`）；`:154-157`（冲突检查只扫 `selectPendingList`，status=0）；唯一键 `sql/mysql/foray_schedule.sql:108` `uk_schedule_advance(sequence_key, deleted)`
- **判定**：用户修复的 `cancelByScheduleId` 路径（把 `sequence_key` 改成 `原值#时间戳#id`）**只在「取消日程」和「重建提醒」时生效**。而 `DELETE /admin-api/foray/schedule/reminder/delete`（`controller/admin/schedule/ForayScheduleReminderController.java:53-60`）走的是 `deleteReminder`，它把行留在原地且 `sequence_key` 不变；随后用户再 `POST /create` 同 `advanceMinutes`，`selectPendingList` 过滤 `status=0` 看不到这条已取消的行，于是直接插入同 `sequence_key` → `Duplicate entry '3_0-0'`（与用户已修的 bug **完全同一个报错**，不同入口）。
- **附带**：`createReminder(enabled=false)` 也在 `:99-103` 走同一条路（`doCreateReminder(..., CANCELLED, false)`），语义上「关掉提醒」会占住 `sequence_key`，之后 `cancelReminderByScheduleId` 只能把这条已经 `status=4` 的行再改成 `status=4` 并追加后缀（`cancelByScheduleId` 的 `WHERE status IN (0,3)` 不含 4，因此**根本不会**改写它）——即「停用后无论怎么操作都换不到新的 `sequence_key`」。
- **修复建议**：让**所有**「作废提醒」的路径统一走 `cancelByScheduleId`（把 `deleteReminder` 改成 `reminderMapper.cancelByScheduleId(scheduleId, now)` 而不是 `updateById(status=4)`）；`cancelByScheduleId` 的 `WHERE status IN (0, 3)` 改为 `status IN (0, 3, 4)` 以覆盖「已取消但键未改写」的历史行；`enabled=false` 分支不要写 `CANCELLED` 行，改为「不建行」或直接复用 `cancelByScheduleId`。

#### S-04 改两次参与人必然 500（`uk_participant_schedule_user` 第二行 deleted=1 冲突）
- **位置**：`<server>/service/schedule/ForayScheduleServiceImpl.java:172-173`（`updateSchedule`）、`:231-232`（`updateParticipants`）；`dal/mysql/schedule/ForayScheduleParticipantMapper.java:81-84`（`deleteByScheduleId` 只做 MP 逻辑删除）；`insertParticipants` `:362-372`（`setUserKey(scheduleId + "_" + userId)`，无时间戳）；唯一键 `sql/mysql/foray_schedule.sql:79`
- **判定**：`deleteByScheduleId` 的注释写着「逻辑删除会把 userKey 改成『编号_删除时间』」，但代码里**没有任何地方改写 `userKey`**。实际序列：首次改参与人 → 旧行 `deleted=1`、新行 `deleted=0`；第二次改 → 两条 `deleted=0` 都被置 1，此时表里已有两条 `(user_key,1)`，第三行插入 `(user_key,0)` 本身允许，但**下一次**（第三次）删除时会把已有的 `(userKey,1)` 再改一遍……真正致命的时机是：**同一 user_key 的第 2 次 delete** 会尝试把新行也置 1，而 `(userKey,1)` 已经存在 → 1062。简言之：**第 2 次修改参与人（第 3 次落库）必然失败**。
- **线上侧证**：`foray_schedule_participant` 现存 3 行，`user_key` 分别为 `2_1(deleted=1)`、`3_1(deleted=0)`、`4_1(deleted=1)` —— 三条 key **互不相同**，说明线上还没走到「同一日程同一用户改第二次」的路径，问题尚未被触发。
- **修复建议**：与 reminder 的修复保持同构——在 `deleteByScheduleId` 里把 `user_key` 改写成 `user_key + "#" + 时间戳 + "#" + id`（需要一条自定义 `@Update`，MP 的 `delete()` 不支持 set）。或改 `uk_participant_schedule_user` 为 `(schedule_id, user_id, deleted)` 并把 `deleteByScheduleId` 改成按 `schedule_id` 逐行改写。注意：`primary_owner` 的 `0/schedule_id` 哨兵依赖 row 存在，改写 `user_key` 不影响它。

#### S-05 「一日程一负责人」无库层保证（DO 注释谎称唯一键）
- **位置**：`<server>/dal/dataobject/schedule/ForayScheduleParticipantDO.java` 类注释声称存在 `uk_participant_primary_owner`；实际 `sql/mysql/foray_schedule.sql:82` 是 `KEY idx_participant_primary_owner(primary_owner, deleted)`（**非唯一**）；`dal/mysql/schedule/ForayScheduleParticipantMapper.java` 的 `selectOwnerParticipant` 用 `selectFirstOne`
- **判定**：`schedule.owner_user_id` 与 `participant.role=1` 是同一事实的两个副本。`primary_owner` 的「role=1 写 schedule_id，否则写 0」只在 Service 里维护，DB 允许同日程挂两个 `primary_owner = schedule_id` 的参与人；`owner_user_id` 与 `role=1` 的 `user_id` 也可能不一致（`updateParticipants` 里两者分别写入，失败时序不同）。
- **修复建议**：把 `idx_participant_primary_owner` 改为 `UNIQUE (primary_owner, deleted)`——因为 `primary_owner=0` 的普通参与人会互相冲突，所以必须先改成「NULL 表示非负责人」：`primary_owner` 可为 NULL，唯一键 `(primary_owner, deleted)`（MySQL 唯一索引对 NULL 不生效，天然放行多个 NULL）。这一步需要同步改 `insertParticipants` 的 `0L` → `null`，并确认 `ForayScheduleDO` 侧读取逻辑。**或者**干脆删掉 `primary_owner` 列与 `schedule.owner_user_id` 中的一个，消除冗余。

**注**：S-05 与 S-04 的修复方案互斥（S-05 想让 `primary_owner` 唯一，S-04 想按 `user_key` 逐行改写），建议一并设计：`(primary_owner, deleted)` 唯一 + `user_key` 删除时改写前缀，两者不冲突。

#### S-06 请假删了再请同一天 → 永久 `Duplicate entry`
- **位置**：`<server>/service/leave/ForayAttendanceLeaveServiceImpl.java:107`（`deleteLeave` → `leaveMapper.deleteById(id)`，逻辑删除，行仍在）；`:61`（`createLeave` 先 `selectByUserIdAndLeaveDate`，MP 自动加 `deleted=0` 故返回 null）；`:77` `insert` → `:79-82` `catch (DuplicateKeyException)` → `throw exception(LEAVE_ALREADY_EXISTS)` 并回滚整批；唯一键 `sql/mysql/foray_attendance.sql:150` `uk_leave_tenant_user_date(tenant_id, user_id, leave_date)`（**不含 deleted**）
- **判定**：用户删掉 12-05 的请假后，想重新请 12-05，会收到「该日期已有请假记录」——而列表里查不到这条记录（MP 过滤了 `deleted=1`）。**该日期对该用户永久不可再请**。且因为是先查后插，错误信息误导性强。
- **修复建议**（推荐第一种）：
  1. 把唯一键改为 `(tenant_id, user_id, leave_date, deleted)`，与 duty 的做法统一；配合 `deleteLeave` 在删除时把 `leave_date` 保留但 `deleted` 只能是 0/1 —— **注意**：这样又回到 §3.1 的「删两次」问题，需要一个额外的 `deleted` 哨兵（或直接采用「删除时把 `leave_date` 改成一个不可能冲突的过去日期 + 原值存档」）；
  2. 或者物理删除（请假记录的价值在「本周汇总」，汇总行已经落了 `leave_days`，历史请假行不是审计刚需）；
  3. 或者保留 uk 不变，但 `createLeave` 在 `catch` 时回查 `deleted=1` 行并「复活」（MP 无法直接 update 被逻辑删除的行，需自定义 `@Update`）。

### P2 — 一般

#### S-08 值日「删了再登记」被静默吞掉
- **位置**：`<server>/service/duty/ForayAttendanceDutyServiceImpl.java:87-90`（`deleteDuty` 逻辑删除）、`:56-58`（`selectByDutyDateAndUserId` / `selectByWeekdayAndUserId`，MP 带 `deleted=0` → 返回 null）、`:74-77`（insert 抛 `DuplicateKeyException` 后 `log.warn` + `continue`）；唯一键 `sql/mysql/foray_attendance.sql:177` `uk_duty_tenant_key_user(tenant_id, duty_key, user_id, deleted)`（**含 deleted**）
- **判定**：删掉张三 12-05 的值日，再想把张三加回 12-05：查不到 → insert `(duty_key,user,0)` 成功（不冲突！）→ **看起来成功了**；但当某人被删过两次（第二次删除会把新行也置 1，此时已有两条 `(…,1)`）→ 第三次登记 insert 抛 1062 → `catch` 后 `continue` → **静默返回 created=0**，前端提示「已添加 0 人」。用户完全不知道发生了什么。
- **修复建议**：`catch (DuplicateKeyException)` 里不要 `continue`，改为抛出带用户名的业务异常；或按 §3.1(a) 在删除时改写 `duty_key`。

#### S-09 `tenant_id` 左置索引在单租户下全部失效（含 3 条打卡热路径 + 1 条结算明细路径）
- **位置**：索引定义 `sql/mysql/foray_attendance.sql:44-46,101-103,128-129,150-151,177-179,205`；查询 `dal/mysql/ForayAttendancePunchMapper.java`（`selectByUserIdAndClientRequestId` / `selectByUserIdAndPunchTimeAndPunchType` / `selectListByUserIdAndTimeRange`）、`dal/mysql/ForayAttendanceDayRowMapper.java`（`selectListBySummaryId`）、`dal/mysql/ForayAttendanceLeaveMapper.java`（`selectByUserIdAndLeaveDate`）、`dal/mysql/ForayAttendanceDutyMapper.java`
- **判定**：见 §3.2 逐条分析。当前数据量极小（punch 2 行）不体现性能，但 `foray_attendance_punch` 是打卡主表，量级会最先起来，届时每次打卡的幂等检查都是全表扫。
- **修复建议**：§3.2 末尾的 5 条 `ALTER TABLE ... ADD INDEX`。

#### S-10 字符集排序规则分裂（attendance 7 表 `utf8mb4_0900_ai_ci` vs 其余 `utf8mb4_unicode_ci`）
- **位置**：`sql/mysql/foray_attendance.sql:47-48,70-71,104-105,130-131,152-153,180-181,206-207` 等只写了 `DEFAULT CHARSET=utf8mb4` 无 `COLLATE`；对照 `sql/mysql/README.md` §1「utf8mb4 / utf8mb4_unicode_ci」；线上 `information_schema.TABLES` 实测已分裂
- **判定**：跨表字符串比较会抛 `Illegal mix of collations`。当前无跨表 JOIN，属埋雷。
- **修复建议**：`ALTER TABLE ... CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci` 对 7 张 attendance 表；建表脚本补 `COLLATE=utf8mb4_unicode_ci`。

#### S-11 `weekly_summary.rule_id` 的 DO 注释与实现矛盾
- **位置**：DDL `sql/mysql/foray_attendance.sql:83`（`NOT NULL DEFAULT 0`，注释「0 = 内置兜底哨兵」）；DO `<server>/dal/dataobject/attendance/ForayAttendanceWeeklySummaryDO.java:63` javadoc「本次结算使用的规则编号；规则行缺失时为 `null`」；代码 `<server>/service/rule/ForayAttendanceRuleServiceImpl.java:37` `FALLBACK_RULE_ID = 0L`、`<server>/service/week/ForayAttendanceWeekServiceImpl.java:147-149`（显式写 0 并注释「NULL 既不可追溯，也让 rule_id NOT NULL 的约束落空」）
- **判定**：DDL 与代码一致（0 哨兵），**只有 DO 的 25 字 javadoc 是错的、且方向恰好相反**（它说可 null，实现明确防 null）。误导成本：维护者会以为可以存 null，或在报表里把 0 当成「无效规则」丢掉。数据本身无误。
- **修复建议**：改 javadoc 为「规则行缺失时为 0（`FALLBACK_RULE_ID` 哨兵），永不为 NULL」。

#### S-12 `foray_schedule.priority` 枚举口径三方冲突
- **位置**：DDL `sql/mysql/foray_schedule.sql:43` 注释 `'LOW/NORMAL/HIGH/URGENT（与 DO 的 String 字段一致）'` + `DEFAULT 'NORMAL'`；DO `ForayScheduleDO.java` javadoc `P0 / P1 / P2 / P3，可空`；Service 只做长度校验（`ForayScheduleServiceImpl.validateNameAndPriority`）
- **判定**：前端按 P0~P3 传值时，列默认值 `'NORMAL'` 意味着「客户端不传 → NORMAL」，而 P0~P3 这套取值里没有 NORMAL。库里实际存什么完全取决于前端，**没有 CHECK 约束、没有字典、没有换算**。
- **修复建议**：确定一套（建议 `LOW/NORMAL/HIGH/URGENT`，因为 DDL 已经这么写了），改 DO javadoc，Service 加枚举校验；或者反过来把默认值改成 `'P3'`。

#### S-13 `ForayAttendancePunchDO` 注释声称的唯一键不存在
- **位置**：`<server>/dal/dataobject/attendance/ForayAttendancePunchDO.java:25`（javadoc 称 `unique(user_id, punch_time, punch_type)`）；实际唯一键 `sql/mysql/foray_attendance.sql:44` 是 `(tenant_id,user_id,client_request_id)`
- **判定**：「同一秒同类型只能一条」这条不变量**只由 `createPunch` 的先查（`:84-91`）保证**，`correct` 路径插入的替换记录（`ForayAttendancePunchServiceImpl.java:150-166`，`client_request_id = "correction-<id>-<nanoTime>"`）完全绕开了它——因此同一秒同类型可以有多条（原始 + 更正）。这可能是**有意**的（更正需要保留原始记录 + 新记录），但 javadoc 的描述会让后来者以为库在兜底。
- **修复建议**：改 javadoc 写明「唯一性仅按 client_request_id 保证，同刻同类型由服务层去重，更正记录除外」。

#### S-14 采购单/明细入参无长度约束，超长由 MySQL STRICT 抛 500
- **位置**：`controller/admin/application/vo/ProcurementApplicationSaveVO.java:24,27,30`（`season` / `category1` / `remark` 均无 `@Size`）；`controller/admin/application/vo/ProcurementItemSaveVO.java:21,24,27,36`（`materialName` / `spec` / `unit` / `remark` 无 `@Size`）；校验 `ProcurementApplicationServiceImpl.java:368-379`（`validateSeasonAndCategory` 只判空 + 类目枚举 + 明细非空）；DDL `foray_procurement.sql:31-34,64-66,70`
- **判定**：`season` 传 40 个字符 → `DataIntegrityViolationException`（不是业务异常，前端拿不到可读提示）；`category1` 由枚举校验兜住因此安全。
- **修复建议**：给 VO 加 `@Size(max = 32)`（season）/ `@Size(max = 128)`（materialName）等，与 DDL 长度一一对应。

#### S-15 `bit(1)` 与 `tinyint` 混用（同类问题未清干净）
- **位置**：`sql/mysql/foray_schedule.sql:40`（`all_day bit(1)`）、`sql/mysql/foray_attendance.sql:90-91`（`on_leave` / `met_required bit(1)`）；对照 `deleted` 已是 `tinyint`（线上实测全部 `tinyint NOT NULL DEFAULT '0'`）
- **判定**：当前 Connector/J 把 `bit(1)` 映射成 `Boolean` 是能工作的（这几列线上已有数据），所以**不是 bug**；但与用户已修的 `deleted` 属于同一类「bit/tinyint 混用」，且 DDL 里现在有三种布尔表达：`bit(1)`、`tinyint`、`tinyint(1)` 的语义变体。
- **修复建议**：统一为 `tinyint NOT NULL DEFAULT 0`，与 `deleted` 一致；若担心改动风险，至少在 `sql/mysql/README.md` 里写明「布尔列一律用 tinyint」。

#### S-16 `total_amount` NULL 分支不可达
- **位置**：DDL `sql/mysql/foray_procurement.sql:35`（可 NULL）；写库 `ProcurementApplicationServiceImpl.java:63-84`（`createApplication` 恒写 `BigDecimal.ZERO.setScale(2)`）
- **判定**：列可空，但代码永远写 0.00；报表里「NULL（未算过）」与「0.00（算过但没有明细）」无法区分。当前 `submitApplication` 会重算，因此业务上无害。
- **修复建议**：改成 `NOT NULL DEFAULT 0.00`，语义收敛。

#### S-17 `all_day` 与 `precision` 冗余双写
- **位置**：`sql/mysql/foray_schedule.sql:40-41`（DDL 注释自己写「all_day 为展示提示，语义以 precision 为准」）；`ForayScheduleServiceImpl.java:161-165`（两个字段永远同时由 `ForayScheduleTimeCalculator.calculate` 返回的 `ScheduleTime` 赋值）；`ForayScheduleTimeCalculator.inferAllDay(allDay, precision, pointDay)`
- **判定**：两个字段是同一个事实的两个副本，任何直接改库或绕过 Service 的写入都会让它们分叉。
- **修复建议**：删 `all_day` 列（`precision=P_day` 即全天），保留 DDL 注释里「以 precision 为准」的约定即可。

#### S-18 `uk_application_no` / `uk_code_seq_season_abbr` 与逻辑删除的语义纠缠
- **位置**：`ProcurementApplicationServiceImpl.java:117-145`（`deleteApplication` 确实存在，走 `applicationMapper.deleteById`）；`ProcurementCodeSeqMapper.bumpSeq`（`SET ..., deleted = 0`）
- **判定**：① 申请单可被逻辑删除，但只有 `DRAFT` / `REJECTED` 两态可删（`ProcurementBusinessStatusEnum.isSubmitted` 反向判定，`.../enums/ProcurementBusinessStatusEnum.java:69-72`），删除后 `application_no` 因 uk 含 `deleted` 理论上可被同一个编号复用，而编号由 `code_seq` 单调递增产生、不会回头，所以**实际不会重复**——`deleted` 在 uk 里是纯冗余（无害）；② `code_seq` 的 `deleted` 在 `bumpSeq` 里被强制 `deleted=0` 复活，等于「逻辑删除形同虚设」，但既然没有删除入口，属死代码。
- **修复建议**：记录即可，不建议改。

### P3 — 建议

#### S-19 审计列时间戳不是 yudao 标准写法
- **位置**：线上 14 张表 `create_time`/`update_time` 均为 `datetime NOT NULL DEFAULT CURRENT_TIMESTAMP`（`update_time` 带 `ON UPDATE CURRENT_TIMESTAMP`）；`sql/mysql/README.md` §2 要求「`create_time` / `update_time` datetime（由 MP 填充）」
- **判定**：MP 的 `@TableField(fill = ...)` 仍然会写值，所以不会出错；但两套机制同时存在，且在 `update_time` 上 `ON UPDATE` 会覆盖 MP 的手动值（例如需要回填历史时间时会被抹掉）。
- **修复建议**：README 与 DDL 统一，二选一。

#### S-20 `reminder.last_error` 无截断
- **位置**：`sql/mysql/foray_schedule.sql:98`（varchar(512)）；写库 `ForayScheduleReminderJob` 的失败处理（`markFailed` / `markFailedGiveUp`）
- **判定**：异常消息（尤其 BPM / 邮件模板异常）可能超长，触发 `DataTooLongException` 会**在失败处理路径上再失败**，掩盖原始错误。
- **修复建议**：写入前 `StrUtil.maxLength(msg, 500)`。

#### S-21 `corrected_from_id` 无索引、链式更正只能靠代码
- **位置**：`sql/mysql/foray_attendance.sql:34`；约束逻辑 `<server>/service/punch/ForayAttendancePunchServiceImpl.java:131-134`
- **判定**：库层允许 A→B→C 链；代码只在 `correct` 时检查「原记录已有 correctedFromId 则拒绝」。属可接受，记录项。

#### S-22 `failed_user_ids varchar(1024)` 无长度保护
- **位置**：`sql/mysql/foray_attendance.sql:195`；写库 `<server>/service/week/ForayAttendanceWeekServiceImpl.java:249-253`（逗号拼接）
- **判定**：约 50~250 个失败用户即溢出（STRICT 模式下抛异常，结算日志写不进去，正好掩盖了「结算大面积失败」这个最需要被看到的事实）。
- **修复建议**：改 `text`，或改为只存数量 + 另起子表；至少写入时截断。

#### S-23 `remark` / `reason` 语义重叠
- **位置**：`sql/mysql/foray_procurement.sql:34,41`
- **判定**：`remark` 由申请人填、`reason` 由审批终结回写；字段名区分度低，前端容易填错。
- **修复建议**：改名为 `apply_remark` / `close_reason`。

#### S-24 `item.amount` 反范式，无库层一致性保证
- **位置**：`sql/mysql/foray_procurement.sql:69`；计算 `ForayProcurementAmount`
- **判定**：只有 `replaceItems` 一条写路径保证 `amount = quantity × unit_price`，直连修数会破坏一致性。
- **修复建议**：改为生成列 `GENERATED ALWAYS AS (ROUND(quantity * unit_price, 2)) STORED`（MySQL 8 支持），或保持现状但在 README 写明「禁止直连改 amount」。

#### S-25 `invoice_no` 非唯一
- **位置**：`sql/mysql/foray_procurement.sql:107` `KEY idx_invoice_no(invoice_no)`
- **判定**：同一张发票可被重复录入到同一单，金额重复计入。
- **修复建议**：`UNIQUE (application_id, invoice_no, deleted)`（`invoice_no` 可为 NULL，唯一索引对 NULL 不生效，正好放行「发票号待补」的行）。

#### S-26 `foray_single_tenant_cleanup.sql` 的残留唯一键风险
- **位置**：`sql/mysql/foray_single_tenant_cleanup.sql:24-28`
- **判定**：脚本本身**必要**（见 §6.5），但它只做逻辑删除，被删账号的 `username` 仍占着 `system_users` 的唯一键；若日后要重建同名账号会失败。
- **修复建议**：脚本末尾追加「改名」而非仅删除（例如 `username = CONCAT(username, '_tenant', tenant_id)`），把唯一键空间让出来。

---

## 8. 无法确认的事项

| # | 事项 | 无法确认的原因 |
| --- | --- | --- |
| U-1 | 部署机 JVM 默认时区是否为 `Asia/Shanghai` | 时区由容器 `TZ` / `-Duser.timezone` 决定，二者都不在仓库内。若为 UTC，`ForayDueRule.reminderTriggerTime` 的毫秒↔`LocalDateTime` 换算会整体偏 8 小时，进而影响 `trigger_time`。可用 `SELECT NOW(), @@system_time_zone, @@session.time_zone` 与 `java -XshowSettings:properties -version` 对照确认。 |
| U-2 | 前端实际传的 `priority` 取值 | 后端没有枚举校验，DDL 默认 `'NORMAL'`，DO 注释写 `P0~P3`。需要看前端仓库才能判定谁是对的（§S-12）。 |
| U-3 | 是否存在生产环境的 `tenant_id` 非 1/0 的行 | 只连了 NAS 测试库（`foray_oa`，foray 表共 3+3+5+2+1+7+1+1+0+8+1 行）。生产库未连接，未验证。 |
| U-4 | `@Service` 是否注册成功（即 `ForayAttendanceDutyServiceImpl` 抛出的 `DuplicateKeyException` 是否真的被 Spring 的事务边界捕获） | `createDuty` 无 `@Transactional`，理论上每条 insert 独立提交，`catch` 有效；但 `foray-server` 是否在别处用 `@Transactional` 包裹调用方（Controller 层）未能穷举确认。 |
| U-5 | `foray_schedule_reminder.trigger_time` 与 `schedule.end_time` 的时区一致性在夏令时地区的行为 | 中国无夏令时，`Asia/Shanghai` 恒定 +8。若将来部署到有 DST 的时区，`promotion/schedule` 的「到期边界」计算需重新审计——超出当前范围。 |
| U-6 | `system_role_menu` 在重跑 `foray_procurement.sql` 时是否产生孤儿行 | 线上实测 `menu_id BETWEEN 25700 AND 25799` 的 role_menu 孤儿行数为 0，但这是「重跑恰好又插回同样 id」的结果，不是脚本的保证。脚本 `:139-141` 只 `DELETE FROM system_menu`，没有先删 `system_role_menu`，属于隐患（P3，已在 §1.1 R3 归入规格问题，未单列编号）。 |
| U-7 | 前端是否真的会在 `createReminder` 里传 `enabled=false` | 只看了后端接口，前端仓库不在本次范围。S-03 的主路径（`deleteReminder` → `create`）不依赖这个分支。 |

---

## 附：本轮对线上库的只读核对清单

```
SHOW DATABASES                                                        → foray_oa
SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES     → 68 张表，14 张 foray_*
SELECT ... FROM information_schema.COLUMNS WHERE TABLE LIKE 'foray_%' → bit(1)×3、datetime、decimal(18,2)/(18,4)、tinyint deleted
SELECT ... FROM information_schema.STATISTICS WHERE TABLE LIKE 'foray_%' → 与仓库 DDL 完全一致
SELECT ..., tenant_id FROM foray_procurement_code_seq                 → tenant_id = 0
SELECT ..., tenant_id FROM foray_procurement_application              → tenant_id = 1（8 行）
SELECT tenant_id, COUNT(*) FROM foray_attendance_punch GROUP BY 1     → 0（2 行）
SELECT tenant_id, COUNT(*) FROM foray_schedule GROUP BY 1             → 1（3 行）
SELECT id,schedule_id,user_id,role,user_key,deleted FROM foray_schedule_participant → 2_1/3_1/4_1，三条 key 互不相同
SELECT id,schedule_id,advance_minutes,status,sequence_key,deleted FROM foray_schedule_reminder → 4_0 与 4_0#ts#4 ×3 并存（用户已修）
SHOW CREATE TABLE foray_attendance_punch / foray_schedule_participant
```

未执行任何 `INSERT` / `UPDATE` / `DELETE` / `ALTER` / `DROP`。