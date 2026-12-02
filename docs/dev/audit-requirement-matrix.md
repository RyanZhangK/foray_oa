# 需求 ↔ 实现对照审计

- 审计对象：`docs/dev/demand/backend.md`（2026-12-02 18:50 版本，第 4 节已按「不使用飞书」新口径改写）
- 审计时间：2026-12-02
- 代码基线：`feature/foray-backend` 工作区当前状态（未执行任何 git 操作）

## 0. 审计方法与范围

### 0.1 方法

1. 逐条拆解 `backend.md` 的 §1~§5 为可验证断言（端点 / 业务规则 / 边界 / 架构约束）。
2. 对每条断言在源码中定位：Controller 注解 → Service 实现 → Mapper SQL → DDL → 单测。**每条结论附 `文件:行号`。**
3. 只读静态审计：不启动服务、不改代码、不跑测试。用户已实测的运行时事实（NAS 部署、9 个 Controller 根路径 6 个返回 code=0、采购编号单调零跳号、BPM 链路、周结算周一起、打卡幂等）直接采信，不重复验证。
4. 单测覆盖判定**经历两轮**：第一轮用 grep 枚举方法名并据此判定；第二轮对判为「无覆盖」的条目（G-A2、G-P2）逐行读了测试体，**推翻了初稿结论**——相关测试确实存在（`ForayAttendancePunchServiceTest.java:392-410`、`ProcurementApplicationServiceImplTest.java:499-521`）。最终所有「有测试」判定均已在源码中见到断言语句；未逐个执行测试。

### 0.2 范围

| 范围 | 路径 |
| --- | --- |
| 需求 | `docs/dev/demand/backend.md` |
| schedule | `yudao-module-foray-schedule/`（api 10 + server 45 个 java） |
| attendance | `yudao-module-foray-attendance/` |
| procurement | `yudao-module-foray-procurement/` |
| 单体装配 | `foray-server/` |
| 账号鉴权 | `yudao-module-system/yudao-module-system-server/`、`yudao-framework/yudao-spring-boot-starter-security/`、`yudao-framework/yudao-spring-boot-starter-biz-data-permission/` |
| 建表与种子 | `sql/mysql/*.sql` |

### 0.3 三档定义（本文全文统一）

| 标记 | 含义 |
| --- | --- |
| 【未实现】 | 需求写了，代码里完全找不到对应实现 |
| 【半实现】 | 有代码，但缺关键环节（只读不写、有接口无校验、有表无触发、有规则不生效等） |
| 【实现但未经测试】 | 代码路径完整，但无任何测试覆盖该行为，或无法用现有证据确认其正确性 |

未给出标记的条目表示【已实现且有测试】，仅在对照表中出现。

---

## 1. 总体结论

**一句话结论**：三个自建业务模块（日程 / 考勤 / 采购）对 `backend.md` §3 的功能需求已基本落地且工程质量较高（金额服务端汇总、周结算严格大于 30h、提醒外挂 XXL-Job 三条硬约束全部成立），**但 §4 新口径下的「退休态」在代码中一条都没有实现**，且其对「只读」与「只看本人数据」的两道闸门所依赖的数据权限基础设施，在 foray 三张业务表上完全未接入。

### 1.1 三档缺口统计

| 档位 | 条目数 | 条目编号 | 涉及模块分布 |
| --- | --- | --- | --- |
| 【未实现】 | **6** | G-N4、G-A8、G-A9、G-P4、G-X2、G-X3 | 账号与文档（1）、attendance（2）、procurement（1）、schedule（2） |
| 【半实现】 | **12** | G-N1、G-N2、G-N3、G-N6、G-S1、G-S2、G-S3、G-S4、G-A5、G-P1、G-P3、G-X4 | 账号与鉴权（4）、schedule（4）、attendance（1）、procurement（2）、跨模块（1） |
| 【实现但未经测试】 | **5** | G-S5、G-A6、G-A7、G-X1、G-X5 | schedule（1）、attendance（2）、跨模块（2） |
| 【已撤销，不计入】 | 2 | G-A2、G-P2——逐行核对后确认**测试已存在**，初稿基于方法名 grep 判断有误 | — |

**合计 23 条有效缺口**（6 + 12 + 5）+ 2 条已撤销记录，§7 共列出 25 个编号，每条编号唯一、可逐条复核。

**统计方法**：以 §7「缺口清单」的**条目编号**为单位；同一事实在 §2~§6 对照表中被引用多次不重复计数；`backend.md` 中「已实现且有对应单测」的对照条目（约 34 条）不出现在本表。

### 1.2 结论摘要

- **需求侧已完成的部分是可验证的**：`foray_procurement` 的 VO 物理上没有 `amount` / `totalAmount` 字段（`ProcurementItemSaveVO.java` 类注释 + `ProcurementContractTest.java:59` 反射断言），提交时二次重算（`ProcurementApplicationServiceImpl.java:193-198`）；考勤达标判定为 `totalMinutes > requiredMinutes` 严格大于（`ForayAttendanceCalculator.java:388`）；日程主表无 notify 字段（`sql/mysql/foray_schedule.sql:31-59`）+ 提醒走独立表与 XXL-Job（`ForayScheduleReminderJob.java:84`）。
- **需求侧最大的空洞在 §4**：`system_users.status` 只有 0/1（`CommonStatusEnum.java:19-20`），全仓 grep「退休 / RETIRED / retire」在 Java 与 SQL 中**零命中**（仅命中文档 `docs/archive/feishu-deprecated/account-lifecycle-design.md`）。
- **数据权限是隐藏的结构性缺口**：`DataPermissionConfiguration.java:19-25` 只注册了 `AdminUserDO` / `DeptDO` 两张表，foray 三模块的 9 张业务表**全部不在规则内**；而 `sql/mysql/foray_procurement.sql:182-188` 与 `foray_schedule_menu.sql:46-50` 却给角色配了 `data_scope = 3（本部门）`，该配置**对 foray 表不生效**——这是一个「注释声称的隔离 ≠ 实际生效的隔离」的错配。

---

## 2. 调度模块（schedule）对照表

需求来源：`backend.md` §3「日程服务」「共性约束」。

### 2.1 Controller 端点

| # | 需求 | 实现位置 | 结论 |
| --- | --- | --- | --- |
| S-C1 | 创建日程 | `ForayScheduleController.java:75-80` `@PostMapping("/create")` + `@PreAuthorize("@ss.hasPermission('foray:schedule:create')")` | 已实现，格式符合 §5 |
| S-C2 | 修改日程 | `ForayScheduleController.java:82` `@PutMapping("/update")`、`:89` 权限 `foray:schedule:update` | 已实现 |
| S-C3 | 只改时间 | `ForayScheduleController.java:89-96` `@PutMapping("/update-time")` | 已实现 |
| S-C4 | 只改参与人 | `ForayScheduleController.java:97-104` `@PutMapping("/update-participants")` | 已实现 |
| S-C5 | 取消日程 | `ForayScheduleController.java:105-112` `@PutMapping("/cancel")` | 已实现 |
| S-C6 | 删除日程 | `ForayScheduleController.java:114-121` `@DeleteMapping("/delete")` | 已实现 |
| S-C7 | 查询详情 | `ForayScheduleController.java:125-133` `@GetMapping("/get")` | 已实现 |
| S-C8 | 分页查询 | `ForayScheduleController.java:135-141` `@GetMapping("/page")` | 已实现 |
| S-C9 | 按时间窗查 | `ForayScheduleController.java:144` `/list-by-time-range` | 已实现 |
| S-C10 | 按用户+周期查 | `ForayScheduleController.java:161` `/list-by-user-and-period` | 【半实现】，见 G-S3 |
| S-C11 | 时间窗统计 | `ForayScheduleController.java:175` `/summary` | 已实现 |
| S-C12 | 提醒 CRUD | `ForayScheduleReminderController.java:45`(POST /create)、`:53-62`(DELETE /delete，scheduleId + id 双键)、`:64`(/get)、`:72`(/list) | 【半实现】，见 G-S4 |

写接口权限覆盖率：`/create` `/update` `/update-time` `/update-participants` `/cancel` `/delete` 与提醒 `/create` `/delete` **全部**带 `@PreAuthorize`，无遗漏（`ForayScheduleController.java:75-121`、`ForayScheduleReminderController.java:45-62`）。

### 2.2 业务规则

| # | 需求 | 实现位置 | 结论 |
| --- | --- | --- | --- |
| S-R1 | 只做时间语义（时间点 / 时间段） | `ForayScheduleTimeCalculator.java:84-135`（`calculate` 按 `ForayScheduleTypeEnum` + `ForayTimePrecisionEnum` 折算）、`ForayDueRule.java:56-70`（纯日期取次日 00:00，精确时刻取时间戳，时区固定 `Asia/Shanghai` `ForayDueRule.java:41`） | 已实现，测试 `ForayScheduleTimeCalculatorTest.java:42-123`、`ForayDueRuleTest.java:43-112` |
| S-R2 | 日程挂参与人 | `ForayScheduleParticipantRoleEnum.java:30-32`（OWNER/PARTICIPANT/WATCHER）+ `uk_participant_schedule_user`（`sql/mysql/foray_schedule.sql:64-84`） | 已实现 |
| S-R3 | 挂状态 | `ForayScheduleStatusEnum.java:26`（NORMAL/CANCELLED） | 已实现 |
| S-R4 | **主表不自带 notify 字段** | `sql/mysql/foray_schedule.sql:31-59` 全部列无 remind/notify/alert；`ForayScheduleCreateReqVO.java:25-27` 注释明写「没有 notify / remind 字段」 | **已实现（硬约束成立）** |
| S-R5 | **提醒外挂 infra 的 XXL-Job + 通知** | `ForayScheduleReminderJob.java:84-85` `@XxlJob("forayScheduleReminderJob")` + `@TenantJob`；`:70` 模板码 `foray_schedule_reminder`；通知走 `notifyMessageSendApi.sendSingleMessageToAdmin` `:154` | 代码已实现；**调度中心未配置**，见 G-S1 |
| S-R6 | 提醒可配置提前量 | `ForayScheduleReminderServiceImpl.java:184`（`0..43200` 分钟校验）、`:43` `DEFAULT_ADVANCE_MINUTES = 0` | 已实现 |
| S-R7 | 提醒失败重试退避 | `ForayScheduleReminderJob.java:64-68`（`MAX_RETRY=3`、`RETRY_DELAY_MINUTES={1,5,15}`）、`:175-185` `handleFailure` | 已实现，测试 `ForayScheduleReminderJobTest.java:168-215` |
| S-R8 | 提醒并发抢占不重复发 | `ForayScheduleReminderMapper.java:69-76` `claim(...)` 条件更新 + `:135-137` `resetStuckSending` | 已实现，测试 `ForayScheduleReminderJobTest.java:111-142` |
| S-R9 | 资源级权限（owner 读写 / 参与人只读 / 关注者不可读 / 管理员绕过） | `ForaySchedulePermissionService.java:71-101` + `ForayScheduleAdminChecker.java:38-54` | 已实现，测试 `ForaySchedulePermissionServiceTest.java:67-153` |
| S-R10 | 非 owner 不可改 | `ForayScheduleServiceImpl.java:119-182` `updateSchedule` → `validateWrite`；测试 `ForayScheduleServiceImplTest.java:275` | 已实现 |
| S-R11 | 取消原因留痕 | `ForayScheduleServiceImpl.java:239-251` 仅 `log.info`，DO 与 DDL 均无 `cancel_reason` 列（`sql/mysql/foray_schedule.sql:31-59`，对 `reason/remark` 的 grep 零命中） | 【半实现】，见 G-S2 |

