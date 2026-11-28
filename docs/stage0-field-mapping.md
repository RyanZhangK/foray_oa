# 阶段 0 · 字段级对照表（旧飞书 Base → 新 MySQL 8）

> 对应 [plan.md](../plan.md) 第 5 节阶段 0 的出口条件：「对照表逐字段评审通过」。
> 本文只做字段映射与迁移口径，不含任何实现代码；阶段 1 起才落表结构与业务模块。

## 0. 口径与来源

| 项 | 取值 |
| --- | --- |
| 旧系统事实来源 | `~/Projects/foray_web`：`app/portal/normalize.py`（各表语义键与质量规则）、`config/feishu.example.json`（语义键 → 飞书列名/类型）、`app/portal/attendance.py`（考勤周与达标）、`docs/procurement-detail.md`（采购明细口径）、`docs/feishu-formal-base-guide.md`（正式 Base 结构） |
| 新库 | MySQL 8.0 + yudao-cloud 原生（InnoDB、utf8mb4、`id` 为 `bigint` 自增或雪花） |
| 命名 | 新表 snake_case 且带模块前缀 `foray_`；yudao 原生表沿用其既有命名（`system_users`、`system_dept` 等） |
| 公共列 | 所有业务表带 yudao 审计列：`creator`、`create_time`、`updater`、`update_time`、`deleted`（bit(1)，逻辑删除）、`tenant_id`；考勤类表额外带 `version` 做乐观锁 |
| 形态硬约束 | **模块化单体**，不拆微服务（plan.md 第 3.1 / 8 节）。所有 `foray_*` 表与 yudao 业务表同库同 schema，跨模块查询只走 service 接口 |
| 时间精度硬约束 | 「纯日期」不得虚构小时精度（plan.md 第 1.2 / 2 / 6.1 节）。旧系统用 `*_precision` 枚举显式标注，新库沿用 `DATE` 与 `DATETIME` 两种列型区分，**不做日期补零到 00:00** |

### 0.1 旧值形状 → 新列型的通用换算（来自 `normalize.py` 顶部契约）

| 旧飞书值形状 | 含义 | 新库写法 |
| --- | --- | --- |
| 字符串 | 文本 / 公式文本 `[{text,type}]` 归一后 | `varchar(n)` 或 `text` |
| 数字为字符串（如 `"0"`） | 数字列实测返回字符串 | `decimal(p,s)` 或 `int`，迁移脚本 `_num()` 强转；非法值 → `NULL` 并进确认清单 |
| 毫秒时间戳 | 日期列 | 依 `*_precision` 落 `date` 或 `datetime(3)` |
| 单选 = 选项名字符串 | 枚举 | `varchar` + 字典表或 `tinyint` 映射；见各表 |
| 多选 = 字符串数组 | 多值枚举 | 关联子表（优先）或 `json` 数组（仅展示型） |
| 人员 = `[{id,name}]` | 飞书用户 | `[user_id]` 子表关联 `system_users.id` |
| 关联 = `[{table_id, record_ids}]` | 跨表引用 | `bigint` 外键 + `[legacy_id_map]` 追溯 |
| 附件 = `[{name,url,file_token}]` | 文件 | `infra_file` 的 `id` 引用（见 3.9） |

> 迁移前的统一清洗：`_invalid=True` 的旧记录不丢，一律落库但打 `data_issue` 标记，进人工确认清单（见 [stage0-id-mapping.md](stage0-id-mapping.md) 第 4 节）。

---

## 1. 分组与成员

### 1.1 组别字典（`GROUPS`）→ `system_dept`

`normalize.py` 的 `GROUPS = ["机械", "硬件", "电控", "算法", "运营"]`，五个小组直接落成五个部门。

| 旧值 | 新表.列 | 说明 |
| --- | --- | --- |
| 机械 | `system_dept.name = '机械组'` | 加「组」后缀统一展示，`parent_id = 战队根部门` |
| 硬件 / 电控 / 算法 / 运营 | 同上 | 同上 |
| （无） | `system_dept.leader_user_id` | 由花名册 `leaders` 回填，见 2.6 |
| （无） | `{schema}.foray_cfg_group` | 如确有需要可用配置表补排序号 `sort` |

### 1.2 花名册 → `system_users` + `system_dept` 成员关系

旧表 `roster`（`normalize.py::roster()`：`duty`、`group`、`leaders`、`members`）。

