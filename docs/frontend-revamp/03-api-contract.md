# 03 前后端接口契约

> 范围：把「现有后端能力」逐条对齐到目标信息架构（成员侧 5 页 + 仅授权可见的管理中心），
> 标出够用/部分够用/不够，并把不够的部分写成后端可以直接照着实现的接口单。
>
> 依据：`foray-server/src/main/java/cn/foray/oa/server/controller/admin/**` 与对应 VO、
> `web/src/shared/api/foray.ts`、`web/src/portal/pages/*.vue`、
> `foray-server/src/main/resources/application.yaml`、`.ref/yudao-cloud/**`（yudao 原生端点）。
>
> 硬约束提醒：本文件**只描述契约**。前端隐藏入口不等于权限控制；任何「看起来接通」的展示都必须在
> 接口真实返回后才能渲染，否则按第 5 节降级为「待接入」。

---

## 0. 结论速览

| 结论 | 说明 |
| --- | --- |
| 目标页面 **不需要新后端就能落地** 的核心 | 个人工作台的待办聚合、采购列表/新建/编辑/删除/审批动作、日程列表与新建、考勤签到签退与本周、请假申请、账号资料与改密码 |
| **4 个功能点现有接口完全不够** | 采购审批时间线（缺操作人/时间）、采购附件与发票关联（**一个写接口都没有**）、日程接收范围预览（没有「按组取成员」的接口）、考勤排行榜（`team-week` 不返回姓名） |
| **3 个功能点后端完全没有** | 日程终端同步与送达状态、考勤多周热力图聚合、个性化偏好持久化 |
| 管理中心 5 模块 | 组织与成员 / 角色与权限 / 审批配置 / 通知发布 / 操作审计 —— yudao 原生有底座，但 **foray 角色没有被授予任何 `system:*` 权限码**，且 foray 业务接口 **0 个 `@OperateLog`**，直接复用会「点进去 403」「审计页空表」 |
| 一个必须纠正的旧说法 | 采购 `approve-logs` **不返回**操作人与时间，只返回 `result / comment / processInstanceId`。目标页的时间线要么补字段，要么只能显示「结论 + 意见」 |
| 最便宜的三个后端改动（收益/成本比最高） | ① `workbench/summary.items` 补项目名与负责人；② `team-week.members` 补昵称；③ `approve-logs` 补操作人与时间。三处都是「已有数据、只是没拼」，不动统计口径 |

---

## 1. 契约基线（所有页面共用，写新接口必须遵守）

### 1.1 传输与封装

| 项 | 约定 | 出处 |
| --- | --- | --- |
| 前缀 | 全部 `/admin-api`；前端 `forayFetch` 自动补前缀，页面里写 `/procurement/page` 这种相对路径 | `web/src/shared/element/theme.ts:26-42` |
| 请求头 | `Content-Type: application/json`、`tenant-id: 1`、`Authorization: Bearer <token>` | 同上 |
| 响应信封 | `{ code: number, msg: string, data: T }`；`code !== 0` 时前端抛 `Error("[code] msg")`，**页面必须 catch 并展示 msg** | 同上 |
| 分页 | 请求 `pageNo` / `pageSize`（yudao `PageParam`）；响应 `{ total: number, list: T[] }` | yudao |
| 空值 | 后端字段可能为 `null`，前端不得用 `!== undefined` 判空 | `foray.ts` 各格式化函数 |

### 1.2 日期与时间的两种序列化方向（最容易踩的坑）

`application.yaml:38-43` 开了 `spring.jackson.serialization.write-dates-as-timestamps: true`，所以：

| Java 类型 | 响应（JSON） | 请求（query 参数） | 请求（body） |
| --- | --- | --- | --- |
| `LocalDateTime` | **epoch 毫秒数字**，如 `1793000000000` | `@DateTimeFormat(iso = DATE_TIME)` → `"2026-11-30T18:30:00"`（**不是毫秒**） | 毫秒数字 |
| `LocalDate` | **三元数组** `[2026,11,30]` | `@DateTimeFormat(iso = DATE)` → `"2026-11-30"` | 三元数组或按 VO 注解 |
| `Long`（业务时间边界） | 毫秒数字 | — | — |

现存不对称实例（照抄即可，别"统一成毫秒"）：

- `GET /foray/schedule/overlapping?from=&to=` 用的是 **ISO.DATE_TIME 字符串**；
- `GET /foray/attendance/my-week?week=` 用的是 **`YYYY-MM-DD` 字符串**；
- `POST /foray/schedule/create` 的 `startTime` 是 **毫秒数字**。

前端已有换算工具：`localInputToMillis` / `millisToLocalInput` / `dateArrayText` / `dateArrayToInput` / `inputToDateArray`（`foray.ts`）。新增接口若引入第三种格式，等于给自己埋一个 bug。

### 1.3 权限与错误码

| 场景 | 返回 | 前端处理 |
| --- | --- | --- |
| 未登录 / token 过期 | `code=401`（HTTP 200，`GlobalErrorCodeConstants.UNAUTHORIZED`） | 清会话、回登录页 |
| 缺权限码（`@PreAuthorize` 拦住） | `code=403`「没有该操作权限」 | 提示无权限，**不是**"网络错误" |
| 跨组读/写、组外数据 | `1100009001`「无权访问该组的数据」（`NO_DATA_PERMISSION`） | 提示并回到列表，不要重试 |
| 只读角色执行写动作（如维护员跨组写） | `1100009002`「当前角色对该数据只有只读权限」 | 按钮置灰 + 说明「本组只读」 |
| 日程归属空 | `1100004006`（`SCHEDULE_GROUP_REQUIRED`） | 表单内联校验：至少选一个组 |
| 采购已批复 | `1100005009`（`PROCUREMENT_ALREADY_APPROVED`） | 刷新详情，禁用批复按钮 |

**前端判据必须两段式**：先看 `code`，再看业务码前缀 `1100009xxx`（数据范围）。把 403 与 1100009001 混为「无权限」会让「跨组只读」和「角色不够」两种完全不同的处置被同一条文案覆盖。

---

## 2. 现有能力 → 目标页面映射表

判定口径：**够用** = 现有接口零改动即可支撑该功能点的完整交互；**部分够用** = 要少字段/缺筛选/缺姓名等改造；**不够** = 接口不存在或无可用替代。

### 2.1 个人工作台（目标页 1/5）

| 功能点 | 现有接口 | 关键请求/响应字段 | 判定 |
| --- | --- | --- | --- |
| 待办清单 | `GET /foray/workbench/summary` | `items[]{id,name,projectId,execStatusLabel,priority,dueBoundary,dueDateOnly,overdue,dueSoon}` | **部分够用**：`items` 里**没有项目名、没有负责人**，只有 `projectId`；页面要么显示裸 `#projectId`，要么逐条再请求一次 `/project/get`（N+1） |
| 逾期/临期/缺截止计数 | 同上 | `summary{openCount,overdueCount,dueSoonCount,missingDueCount,nextDueBoundary,sampledAt}` | **够用**（计数与边界由服务端算好，见 §4.1） |
| 本周工时 | 同上 | `attendance{weekStart,hours,ok,onLeave,anomalyCount,settled}` | **够用** |
| 待我批复的采购数 | 同上 | `pendingProcurementCount` | **够用**（仅计数，点进去用 §2.2 的列表） |
| 风险提示条 | 同上 | `risks[]{kind,kindLabel,count,hint}` | **够用** |
| 卡片布局持久化 | — | — | **不够**（无偏好接口，见 P1-6） |
| 通知未读入口 | `GET /system/notify-message/get-unread-count`（yudao 原生，无权限码） | 返回 `Long` | **够用**（前提是通知发布侧已接通，见 P0-7） |