### 2.3 边界条件

| # | 场景 | 实现位置 | 结论 |
| --- | --- | --- | --- |
| S-B1 | 时间点必须精确时刻 | `ForayScheduleTimeCalculator.java:142-145` `validatePointInstant` → `SCHEDULE_POINT_MUST_BE_INSTANT` | 已实现，测试 `ForayScheduleTimeCalculatorTest.java:74` |
| S-B2 | 结束早于开始拒绝 | `ForayScheduleTimeCalculator.java:113`、`:128`、`:133` | 已实现，测试 `:117` |
| S-B3 | 时间段缺结束时间拒绝 | `ForayScheduleTimeCalculator.java:109` | 已实现 |
| S-B4 | 参与人角色非法拒绝 | `ForayScheduleTimeCalculator.java:151-153` `validateAssignableRole` | 已实现 |
| S-B5 | 空标题/超长标题 | `ForayScheduleCreateReqVO.java:35-36` `@NotBlank` + `@Size(max=200)`；`:40` 描述 `@Size(max=1000)` | 已实现 |
| S-B6 | 分页越权（只能看到本人相关） | `ForayScheduleMapper.java:36-78` `selectPageByVisible` / `selectCountByVisible`（EXISTS + `p.role IN (1,2)`）；测试 `ForaySchedulePermissionServiceTest.java:153` | 已实现 |
| S-B7 | 跨用户读他人日程 | `ForayScheduleServiceImpl.java:303-308` `getScheduleListByUserAndTimeRange` 直接按 `userId` 查，**不校验调用者是否有权看该用户**；Controller `ForayScheduleController.java:161-173` 也未加校验 | 【半实现】，见 G-S3 |
| S-B8 | 按时间窗批量读的过滤 | `ForayScheduleMapper.java:94-101` `selectListByTimeRange` 不按用户过滤（注释却写「取用户参与的全部日程」），由 Controller 内存过滤兜底 | 【实现但未经测试】，见 G-S5 |
| S-B9 | RPC 入口不做用户级鉴权 | `ForayScheduleServiceImpl.java:276-285` 注释明写「RPC 入口不做用户级鉴权」 | 设计如此，但见 G-A1（`login-user` 头伪造） |
| S-B10 | 提醒删除双主键校验 | `ForayScheduleReminderServiceImpl.java:108-116` | 已实现，测试 `ForayScheduleReminderServiceImplTest.java:176` |
| S-B11 | 无效参数重建提醒被跳过 | `ForayScheduleReminderServiceImpl.java:67-80` | 已实现，测试 `:142` |

### 2.4 已知运行时事实交叉印证

- 用户实测「`/foray/schedule/reminder/page` 不存在（设计如此）」：与 `ForayScheduleReminderController.java` 全文件仅有 create/delete/get/list 四个端点一致，**需求文档未要求分页，属正常**。

---

## 3. 考勤模块（attendance）对照表

需求来源：`backend.md` §3「考勤服务」。

### 3.1 Controller 端点（5 个 Controller，17 个端点）

| # | 端点 | 权限码 | 实现位置 |
| --- | --- | --- | --- |
| A-C1 | `POST /foray/attendance/punch`（打卡） | `foray:attendance:punch:create` | `ForayAttendancePunchController.java:40-43` |
| A-C2 | `GET /punch/my-page` | `punch:query` | `:47-50` |
| A-C3 | `GET /punch/page`（管理端） | `punch:manage` | `:57-61` |
| A-C4 | `POST /punch/{id}/correction`（更正） | `punch:correct` | `:68-72` |
| A-C5 | `GET /week/my` | `week:query` | `ForayAttendanceWeekController.java:56-60` |
| A-C6 | `GET /week/page` | `week:manage` | `:65-68` |
| A-C7 | `GET /week/versions` | `week:manage` | `:78-81` |
| A-C8 | `POST /week/settle` | `week:settle` | `:92-95` |
| A-C9 | `GET /week/settlement-log/page` | `week:manage` | `:105-108` |
| A-C10 | `POST /leave` / `DELETE /leave/{id}` / `GET /leave/my-page` / `GET /leave/page` | `leave:create` / `delete` / `query` / `manage` | `ForayAttendanceLeaveController.java:43-72` |
| A-C11 | `POST /duty` / `DELETE /duty/{id}` / `GET /duty/list` / `GET /duty/page` | `duty:create` / `delete` / `query` / `query` | `ForayAttendanceDutyController.java:47-75` |
| A-C12 | `PUT /rule` / `GET /rule` | `rule:update` / `rule:query` | `ForayAttendanceRuleController.java:38-49` |

权限码与 SQL 种子逐一对上（`sql/mysql/foray_attendance.sql:252-278`，菜单 3010-3013 / 3020-3023 / 3030-3032 / 3040-3042 / 3050-3051），**无遗漏、无多余**。

### 3.2 业务规则

| # | 需求 | 实现位置 | 结论 |
| --- | --- | --- | --- |
| A-R1 | 打卡 | `ForayAttendancePunchServiceImpl.java:70-114`（用户编号只取登录态 `:70`、服务端 Clock `:75`、幂等快路径 `:77-82`、同刻合并 `:84-89`、`DuplicateKeyException` 回落 `:101-114`） | 已实现，测试 `ForayAttendancePunchServiceTest.java:89-186` |
| A-R2 | 工时核算（配对接 / 跨天 / 跨周 / 未闭合） | `ForayAttendanceCalculator.java` `pairPunches` / `calcWeek:355-390` / `splitByDay`；测试 `ForayAttendanceCalculatorTest.java:106-184` | 已实现 |
| A-R3 | **周结算 >30h** | `ForayAttendanceCalculator.java:51` `DEFAULT_REQUIRED_MINUTES = 30*60`；`:388` `boolean ok = onLeave \|\| totalMinutes > requiredMinutes;`（严格大于）；测试 `ForayAttendanceCalculatorTest.java:55` `thresholdIsStrictlyGreaterThanThirtyHours` | **已实现（硬约束成立）** |
| A-R4 | 周结算落版本快照 | `ForayAttendanceWeekServiceImpl.java:123-172`（指纹幂等 `:125-131`、版本号 `maxVersion+1` `:133-145`、唯一键冲突回落 `:164-172`） | 已实现，测试 `ForayAttendanceWeekServiceTest.java:109-174` |
| A-R5 | 规则可配置且可回落 | `ForayAttendanceRuleServiceImpl.java:48-70`（本租户 → 全局默认 → 常量 1800） | 已实现，测试 `ForayAttendanceDutyAndRuleServiceTest.java:148-156` |
| A-R6 | 请假登记 | `ForayAttendanceLeaveServiceImpl.java:52-86`（一天一行、先整体判重、并发整批回滚） | 已实现，测试 `ForayAttendancePunchServiceTest.java:293-316` |
| A-R7 | 值日 | `ForayAttendanceDutyServiceImpl.java:42-122`（模式二选一、日期优先回落星期） | 已实现，测试 `ForayAttendanceDutyAndRuleServiceTest.java:62-146` |
| A-R8 | 周结算定时任务 | `ForayAttendanceSettleJob.java:45-51` `@XxlJob("forayAttendanceSettleJob")` + `@TenantJob`；参数解析 `:96-114` | 代码已实现，测试 `ForayAttendanceSettleJobParamTest.java:27-62`；**调度中心未配置**，见 G-S1 |
| A-R9 | 结算日志（区分「跑了没数据」与「没跑」） | `ForayAttendanceWeekServiceImpl.java:253-265` 必写 `settlement_log` | 已实现，测试 `ForayAttendanceWeekServiceTest.java:347` |
| A-R10 | 批量结算单用户失败隔离 | `ForayAttendanceWeekServiceImpl.java:229-244` 逐用户 try/catch | 已实现，测试 `:291` |
| A-R11 | 不碰日历 / 采购 | 全模块无跨域 import（见 §6.1） | 已实现 |
| A-R12 | 更正打卡不得改到已关闭的周 | `ForayAttendancePunchServiceImpl.java:141-145` `PUNCH_CORRECTION_IN_PAST_WEEK` | 已实现，测试 `ForayAttendancePunchServiceTest.java:241` |
| A-R13 | 「本周应到人员」= 有打卡 ∪ 有请假，**不从 system 拉全员** | `ForayAttendanceWeekServiceImpl.java:274-292`，注释 `:223-224`（原文："从 system 模块拉全员名单是另一条代价很高的 RPC，而且会把从未使用过考勤的人全部算成『0 小时未达标』"）说明理由 | 已实现，但**未结算用户不出现在 page 中**，见 G-A5 |

### 3.3 边界条件

| # | 场景 | 实现位置 | 结论 |
| --- | --- | --- | --- |
| A-B1 | 打卡不接收入参 userId | `ForayAttendancePunchServiceImpl.java:70`；测试 `ForayAttendancePunchServiceTest.java:175` | 已实现 |
| A-B2 | `clientRequestId` 必填 | `ForayAttendancePunchServiceImpl.java:71-73`；测试 `:161` | 已实现 |
| A-B3 | 更正他人打卡被拒 | 实现 `ForayAttendancePunchServiceImpl.java:124-127`；测试 `ForayAttendancePunchServiceTest.java:392-410`（断言 `PUNCH_NOT_OWNER` 且「原件不动、不新增更正件」） | 已实现且有测试（初稿曾误判为无测试，见 §7 G-A2 撤销说明） |
| A-B4 | 已作废 / 已是更正记录不可再改 | `ForayAttendancePunchServiceImpl.java:128-134`；测试 `ForayAttendancePunchServiceTest.java:262` | 已实现 |
| A-B5 | 未来时间打卡容忍 5 分钟 | `ForayAttendancePunchServiceImpl.java:59` `FUTURE_TOLERANCE` | 已实现 |
| A-B6 | 请假区间非法 / 超 366 天 | `ForayAttendanceLeaveServiceImpl.java:41`、`:54-59` | 已实现 |
| A-B7 | 删除他人请假被拒 | `ForayAttendanceLeaveServiceImpl.java:102-106` | 已实现 |
| A-B8 | 规则分钟数 ≤ 0 拒绝 | `ForayAttendanceRuleServiceImpl.java:90-93`；测试 `ForayAttendanceDutyAndRuleServiceTest.java:167` | 已实现 |
| A-B9 | 整周请假记达标 | `ForayAttendanceCalculator.java:364`、`:387`；测试 `:82` | 已实现 |
| A-B10 | 无快照时实时结算 + 失败降级预览 | `ForayAttendanceWeekServiceImpl.java:326-339` | 【实现但未经测试】，见 G-A6 |
| A-B11 | 打卡表 `tenant_id` 默认 0 而规则种子也为 0 | `sql/mysql/foray_attendance.sql:27-50`、`:246-248` | 与 procurement（默认 1）不一致，见 G-A7 |

