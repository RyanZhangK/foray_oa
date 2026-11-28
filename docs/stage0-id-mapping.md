# 阶段 0 · id 映射方案（旧飞书 Base → 新 MySQL 8）

> 与 [stage0-field-mapping.md](stage0-field-mapping.md) 配套：字段怎么落表见那份，本文只讲**主键怎么换、旧数据怎么对上新人、迁移怎么校验与回滚**。
> 目标环境：MySQL 8 + yudao-cloud 原生；形态为模块化单体，所有迁移表与业务表同库。

## 1. 三类 id，三套规则

| id 类型 | 旧系统 | 新系统 | 迁移规则 |
| --- | --- | --- | --- |
| **业务记录主键** | 飞书 `record_id`（`rec...` 字符串，跨 Base 唯一但不可读） | `bigint` 主键（雪花 / 自增） | 不保留旧主键，落 `foray_legacy_id_map` 追溯（第 2 节） |
| **人员** | 飞书 `open_id`（`ou_...`）+ 姓名 | `system_users.id` + `feishu_open_id`（unique） | 双键匹配（第 3 节） |
| **组织 / 角色 / 字典** | 无 id，靠中文列值 | `system_dept.id` / `system_role.id` / 字典项 | 中文值 → 固定 code 映射表（第 4 节） |

设计原则：

1. **新系统不沿用飞书字符串主键**。原因：`record_id` 不参与任何 MySQL 索引友好排序、无法与 yudao 的 `bigint` 体系（`system_users.id`、`bpm` 变量、数据权限）对齐；保留原值只做追溯用途。
2. **旧 id 一定可查**。任何一条新记录都能反查它在旧系统的 `table_id + record_id`，运维排查、回滚、比对都靠这张表。
3. **迁移是可重放的**。所有写入按旧 id 幂等（`uk_table_legacy` 唯一键），同一份导出重复跑不会产生重复业务记录，也不会重复扣减任何计数。

---

## 2. `foray_legacy_id_map`：业务记录主键映射