### 2.2 采购（目标页 2/5）

| 功能点 | 现有接口 | 关键请求/响应字段 | 判定 |
| --- | --- | --- | --- |
| 列表 + 分页 | `GET /foray/procurement/page` | 请求 `{name,season,category1,purchased:Boolean,invoiceDone:Boolean,pageNo,pageSize}`；响应 `PageResult<ForayProcurementRespVO>` | **够用** |
| 我的申请 / 待我批复 两个视图 | 同上 | — | **不够**：`PageReqVO` 没有 `purchaserUserId`、没有 `leaderApproval`、没有「审批中」筛选（见 P0-2） |
| 新建 | `POST /foray/procurement/create` | `{name@NotBlank, purchaseLink, purpose, purchased, invoiceDone, season@NotBlank, category1@NotBlank, category2, purchaseDate:LocalDate, unitPrice:BigDecimal, quantity:BigDecimal, purchaserUserId, groupDeptIds@NotNull}` | **够用**（表单校验口径：`season` 只能取 `2026赛季/2027赛季/2028赛季`，`category1` 七选一） |
| 编辑 | `PUT /foray/procurement/update` | 同上 + `id` | **部分够用**：`leaderApproval` **不在 SaveReqVO 里**，编辑永远改不到审批列（这正是 `PROCUREMENT_LEADER_APPROVAL_FORBIDDEN` 的落点），前端必须把审批列渲染为只读 |
| 删除 | `DELETE /foray/procurement/delete?id=` | — | **够用** |
| 详情 | `GET /foray/procurement/get?id=` | `{code,leaderApproval,unitPrice,quantity,totalPrice,purchaserName,groupNames,attachmentFileIds,invoiceFileIds,canApprove,...}` | **部分够用**：`attachmentFileIds` / `invoiceFileIds` 只有 id，**没有文件名、没有下载地址**（见 P0-3） |
| 审批（通过/退回） | `POST /foray/procurement/approve?id=` + `{result:1\|2, comment, processInstanceId}` | — | **够用**（注意：必然起一条 Flowable 流程 `foray_procure_approve`，`leaderApproval` 由流程结束监听器回写，前端不得本地直接改） |
| **采购申请与审批时间线** | `GET /foray/procurement/approve-logs?id=` | 实际返回 `List<{result,comment,processInstanceId}>` | **不够**：DO 里明明有 `operatorId`、`operateTime`（表 `foray_procurement_approve_log`），VO 没带出来 → 时间线无法显示「谁、什么时候、结论、意见」。且没有「审批中」节点（流程运行中时无任何返回）。见 P0-1 |
| **发票关联** | 无 | — | **完全不够**：`foray_procurement_file` 表有 `file_id`/`kind=2`，但**没有任何接口能新增、删除、列出附件**；`SaveReqVO` 也没有 `attachmentFileIds`。见 P0-3 |
| 审批权限提示 | `/get` 里的 `canApprove` | `Boolean` | **够用**（服务端按角色判定，前端不得自行按 role 推断） |

### 2.3 日程（目标页 3/5）

| 功能点 | 现有接口 | 关键请求/响应字段 | 判定 |
| --- | --- | --- | --- |
| 列表 + 分页 | `GET /foray/schedule/page` | `{name,projectId,kind,status,startFrom,startTo,pageNo,pageSize}`；响应 `{id,name,startTime,endTime,allDay,kind,location,projectId,projectName,status,statusText,groupDeptIds,participantUserIds,description,...}` | **够用** |
| 时间轴/日历视图 | `GET /foray/schedule/overlapping?from=&to=` | `from`/`to` 为 **ISO.DATE_TIME 字符串** | **够用** |
| 新建 | `POST /foray/schedule/create` | `{name,startTime:毫秒,allDay,status:1,groupDeptIds:Long[],participantUserIds:Long[],kind,location,projectId,description}` | **部分够用**：见下两行 |
| 组归属选择 | `GET /foray/me/depts` | `Map<中文组名, deptId>` | **够用**（只返回可见组；前端须用 `FORAY_GROUPS` 固定顺序渲染，见现有 `SchedulePage` 的 `deptOptions`） |
| **接收范围预览** | — | — | **不够**：可见性规则是「组命中 **或** 本人是参与人」，但**没有任何接口能把 `groupDeptIds` 展开成成员名单**，也没有参与人选择器。用户点「谁能看到这条日程」时前端无从计算。见 P0-4 |
| **日程终端同步状态** | 无 | — | **完全不够**：无投递表、无回执、无通道。见 §3.3，本期只能诚实显示「未接入」 |
| 参与人指定 | `POST /foray/schedule/create` 的 `participantUserIds` | `List<Long>` | **部分够用**：字段能收，但没有取人接口（同上 P0-4）；且现有前端 `SchedulePage` **根本没有发这个字段** |
| 删除/编辑 | `DELETE /foray/schedule/delete?id=`、`PUT /foray/schedule/update` | — | **够用**（跨组写会 1100009001，只读角色 1100009002） |

### 2.4 考勤（目标页 4/5）

> ⚠️ 前置冲突：`ForayMenuCatalog` 的 `MEMBER_MENUS` **不含 `/attendance`**，而目标 IA 把考勤列为成员侧一级页。
> 这不是接口问题，是菜单与角色口径问题，必须在 IA 文档与 `ForayMenuCatalog` 同步改，否则「队员能看到考勤入口」与 seed 授权不一致。