---

## 4. 采购模块（procurement）对照表

需求来源：`backend.md` §3「采购服务」。

### 4.1 Controller 端点（2 个 Controller，15 个端点）

| # | 端点 | 权限码 | 实现位置 |
| --- | --- | --- | --- |
| P-C1 | `POST /foray/procurement/application/create` | `foray:procurement:create` | `ProcurementApplicationController.java:74-79` |
| P-C2 | `PUT /update` | `procurement:update` | `:81-87` |
| P-C3 | `DELETE /delete`、`DELETE /delete-list` | `delete` | `:89-103` |
| P-C4 | `GET /get`、`GET /page` | `query` **or** `create` | `:105-126` |
| P-C5 | `POST /submit` | `submit` | `:128-133` |
| P-C6 | `POST /cancel` | `cancel` | `:135-141` |
| P-C7 | `POST /purchase` | `purchase` | `:143-149` |
| P-C8 | `POST /close` | `close` | `:151-157` |
| P-C9 | `POST /invoice/upload`、`PUT /invoice/update` | `invoice:create` | `ProcurementInvoiceController.java:59-73` |
| P-C10 | `DELETE /invoice/delete` | `invoice:delete` | `:75-81` |
| P-C11 | `GET /invoice/download`、`GET /invoice/page` | `invoice:query` **or** `procurement:create` | `:83-112` |

控制器类注释 `ProcurementApplicationController.java:42-56` 明确声明「不提供改审批状态的接口」，与 `ProcurementPermissionMatrixTest.java:59` 的断言（禁止 approve/audit/callback/status 类权限码）一致。

### 4.2 业务规则

| # | 需求 | 实现位置 | 结论 |
| --- | --- | --- | --- |
| P-R1 | 申请发起 | `ProcurementApplicationServiceImpl.java:63-84` `createApplication` | 已实现，测试 `ProcurementApplicationServiceImplTest.java:104` |
| P-R2 | **金额服务端汇总，不接受客户端传入** | `ProcurementApplicationSaveVO.java` 类注释（无 totalAmount 字段）、`ProcurementItemSaveVO.java` 类注释（无 amount 字段）、`ProcurementApplicationServiceImpl.java:73` 先置 0、`:81-82` 服务端汇总、`:193-198` 提交前**二次重算**；契约测试 `ProcurementContractTest.java:46`（`application_save_vo_rejects_server_owned_fields`）、`:59`（`item_save_vo_has_no_amount`）、`ForayProcurementAmountTest.java:18-97` | **已实现（硬约束成立）** |
| P-R3 | 金额精度与溢出 | `ProcurementItemServiceImpl.java:79-92`；测试 `ForayProcurementAmountTest.java:27`（舍入）、`:44`（溢出） | 已实现 |
| P-R4 | 采购编号（季节-分类-序号，单调零跳号） | `ProcurementCodeServiceImpl.java`（`codeSeqMapper.incrementAndGet` 原子自增，失败 `IllegalStateException`）；u数键 `uk_code_seq_season_abbr` `sql/mysql/foray_procurement.sql:125-130`；测试 `ProcurementCodeServiceImplTest.java:89`（并发唯一）、`:114`（取号失败） | 已实现 |
| P-R5 | **接 BPM 组长批复** | `ProcurementBpmGateway.java:65-129`（部门负责人→上级负责人、跳过申请人自己、`businessKey=applicationNo` `:110`）；`ProcurementProcessStatusListener.java:31`；bpmn `foray-server`... 实际：`yudao-module-foray-procurement/.../src/main/resources/bpm/foray_procurement.bpmn20.xml`；契约测试 `ProcurementContractTest.java:75` | 已实现 |
| P-R6 | 状态机 | `ProcurementBusinessStatusEnum.java:29-36`（DRAFT/SUBMITTED/APPROVING/APPROVED/REJECTED/CANCELLED/PURCHASED/CLOSED）；条件更新 `ProcurementApplicationServiceImpl.java:315-321` | 已实现，测试 `ProcurementBpmGatewayStatusTest.java:53` |
| P-R7 | 审批通过回写（APPROVED≠REJECT 的 3/3 撞值坑） | `ProcurementApplicationServiceImpl.java:297-299` 注释 + `:308` 断言；`ProcurementProcessStatusListener.java:63-86` | 已实现 |
| P-R8 | 防重复提交 | `ProcurementBpmGateway.java:51` `PROCESS_INSTANCE_PLACEHOLDER`；`ProcurementApplicationServiceImpl.java:208-213`；测试 `ProcurementApplicationServiceImplTest.java:257` | 已实现 |
| P-R9 | 发票上传 / 下载 / 删除 | `ProcurementInvoiceServiceImpl.java:72-160`（MIME 白名单 `:45`、10MB 上限 `:51`、归属校验 `:197-221`）；`ProcurementInvoiceController.java:83-101`（服务端字节流 + `sanitizeFileName` 防响应头注入） | 已实现，测试 `ProcurementInvoiceServiceImplTest.java:77-203` |
| P-R10 | 发票不接受客户端 fileUrl | `ProcurementContractTest.java:67` `invoice_save_vo_has_no_file_url` | 已实现 |
| P-R11 | **报销不做** | `ProcurementContractTest.java:117`（SQL 无报销表）、`:147`（源码无 reimburse/expense_report） | **已实现（硬约束成立）** |
| P-R12 | 采购完成（PURCHASED）由采购维护角色推进 | `ProcurementApplicationServiceImpl.java:254-262` + 注释说明为何不校验本人 | 已实现 |
| P-R13 | 关闭单据 | `ProcurementApplicationServiceImpl.java:266-273`：`reason` 入参**接收但从未使用**，只调 `updateClosed(id)`；DDL 有 `reason` 列（`sql/mysql/foray_procurement.sql:41`）却无人写入 | 【半实现】，见 G-P1 |

### 4.3 边界条件

| # | 场景 | 实现位置 | 结论 |
| --- | --- | --- | --- |
| P-B1 | 非 owner 不可改 / 删 | `ProcurementApplicationServiceImpl.java:90`、`:122`；测试 `ProcurementApplicationServiceImplTest.java:127` | 已实现 |
| P-B2 | 审批中不可改 | `ProcurementBusinessStatusEnum.isEditable`（DRAFT/REJECTED）；测试 `:138` | 已实现 |
| P-B3 | 已提交不可删 | `ProcurementApplicationServiceImpl.java:121-123`；测试 `:166` | 已实现 |
| P-B4 | 非管理员分页强制收窄到本人 | `ProcurementApplicationServiceImpl.java:162-167`（`admin ? reqVO.getStartUserId() : loginUserId`）；测试 `:203` | 已实现 |
| P-B5 | 非管理员详情不可读他人 | `ProcurementApplicationServiceImpl.java:153-159`；测试 `:191` | 已实现 |
| P-B6 | 明细数量 ≤0 / 超 4 位小数前置校验 | `ProcurementItemServiceImpl.java:104-110`；测试 `ProcurementItemServiceImplTest.java:75`、`:90` | 已实现 |
| P-B7 | 明细为空不可提交 | `ProcurementApplicationServiceImpl.java:194-196`；测试 `:245` | 已实现 |
| P-B8 | BPM 失败回滚占位 | `ProcurementApplicationServiceImpl.java:215-221` | 已实现 |
| P-B9 | 部门无负责人时拒绝 | 实现 `ProcurementBpmGateway.java:96-99` `APPLICATION_NO_DEPT_LEADER`；测试 `ProcurementApplicationServiceImplTest.java:499-521`（同时断言 `never()).createProcessInstance`） | 已实现且有测试（见 §7 G-P2 撤销说明） |
| P-B10 | 下载跨用户 / 跨申请双键校验 | `ProcurementInvoiceServiceImpl.java:150-158`；测试 `ProcurementInvoiceServiceImplTest.java:167-190` | 已实现 |
| P-B11 | 菜单种子脚本非幂等（先 DELETE 再 INSERT） | `sql/mysql/foray_procurement.sql:136-176` | 【半实现】，见 G-P3 |

---

## 5. 账号与鉴权（需求已变更，单列）

### 5.0 需求现状

`backend.md:29-37` 当前口径（无飞书）：

- 进：管理员在 OA 内建号（手工或 Excel 导入）→ `/system/auth/login`
- 账号状态：**正常 / 禁用 / 退休**；退休仍可登录、只读、仅可读本人相关数据、可恢复
- 出：周边应用经 `system_oauth2_client` 注册 client，走 `/admin-api/system/oauth2/check-token` 验票

飞书相关内容确认清空：`backend.md:37`（"飞书相关内容（SSO / OAuth2 授权码登录 / 通讯录同步 / 离职事件）在本期明确排除，实现中不得引入"）。**但 `backend.md:13`（§2 复用表 `system` 行）仍保留「飞书 SSO」字样**——见 G-N4。

代码侧的对应事实：全仓 Java / SQL 对 `飞书 / feishu / lark` 的引用仅存在于文档 `docs/archive/feishu-deprecated/`（归档目录，非运行时代码），**运行时未引入飞书**。注意 `pom` 中 `JustAuth 1.16.7` 仍在（`docs/archive/feishu-deprecated/account-lifecycle-design.md:4` 记录），属依赖残留而非功能引入。

### 5.1 yudao 自带账号管理能满足「几十人战队」到什么程度

**结论**：§4 中「建号 / 换密 / 启停 / 导入 / 登录 / 登出 / 刷新 token / 部门角色菜单分配」**全部开箱可用**，可以支撑几十人规模的日常运转。缺口只集中在「退休态」与「周边验票契约」两处。

`UserController`（`yudao-module-system-server/.../controller/admin/user/UserController.java`，根 `/system/user`，L44）端点清单：

