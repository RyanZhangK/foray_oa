# 阶段 2 收口：物资采购 + Flowable 验收 / 批复流

本文是阶段 2 的收口记录。前半段（事项 / 项目 / 日程 / 里程碑）见
`docs/stage2-core-business.md`；本文件只讲这一轮新增的两块——**物资采购**与
**Flowable 流程接入**——以及把「验收」「批复」从直写业务列改成走流程实例之后
踩到的坑。

字段的权威口径仍然是 `docs/stage0-field-mapping.md` 的 2.8 节（采购）与 2.2 节（事项），
本文不重复抄表，只记录**实现层**的取舍与实测结论。

---

## 1. 这一轮解决什么

| 问题 | 这一轮的做法 |
| --- | --- |
| 旧门户的采购申请、编号、金额、批复、附件散在飞书表里 | 落到 5 张 `foray_*` 表，编号由服务端取号、金额服务端算快照、批复走流程 |
| 事项验收 / 采购批复原来直接改业务列，没有留痕也没有审批 | 改为发起 Flowable 流程实例，业务列只由流程结束事件回写 |
| 组长能收到待办却点不进去 | 给审批角色补 yudao 原生 `bpm:task:query` / `bpm:task:update` 授权 |

**不在这一轮**：真实飞书授权联调、数据级按组过滤的下钻细化、前端正式路由（见 §9）。

---

## 2. 采购数据模型

建表脚本：`sql/foray-procurement-schema.sql`（幂等，可真库连跑两次）。

| 表 | 作用 |
| --- | --- |
| `foray_procurement` | 采购主表，一单一行 |
| `foray_procurement_group` | 申请组（多对多，去重后至少一个） |
| `foray_procurement_file` | 附件 / 发票引用（`kind=1` 附件、`kind=2` 发票，发票额外允许 `pdf`） |
| `foray_procurement_approve_log` | 批复流水（含 `process_instance_id`） |
| `foray_proc_code_seq` | 编号序列，主键 `(season, cat_abbr)` |

约束里的几条硬口径：

- `code varchar(20) NOT NULL` + `UNIQUE KEY uk_foray_procurement_code (code)`——编号全局唯一。
- `purchase_date` 是**纯 `DATE`**，不补时刻、不虚构精度（与阶段 0「日期字段严格区分纯日期」一致）。
- `total_price decimal(12,2)` 是**快照列**，不是生成列：金额算法将来调整时，历史单不能被连带改写。
- 四张业务表都不带 `tenant_id`，已逐表登记进 `yudao.tenant.ignore-tables`。

---

## 3. 采购业务规则

### 3.1 编号规则

形如 `2026-DJ-0001`：赛季 - 分类缩写 - 四位流水。分类缩写固定七项：
电机 `DJ`、标准件 `BZJ`、加工件 `JGJ`、电子元器件 `DZ`、线材接插件 `XC`、
工具耗材 `GJ`、其他 `QT`（未知分类退化为 `QT`）。

取号靠行锁，不是靠"读最大号 +1"（旧实现读飞书实时整表取最大号，并发会撞号）：

```sql
SELECT season, cat_abbr, next_val FROM foray_proc_code_seq
 WHERE season = ? AND cat_abbr = ? FOR UPDATE;
```

首次取号时插入 `next_val=1` 再重读，与 `UPDATE next_val = next_val + 1` 放在同一事务里。
**改单不换号**：`update` 里显式 `setCode(null)`，赛季/分类改了也保留原编号，否则历史对账断链。

### 3.2 金额

只用 `ForayProcurementAmount.total(unitPrice, quantity)` 算：
单价为空→总价为空；数量为空→按 1；先按 2 位归一再相乘（`1.115 × 3` → `1.12 × 3 = 3.36`）；
负数与溢出抛 `IllegalArgumentException`。前端传的 `totalPrice` 一律不读。

DO 上 `totalPrice` 标了 `insertStrategy/updateStrategy = ALWAYS`——默认的 `NOT_NULL`
策略会让"清空单价"之后总价仍留着上一版的值（与阶段 2 的 `due_date` 是同一个坑）。

### 3.3 权限面

