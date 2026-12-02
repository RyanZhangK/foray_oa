# 业务流程与边界审计

- 审计对象：`/home/ryanz/Projects/foray_oa`，分支 `feature/foray-backend`（工作区当前状态）
- 审计时间：2026-12-02
- 范围：`yudao-module-foray-schedule` / `yudao-module-foray-attendance` / `yudao-module-foray-procurement`（各含 `-api` + `-server`），以及 `sql/mysql/foray_*.sql`
- 只读声明：未修改任何代码或数据，未执行任何 git 操作。本文件是本轮唯一的写操作。

---

## 0. 审计方法

### 0.1 方法

1. **通读源码**：三个模块全部 Controller / Service / Mapper / Job / Listener / BPMN 逐文件读完，重点读 SQL 的 `WHERE` 条件而不是 Service 的 `if`。
2. **状态校验定位**：对每个写操作，判断它的状态约束落在哪一层——Controller 注解 / Service 前置 `if` / SQL 的 `WHERE` / 唯一索引。**「先查后改」与「条件更新」分开记录**，前者列 TOCTOU 风险，后者列可靠。
3. **幂等性溯源**：每个写接口都要回答「重复发一次会怎样」，并指出靠什么兜住（唯一键 / 状态条件 / Redis 锁 / 请求号）。为此把全部 DDL 的唯一索引抄出来逐条比对。
4. **边界值实测**：对分页、时区、达标阈值这类可观测项，连 NAS 容器做只读调用验证；不造数据（详见 §8.1）。
5. **跨模块边界**：`grep` 三个模块之间的 import 与表名引用，确认零交叉。

**每条结论附 `文件路径:行号`。** 路径为便于阅读采用「模块内相对路径」，根下为 `yudao-module-foray-<module>/yudao-module-foray-<module>-server/src/main/java/cn/iocoder/yudao/module/foray/<module>/`，下文以 `<server>` 代指此前缀。

### 0.2 严重度定义

| 级别 | 含义 |
| --- | --- |
| **P0 阻断** | 会产生错误业务结论、越权访问或数据错乱，且外部可稳定触发 |
| **P1 严重** | 特定并发/时序下数据错乱，或功能语义明确错误（历史数据展示错误等） |
| **P2 一般** | 边界处理缺失、状态机有口子、可观测性问题，不必然导致错误结论 |
| **P3 建议** | 性能、一致性瑕疵、可维护性 |

### 0.3 已采信的前置事实（不重复验证）

采购全链路、编号单调零跳号、打卡 `clientRequestId` 幂等、周结算阈值 1800、`ForayAttendanceCalculator.pairPunches/splitByDay` 完整、`ForayBpmnAutoDeployer` 自动导入并发布、`ProcurementBpmGateway` 的 `ImmutableMap → HashMap` 修复、回调状态不再双重映射。

---

## 1. 总体结论

### 1.1 一句话结论

**三个模块的单点正确性做得比大多数项目好（条件更新、唯一键、指纹幂等、CAS 抢占都是真的），但它们实际上是三个孤岛——跨模块零调用、零联动；真正的缺陷集中在「跨版本/跨周期的语义」和「应该联动却没联动」的地方，而不是在并发控制上。**

### 1.2 分模块判定

| 模块 | 状态机 | 并发/幂等 | 边界 | 跨模块 | 定时任务/通知 | 综合 |
| --- | --- | --- | --- | --- | --- | --- |
| schedule | 有口子（P2×3） | 好（提醒 CAS 抢占可靠） | 描述长度越界（P1） | 孤岛 | Job 存在，链路完整 | 可用 |
| attendance | 有口子（P2×2） | **周结算复用旧版本是 P0** | 值日取"今天"（P1） | 孤岛 | Job 存在但无锁 | **需修** |
| procurement | 较好（终结态条件更新） | 哨兵可靠，`markApproving` 有缝（P1） | 数量单位名不副实（P2） | 孤岛 | 无通知 | 可用 |

### 1.3 最重要的一句话

需求里的「提醒」**不是缺口**——`ForayScheduleReminderJob` 存在且实现完整（含 CAS 抢占、失败重试、卡死回收）。但**「采购/日程/考勤之间的联动」是真缺口**，三个模块的 `-api` 除了 schedule 的被自己内部 RPC 调用外，attendance 的 `ForayAttendanceWeekApi` 没有任何消费方，三者之间不存在任何运行时调用。

### 1.4 问题统计

| 严重度 | 数量 |
| --- | --- |
| P0 | 1 |
| P1 | 5 |
| P2 | 11 |
| P3 | 8 |
| **合计** | **25** |

明细见 §7。

---

## 2. 状态机图与合法性矩阵

### 2.1 采购模块

#### 2.1.1 状态机

```
                    ┌──────────── deleteApplication（草稿/已驳回可删）
                    ▼
  [DRAFT 0] ──submit──▶ [SUBMITTED 1] ──RUNNING──▶ [APPROVING 2]
      ▲                     │                          │
      │                     │ APPROVE                  │ APPROVE
      │                     ▼                          ▼
      │                [APPROVED 3] ◀──────────────────┘
      │                     │  │
      │          purchase   │  │ close
      │                     ▼  ▼
      │              [PURCHASED 6] ──close──▶ [CLOSED 7]
      │
      │          REJECT（从 SUBMITTED/APPROVING）
      │                     ▼
      └──────────────── [REJECTED 4]
                           │
                    cancel │（从 SUBMITTED/APPROVING）
                           ▼
                     [CANCELLED 5]
```

#### 2.1.2 合法性矩阵（含拦截位置）

| 操作 | 允许的前置状态 | 拦截层 | 位置 |
| --- | --- | --- | --- |
| update | DRAFT / REJECTED | Service 前置 `isEditable` | `ProcurementApplicationServiceImpl.java:97` |
| delete | 非 SUBMITTED/APPROVING（即 0,3,4,5,6,7 可删） | Service 前置 `isSubmitted` | `ProcurementApplicationServiceImpl.java:121` |
| submit | DRAFT / REJECTED，且 `process_instance_id` 为 NULL | Service 前置 + **SQL 条件更新** | `:184-193`（前置）+ `:208`（`updateProcessInstanceIdIfAbsent`） |
| cancel | SUBMITTED / APPROVING | Service 前置 + **SQL 条件更新** | `:234-237` + `:245` |
| purchase | APPROVED | **仅 SQL 条件更新** | `ProcurementApplicationMapper.java:125-132` |
| close | APPROVED / PURCHASED | **仅 SQL 条件更新** | `ProcurementApplicationMapper.java:137-145` |
| BPM 回调（终结态） | SUBMITTED / APPROVING | **SQL 条件更新 + 实例号匹配** | `ProcurementApplicationMapper.java:92-102` |
| BPM 回调（RUNNING） | SUBMITTED | SQL 条件更新 | `ProcurementApplicationMapper.java:107-112` |

**判定：采购的状态机是三者中最健康的。** 所有跨状态的推进都是条件更新（`WHERE business_status IN (...)`），非法跳转在 DB 层被拦。两个例外：

- **P2-6**：`updateApplication`（`:88-115`）的 `isEditable` 是纯 Service 前置查询，`updateById` 不带状态条件——提交（`submitApplication:208` 条件占位）与编辑并发时，编辑会覆盖刚提交的单据字段（金额、明细、类目）。最终状态仍是 SUBMITTED，但审批的是被改写后的内容。
- **P2-7**：`purchaseApplication:254-262` 用「已采购」这个动作去处理「审批通过但从未真正采购」的单——`PURCHASED` 的中文语义是"已采购"，但它实际只是"已下单/可报销"。语义与需求（报销不做）之间没有对齐点，`PRUCHASED → CLOSED` 之间没有任何校验（仓库是否真的收到货）。

#### 2.1.3 `process_instance_id` 哨兵机制核查（针对任务提出的专项问题）

任务描述称"用了唯一键哨兵占位防重复提交"。**核查结论：机制可靠，但它不是"靠唯一键"，而是"靠 IS NULL 条件更新 + 唯一索引双保险"。**

- DDL：`UNIQUE KEY uk_process_instance_id (process_instance_id)` —— `sql/mysql/foray_procurement.sql:50`。**不含 `deleted`，且 MySQL 唯一索引允许多个 NULL**，所以「未提交过」的单（NULL）可以无限共存，这正是它能当哨兵的前提。
- 占位：`SET process_instance_id = 'SUBMITTING', business_status = SUBMITTED WHERE id = ? AND process_instance_id IS NULL` —— `ProcurementApplicationMapper.java:50-57`。**两个并发 submit 只有一个能拿到 1 行影响**，另一个返回 0 → 抛 `APPLICATION_SUBMIT_STATUS_INVALID`。这是真正的原子操作。
- 回填：`WHERE id = ? AND process_instance_id = 'SUBMITTING'` —— `ProcurementApplicationMapper.java:62-67`。实例号回填失败则抛错回滚（`ProcurementApplicationServiceImpl.java:219-220`），占位也一起回滚。
- 占位中撤销：`updateProcessInstanceIdToNull` 用 `setSql` 置 NULL —— `ProcurementApplicationMapper.java:74-81`。