| 功能点 | 现有接口 | 关键请求/响应字段 | 判定 |
| --- | --- | --- | --- |
| 当前是否在岗 | `GET /foray/attendance/open` | `{id,userId,checkInAt,checkOutAt,remark,closed}` 或 `null` | **够用** |
| 签到/签退 | `POST /foray/attendance/check-in` / `check-out` | body 可空 `{remark,clientTime}` | **够用**（错误码 1100006001/1100006002 必须落到按钮文案） |
| 我的本周 | `GET /foray/attendance/my-week?week=YYYY-MM-DD` | `{userId,weekStart,weekEnd,hours,weekBase,weekHours,threshold,ok,onLeave,leaveDays,anomalyCount,lastWeekHours,lastWeekOk,settledHours,days[]{day,weekday,hours,spans,closedSessions,openSessions,firstCheckInAt,lastCheckOutAt,onLeave,abnormal,dutyUserIds}}` | **够用** |
| 团队本周 | `GET /foray/attendance/team-week?deptId=&week=&includeEmpty=` | `members: ForayAttendanceWeekRespVO[]` | **部分够用**：`members[]` **只有 `userId`，没有昵称/头像** → 页面只能显示 `#12345`。见 P0-5 |
| **考勤热力图（多周）** | 无聚合接口；`my-week`/`team-week` 都只覆盖一周 | — | **不够**（团队版更不够）。个人版可用「前端循环 N 周」降级，见 §5 |
| **考勤排行榜** | 无 | — | **不够**（无排序、无姓名、无跨组口径）。最小实现是「前端按 `hours`/`ok` 排序」+ 「后端补姓名」= P0-5 + §5 降级 |
| 请假申请 | `POST /foray/attendance/leave/save` | `{userId?（代录，仅队长/维护员）, leaveDate:LocalDate@NotNull, kind:1事假/2病假/3公出/4其他@NotNull, reason}` | **够用** |
| 请假删除 | `DELETE /foray/attendance/leave/delete?userId=&leaveDate=` | — | **够用**（仅本人；代录他人时越权为 `1100006008`「目标人员不在可见范围内」） |
| **请假明细（我的）** | `GET /foray/attendance/leave/my-list?beginDate=&endDate=` | `{id,userId,leaveDate,kind,reason}` | **够用**（左闭右开；`kind` 中文映射由前端常量负责） |
| **请假明细（团队）** | `GET /foray/attendance/leave/team-list?deptId=&beginDate=&endDate=` | 同上，多条不同 `userId` | **部分够用**：无姓名、无「谁代录」。见 P1-3 |
| **异常明细** | 散在 `my-week.days[].abnormal` / `anomalyCount` | `Boolean` / `Integer` | **部分够用**：只有一个聚合布尔「签到未签退」，**没有异常分类**（缺勤/迟到/未签退/节假日），团队维度只能逐个成员翻。见 P1-3 |
| 值日表 | `GET /foray/duty/list`、`GET /foray/duty/roster?beginDate=&endDate=`、`POST /foray/duty/save`、`DELETE /foray/duty/delete?id=` | roster 返回 `Map<LocalDate, List<Long>>` | **部分够用**：roster 是 `userId` 列表，无姓名（同 P0-5 的解法） |
| 周结算 | `POST /foray/attendance/settle?week=` | 返回 `Integer` 条数 | **够用**（错误 1100006011「本周未结束」） |

### 2.5 设置（目标页 5/5）

| 功能点 | 现有接口 | 关键请求/响应字段 | 判定 |
| --- | --- | --- | --- |
| **账号资料（读）** | `GET /system/user/profile/get`（yudao 原生，无 `@PreAuthorize`） | `{id,username,nickname,email,mobile,sex,avatar,loginIp,loginDate,createTime,roles[],dept{...},posts[]}` | **够用** |
| **账号资料（改）** | `PUT /system/user/profile/update` | `{nickname,email,mobile,sex,avatar}` | **够用**（注意只这四个 + 头像；部门/角色/岗位不可自改） |
| 头像上传 | `POST /infra/file/upload`（yudao 原生，multipart，无 `@PreAuthorize`） | 响应 `String`（文件 URL） | **够用**（返回 URL 直接写回 `avatar`） |
| **安全设置：改密码** | `PUT /system/user/profile/update-password` | `{oldPassword,newPassword}` | **够用** |
| 安全设置：登录历史 | `GET /system/login-log/page`（yudao 原生） | 需 `system:login-log:query` | **部分够用**：权限码未授予 foray 角色 → 见 P0-8 的授权缺口 |
| 安全设置：飞书绑定状态 / 二次验证 | 无 | — | **不够**（见 P2-1） |
| **个性化偏好** | 无 | — | **完全不够**：全仓无 `preference` 表、无字段。见 P1-6（先 localStorage 降级 + 明确标注「仅本机」） |
| 主题 | 常驻深色，无切换 | — | **够用**（本期不做主题切换，符合设计约束） |

### 2.6 管理中心（仅授权可见，5 模块）

> 关键前提：yudao 原生 `/system/*` 全部走 `system:*` 权限码，而 `ForayGroupMappingServiceImpl` 的 seed
> **只授 `foray:*` 与 BPM 待办码**。`foray_admin` 角色调 `/system/user/page` 会拿到 **403**。
> 所以「复用原生」与「新增 foray 聚合接口」是两条互斥路线，必须先定一条（见 P0-8 / P0-9）。

| 模块 | 可复用能力 | 缺什么 | 判定 |
| --- | --- | --- | --- |
| 组织与成员 | `GET /system/dept/list`（`system:dept:query`）、`GET /system/user/page`（`system:user:query`）、`GET /system/user/simple-list?deptId=`（**无权限码**） | ① 权限码未授予 foray_admin；② 原生返回的是 yudao 用户表口径，**没有 foray 的 5 角色**（`ForayRoleEnum` → `foray_admin/leader/maintainer/member/guest` 的映射在 `system_role` 里），页面无法显示「这个人是什么战队角色」 | **部分够用** → 见 P0-8 |
| 角色与权限 | `GET /system/role/page`、`GET /system/permission/list-role-menus`、`POST /system/permission/assign-role-menu`（均 `system:*`） | ① 权限码未授予；② 前端需要的是「菜单 × 动作码」矩阵，原生接口返回的是「roleId → menuId 集合」，**menuId ↔ 动作码 的映射只有后端 seed 知道** | **不够** → 见 P1-4（本期建议只读） |
| 审批配置 | `GET /bpm/model/list`（**无 `@PreAuthorize`**）、`POST /bpm/model/create|update|deploy|update-state`（`bpm:model:*`）、`/bpm/process-definition/*` | 建模器（BPMN 画布）不是本仓库能力；且 foray 的流程定义 key 固定两条（`foray_task_accept`、`foray_procure_approve`） | **只读够用 / 写不建议做**（见 §3.3） |
| 通知发布 | 读：`GET /system/notify-message/my-page`、`/get-unread-count`、`PUT /update-read`、`/update-all-read`（均无权限码）<br>发：**`/system/notify-message` 没有发送接口**，只有 `POST /system/notify-template/send-notify`（`system:notify-template:send-notify`，需先有模板） | 面向「按组/按人发一条通知」的发布接口不存在 | **读写分裂：读够用，写不够** → 见 P0-7 |
| 操作审计 | `GET /system/operate-log/page`（`system:operate-log:query`） | foray 后端 **0 个 `@OperateLog` 注解**（`grep -c` = 0）→ 审计表里没有 foray 业务操作，页面必然是空表 | **不够** → 见 P0-9 |

### 2.7 旧页面功能的去向（不丢功能）