| 旧列名 | 旧类型 | 新表.列 | MySQL 8 类型 | 必填 | 默认值 | 迁移备注 |
| --- | --- | --- | --- | --- | --- | --- |
| `duty`（职责名称） | 文本 | `system_dept.name` | varchar(30) | 否 | 取 `group` 值 | 空则退化为组别名（旧逻辑同） |
| `group`（组别） | 单选 | `system_dept.name` / `system_user_org` | varchar(30) / bigint | 是 | — | 无组别的行跳过（旧逻辑同） |
| `leaders`（组长） | 人员（多选） | `system_dept.leader_user_id` + `system_user_role` | bigint 对 | 是 | — | 多人组长时取首位为部门负责人，其余授 `leader` 角色；旧系统「open_id 出现在 leaders 即为组长」语义保留 |
| `members`（组员） | 人员（多选） | `system_user_org.user_id` | bigint | 是 | — | 组员集合用于按组过滤视图 |

> 旧系统人员以飞书 `open_id` 为主键（`accounts.py` 以 `open_id` 索引账号）。新系统以 `system_users.id` 为主键，`open_id` 存为 `system_users.feishu_open_id`（unique）。双键匹配规则见 id 映射文档。

---

## 2. 业务表（plan.md 1.1 节的 8 张旧表）

### 2.1 projects → `foray_project`

来源 `normalize.py::projects()`。

| 旧列名 | 旧类型 | 新表.列 | MySQL 8 类型 | 必填 | 默认值 | 迁移备注 |
| --- | --- | --- | --- | --- | --- | --- |
| `record_id` | 文本 | `foray_project.id` | bigint | 是 | 自增 | 原值写 `foray_legacy_id_map` |
| `name`（项目名称） | 文本 | `foray_project.name` | varchar(100) | 是 | — | 空名迁移为 `(未命名)` 并进确认清单 |
| `description`（项目说明） | 多行文本 | `foray_project.description` | text | 否 | NULL | — |
| `owner_group`（主责组） | 单选 五组 | `foray_project.owner_dept_id` | bigint | 是 | — | 未知值 → 进确认清单，不静默丢弃 |
| `collab_groups`（协作组） | 多选 五组 | `foray_project_collab.dept_id` | bigint 子表 | 否 | 空 | 子表 `(project_id, dept_id)` 唯一 |
| `owners`（负责人） | 人员 多选 | `foray_project_owner.user_id` | bigint 子表 | 否 | 空 | 子表 `(project_id, user_id)` 唯一 |
| `plan_start`（计划开始） | 日期 | `foray_project.plan_start` | date | 否 | NULL | **纯日期**，不补时刻 |
| `plan_end`（计划结束） | 日期 | `foray_project.plan_end` | date | 否 | NULL | 同上；旧校验「结束早于开始」迁移后作为 `data_issue` 保留 |
| `status`（项目状态） | 单选 四态 | `foray_project.status` | varchar(16) | 是 | `筹备中` | 筹备中/进行中/已结束/已归档 |

### 2.2 tasks → `foray_task`

来源 `normalize.py::tasks()`。**事项是核心表，状态机与验收流必须逐条保住。**