`leader_approval` 是**唯一受限列**，只有组长及以上能改，且只经由批复流程回写；
通用保存接口里 `setLeaderApproval(null)`，写不进去。删除要求组长/维护者且有附件引用检查。

| 角色 | 采购可见动作 |
| --- | --- |
| 队长 `foray_admin` | 全部 |
| 组长 `foray_leader` | 查询 / 新增 / 修改 / 批复 |
| 维护者 `foray_maintainer` | 查询 / 新增 / 修改（不含批复） |
| 队员 `foray_member` | 查询 / 新增（能录申请，不能批复） |
| 访客 `foray_guest` | 无（侧栏也没有这一项） |

---

## 4. Flowable 接入

依赖：`cn.iocoder.cloud:yudao-module-bpm-server`（两个 nacos exclusion）。
**本地仓库必须用 `-Dspring-boot.repackage.skip=true` 重装过**，否则业务类落在
`BOOT-INF/classes/` 里，classpath 扫不到，表现为启动成功但流程相关的 Bean 全缺。

两条流程定义放在 `foray-server/src/main/resources/bpmn/`：

| 流程 | key | 文件 | BPMN 内 candidateParam |
| --- | --- | --- | --- |
| 事项验收 | `foray_task_accept` | `foray_task_accept.bpmn20.xml` | `${forayRoleId:foray_leader}` |
| 采购批复 | `foray_procure_approve` | `foray_procure_approve.bpmn20.xml` | `${forayRoleId:foray_leader}` |

> `candidateParam` **必须是角色编号**：`BpmTaskCandidateRoleStrategy.validateParam`
> 走的是 `StrUtils.splitToLongSet`，写角色 code 会直接抛 `Unparseable number: "foray_leader"`。
> 所以 BPMN 里写占位符，由部署器在部署期替换成真实编号。

配置（`application.yaml`）：

```yaml
flowable:
  database-schema-update: true
  db-history-used: true
  check-process-definitions: false   # 流程走 ForayProcessDeployer，两条链路并存会重复部署
  history-level: audit
```

### 4.1 启动期幂等部署

`ForayProcessDeployer implements ApplicationRunner`：

1. 切到本工程租户（`TenantContextHolder.setTenantId(1L)`），`finally` 里清掉；
2. 逐条 `deployIfAbsent`：模型存在且 `deploymentId != null` 就跳过，否则建/补 meta 再 `deployModel`；
3. 部署失败只 `log.error`，不阻断启动（端点不可用但服务能起来，便于排查）。

部署必须填的 meta 四项：`type=10`（BPMN）、`formType=20`（CUSTOM）、`visible=true`、
`managerUserIds=[操作人]`；CUSTOM 表单还要 `formCustomCreatePath` / `formCustomViewPath`
（本工程分别是 `/tasks` 与 `/procurement`）。缺任一项都会被 `validateFormConfig` 挡回来。

### 4.2 业务侧只发起流程

`ForayTaskServiceImpl#acceptTask` 与 `ForayProcurementServiceImpl#approveProcurement`
改成只做"校验 + 发起流程"：

```java
Map<String, Object> variables = new HashMap<>();
variables.put(ForayProcessKeys.VAR_APPROVED, acceptResult.isPassed());
// 可选审批意见
createReqDTO.setProcessDefinitionKey(ForayProcessKeys.TASK_ACCEPT);
createReqDTO.setBusinessKey(String.valueOf(id));
processInstanceApi.createProcessInstance(userId, createReqDTO).checkError();
```

业务列（`accept_result` / `exec_status` / `done_time` / `leader_approval`）与两张流水表
**只由监听器回写**。这样做的理由很直白：直写 + 流程并行会让"流程还挂着、业务已通过"
这种永久不一致成为可能。

### 4.3 两个监听器

`BpmProcessInstanceStatusEventListener#onApplicationEvent` 是 `final`，且只放行与
`getProcessDefinitionKey()` 相等的流程——**一个子类只能盯一条流程**，所以是两个类：