```sql
CREATE TABLE foray_legacy_id_map (
  id            bigint       NOT NULL AUTO_INCREMENT,
  legacy_table  varchar(32)  NOT NULL COMMENT '旧表语义键：projects/tasks/milestones/schedule/roster/procurement/duty',
  legacy_id     varchar(64)  NOT NULL COMMENT '飞书 record_id',
  target_table  varchar(64)  NOT NULL COMMENT '新表名，如 foray_task',
  target_id     bigint       NOT NULL COMMENT '新表主键',
  batch_no      varchar(32)  NOT NULL COMMENT '迁移批次号，便于按批回滚',
  checksum      char(64)     NOT NULL COMMENT '迁移时旧记录规范化值的 sha256，用于漂移检测',
  created_at    datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_table_legacy (legacy_table, legacy_id),
  KEY idx_target (target_table, target_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

- `uk_table_legacy` 是幂等基石：重复导入到已存在的 `(legacy_table, legacy_id)` 时，脚本走 **update 分支**而不是 insert。
- `checksum` 对旧记录规范化后的 JSON 做 sha256；再次导入若 checksum 变化，说明源数据在迁移期间被改过，进冲突清单（第 5 节）而不是静默覆盖。
- `batch_no` 让「整批回滚」成为一条 SQL：`DELETE ... WHERE batch_no = ?`（需先确认这些 `target_id` 在本次迁移后才创建）。
- 迁移完成、稳定 1 个月后归档本表到一个只读 schema（plan.md 阶段 5 收口项）。

### 2.1 关联字段的转换顺序

旧表里的关联（`tasks.project`、`milestones.project`、`schedule.project`）是 `[{table_id, record_ids}]`，必须先建项目、再建事项：

```
1. projects  → foray_project            （记 legacy_id_map）
2. roster    → system_users / system_dept（第 3、4 节）
3. milestones、schedule → 依赖第 1、2 步
4. tasks     → 依赖第 1、2 步（project_id、owner）
5. duty、procurement、members → 依赖第 2 步
```

关联解析失败（目标记录已被删）不跳过，落 `foray_task.project_id = NULL` 并在 `foray_migration_issue` 记 `失效关联`，与原系统 `normalize.py` 的「关联项目已移除」质量规则同口径。

---

## 3. 人员映射：双键匹配

旧系统人员身份的唯一事实是飞书 `open_id`（`app/auth/accounts.py` 以 `open_id` 为索引键），但花名册、值日表、成员统计里混有**粘贴文本姓名**的情况（如值日表从表格导入）。因此匹配按优先级：

| 优先级 | 旧数据形态 | 匹配方式 | 结果 |
| --- | --- | --- | --- |
| 1 | 人员列，有 `open_id` | `system_users.feishu_open_id = open_id` | 直接命中 |
| 2 | 文本姓名，花名册中该姓名唯一 | `system_users.nickname = 姓名`（同租户） | 命中，但记录 `match_way=name_unique` 便于复核 |
| 3 | 文本姓名，花名册中重名 | 不自动匹配 | 进**人工确认清单** |
| 4 | 姓名在花名册中不存在 | 不自动匹配 | 进人工确认清单；不得因一个人不在花名册就删掉整行记录 |

人工确认清单（`foray_migration_issue` 中 `kind='user_unmatched'`）必须由维护者在迁移前逐条处理，处理方式三选一并留痕：

1. 绑定到已有 `system_users.id`；
2. 新建账号（只导入姓名、`status=1` 停用，等本人首次登录飞书/账号绑定后再启用）；
3. 确认该行旧数据为脏数据，标记 `dropped`（**只标记，物理数据留在归档副本**）。

> 迁移期间**不批量启用新账号**。审计 P1-10 的教训：旧系统在 onboarding 里会把被禁用账号无条件写回 `active`；新系统登录流程必须在写会话前判断 `system_users.status`，停用账号不得借登录自愈。

---

## 4. 组织、角色、字典的 code 映射

中文列值是业务语义，不能直接当主键。统一建立固定 code：

### 4.1 组别 → `system_dept`

| 旧值 | `system_dept.name` | 约定 `id`（迁移脚本写入，可被雪花覆盖但需同步 `foray_legacy_id_map`） |
| --- | --- | --- |
| 机械 | 机械组 | 由迁移脚本生成并在 `foray_migration_issue(origin)` 记录 |
| 硬件 | 硬件组 | 同上 |
| 电控 | 电控组 | 同上 |
| 算法 | 算法组 | 同上 |
| 运营 | 运营组 | 同上 |

`system_dept` 唯一键 `uk_dept_name`（同父部门下唯一）。迁移前若目标库已手工建过同名部门，**复用现有 id**，不新建。

### 4.2 角色 → `system_role`

| 旧判定 | `system_role.code` | 权限 |
| --- | --- | --- |
| 会话 `open_id` 出现在花名册某组 `leaders` | `foray_leader` | 本组数据读写 + 验收审批 + 采购批复 |
| 旧「维护者 / 管理员」 | `foray_maintainer` | 全量数据 + 数据质量页 + 迁移收口 |
| 其余在册成员 | `foray_member` | 本组数据读写（组长批复列除外） |

考勤口径随人员归位一起迁移：每人每周边界、`> 30h` 达标、请假周标记（`foray_attendance_week.on_leave`）都以 `system_users.id` 为键重算，**不沿用旧 `members` 表里以姓名文本为键的 请假周 字段**——姓名不是稳定主键，重名或改名都会让周结算错位。

角色按「一人多组」逐个组发：`system_user_role(user_id, role_id, scope_dept_id)`。

### 4.3 枚举字典

| 旧枚举 | 新 code |
| --- | --- |
| 项目状态 筹备中/进行中/已结束/已归档 | 0/1/2/3 |
| 执行状态 未开始/进行中/受阻/已完成/已取消 | 0/1/2/3/4 |
| 验收结论 通过/退回修改/取消 | 1/2/3 |
| P等级 P0~P3 | 直接存字符串（排序稳定且与旧值一致） |
| 节点类型 比赛/关键检查 | `COMPETITION` / `CHECKPOINT` |
| 展示状态 展示/隐藏/已取消 | 1/2/3 |
| 活动类型 8 类 | 存字符串，扩项不改代码 |
| 星期 周一~周日 | 1~7 |

**兼容别名**（旧数据里确实出现过，迁移脚本必须认得）：

- 事项状态 `待验收` → `exec_status=1` 且 `accept_result IS NULL`（不落成独立状态）；
- 日程状态 `待进行 / 进行中 / 已结束` → `status=1`（正常）；
- 值日星期文本 `周一 / 一 / mon / monday` → `1`（复用旧 `parse_weekday` 的兼容写法）；
- 事项主责组为多选时，首位为主责组，其余并入协作组。

---

## 5. 迁移校验口径

迁移脚本必须能回答「旧数据一条不少、一条不脏」：

| 校验项 | 判定 |
| --- | --- |
| 行数守恒 | 对每张旧表：`count(成功映射) + count(dropped) = count(旧导出)` |
| 外键完整 | `foray_task.project_id`、`foray_milestone.project_id` 等非空引用必须存在；否则进 issue |
| 人员全覆盖 | 所有人员列解析结果 ⊆ `system_users.id`；未命中数 = 0 才算迁移完成 |
| 枚举合法 | 所有枚举列取值 ∈ 字典；未知值进 issue，不静默写默认值 |
| 金额守恒 | 迁移期 `total_price` 用服务端算式重算并与源值比对，差异（源值是缓存公式）逐条列出 |
| 采购编号唯一 | `foray_procurement.code` 无重复；`foray_proc_code_seq.next_val` ≥ 各前缀最大号 + 1 |
| 考勤时段 | 每周 `0 <= hours - week_base <= 本周已结算会话小时之和` |
| 事务边界 | 每张旧表一个事务；失败整表回滚，不留半张表 |

校验结果写入 `foray_migration_issue`（`task_id`/`table`/`record_id`/`kind`/`detail`/`resolved`），迁移收口签字以该表 `unresolved = 0` 为交付口径。

### 5.1 幂等与并发（旧系统踩过的坑，逐条规避）

| 旧缺陷 | 根因 | 新做法 |
| --- | --- | --- |
| 审计 P1-2 增量推送不幂等 → 工时重复结算 | 每次推送都是「加 N 小时」 | 考勤只写**绝对值** `foray_attendance_week.hours`，唯一键 `(user_id, week_start)` + `version` CAS |
| 审计 P1-3 两次会话覆盖丢工时 | 直写签退把累计基数当起点 | 会话明细落 `foray_attendance_session`，周汇总由明细重算 |
| 审计 P1-4 周初时长取自快照 | 换周读缓存值 | 换周 Job 从**已结算会话**重算，并自检 `0 <= 本周时长 <= 已结算会话之和` |
| 审计 P1-1 附件上传 500 + 孤儿 | 裸名异常穿透 | 附件引用与业务写入同事务，先校验主对象 |
| 审计 P1-9/P1-10 会话不撤销、账号自愈 | 登录时快照值 | 每次鉴权查 `system_users.status`，停用即 `revoked_at` |

---

## 6. 回滚方案

| 层级 | 触发条件 | 动作 |
| --- | --- | --- |
| L1 单批回滚 | 某张表校验失败 | `DELETE FROM foray_legacy_id_map WHERE batch_no=? AND target_table=?` 与对应业务行（按 `target_id`）同事务删除；重跑导入 |
| L2 整阶段回滚 | 阶段 0 迁移在预发被否 | 预发库整体从快照恢复（t0 备份点），业务无感知——**上线前所有迁移只在预发做** |
| L3 上线后回滚 | 生产发现口径错误 | 旧门户保持只读运行 2 周（plan.md 阶段 5 的切换窗口）；新系统停止写入，旧门户恢复读写，`foray_legacy_id_map` 用于把新系统里产生的增量数据反向导出 |

回滚不做「删除全部新表」，而是按批次与时间窗裁剪，避免误伤迁移后在线上新产生的数据。

---

## 7. 与 plan.md 的对齐

| plan.md 约束 | 本方案落点 |
| --- | --- |
| 6.1 节：飞书同步/回写不是目标，终态是本地库承载业务 | 迁移是**一次性导入**，不保留双向同步；`foray_legacy_id_map` 只为追溯 |
| 6.1 节：旧数据不重造结构，按新模型归位 | 第 2 节字段映射 + 本文第 3、4 节人员/组织归位 |
| 第 7 节待拍板「迁移策略」 | 本文给出**可执行默认值**（一次性导入 + 双键匹配 + 批次回滚）；若维护者改选「旧库长期并行」，只需把第 6 节 L3 的窗口改成长期只读 |
| 模块化单体 | 所有映射表与业务表同库，无跨服务调用 |
| 无真实凭据入库 | 本文与映射表只出现 `feishu_open_id` 的结构，**不含任何 App ID / Secret / token** |