| 旧列名 | 旧类型 | 新表.列 | MySQL 8 类型 | 必填 | 默认值 | 迁移备注 |
| --- | --- | --- | --- | --- | --- | --- |
| `record_id` | 文本 | `foray_task.id` | bigint | 是 | 自增 | 原值写 `foray_legacy_id_map` |
| `name`（事项名称） | 文本 | `foray_task.name` | varchar(200) | 是 | — | — |
| `project`（所属项目） | 关联→projects | `foray_task.project_id` | bigint | 否 | NULL | 多值关联取 id 最小者作「主项目」（旧 `_link_id` 同口径），**全部**原值另存 `foray_task_extra_project`（含主项目本身），见 2.2.4 |
| `owner_group`（主责组） | 单选/多选 | `foray_task.owner_dept_id` | bigint | 是 | — | 多选时首位为主责组，其余并入协作组（旧逻辑同） |
| `collab_groups`（协作组） | 多选 | `foray_task_collab.dept_id` | bigint 子表 | 否 | 空 | — |
| `owners`（负责人） | 人员 多选 | `foray_task_owner.user_id` | bigint 子表 | 否 | 空 | **允许为空**，缺负责人进数据质量页 |
| `priority`（P等级） | 单选 | `foray_task.priority` | varchar(2) | 是 | `P2` | P0/P1/P2/P3；未知值进确认清单 |
| `status`（执行状态） | 单选 | `foray_task.exec_status` | tinyint | 是 | 0=未开始 | 0 未开始 / 1 进行中 / 2 受阻 / 3 已完成 / 4 已取消（旧口径见 2.2.1） |
| `accept`（验收结论） | 单选 | `foray_task.accept_result` | tinyint | 否 | NULL | 1 通过 / 2 退回修改 / 3 取消；**只有通过才算完成** |
| `start_time`（开始时间） | 日期 | `foray_task.start_time` | datetime(3) | 否 | NULL | — |
| `due_time`（截止时间） | 日期 | `foray_task.due_time` | datetime(3) 或 date | 否 | NULL | 由 `due_precision` 决定列型 |
| `due_precision`（截止时间精度） | 单选 | `foray_task.due_precision` | tinyint | 是 | 2=精确时刻 | 1=仅日期 → 落 `date`；2=精确时刻 → 落 `datetime(3)` |
| `submit_time`（提交验收时间） | 日期 | `foray_task.submit_time` | datetime(3) | 否 | NULL | 对应 BPM 流程发起时间 |
| `done_time`（完成时间） | 日期 | `foray_task.done_time` | datetime(3) | 否 | NULL | 验收通过时写；不得早于 `submit_time` |
| `description`（事项说明） | 多行文本 | `foray_task.description` | text | 否 | NULL | — |
| `blocker_note`（阻塞说明） | 多行文本 | `foray_task.blocker_note` | text | 否 | NULL | 仅 `exec_status=2` 时有意义 |

#### 2.2.1 状态与验收的推导（旧系统显式逻辑，必须保留）

旧 `tasks()` 把「待验收 + 验收结论」推导成终态：`通过 → 已完成`、`取消 → 已取消`、`未验收/退回修改 → 进行中`；其余按枚举。新库不以公式字段承载这一推导，改为：

- `exec_status` 存执行状态（不含「已完成」的中间态，「待验收」落 `exec_status=1` + `submit_time` 非空 + `accept_result IS NULL`）；
- `final_status` 为**生成列**（`STORED`）或视图列：

```sql
ALTER TABLE foray_task ADD COLUMN final_status TINYINT
  GENERATED ALWAYS AS (
    CASE WHEN accept_result = 1 THEN 3
         WHEN accept_result = 3 THEN 4
         ELSE exec_status END
  ) STORED;
```

- 达标判定与「完成」判定分离：**完成只看 `accept_result = 1`**，不看 `exec_status=3`（旧系统注释同：完成度不能代替验收结论）。

#### 2.2.2 逾期与临期判定（72h）

旧口径来自 `app/portal/compute.py`：`DUE_SOON_HOURS = 72`，配 `due_boundary()` 做**排他**边界——纯日期取「截止日次日 00:00（Asia/Shanghai）」，精确时刻取时间戳本身。因此 **72h 判定对两种精度都成立**（纯日期事项也一样进临期），新库不能只对 `due_precision = 2` 生效。

新库把边界做成服务层函数 `due_boundary(task)`，SQL 查询里用等价的边界表达式（下例为纯日期 + 精确时刻的统一投影）：

```sql
-- 统一截止边界：纯日期 → 次日 00:00（会话时区 Asia/Shanghai）；精确时刻 → 本身
CASE WHEN due_precision = 1
     THEN TIMESTAMP(DATE_ADD(due_time, INTERVAL 1 DAY))          -- 纯日期落 date 列
     ELSE due_time END                                            -- 精确时刻落 datetime(3)
```

- **逾期**：`final_status IN (0,1,2)` 且 `NOW() >= 边界`；
- **临期**：`final_status IN (0,1,2)` 且 `NOW() < 边界` 且 `边界 - NOW() <= INTERVAL 72 HOUR`；
- 两判定都必须先排除「已完成 / 已取消」（旧系统曾对已完成事项无条件显示逾期，见 `is_overdue()` 注释）。

精度约束不变：纯日期的边界是**次日 00:00**，**不虚构小时**（plan.md 第 2 节「日期精度」）。

#### 2.2.3 验收流（BPM）

| 旧做法 | 新做法 |
| --- | --- |
| 管理员手工把状态改成「待验收」、填写验收结论 | `foray_task` 发起 `bpm_process_instance`（流程 key `foray_task_accept`），审批人为该组组长；通过时回调写 `accept_result=1` + `done_time`，退回写 `accept_result=2` |
| 无操作记录 | BPM 任务历史天然留痕；另留 `foray_task_accept_log`（task_id、结论、意见、操作人、时间）便于页面直读 |