| 端点 | 权限码 | 行号 | 说明 |
| --- | --- | --- | --- |
| `POST /create` | `system:user:create` | :53-56 | 管理员建号（核心的「进」） |
| `PUT update`（**注意无前导斜杠**） | `system:user:update` | :61-64 | 改资料/部门/角色 |
| `DELETE /delete` | `system:user:delete` | :69-73 | 单删 |
| `DELETE /delete-list` | `system:user:delete` | :78-82 | 批删 |
| `PUT /update-password` | `system:user:update-password` | :87-90 | 改密 |
| `PUT /update-status` | `system:user:update` | :95-98 | **启停（仅 0/1）** |
| `GET /page` | `system:user:query` | :103-106 | 账号分页 |
| `GET /list` | `system:user:query` | :119-123 | 按 id 批量 |
| `GET /list-all-simple`、`/simple-list` | 无（仅启用用户） | :133-142 | 选择器下拉 |
| `GET /get` | `system:user:query` | :146-156 | 详情 |
| `GET /export-excel` | `system:user:export` | :160-170 | 导出 |
| `GET /get-import-template` | 无 | :175 | 导入模板 |
| `POST /import` | `system:user:import` | :189-196 | **Excel 批量建号（需求§4「或 Excel 导入」）** |
| `GET /get-simple` | 无 | :204-214 | 免鉴权，供 RPC 用 |
| `GET /list-by-nickname` | 无 | :219 | 免鉴权 |

`AuthController`（`.../controller/admin/auth/AuthController.java`，根 `/system/auth`，L60）端点：

| 端点 | 行号 | 与需求关系 |
| --- | --- | --- |
| `POST /login` | :74-78 | §4「进」的入口，`@PermitAll` |
| `POST /logout` | :80-88 | |
| `POST /refresh-token` | :91-95 | |
| `GET /get-permission-info` | :97-122 | 前端菜单/角色/权限 |
| `POST /register` | :124-128 | **`@PermitAll` 自助注册，与 §4「管理员建号」口径相左**，见 G-N6 |
| `POST /sms-login`、`/send-sms-code`、`/reset-password` | :132-160 | 短信能力，未接短信网关时不可用（无证据显示已配置） |
| `GET /social-auth-redirect`、`POST /social-login` | :164-186 | 社交登录（JustAuth），§4 不要求，属残留能力 |
| `POST /create-qrcode`、`/confirm-qrcode`、`/qrcode-login` | :190-215 | 扫码登录 |

**能覆盖的部分**：CRUD、导入、启停、角色/部门/菜单（`RoleController` / `DeptController` / `MenuController` / `PermissionController`）、登录鉴权、登录日志、密码策略（`yudao.security`）。

**不能覆盖的部分**：只有 §5.2 的退休态与 §5.3 的周边验票契约。

### 5.2 「退休态」实现缺口有多大

#### 5.2.1 现状：一条都没做

| 检查点 | 事实 | 位置 |
| --- | --- | --- |
| 有第三个状态值吗 | **没有**。`CommonStatusEnum` 只有 `ENABLE(0)` / `DISABLE(1)` | `yudao-framework/yudao-common/.../enums/CommonStatusEnum.java:19-20` |
| 有 RETIRED 枚举/常量吗 | **全仓零命中**（Java + SQL）。grep `RETIRED\|retire\|退休` 只命中 `docs/archive/feishu-deprecated/account-lifecycle-design.md` | — |
| 有生命周期表吗 | 无。`sql/mysql/` 只有 5 个 foray 脚本，无 `foray_user_lifecycle` | `sql/mysql/` |
| 登录会拦退休吗 | 不会，因为不存在该状态；现网只拦 `DISABLE` | `AdminAuthServiceImpl.java:244-248` `validateUserStatus` |
| 请求期会拦只读吗 | 不会。`TokenAuthenticationFilter` 完全不校验 `status`（只在登录时校验） | `yudao-framework/.../security/core/filter/TokenAuthenticationFilter.java:47-83`（doFilter 内无 status 判断） |
| 数据层会收窄吗 | 不会。foray 9 张业务表均无数据权限规则 | `DataPermissionConfiguration.java:19-25` |

**结论：【未实现】，且不是「小改」，而是需要新增一整条横切能力。**

#### 5.2.2 需要改哪些文件（按依赖顺序）

| 步骤 | 文件 | 改动性质 |
| --- | --- | --- |
| 1 | 新增 `sql/mysql/foray_user_lifecycle.sql` | 新建状态表（`user_id`、`state`、`role_snapshot`、`retired_at`、`retired_by`、`recovered_at`） |
| 2 | `CommonStatusEnum.java:19-20` | **不建议**在此加 `RETIRED(2)`：该枚举被全仓 30+ 处 `isEnable()` 复用，加第三态会连带影响所有「启用即放行」的判断（如 `AdminAuthServiceImpl.java:245`） |
| 3 | 新增 `ForayRetiredReadOnlyFilter`（建议放 `foray-server/src/main/java/.../security/filter/`，与既有 `ExternalLoginUserHeaderStripFilter.java` 同层） | 新写：RETIRED 且非 GET → 返回 HTTP 200 + `code=4003`（复用 `GlobalExceptionHandler`） |
| 4 | `foray-server/.../security/config/ForayLoginUserStripAutoConfiguration.java` | 注册新 Filter，顺序需晚于鉴权（`ExternalLoginUserHeaderStripFilter.ORDER = Integer.MIN_VALUE + 10`，见 `:66`） |
| 5 | **foray 三模块 Mapper / Service 共 ~20 处** | 数据层收窄需要 `@DataPermission` 或自定义规则，见 §5.4 |
| 6 | `ProcurementApplicationServiceImpl.java:165`、`ForayScheduleServiceImpl.java:303`、`ForayAttendanceWeekServiceImpl.java:342` 等 | 现有「admin 绕过」判定需叠加「RETIRED 一律按普通用户处理」 |
| 7 | 新增 `.../controller/admin/user/` 下 `retire` / `recover` 两个端点（或独立 `ForayUserLifecycleController`） | 新写：管理员手动标记退休 / 恢复，恢复时回填 `role_snapshot` |

**现成的扩展点**（可以少写不少代码）：

- 过滤器注册模式：`ExternalLoginUserHeaderStripFilter`（`foray-server/src/main/java/cn/iocoder/yudao/server/security/filter/ExternalLoginUserHeaderStripFilter.java:47-100`）+ 自动配置 `ForayLoginUserStripAutoConfiguration`，可直接照抄。
- 数据权限框架**已具备**自定义规则能力：`DataPermissionRule` / `DeptDataPermissionRuleCustomizer`（`yudao-framework/yudao-spring-boot-starter-biz-data-permission/src/main/java/cn/iocoder/yudao/framework/datapermission/core/rule/DeptDataPermissionRuleCustomizer.java`），`DataPermissionConfiguration.java:18-26` 就是它的一个 bean。
- 已有「管理员判定」统一入口：`ForayScheduleAdminChecker.java:38-54`，但**每个模块各写一份**（`ProcurementApplicationServiceImpl` 用 `boolean admin` 入参、attendance 用权限码），没有共享抽象——退休态需要在这 3 处保持一致口径。

**规模判断**：约 8~12 个新文件 + 3 个模块 20 处规则接入 + 1 条新表。不是一周内的随手活，是独立的一块需求。

### 5.3 `/admin-api/system/oauth2/check-token` 验票链路当前是否可用

**链路本身是通的**（端点存在、client 校验存在、token 校验存在），**但返回契约对周边应用不完备**：

| 检查点 | 事实 | 位置 |
| --- | --- | --- |
| 端点存在 | `@PostMapping("/check-token")` + `@PermitAll` | `OAuth2OpenController.java:164-168` |
| 完整路径 | `@RequestMapping("/system/oauth2")`（`:60`）+ `/admin-api` 前缀（`WebProperties.java:24`）= `/admin-api/system/oauth2/check-token` | 与需求 §4 一致 |
| client 校验 | `validOAuthClientFromCache(clientId, secret, ...)` | `OAuth2OpenController.java:173-175` → `OAuth2ClientServiceImpl.java:121-130` |
| 令牌校验 | `checkAccessToken`：不存在 → `UNAUTHORIZED`；过期 → `UNAUTHORIZED` | `OAuth2TokenServiceImpl.java:128-137` |
| **响应无 `active` 字段** | 响应 VO 只有 `user_id` / `user_type` / `tenant_id` / `client_id` / `scopes` / `access_token` / `exp`，**没有 `active`** | `OAuth2OpenCheckTokenRespVO.java:15-40` |
| **失败一律 HTTP 200** | 全部走 `CommonResult` 错误码（`code != 0`），HTTP 状态仍是 200；周边若按 HTTP 状态判断会把「无效令牌」当「有效」 | `OAuth2TokenServiceImpl.java:131-135` |
| **`user_type` 硬编码 admin** | `respVO.setUserType(UserTypeEnum.ADMIN.getValue())` 无条件覆盖 | `OAuth2OpenConvert.java:39` |
| 无生命周期信息 | 响应不含退休态/只读标记，周边无法感知「此人已退休」 | `OAuth2OpenCheckTokenRespVO.java` 全字段 |

**结论：【半实现】**——链路可用，但对「周边应用验票」这一用途，调用方必须额外做三件事（判 `code` 而非 HTTP 状态、自行把 `user_type` 当 admin、无法感知退休），属契约级缺口，见 G-N1/G-N2。

### 5.4 数据权限：退休账号「只看本人数据」的缺口

**已核实**：`DataPermissionConfiguration.java:19-25` 只调用 `addDeptColumn(AdminUserDO)` / `addDeptColumn(DeptDO,"id")` / `addUserColumn(AdminUserDO,"id")`，**三行全是 system 表**。foray 的 9 张表（`foray_schedule`、`foray_schedule_participant`、`foray_schedule_reminder`、`foray_attendance_punch`、`foray_attendance_leave`、`foray_attendance_duty`、`foray_attendance_rule`、`foray_attendance_weekly_summary`、`foray_procurement_application/item/invoice/code_seq`）**没有一条规则**。

**由此产生的三个问题**：

