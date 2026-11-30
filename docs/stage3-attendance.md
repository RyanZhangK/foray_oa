# 阶段 3 收口：考勤打卡、周结算与值日表

本文是阶段 3 的收口记录。规则来源是 `plan.md` 第 2 节（考勤业务规则）与 6.3 节
（考勤技术设计），字段的权威口径仍是 `docs/stage0-field-mapping.md` 的 2.5.2 / 2.5.3 / 2.7 节，
本文不重复抄表，只记录**实现层的取舍**与**真库实测回执**。

---

## 1. 这一轮解决什么

| 问题 | 这一轮的做法 |
| --- | --- |
| 旧门户的时长散在飞书表里，口径靠人工 | 时长只由**完整的一对签到签退**推算，缺任一端当天计 0 并标异常 |
| 周汇总需要可对拍、可重算 | 结算写成纯函数 `ForayAttendanceCalculator.calcWeek`，无 IO、无时钟 |
| 每周结算怕重复累加 | 绝对值写入 + `(user_id, week_start)` 唯一键，重复触发结果完全相同 |
| 整周请假的人被算成不达标 | 整周请假直接不参与达标判定（`ok=true`），且带 `onLeave` 标记 |
| 值日既有按日期又有按星期 | 一张表两种登记，`duty_date` 与 `weekday` 二选一，查表时按日期行优先 |

**不在这一轮**：真实飞书考勤数据回放对账（用户已定为等真实数据接入后再做）、旧数据迁移脚本、
前端考勤页面与移动端 H5（本轮只交付接口）。

---

## 2. 数据模型

建表脚本：`sql/foray-attendance-schema.sql`（全部 `CREATE TABLE IF NOT EXISTS`，可真库连跑两次）。

| 表 | 作用 |
| --- | --- |
| `foray_attendance_punch` | 签到签退会话，一次签到到一次签退为一行 |
| `foray_attendance_week` | 周汇总，一行一周一人，含周初时长快照 |
| `foray_attendance_leave` | 请假，一行一天 |
| `foray_attendance_duty` | 值日登记（按日期或按星期二选一） |
| `foray_attendance_duty_person` | 值日人员子表（含排序） |

约束里的几条硬口径：

- `foray_attendance_week` 有 `UNIQUE KEY uk_foray_attendance_week_user_start (user_id, week_start)`——
  这是幂等的最后一道兜底，即使应用层判重漏了也不会写出第二行。
- `foray_attendance_punch` **只存 `check_in_at` / `check_out_at`**（`DATETIME(3)`），不存时长列；
  时长是算出来的，不是存出来的，避免两处口径漂移。
- `foray_attendance_week.hours` 是 `decimal(10,4)` 的**绝对值**，不是增量。
- 值日表约束用 `CONSTRAINT chk_foray_attendance_duty_mode CHECK (duty_date IS NOT NULL) <> (weekday IS NOT NULL)`
  ——两个都填或都不填都会被 MySQL 8 拒绝（实测 `ERROR 3819`）。
- 五张表都**不带 `tenant_id`**，并已逐表登记进 `application.yaml` 的 `yudao.tenant.ignore-tables`。
  判断「无 tenant_id 列」时测试用的是行首正则，不是裸字符串匹配——表头注释里写到 tenant_id 会误判。

---

## 3. calcWeek 口径

纯函数在 `foray-module-attendance/.../business/ForayAttendanceCalculator.java`，关键常量：

| 常量 | 值 | 说明 |
| --- | --- | --- |
| `THRESHOLD_HOURS` | `new BigDecimal("30")` | 达标阈值 |
| `HOURS_DIGITS` | `4` | 时长保留 4 位小数 |
| `ZONE_ID` | `Asia/Shanghai` | 考勤周与打卡时刻都按北京时区 |
| `WEEK_DAYS` | `7` | 一周 7 天，整周请假判据 |

核心判定（必须原样保留，测试按字面断言）：

```java
boolean ok = onLeave || total.compareTo(THRESHOLD_HOURS) > 0;
```

逐条规则：