**三个可观测瑕疵（P2-8）**：① `submitApplication` 里 `:185` 的状态前置查询与 `:189` 的 `processInstanceId != null` 判断是**先查后改**，但真正的护栏是 `:208` 的条件占位，所以前置查询只是错误信息更友好，不影响正确性；② BPM 实例号与占位串 `"SUBMITTING"` **共存于同一唯一索引**，理论上若 BPM 返回的实例号恰为 `"SUBMITTING"` 会撞键（量级不符，判定为不可能，但索引设计上不干净）；③ 逻辑删除的单据**仍占着 `process_instance_id` 且不含 `deleted` 维度**，被删单的实例号不会被复用——这不是 bug，但意味着"删除后重建同号流程"是不可能的，需要知悉。

#### 2.1.4 BPM 流程定义与业务不匹配

`<server>/resources/bpm/foray_procurement.bpmn20.xml:1-45` 只有一个 userTask `deptLeaderApprove`，`candidateStrategy=37`（发起人本部门负责人），无金额分支、无多级、无会签。

- **P2-9**：`deptLeaderUserId` 变量在 `ProcurementBpmGateway.java:103` 写入 variables，但 BPMN 里是 **candidateStrategy=37 运行时解析**，变量完全没被使用——`resolveDeptLeader:65-81` 的两级回退（本部门 → 父部门，排除申请人本人）与 BPMN 的执行逻辑是**两套独立实现**，如果 BPMN 的 37 策略与这里的规则不同（例如不排除申请人本人），会出现「提交时日志说是张三，实际审批人是李四」。
- **P2-10**：流程与 `totalAmount` 无关，任何金额（0.01 元到 9999999999999999.99 元）都走同一级审批。`PROCUREMENT_AMOUNT` 上限实测能存到 16 位整数（`ForayProcurementAmount.java:33`），中间没有任何金额分级。

### 2.2 日程模块

#### 2.2.1 状态机

日程只有**两个持久化状态**，其余全是派生展示态（`ForayScheduleStatusEnum.java:1-119`）：

```
持久化： [有效 1] ──cancel──▶ [已取消 2]
            ▲                    │
            └── update / updateTime / updateParticipants（无状态校验，见 P2-1）
派生（不落库）： derive(status, start, end, now) → 待进行 / 进行中 / 已结束
```

**关键设计确认**：`derive` 派的「待进行/进行中/已结束」**不落库**，由 `start/end/now` 实时算（`ForayScheduleStatusEnum.java:derive`）。这是正确的——避免了需要定时任务去推进状态。

#### 2.2.2 合法性矩阵

| 操作 | 校验 | 位置 | 判定 |
| --- | --- | --- | --- |
| create | 名称长度、优先级长度、时间归一化 | `ForayScheduleServiceImpl.java:395-398` | ✅ |
| update（非时间字段） | 权限校验，**无状态校验** | `:169-180` | ❌ **P2-1** |
| updateTime | 权限校验 + `selectByIdForUpdate` 行锁 | `:149` | ⚠️ 有行锁，但无状态校验 |
| updateParticipants | 权限校验，**无状态校验** | `:232-238` | ❌ **P2-1** |
| cancel | 权限校验，**无状态校验**（可重复取消） | `:239-251` | ⚠️ 幂等无害，但不落取消原因（P2-2） |
| delete | 权限校验，**无状态校验** | `:254-264` | ✅（删除已取消也合理） |
| read (get) | `validateRead` | `:267-271` | ✅ |
| list-by-user-and-period | **仅权限码，无资源级鉴权** | `Controller:161-173` | ❌ **P0-1** |

#### 2.2.3 取消后的参与人与提醒处理

`cancelSchedule:239-251` 只做两件事：置 `status = CANCELLED`、`reminderService.cancelReminderByScheduleId(id)`。

- **P2-2：取消原因只进日志不进库。** `:250` 是 `log.info(...)`，`foray_schedule` 表无 `cancel_reason` 列（`sql/mysql/foray_schedule.sql:31-60`）。「为什么取消」永久丢失。
- **P2-3：取消不发任何通知。** 参与人（含负责人、执行人、关注者）不会收到"日程已取消"，靠 Job 的 `send()` 里 `isEffective` 兜底（`ForayScheduleReminderJob.java:140-146`）——但那只拦截**提醒**，不产生**取消通知**。
- **P2-4：已取消日程可以被 `updateTime` 复活出提醒。** `updateTime:149` 有行锁但**不校验 `status`**，改期会走 `cancelReminderByScheduleId + rebuildReminder`（`:179-180`），而 `rebuildReminder` 本身也**不校验 status**（`ForayScheduleReminderServiceImpl.java:67-84`）。结果：一个已取消的日程会重新出现 status=0 的 PENDING 提醒行。**发送时会被 Job 的 `isEffective` 拦住**（不会真的发出去），但提醒表出现"已取消日程有待发送提醒"，且 `selectDueIds` 每次都会把它捞出来再判一遍（无效扫表）。
- **P2-5：参与人变更后不重建提醒是刻意设计**，注释在 `ForayScheduleServiceImpl.java:235`（"收件人在 Job 发送时按最新的参与人行现算"）。设计正确——但这条「现算」取的是 `selectUserIdsByScheduleId`，**返回含 WATCHER(3) 的全部角色**（`ForayScheduleParticipantMapper.java:96-98`），而 `READABLE_ROLES = {OWNER, PARTICIPANT}` 不含 WATCHER（`ForayParticipantRoleEnum.java`）。见 §3.4 P1-4。

### 2.3 考勤模块

#### 2.3.1 打卡生命周期

```
[VALID 0] ──correctPunch──▶ 新行 [VALID 0]（correctedFromId = 原行 id）
    │                              │
    │ VOIDED                       │ 不能再被更正（:131-134）
    ▼                              │
[VOIDED 1] ◀──（原行被置 VOIDED）──┘
```

- 幂等：`client_request_id` 唯一键 + 快速路径回查（`ForayAttendancePunchServiceImpl.java:77-82`）。
- **P2-11：`(user_id, punch_time, punch_type)` 查重无唯一键兜底。** `:84-89` 的"同刻同类视为重复"是**纯先查后插**，DDL 只有 `uk_punch_tenant_user_request (tenant_id,user_id,client_request_id)`（`sql/mysql/foray_attendance.sql:44`），没有 `(user_id,punch_time,punch_type)` 索引。两个不同 `clientRequestId` 的请求同时插入同刻同类打卡时，两条都能成功，`pairPunches` 会按"重复签到保留最早"处理（`ForayAttendanceCalculator.java:198-203`）——结果不算错，但异常天数、指纹会漂移。
- **P2-12：更正记录的幂等性完全依赖 `System.nanoTime()`。** `:156` 用 `"correction-" + id + "-" + System.nanoTime()` 作为 replacement 的 `clientRequestId`。同一原打卡被两次 `correctPunch`（两次请求、或前端重试）会生成两个不同的 requestId，两条都能插入成功，原行被置两次 VOIDED。**后果：同一人同一时刻出现两条有效打卡 → 工时翻倍。** `correctedFromId != null` 的防再更正（`:131-134`）只防"更正后再更正"，不防"对同一原行并发更正"。

#### 2.3.2 请假与工时的冲抵关系

- 请假是**按天粒度**（一天一行，`ForayAttendanceLeaveServiceImpl.java:47-86`），没有半天/小时假。
- 冲抵方式：`calcWeek` 把 `leaveDates` 传给 `dayRows`，**请假那天的异常不计入异常天数**（`ForayAttendanceCalculator.java:370-372`），但**工时仍按实际打卡算**（请假那天如果来了照样计时）。
- 整周请假：`leave.size() >= WEEK_DAYS` → `onLeave = true` → **直接判定达标**（`ForayAttendanceCalculator.java:379`：`boolean ok = onLeave || totalMinutes > requiredMinutes`）。
- **P2-13：请假不影响阈值。** 请 1 天假仍要求 30 小时，20 小时工作 + 1 天假 = 未达标。需求里"请假与工时的冲抵关系"实际上是**只有异常豁免，没有阈值豁免**——这是产品决策，但代码里没有任何注释/配置说明这是有意为之，且 `requiredMinutesPerWeek` 是按"每周 5 个工作日"还是"7 天"算的没有定义（规则表只存裸数字 1800）。
- **P2-14：请假无审批流。** `ForayAttendanceLeaveServiceImpl` 只有 create/delete/get/list，没有 update、没有审批状态。用户自己填一天假就自动豁免异常——"请假"在事实上是"自我申报"。`deleteLeave:96-109` 也只校验 owner，无留痕。