| 旧页面 | 有价值的功能 | 去处 | 接口是否够用 |
| --- | --- | --- | --- |
| `/overview` 总览 | 四块聚合、完成率、金额合计 | 个人工作台顶部「团队概览」折叠区 + 管理中心概览 | **够用**（`GET /foray/overview/summary`，`allGroups/visibleDeptIds` 必须用来显示「当前可见范围」） |
| `/projects` 项目 | 项目列表、进度百分比 | 个人工作台「我的项目」或采购/日程的项目选择器 | **够用**（`/project/page`、`/project/get`；`percent` 由服务端算） |
| `/tasks` 事项 | 事项列表、受理、改截止 | 个人工作台待办 + 项目详情抽屉 | **够用**（`/task/page`、`POST /task/accept`、`PUT /task/due`） |
| `/quality` 数据质量 | 迁移体检、待重传附件清单 | 管理中心「数据质量」（仅站长/维护员） | **够用**（`/migration/quality`、`/migration/report`、`/migration/issue/list`、`PUT /migration/issue/resolve`） |
| `/overview` 待办 → BPM | 从 BPM 待办直达业务详情 | 通知/待办中心 | **够用**（`GET /foray/process/target?processInstanceId=`） |

---

## 3. 缺失接口清单

编号规则：`P0` 必须新增（阻塞目标页面）、`P1` 可后补（先降级、后补接口）、`P2` 可后补（体验项）。
所有新增接口的字段类型遵循 §1.2：`LocalDateTime` → 毫秒数字，`LocalDate` → 三元数组，请求体里的时间字段 → 毫秒数字。

### 3.1 必须新增（P0）

#### P0-1 采购审批时间线补全（改造现有接口）

| 项 | 内容 |
| --- | --- |
| 用途 | 时间线要显示「谁 / 什么时候 / 结论 / 意见」，并区分「审批中」节点 |
| 方法 + 路径 | `GET /admin-api/foray/procurement/approve-logs?id={procurementId}`（**改返回类型，路径不变**） |
| 权限码 | `foray:procurement:query`（沿用） |
| 受影响页面 | 采购详情/审批抽屉；工作台「待我批复」入口 |

请求：无变化（`id` 为采购单主键）。

响应：`List<ForayProcurementApproveLogRespVO>`，按 `operateTime` 倒序：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `id` | `Long` | 流水主键 |
| `procurementId` | `Long` | 采购单主键 |
| `result` | `Integer` | 1 通过 / 2 退回 / 3 取消 |
| `resultText` | `String` | 服务端给中文（`通过/退回/取消`），前端不再自己映射 |
| `comment` | `String` | 审批意见，可空 |
| `operatorId` | `Long` | 操作人（`operator_id`，已有列） |
| `operatorName` | `String` | **需后端解析**（`ForayProcurementOrgResolver.getUserNames` 已有能力） |
| `operateTime` | `LocalDateTime` → 毫秒 | 已有列 `operate_time` |
| `processInstanceId` | `String` | 可空 |
| `pending` | `Boolean` | 新增的**虚拟行**：当 `leader_approval` 仍为待批复且流程未结束时，返回 `true`，其余行为 `false` |

> 说明：`leader_approval` 与流水由 `ForayProcurementApproveStatusListener` 在**流程结束**时回写，
> 因此「审批中」这一段在流水表里没有记录，必须由服务层合成一行虚拟节点，否则时间线会从「提交」直接跳到「通过」。

#### P0-2 采购列表的「我提交的 / 待我批复 / 审批中」视图（改造现有接口）

| 项 | 内容 |
| --- | --- |
| 用途 | 个人工作台与采购页的两个 tab 都要求按人/按状态筛 |
| 方法 + 路径 | `GET /admin-api/foray/procurement/page`（**扩 `ForayProcurementPageReqVO`**） |
| 权限码 | `foray:procurement:query` |
| 受影响页面 | 采购页、个人工作台 |

新增请求字段（全部可空，均 `and` 组合）：

| 字段 | 类型 | 语义 |
| --- | --- | --- |
| `purchaserUserId` | `Long` | 等于该申请人的单 |
| `leaderApproval` | `Boolean` | `null` = 只看未批复；`true` = 已通过 |
| `approvePending` | `Boolean` | `true` = 有运行中的 `foray_procure_approve` 流程 |
| `mine` | `Boolean` | `true` = 默认当前登录人（**服务端取登录态，不接受前端传 userId**） |

响应侧同时给 `ForayProcurementRespVO` 补两个字段：`approvePending: Boolean`、`approveProcessInstanceId: String`。

> 不要把 `mine` 做成前端传 userId 的入参——那等于把越权入口交给前端。

#### P0-3 采购附件与发票关联（新增 3 个接口）

| 项 | 内容 |
| --- | --- |
| 用途 | 发票与补充图片的挂载、删除、列表；`kind=2` 允许 pdf（现有 `PROCUREMENT_FILE_KIND_INVALID` 已定口径） |
| 权限码 | 读 `foray:procurement:query`；写 `foray:procurement:update`（**服务层再按 `requireProcurementWritable` 判本人/本组**） |
| 受影响页面 | 采购详情附件区、新建/编辑表单、审批抽屉（看发票附件） |

**P0-3a 上传并登记（`fileId` 与 `url` 一次拿全）**

`POST /admin-api/foray/procurement/file/upload`（`multipart/form-data`）

| 参数 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `file` | `MultipartFile` | 是 | 图片：`jpg/jpeg/png/webp`；`kind=2` 额外允许 `pdf` |
| `kind` | `Integer` | 是 | 1 图片补充 / 2 发票 |
| `procurementId` | `Long` | 否 | 有值时上传即挂载；无值时只返回 `fileId`（供「先建单后挂附件」） |

响应：`{ fileId: Long, url: String, name: String, size: Long, kind: Integer }`

> 为什么不能直接用 yudao 的 `POST /infra/file/upload`：它返回的是**文件 URL 字符串（`CommonResult<String>`）**，
> 而 `foray_procurement_file.file_id` 要的是 **`infra_file.id`（`Long`）**。两个口径对不上，
> 前端拿到 URL 后无法反查 id，只能靠后端在同一个事务里给出 `fileId`。

**P0-3b 挂载 / 解绑**

| 方法 + 路径 | 请求体 | 响应 | 权限码 |
| --- | --- | --- | --- |
| `POST /foray/procurement/file/save` | `{ procurementId: Long, kind: Integer, fileId: Long }` | `Long`（附件行主键） | `foray:procurement:update` |
| `DELETE /foray/procurement/file/delete?id={id}` | — | `Boolean` | `foray:procurement:update` |

**P0-3c 列表**

`GET /foray/procurement/file/list?procurementId={id}` → `List<{ id: Long, procurementId: Long, kind: Integer, fileId: Long|null, fileName: String|null, fileUrl: String|null, legacyName: String|null, downloadable: Boolean }>`

- `fileId` 为空但 `legacyName` 有值 → 迁移占位行，`downloadable=false`，前端显示「附件需重传」（`/migration/quality` 已有同一口径，别在采购页另造一套文案）。
- `fileUrl` 由服务端拼 `infra` 下载地址（`/admin-api/infra/file/{configId}/get/**` 是 `@PermitAll`），前端不自行拼。

#### P0-4 按可见组取成员（新增 1 个接口，日程/采购/考勤三页共用）