| 监听器 | 盯的流程 | 回写 |
| --- | --- | --- |
| `ForayBpmProcessStatusListener` | `foray_task_accept` | 通过→`acceptResult=PASSED` + `execStatus=DONE` + 补 `submit_time`/`done_time`；退回→`REJECTED`；取消→`CANCELLED` |
| `ForayProcurementApproveStatusListener` | `foray_procure_approve` | 通过→`leader_approval=true`；退回/取消→`false` 并把结论落流水 |

---

## 5. 审批意见与审批人怎么取

这是本轮最隐蔽的一处。流程结束事件 `BpmProcessInstanceStatusEvent` 只带
实例号 / 状态 / 原因 / 业务键，`getReason()` 在**正常通过时是 null**——审批意见根本不在事件里。

yudao 把意见写进了 Flowable 的 `ACT_HI_COMMENT`（`BpmCommentServiceImpl#createComment`
→ `taskService.addComment`）。从这张表读的时候有两个列口径陷阱：

| 陷阱 | 实际 | 照文档写会怎样 |
| --- | --- | --- |
| `TYPE_` | yudao `BpmCommentTypeEnum` 的字符串值：`0` 评论、`1` 审批通过、`2` 不通过、`3` 取消、`4` 退回…… | 按 `TYPE_ = 'comment'` 过滤会**永远查不到** |
| 正文列 | `MESSAGE_`（varchar，已是「审批通过，原因是：xxx」成型句子） | 读 `FULL_MSG_` 会得到 longblob 乱码 |

所以监听器统一走：

```sql
SELECT MESSAGE_ FROM ACT_HI_COMMENT
 WHERE PROC_INST_ID_ = ? ORDER BY TIME_ DESC LIMIT 1;
```

审批人同理取 `USER_ID_`（实测是真实的组长编号，不是硬编码）。读失败只 `log.warn`，
不回滚业务回写——验收结论本身是流程事件给的，备注丢了不该让状态也丢。

---

## 6. 权限：BPM 原生码要单独授

`/admin-api/bpm/task/todo-page` 与 `/bpm/task/approve` 的 `@PreAuthorize` 要的是
**yudao 自己的** `bpm:task:query` / `bpm:task:update`，不是 foray 的 `foray:task:accept`。

只给 foray 码的症状：流程实例起来了、待办也分配给组长了，但组长一点进去就是
`{"code":403,"msg":"没有该操作权限"}`。

做法：`ForayGroupMappingServiceImpl` 加 `BPM_TASK_PERMISSIONS`，seed 时按 permission
查出官方菜单（实测 id=179「流程任务的查询」、180「流程任务的更新」，挂在 id=166「待办任务」下），
只追加给 `canApproveProcurement()` 与 ADMIN 的角色——队员/访客进不了审批环节，给了也是空壳。

### 6.1 审批授权面：组长只验收本组（已拍板）

审批动作与写动作的授权面是两个集合，代码里也分成两个方法：

| 动作用途 | 方法 | 判据 |
| --- | --- | --- |
| 建/改/删事项、项目 | `ForayDataScopeHelper#requireDeptWritable` | 站长/维护员可写全组；组长与队员只能写本组 |
| 验收事项 `POST /foray/task/accept` | `ForayDataScopeHelper#requireDeptApproval` | 有审批权（`canApproveProcurement()`）+ 能看见该组 |

业务口径（2026-11-29 与需求方确认）：**组长只验收本组事项**，跨组协作靠组长之间线下协调，
不通过放宽数据权限解决。实测 mec001（机械组）验收算法组事项被拒
`{"code":1100009001,"msg":"无权访问该组的数据"}`，验收本组事项成功。

分层职责：`requireDeptApproval` 管「这道门谁能进」，BPMN 的
`candidateParam="${forayRoleId:foray_leader}"` 管「流程里由谁签」。
两层任一缺失都会出现「能发起但没人能办」或「谁都能办」。

---

## 7. 实测回执

环境：本机用户态 MySQL 8.0.40 + Redis 7.4.2，`foray-server` 单进程 48080。

