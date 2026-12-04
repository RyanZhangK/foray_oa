# 考勤阈值分级（Per-Grade Attendance Threshold）设计规格

> 状态：已定稿，待实现  日期：2026-12-04  分支：`feature/foray-backend`
> 用户决策（m03326）：**按档位分组** / **改为「大于等于」** / **请假按天折算阈值**

## 0. 一句话

把「每周 30 小时」从「每租户一个值」改成「**按档位分组，每档一个值，可挂具体人或部门**」，并同时修正达标口径为 `>=`、请假按日折算阈值。

## 1. 为什么不按「每人一行」

每人单独配在纸面上成立，但队长每周要维护 N 条记录，人一多就没人改，最后等于回到「反正都是 1800」。战队实际只有几种人：正式队员、新队员（磨合期）、管理层、长期请假/外派。**档位是稳定概念，人是变动概念**——按档位维护，新人入队挂一档即可。

## 2. 达标口径变更

| 项 | 现状 | 改为 |
|---|---|---|
| 判定 | `totalMinutes > requiredMinutes` | `totalMinutes >= requiredMinutes` |
| 库里 remark | "严格大于 30 小时" | 改种子值与文案 |

改动点：`business/ForayAttendanceCalculator.java:386`（`calcWeek`）。

**注意**：这会让历史上「正好 1800 分钟」的周结论从「未达标」变成「达标」。历史快照已落库，**不回填**——快照记的是当时的判定，这符合「结论不可追溯篡改」的原则。但必须在 `metRequired` 的同名语义下说明：**同一份快照在新口径下重算可能不同**。所以要在周视图返回里带一个口径版本标识，供前端在必要时提示。

## 3. 请假折算阈值

新口径：**门店阈值按请假比例折算**。

```
有效阈值分钟 = round(requiredMinutes × (5 − leaveWorkdays) / 5)
```

- `leaveWorkdays` = 本周落在周一至周五（工作日）的请假日期数，上限 5。
- 周末请假不影响阈值（本来就不要求上班）。
- 请假天数为 5（整周请假）→ 阈值 0 → 自动达标（与现有 `onLeave` 行为一致，不走除法特判）。
- 折算结果写进快照的 `required_minutes_per_week`——**快照存的是「本周实际适用的阈值」，不是规则表原值**。这一点必须在 DO 注释里写死，否则后人会以为两列是同一含义。

### 3.1 与现有 `onLeave` 的关系

现有 `ForayAttendanceCalculator.calcWeek` 里 `ok = onLeave || totalMinutes > requiredMinutes`。改为折算后：

- `onLeave`（整周请假）仍然作为短路条件保留，语义是「整周不在，不作考核」。
- 部分请假走折算路径，**不再**额外豁免。

### 3.2 快照字段区分

`foray_attendance_weekly_summary` 新增一列 `base_required_minutes_per_week`（规则原值），与既有 `required_minutes_per_week`（折算后实际阈值）并存：

| 列 | 含义 |
|---|---|
| `base_required_minutes_per_week` | 档位给出的原始阈值（未按请假折算） |
| `required_minutes_per_week` | 本周**实际适用**的阈值（已按请假折算） |

这样事后能回答「这人这周为什么只要求 24h」。**既有列的语义不变**（仍是"本周要求"，只是现在它可能是折算后的），所以旧数据不需要迁移，历史行的 `base_...` 为 NULL 时读侧回落 `required_minutes_per_week`。

## 4. 档位模型

### 4.1 复用 `foray_attendance_rule`，加维度列

不新建主表，在现有规则表上加三列：

```sql
ALTER TABLE `foray_attendance_rule`
  ADD COLUMN `grade`     varchar(32)  NOT NULL DEFAULT 'default' COMMENT '档位键：稳定的英文标识，如 default/rookie/manager/long_leave',
  ADD COLUMN `applies_to` varchar(16) NOT NULL DEFAULT 'ALL'    COMMENT '适用范围：ALL 所有人 / USERS 指定用户 / DEPTS 指定部门',
  ADD COLUMN `priority`  int          NOT NULL DEFAULT 0        COMMENT '同用户命中多档时优先级，大者优先；同优先级按时长取最大';
```