1. **「退休只看本人」无法落地**：即使加了 `ForayRetiredReadOnlyFilter` 拦住写操作，「只看本人」这一半仍无从实现——因为数据权限框架根本不知道 foray 表的「本人列」是哪一列。
2. **现有角色 `data_scope=3` 是失效配置**：`sql/mysql/foray_procurement.sql:182-184` 注释写「维护员只该看到本部门的采购申请」，`sql/mysql/foray_schedule_menu.sql:46` 同理，但 `data_scope` 只对 `DataPermissionConfiguration` 注册过的表生效，**对 foray 表不生效**。目前实际隔离靠两处**手写** Service 逻辑：`ProcurementApplicationServiceImpl.java:165`（`admin ? reqVO.getStartUserId() : loginUserId`）、`ForayScheduleMapper.java:36-78`（`selectPageByVisible` 的 EXISTS 子查询）。→ 见 G-N3。
3. **补规则的代价不对称**：
   - `foray_schedule`：有 `creator` 列语义，可 `rule.addUserColumn(ForayScheduleDO.class, "creator")`，但「参与人可见」不在框架能力内（需要 `ForayScheduleMapper.java:36-78` 的 EXISTS 继续兜底）。
   - `foray_attendance_punch/leave/weekly_summary`：有 `user_id` 列，`addUserColumn` 可直接接。
   - `foray_procurement_application`：有 `start_user_id` 列，`addUserColumn` 可接，但「审批人也要看」不在框架能力内。
   - 结论：**框架能覆盖 3~4 张表的「本人」维度，「参与人 / 审批人」维度仍必须留在手写 SQL 里**。

---

### 5.5 小结：账号与鉴权的真实结论

1. **账号管理本身不是问题**：yudao 自带的建号 / 导入 / 角色 / 部门 / 登录全套可用，几十人规模绰绰有余。
2. **「退休」是唯一的新概念**，但它**不是一个新状态，而是两个约束的合称**：
   - 「仍可登录」→ 不能复用 `DISABLE`；
   - 「只读 + 只看本人」→ 需要**写拦截**（容易，Filter 即可）+ **读收窄**（困难，跨模块 10+ 处）。
3. **写拦截容易、读收窄困难**，根本原因是 foray 表完全不在数据权限规则内，而框架的数据权限只支持「创建人 / 部门」两种维度，**表达不了「参与人」「审批人」**。
4. **周边应用验票链路可用，但契约不完备**：无 `active`、失败也 200、`user_type` 硬编码、**没有任何退休标记**——周边应用无法据验票结果实现对退休账号的只读限制。
5. **一个必须承认的现实**：在当前测试基建（全 Mockito、无 Spring 容器测试、无数据权限测试）下，「退休账号看不到别人数据」**无法被自动化守住**，只能靠人工回归。这是退休态落地最大的风险，而不是代码量。

## 6. 跨模块与架构约束

### 6.1 只依赖对方 `-api`

| 检查项 | 证据 | 结论 |
| --- | --- | --- |
| 三模块 server 的 pom 依赖 | `yudao-module-foray-schedule-server/pom.xml:25`（自家 api）、`:32`（system-api）；attendance 同构 `:26`、`:32`；procurement `:50`/`:57`/`:63`/`:69`（自家 api、bpm-api、infra-api、system-api） | **合规** |
| 是否有 server→server 依赖 | 全仓 `pom.xml` grep `yudao-module-*-server` 只命中 `foray-server/pom.xml:27,37,44,48,52`（单体装配层，合法） | **合规** |
| 是否有跨模块 `import cn.iocoder.yudao.module.foray.*` | schedule / attendance / procurement 三个 server 目录 grep，**零命中** | **合规**（三模块相互完全解耦） |
| 是否有 `import ... .server.` | 零命中 | **合规** |
| procurement 的 api 面 | `yudao-module-foray-procurement-api/` 只有 2 个文件（`ProcurementProcessCancelEvent.java`、`package-info.java`），**没有对外 Api 接口** | 与需求 §5「各 `-api` + `-server`」字面成立，但见 G-X1 |

### 6.2 权限注解格式

三模块共 32 个带鉴权端点，全部使用 `@PreAuthorize("@ss.hasPermission('foray:xxx:yyy')")` 形式：

- schedule：`foray:schedule:{create,update,delete,query}`（`ForayScheduleController.java:75-175`），提醒复用 `foray:schedule:update` / `:query`
- attendance：`foray:attendance:{punch,leave,duty,week,rule}:{create,query,delete,manage,correct,settle,update}`（5 个 Controller 全量）
- procurement：`foray:procurement:{create,update,delete,query,submit,cancel,purchase,close,invoice:create,invoice:delete,invoice:query}`（`ProcurementApplicationController.java:74-157`、`ProcurementInvoiceController.java:59-112`）

**格式全部符合 §5**。采购还有自动化护栏：`ProcurementPermissionMatrixTest.java:31-58` 双向断言「控制器权限码 ⊆ SQL 声明」且「SQL 声明 ⊆ 控制器使用」。**attendance / schedule 没有等价护栏**，见 G-X2。

### 6.3 建表含租户 + 审计字段

| 表 | 审计字段 | tenant_id | 位置 |
| --- | --- | --- | --- |
| `foray_schedule` / `_participant` / `_reminder` | creator/create_time/updater/update_time/deleted | ✅ | `sql/mysql/foray_schedule.sql:31-113` |
| `foray_attendance_punch` | 齐全 | ✅ 但 **`NOT NULL DEFAULT 0`** | `sql/mysql/foray_attendance.sql:27-50` |
| `foray_attendance_rule` | 齐全 | ✅ 种子行 tenant_id=0 | `:52-60`、`:246-248` |
| `foray_procurement_*` | 齐全 | ✅ | `sql/mysql/foray_procurement.sql:28-130` |

### 6.4 单组织 / 关闭多租户

`foray-server/src/main/resources/application.yaml:168-170`（`yudao.tenant.enable: false`）、`application-nas.yaml:53-54`（同），与 §5 建议一致。配套清理脚本 `sql/mysql/foray_single_tenant_cleanup.sql:1-34` 存在，解决「两个租户同名账号导致登录 500」。

---

## 7. 缺口清单（按严重度排序）

### 严重度 P0（阻断需求成立）

#### G-N1【半实现】退休态完全缺失（需求 §4 核心新增项）
- **证据**：`CommonStatusEnum.java:19-20` 仅两态；全仓 Java/SQL grep `RETIRED|retire|退休` 零命中；`AdminAuthServiceImpl.java:244-248` 只拦 `DISABLE`；`TokenAuthenticationFilter.java:47-83` 请求期不校验状态；`sql/mysql/` 无生命周期表。
- **影响**：「退休账号仍可登录、只读、仅看本人、可恢复」四条全部不成立。
- **修复方向**：新建 `foray_user_lifecycle` 表 + `ForayRetiredReadOnlyFilter`（注册于 `ForayLoginUserStripAutoConfiguration`）+ 管理员 retire/recover 端点 + 3 模块 admin 判定口径统一。**不要**在 `CommonStatusEnum` 加第三态（波及 30+ 处 `isEnable()`）。

#### G-N2【半实现】foray 表无数据权限规则，「只看本人数据」无落点，且角色的 `data_scope` 是失效配置
- **证据**：
  1. `DataPermissionConfiguration.java:17-26` 只注册 `AdminUserDO` / `DeptDO`，foray 全部 9 张业务表零规则。
  2. `sql/mysql/foray_schedule_menu.sql:46` 注释写「`data_scope=3`（本部门）：维护员看不到其它部门的日程，避免越权面」，角色 2400 确实按 `data_scope=3` 建（`:49`）；`sql/mysql/foray_procurement.sql:186-188` 角色 25700 同样 `data_scope=3` 且 remark 写「维护采购申请（无审批权，仅本部门数据）」。**但 `data_scope` 只对 `DataPermissionConfiguration` 注册过的表生效**，对 foray 表不生效 → 这两条注释描述的是**并不存在**的隔离。
  3. 实际隔离靠两处手写逻辑：`ProcurementApplicationServiceImpl.java:162-167`（`admin ? reqVO.getStartUserId() : loginUserId`）、`ForayScheduleMapper.java:36-78`（`selectPageByVisible` 的 EXISTS 子查询）。
- **影响**：① 退休态的「数据可见范围收窄」无基础设施，只能靠逐个 Service 手写；② 运维/后续开发会误以为「本部门隔离」已生效。
- **修复方向**：为 `foray_schedule`（`creator`）、`foray_attendance_punch/leave/weekly_summary`（`user_id`）、`foray_procurement_application`（`start_user_id`）在 `DataPermissionConfiguration` 里注册 `rule.addUserColumn(...)`；「参与人 / 审批人」维度不在框架能力内，保留手写 SQL 并在注释写明；同时修正上述两处 SQL 注释。

### 严重度 P1（功能不可用 / 安全隔离缺失）

#### G-S1【半实现】两个 XXL-Job handler 未注册到调度中心，提醒与周结算不会自动触发
- **证据**：`ForayScheduleReminderJob.java:84` `@XxlJob("forayScheduleReminderJob")`、`ForayAttendanceSettleJob.java:45-51` `@XxlJob("forayAttendanceSettleJob")` 只有注解；`application-nas.yaml:58-61` 中 `xxl.job.enabled: ${FORAY_XXL_JOB_ENABLED:false}` **默认关闭**，且仓库内无 `xxl_job_info` 种子行、部署只有 foray-server/foray-mysql/foray-redis 三容器（无 xxl-job-admin）。
- **影响**：需求 §3「提醒外挂 XXL-Job」与「周结算」在现网**均无自动触发**，只能靠人工调 `/week/settle` 与提醒表的 `create`。
- **修复方向**：部署 xxl-job-admin 或改为 Spring `@Scheduled` 兜底，并补 `xxl_job_info` 种子（cron 建议提醒 `0 */1 * * * ?`、结算 `0 5 0 ? * MON`）。

#### G-S3【半实现】`/list-by-user-and-period` 可读任意他人日程（越权）
- **证据**：`ForayScheduleController.java:167-173` 全函数体只有 `scheduleService.getScheduleListByUserAndTimeRange(userId, ...)` + `buildRespVOList`，**无任何可读过滤**；`ForayScheduleServiceImpl.java:302-308` 内 `Long targetUserId = userId != null ? userId : requireLoginUserId();` 之后直接 `scheduleMapper.selectListByUserAndTimeRange(targetUserId, ...)`，**没有 `permissionService.canRead` 或管理员判定**；仅需 `foray:schedule:query`。
- **对照反例（证明这不是有意设计）**：同一 Controller 的 `/list-by-time-range`（`ForayScheduleController.java:154-164`）**显式**逐条 `permissionService.canRead` 过滤并写了注释「不能因为『有条查询权限』就看到别人的日程标题」。两个相邻端点的鉴权口径不一致——`/list-by-time-range` 做了，`/list-by-user-and-period` 漏了。
- **影响**：需求隐含的「非 owner/参与人/管理员不可读」（`ForayParticipantRoleEnum.java:20` 自述此规则）在此端点被绕过；且该端点支持任意 `userId`，等于「按人扒日程」。
- **修复方向**：在 Service 内复用 `permissionService.canRead` 逐条过滤（与 `/list-by-time-range` 同法），或非本人且非 `ForayScheduleAdminChecker` 管理员时直接拒绝。