| 环节 | 操作 | 结果 |
| --- | --- | --- |
| 建表 | `sql/foray-procurement-schema.sql` 连跑两次 | 无报错，`show tables like 'foray_proc%'` 返回 5 张 |
| 编号 | 队员建单（电机、2026 赛季） | `code=2026-DJ-0001`，同分类下一单自动 +1 |
| 金额 | 数量 4 × 单价 128.50 | `totalPrice=514.00`（服务端算，前端不可写入） |
| 发起验收 | `POST /foray/task/accept?id=13` `{"result":1}` | `code=0`，`ACT_HI_PROCINST` 出现实例，`ACT_RU_TASK` 出现「组长验收」/`ASSIGNEE_=285` |
| 待办查询 | mec001 `GET /bpm/task/todo-page` | `total=1`，任务名「组长验收」 |
| 办结 | `PUT /bpm/task/approve` `{"id":...,"reason":"结构强度复算通过"}` | `code=0` |
| 事项回写 | `GET /foray/task/get?id=13` | `execStatus=3`（已完成）、`acceptResult=1`、`doneTime=1795948902326` |
| 事项日志 | `foray_task_accept_log` 最新行 | `comment=审批通过，原因是：复算无误，同意`、`operator_id=285` |
| 采购批复 | `POST /foray/procurement/approve?id=1` `{"result":1}` → 组长办结 | `leaderApproval=True`，`foray_procurement_approve_log` 落 `process_instance_id` |
| 总价保真 | 建单 `10 × 36.00` → 批复通过后回读 | `totalPrice=360.0`（修复前为 `NULL`，见踩坑 12） |
| 退回分支 | `PUT /bpm/task/approve` 办结一条验收（驳回走同一审批端点，结论按 `approved` 变量分流） | 事项 `acceptResult=2`、`execStatus=0`、`doneTime=null`；日志 `comment=审批不通过：原因是：…` |
| 重复批复 | 已通过的采购单再调 `approve` | `{"code":1100005009,"msg":"该采购单已提前批复过"}` |
| 跨组验收 | 组长（机械）验收算法组事项 | `{"code":1100009001}`，见 §6.1 已拍板口径 |
| 队员越权批复 | 队员调 `/foray/procurement/approve` | `{"code":403,"msg":"没有该操作权限"}` |
| 流程部署 | 连续启动两次 | 首次「部署完成」，第二次「已部署，跳过（deploymentId=...）」 |

进程定义租户：`ACT_RE_PROCDEF.TENANT_ID_=1`（不是空串，否则运行期按租户查不到）。

---

## 8. 踩坑清单

1. **`@AutoConfiguration` 类扫不到**：`ForayFeishuConfiguration` 之类若写成 `@AutoConfiguration`，
   组件扫描不到它的 `@Bean`。用 `@Configuration(proxyBeanMethods=false)` + `@EnableConfigurationProperties`。
2. **`foray.tenant.enable=false` 会毁掉整条链**：租户框架关掉后 INSERT 不带 `tenant_id`、
   取列默认值 0，用户/角色/部门/token 全部落在租户 0；而 BPM 待办按租户查，结果是
   「待办永远为空」。必须开租户 + 把 foray 业务表登记进 `ignore-tables`。
3. **`bpm_*` 表要自己建**：官方 `ruoyi-vue-pro.sql` 一条 `bpm_*` 建表语句都没有。
   补 `sql/foray-bpm-schema.sql` 时别忘了每张表都要 `tenant_id`，否则部署报
   `Unknown column 'tenant_id' in 'field list'`，而且被 `ApplicationRunner` 吞成一行 error。
4. **角色编号必须带租户查**：同一个 `code` 在不同租户各有一行，不带 `tenant_id` 会取到旧租户那条 →
   部署报「角色不存在」。
5. **部署残留要先删再重来**：首次失败会留下 `ACT_RE_MODEL.DEPLOYMENT_ID_=NULL` 的行，
   只调 `updateModelBpmnXml` 不会补 meta。清库时先删 `ACT_GE_BYTEARRAY` 再删
   `ACT_RE_MODEL`，否则 `ACT_FK_BYTEARRAY_DEPL` / `ACT_FK_MODEL_SOURCE` 报错。
6. **`MybatisPlusException: @TableId can't more than one`**：`foray_proc_code_seq` 是复合主键，
   MP 不支持，DO 上只能标一个 `@TableId`。
