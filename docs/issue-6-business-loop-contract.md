# Refs #6 · 业务闭环契约

> **Issue #6 基线 `94c7fa1` 的契约快照。** 保留用户裁决、流程、权限、数据语义和验收口径；依赖、分支、分工和实施顺序为当时记录，不作为现行执行授权或通过证明。公告以 §3 为准；假勤申请 OA-11a 与结算 OA-11b 分属两期。现行初始化及迁移见[数据库说明](../sql/mysql/README.md)。

基线 94c7fa1（依赖未合并 #8），feat/issue-6-business-loop。以下为用户确认政策和实现契约，不是实测结果。按下列顺序每节独立提交、拆依赖 PR，11a 先于 11b。Backend 负责 Java/SQL，Frontend 负责 foray-ui，QA 用独立合成数据核对，Reviewer 独审。仅 Captain 推送，不合并、部署或操作 NAS。

## 公共约定

路径相对 /admin-api；新接口沿用 CommonResult(code,msg,data)，分页 pageNo/pageSize → {list,total}；GET 查，POST 写，创建返回 id，动作返回 true。时间按 Asia/Shanghai，区间左闭右开。既有接口参数及响应兼容，新增字段可空；失败或缺字段显示未知、可重试，不冒充零/空，切换条件仅最新请求可写界面。校验参数、登录、权限、资源存在和状态冲突分别按框架错误返回（400/401/403/404/业务冲突码，非强改 HTTP 状态）。租户、主体从会话取；写入须服务端鉴权、状态条件更新，重放不重复生效，审计操作人、时间、原因和前后值。

五身份正反例：队员只操作本人；组长只处理指派任务、按部门授权读；财务仅有授权的采购登记范围；维护员不隐含审批、角色授权或实名统计；管理员也须相应管理权限，不得代批。另测跨部门、停用、越租户和猜 ID，列表、详情、附件、深链逐层同验。角色不替代权限点。

## 1 OA-08 工作台

复用 Overview 自定义布局及 #5 日程三窗口，不从最近 50 条推算。默认优先今日出勤、周缺口、今日安排、本人待办；不覆盖旧布局。GET /foray/attendance/punch/my-page 按今日、/foray/attendance/week/my?weekStart=周一、/bpm/task/todo-page。直接打开打卡确认并 POST /foray/attendance/punch，失败可重试。验跨日与取消、周边界、缺口跳对应周、待办跳对应筛选、刷新布局持久。11b 前使用现有周数据，缺数据不估算。

## 2 OA-09 审批

复用 GET /bpm/task/{todo-page,done-page}、/bpm/process-instance/{my-page,copy/page} 四箱，本人范围服务端分页，任务按 taskId 唯一，重提不同任务不可合并。任务内 processInstance 增量给 businessKey/processDefinitionKey，批量关联；显示当前处理人及历史时间线。仅参与者、抄送人或授权管理员按范围看流程，业务详情另验，禁止通过流程变量泄露正文。验采购申请→审批→登记→归档、驳回改额重提、撤回、并发重复审批及抄送只读。

## 3 OA-10 公告

复用 system notice 管理 CRUD 和权限，成员端替换管理分页前端过滤。扩展 important,pinned,publishAt,archived,fileIds；GET /system/notice/my-page、/my-get?id 返回可见公告及 read/confirmed，详情含正文与受控附件；POST /system/notice/{read,confirm,archive} {id}，GET /system/notice/receipt-page?noticeId 返回实名、阅读及确认时间。发布者只看本人所发统计，公告管理员看全部，普通成员仅本人状态。全体在职含发布者可见；服务端过滤草稿、未来、归档，置顶优先再发布时间和 id 倒序。普通阅读留痕，重要须显式确认，按公告及用户唯一。复用 infra 文件校验与存储，上传绑定和下载均鉴权，不暴露公共直链。验定时前后、重复确认、归档留史及越权下载。

## 4 OA-11a 假勤申请

复用考勤异常入口与 BPM。/foray/attendance/request 下 POST /submit {type:LEAVE|CORRECTION,startTime?,endTime?,punchId?,punchTime?,punchType?,reason,requestKey} 返回申请 id；请假须起止、补卡须目标时间和类型，关联打卡须本人。GET /my-page、/get?id 返回申请字段、status、processInstanceId、当前处理人与历史；POST /withdraw {id}。提交→PENDING→APPROVED/REJECTED/WITHDRAWN，审批前可撤回，驳回修改以新键重提并关联原单。服务端解析直属负责人单人审批，缺位、停用或自审逐级上溯，防环，无人则拒绝并解释；不代批。队员不得直写，管理员更正必须记录原因及变更前后。审批通过才生效，按申请及流程实例校验回调，重复、过期、重叠和撤回竞态不得重复入账。验上述路径及异常入口回跳。

## 5 OA-11b 结算

沿用 week/my 和版本快照，追加 actualMinutes,effectiveMinutes,targetMinutes,gapMinutes,qualified。实际为含生效更正、排除作废后的有效配对时长，未闭合标异常；有效为其中按现有结算规则计入的时长。请假仅按现有天数折减周要求，不增加有效工时。达标为有效≥目标，缺口=max(目标−有效,0)。验原20小时减4、有效15则缺1；跨周只重算受影响周，指纹变化才追加版本，历史不可覆盖，重复回调不增版。

## 6 OA-15 组织

复用 system 用户、部门、角色。GET /system/member/page?deptId&keyword 仅必要通讯字段；POST /system/member/{join,transfer,leave} {userId,deptId?,reason}，入队绑定已有或通过原用户创建流程创建的用户，转组必传目标部门。组织管理权限办理，角色另验授权。变更即时刷新权限与会话，离队停用留史不删除；在途不自动改派，由管理员明确交接并审计，交接不等于代批。验转组前后旧会话、跨组访问、离队登录与历史可追溯。

## 7 OA-18 站内消息

复用 system notify 本人分页和已读，扩展 category=NOTICE|TODO|REMINDER、businessType、businessId；深链白名单路由，重验业务权限。待办以 BPM 实时状态为准，已读不等于已办或公告确认。业务事务内持久化事件，租户+事件键+收件人唯一，条件抢占、有限退避重试、失败留痕可重放；不接外部渠道。验事务回滚不发送、故障恢复只达一次、重复读、失权深链拒绝。

## 迁移及验收

新增列兼容历史，旧公告沿用发布状态、默认普通未置顶，不伪造历史确认；新增申请、回执、事件和审计记录按租户隔离。各 PR 分离 UP/DOWN，先备份，空库及历史库测重复 UP、DOWN、再 UP 和数据保持；回退先停写与消费者、保留新增记录及流程历史、回退兼容应用，再按已演练方案恢复，禁止直接整文件执行上下行。

各项均待实测。执行 Maven 测试、前端类型检查/Lint/构建与交互测试；真实 DB/BPM/API/浏览器仅 GitHub Actions 临时 Compose、合成身份、无生产 secrets，禁止本地 DB/BPM。逐步记录身份、输入、预期、实际、数据库结果、脱敏截图、SHA、CI 链接及未完成项；不以 mock 替代。每 PR 附依赖、迁移、兼容、回退与独审结论。