1. **周归一化**：`weekStartOf(day)` 返回该天所在周的周一，`day.minusDays(day.getDayOfWeek().getValue() - 1L)`。
   传入任意一天都落到周一，前端传周三也能正确归周。
2. **时长只来自完整会话**：未闭合的会话（有签到没签退）**完全不参与时长**，只在当天把
   `openSessions` 加一并让 `isAbnormal()` 为真。
3. **跨天加班按日期分界切分**：`splitByDay` 把一段 `[签到, 签退)` 按自然日边界切开，
   周一 21:00 到周二 05:00 记成周一 3h + 周二 5h，而不是合并到一天。
4. **跨周边界**：切分出的天数只保留落在本 `[weekStart, weekStart+7)` 内的部分。
5. **恰好 30h 不达标**：判定是严格大于，30.0000 判 `ok=false`，30.0001 判 `ok=true`，有显式单测。
6. **整周请假**：`leave.size() >= WEEK_DAYS` 时 `onLeave=true` 且 `ok=true`，整周都不参与达标判定。
   部分请假只体现在 `leaveDays`，不改变时长判定。
7. **固定 7 行**：`dayRows` 永远返回周一到周日 7 行，没数据的日子时长 0，方便前端直接画表。

`ForayAttendanceDutyModeEnum` 负责值日两种登记：`DATE(1,"按日期")` / `WEEKDAY(2,"按星期")`，
`of(dutyDate, weekday)` 两者都填或都不填返回 null（由服务层抛 `1100006005`），
`preferDateRows(datePersons, weekdayPersons)` 让按日期的登记优先于按星期的规则。

---

## 4. 结算与幂等

`ForayAttendanceSettleJob`：`@Scheduled(cron = "0 0 0 * * MON", zone = ForayAttendanceCalculator.ZONE_ID)`
——周一 00:00 按北京时区触发，结算**上一周**。

- 任务里先 `TenantContextHolder.setTenantId(foray.attendance.tenant-id, 默认 1)`，`finally` 里 `clear()`；
  否则 `@Scheduled` 线程没有请求上下文，租户过滤会拿到空租户。
- 触发后异常只 `log.error` 不上抛——周结算失败不能拖垮应用。
- 写库是**绝对值**：`save.setHours(summary.totalHours())`，不做 `total = total + delta`。
- 判重靠 `(user_id, week_start)` 查一次：查到就 `updateById`，查不到才 `insert`；
  唯一键是兜底，不是主路径。
- `ForayAttendanceWeekDO.hours` 标了 `@TableField(updateStrategy = FieldStrategy.ALWAYS)`——
  时长归零（例如打卡被清）时也要能把旧值覆盖成 0，不能因为 null 策略跳过。
- 结算范围 = 「该周有打卡或请假的人」∪「在职且有部门的全体队员」，否则整周没打卡的人不会有汇总行。
- 手动入口：`POST /foray/attendance/settle?week=`，权限码 `foray:attendance:team`，
  且目标周必须早于本周，否则 `1100006011`；非全组可见角色调用返回 `1100009001`。

---

## 5. 接口一览

| 方法 | 路径 | 权限码 | 说明 |
| --- | --- | --- | --- |
| POST | `/foray/attendance/check-in` | `foray:attendance:punch` | 签到，时刻取服务端 |
| POST | `/foray/attendance/check-out` | `foray:attendance:punch` | 签退 |
| GET | `/foray/attendance/open` | `foray:attendance:query` | 当前未闭合会话 |
| GET | `/foray/attendance/my-week` | `foray:attendance:query` | 本人周视图 |
| GET | `/foray/attendance/team-week` | `foray:attendance:team` | 组长按组查看 |
| POST | `/foray/attendance/leave/save` | `foray:attendance:leave` | 请假录入（按天覆盖） |
| DELETE | `/foray/attendance/leave/delete` | `foray:attendance:leave` | 删除某天请假 |
| GET | `/foray/attendance/leave/my-list` | `foray:attendance:query` | 本人请假 |
| GET | `/foray/attendance/leave/team-list` | `foray:attendance:team` | 组内请假 |
| POST | `/foray/attendance/settle` | `foray:attendance:team` | 手动结算指定周 |
| POST | `/foray/duty/save` | `foray:duty:write` | 值日登记 |
| DELETE | `/foray/duty/delete` | `foray:duty:write` | 删除值日 |
| GET | `/foray/duty/list` | `foray:duty:query` | 值日列表 |
| GET | `/foray/duty/roster` | `foray:duty:query` | 按日期查出值日人员 |