| 项 | 内容 |
| --- | --- |
| 用途 | ① 日程「接收范围预览」与参与人选择；② 采购申请人选择；③ 考勤排行榜与值日表的姓名解析；④ 管理中心成员列表的轻量版 |
| 方法 + 路径 | `GET /admin-api/foray/group/members?deptId={可选}` |
| 权限码 | `foray:schedule:query`（**取最宽的那个已授码**，避免为一个读接口再造新码；若要专码，用 `foray:group:query` 并授给全部 5 角色除 GUEST） |
| 受影响页面 | 日程（新建/详情）、采购（申请人）、考勤（排行榜/团队视图）、管理中心（只读兜底） |

响应：`List<{ userId: Long, nickname: String, avatar: String|null, deptId: Long|null, deptName: String|null }>`

约束（**必须在服务端强制，不能靠前端过滤**）：

1. `deptId` 省略 → 返回调用者**全部可见组**的成员（去重）；`deptId` 指定 → 只返回该组，且该组必须在 `viewableGroups` 内，否则 **`1100009001`**；
2. **GUEST 只返回自己所在组的成员**，不返回跨组名单（访客不该拿到全队通讯录）；
3. 只返回 `status = 启用` 的用户；
4. **不要**把 yudao 的 `GET /system/user/simple-list?deptId=` 当作长期方案：它没有 `@PreAuthorize`，
   任何登录用户都能拉到全租户人员，等于绕过组边界。

#### P0-5 考勤团队视图补姓名（改造现有接口）

| 项 | 内容 |
| --- | --- |
| 用途 | 团队周表、排行榜、值日表都只有 `userId`，页面无法显示人名 |
| 方法 + 路径 | `GET /admin-api/foray/attendance/team-week`（**扩 `ForayAttendanceWeekRespVO`**） |
| 权限码 | `foray:attendance:team` |
| 受影响页面 | 考勤页（团队 tab）、考勤排行榜、值日表 |

新增响应字段（`members[]` 内，与 `userId` 同级）：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `nickname` | `String` | 成员昵称 |
| `avatar` | `String\|null` | 头像 URL，可为空 |
| `changed` | `Boolean` | 相对上周是否有变化（`hours != lastWeekHours \|\| ok != lastWeekOk`），**仅作展示提示，不用于排序** |

同时给 `GET /foray/duty/roster` 的返回增加名字解析：`Map<LocalDate, List<{ userId: Long, nickname: String }>>`
（若是破坏性改造不划算，另给 `GET /foray/duty/roster-detail?beginDate=&endDate=`，权限 `foray:duty:query`）。

#### P0-6 工作台待办补项目名与负责人（改造现有接口）

| 项 | 内容 |
| --- | --- |
| 用途 | 待办卡片要显示「项目名 · 负责人」，避免 N+1 |
| 方法 + 路径 | `GET /admin-api/foray/workbench/summary`（**扩 `ForayWorkbenchRespVO.WorkbenchItem`**） |
| 权限码 | `foray:task:query` |
| 受影响页面 | 个人工作台 |

新增字段：`projectName: String|null`、`ownerNames: List<String>`（`ownerUserIds` 解析后的昵称，超过 3 个由前端折叠，但服务端不再给 id）。

> 只加字段、不改 `openCount/overdueCount` 等任何计数，符合「不得修改后端业务统计口径」。
> 实现上 `ForayProcurementOrgResolver.getUserNames` 已有能力，直接复用。

#### P0-7 通知发布（新增 2 个接口）

| 项 | 内容 |
| --- | --- |
| 用途 | 管理中心「通知发布」+ 成员侧未读入口；存量为零，必须新建 |
| 权限码 | `foray:notify:publish`（授 `foray_admin`；若要组长也发，授 `leader`） |
| 受影响页面 | 管理中心-通知发布；个人工作台未读角标 |

**P0-7a 发布**

`POST /admin-api/foray/notify/publish`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `title` | `String`（≤100） | 是 | 站内信标题 |
| `content` | `String`（≤2000） | 是 | 正文 |
| `scope` | `Integer` | 是 | 1 全员 / 2 指定组 / 3 指定人 |
| `deptIds` | `List<Long>` | `scope=2` 必填 | 必须是调用者可见组，否则 `1100009001` |
| `userIds` | `List<Long>` | `scope=3` 必填 | 必须落在可见组内，否则 `1100009001` |
| `bizType` | `String` | 否 | 如 `procurement`，用于回链 |
| `bizId` | `Long` | 否 | 与 `bizType` 配对 |

响应：`{ messageCount: Integer, recipientCount: Integer }`（批量发送，**不要**返回单条 id 让前端猜）。

实现建议：走 yudao 的 `NotifyMessageService.sendSingleMessage(userId, ADMIN, templateCode, params)`，
模板 `foray-notify`（字段 `title`/`content`/`bizType`/`bizId`），避免自建表；若不愿引入模板，则新建 `foray_notify` 表 + `GET /foray/notify/my-page`，此时必须同时替换 §2.1 的未读入口。

**P0-7b 已发列表**

`GET /admin-api/foray/notify/sent?pageNo=&pageSize=` → `PageResult<{ id: Long, title: String, scopeText: String, recipientCount: Integer, operatorName: String, sentAt: 毫秒 }>`

读取侧**不需要**新接口：`GET /system/notify-message/my-page`、`/get-unread-count`、`PUT /update-read`、`/update-all-read` 都用 yudao 原生（均无 `@PreAuthorize`，只作用于当前登录人）。

#### P0-8 管理中心「组织与成员」（新增 1 个聚合接口 + 授权补齐）

| 项 | 内容 |
| --- | --- |
| 用途 | 显示「部门树 + 成员 + 该成员的 foray 角色」，yudao 原生返回没有 foray 角色 |
| 方法 + 路径 | `GET /admin-api/foray/admin/members?deptId=&keyword=&pageNo=&pageSize=` |
| 权限码 | 新增 `foray:admin:member:query`，只授 `foray_admin` |
| 受影响页面 | 管理中心-组织与成员 |

响应：`PageResult<{ userId: Long, username: String, nickname: String, avatar: String|null, deptId: Long|null, deptName: String|null, roleCode: String, roleName: String, status: Integer, createTime: 毫秒 }>`

附带 `GET /admin-api/foray/admin/depts` → `List<{ id: Long, name: String, parentId: Long, memberCount: Integer }>`（同权限码）。

> 角色码形如 `foray_admin/foray_leader/foray_maintainer/foray_member/foray_guest`（`ForayRoleEnum.getSystemRoleCode()`）。
> 写操作（新增成员/改角色）本期**不做**（见 §3.3）：yudao 原生的 `system:user:create` 等要么补授、要么走新接口，两条都得先定治理口径。

#### P0-9 操作审计可查（改造 + 授权，不是新接口）

| 项 | 内容 |
| --- | --- |
| 用途 | 管理中心「操作审计」页要有数据 |
| 做法 | ① 给 foray 全部写接口补 `@OperateLog(type = ..., subType = ..., action = "…#updateProcurement")`；② 给 `foray_admin` 角色补授 `system:operate-log:query`（seed 里显式追加，仍走「只增不减」的并集写法） |
| 方法 + 路径 | 复用 `GET /admin-api/system/operate-log/page?pageNo=&pageSize=&userId=&beginTime=&endTime=` |
| 权限码 | `system:operate-log:query`（**必须补授给 foray_admin**，否则 403） |
| 受影响页面 | 管理中心-操作审计 |