#### 2.2.4 多项目关联与项目完成率

旧 `tasks()` 同时产出 `project_id`（`_link_id` 取首个）与 `project_ids`（全部关联 id）。`compute.py::valid_tasks_for_project()` 按 **`project_ids` 集合**判断事项是否属于某项目——只看单值 `project_id` 会把「1/2 完成」算成「1/1」（审计 P2-7）。新库必须保住这条：

- `foray_task.project_id` 只作主项目展示；
- `foray_task_extra_project(task_id, project_id)` 存**全部**关联（含主项目），唯一键 `(task_id, project_id)`；
- 项目完成率口径：`有效事项 = 状态 ≠ 已取消 且 质量正常 且 project_id ∈ (project_id, extra_projects)`；`done = accept_result = 1` 的数量；
- 百分比用**整数四舍五入**（旧实现 `(done*200 + n)//(2*n)`，规避 Python `round()` 的银行家舍入），零分母返回「暂无事项」而不是 0%。

### 2.3 milestones → `foray_milestone`

来源 `normalize.py::milestones()`。

| 旧列名 | 旧类型 | 新表.列 | MySQL 8 类型 | 必填 | 默认值 | 迁移备注 |
| --- | --- | --- | --- | --- | --- | --- |
| `record_id` | 文本 | `foray_milestone.id` | bigint | 是 | 自增 | — |
| `name`（节点名称） | 文本 | `foray_milestone.name` | varchar(200) | 是 | — | — |
| `kind`（节点类型） | 单选 | `foray_milestone.kind` | varchar(16) | 否 | `关键检查` | 比赛 / 关键检查 |
| `target_time`（目标日期时间） | 日期 | `foray_milestone.target_time` | datetime(3) 或 date | 是 | — | 由 `time_precision` 决定列型；旧校验「缺目标时间」记异常 |
| `time_precision`（时间精度） | 单选 | `foray_milestone.time_precision` | tinyint | 是 | 2=精确时刻 | 与事项 `due_precision` 同口径 |
| `project`（所属项目） | 关联→projects | `foray_milestone.project_id` | bigint | 否 | NULL | — |
| `visibility`（展示状态） | 单选 | `foray_milestone.visibility` | tinyint | 是 | 1=展示 | 1 展示 / 2 隐藏 / 3 已取消 |
| `description`（节点说明） | 多行文本 | `foray_milestone.description` | text | 否 | NULL | — |

### 2.4 schedule → `foray_schedule`

来源 `normalize.py::schedule()`。

| 旧列名 | 旧类型 | 新表.列 | MySQL 8 类型 | 必填 | 默认值 | 迁移备注 |
| --- | --- | --- | --- | --- | --- | --- |
| `record_id` | 文本 | `foray_schedule.id` | bigint | 是 | 自增 | — |
| `name`（日程名称） | 文本 | `foray_schedule.name` | varchar(200) | 是 | — | — |
| `start_time`（开始时间） | 日期 | `foray_schedule.start_time` | datetime(3) | 是 | — | 旧校验「缺开始时间」记异常 |
| `end_time`（结束时间） | 日期 | `foray_schedule.end_time` | datetime(3) | 否 | NULL | 旧校验「结束早于开始」记异常 |
| `all_day`（全天） | 复选框 | `foray_schedule.all_day` | bit(1) | 是 | b'0' | 全天时为真时不显示时刻 |
| `kind`（活动类型） | 单选 | `foray_schedule.kind` | varchar(16) | 否 | `其他` | 例会/联调/测试/训练/检查/比赛/运营活动/其他（新数据源为超集） |
| `groups`（相关组） | 多选 | `foray_schedule_group.dept_id` | bigint 子表 | 否 | 空 | — |
| `participants`（参与人） | 人员 多选 | `foray_schedule_participant.user_id` | bigint 子表 | 否 | 空 | — |
| `location`（地点） | 文本 | `foray_schedule.location` | varchar(200) | 否 | NULL | — |
| `project`（所属项目） | 关联→projects | `foray_schedule.project_id` | bigint | 否 | NULL | — |
| `description`（日程说明） | 多行文本 | `foray_schedule.description` | text | 否 | NULL | — |
| `status`（状态） | 单选 | `foray_schedule.status` | tinyint | 是 | 1=正常 | 旧枚举只有「正常 / 已取消」；新数据源的「待进行/进行中/已结束」在源端即归一为「正常」，迁移脚本必须认这三个别名 |