签到时刻一律 `LocalDateTime.now(ZoneId.of(ForayAttendanceCalculator.ZONE_ID))` 取服务端时间，
请求体里的 `clientTime` 字段标了 `@Schema(hidden = true)` 仅作排障，**不采信**。

---

## 6. 权限矩阵

菜单与按钮由 `ForayGroupMappingServiceImpl` 的 seed 生成：

| 菜单 | 按钮 | id |
| --- | --- | --- |
| 考勤管理（25409） | 签到签退 `foray:attendance:punch` | 25410 |
| | 查询 `foray:attendance:query` | 25411 |
| | 请假录入 `foray:attendance:leave` | 25412 |
| | 按组查看 `foray:attendance:team` | 25413 |
| 值日表（25414） | 查询 `foray:duty:query` | 25415 |
| | 维护 `foray:duty:write` | 25416 |

| 角色 | 拿到 |
| --- | --- |
| ADMIN | 全部 6 个 |
| LEADER（组长） | attendance `{punch, query, leave, team}` + duty `{query}` |
| MAINTAINER | attendance `{punch, query, leave, team}` + duty `{query, write}` |
| MEMBER（队员） | attendance `{punch, query}` + duty `{query}` |
| GUEST | attendance `{query}`（看不到值日） |

### 6.1 授权为什么要「求并集 + 出 ignore」

seed 里三个坑是同一处代码引起的，全部踩过：

1. **`permissionService.assignRoleMenu(roleId, menuIds)` 是全量覆盖语义**——它会删掉不在集合里的行。
   直接拿「本次要授的按钮」去调用，会把该角色原有的业务按钮清空。所以先
   `getRoleMenuListByRoleId` 取现有集合，与本批求并集后再提交。
2. **授权不能放在 `withTenantIgnore(...)` 里**。yudao 的 `TenantBaseDO` 靠 `TenantContextHolder`
   自动补 `tenant_id`，ignore 时补成 0；而权限判定读的是当前租户的行，tenant 0 的授权等于没授。
   实测现象很迷惑：表里明明有 8 条 `system_role_menu`，接口还是 403。
3. **权限缓存会缓存空集合**（`menu_role_ids:{tenant}:{menuId}`，TTL 1 小时）。
   改完数据必须清缓存再重跑 seed，否则看到的是旧结论。

---

## 7. 实测回执

以下全部在租户 1 的本地真库上跑出来，账号 `mec001`（组长，机械组）/ `alg001`（队员，算法组）。

| 场景 | 请求 | 回执 |
| --- | --- | --- |
| 签到 | `POST /foray/attendance/check-in` | `{"code":0,"data":{"id":1,"closed":false}}` |
| 重复签到 | 再次 `check-in` | `{"code":1100006001,"msg":"今天已签到，请先签退"}` |
| 签退 | `POST /foray/attendance/check-out` | `closed:true` |
| 重复签退 | 再次 `check-out` | `{"code":1100006002,"msg":"尚未签到，无法签退"}` |
| 组长看本组 | `GET /team-week?deptId=155` | 成员周视图，`threshold:30` |
| 组长跨组 | `GET /team-week?deptId=158` | `{"code":1100009001,"msg":"无权访问该组的数据"}` |
| 请假类型非法 | `POST /leave/save` `kind:9` | `{"code":1100006004,...}` |
| 跨组代录请假 | 组长给算法组成员录 | `{"code":1100006008,"msg":"目标人员不在可见范围内"}` |
| 队员调请假 | `alg001` 调 `POST /leave/save` | `{"code":403,"msg":"没有该操作权限"}` |
| 结算 | `POST /attendance/settle`（两次） | 两次都 `data:15`，`foray_attendance_week` 只有 15 行 |
| 结算真实时长 | 手工插 285 在 11-17 10h、11-18 9h | 285 行 `hours=19.0000` |
| 结算本周 | `?week=2026-12-02` | `{"code":1100006011,"msg":"只能结算已经结束的周"}` |
| 整周请假 | 285 录 12-07~12-13 七天 | `onLeave:true, leaveDays:7, ok:true` |
| 值日按日期 | `POST /foray/duty/save` `dutyDate` | `data:1` |
| 值日按星期 | `POST /foray/duty/save` `weekday` | `data:2` |
| 值日两种都填 | 同时传 | `{"code":1100006005,...}` |
| 值日人员重复 | 同一人两次 | `{"code":1100006010,...}` |
| 值日队外人员 | `userIds:[999999]` | `{"code":1100006009,...}` |
| 值日名单 | `GET /duty/roster?beginDate=2026-11-30&endDate=2026-12-07` | `{"2026-12-01":[285,286],"2026-12-02":[285]}` |