#### G-A1【半实现】`/rpc-api/**` 无鉴权，`login-user` 头可伪造任意身份
- **证据**：`ExternalLoginUserHeaderStripFilter.java:41-45` 注释自述「残余风险：`/rpc-api/**` 本身没有额外鉴权，攻击者直接请求该前缀并自带 `login-user` 仍可伪造身份」；`TokenAuthenticationFilter.java:50-56` 的头分支无签名校验。
- **影响**：任何能访问 48080 的进程可伪造任意用户调用 foray 全部 RPC 面（含 `ForayScheduleServiceImpl.java:276-285` 明说不做用户鉴权的入口）。
- **缓解现状**：NAS 部署无宿主机端口暴露，风险被网络边界临时压制。
- **修复方向**：内网来源校验或 RPC 签名；或在单体场景直接关闭 `login-user` 透传（`trustRpcHeaders=false` 配置已预留）。

#### G-A2【已核实不成立，撤销】更正打卡的跨用户越权**已有测试**
- **撤回原因**：初稿基于方法名 grep 判为「无覆盖」，逐行核对后推翻。`ForayAttendancePunchServiceTest.java:391-413` `correctionOfOtherUsersPunchIsRejected`（`@DisplayName("B1 登录 A 更正 B 的打卡：抛 PUNCH_NOT_OWNER，且一条记录都没动")`）在 `:408` 断言 `PUNCH_NOT_OWNER`，随后 `:411-412` 断言 `verify(punchMapper, never()).insert(...)` 与 `never()).updateById(...)`——「抛错」和「副作用为零」都测了；`:416-425` 另有 `correctionWithoutLoginIsRejected` 覆盖未登录分支。
- **结论**：本条从缺口清单移除，不计入三档统计。保留条目是为了让读者看出审计做过自我纠错、以及纠错的依据。

### 严重度 P2（契约不完备 / 误导性配置）

#### G-N3【半实现】`check-token` 响应契约对周边应用不完备
- **证据**：`OAuth2OpenCheckTokenRespVO.java:15-40` 无 `active` 字段；`OAuth2TokenServiceImpl.java:131-135` 失败走 `CommonResult` 错误码（HTTP 200）；`OAuth2OpenConvert.java:39` `user_type` 硬编码 `ADMIN`。
- **影响**：周边按现行契约无法区分「有效/无效令牌」，也无法感知退休态。
- **修复方向**：新增 `OAuth2CheckTokenRespVO`（含 `active`、`lifecycle_state`），或约定周边只判 `code == 0`；`user_type` 改为取 token 实际值。

#### G-S4【半实现】提醒子资源复用日程权限码，无独立权限点
- **证据**：`ForayScheduleReminderController.java:45-51` 用 `foray:schedule:update`、`:72` 用 `:query`；`sql/mysql/foray_schedule_menu.sql` 无 `foray:schedule:reminder:*`。
- **影响**：无法单独授予「只能配提醒，不能改日程」，对几十人规模影响有限，但§5 的权限粒度要求未完全满足。
- **修复方向**：若要细分，新增 `foray:schedule:reminder:create/delete` 并同步 `foray_schedule_menu.sql`。

#### G-S2【半实现】日程取消原因不落库
- **证据**：`ForayScheduleServiceImpl.java:239-251` `cancelSchedule(Long id, String reason)` 结束时只有 `log.info("[cancelSchedule][... 原因：{}]", reason)`（`:250`），**`reason` 未被写库**；`sql/mysql/foray_schedule.sql:31-59` 无 `cancel_reason` 列（对 `reason/remark` grep 零命中）。
- **影响**：取消原因不可追溯，与采购侧 `updateStatusByProcessInstance(..., reason)` 的留痕做法不一致。
- **修复方向**：加 `cancel_reason varchar(200)` + DO 字段 + 取消时写入。

#### G-P1【半实现】关闭单据的原因被吞掉（入参用了即丢）
- **证据**：`ProcurementApplicationServiceImpl.java:266-273` `closeApplication(loginUserId, id, reason)` 全函数体只调 `validateApplicationExists` / `validateOwner` / `applicationMapper.updateClosed(id)`，**`reason` 从未被读取**；DDL 里已有 `reason varchar(500) COMMENT '审批终结原因（驳回 / 取消说明）'`（`sql/mysql/foray_procurement.sql:41`），说明设计上本应落库。
- **影响**：「为什么关掉这张单」在库里查不到，与 `updateStatusByProcessInstance(..., reason)` 的留痕做法（`ProcurementApplicationServiceImpl.java:315-321`）不一致。
- **修复方向**：`updateClosed(id)` 改为带 `reason` 的条件更新，复用已有的 `reason` 列，无需改表。

#### G-P3【半实现】采购菜单种子脚本非幂等（整段 DELETE 后重插）
- **证据**：`sql/mysql/foray_procurement.sql:139-141` 无条件执行 `DELETE FROM system_menu WHERE id BETWEEN 25700 AND 25799`，随后 `:143` 起的多值 `INSERT INTO system_menu` 无 `IGNORE`、无 `ON DUPLICATE KEY`、无 `NOT EXISTS` 保护；而 schedule 侧用的是 `INSERT IGNORE` / `NOT EXISTS` 幂等写法（`foray_schedule_menu.sql:49`、`:59-70`）。
- **影响**：`system_menu` 用的是逻辑删除（行保留），重跑后旧 id 行 `deleted=b'1'`、新行重新插入——同一 id 在表中出现两条记录；同时角色授权行（`system_role_menu` 指向 257xx）在 `system_menu` 重插后仍需按 `NOT EXISTS` 重新判定，运维重跑一次就得重新核对权限。
- **修复方向**：改为 `INSERT ... ON DUPLICATE KEY UPDATE` 或与 schedule 对齐的 `INSERT IGNORE` + `NOT EXISTS`。

#### G-A5【半实现】未结算用户不出现在周结算分页中
- **证据**：`ForayAttendanceWeekServiceImpl.java:274-292` `resolveSettleUserIds` = 有打卡 ∪ 有请假，注释 `:223-224` 明说不从 system 拉全员。
- **影响**：「本周谁没来」这一管理视角在 `GET /week/page` 里看不到——完全没打卡也没请假的人根本不进结果集。
- **修复方向**：加一个「应到人员」接口（从 system-api 拉启用用户 ∪ 值日表），或 `week/page` 增加 `userId` 显式查询分支。

#### G-N6【半实现】`/system/auth/register` 自助注册可匿名调用，且 NAS 配置已关闭验证码，等于「谁都能建号」
- **证据**：
  1. `AuthController.java:124-128` `@PostMapping("/register")` + `@PermitAll`——`@PermitAll` 不是装饰性注解：`yudao-framework/yudao-spring-boot-starter-security/.../config/YudaoWebSecurityConfigurerAdapter.java:125-141` 会扫描 `@PermitAll`（`:168-169` 方法级或类级）并把这些 URL 全部加入 `permitAll` 放行列表，即**该端点确实免登录可达**。
  2. `AdminAuthServiceImpl.java:298-307` `register` 只做两件事：`validateCaptcha(registerReqVO)`（`:300`）→ `userService.registerUser`（`:303`）→ 直接签发 token（`:306`，注册即登录）。**无任何邀请码、无部门/角色限制、无审批**。
  3. `AdminAuthServiceImpl.java:220-228` `doValidateCaptcha` 的第一句是 `if (!captchaEnable) { return ResponseModel.success(); }`——而 `foray-server/src/main/resources/application-nas.yaml:46-47` 明确写着 `yudao.captcha.enable: false # 局域网内部系统，暂不启用验证码；对外开放时改回 true`。
- **影响**：在**当前 NAS 生产配置**下，验证码这道唯一的门槛是关的，任何人只要网络可达 48080 就能 `POST /admin-api/system/auth/register` 建号并直接拿到 token，进而调用全部 `@PermitAll` + 已登录接口。这与 §4「账号由管理员创建或 Excel 导入」直接冲突，且比普通「多开一个端点」严重——它是**鉴权链路的缺口**，会直接架空「退休只看本人」这类按账号维度的约束（攻击者注册新号即可绕开退休态）。
- **注**：这不是 yudao 的默认行为异常——`register` 是 yudao 面向 C 端会员预留的端点，本 OA 应显式关闭。
- **修复方向**：三选一，按稳妥度排序：① 在 `SecurityConfiguration` 或 `yudao.security.permit-all` 层面把 `/system/auth/register` 移出 permitAll 列表，并删除该端点；② 保留端点但加「仅管理员可调」的 `@PreAuthorize`；③ 最低限度把 `FORAY_CAPTCHA_ENABLE` 在 NAS 配置中恢复为 true（但这只是提高门槛，不是关闭入口）。

#### G-N4【未实现】`backend.md` §2 复用表仍保留「飞书 SSO」字样，与 §4 冲突
- **证据**：`docs/dev/demand/backend.md:13`（§2 表格 `system` 行）仍写着「账号 / 部门 / 角色 / 菜单 / OAuth2 进出 / **飞书 SSO** / 审计」，而 `:29-31` 的 §4 变更说明明写「不使用飞书……原『飞书登录 / 通讯录同步 / 离职事件联动』全部移出范围」。
- **影响**：同一份需求文档内部自相矛盾。后续开发者若按 §2 复用表实现，会重新引入飞书依赖，与 §4 和第 37 行「实现中不得引入」直接冲突。
- **修复方向**：删掉 `:13` 的「飞书 SSO」四字。（这是本次审计发现的**唯一一处需求文档自身的缺陷**，建议与代码缺口分开派工。）

### 严重度 P3（实现但未经测试 / 一致性）

#### G-S5【实现但未经测试】`selectListByTimeRange` 不按用户过滤，靠 Controller 兜底
- **证据**：`ForayScheduleMapper.java:94-101` 全量取，注释却写「取用户参与的全部日程」；过滤在 Controller。未找到针对该过滤的测试。
- **修复方向**：把过滤下沉到 SQL（复用 `selectPageByVisible` 的 EXISTS 条件），并补测试。

#### G-P2【已核实不成立，撤销】部门无负责人时的拒绝分支**已有测试**
- **撤回原因**：`ProcurementApplicationServiceImplTest.java:499-521` `bpm_gateway_fails_closed_when_no_dept_leader`，断言 `APPLICATION_NO_DEPT_LEADER` 且 `verify(bpmProcessInstanceApi, never()).createProcessInstance(...)`——连「不能把 null 交给 BPM 空处理策略兜底」这一点都测了。
- **结论**：本条从缺口清单移除，不计入三档统计。

#### G-A6【实现但未经测试】`getMyWeek` 实时结算与失败降级预览
- **证据**：`ForayAttendanceWeekServiceImpl.java:325-341` `getMyWeek`：先 `settleUserWeek`，`catch (Exception ex)` 打 warn 后 `return buildWeekView(...)` 降级预览；`ForayAttendanceWeekServiceTest` 中未见覆盖 catch 分支的测试。
- **修复方向**：补「结算抛异常 → settled=false 预览」测试。

