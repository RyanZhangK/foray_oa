# 考勤阈值分级 · 接口契约（权威冻结版）

> 状态：**已冻结**，`be-api` 与前端均按本文档实现。任何偏离必须在提交前提出并由 lead 裁决。
> 设计依据：`docs/dev/threshold-grades-spec.md`

## 1. REST 接口

统一前缀 `/foray/attendance/rule`，返回值一律 `CommonResult<T>`（`code=0` 为成功）。

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/list` | `foray:attendance:rule:query` | 全部档位（含挂靠列表） |
| GET | `` (无后缀) | `foray:attendance:rule:query` | **保留**：当前生效的默认档（旧接口，前端概览页在用） |
| POST | `` (无后缀) | `foray:attendance:rule:update` | 新建档位 |
| PUT | `` (无后缀) | `foray:attendance:rule:update` | 修改档位 |
| DELETE | `?id=` | `foray:attendance:rule:update` | 删除档位 |
| GET | `/effect-preview?weekStart=` | `foray:attendance:rule:query` | 效果预览 |

### 1.1 DELETE 的限制

`grade='default' && appliesTo='ALL'` 的档位**禁止删除**，返回错误码（见 §4）。前端应提前置灰按钮，不要靠报错发现。

## 2. 数据结构

### 2.1 `RuleRespVO`（GET /list 的数组元素）

```json
{
  "id": 1,
  "name": "默认周出勤要求",
  "grade": "default",
  "requiredMinutesPerWeek": 1800,
  "requiredHours": 30.0,
  "appliesTo": "ALL",
  "priority": 0,
  "status": 0,
  "remark": "默认周出勤要求：不少于 30 小时",
  "createTime": "2026-12-02 11:05:57",
  "targets": [
    { "targetType": "USER", "targetId": 12, "targetName": "张三" },
    { "targetType": "DEPT", "targetId": 103, "targetName": "研发部门" }
  ]
}
```

字段说明：

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | Long | |
| `name` | String | |
| `grade` | String | 稳定英文标识：`default` / `rookie` / `manager` / `long_leave` |
| `requiredMinutesPerWeek` | Integer | 分钟，1 ~ 10080 |
| `requiredHours` | BigDecimal | 仅回显用，= 分钟 / 60，保留 4 位小数 |
| `appliesTo` | String | `ALL` / `USERS` / `DEPTS` |
| `priority` | Integer | 大者优先 |
| `status` | Integer | 0 启用 / 1 停用 |
| `remark` | String | |
| `createTime` | String | `yyyy-MM-dd HH:mm:ss` |
| `targets` | Array | `appliesTo='ALL'` 时为空数组 `[]`，**不要返回 null** |

`targets` 元素：

| 字段 | 类型 | 说明 |
|---|---|---|
| `targetType` | String | `USER` / `DEPT` |
| `targetId` | Long | 用户编号或部门编号 |
| `targetName` | String | 昵称或部门名，供前端直接显示，避免二次查询 |

### 2.2 `RuleSaveReqVO`（POST / PUT 的请求体）

```json
{
  "id": 1,
  "name": "新队员磨合期",
  "grade": "rookie",
  "requiredMinutesPerWeek": 1200,
  "appliesTo": "USERS",
  "priority": 10,
  "status": 0,
  "remark": "入队首月按 20 小时",
  "targets": [ { "targetType": "USER", "targetId": 12 } ]
}
```

- `id` 只在 PUT 时必填。
- `targets` 里的元素**只接受 `targetType` 与 `targetId`**，`targetName` 由后端自己查，前端传了也忽略。
- `appliesTo='ALL'` 时 `targets` 必须为空，传了非空按参数错误处理（避免语义歧义）。
- PUT 是**全量覆盖**：`targets` 传空数组 = 清空挂靠。这一点与既有项目里 `update` 整条覆盖的风格一致。

### 2.3 `EffectPreviewRespVO`

```json
{
  "weekStartDate": "2026-12-07",
  "rows": [
    {
      "userId": 1,
      "nickname": "芋道源码",
      "deptId": 103,
      "deptName": "研发部门",
      "grade": "default",
      "matchedBy": "ALL",
      "requiredMinutes": 1440,
      "baseRequiredMinutes": 1800,
      "leaveWorkdays": 1,
      "workedMinutes": 1800,
      "metRequired": true
    }
  ],
  "summary": {
    "total": 12,
    "metAbove1800": 3,
    "changedFromCurrent": 1
  }
}
```

`rows` 元素：

| 字段 | 类型 | 说明 |
|---|---|---|
| `userId` | Long | |
| `nickname` | String | |
| `deptId` | Long | 可为 null |
| `deptName` | String | 可为 null |
| `grade` | String | 命中档位键 |
| `matchedBy` | String | `ALL` / `USER:12` / `DEPT:103` —— 如实反映命中依据 |
| `requiredMinutes` | Integer | **折算后**的实际阈值 |
| `baseRequiredMinutes` | Integer | 档位原值（未折算） |
| `leaveWorkdays` | Integer | 本周落在周一~周五的请假天数 |
| `workedMinutes` | Integer | 本周已出勤分钟 |
| `metRequired` | Boolean | `workedMinutes >= requiredMinutes` |

`summary` 语义（**必须按此定义实现，前端文案依赖它**）：

- `total` —— 参与预览的人数
- `metAbove1800` —— 出勤分钟 `>= 1800` 的人数（这是一个参照数字，不是「按档位达标的人数」）
- `changedFromCurrent` —— 与「当前生效配置算出来的结论」相比，`metRequired` 发生变化的人数

`weekStart` 参数：`yyyy-MM-dd`，缺省取本周；传入的日期会被归一化到当周周一（与 `week/my` 行为一致），返回的 `weekStartDate` 是归一化后的值。

## 3. 周视图新增字段

`GET /foray/attendance/week/my` 与其他周视图响应**追加**以下字段（不改动既有字段）：

| 字段 | 类型 | 说明 |
|---|---|---|
| `grade` | String | 本周命中档位键 |
| `matchedBy` | String | `ALL` / `USER:12` / `DEPT:103` |
| `baseRequiredMinutes` | Integer | 档位原值 |
| `leaveWorkdays` | Integer | 本周工作日请假天数 |
| `ruleId` | Long | 命中的规则编号，兜底时为 0 |

既有 `requiredMinutesPerWeek` 语义**不变**（= 已折算的实际阈值），新增 `baseRequiredMinutes` 与之并列。

## 4. 错误码

沿用 `cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants`，新增：

| 常量 | code | msg |
|---|---|---|
| `ATTENDANCE_RULE_NOT_EXISTS` | 与模块既有号段顺延 | 考勤规则不存在 |
| `ATTENDANCE_RULE_DEFAULT_CANNOT_DELETE` | 顺延 | 默认档位不允许删除 |
| `ATTENDANCE_RULE_TARGET_CONFLICT_IN_ALL` | 顺延 | 适用范围为「全部」时不允许挂靠具体人员或部门 |
| `ATTENDANCE_RULE_GRADE_DUPLICATED` | 顺延 | 档位键已存在 |

具体号段由 `be-api` 按现有 `ErrorCodeConstants` 的规律申请，**不要与既有冲突**。

## 5. Service 层签名（供 `be-api` 调用）

```java
Long createRule(ForayAttendanceRuleSaveReqVO reqVO);
void updateRule(ForayAttendanceRuleSaveReqVO reqVO);
void deleteRule(Long id);
List<ForayAttendanceRuleDO> getRuleList();
EffectPreviewRespVO getEffectPreview(LocalDate weekStart);
```

`ForayAttendanceRuleDO` 新增字段（由 `be-core` 落地）：`grade` / `appliesTo` / `priority` / `baseRequiredMinutesPerWeek`（后者在快照 DO 上）。