已有的 `id=1` 种子行 → `grade='default'`, `applies_to='ALL'`, `required_minutes_per_week=1800`。

> **为什么复用表而不是新表**：`weekly_summary.rule_id` 已经指向这张表；快照语义（rule_id + required_minutes 一起落库）不变；权限点 3005/3050/3051 也不用重配。

### 4.2 挂靠关系表

```sql
CREATE TABLE IF NOT EXISTS `foray_attendance_rule_target`
(
    `id`        bigint      NOT NULL AUTO_INCREMENT COMMENT '编号',
    `rule_id`   bigint      NOT NULL COMMENT '规则（档位）编号',
    `target_type` varchar(16) NOT NULL COMMENT '挂靠类型：USER 用户 / DEPT 部门',
    `target_id` bigint      NOT NULL COMMENT '用户编号或部门编号',
    `creator` / `create_time` / `updater` / `update_time` / `deleted` / `tenant_id`,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_rule_target` (`tenant_id`, `rule_id`, `target_type`, `target_id`, `deleted`),
    KEY `idx_target` (`tenant_id`, `target_type`, `target_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='考勤规则档位挂靠';
```

- `applies_to='USERS'` 时看 `target_type='USER'` 的行；`'DEPTS'` 时看 `'DEPT'`。
- 部门**按子树匹配**：用户 `deptId` 的任一祖先在档位挂靠列表里即命中（复用 `DeptServiceImpl.getParentDeptList`）。

## 5. 取值算法（权威定义）

按用户解析阈值，**四级 + 叠加规则**：

```
resolveRequiredMinutes(userId, deptId) -> Resolution { minutes, ruleId, grade, matchedBy }

候选集 = 本租户所有 status=0 的规则中，满足下列任一：
   A. applies_to = 'ALL'
   B. applies_to = 'USERS' 且 target(USER, userId) 存在
   C. applies_to = 'DEPTS' 且 target(DEPT, d) 存在，d ∈ {deptId 及其全部祖先}

若候选集非空：
    先取 priority 最大的一批；
    再取其中 required_minutes_per_week 最大者（宽松优先，避免多组重叠时误伤）；
    ruleId 写命中行的 id，matchedBy 写命中的依据（'ALL' / 'USER:12' / 'DEPT:103'）
否则：
    退到 tenant_id=0 的全局 ALL 档（现状 selectDefaultGlobalRule 的行为）
否则：
    兜底 DEFAULT_REQUIRED_MINUTES = 1800，ruleId = 0，log.warn
```

**为什么"取最大"而不是"取最小"**：一个人同时属于「队员(30h)」和「管理(20h)」时，取最小会让他只需 20h 就达标——而实际上管理岗也有工时要求更高的可能。项目管理软件里重叠规则应当**宽松优先**，宁可少误伤，也不能凭空给人加要求。同时要把 `matchedBy` 回给前端，让队长看得见"为什么是这个值"。

`ALL` 档可以有多行，但语义上是「默认档」，同样参与上面的取最大逻辑。

## 6. 接口设计

### 6.1 新增：按用户解析（内部 + 可选对外）

```java
// ForayAttendanceRuleService
ForayAttendanceRuleResolution resolveForUser(Long userId, Long deptId);
int getRequiredMinutesPerWeek(Long userId, Long deptId);
```

保留现有无参 `getRequiredMinutesPerWeek()` 作为「默认档」读取入口（被 `preview` 等无用户上下文的旧路径使用，逐处改为带 userId 版本）。

### 6.2 新增：规则管理 CRUD

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/foray/attendance/rule/list` | 全部规则（含挂靠列表） |
| POST | `/foray/attendance/rule` | 新建档位 |
| PUT | `/foray/attendance/rule` | 修改（已有，扩展挂靠字段） |
| DELETE | `/foray/attendance/rule?id=` | 删除（禁止删除 `grade='default'` 的 ALL 档） |
| GET | `/foray/attendance/rule/effect-preview?weekStart=` | **效果预览**：返回每个人被分到哪一档、阈值、本周是否达标变化 |

`effect-preview` 是本方案的关键——改阈值之前必须先能看到"这一改，谁会从不达标变达标"。返回：

```json
{
  "weekStartDate": "2026-12-07",
  "rows": [
    { "userId": 1, "nickname": "芋道源码", "deptName": "研发部门",
      "grade": "default", "matchedBy": "ALL",
      "requiredMinutes": 1800, "baseRequiredMinutes": 1800, "leaveWorkdays": 0,
      "workedMinutes": 1800, "metRequired": true }
  ],
  "summary": { "total": 12, "metAbove1800": 3, "changedFromCurrent": 1 }
}
```

权限：预览用 `foray:attendance:rule:query`，写操作沿用 `:update`。

### 6.3 幂等指纹修正（**必须做，否则会命中错误版本**）

`ForayAttendanceWeeklySummaryMapper.selectByFingerprint`（`:52-60`）当前判据 `(userId, weekStart, requiredMinutesPerWeek, punchFingerprint)`，**不含 ruleId**。阈值按人漂移后，两个不同档位可能给出相同分钟数（都 1800），导致复用另一档的旧版本。

**改为**：判据加入 `ruleId`，且 `baseRequiredMinutesPerWeek`（折算前）也纳入。同时只与**最新版本**比对而非全历史（`docs/dev/audit-flow.md:274-277` 已记录过 1800→1500→1800 命中旧版本的问题）。

```sql
-- 原
WHERE tenant_id = ? AND user_id = ? AND week_start_date = ?
  AND required_minutes_per_week = ? AND punch_fingerprint = ?
-- 改为：加 rule_id = ? AND base_required_minutes_per_week = ?
--      并 ORDER BY calculation_version DESC LIMIT 1 后比对
```

## 7. 前端

- 新增 `foray-ui/src/views/attendance/rule/` 页面（路由 `/attendance/rule`），需 `foray:attendance:rule:query`。
- 页面内容：档位列表（名称/阈值/适用范围/挂靠数）、编辑抽屉（挂人用用户选择器、挂部门用部门树）、**效果预览面板**。
- 考勤周视图增加一行小字：`本周要求 30h（你属于「正式队员」档，本周请假 1 天，折算为 24h）`——来源是新增的 `grade` / `matchedBy` / `baseRequiredMinutes` / `leaveWorkdays` 字段。
- 修正 `helpers.ts:65` 与 `AttendanceView.vue:98` 的 `|| 1800` 兜底（改为骨架态，不要凭空显示 30h）。

## 8. 验收清单

**后端**
- [ ] `resolveForUser` 四级链路：ALL 命中 / USER 命中 / DEPT 子树命中 / 全局默认 / 兜底常量
- [ ] 重叠规则取 priority 大者，同优先级取分钟大者，`matchedBy` 正确
- [ ] 达标口径改为 `>=`：1800 分钟整 → 达标
- [ ] 请假折算：请 1 个工作日（阈值 1800）→ 1440；整周请假 → 0 且自动达标
- [ ] 快照写入 `base_required_minutes_per_week` 与折算后的 `required_minutes_per_week`
- [ ] 指纹判据含 ruleId 与 base 阈值，且只比对最新版本
- [ ] 既有 129 个单元测试全绿（涉及 `>` 与 1800 的断言要按新口径调整，调整处需在报告中列出）
- [ ] `mvn test` / 打包成功

**前端**
- [ ] 规则页面能列、能建、能改、能删（default 档不可删）
- [ ] 效果预览能显示每个人的档位与阈值变化
- [ ] 周视图显示"你属于哪档、本周折算后要求多少"
- [ ] `vue-tsc` / `eslint` / `vite build` 全绿

**迁移**
- [ ] `sql/mysql/foray_attendance.sql` 追加 ALTER + 新表 DDL + 种子档位（`rookie` 等），脚本可重复执行（`CREATE TABLE IF NOT EXISTS` / `INSERT IGNORE`）
- [ ] 在 NAS 库上执行迁移并验证（回滚方案：`foray-server-v2.jar.bak-202612032300` + 迁移脚本必须提供 `down` 段）

## 9. 明确不在范围

- 不做审批流（档位变更不需要队长审批，先信任管理员）。
- 不做"新队员自动到期回落到默认档"（需要额外的时间维度，先手工改）。
- 不改 `ForayAttendanceCalculator` 的纯函数签名（阈值仍是传参）。
- 不回填历史快照。