#### G-A7【实现但未经测试】`foray_attendance_punch.tenant_id DEFAULT 0` 与其余表默认 1 不一致
- **证据**：`sql/mysql/foray_attendance.sql:27-50`（DEFAULT 0）、`:246-248`（规则种子 tenant_id=0），而 procurement 用 1；`application.yaml:168` 又声明 `tenant_id 固定为 1`。
- **影响**：若将来 `FORAY_XXL_JOB_ENABLED=true` 且开启多租户，考勤数据会落在租户 0 下而考勤模块其它表在 1 下。当前单租户下无实际后果，但注释与 DDL 自相矛盾。
- **修复方向**：统一为 1，或在 DDL 注释中写明「punch 与 rule 是有意保持 0 以兼容全局默认规则」。

#### G-A8【未实现】考勤模块无角色种子，权限点必须手工分配
- **证据**：`sql/mysql/foray_attendance.sql:254-278` 只有一条 `INSERT IGNORE INTO system_menu` 多值语句（菜单 3000-3051），**全文无 `INSERT INTO system_role` / `system_role_menu`**（grep `system_role` 在该文件零命中）。对比：`sql/mysql/foray_schedule_menu.sql:49` 建角色 2400 + `:59` 授权；`sql/mysql/foray_procurement.sql:186` 建角色 25700 + `:194` 授权。
- **影响**：按脚本初始化后，`foray:attendance:*` 全部权限点没有任何角色持有，管理员以外角色一律 403——考勤模块「装得上、用不了」，需人工在「角色管理」里逐条勾选 17 个权限点。
- **修复方向**：补「考勤维护员」角色种子 + 菜单授权（与 2400/25700 同构，`NOT EXISTS` 幂等写法）。

#### G-A9【未实现】schedule 的权限种子不在主建表脚本内
- **证据**：`sql/mysql/foray_schedule.sql:126-127` 自述「本文件不含 system_menu 权限种子（历史缺口），补偿脚本见 sql/mysql/foray_schedule_menu.sql，两文件可分别独立执行」。
- **影响**：按 README 顺序只跑主脚本会得到「无权限」状态；两脚本的依赖顺序写进了注释，没有自动化入口。
- **修复方向**：合并或提供统一 `apply-all.sh`（按 schedule → attendance → procurement 顺序执行）。

#### G-P4【未实现】采购模块无对外 `-api` 接口
- **证据**：`yudao-module-foray-procurement-api/` 只有 `ProcurementProcessCancelEvent.java` + `package-info.java`。
- **影响**：§5「各 `-api` + `-server` 两层」字面成立但不实质；其它模块无法通过 RPC 读采购数据。当前无消费方，属可接受，但需在架构文档中明确。
- **修复方向**：若未来日程需要关联采购单，再补 `ProcurementApplicationApi`。

#### G-X1【实现但未经测试】attendance / schedule 缺权限码与 SQL 的双向护栏测试
- **证据**：`ProcurementPermissionMatrixTest.java:31-58` 有双向断言；attendance 与 schedule 无等价测试。
- **修复方向**：把该测试泛化到三模块（参数化路径即可）。

### 严重度 P3（多租户风险）

#### G-X2【未实现】`@TenantIgnore` 在非管理员角色查询上的语义需确认
- **证据**：`ForaySchedulePermissionConfiguration.java:33-52` 的 `roleCodes` 标了 `@TenantIgnore`；在 `tenant.enable=false` 下无影响，若开启多租户会跨租户读角色。
- **修复方向**：当前单租户可不处理，但应加注释说明前提。

#### G-X3【未实现】attendance 模块缺「应到人员」数据源，周结算覆盖不到零活动人员
- **证据**：`ForayAttendanceWeekServiceImpl.java:274-292` 的 `resolveSettleUserIds` 只从本模块的打卡表与请假表取并集，注释 `:223-224`（原文："从 system 模块拉全员名单是另一条代价很高的 RPC，而且会把从未使用过考勤的人全部算成『0 小时未达标』"）明确拒绝从 system 拉全员；`ForayAttendanceSettleJob.java:94-98` `parseParam` 在 `param` 为空时返回 `lastWeek` + `null`（即自动上周、人员由 `resolveSettleUserIds` 决定）。全模块无任何「从 system 读在职人员」的调用（`grep import cn.iocoder.yudao.module.system` 在 attendance 的 business/service 目录零命中）。
- **影响**：需求 §3 的「出勤要求」在管理语义上是「应到 vs 实到」；当前系统连「应到名单」都不存在，只能表达「有活动的人这一周够不够 30h」。一周完全没打卡没请假的人也**不会出现在 `week/page` 结果里**（与 G-A5 是同一根因的两面：G-A5 说「查不到」，本条说「根本不采」）。
- **修复方向**：引入 `system-api` 的 `AdminUserApi`（或新增 `ForayAttendanceRosterApi`），按部门/角色拉在职用户作为分母；同时把退休名单排除在应到之外（对应 §5.2 的退休态设计）。

- **补强证据（本审计实测）**：`yudao-module-foray-attendance-server/pom.xml:29-32` **虽然声明了 `yudao-module-system-api` 依赖**，但 `grep -rn "import cn.iocoder.yudao.module.system" yudao-module-foray-attendance/ --include=*.java`（排除 target）**零命中**——依赖声明了却一行没用。这说明「从 system 拉全员」不是「技术上做不到」，而是**完全没接**。对比 schedule 模块有 4 处 system-api 使用（`PermissionApi`、`NotifyMessageSendApi` 等），证明本仓库内调用体系 API 是既定惯例。

#### G-X4【半实现】三模块「管理员判定」各写一份，口径不一致
- **证据**：schedule 走 `ForayScheduleAdminChecker.java:38-54`（靠角色码 `SUPER_ADMIN`/`TENANT_ADMIN`）；procurement 走 Controller 传入的 `boolean admin`（`ProcurementApplicationServiceImpl.java:165` 的 `admin ? ... : ...`）；attendance 走权限码 `week:manage` / `punch:manage`（`ForayAttendancePunchController.java:57-61`）。
- **影响**：退休态要求「退休账号只能看本人数据」，需要在这 3 处各改一遍且保证语义一致；任一漏改就会出现「某个模块对退休账号不设防」。
- **修复方向**：抽一个共享的 `ForayAdminChecker`（放 `-api` 或各模块共用的 framework starter），三模块统一调用；退休态在 `ForayAdminChecker` 一处实现「退休账号强制返回非管理员」。

#### G-X5【实现但未经测试】三模块单测全是 Mockito 纯单测，真实 SQL 语义零覆盖
- **证据**：`grep -rln "@SpringBootTest\|BaseDbUnitTest" yudao-module-foray-*/` 在 `src/test` 下零命中；三模块 `src/test/resources` 目录不存在（`find ... -path "*/src/test/resources/*"` 返回空）。所有 Mapper 均用 Mockito 打桩（如 `ForayScheduleReminderJobTest.java` 的 `setUp`）。
- **影响**：`ForayScheduleMapper.java:36-78` 的 EXISTS 子查询、`ForayScheduleReminderMapper.java:69-76` 的 `claim` 条件更新、`ProcurementCodeServiceImpl` 的 `ON DUPLICATE KEY UPDATE current_seq = LAST_INSERT_ID(current_seq + 1)` 这类**真实 SQL 语义完全未被测试覆盖**——而它们恰好是「不越权」「不重复发提醒」「编号零跳号」三条硬约束的落点。用户实测已覆盖了编号与幂等两条，越权与提醒抢占仍只有静态证据。
- **修复方向**：至少为三个 Mapper 各补一个 `BaseDbUnitTest`（H2 / MySQL 容器），覆盖 `selectPageByVisible`、`claim`、`incrementAndGet`。

#### G-X6【实现但未经测试】全仓测试绿灯是过期证据：17 个 main 源码在最后一次测试后又被改过
- **证据**：`yudao-module-foray-*/.../target/surefire-reports/TEST-*.xml` 的时间戳为 **2026-12-02 05:42–05:43**，内容显示 schedule 102 / attendance 76 / procurement 95 共 **273 个测试，`failures=0` `errors=0`**。但 `find .../src/main/java -name "*.java" -newermt "2026-12-02 05:43"` 返回 **17 个文件**，覆盖三个模块：
  - attendance（2）：`ForayAttendanceWeeklySummaryMapper.java`、`ForayAttendanceWeekServiceImpl.java`（改动于 10:51）
  - procurement（7）：`ProcurementCodeSeqMapper.java`、`ProcurementItemDO.java`、`ProcurementApplicationDO.java`、`ProcurementInvoiceDO.java`、`ProcurementCodeSeqDO.java`、`ProcurementApplicationService.java`、`ProcurementApplicationServiceImpl.java`、`ProcurementBpmGateway.java`
  - schedule（7）：`ForayScheduleReminderMapper.java`、`ForayScheduleParticipantMapper.java`、`ForayScheduleMapper.java`、`ForayScheduleReminderDO.java`、`ForayScheduleParticipantDO.java`、`ForayScheduleDO.java`、`ForayScheduleServiceImpl.java`
- **影响**：被改的恰好是 §7 多条结论所依赖的核心类（周结算、编号取号、BPM 网关、日程权限查询）。因此「273 个测试全绿」**不能作为当前工作区代码的正确性证据**，只能说明「05:43 那个版本是绿的」。这也是本文所有「已实现且有测试」判定为何只算「有测试」、不算「已验证」的原因。
- **修复方向**：合并前重跑一次全量测试并刷新报告；把「测试报告时间戳早于源码修改时间」做成 CI 明确失败的检查项。

---

## 8. 无法确认的事项

以下项**没有足够证据**下结论，列出原因与建议的取证方式：

