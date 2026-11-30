# 上线 / 部署准入检查与切流清单

对应 `plan.md` 阶段 4 迁移（出口条件「差异清单为空或已逐条签认」）与阶段 6「部署至局域网测试服务器」。
切流、旧门户只读窗口、关旧门户不再单列为一个阶段，属组织动作，其清单与台账工具保留在此。

这一阶段有一半是**组织动作**（跟组长约灰度时间、通知队员换系统、到期关旧门户），
本仓库能落地的是另一半：**把「可以切流了吗」变成可核对的东西**。

---

## 1. 这一轮交付了什么

| 交付 | 位置 | 作用 |
| --- | --- | --- |
| 上线准入检查接口 | `GET /admin-api/foray/migration/gate` | 把 plan.md 第 7 节第 1 条「差异清单为空或逐条签认才允许切流」变成 5 条可数的检查 |
| 考勤结算 Job 的开关与补算入口 | `foray.attendance.settle.enabled`、`ForayAttendanceSettleJob#settleNow` | 灰度期可以关掉定时任务、手动补算某一周 |
| 切流清单与回滚口径 | 本文档 §4、§5 | 每一步做没做、做错了怎么退 |

不在这一轮：真实环境切流（需要真实飞书租户与旧门户账号）、旧门户只读化改造
（`plan.md` §9 明确不重建 `portal.service` / NAS compose）。

---

## 2. 准入检查：五条判据

接口只读，没有「一键放行」。放行的唯一方式是去把剩下的条目签认掉。

| key | 名称 | 读什么 | 阈值 | 阻断切流 |
| --- | --- | --- | --- | --- |
| `migration_ran` | 至少跑过一次迁移 | `report.batchNo` 非空 | `= 1` | 是 |
| `unresolved_issues` | 迁移人工确认条目已清零 | `foray_migration_issue` 的 `resolved = 0` 计数 | `= 0` | 是 |
| `batch_rows` | 最近批次没有失败行 | `report.failedRows` | `= 0` | 是 |
| `row_conservation` | 目标表行数不减少 | 每张表 `beforeRows → afterRows` | `= 0` 张表减少 | 是 |
| `rollback_rehearsed` | 回滚演练已做 | **账本里查不到** | 人工确认 | 否（提示） |

`ready = 所有阻断项都通过`。提示项不参与——把一个人人都做不到的检查设成阻断，
只会训练大家绕过它。

### 2.1 一条踩过的坑：别拿 `settled` 当「批次收口」

`ForayMigrationReportRespVO.settled` 的定义是 `failedTotal == 0 && unresolved == 0`，
把「有失败行」和「有未签认条目」并成了一个布尔。

第一版准入检查直接复用它判「批次收口」，结果 5 条未签认在两项上都亮红，
`batch_rows` 的提示还写着「重跑批次」——把运维往错方向推，实际重跑一百遍也不会变绿。

修法：`batch_rows` 只看 `report.failedRows`，未签认只由 `unresolved_issues` 负责。
`tests/test_release_gate.py::test_gate_checks_batch_rows_and_unresolved_separately` 守着这条。

### 2.2 回滚演练为什么只是提示项

账本里没有任何字段能证明「L1 单批回滚跑过」。可以加一个手工勾选，
但那样它证明的只是「有人点了勾」，反而给了虚假的安全感。
所以这一项如实标注「人工确认」，`passed` 恒为 true、`blocking` 恒为 false，
`hint` 里写清楚要人工做什么。

---

## 3. 当前实测状态（2026-11-30）

```
ready = false, blocking = 1
  OK  migration_ran      value=1
  NG  unresolved_issues  value=5   ← 等业务口径，见 §4
  OK  batch_rows         value=0
  OK  row_conservation   value=0
  OK  rollback_rehearsed value=0   blocking=false
```

5 条未签认条目的业务含义（需要业务侧给口径，不能由开发擅自签认）：

| 旧记录 | kind | 情况 | 待定口径 |
| --- | --- | --- | --- |
| `projects/recmc-proj-005` | `unknown_enum` | 状态是「延期」，四态里没有 | 「延期」归入「进行中」还是新增状态？ |
| `roster/recros-003`、`recros-004` | `user_unmatched` | 花名册「张伟」重名 | 绑到哪个账号？ |
| `roster/recros-005` | `user_unmatched` | 「已离职的同学」 | 新建停用账号还是标记 dropped？ |
| `milestones/recms-003` | `invalid_link` | 关联项目 `recmc-proj-999` 不存在 | 关联到哪个项目，还是留空？ |

---

## 4. 切流清单

按顺序做，每步做完打勾。**任何一步没完成都不进入下一步。**