响应关键字段（yudao `OperateLogRespVO`）：`id/traceId/userId/userType/type/typeName/subType/subTypeName/action/bizId/bizType/module/operateTime(毫秒)/duration/resultCode/resultMsg`。

> 替代方案（不推荐）：自建 `foray_audit_log` 表 + `GET /foray/admin/audit`。多一份日志实现，且和 yudao 的
> 操作日志口径不一致，排查问题时要查两处。

### 3.2 可后补（P1）

| 编号 | 用途 | 方法 + 路径 | 请求 / 响应字段 | 权限码 | 受影响页面 |
| --- | --- | --- | --- | --- | --- |
| P1-1 | 考勤多周热力图聚合 | `GET /foray/attendance/heatmap?weeks={1..26}&deptId=`（省略 `deptId` = 本人） | 请求 `weeks: Integer(默认 12)`、`deptId: Long?`；响应 `{ weekStart: LocalDate, weeks: [{ weekStart: LocalDate, hours: BigDecimal, ok: Boolean, anomalyCount: Integer, days: [{ day: LocalDate, hours: BigDecimal, abnormal: Boolean, onLeave: Boolean, dutyUserIds: Long[] }] }] }` | 本人 `foray:attendance:query`；带 `deptId` 时 `foray:attendance:team` | 考勤页（热力图 tab） |
| P1-2 | 考勤排行榜（服务端口径） | `GET /foray/attendance/ranking?deptId=&week=&metric=` | 请求 `metric: hours\|ok\|anomaly`；响应 `{ deptId, weekStart, threshold: BigDecimal, rows: [{ rank: Integer, userId: Long, nickname: String, hours: BigDecimal, ok: Boolean, onLeave: Boolean, anomalyCount: Integer, lastWeekHours: BigDecimal, deltaHours: BigDecimal }] }`，**排序与 `rank` 由服务端给**（否则前端各自排序，同分不同序） | `foray:attendance:team` | 考勤页（排行榜 tab） |
| P1-3 | 请假与异常明细（团队） | `GET /foray/attendance/anomalies?week=&deptId=` | 响应 `[{ userId: Long, nickname: String, day: LocalDate, kind: Integer(1 未签退 / 2 无记录 / 3 请假跨日), kindText: String, checkInAt: 毫秒, checkOutAt: 毫秒, hours: BigDecimal }]`；并给 `leave/team-list` 的 `ForayAttendanceLeaveRespVO` 补 `nickname: String`、`kindText: String` | `foray:attendance:team` | 考勤页（明细/异常 tab） |
| P1-4 | 角色权限矩阵（只读） | `GET /foray/admin/role/matrix` | 响应 `[{ roleCode: String, roleName: String, features: [{ featureKey: String, featureName: String, actions: [{ action: String, permission: String, granted: Boolean }] }] }]` | `foray:admin:role:query`（只授 `foray_admin`） | 管理中心-角色与权限 |
| P1-5 | 角色权限矩阵（写） | `POST /foray/admin/role/matrix` | 请求 `{ roleCode: String, grants: [{ permission: String, granted: Boolean }] }`；响应 `Boolean` | `foray:admin:role:write` | 同上（**本期不做**，先靠 seed 幂等） |
| P1-6 | 个性化偏好持久化 | `GET` / `PUT /foray/me/preference` | `{ defaultLandingHref: String(默认"/"), pageSize: Integer(10..100), denseMode: Boolean, weekStartsOn: Integer(1), showCompleted: Boolean, workbenchCardOrder: List<String> }`，存 `foray_user_preference(user_id PK)` | 无（仅本人，服务端取登录态） | 设置页、个人工作台 |
| P1-7 | 日程接收范围预览（服务端算） | `GET /foray/schedule/viewers?id=` | 响应 `{ scheduleId: Long, groupDepts: [{ deptId: Long, deptName: String, memberCount: Integer, members: [{ userId: Long, nickname: String }] }], participants: [{ userId: Long, nickname: String }], totalViewers: Integer, includesAllGroupsRoles: Boolean, estimated: Boolean }`（`includesAllGroupsRoles=true` 表示管理员/维护员另加全队可见） | `foray:schedule:query` | 日程详情 |
| P1-8 | 采购按「审批中」筛选的流程态查询 | 已并入 P0-2 的 `approvePending` | — | — | — |

### 3.3 不建议做（本期）

| 编号 | 不做的东西 | 原因 | 若用户坚持，前置条件 |
| --- | --- | --- | --- |
| N-1 | **日程终端同步状态 / 送达回执** | 无投递表、无通道、无回执签名；任何"已推送/已送达"都是假数据，直接违反「不用假数据冒充已接通功能」 | 先建 `foray_schedule_delivery(schedule_id, channel, status, delivered_at, fail_reason)` + 落地一个真实通道（飞书消息/短信），否则只显示「未接入」 |
| N-2 | **审批配置管理（BPMN 建模器）** | 画布是独立产品能力；foray 只有两条固定流程 key；误改会直接打断采购审批与事项受理 | 只做「只读展示 + 跳转 Flowable 建模器」，配置动作留给 yudao 后台 |
| N-3 | **管理中心「组织与成员」的写接口**（新增成员/改角色/停用） | 写成员 = 写 yudao 用户表 + 授权角色，涉及账号治理与审计责任；当前没有任何审计埋点 | 先完成 P0-9（审计埋点 + 授权），再谈成员写 |
| N-4 | **成员管理里的"重置他人密码"** | 高风险操作，无审计即不可上线 | 同 N-3 |
| N-5 | **发票 OCR / 金额自动核对** | 与"发票关联"是两件事；OCR 服务未选型 | — |
| N-6 | **考勤排行榜跨全队（跨组）排名** | 与数据范围模型冲突（`maintainer` 可见全组但只读；跨组排名会把别组工时暴露给队员） | 需要用户明确授权口径后再设计 |
| N-7 | **工作台自定义卡片拖拽的自由布局** | 与「不做整页入场动画 / 尊重 prefers-reduced-motion」及复杂度不匹配 | 先做 `workbenchCardOrder`（P1-6）的顺序配置即可 |

---

## 4. 数据边界提醒

### 4.1 服务端已算好、前端**不得重算**