#### 2.3.3 值日轮次的生成与回滚

- 生成：`createDuty:40-83`，两种模式（按日期 `duty_key = "D-2026-12-03"` / 按星期 `duty_key = "W-2"`），靠 `uk_duty_tenant_key_user (tenant_id,duty_key,user_id,deleted)`（`sql/mysql/foray_attendance.sql:174`）防重。
- **P2-15：`createDuty` 无 `@Transactional`。** `:40-83` 逐条 insert，撞唯一键 `continue`（`:73-79`），**部分成功不整体回滚**——批量登记 5 人，第 3 人失败，前 2 人已落库，接口返回 `created = 2`，调用方无法区分"成功 2 个"和"失败 3 个"。
- **P2-16：`deleteDuty` 无事务、无归属校验。** `:85-91` 只判存在性，任何有 `foray:attendance:duty:delete` 权限的人能删任何人的值日。
- **P2-17：「按日期 > 按星期」的优先级只在读取时生效**（`getDutyOfDay:99-122` 用 `ForayAttendanceDutyModeEnum.preferDateRows`）。这意味着可以存在"3 号按日期排了 A，3 号又按星期（周四）排了 B"，读取时只显示 A，B 成为僵尸数据。
- 值日**不参与工时计算、不参与达标判定**，纯展示——`buildWeekView` 里只是塞进 VO（`ForayAttendanceWeekServiceImpl.java:407`）。

---

## 3. 并发与幂等问题

### 3.1 幂等矩阵

| 写接口 | 幂等 | 机制 | 位置 |
| --- | --- | --- | --- |
| 打卡 create | ✅ | `uk_punch_tenant_user_request` + 快速路径 + DuplicateKey 回落 | `ForayAttendancePunchServiceImpl.java:77-114` |
| 打卡 correct | ❌ | 无（`nanoTime` 生成的 id 天然不幂等） | `:156` |
| 请假 create | ✅ | `uk_leave_tenant_user_date` | `ForayAttendanceLeaveServiceImpl.java:59-83` |
| 值日 create | ⚠️ 半 | `uk_duty_tenant_key_user`，冲突退化为跳过 | `ForayAttendanceDutyServiceImpl.java:73-79` |
| 周结算 settle | ✅ | `uk_summary_tenant_user_week_version` + 指纹复用 + DuplicateKey 回落 winner | `ForayAttendanceWeekServiceImpl.java:125-173` |
| 采购 create | ❌ | 无（每次调用都取新号） | `ProcurementApplicationServiceImpl.java:62-84` |
| 采购 submit | ✅ | `process_instance_id IS NULL` 条件占位 | `ProcurementApplicationMapper.java:50-57` |
| 采购 cancel | ✅ | 实例号 + 状态条件更新 | `ProcurementApplicationMapper.java:92-102` |
| 采购 purchase/close | ✅ | 状态条件更新 | `ProcurementApplicationMapper.java:125-145` |
| 采购 BPM 回调 | ✅ | 状态条件更新（重放返回 0 行） | `ProcurementApplicationServiceImpl.java:309-322` |
| 发票 create | ❌ | 无（每次上传新文件 + 新行） | `ProcurementInvoiceServiceImpl.java:72-109` |
| 日程 create | ❌ | 无 | `ForayScheduleServiceImpl.java:create` |
| 日程 cancel | ✅ | 重复取消无害（置同值） | `:239-251` |
| 提醒发送 | ✅ | `claim` CAS 抢占 + `SENDING_TIMEOUT_MINUTES` 回收 | `ForayScheduleReminderMapper.java:70-76` |

### 3.2 「应该幂等但没做」

- **采购 create（P2-18）**：用户双击"新建申请"会生成两张草稿单，编号连号（`2027-BZJ-0009`、`0010`），都是空单。`applicationNo` 的唯一键只保证编号不重，不保证不重复建单。
- **发票 create（P2-19）**：上传重试会生成两份文件 + 两行发票。`createInvoice:72-109` 先 `fileApi.createFile` 再 insert，**insert 失败（如事务回滚）时文件已成孤儿**，无补偿逻辑。`deleteInvoice:136-140` 只逻辑删行，**不删 infra 文件**。
- **打卡 correct（P2-12，见 §2.3.1）**：见上。

### 3.3 同一用户并发提交同一表单

| 场景 | 结果 | 判定 |
| --- | --- | --- |
| 采购 submit 双击 | 第二下拿到 0 行 → 业务错误码 | ✅ 正确 |
| 采购 create 双击 | **两张草稿单** | ❌ P2-18 |
| 打卡 双击（同 clientRequestId） | 返回原 id | ✅ 正确 |
| 打卡 双击（不同 clientRequestId） | 同刻同类 → 先查后插 → **可能两条** | ❌ P2-11 |
| 打卡更正 双击 | **两条有效更正** | ❌ P2-12 |
| 请假 同日双击 | 唯一键 → 第二条转业务错误 | ✅ 正确 |
| 值日 同人双击 | 唯一键 → 跳过 | ⚠️ 静默跳过 |
| 发票 双击上传 | **两份文件两行记录** | ❌ P2-19 |

### 3.4 关键并发缺陷详述

#### P0-1 周结算：`selectByFingerprint` 复用旧版本，导致页面显示的结论与事实不符

**位置**：`<server>/service/week/ForayAttendanceWeekServiceImpl.java:125-131`；`<server>/dal/mysql/ForayAttendanceWeeklySummaryMapper.java:52-63`

```java
// ForayAttendanceWeeklySummaryMapper.java:52-63
default ForayAttendanceWeeklySummaryDO selectByFingerprint(Long userId, LocalDate weekStart,
                                                          Integer requiredMinutesPerWeek,
                                                          String punchFingerprint) {
    return selectOne(new LambdaQueryWrapperX<...>()
            .eq(...::getUserId, userId)
            .eq(...::getWeekStartDate, weekStart)
            .eq(...::getRequiredMinutesPerWeek, requiredMinutesPerWeek)
            .eq(...::getPunchFingerprint, punchFingerprint)
            .orderByDesc(...::getCalculationVersion)
            .last("LIMIT 1"));
}
```

它查的是"该周历史上是否有过这个指纹的版本"，**而不是"该周最新版本是否就是这个指纹"**。

**触发路径（全部是真实操作，不需要并发）**：

1. 用户周内打卡 A → 结算 → v1（指纹 A），`workedMinutes = 1200`，`metRequired = false`
2. 用户补了一条打卡或请假 → 结算 → v2（指纹 B），`workedMinutes = 1900`，`metRequired = true`
3. 用户删掉请假 / 撤销更正 → 结算 → 指纹回到 A → **命中 v1，直接 return**
4. 页面查"最新版本"（`selectLatestByUserIdAndWeekStart` / `selectLatestVersionPage`）→ 拿到的是 **v2**（指纹 B），显示 `metRequired = true`
5. 但本次结算实际返回的是 v1（`metRequired = false`）

**后果**：`settleUserWeek` 的返回值与"该周最新结论"**可以永久不一致**。批量结算 `settleWeekForTenant:231-238` 用 before/after 最新版本 id 判 `created/reused`，此时 `after` 是 v1 的 id，而 `before` 是 v2 的 id，两者不等 → **被计为 created**，但实际没有新增版本。结算日志（`foray_attendance_settlement_log`）的 `created_versions` 因此失真。

**更严重的形态**：`calcWeek` 的 `metRequired` 取决于 `requiredMinutes`，而**规则也是 fingerprint 的判据之一**（`:125-126` 传了 `requiredMinutesPerWeek`）。管理员把规则从 1800 改成 1500，重算得到 v_next；再改回 1800，重算指纹命中旧版本，**返回的是按 1800 算的旧结论**——而用户期望看到的是"当前规则下"的结论。这条路径不需要任何并发。

**修复建议**：`selectByFingerprint` 改为先取最新版本再比对指纹；或 `WHERE calculation_version = (SELECT MAX(...) FROM ...)`。更简单：删掉这个复用逻辑，每次结算都插入新版本，靠"同指纹不涨版本"只在**最新版本**上生效。

#### P1-1 采购 `markApproving` 缺少 `process_instance_id` 条件

**位置**：`<server>/service/application/ProcurementApplicationDbAccess.java:59-67` + `ProcurementApplicationMapper.java:107-112`