---

## 8. 踩坑清单

1. **`@Scheduled` 线程没有租户上下文**——必须手动 `setTenantId` 再 `finally clear()`，否则写入的
   租户是空值。
2. **`(user_id, week_start)` 唯一键不是可选优化**，是幂等的最后兜底；应用层判重只解决常见路径。
3. **`updateStrategy = FieldStrategy.ALWAYS` 要配着用**：时长归零时必须能覆盖，但同一张表上
   其它字段若也标了 `ALWAYS`，部分更新会把它们写成 null（采购总价踩过同样的坑）。
4. **`calcWeek` 第二参是 `List<LocalDate>` 不是 `Set`**，取值时用 `new LinkedHashSet<>(...)` 转一次；
   类型不兼容在编译期报错，但排查时容易怀疑到别处。
5. **测试断言要查真实调用而非方法名**：`dataScopeHelper.requireDeptWritable(` 这种带括号的串，
   注释里出现不算违规。
6. **`system_menu` 没有 `tenant_id` 列，`system_role_menu` / `system_role` 有**——
   写清理 SQL 时不要一视同仁。
7. **`/tmp/foray-final.log` 是追加写**，多次启动的记录都在里面，排查必须看时间戳最新那段。

---

## 9. 已知缺口

- **没有真实飞书考勤数据回放**：所有规则只用构造用例覆盖，逐周对账留到迁移阶段。
- **定时任务没有在生产时钟上走到周一 00:00 实跑**：本机用手动入口 `POST /settle` 验证幂等，
  触发时刻与生产一致（cron 与 zone 都有测试锁）。
- **前端页面未做**：本轮只交付接口；移动端轻量打卡页按 `plan.md` 第 7 节排在这一阶段之后。
- **交叉组的下钻**：组长同时属于多个组时，`team-week` 默认取第一个组，更细的组切换留到前端路由。
- **打工人维度没有兜底**：`foray_attendance_*` 五张表不进 `yudao.tenant.ignore-tables`，
  租户由 `TenantBaseDO` 自动补；Job 线程靠 `ForayAttendanceSettleJob` 显式设置
  `TenantContextHolder`（单租户 `foray.attendance.tenant-id`，默认 1）。多租户部署时这个值必须按实例配置，
  否则结算会写到别人的账上。
- **非本机时区**：`cron` 已绑定 `zone = Asia/Shanghai`，但 `LocalDate.now(ZONE)` 与数据库
  `DATETIME(3)` 的写入都假定 JVM 与 MySQL 的会话时区一致（本机 MySQL 以 `--default-time-zone=+08:00` 启动）。
  部署到 UTC 容器时需同时确认 `connectionTimeZone`。

---

## 10. 与 plan.md 的对应

| plan.md | 本文 |
| --- | --- |
| §2 考勤业务规则（周界、>30h、整周请假、值日两种登记） | §3 |
| §6.3 考勤技术设计（纯函数、绝对值写入、幂等、唯一键） | §3、§4 |
| §5.1 进度表「3 考勤」 | 本文件即该阶段的交付记录 |