7. **`@Resource` 按字段名匹配**：`fileMapper` 这种名字会撞上 yudao infra 的同名 Bean，
   注入到 JDK 动态代理上直接启动失败。本工程改名为 `procurementFileMapper`。
8. **Feign 代理与本地实现双 `@Primary`**：单体里 infra 的 `@EnableFeignClients()` 会扫出
   system 的 `*Api` 代理，与本地 `*ApiImpl` 争 primary。`FeignModuleRpcRemover`
   （`BeanDefinitionRegistryPostProcessor`）在容器启动期移除这些模块内代理，一律由本地实现提供。
9. **BPM 办结要发通知**：`system_users.mobile` 为空的账号办结会报
   `{"code":1002013000,"msg":"手机号不存在"}`。本地联调账号必须补 `mobile`。
10. **权限缓存**：`system_role_menu` 改了之后要清 Redis 的 `permission*` / `user_role*` / `oauth2_*`，
    否则旧授权最长存活一个缓存周期。
11. **岗位上反查组别要用岗位编码，不是英文代号**：`system_post.code` 是 `foray-group-mec`，
    而 `ForayGroupEnum.code` 是 `MECHANICAL`。拿英文代号去比永远对不上，更糟的是
    `ofCode` 内部会抛「组代号不存在」，被 `getUserGroups` 外层的容错 catch 吞掉，
    于是**整组集合变成空集**，数据权限退化成「看不到任何组数据」——
    症状是「组长打不开任何事项」，排查时容易误判成角色或租户问题。改用
    `matchesPostCode(post.getCode())` 后 mec001 → `['MECHANICAL']`、alg001 → `['ALGORITHM']`。
12. **`updateStrategy = ALWAYS` 的列在部分更新里会被清成 NULL**：`total_price` 为了支持
    「单价清空时总价真写成 null」标了 `ALWAYS`，代价是任何部分 `updateById` 都会带上它。
    采购批复监听器只改 `leader_approval`，一开始没带回总价，结果**批复一通过对账金额就消失**
    （真库实测 `360.00` → `NULL`）。修法是部分更新前先把读到的值显式 `setTotalPrice(...)` 回去；
    凡是对 `ALWAYS` 列做部分更新，都要先问一句「这一列不写会变成什么」。

---

## 9. 未联调项与已知缺口

| 项 | 状态 |
| --- | --- |
| 真实飞书授权换码与身份绑定 | 未联调（缺 app 凭据时走 mock 登录，见 `docs/stage1-auth-and-theme.md`） |
| 数据级按组过滤的下钻（采购只看本组 + 公共） | 已实现 service 层过滤与单测，未做真库多组交叉验证 |
| docker compose 起数据层 | 未实测（本机 docker socket 权限不足，改用用户态实例，见 `docs/stage1-data.md`） |
| 前端正式路由 / 采购页面 | 未开始，仅 `web/src/portal/pages/MemberPage.vue` 一个示范页 |
| 采购附件上传的完整链路 | 表与事务守卫已就位，HTTP 上传端点未接 |
| 事项「退回后重新发起」的完整闭环 | 退回分支已实测，但退回后再次发起验收未跑通 |

---

## 10. 与 plan.md 的对应

| plan.md 要求 | 落点 |
| --- | --- |
| 物资采购（编号、金额、批复、附件） | §2 数据模型、§3 规则、§7 回执 |
| 敏感操作（采购批复、验收通过）走 BPM 流，天然留痕 | §4 流程接入、§5 意见回传 |
| 五个小组 = 五个部门；组长配部门数据权限 | §6 权限面（组解析与数据过滤见 `docs/stage2-core-business.md`） |
| 阶段 2 出口「四个模块可用，权限与规则有单测」 | §7 回执 + `tests/test_bpm_flow.py`、`tests/test_procurement.py`、`tests/test_procurement_schema.py` |

运行时注意：BPM 流程定义与 `foray_*` 表的租户口径必须一致——
进程定义 `TENANT_ID_` 是本工程租户，业务表走 `ignore-tables`。
## 11. 审批结论怎么落到网关（2026-11-30 补）