| # | 事项 | 无法确认的原因 | 建议取证 |
| --- | --- | --- | --- |
| U1 | 两个 XXL-Job handler 是否在调度中心已注册 | 审计只读代码，未访问 xxl-job-admin；`xxl.job.enabled` 默认 false，但部署时可被 `FORAY_XXL_JOB_ENABLED` 覆盖，且 NAS 部署清单（三容器）不含 admin | `docker exec foray-server env \| grep XXL`；或查 xxl-job-admin 的 `xxl_job_info` 表 |
| U2 | 提醒通知模板 `foray_schedule_reminder` 是否存在 | 依赖 infra 的 `notify_template` 表数据，SQL 脚本中无该模板种子 | 查库 `SELECT code FROM infra_notify_template WHERE code='foray_schedule_reminder'` |
| U3 | 短信登录 / 扫码登录链路是否可用 | `AuthController.java:132-215` 端点存在，但短信服务商、扫码登录配置未在代码中体现 | 查 `application-*.yaml` 的 `yudao.security` 与 infra 短信账号配置 |
| U4 | ~~采购 `closeApplication` 的 `reason` 是否落库~~ **已确认**：不落库，见 G-P1 | — | — |
| U5 | 单测是否 **当前** 全部通过 | **仓库里有一份历史证据**：`target/surefire-reports/` 显示 schedule 102 / attendance 76 / procurement 95 = **273 个测试，0 failures，0 errors**。但这批报告生成于 2026-12-02 **05:42–05:43**，而三个模块有 **17 个 main 源码文件**在其后被修改（最早的一份是 `ForayAttendanceWeekServiceImpl.java`，时间戳 10:51），因此**这份绿灯不代表当前工作区代码**。审计本身未执行 `mvn test`。 | `./mvnw -pl yudao-module-foray-schedule-server,yudao-module-foray-attendance-server,yudao-module-foray-procurement-server test` 重跑 |
| U6 | 前端是否能消费这些接口 | 仓库内未审计前端代码（不在本次范围） | 另起前端审计 |
| U7 | ~~`auth/register` 是否被显式关闭~~ **已确认，不再是未知项**：`@PermitAll` 经 `YudaoWebSecurityConfigurerAdapter.java:125-141,168-169` 确为免登录放行；`AdminAuthServiceImpl.java:298-307` 无邀请码/审批；`application-nas.yaml:46-47` 已关闭验证码 → 当前 NAS 配置下可匿名建号并直接拿到 token。**详见 §7 G-N6** | — | 若要彻底确认，实测 `POST /admin-api/system/auth/register`（会真的建出一个号，需在测试环境做并事后清理） |
| U8 | OAuth2 client 若 `secret` 为空，`check-token` 是否还能拦住伪造调用 | `OAuth2ClientServiceImpl.java:133` 的校验条件是 `StrUtil.isNotEmpty(clientSecret) && ObjectUtil.notEqual(client.getSecret(), clientSecret)`——**入参 secret 为空时整条校验被短路**；实际风险取决于库里 3 个内置 client（default / 社交 / 测试）的 secret 是否都非空 | 查库 `SELECT client_id, LENGTH(secret) FROM system_oauth2_client`；或实测 `curl -X POST .../check-token -d 'client_id=default&client_secret=&token=<任意>'` 观察是否返回 code=0 |

---

## 附录 A：审计证据速查

| 断言 | 位置 |
| --- | --- |
| 采购金额不接受客户端传入 | `ProcurementItemSaveVO.java` 类注释；`ProcurementContractTest.java:59`；`ProcurementApplicationServiceImpl.java:73,81-82,193-198` |
| 考勤严格大于 30h | `ForayAttendanceCalculator.java:51,388`；`ForayAttendanceCalculatorTest.java:55` |
| 日程主表无 notify 字段 | `sql/mysql/foray_schedule.sql:31-59`；`ForayScheduleCreateReqVO.java:25-27` |
| 提醒外挂 XXL-Job | `ForayScheduleReminderJob.java:84-85`；`application-nas.yaml:58-61` |
| 周结算周一起 | `ForayAttendanceWeekServiceImpl` + 用户实测 weekStart=2026-11-30 |
| 采购编号单调 | `ProcurementCodeServiceImpl` + `uk_code_seq_season_abbr`（`foray_procurement.sql:125-130`）+ 用户实测 0001~0008 |
| 退休态零实现 | `CommonStatusEnum.java:19-20`；全仓 grep 零命中 |
| check-token 无 active | `OAuth2OpenCheckTokenRespVO.java:15-40` |
| user_type 硬编码 | `OAuth2OpenConvert.java:39` |
| 数据权限只两张表 | `DataPermissionConfiguration.java:19-25` |
| 日程越权端点（缺 canRead） | `ForayScheduleController.java:167-173` 与反例 `:154-164` |
| 采购关闭丢 reason | `ProcurementApplicationServiceImpl.java:266-273`；DDL 列 `foray_procurement.sql:41` |
| 考勤无角色种子 | `foray_attendance.sql:254-278`（整个文件只有一条菜单 INSERT，无 `system_role`） |
| 采购菜单重跑不幂等 | `foray_procurement.sql:139-176` |
| XXL-Job 默认关 | `application-nas.yaml:58-61` `FORAY_XXL_JOB_ENABLED:false` |
| RPC 头可伪造（自述） | `ExternalLoginUserHeaderStripFilter.java:41-45` |
| check-token 空 secret 短路 | `OAuth2ClientServiceImpl.java:133` |
| 需求文档自相矛盾 | `docs/dev/demand/backend.md:13` vs `:29-31,:37` |
| G-X5 | 三模块 `src/test` 无 `@SpringBootTest`/`BaseDbUnitTest`（grep 零命中），无 `src/test/resources` | — |
| G-X6 | `target/surefire-reports/` 时间戳 2026-12-02 05:42–05:43；17 个 main 源码在其后修改（如 `ForayAttendanceWeekServiceImpl.java` 改于 10:51） | — |

---

## 附录 B：本次审计未做的事（为避免误解）

1. **未执行任何 git 命令**，未查看 diff、未确认文件是否已被他人修改。
2. **未编译、未运行测试**（`mvn` / `mvnw` 均未调用），因此「测试是否存在」按方法名与断言统计，不代表「测试能过」。
3. **未启动服务、未调用任何 HTTP 接口**；运行时结论全部来自用户已实测事实。
4. **未修改任何 .java / .sql / 配置 / 文档**，本次仅新建了本文件。
5. **未审计前端代码**（本仓库内未见前端工程）。
---

## 附录 C：退休态旁路分析（补 §5.2 未覆盖的一点）

只做「过滤器拦写方法」的思路存在**三个绕过点**，任一都会让只读约束失效：

| # | 绕过点 | 证据 | 影响 |
| --- | --- | --- | --- |
| B1 | `login-user` 请求头无签名、无状态校验 | `TokenAuthenticationFilter.java:50-56`：先尝试 `buildLoginUserByHeader(request)`，该分支**不过任何 status 校验**；`ExternalLoginUserHeaderStripFilter` 只在非 RPC 路径剥离 | 退休账号（或任何攻击者）带自造头即可绕过 Filter 的身份识别 |
| B2 | `/rpc-api/**` 本身无鉴权 | `ExternalLoginUserHeaderStripFilter.java:41-45` 注释自述「攻击者直接请求该前缀并自带 `login-user` 仍可伪造身份」（= §7 G-A1） | 退休态若只挂在 `/admin-api` 的 Filter 上，RPC 面完全不设防 |
| B3 | 「只读」若只拦非 GET 方法，则**读范围从未收窄** | 退休态的两个约束：「只读」+「仅本人数据」；Filter 只能实现前者 | 后者必须落到数据层，即 §5.4 的数据权限，而那正是缺口所在 |

**由此得出的实现顺序建议**（比「先写 Filter」更稳）：

1. 先补数据权限规则（`foray_schedule.creator`、考勤三表 `user_id`、`foray_procurement_application.start_user_id`），让「本人」维度在框架层存在；
2. 再定退休态存储（独立表 `foray_user_lifecycle`，**不要**动 `CommonStatusEnum`）；
3. 最后写 Filter 做写拦截，并在 Filter 里**同时**处理 B1 / B2（对退休账号直接剥离 `login-user` 头、对 `/rpc-api` 也生效）；
4. 补一条「退休账号登录后遍历全部 GET 端点」的端到端回归用例——否则 3 做完也无法证明约束成立。

**另需注意**：`OAuth2ClientServiceImpl.java:133` 的 secret 校验条件是 `StrUtil.isNotEmpty(clientSecret) && ObjectUtil.notEqual(...)`，意味着**入参 secret 为空时整条校验被短路**。`system_oauth2_client` 的初始数据不在本仓库 `sql/mysql/`（仅出现在 `yudao-module-system/yudao-module-system-server/src/test/resources/sql/create_tables.sql:420` 的建表语句），无法确认内置 client 是否都配了 secret —— 列入 §8 U8。

---

## 附录 D：关于「申请里说的两个越权拦截点」的直接回答

审计任务里提到「已知响应无 active 字段、所有失败都返回 HTTP 200、`user_type` 硬编码为 admin」以及「`DataPermissionConfiguration` 只注册了 `AdminUserDO` 和 `DeptDO`」。逐条核对的**精确结论**如下，避免被当成「大致如此」：

| 说法 | 是否成立 | 精确表述 |
| --- | --- | --- |
| check-token 响应无 `active` | **成立** | `OAuth2OpenCheckTokenRespVO.java` 的字段集里没有 `active`，也没有任何等价布尔位；周边只能靠外层 `code == 0` 推断 |
| 所有失败都返回 HTTP 200 | **成立，且影响被低估** | `OAuth2TokenServiceImpl.java:128-137` 抛 `ServiceException` → 全局处理器转 `CommonResult`；**HTTP 层是 200**。这意味着用 Spring 的 `RestTemplate`/`WebClient` 加 OAuth2 标准 `CheckToken` 反序列化的周边，会把「无效令牌」解析成一个字段全空的成功响应 |
| `user_type` 硬编码 admin | **成立** | `OAuth2OpenConvert.java:39` 无条件 `setUserType(UserTypeEnum.ADMIN.getValue())`，与 token 实际主体类型无关 |
| 数据权限只注册两张表 | **成立，但表述需更准** | 注册的是 **3 条规则、2 个 DO**：`addDeptColumn(AdminUserDO)` / `addUserColumn(AdminUserDO,"id")` / `addDeptColumn(DeptDO,"id")`；foray 表 0 条 |

**额外一条，原任务未提但更关键的**：即使把上面四条全修好，周边应用**仍然拿不到「退休」这个信息**——check-token 的响应结构里没有任何生命周期字段。也就是说，§4 的「周边走 check-token 验票」和「退休账号只读」这两条需求，在当前契约下**无法同时成立**：验票能证明「这是个有效账号」，但证明不了「这个账号已退休、应受只读约束」。这是需求层面的隐含冲突，需要在 §4 里补一句「验票响应须包含生命周期状态」，或明确「退休约束只在 OA 内部生效、周边自行维护白名单」。

**关于 B1（`login-user` 头）的一个精确更正**：`ExternalLoginUserHeaderStripFilter` 是**白名单语义而非黑名单**——`StrUtils.removeLineContains(content, sequence)`（`yudao-common/.../util/string/StrUtils.java:73-82`）的语义是「删除包含指定串的行」，Filter 用它对 `RPC_ONLY_HEADERS = {"login-user", "data-permission-enable"}` 逐项剥离；`StrUtil.isEmpty(sequence)` 时**原样返回**，即空串不会删掉任何内容。因此**不要**指望用空串去「删全表」，也不要假设它能删掉除 `login-user` 之外的其它身份头。