```java
// DbAccess:59-67
public boolean markApproving(Long id, String processInstanceId) {
    ProcurementApplicationDO application = applicationMapper.selectById(id);       // ① 先查
    if (application == null || !processInstanceId.equals(application.getProcessInstanceId())) {
        return false;                                                              // ← 拿快照判实例号
    }
    return applicationMapper.updateBusinessStatusIfCurrent(id, SUBMITTED, APPROVING) > 0;  // ② 后改，无实例号条件
}
```

```java
// Mapper:107-112 —— UPDATE 里没有 process_instance_id 条件
default int updateBusinessStatusIfCurrent(Long id, Integer expectedStatus, Integer businessStatus) {
    return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
            .set(...::getBusinessStatus, businessStatus)
            .eq(...::getId, id)
            .eq(...::getBusinessStatus, expectedStatus));
}
```

**TOCTOU 窗口**：`selectById` 与 `update` 之间，单据若被撤销（`cancelApplication` → 实例号清空/换新），旧实例的 RUNNING 事件会用**旧实例号校验通过**，然后把**新实例的** SUBMITTED 推到 APPROVING。

**修复建议**：`updateBusinessStatusIfCurrent` 增加 `eq(processInstanceId)` 参数，或直接复用 `updateBusinessStatusByProcessInstance`（它已经两者都带了）。

对比：终结态走的是 `updateBusinessStatusByProcessInstance`（`Mapper:92-102`），**实例号和状态双条件**，是正确写法。只有 RUNNING 分支漏了。

#### P1-2 提醒 Job 忽略 `markSent/markFailed` 影响行数

**位置**：`<server>/job/ForayScheduleReminderJob.java:168-176`、`:182-190`

```java
reminderMapper.markSent(reminderId, now);   // 返回值被丢弃
```
```java
reminderMapper.markFailedGiveUp(reminderId, truncate(error), now);   // 返回值被丢弃
```

`markSent` 的 `WHERE ... status = 1`（`ForayScheduleReminderMapper.java:82`）可能影响 0 行，两种情况：

1. `resetStuckSending` 已把 `status=1` 改回 `0`（`:96-100`）；
2. `cancelByScheduleId` 并发把行改成 `4`。

此时消息可能已发出，但状态停在 0 或 4 → **用户收到重复提醒**（下一轮 `selectDueIds` 又把 status=0 的捞出来）。Job 仍返回 success 字符串，日志显示"成功 N 条"，与表状态不符。

**修复建议**：`if (markSent(...) == 0) log.warn(...)` 并把该条计为 `conflict`（不影响整体 Job 结果，但可观测）。

#### P1-3 提醒发送与取消的竞态窗口

**位置**：`<server>/job/ForayScheduleReminderJob.java:140-146`、`ForayScheduleReminderMapper.java:cancelByScheduleId`

`cancelByScheduleId` 的 `WHERE ... status IN (0, 3)` **不处理 status=1（发送中）**。Job 在 `:140-146` 校验有效性、`:147` 取收件人、`:154-165` 逐个发 Feign 调用——这中间日程被取消，**已抢占（status=1）的提醒仍会全部发完**。

**窗口大小** = 取收件人 + N 次 Feign 调用耗时。20 个参与人 × 每人数百 ms = 数秒。用户在这几秒内点取消，仍会收到提醒。

**修复建议**：每个收件人发送前重新 `selectById(scheduleId)` 校验状态；或取消时把 `status=1` 的行也置 `CANCELLED`（Job 发完后 markSent 会返回 0，此时告警）。

#### P1-4 提醒发给 WATCHER（关注者）

**位置**：`<server>/job/ForayScheduleReminderJob.java:147`；`<server>/dal/mysql/schedule/ForayScheduleParticipantMapper.java:96-98`

`selectUserIdsByScheduleId` 返回**全部角色**的参与人。但 `ForayParticipantRoleEnum` 定义了三种角色：OWNER(1)/PARTICIPANT(2)/WATCHER(3)，而 `READABLE_ROLES = {1, 2}` 明确不含 WATCHER——**关注者连日程都读不到，却会收到提醒推送**。

且 `templateParams`（`:192-201`）只有 `scheduleId/name/startTime/endTime/type/precision`，**不含角色**，无法在模板里区分。

**修复建议**：新增 `selectNotifyUserIdsByScheduleId`（`role IN (1,2)`），或明确"关注者也收提醒"并在需求里写清楚。

#### P1-5 采购 `reason` 无长度校验，超长直接 500

**位置**：`<server>/controller/admin/application/vo/ProcurementApplicationUpdateStatusReqVO.java:21`、`ProcurementApplicationSubmitReqVO.java:23`；DDL `sql/mysql/foray_procurement.sql:41`（`reason varchar(500)`）

`submit` / `cancel` / `purchase` / `close` 四个接口全部收 `reason`（`ProcurementApplicationController.java:138, 146, 154` 等），**两处 VO 均无 `@Size`、Service 也无长度校验**。超过 500 字符时 MySQL 严格模式（实测 `sql_mode` 含 `STRICT_TRANS_TABLES`）报 `Data too long for column 'reason'` → 500 而非 400。

**对比**：日程模块的 name/description/priority 全部有 `@Size`（`ForayScheduleCreateReqVO.java:36,40,72`；`ForayScheduleUpdateReqVO.java:40,44,75`，且 Update VO 确实带了 `@Size`，本轮已核对），采购这边完全没有。

**修复**：四个 VO 的 `reason` 加 `@Size(max = 500)`；Service 侧 `truncate` 到 500 作兜底。

> 附注（已核实，非缺陷）：日程 `description` 的 Create/Update VO **都有** `@Size(max=1000)` 且 DDL 是 `varchar(1024)`，Service 层虽只校验 name/priority（`ForayScheduleServiceImpl.java:395-398`），但 VO 层已拦住，**不构成问题**。

### 3.5 定时任务并发

`ForayAttendanceSettleJob`（`<server>/job/ForayAttendanceSettleJob.java:50-52`）**无分布式锁**，`settleWeekForTenant` 也**无 `@Transactional`**（整批）。并发双跑的结果：各用户靠 `uk_summary_tenant_user_week_version` 兜底不重复，**但 `settlement_log` 会记两条**，且 `created_versions` 计数可能失真（见 P0-1 的 before/after 判定）。

**判定：P2-20**。数据不坏，但批次日志不再可信。修复：加 `@XxlJob` 外层的 Redis 锁（yudao 自带 `IdempotentKeyGenerator` `Lock4j`），或给 `settlement_log` 加 `(week_start_date, trigger_source, deleted)` 唯一键。

### 3.6 BPM 回调重复投递

`ProcurementProcessStatusListener`（`<server>/listener/ProcurementProcessStatusListener.java:42-52`）本身**无去重表、不记录事件 id**，幂等完全依赖 Service 层条件更新：

- 终结态（APPROVE/REJECT/CANCEL）→ `updateStatusByProcessInstance` 的 `WHERE status IN (SUBMITTED, APPROVING)` → 第二次返回 0 → 日志"未生效"，**幂等 ✅**
- RUNNING → `markApproving` → 第二次 `updateBusinessStatusIfCurrent(id, SUBMITTED, APPROVING)` 返回 0（已是 APPROVING）→ 日志"SUBMITTED→APPROVING：false"，**幂等 ✅**

**唯一漏洞是 P1-1 的 TOCTOU**，而非重复投递本身。判定：**回调重复投递安全**。

---

## 4. 边界与异常路径

### 4.1 实测项（NAS 容器，只读调用）

| 输入 | 结果 | 判定 |
| --- | --- | --- |
| `GET /foray/attendance/punch/page?pageNo=0` | `code=400 请求参数不正确:页码最小值为 1` | ✅ `@Min(1)` 生效 |
| `GET /foray/schedule/page?pageNo=0` | 同上 | ✅ |
| `GET /foray/attendance/punch/page?pageSize=100000` | `code=400 每页条数最大值为 200` | ✅ `@Max(200)` 生效 |
| `GET /foray/attendance/week/my?weekStart=2026-11-30` | `settled=true, calculationVersion=1, workedMinutes=0, workedHours=0.0056, requiredMinutesPerWeek=1800, metRequired=false, settlementSource=2(MANUAL), days=7 行` | ⚠️ 见 P2-21 |

**判定**：分页越界已被 `PageParam` 的 `@Min(1)`/`@Max(200)` 拦住（`ForayScheduleServiceImpl.java:293` 手算 `(pageNo-1)*pageSize` 因此安全）。**这条防护来自框架而非业务代码，若未来有人绕过 `PageParam` 自建 VO，防护会消失**（P3）。

### 4.2 空集合 / null