yudao 的「通过」和「退回」是两个接口——`PUT /admin-api/bpm/task/approve` 与
`PUT /admin-api/bpm/task/reject`。两者都只把任务状态写成 `BpmTaskStatusEnum`
（APPROVE=2 / REJECT=5 / RETURN=6），**不改任何流程变量**。

因此网关的 `${forayPassed}` 不能按「发起时提交的 result」写死。早先那样做的后果是：
队员提交时勾「退回」，组长点「通过」，流程走的是退回出口；反过来也一样——
顺序完全颠倒，而流程本身不报错，事项被静默标成验收通过、执行状态直接置完成。

正确做法：`ForayBpmTaskActionListener` 监听引擎的 `TASK_COMPLETED` 事件，
在待办办结的那一刻，从**任务局部变量 `TASK_STATUS`**（yudao 在
`BpmTaskServiceImpl#updateTaskStatus` 里写入，见 `setVariableLocal(id, "TASK_STATUS", status)`）
读出真实结论，再写 `forayPassed` 供网关分流。

排查时容易走偏的三步，记在这里省时间：

1. Flowable 8 里 `org.flowable.engine.delegate.TaskListener` 已经不存在，
   `DelegateTask` 搬到了 `org.flowable.task.service.delegate`。
2. `ACT_HI_ACTINST` **没有** `TASK_STATUS_` 列（对照 Flowable 文档会以为有），
   `ACT_HI_TASKINST` 也没有状态列。
3. `FlowableEngineEvent` 没有 `getEntity()`；要拿流程实例编号用 `getProcessInstanceId()`。

结论读不到时监听器 `isFailOnException()` 返回 `true` 让事务回滚——
流程停在网关、报错可见，比静默把退回记成通过要好查得多。

### 11.1 结论读不到的两个坑

**坑一：按 `executionId` 读任务局部变量永远为空。**
`taskService.setVariableLocal(id, ...)` 的 `id` 是**任务编号**，变量挂在任务自己的执行上；
而 `TASK_COMPLETED` 事件里 `getExecutionId()` 返回的是**流程实例那条执行**，两者不是同一个。
按它读必然返回 null，网关随即抛 `Unknown property used in expression: ${forayPassed}`。

可靠路径只有历史：按节点取最近一次 `ACT_HI_ACTINST`，拿到它记录的 `TASK_ID_`，
再用 `historyService.createHistoricVariableInstanceQuery().taskId(...)` 读 `TASK_STATUS`。

**坑二：历史查询不能加 `.finished()`。**
监听器是在 `taskService.complete()` 的过程中被调用的，那一刻 `ACT_HI_ACTINST` 的
`END_TIME_` 可能还没落库。加了 `.finished()` 就一条都查不到。

### 11.2 改 BPMN 必须重新部署

`deployIfAbsent` 原来的幂等判据只有「部署过 + 标题配置对」，于是**改了 BPMN 资源永远不生效**：
线上继续跑老版本定义，而日志一切正常，启动时只打印「已部署，跳过」。

实测付出的代价：把网关变量从 `approved` 改成 `forayPassed` 后重新构建、重启，
界面上的待办还是挂在 `foray_task_accept:2`（读 `approved` 的老版本），
组长一点通过就 500。

判据补成三条，其中第三条读**部署产物**（`ACT_GE_BYTEARRAY`）而不是模型草稿——
真正被执行的只有部署产物：

```java
if (existing != null && existing.getDeploymentId() != null && hasTitleSetting(existing, spec)
        && isDeployedContentCurrent(existing.getDeploymentId(), spec.resource(), bpmnXml)) { ... }
```

比较前做行级归一化（统一换行、去行首尾空白），避免 CRLF/LF 差异导致每次启动都重复部署；
但大小写、标签、属性、文本的任何改动都会触发重新部署。

> 注意：重新部署只会产生**新版本定义**，已经挂在旧版本上的流程实例不受影响。
> 改完 BPMN 后如果要验证，得把旧实例取消掉（`DELETE /admin-api/bpm/process-instance/cancel-by-admin`，
> 需 `bpm:process-instance:cancel` 权限）再重新发起。