| 字段 | 出处 | 前端只做的事 |
| --- | --- | --- |
| `overdue` / `dueSoon` / `dueBoundary` / `dueDateOnly` | `/workbench/summary`、`/task/page`、`/task/get` | 直接渲染；`dueBoundary` 是"边界时刻"，文案由服务端口径决定 |
| `summary.overdueCount` / `dueSoonCount` / `missingDueCount` | 同上 | 展示数字，不得按 `items` 自己数（`items` 是采样后有截断的列表） |
| `execStatus` / `finalStatus` / `statusText` / `statusText`（日程） | `/task/*`、`/schedule/*` | 用 `TASK_STATUS_TEXT` 或直接用 `statusText`，不得自造状态机 |
| `totalPrice` | `/procurement/*` | **不要**前端用 `unitPrice * quantity` 再算一遍（精度与舍入口径在服务端） |
| `percent` / `completionRate` / `okRate` | `/project/*`、`/overview/summary` | 直接格式化（`formatPercent`） |
| `hours` / `weekHours` / `threshold` / `ok` / `settledHours` / `settled` | `/attendance/*` | `ok` 的定义是「严格 > 30h，整周请假记达标」，前端**不得**用 `hours > 30` 重算 |
| `anomalyCount` / `abnormal` | 同上 | 直接渲染 |
| `spans` / `closedSessions` / `openSessions` | `/attendance/*.days[]` | 直接渲染，不得用 `checkInAt/checkOutAt` 自己减 |
| `leaderApproval` | 采购 | 由 Flowable 结束监听器回写；前端**不得**本地置真 |
| `canApprove` | 采购 | 由服务端按角色判，前端不得按 `role === "leader"` 推 |
| `allGroups` / `visibleDeptIds` | `/overview/summary` | 用于显示「当前可见范围」提示条 |
| `duePrecision` / `timePrecision` | 事项/里程碑 | 决定"日期还是时刻"的展示粒度 |

### 4.2 敏感 / 受限字段

| 字段 | 限制 | 处置 |
| --- | --- | --- |
| `unitPrice`、`totalPrice`、`overview.procurement.totalAmount` | 金额。`GUEST` 的 MENUS 不含采购，seed 也不给 GUEST 采购菜单——**接口侧仍需按组校验**，不能只靠菜单 | 访客/组外调用必须 `1100009001`；前端不把金额放进 title/aria 之外的任何"跨页预览" |
| `milestone.visibility` | 只有 `visibility = 1（展示）` 的里程碑对普通组员可见；隐藏/已取消由服务端在列表层过滤 | 前端不得在拿到全量数据后自行放宽过滤；工作台待办与通知正文不得出现非展示态里程碑 |
| `purpose`、`blockerNote` | 采购用途与事项阻塞原因 | 只在详情页展示，不进列表摘要与推送正文 |
| `approve-logs.comment` | 审批意见可能含人员评价 | 只在采购详情/审批抽屉展示，不进通知 |
| `attendanceteam-week.members[].lastWeekHours` | 他人工时 | 仅团队视图（`foray:attendance:team`）；成员侧不得显示他人上周工时 |
| `duty/roster`、`team-week.members` | 人员名单 | 只对授权角色返回；`GUEST` 不得拿到全队名单 |
| `legacyId` / `legacy_name` | 迁移痕迹（旧系统主键/文件名） | 只在「数据质量」与「附件需重传」场景展示，不进对外摘要 |
| `feishu` 相关 token / `appSecret` | 凭据 | `authorize-url` 只返回 `authorizeUrl/state/mock/degradeReason`；**任何响应都不得含 secret** |
| `participantUserIds` | 他人日程的参与人 id 列表 | 详情页展示姓名（需 P0-4），不展示裸 id |

### 4.3 只读接口（前端不得设计成可编辑）

`GET /foray/overview/summary`、`GET /foray/workbench/summary`、`GET /foray/migration/{quality,report,issue/list}`、
`GET /foray/procurement/approve-logs`、`GET /foray/attendance/{open,my-week,team-week,leave/my-list,leave/team-list}`、
`GET /foray/duty/{list,roster}`、`GET /foray/schedule/overlapping`、`GET /foray/process/target`、
`GET /system/user/profile/get`、`GET /system/notify-message/{my-page,get-unread-list,get-unread-count}`、
`GET /bpm/model/list`、`GET /system/operate-log/page`。

其中 `/migration/*` 的写只有三处：`PUT /foray/migration/issue/resolve`（`foray:migration:resolve`）、
`PUT /foray/legacy/readonly`、`POST /foray/legacy/cutover/rehearse`（后两者见 §2.7 的运维台，`foray:migration:write`）。

### 4.4 越权与错误码对照

| 情形 | 返回码 | 前端文案要点 | 处置 |
| --- | --- | --- | --- |
| 未登录 | `401` | 「登录已过期，请重新登录」 | 清 token → 登录页 |
| 角色没有该动作的权限码 | `403` | 「当前角色不能执行该操作」 | 图标按钮 `disabled` + `title` 说明；**不要**提供"再试一次" |
| 组外读 | `1100009001` | 「这条记录不在你可见的组里」 | 后退到列表并刷新 |
| 组外写 / 只读到其他组 | `1100009001` / `1100009002` | 前者「不属于你可见的组」；后者「本组只读，不能修改」 | 表单提交失败 → 恢复可编辑态，不清空输入 |
| 日程空组别 | `1100004006` | 「至少选择一个组，否则没人能看到」 | 表单内联校验，提交前拦 |
| 采购已批复 | `1100005009` | 「该采购已批复」 | 刷新详情，禁用按钮 |
| 采购附件类型不符 | `1100005007` | 「图片补充只收图片，发票可收 PDF」 | 上传前置过滤 `accept` |
| 考勤重复签到 | `1100006001` | 「今天已经签到」 | 刷新在岗状态 |
| 考勤未签到就签退 | `1100006002` | 「还没有签到」 | 刷新在岗状态 |
| 代录对象不在范围 | `1100006008` | 「该成员不在你的可见组」 | 重选成员 |
| 周未结束即结算 | `1100006011` | 「本周还未结束，不能结算」 | 按钮置灰 |
| 流程实例不存在 | `1100008001` | 「该审批流程已不存在」 | 回到列表 |

### 4.5 权限码与菜单的既有缺口（必须一起改，否则契约对不上）

| 缺口 | 现状 | 影响 |
| --- | --- | --- |
| 侧栏未按 `menus` 过滤 | `/foray/me/groups` 已返回 `menus[]`，前端 `nav.ts` 是静态常量，侧栏全量渲染 | 「前端隐藏入口 ≠ 权限控制」已注明，但用户仍会点进 403 页面；属纯前端修复，**无接口缺口** |
| `MEMBER_MENUS` 不含 `/attendance` | 队员看不到考勤菜单与授权 | 与目标 IA（成员侧含考勤）冲突，需同步改 `ForayMenuCatalog` + `nav.ts` |
| seed 不授 `system:*` | 管理中心用原生接口会 403 | P0-8 走 foray 聚合接口，P0-9 需显式补授 `system:operate-log:query` |
| 无 foray 侧 `@OperateLog` | 审计页空 | P0-9 |
| 无「按组取成员」接口 | 三处功能只能靠裸 id | P0-4（**优先级最高的接口缺口**） |

---

## 5. 前端本地可做的「无接口降级」（诚实占位）

原则：**能真实展示就真实展示；不能就明确写"未接入"，并说清依赖什么**。禁止把占位做成看起来成功的状态（灰勾、假时间、"已同步"）。