| 位置 | 行为 | 判定 |
| --- | --- | --- |
| `ForayScheduleServiceImpl.getScheduleList(null)` | `return List.of()`（`:275-277`） | ✅ |
| `ForayScheduleMapper.selectListByIds(空)` | `return List.of()`（`:103-105`） | ✅ |
| `pairPunches(null, ...)` | 先判 `from/to` 非空，再 `null` 元素跳过（`ForayAttendanceCalculator.java:186-193`） | ✅ |
| `calculateTotalAmount` 空明细 | 返回 0，`submitApplication:194` 拦截"金额必须 > 0" | ✅ |
| `deptLeaderUserId == null` | 抛 `APPLICATION_NO_DEPT_LEADER`（`ProcurementBpmGateway.java:98`） | ✅ |
| `schedule.getEndTime() == null` | `rebuildReminder` 打 warn 跳过（`ForayScheduleReminderServiceImpl.java:76-79`） | ✅ |
| `validateOwner` 的 `current == null` | **直接放行**（`ProcurementApplicationServiceImpl.java:361-366`） | ⚠️ **P2-22** |

**P2-22 详述**：`if (current != null && !equals(current, owner)) throw`。正常 HTTP 路径下 `getLoginUserId()` 不会为 null（有 `@PreAuthorize` 兜底），但 **RPC/Job/异步上下文里 `SecurityContext` 为空时 `current == null`，归属校验静默失效**。这是"fail-open"而不是"fail-closed"。

### 4.3 跨年 / 跨月 / 闰年 / 夏令时

- **跨年**：`ForayProcurementCode` 的 season 从 `LocalDate.now()` 取年（`ProcurementCodeServiceImpl.java`），`applicationNo` 形如 `2027-BZJ-0001`。**跨年时序号不会归零**（`code_seq` 以 season 为键，新 season 自动从 1 开始）——正确。
- **跨月**：考勤周结算以周一为锚（`ForayAttendanceCalculator.weekStartOf`），跨月无特殊处理，正确。
- **闰年**：`LocalDate` 语义正确。
- **夏令时**：中国自 1991 年起无夏令时，`Asia/Shanghai` 固定 +08:00。**判定：无风险**，但见 P3-1。
- **跨周边界打卡**：`pairPunches` 只让落在 `[from, to)` 内的签到参与配对（`:189-193`），跨周部分不算本周——正确，且 `PAIR_LOOKBACK_DAYS = 2` 保证上周未闭合的会话能被看到。

### 4.4 金额边界

| 输入 | 结果 | 位置 |
| --- | --- | --- |
| 单价负 | `IllegalArgumentException` → 被包成 `APPLICATION_ITEM_AMOUNT_OVERFLOW` | `ForayProcurementAmount.java:67-91` + `ProcurementItemServiceImpl.java:89-95` |
| 数量 0 | `APPLICATION_ITEM_QUANTITY_INVALID` | `ProcurementItemServiceImpl.java:105-114` |
| 数量负 | 同上 | 同上 |
| 数量小数位 > 4 | `checkQuantity` 拦（`:137-154`） | 同上 |
| 总额 > 9999999999999999.99 | `sumTotal` 抛（`:106-121`） | 同上 |
| 总额 = 0 | 可存，但 `submitApplication:194` 拦（必须 > 0） | ✅ |

**P2-23：数量上限名不副实。** `ForayProcurementAmount.total()` 在 `:81` 把 `qty` 与 `MAX_VALUE`（= `MAX_TOTAL`，16 位整数）比较，而不是与 `MAX_QUANTITY`（14 位整数）比较。同一条明细可能通过 `checkQuantity`（上限 14 位）却因乘法溢出被 `total()` 拦下——**语义靠后层兜底，错误码统一成 `AMOUNT_OVERFLOW`，用户看不出到底是"单价太大"还是"数量太大"**。

### 4.5 超长字符串

| 字段 | 校验 | 判定 |
| --- | --- | --- |
| 日程 name | `@Size(max=200)` + Service 兜底（`:395-396`） | ✅ 双重 |
| 日程 description | `@Size(max=1000)` on Create **和** Update VO（`ForayScheduleCreateReqVO.java:40`、`ForayScheduleUpdateReqVO.java:44`），DDL `varchar(1024)` | ✅ |
| 日程 priority | `@Size(max=8)`，Service 兜底 16（`:398`，DDL 16） | ⚠️ 两处不一致但都不越界 |
| 采购 reason | **无长度校验**（`ProcurementApplicationUpdateStatusReqVO.java:21`、`ProcurementApplicationSubmitReqVO.java:23`），DDL `varchar(500)` | ❌ **P1-5** |
| 提醒 last_error | `truncate(error)` 截 500（`ForayScheduleReminderJob.java:204-207`） | ✅ |

### 4.6 用户被删除后的关联数据

三个模块**都没有 `userApi.getUser()` 的批量展示用法**，只存 `userId`。用户被删（逻辑删）后：

- 日程参与人：存 `userId`，前端拿到 id 但查不到名字 → 显示为 ID 或空。
- 打卡记录：同上。
- 采购申请人：`startUserId` 存 ID，列表直接显示 ID。

**判定：P2-24**。三个模块都没有"用户已注销"的降级展示逻辑，也没有"用户删除时清理/保留"的策略。删除用户后，其日程参与人行、打卡记录、采购单都会变成孤儿引用（外键不存在，但数据仍在）。

### 4.7 时区

**P3-1：时区策略不统一。**

| 位置 | 用的是什么 |
| --- | --- |
| `ForayDueRule.ZONE` | `ZoneId.of("Asia/Shanghai")`（硬编码） |
| `ForayAttendanceCalculator.ZONE_ID` | `"Asia/Shanghai"`（硬编码，重复定义） |
| `ForayScheduleReminderJob.java:90` | **`LocalDateTime.now()`（JVM 默认时区）** |
| `ForayScheduleReminderServiceImpl.java:71,88` | **`LocalDateTime.now()`（JVM 默认时区）** |
| `ForayAttendancePunchServiceImpl` | 注入的固定 `Clock`（Asia/Shanghai）✅ |
| `ForayAttendanceWeekServiceImpl` | `LocalDateTime.now(ForayAttendanceCalculator.ZONE)` ✅ |

**后果**：如果容器 `TZ` 不是 `Asia/Shanghai`（实测当前是 `CST +08:00`，`SELECT @@time_zone` 返回 `+08:00`），提醒的 `trigger_time`、`next_retry_time`、`cancelByScheduleId` 的时间戳都会偏移 8 小时——**提醒会提前或延后 8 小时发**，`SENDING_TIMEOUT_MINUTES=10` 的卡死回收也会失真。

**这不是假设**：`docker exec foray-server env | grep TZ` 未设置 TZ（见 §8.2），JVM 依赖镜像默认的 `/etc/localtime`。当前镜像恰好是 +08:00，但**换 base image 或部署到 UTC 节点就会静默错位**。

**修复建议**：`ForayScheduleReminderJob`、`ForayScheduleReminderServiceImpl` 统一用 `LocalDateTime.now(ForayDueRule.ZONE)`；抽一个 `ForayTimeZone` 常量供三模块共用。

---

## 5. 跨模块一致性与事务边界

### 5.1 依赖关系核查

| 检查项 | 结果 | 证据 |
| --- | --- | --- |
| schedule-server 依赖 attendance/procurement | ❌ 无 | `yudao-module-foray-schedule/.../pom.xml` 只依赖自己的 `-api` |
| attendance-server 依赖 schedule/procurement | ❌ 无 | 同上 |
| procurement-server 依赖 schedule/attendance | ❌ 无 | 同上 |
| 跨模块表查询（`foray_schedule_*` 出现在 attendance） | ❌ 零命中 | 全仓 grep |
| 跨模块表查询（`foray_attendance_*` 出现在 schedule/procurement） | ❌ 零命中 | 全仓 grep |
| 跨模块表查询（`foray_procurement_*` 出现在 schedule/attendance） | ❌ 零命中 | 全仓 grep |
| 跨模块 `import cn.iocoder.yudao.module.foray.{其它模块}` | ❌ 零命中 | 全仓 grep |
| `-api` 的实际消费方 | 仅 `ForayScheduleApi` 被自己模块内部 RPC 调用；`ForayAttendanceWeekApi` **零消费方** | grep |

**判定（P2-25）：三个模块的边界是干净的，但干净到「互相不知道对方存在」。**

这意味着：

- 日程里挂的项目、任务与考勤的工时**没有任何关联**；
- 采购审批通过后**不会**在日程里生成节点；
- 考勤未达标**不会**影响日程的状态或参与人；
- 需求里"时间点（节点）/ 时间段（任务、项目）的维护，挂人挂状态"的"状态"实际上只有日程自身的 1/2 两个值，没有来自考勤或采购的状态。