### 2.5 members → `foray_member_stat` + `foray_attendance_week`

来源 `normalize.py::members()`。**这张旧表是「统计结果 + 考勤结算列」的混合体，新库必须拆开**，否则会重演审计 P1-2/P1-3/P1-4 的增量累加错账。

#### 2.5.1 统计口径 → `foray_member_stat`（可按天快照重算，不允许手工写回）

| 旧列名 | 旧类型 | 新表.列 | MySQL 8 类型 | 必填 | 默认值 | 迁移备注 |
| --- | --- | --- | --- | --- | --- | --- |
| `member`（成员） | 人员 | `foray_member_stat.user_id` | bigint | 是 | — | 唯一键 `(user_id, stat_date)` |
| `valid_tasks` | 数字 | `valid_tasks` | int | 是 | 0 | 由事项表实时聚合，不迁移旧值 |
| `done_tasks` | 数字 | `done_tasks` | int | 是 | 0 | 同上，口径 = `accept_result=1` |
| `due_tasks` | 数字 | `due_tasks` | int | 是 | 0 | — |
| `on_time_tasks` | 数字 | `on_time_tasks` | int | 是 | 0 | — |
| `overdue_tasks` | 数字 | `overdue_tasks` | int | 是 | 0 | — |
| `missing_delivery` | 数字 | `missing_delivery` | int | 是 | 0 | 旧名「交付时间待补数」 |
| `tasks_without_due` | 数字 | `tasks_without_due` | int | 是 | 0 | — |
| `completion_rate` / `on_time_rate` | 公式 | 不落列，视图计算 | — | — | — | 公式语义移入服务层，避免两套口径 |
| `summary_note` | 公式文本 | 不落列，服务层生成 | — | — | — | — |

#### 2.5.2 考勤结算 → `foray_attendance_week`（主体）+ `foray_attendance_session`（明细）

| 旧列名 | 旧类型 | 新表.列 | MySQL 8 类型 | 必填 | 默认值 | 迁移备注 |
| --- | --- | --- | --- | --- | --- | --- |
| `open_id` / `member` | 人员 | `foray_attendance_week.user_id` | bigint | 是 | — | 唯一键 `(user_id, week_start)`，幂等 Job 的兜底 |
| `last_check_in`（最近签到） | 日期 | `foray_attendance_session.check_in_at` | datetime(3) | 是 | — | 明细表，每次签到一行 |
| `last_check_out`（最近签退） | 日期 | `foray_attendance_session.check_out_at` | datetime(3) | 否 | NULL | 未闭合为 NULL；每人至多一条未闭合（唯一部分索引由服务层 `state='open'` 约束实现） |
| `work_hours`（有效时长） | 数字 | `foray_attendance_week.hours` | decimal(10,4) | 是 | 0 | **绝对值写入**，不累加 |
| `attendance_anomalies`（异常考勤数） | 数字 | `foray_attendance_week.anomaly_count` | int | 是 | 0 | — |
| `week_base`（周初时长） | 数字 | `foray_attendance_week.week_base` | decimal(10,4) | 是 | 0 | 周初快照 |
| `week_key`（结算周） | 文本 | `foray_attendance_week.week_start` | date | 是 | — | 存周一日期（Asia/Shanghai 00:00 起） |
| `last_week_hours`（上周时长） | 数字 | `foray_attendance_week.last_week_hours` | decimal(10,4) | 是 | 0 | 结算后写入 |
| `week_hours`（本周时长） | 公式 | `hours - week_base`（服务层） | — | — | — | 生成列为 `hours - week_base` 亦可 |
| `week_ok` / `last_week_ok`（本期/上期达标） | 公式 | `foray_attendance_week.ok` / `last_week_ok` | bit(1) | 是 | b'0' | 判定 **`> 30h`**，恰好 30h 不算（见 2.5.3） |
| `leave_week`（请假周） | 文本 | `foray_attendance_week.on_leave` | bit(1) | 是 | b'0' | 旧系统是组长在页面设置的文本，新库改为结构化布尔 + `leave_reason` |
| `synced_at` / `sync_note` | 日期/文本 | 不迁移 | — | — | — | 同步概念随飞书链路整体消失 |

#### 2.5.3 考勤计算规则（必须逐条落服务层）