| 功能 | 降级做法（前端可独立完成） | 占位文案要点 | 明令禁止 |
| --- | --- | --- | --- |
| **日程终端同步状态** | 详情页放一条只读状态行：`<el-tag type="info">终端推送：未接入</el-tag>` + 一行说明 | 「后端暂无终端投递通道与送达回执，日程只保存在本系统内」 | 不得显示「已推送 / 已送达 / 待确认」任何带勾的假状态；不得显示假时间戳 |
| **考勤热力图（个人）** | 前端按周循环调 `/attendance/my-week?week=`，**最多 8 周**（8 次请求），本地拼格子；失败周留空格并标「加载失败」 | 顶部注「近 8 周，逐周加载」；超过 8 周写明「更长区间需后端聚合（待接入）」 | 不得把循环结果缓存后当作服务端口径对外宣称；不得静默丢失败的周 |
| **考勤热力图（团队）** | 直接显示空态 + 说明 | 「团队热力图需要后端按多周聚合（待接入），当前只能看单周团队表」 | 不得 N×M 请求拼团队热力图（团队 20 人 × 12 周 = 240 请求） |
| **考勤排行榜** | 用 `/attendance/team-week` 的 `members[]` **本地排序**（按 `hours` 降序、同分按 `ok`），姓名缺失时显示 `成员 #<userId 后 4 位>` | 表头注「本组内、按本周工时排序；姓名字段待后端补（P0-5）」 | 不得伪造姓名；不得跨组拼榜；不得显示"全队排名" |
| **请假/异常明细（团队）** | 现有 `leave/team-list` 能显示日期/类型/事由，人名用 `#id`；异常只用 `my-week.days[].abnormal` 与 `anomalyCount` 提示 | 「异常目前只区分『签到未签退』；分类明细待后端（P1-3）」 | 不得用 `hours` 与 `threshold` 自行推出"缺勤/迟到" |
| **发票关联** | 附件区只读列出 `invoiceFileIds.length` 条数 + `attachmentFileIds` 条数，下方 `el-alert type="info"` | 「附件管理接口待接入（P0-3）：当前只能看到数量，不能上传或解绑」 | 不得用 `type="file"` 假上传；不得把本地文件名写进 DOM 当作"已上传" |
| **采购审批时间线** | 只渲染 `approve-logs` 已有的 `result/comment`，时间线节点留空位 + 注「操作人/时间待后端补（P0-1）」 | 「结论与意见来自审批流水；操作人与操作时间字段未返回」 | 不得用 `createTime`/`updateTime` 冒充审批时间；不得用当前登录人冒充操作人 |
| **通知中心** | 用 `/system/notify-message/my-page` + `/get-unread-count` 真实读取；发布入口隐藏并在管理中心显示「待接入」 | 「通知读取已接通；发布接口待后端（P0-7）」 | 不得本地伪造一条通知做"演示" |
| **操作审计** | 管理中心显示空态 + 说明 | 「业务接口尚未埋点（P0-9），审计表当前无 foray 记录」 | 不得显示 yudao 自带的登录日志冒充业务审计 |
| **角色与权限矩阵** | 只读展示 `me/groups.menus` + 本文档 §2 的动作码清单，标注"来自 seed 的当前授权" | 「授权修改需后端接口（P1-5），当前为只读」 | 不得把复选框做成可勾选但保存无效 |
| **组织与成员** | 若 P0-8 未上，则隐藏该模块并显示「待接入」；**不要**临时改用 `/system/user/simple-list` 直连（无权限码 + 暴露全租户人员） | 「成员列表需要 foray 侧聚合接口（P0-8）」 | 不得用 `/system/user/page` 硬闯 403 后显示"空列表"（把权限问题伪装成没数据） |
| **个性化偏好** | 用 `localStorage`（键 `foray.pref.*`）保存页面大小/落地页/紧凑模式，设置页明确标注 | 「仅保存在本浏览器，换设备不生效（偏好接口待接入 P1-6）」 | 不得在 UI 上暗示"已同步到账号" |
| **安全设置-登录历史** | 若无权限码则不显示该区块；有则真读 `/system/login-log/page` | 「需要为 foray_admin 补授 system:login-log:query」 | 不得用本地时间伪造登录记录 |

文案统一要求：占位一律用 `el-alert type="info"` 或 `el-tag type="info"`，**不使用** warning/danger（那不是错误，是未接入）；不使用无限循环动画，`prefers-reduced-motion` 下无位移/缩放。

---

## 6. 附录

### 6.1 落地顺序建议（按「阻塞页面数 ÷ 改造成本」排）

| 序 | 项 | 类型 | 理由 |
| --- | --- | --- | --- |
| 1 | P0-4 按组取成员 | 新接口 | 日程预览、采购申请人、考勤人名、管理中心四处都卡它 |
| 2 | P0-1 审批时间线补人/时间 | 改返回 | 数据已在表里，纯文档化补齐 |
| 3 | P0-5 `team-week.members` 补姓名 | 改返回 | 排行榜与团队表的硬阻塞 |
| 4 | P0-6 工作台补项目名/负责人 | 改返回 | 消掉 N+1 |
| 5 | P0-3 附件/发票 3 接口 | 新接口 | 发票关联的前提 |
| 6 | P0-2 采购筛选 | 改请求 | 两个 tab 的前提 |
| 7 | P0-7 通知发布 | 新接口 | 管理中心模块之一 |
| 8 | P0-8 管理中心成员 | 新接口 | 需先定「复用原生 vs foray 聚合」 |
| 9 | P0-9 审计埋点 + 授权 | 改造 + 数据 | 先埋点，后做页面 |
| 10 | P1-* | 新接口 | 降级方案先行，接口到位再替换，前端组件不变 |

### 6.2 新增接口命名与实现约定

1. 路径前缀统一 `/foray/`，资源在前、动作在后（`/foray/procurement/file/save`），不复用 yudao 的 `/system/*` 表达 foray 业务语义；
2. 权限码统一 `foray:<feature>:<action>`，`feature` 取 `ForayMenuCatalog` 的 path 段（project/task/milestone/schedule/procurement/attendance/duty/migration），新增 feature（`admin`、`notify`、`group`）必须在 `ForayGroupMappingServiceImpl.FORAY_MENU_ACTIONS` 里登记，否则 seed 建不出按钮；
3. 所有写接口必须在服务层再调一次 `ForayDataScopeHelper`（不能只靠 `@PreAuthorize`，因为它只管"有没有这个动作"，不管"这条数据是不是你的"）；
4. 分页接口一律继承 `PageParam`，返回 `PageResult`；列表接口不给分页时必须在文档注明"已限上限"（如 `pageSize ≤ 200`）；
5. 时间字段遵守 §1.2 的双向约定，新接口不得引入第三种时间格式；
6. 任何会改动 `leaderApproval`、`ok`、`settledHours`、`overdue` 等"服务端口径字段"的实现，一律不通过（对应硬约束「不得修改后端业务统计口径」）。

### 6.3 与其它文档的关系

- 页面结构与路由：见 `docs/frontend-revamp/01-*`（信息架构）；
- 组件与视觉令牌：见 `docs/frontend-revamp/02-*`（设计系统）；
- 本文只负责**接口事实与缺口**，任何"这个功能能不能做"的结论以本文判定列为准。