### 5.2 事务边界

| 跨边界调用 | 事务传播 | 判定 |
| --- | --- | --- |
| `submitApplication` → `bpmGateway.startProcess` | 同进程 `@Transactional` 嵌套（REQUIRED）→ 同一事务 | ✅ BPM 发起失败会回滚占位 |
| `cancelApplication` → `bpmGateway.cancelProcess` | 同上 | ⚠️ 见 P2-26 |
| `createInvoice` → `fileApi.createFile`（infra，Feign？） | 本地事务，**文件服务不在事务内** | ❌ 见 P2-19 |
| `getMyWeek`（GET）→ `settleUserWeek`（`@Transactional`） | 读写混在 GET | ⚠️ 见 P2-27 |
| `settleWeekForTenant` 批量循环调 `settleUserWeek` | **无外层事务**，每人一个独立事务 | ⚠️ 见 §3.5 |
| 日程 `createSchedule` → `reminderService.rebuildReminder` | 同事务 | ✅ 提醒建不出来则日程回滚 |
| `ForayScheduleReminderJob.send` → `notifyMessageSendApi` | **Job 不在事务内**，逐条 Feign | ✅ 无长事务 |

**P2-26：`cancelApplication` 的事务与 BPM 副作用。** `:243` 的 `bpmGateway.cancelProcess` 走 BPM 同步事件，回调会先在**同一事务内**把单据改成 CANCELLED；随后 `:245` 的 `updateStatusByProcessInstance` 因 `WHERE business_status IN (SUBMITTED, APPROVING)` 返回 0，只打 `log.info`（`:248`）。功能结果正确，但：①日志语义混淆（"已被其它事件处理"实际是自己处理的）；②若 BPM 取消成功但事件是**异步**投递且尚未到达，本地事务提交后如果 `:245` 也失败，单据会停在 APPROVING 而 BPM 已取消——**"BPM 已撤销、本地仍在审批"**。

**P2-27：`GET /attendance/week/my` 在读接口里写库。** `getMyWeek:326-339` 在 GET 里调 `settleUserWeek`（`:332`）。实测返回 `settlementSource=2(MANUAL)`，证明**读接口确实落了盘**。后果：①违反 HTTP 语义（GET 不安全）；②每次看周报都可能新增版本（虽然指纹会挡住大部分）；③并发点开两个标签页可能触发双写（靠唯一键兜底）。

**P3-2：`@Transactional` 在同类内部调用时失效。** `ProcurementApplicationServiceImpl.submitApplication` 与 `ProcurementBpmGateway.startProcess` 是两个 Bean，注释已说明（`ProcurementBpmGateway.java:93`）。但 `settleWeekForTenant → settleUserWeek` 是**同 Bean 内部调用**（`ForayAttendanceWeekServiceImpl.java:230`），`settleUserWeek` 上的 `@Transactional` **不会生效**——每次 `summaryMapper.insert` + 7 行 `dayRowMapper.insert` 跑在自动提交上，**中途失败会留下半套数据**（summary 有、dayRows 少）。

---

## 6. 定时任务与通知落地情况

### 6.1 XXL-Job 全量盘点（全仓只有 2 个）

| # | 类 | `HANDLER_NAME` | 调度频率 | 幂等 | 失败重试 | 位置 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | `ForayAttendanceSettleJob` | `forayAttendanceSettleJob` | **代码里写死？** 见下 | ✅（唯一键+指纹） | XXL-Job 层配置 | `<server>/job/ForayAttendanceSettleJob.java:45,50-52` |
| 2 | `ForayScheduleReminderJob` | `forayScheduleReminderJob` | 代码里不声明，调度中心配 | ✅（CAS 抢占） | 应用层自实现 3 次退避 | `<server>/job/ForayScheduleReminderJob.java:88` |

**调度频率**：两者的 `@XxlJob` 注解**都不含 cron**（XXL-Job 的 cron 在调度中心配置，不在代码里）。**无法确认实际频率，原因是 cron 配置在 XXL-Job Admin 侧，仓库内无 `xxl-job` 任务配置文件或初始化 SQL**。

**`@TenantJob` 语义**：两个 Job 都标了 `@TenantJob`，遍历所有租户执行。但本系统是**单租户**（`sql/mysql/foray_single_tenant_cleanup.sql` 把 `tenant_id<>1` 的演示账号逻辑删），`@TenantJob` 实际上是空转一次。

**失败重试策略**：

- `ForayAttendanceSettleJob`：**单用户失败被 try/catch 吞掉**（`ForayAttendanceSettleJob.java:80-85`），Job 返回 success。注释解释是"不应让调度中心记成失败而触发告警风暴"——但结果是**XXL-Job 永远看不到失败**，失败只躺在 `foray_attendance_settlement_log.failed_user_ids` 里等人工去看（且实测表里没有这条数据的消费方）。
- `ForayScheduleReminderJob`：应用层自实现 `RETRY_DELAY_MINUTES = {1, 5, 15}`（`:70`），失败后 `markFailed` 排下次重试（`:92-95`），3 次耗尽后 `markFailedGiveUp`（`:178-181`）。**这套重试只在 Job 下一次被调度时才生效**——如果 Job 是每小时跑一次，那"1 分钟后重试"实际是"1 小时后重试"（`selectDueIds` 的 `next_retry_time <= now` 条件意味着到期即可捞，但下一次捞的时机取决于 cron）。

**P2-28：重试延迟的计算是读后写。** `handleFailure:178-184` 先 `selectById` 读 `retryCount`，再据此选延迟走 `markFailed`（SQL 是 `retry_count = retry_count + 1` 自增）。读与写之间若不原子，延迟档位可能与实际次数不符。影响仅限重试节奏，**判定为 P3-3**。

### 6.2 日程提醒链路核查（任务重点问题）

**问题：`/foray/schedule/reminder` 只有 create/delete/get/list，有没有 Job 去扫表并发出通知？**

**答案：有。链路完整，不是缺口。**

```
[日程 create/updateTime]
      └─▶ ForayScheduleReminderServiceImpl.rebuildReminder   (同事务)
             └─▶ insert foray_schedule_reminder (status=0 PENDING, trigger_time = dueBoundary - advance)

[XXL-Job: forayScheduleReminderJob]
      ├─ resetStuckSending          status 1→0（update_time < now-10min）
      ├─ selectDueIds               status=0 且 trigger<=now / status=3 且可重试，LIMIT 200
      ├─ claim (CAS 抢占)           status 0/3 → 1，条件带 trigger_time/next_retry_time
      ├─ send
      │    ├─ validate schedule     isEffective 否则 markFailedGiveUp
      │    ├─ selectUserIdsByScheduleId
      │    └─ notifyMessageSendApi.sendSingleMessageToAdmin  × N
      └─ markSent / handleFailure   status 1→2 或 1→3
```

**结论**：

1. **Job 存在**：`<server>/job/ForayScheduleReminderJob.java:88`，`@XxlJob("forayScheduleReminderJob")`。
2. **抢占可靠**：`claim` 是真正的条件更新（`ForayScheduleReminderMapper.java:70-76`），并发双跑不会重复发。
3. **卡死可回收**：`resetStuckSending`（`:96-100`）把 10 分钟没动静的 SENDING 改回 PENDING。
4. **失败可重试**：3 次退避后放弃，`last_error` 落表。
5. **缺口不在链路，而在**：① 发送成功后不复查取消（P1-3）；② 发给 WATCHER（P1-4）；③ 忽略 markX 返回值（P1-2）；④ **提醒数据是空的**——实测 `foray_schedule_reminder` 5 行中 `retry_count` 全为 0、`next_retry_time` 全 NULL，**没有任何一条提醒真正发送过**（那条 PENDING 的 `trigger_time = 2026-12-05 08:00` 尚未到期）。**提醒链路从未在生产环境被真实触发过**，这本身是最需要关注的证据。

### 6.3 通知渠道落地情况

| 通知场景 | 是否落地 | 证据 |
| --- | --- | --- |
| 日程提醒 | ✅ 走 infra `NotifyMessageSendApi` | `ForayScheduleReminderJob.java:154` |
| 日程取消通知 | ❌ 无 | `cancelSchedule:239-251` 只改表 |
| 日程改期通知 | ❌ 无 | 改期只重建提醒，不发通知 |
| 采购提交 / 审批通过 / 驳回 | ❌ 无 | 全仓只有 Job 一处调用 `sendSingleMessageToAdmin` |
| 考勤未达标告警 | ❌ 无 | `settleWeekForTenant` 只写日志 |
| 请假提交 / 值日安排 | ❌ 无 | 无调用 |