| 规则 | 旧实现 | 新实现 |
| --- | --- | --- |
| 一周边界 | 北京时间周一 00:00 → 周日 24:00 | 服务层常量 `ZoneId.of("Asia/Shanghai")`，`week_start = 周一的 LocalDate` |
| 达标阈值 | `round(hours, 4) > 30` | 同式，精度 `HOURS_DIGITS = 4`，单测必须含「恰好 30h 不达标」 |
| 换周结算 | 门户换周时写起点（会渗入未同步工时，P1-4） | 周一 00:05 的 Job **重算**上一周 `hours` 的绝对值，用 `(user_id, week_start)` 唯一键 + `version` CAS 幂等写入 |
| 请假周 | 文本串 | `on_leave=1` 的周不参与达标判定；跨周请假按周拆分 |
| 值日 | 旧 `duty` 表，见 2.7 | 独立表 `foray_duty` |

### 2.6 roster → 已并入 1.2（成员与分组）

旧 `roster` 不单独建业务表：职责、组别、组长、组员全部由 `system_dept` / `system_users` / `system_role` 承载。保留 `foray_legacy_id_map` 中的 `roster` 记录以便追溯。

### 2.7 duty → `foray_duty`

来源 `normalize.py::duty()`：每行「日期」或「星期」二选一 + 值日人员。

| 旧列名 | 旧类型 | 新表.列 | MySQL 8 类型 | 必填 | 默认值 | 迁移备注 |
| --- | --- | --- | --- | --- | --- | --- |
| `record_id` | 文本 | `foray_duty.id` | bigint | 是 | 自增 | — |
| `date`（日期） | 日期 | `foray_duty.duty_date` | date | 否（与星期二选一） | NULL | **纯日期**，不补时刻 |
| `weekday`（星期） | 单选 | `foray_duty.weekday` | tinyint | 否（与日期二选一） | NULL | 1=周一 … 7=周日；旧 `parse_weekday` 兼容「周一 / 一 / mon」多种写法 |
| `people`（值日人员） | 人员/文本 | `foray_duty_person.user_id` | bigint 子表 | 是 | — | 旧数据若是从表格粘贴的纯文本姓名，按 `花名册姓名 + open_id` 双键匹配，失败进确认清单 |

约束（旧逻辑「按日期的行优先」）：`CHECK (duty_date IS NOT NULL OR weekday IS NOT NULL)`；同日多人排班时按 `sort` 排序。

### 2.8 procurement → `foray_procurement` + 附件子表

来源 `normalize.py::procurement()` 与 `docs/procurement-detail.md`。

| 旧列名 | 旧类型 | 新表.列 | MySQL 8 类型 | 必填 | 默认值 | 迁移备注 |
| --- | --- | --- | --- | --- | --- | --- |
| `record_id` | 文本 | `foray_procurement.id` | bigint | 是 | 自增 | — |
| `name`（采购物资名称） | 文本 | `foray_procurement.name` | varchar(200) | 是 | — | — |
| `groups`（申请组别） | 多选 | `foray_procurement_group.dept_id` | bigint 子表 | 否 | 空 | — |
| `link`（购物链接） | 文本 | `foray_procurement.purchase_link` | varchar(500) | 否 | NULL | 关键字 `link` 可能撞 SQL 关键字，避开 |
| `purpose`（用途说明） | 文本 | `foray_procurement.purpose` | varchar(500) | 否 | NULL | — |
| `attachments`（图片补充） | 附件 | `foray_procurement_file.file_id`（`kind=1`） | bigint 子表 | 否 | 空 | 统一文件服务，见 3.1 |
| `invoice_files`（发票文件） | 附件 | `foray_procurement_file.file_id`（`kind=2`） | bigint 子表 | 否 | 空 | 同上；`kind=2` 允许 pdf |
| `leader_approval`（组长批复） | 复选框 | `foray_procurement.leader_approval` | bit(1) | 是 | b'0' | **只有组长可改**（见 3.3） |
| `purchased`（已采购） | 复选框 | `foray_procurement.purchased` | bit(1) | 是 | b'0' | — |
| `invoice_done`（发票已开） | 复选框 | `foray_procurement.invoice_done` | bit(1) | 是 | b'0' | — |
| `season`（赛季） | 单选 | `foray_procurement.season` | varchar(16) | 是 | 当前赛季 | `2026赛季/2027赛季/2028赛季`，允许扩展 |
| `category1`（一级分类） | 单选 | `category1` | varchar(16) | 是 | — | 电机/标准件/加工件/电子元器件/线材接插件/工具耗材/其他 |
| `category2`（二级分类） | 单选 | `category2` | varchar(16) | 否 | NULL | 43 个平铺选项，按一级分类联动过滤 |
| `code`（采购编号） | 文本 | `foray_procurement.code` | varchar(20) | 是 | 服务端生成 | 唯一索引 `uk_code(code)`；`<赛季>-<分类缩写>-<4位流水>` |
| `purchase_date`（采购日期） | 日期 | `foray_procurement.purchase_date` | date | 否 | NULL | **纯日期** |
| `unit_price`（单价） | 数字 | `unit_price` | decimal(12,2) | 否 | NULL | — |
| `quantity`（数量） | 数字 | `quantity` | decimal(12,2) | 否 | 1 | — |
| `total_price`（总价公式） | 公式 | `total_price` | decimal(12,2) | 是 | 计算值 | **服务端计算并落快照**：`unit_price * quantity`，不信任前端 |
| `purchaser`（采购人） | 人员 | `purchaser_user_id` | bigint | 否 | 当前登录人 | — |