| # | 步骤 | 判断依据 | 谁做 |
| --- | --- | --- | --- |
| 1 | 迁移数据签字 | `GET /foray/migration/gate` 的 `unresolved_issues` 为 OK | 业务负责人 |
| 2 | 全量冷备 | `mysqldump` 落盘且**试恢复过一次**到临时库 | 运维 |
| 3 | 回滚演练（L1） | 在预发库跑 `DELETE ... WHERE batch_no=?` 并核对目标行确实回退 | 运维 |
| 4 | 关掉考勤定时结算（可选） | `foray.attendance.settle.enabled=false`，避免灰度期自动写周账 | 开发 |
| 5 | 灰度：组长先用 | 5 个组长能登录、能看到本组数据、能审批一条真实待办 | 组长 |
| 6 | 全员开放 | 准入检查仍为 `ready=true` | 开发 |
| 7 | 旧门户转只读 | 旧门户关闭写入入口，保留 2 周 | 运维 |
| 8 | 关旧门户 | 2 周内无回查请求 | 运维 |

### 4.1 第 2 步为什么强调「试恢复过一次」

备份文件存在 ≠ 备份可用。只有真的恢复到一个临时库、连上、跑过一句
`SELECT COUNT(*) FROM foray_task`，才算验证过。
这是 `plan.md` §8 风险表里「一次性迁移不可回退」唯一能兜住的措施。

### 4.2 第 4 步为什么可以关掉结算

`ForayAttendanceSettleJob` 的幂等靠「绝对值写入 + `(user_id, week_start)` 唯一键」，
补跑不会翻倍。灰度期关掉它，等全员开放后再开，不会漏账——
只要在开之前手动调一次 `settleNow(上一周的周一)` 把中间几周补上。

调用方式（管理端后续可加按钮，本轮用 SQL 或联调脚本）：

```java
// 周一锚点由 weekStartOf(today) - 7n 天得到
settleJobService.settleNow(LocalDate.of(2026, 11, 16));
```

---

## 4.1 试行路径

切流之前先走一条**只切断自己可见性**的试行路径：旧门户读网关、按用户拦写入、台账可逐个回退。

接口与步骤见 [stage5-cutover-runbook.md](stage5-cutover-runbook.md)。它与本文档的分工是：

- 本文档回答「**能不能**开始切流」——看准入门五项判据
- 试行手册回答「切了之后**怎么验证没人回旧门户**」——探针 + 台账 + 反悔演练

两者独立：闸门绿了也不等于可以直接关旧门户，还要走完 §4 的清单。

## 5. 回滚口径

三级方案见 `docs/stage0-id-mapping.md` §6，这里只记切流各阶段该用哪一级：

| 切流阶段 | 出事用什么 | 代价 |
| --- | --- | --- |
| 灰度期（组长试用，旧门户还在写） | **退回旧门户**：新系统停写，旧门户恢复写入 | 丢掉灰度期在新系统录的数据（量小，可手工补录） |
| 全员开放、旧门户只读 | **L1 单批回滚**：`DELETE ... WHERE batch_no=?` 再重跑 | 丢失切流后的新录入 |
| 关闭旧门户之后 | **L3**：冷备恢复全库 | 丢失冷备之后的全部数据 |

**切流前必须确认第 2 步的冷备在磁盘上**，否则第三行那条退路不存在。

---

## 6. 已知缺口

| 缺口 | 影响 | 后续 |
| --- | --- | --- |
| 准入检查无前端页面 | 只能在管理端或联调脚本里调 | 建议放进数据质量页底部一块，红绿一眼可见 |
| 真实飞书租户未接入 | 灰度时用的是 mock 登录 | 按 `docs/stage1-auth-and-theme.md` 配 `FORAY_FEISHU_APP_ID` 等四项 |
| 旧门户只读化未实现 | 需运维手工关写入入口 | `plan.md` §9 明确不重建旧门户，属外部动作 |
| 灰度名单未固化 | 现在靠「组长」这个角色隐含 | 若要精确到人，需加一张灰度白名单表 |
| 多租户下准入检查不隔离 | `foray_migration_*` 在 `ignore-tables` 里全局共享 | 单体单租户无影响 |

---

## 7. 与 `plan.md` 的对应

| plan.md | 本文档 |
| --- | --- |
| 阶段 6「部署至局域网测试服务器」+ 后续正式上线 | §4 切流清单第 5、6、7、8 步 |
| 上线目标「无人回旧门户」 | §4 第 8 步；这一条只能等 2 周后人工确认，做不成指标 |
| 阶段 4 出口「差异清单为空或逐条签认才允许切流」 | §2 准入检查，`unresolved_issues` 是核心门槛 |
| §7 第 1 条「旧门户保留 2 周只读窗口」 | §4 第 7、8 步 |
| §8 风险「一次性迁移不可回退」 | §4.1 冷备试恢复、§5 回滚口径 |

字段怎么换列、人员怎么双键匹配，仍以 `docs/stage0-field-mapping.md` 与
`docs/stage0-id-mapping.md` 为准；本文档只管「什么时候可以按下去」。