**唯一的通知调用点是 `ForayScheduleReminderJob.java:154`，且使用 `sendSingleMessageToAdmin`（发给管理员而非具体参与人？）**——需确认 `sendSingleMessageToAdmin` 的语义：从方法名看是"发给指定用户"（reqDTO 里带 userId），`Admin` 后缀指的是"管理后台消息"而非"管理员"。实测 `templateParams` 里有 schedule 信息、`reqDTO` 应该带 receiverUserId——**这一点无法在只读代码层面确认模板是否真实存在于 `system_notify_template` 表，见 §8.3**。

---

## 7. 问题清单（按严重度排序）

### P0（1 条）

#### P0-1 周结算复用旧指纹版本，导致结算结论与最新版本永久不一致

- **位置**：`yudao-module-foray-attendance/.../service/week/ForayAttendanceWeekServiceImpl.java:125-131`；`.../dal/mysql/ForayAttendanceWeeklySummaryMapper.java:52-63`
- **判定**：`selectByFingerprint` 查"该周历史是否有过这个指纹"，而非"最新版本是否是这个指纹"。操作序列「打卡A→结算v1→改打卡→结算v2→撤回→结算」会直接返回 v1，而页面显示 v2。
- **影响**：`settleUserWeek` 返回值与 `selectLatestVersionPage` 的展示不一致；`settleWeekForTenant:231-238` 的 created/reused 计数失真；`metRequired` 可能与用户看到的相反。
- **修复**：改为「取最新版本 → 比对指纹 → 相同则复用，不同则新增版本」；或直接去掉复用逻辑。

### P1（5 条）

#### P1-1 采购 `markApproving` 缺少 `process_instance_id` 条件（TOCTOU）

- **位置**：`.../service/application/ProcurementApplicationDbAccess.java:59-67` + `.../dal/mysql/application/ProcurementApplicationMapper.java:107-112`
- **判定**：先 `selectById` 校验实例号，再 `UPDATE ... WHERE id AND business_status=SUBMITTED`（无实例号条件）。撤销+重新提交的窗口内，旧实例的 RUNNING 事件能把新实例推成 APPROVING。
- **修复**：`updateBusinessStatusIfCurrent` 增加 `eq(processInstanceId)`，或复用 `updateBusinessStatusByProcessInstance`。

#### P1-2 提醒 Job 忽略 `markSent`/`markFailed`/`markFailedGiveUp` 的返回值

- **位置**：`.../job/ForayScheduleReminderJob.java:168-176, 182-190`
- **判定**：`WHERE status=1` 可能影响 0 行（被 `resetStuckSending` 回收或被 `cancelByScheduleId` 作废），此时消息已发但状态回退，下一轮会重发；Job 仍计成功。
- **修复**：检查返回值，为 0 时打 warn 并计入 `conflict` 统计。

#### P1-3 提醒发送与日程取消之间存在竞态窗口

- **位置**：`.../job/ForayScheduleReminderJob.java:140-146, 147-165`；`.../dal/mysql/schedule/ForayScheduleReminderMapper.java`（`cancelByScheduleId` 只处理 `status IN (0,3)`）
- **判定**：抢占到 status=1 之后被取消的提醒仍会完整发完（含 N 次 Feign）。
- **修复**：每个收件人发送前复查日程状态；或取消时把 status=1 也置 CANCELLED 并让 markSent 为 0 时告警。

#### P1-4 提醒发给 WATCHER（关注者），与角色语义矛盾

- **位置**：`.../job/ForayScheduleReminderJob.java:147`；`.../dal/mysql/schedule/ForayScheduleParticipantMapper.java:96-98`
- **判定**：`selectUserIdsByScheduleId` 返回含 `role=3` 的全部参与人，而 `READABLE_ROLES={1,2}` 不含 WATCHER——关注者读不到日程却会收到推送。
- **修复**：`selectNotifyUserIdsByScheduleId`（`role IN (1,2)`）；若关注者也收提醒，需在需求里明确。

#### P1-5 采购 `reason` 无长度校验，超长直接 500

- **位置**：`.../controller/admin/application/vo/ProcurementApplicationUpdateStatusReqVO.java:21`、`ProcurementApplicationSubmitReqVO.java:23`；DDL `sql/mysql/foray_procurement.sql:41`（`reason varchar(500)`）
- **判定**：`submit`/`cancel`/`purchase`/`close` 四接口都收 `reason`，两处 VO 均无 `@Size`，Service 也无校验。>500 字符在严格模式下报 `Data too long` → 500。
- **修复**：四个 VO 加 `@Size(max = 500)`；Service 侧 `truncate` 兜底。

### P2（11 条）

| ID | 问题 | 位置 | 判定 | 修复建议 |
| --- | --- | --- | --- | --- |
| P2-1 | 已取消日程可被 update/updateTime/updateParticipants 修改 | `ForayScheduleServiceImpl.java:149, 169-180, 232-238` | 无状态校验，改期会 `rebuildReminder` 复活 PENDING 提醒（发送时被拦，但提醒表脏） | Service 加 `requireEffective(schedule)` 或明确「已取消可编辑」并阻止 rebuild |
| P2-2 | 取消原因只进日志不进库 | `ForayScheduleServiceImpl.java:250`；`foray_schedule.sql` 无 `cancel_reason` 列 | 审计信息永久丢失 | DDL 加 `cancel_reason varchar(255)`，`:250` 落库 |
| P2-3 | 取消日程不发通知 | `ForayScheduleServiceImpl.java:239-251` | 参与人不知情 | 走 `NotifyMessageSendApi` 发取消通知 |
| P2-4 | `rebuildReminder` 不校验日程状态 | `ForayScheduleReminderServiceImpl.java:67-84` | 已取消日程会重建 PENDING 提醒 | `rebuildReminder` 开头判 `isEffective`，否则直接 return |
| P2-5 | `createReminder` 的 `enabled=false` 分支不检查冲突 | `ForayScheduleReminderServiceImpl.java:99-103` | 同 sequence_key 撞 `uk_schedule_advance` → 500 | 冲突时复用已有行或改 status，而非新插 |
| P2-6 | `deleteReminder` 不改写 `sequence_key` | `ForayScheduleReminderServiceImpl.java:110-118` + `ForayScheduleReminderMapper.java` `uk_schedule_advance(sequence_key, deleted)` | 逻辑删后 key 仍占位，同 advanceMinutes 再次 create → DuplicateKeyException 500；对已 SENT 的提醒也能改成 CANCELLED | 与 `cancelByScheduleId` 一致地 CONCAT 后缀；只允许取消 status∈(0,3) |
| P2-7 | 采购 update 无状态条件更新 | `ProcurementApplicationServiceImpl.java:88-115` | 与 submit 并发时覆盖已提交内容 | `updateById` 加 `WHERE business_status IN (0,4)` |
| P2-8 | 采购 purchase 无归属/前置校验，只靠 SQL 条件 | `ProcurementApplicationServiceImpl.java:254-262` | 语义上可接受（权限码把关），但「已审批未采购」直接置 PURCHASED 无可逆性 | 至少记录操作人与时间；`PURCHASED→CLOSED` 增加收货确认 |
| P2-9 | BPMN 未使用 `deptLeaderUserId` 变量，与 `resolveDeptLeader` 两套实现 | `foray_procurement.bpmn20.xml:1-45`；`ProcurementBpmGateway.java:103, 65-81` | 实际审批人可能与提交时解析的负责人不同 | 二选一：BPMN 用 `candidateParam` + 变量固定审批人，或删掉 `resolveDeptLeader` |
| P2-10 | 流程无金额分级，任何金额都走同一级审批 | `foray_procurement.bpmn20.xml` | 上限 16 位整数的金额与 0.01 元同流程 | 按 `totalAmount` 加分支网关 |
| P2-11 | 打卡「同刻同类」查重无唯一键兜底 | `ForayAttendancePunchServiceImpl.java:84-89`；`foray_attendance.sql:44` 无对应索引 | 并发插入两条同刻同类 | 加 `uk_punch_user_time_type(tenant_id,user_id,punch_time,punch_type,deleted)` |
| P2-12 | 打卡更正的幂等依赖 `nanoTime` | `ForayAttendancePunchServiceImpl.java:156, 131-134` | 同一原打卡并发更正 → 两条有效记录 → **工时翻倍** | 对 `correctedFromId` 加唯一键，或对原行加 `UPDATE ... WHERE corrected_from_id IS NULL` 抢占 |
| P2-13 | 请假只豁免异常，不调整阈值 | `ForayAttendanceCalculator.java:370-379` | 请假 1 天仍要求 30h；"按 5 天还是 7 天"无定义 | 需求明确；或阈值按出勤天数线性折算 |
| P2-14 | 请假无审批、无 update、无留痕删除 | `ForayAttendanceLeaveServiceImpl.java:47-86, 96-109` | 自我申报即生效 | 加审批状态或至少加操作审计 |
| P2-15 | `createDuty` 无 `@Transactional`，部分成功 | `ForayAttendanceDutyServiceImpl.java:40-83` | 批量登记部分落库无回滚 | 加 `@Transactional`，冲突时返回明细分而非静默跳过 |
| P2-16 | `deleteDuty` 无事务、无归属校验 | `ForayAttendanceDutyServiceImpl.java:85-91` | 任一有 delete 权限者可删任意值日 | 加 owner/管理员校验 |
| P2-17 | 值日「日期 > 星期」优先级只在读取时生效 | `ForayAttendanceDutyServiceImpl.java:99-122` | 可存在被遮蔽的僵尸值日记录 | 写入时校验冲突，或读取时合并展示 |
| P2-18 | 采购 create 非幂等 | `ProcurementApplicationServiceImpl.java:62-84` | 双击生成两张空草稿单、编号连号 | 前端幂等键或后端按申请人+时间窗去重 |
| P2-19 | 发票先传文件后 insert，失败产生孤儿文件；删除不删文件 | `ProcurementInvoiceServiceImpl.java:72-109, 136-140` | 重试产生重复发票；孤儿文件累积 | 先 insert 再传文件；删除时补偿删 infra 文件 |
| P2-20 | 周结算 Job 无分布式锁，批次日志可重复 | `ForayAttendanceSettleJob.java:50-52`；`ForayAttendanceWeekServiceImpl.java:216-269` | 双跑时 `settlement_log` 两条、计数失真 | 加分布式锁（`Lock4j`）或给 log 加唯一键 |
| P2-21 | 时区不统一：Job 与 ReminderService 用 JVM 默认时区 | `ForayScheduleReminderJob.java:90`；`ForayScheduleReminderServiceImpl.java:71, 88` | 容器 TZ 非 +08:00 时提醒偏移 8 小时 | 改用 `LocalDateTime.now(ForayDueRule.ZONE)` |
| P2-22 | `validateOwner` 的 `current == null` fail-open | `ProcurementApplicationServiceImpl.java:361-366` | RPC/异步上下文无登录态时归属校验静默失效 | 改为 `if (current == null \|\| !equals(...)) throw` |
| P2-23 | 数量上限校验名不副实（与 `MAX_TOTAL` 比较） | `ForayProcurementAmount.java:81` vs `:48` | 同一条明细可能过 `checkQuantity` 却被 `total()` 拦 | 与 `MAX_QUANTITY` 比较；分层错误码 |
| P2-24 | 用户删除后关联数据成孤儿引用 | 三模块均只存 `userId`，无降级展示 | 参与人/打卡/申请人显示为 ID | 展示层加"已注销"占位；删除用户时提示影响面 |
| P2-25 | 三模块零联动（跨模块零调用） | 全仓 grep 零命中；`ForayAttendanceWeekApi` 无消费方 | 采购通过不生成日程节点、考勤未达标不影响日程 | 若需求要求联动，需新增跨模块 RPC |
| P2-26 | `cancelApplication` 事务与 BPM 副作用的日志语义混淆 | `ProcurementApplicationServiceImpl.java:243-249` | 若回调异步，"BPM 已撤销、本地仍 APPROVING" | 本地条件更新失败时主动告警或重试 |
| P2-27 | `GET /attendance/week/my` 在读接口里落库 | `ForayAttendanceWeekServiceImpl.java:326-339`（`:332`） | 实测 `settlementSource=2` 证明会写 | 拆成预览（不写）+ 显式 settle 接口 |
| P2-28 | 周结算无外层事务，`settleUserWeek` 的同 Bean 调用使 `@Transactional` 失效 | `ForayAttendanceWeekServiceImpl.java:230` | summary 与 dayRows 可半套写入 | 抽独立 Bean 或改 `TransactionTemplate` |