#### 2.8.1 采购编号规则

一级分类缩写（`api.py::_PROC_CODE_PREFIX` 实测值）：电机 `DJ`、标准件 `BZJ`、加工件 `JGJ`、电子元器件 `DZ`、线材接插件 `XC`、工具耗材 `GJ`、其他 `QT`（未知分类退化为 `QT`）。

旧实现「读飞书整表取最大号 +1」在并发下会撞号。新实现：

```sql
CREATE TABLE foray_proc_code_seq (
  season    varchar(16) NOT NULL,
  cat_abbr  varchar(4)  NOT NULL,
  next_val  int         NOT NULL DEFAULT 1,
  PRIMARY KEY (season, cat_abbr)
);
```

取号用 `SELECT ... FOR UPDATE` + `UPDATE next_val = next_val + 1` 在同一事务内完成，再拼 `yy-NNNN`；迁移时按旧数据里每个前缀的最大号回填 `next_val`。

#### 2.8.2 采购写权限（旧口径，必须保住）

旧实现：全员可写的列集合 `_MEMBER_PROCUREMENT_FIELDS = {name, groups, link, purpose, purchased, season, category1, category2, code, purchase_date, unit_price, quantity, purchaser, invoice_done}`，`leader_approval` 是唯一受限列；删除仅组长。新实现移到服务层 + 数据权限：

| 动作 | 谁可以 | 落点 |
| --- | --- | --- |
| 新建 / 编辑除「组长批复」外的字段 | 本组组员 + 组长 + 维护者 | `foray_procurement` 权限表达式 |
| 编辑 `leader_approval` | 仅该组组长（走 BPM `foray_procure_approve`） | BPM 审批人 = `system_dept.leader_user_id` |
| 删除记录 | 仅组长 / 维护者 | 软删 `deleted=1` + 附件引用检查 |

---

## 3. 复用 yudao 原生能力（对照 plan.md 3.2）

### 3.1 文件：`infra_file`

旧附件列 `[{name,url,file_token}]` 中 `url` 是飞书临时链接，**不可迁移**。迁移时：

- 有 `file_token` 且能下载的 → 下载到 `infra_file`（`config_id = foray-attachment`），落 `foray_procurement_file(procurement_id, file_id, kind)`；
- 只留 `name` 的 → 落 `foray_procurement_file` 的占位行（`file_id=NULL`、`legacy_name` 保留），在数据质量页提示「附件需重传」；
- 删记录的附件检查：`foray_procurement_file` 存在未删引用时禁止物理删文件。

对应审计 P1-1（旧系统采购附件上传裸名 `SyncError` → `NameError` → 500 + 孤儿附件）：新实现附件上传与业务写入同一事务边界，先校验业务对象存在，再写文件引用；失败回滚并清理已上传文件。

### 3.2 用户 / 部门 / 角色

| 旧概念 | 新表 |
| --- | --- |
| 飞书成员 | `system_users`（`feishu_open_id` unique、`nickname`、`avatar`、`status`） |
| 五个小组 | `system_dept`（见 1.1） |
| 组长 | `system_role`（`code=foray_leader`）+ `system_user_role` + `system_dept.leader_user_id` |
| 维护者 | `system_role`（`code=foray_maintainer`），跨部门只读 + 数据质量页 |
| 普通组员 | `system_role`（`code=foray_member`），部门数据权限 |
| 账号状态 | `system_users.status`（0 正常 / 1 停用），**停用即时踢会话** |

对应审计 P1-9 / P1-10：旧系统 `revoked_after` 写了没人读、被禁用账号可自助复活。新系统用 `system_users.status` + `user_session` 表（`user_id`、`token_hash`、`expire_time`、`revoked_at`）——每次鉴权都查 `status`，停用即写 `revoked_at` 并清理会话，**不依赖登录时的快照值**；登录流程在写新会话前先判断账号是否已停用。

### 3.3 数据权限（部门）

| 组员 | 部门数据权限 `仅本部门及子部门` 绑定 `system_dept` |
| 组长 | 同上 + 审批 BPM 待办 |
| 维护者 | 全部数据 + 数据质量页 |

### 3.4 审计与定时任务

| 旧 | 新 |
| --- | --- |
| 无统一操作日志（审计 P1 多条靠翻代码） | `system_operate_log`（yudao 原生）记录写操作 |
| 门户内部换周逻辑 | `infra_job`（`foray-weekly-settle`，cron `0 5 0 ? * MON`，Asia/Shanghai） |

---

## 4. 全表清单（阶段 1 建表用）

| 模块 | 表 | 来源 | 形态 |
| --- | --- | --- | --- |
| system | `system_users`、`system_dept`、`system_role`、`system_user_role`、`system_user_org`、`system_menu`、`system_operate_log` | yudao 原生 | 复用 |
| infra | `infra_file`、`infra_job`、`infra_config` | yudao 原生 | 复用 |
| bpm | `bpm_process_instance` 等 | yudao 原生 | 复用（验收流、批复流） |
| foray-core | `foray_project`、`foray_project_collab`、`foray_project_owner`、`foray_task`、`foray_task_collab`、`foray_task_owner`、`foray_task_extra_project`、`foray_task_accept_log`、`foray_milestone`、`foray_schedule`、`foray_schedule_group`、`foray_schedule_participant` | 自建 | 新表 |
| foray-attendance | `foray_attendance_week`、`foray_attendance_session`、`foray_duty`、`foray_duty_person`、`foray_member_stat` | 自建 | 新表 |
| foray-procurement | `foray_procurement`、`foray_procurement_group`、`foray_procurement_file`、`foray_proc_code_seq` | 自建 | 新表 |
| 迁移 | `foray_legacy_id_map`、`foray_migration_issue` | 自建 | 迁移期专用，上线 1 个月后归档 |

---

## 5. 数据质量页口径（plan.md 第 2 节）

旧系统质量规则散在 `normalize.py` 各表 `issues` 里。新库统一落 `foray_migration_issue`（迁移期）与实时查询（运行期）：

| 异常 | 判定 |
| --- | --- |
| 缺负责人 | `foray_task` 无 `foray_task_owner` 行且 `final_status NOT IN (3,4)` |
| 缺日期 | `due_time IS NULL` 且 `final_status NOT IN (3,4)` |
| 状态与验收不一致 | `exec_status = 3` 但 `accept_result <> 1`；或 `accept_result = 1` 但 `done_time IS NULL` |
| 结束早于开始 | `plan_end < plan_start`、`end_time < start_time`、`check_out_at < check_in_at` |
| 失效关联 | `project_id` 指向已删项目 |
| 附件待重传 | `foray_procurement_file.file_id IS NULL` |
| 考勤周时长越界 | `0 <= week_hours <= 本周已结算会话之和`（沿用审计 P1-4 修复后的自检口径） |

---

## 6. 与 plan.md 规则的对齐检查表

| plan.md 第 2 节规则 | 本表落点 |
| --- | --- |
| P0/P1/P2/P3 | 2.2 `priority` |
| 五状态 | 2.2 `exec_status` + `final_status` 生成列 |
| 验收通过才算完成 | 2.2.1、2.2.3 |
| 72h 临期（含纯日期，排他边界） | 2.2.2 |
| 纯日期次日 00:00 排他 | 0 节精度约束、2.2.2 `due_boundary`、2.2 `due_precision`、2.7 `duty_date` |
| 甘特只读 / 未排期 | 由 `plan_start/plan_end` 与 `start_time/due_time` 查询得出，不落列 |
| 项目完成率按多项目关联 | 2.2.4 |
| 考勤周 / >30h / 结算 / 请假周 | 2.5.3 |
| 值日两种登记 | 2.7 |
| 采购编号 / 金额 / 权限 / 附件 | 2.8、2.8.1、2.8.2、3.1 |
| 数据质量页 | 第 5 节 |