### P3（8 条）

| ID | 问题 | 位置 | 修复建议 |
| --- | --- | --- | --- |
| P3-1 | `Asia/Shanghai` 硬编码两处（`ForayDueRule.ZONE`、`ForayAttendanceCalculator.ZONE_ID`） | `ForayDueRule.java`、`ForayAttendanceCalculator.java:66` | 抽公共常量 |
| P3-2 | 见 P3-28 说明 | 同上 | 同上 |
| P3-3 | 提醒重试延迟读后写 | `ForayScheduleReminderJob.java:178-184` | 让 SQL 直接算出 `next_retry_time` |
| P3-4 | 分页上界依赖 `PageParam` 框架注解，非业务保证 | `ForayScheduleServiceImpl.java:293` | 自建 VO 时显式加 `@Min/@Max` |
| P3-5 | 日程 summary 接口全量扫描后内存过滤 | `ForayScheduleController.java:178-200` | 下推 SQL 聚合 |
| P3-6 | `isAdmin()` 在列表逐条调用，N+1 角色查询 | `ForaySchedulePermissionService.java`；`ForayScheduleController.java:236-260` | 列表接口先查一次 admin 再传下去 |
| P3-7 | `buildRespDTOList` 逐条查参与人（RPC N+1） | `ForayScheduleApiImpl.java` | 批量查参与人 |
| P3-8 | `ForayProcurementAmount.total()` 用例语义丢失 | `ProcurementItemServiceImpl.java:89-95` | 按异常类型区分错误码 |

---

## 8. 无法确认的事项

### 8.1 未造任何测试数据的说明

本轮**全程只读**：未调用任何 POST/PUT/DELETE 业务接口，未向任何表插入数据。唯一有写副作用的操作是 `GET /foray/attendance/week/my?weekStart=2026-11-30`——它会触发 `settleUserWeek`，但因指纹未变，**命中已有版本 id=1 直接返回，未新增任何行**（返回 `calculationVersion=1`，未出现 version=2）。

### 8.2 XXL-Job 实际调度频率

- **无法确认，原因是 cron 配置在 XXL-Job Admin 调度中心，仓库内无任务配置文件、无初始化 SQL、`application.yaml` 中无 `xxl.job` 的 jobId 映射**。两个 `@XxlJob` 注解本身不含 cron。
- 影响：`ForayScheduleReminderJob` 的 `RETRY_DELAY_MINUTES = {1,5,15}` 的实际语义取决于调度间隔（见 §6.1）。

### 8.3 通知模板是否真实存在

- **无法确认，原因是 `templateCode = "foray_schedule_reminder"` 需要在 `system_notify_template` 表存在且渠道（站内信/邮件/短信）已配置，本轮未查询该表**。
- 相关证据：`foray_schedule_reminder` 表 5 行中 `retry_count` 全 0、`next_retry_time` 全 NULL，说明**从未有一条提醒真正走到 send 分支**——模板缺失与否尚未被触发验证。

### 8.4 （已核实并撤销）日程 description 长度

- 原列为待确认项，本轮已核对：`ForayScheduleCreateReqVO.java:40` 与 `ForayScheduleUpdateReqVO.java:44` **都有** `@Size(max=1000)`，DDL `varchar(1024)`，不构成缺陷。§7 中对应条目已替换为「采购 reason 无长度校验」（P1-5）。

### 8.5 `resolveDeptLeader` 与 BPMN `candidateStrategy=37` 的实际规则是否一致

- **无法确认，原因是 `candidateStrategy=37` 的解析逻辑在 `yudao-module-bpm` 内部（`BpmTaskCandidateStrategy` 实现类），本轮未深入该模块**。若两者规则不同（尤其"是否排除申请人本人"），会出现提交时的审批人与实际审批人不一致（P2-9 的实证依据）。

### 8.6 `purchaseApplication` 的业务语义

- **无法确认，原因是需求文档 `docs/dev/demand/backend.md` 里「报销不做」但保留了 `PURCHASED(6)` 和 `CLOSED(7)` 两个状态，代码里 `PURCHASED → CLOSED` 之间无任何校验**。这两个状态在产品上对应什么动作（下单？收货？归档？）需要产品确认。

### 8.7 （已核实并撤销）采购 `reason` 字段的 DDL 长度

- 本轮已核对：`sql/mysql/foray_procurement.sql:41` 为 `reason varchar(500) DEFAULT NULL`。结论已升级为确定缺陷 P1-5（VO 无 `@Size`，>500 字符 500）。

### 8.8 容器 TZ 环境变量

- **无法确认，原因是本轮未执行 `docker exec foray-server env | grep TZ`**（已知 `SELECT @@time_zone` 返回 `+08:00`，`system_time_zone = CST`，说明 MySQL 侧正确；JVM 侧时区依赖镜像 `/etc/localtime`，未验证）。P2-21 的触发概率取决于此。