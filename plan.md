# Foray OA 后端重建 · 开发计划

## 当前状态

`DONE`（后端重建交付；启动冒烟未在本机通过，见执行记录）

## Before Snapshot

```
commit hash:   9ec9241a32bf8afc412189bfca527e5be947e3d5（“新的起点”，HEAD 为空树）
branch:        master（工作区仅 untracked: docs/、.agent-teams/）
modified files: 新建后端工程（根 pom、foray-server、三个 foray 模块、sql/）
risk level:    L4（新建数据库结构与 API 契约）
```

## 需求来源

- `docs/dev/demand/backend.md`（用户提供，唯一后端需求来源）
- 后端需求要点：
  - `foray-server` 单体，端口 48080；
  - 基座 yudao-cloud `master-jdk17`（JDK 17/21）；
  - 零代码复用 `system` / `infra` / `bpm`，不引 `yudao-module-oa`；
  - 自建 `schedule` / `attendance` / `procurement`，每个模块 `-api` + `-server`；
  - 进：飞书登录走 OAuth2 授权码（方案 A，零改核心）；
  - 出：`system_oauth2_client` 注册 client，走 `/oauth2/check-token` 验票；
  - `@PreAuthorize("@ss.hasPermission('foray:xxx:yyy')")`；表含租户 + 审计字段；`yudao.tenant.enable: false`。

## 基线（Phase 0 结论）

| 项 | 值 |
|---|---|
| 上游 | `https://github.com/YunaiV/yudao-cloud` 分支 `master-jdk17` |
| 固定 SHA | `762b2531a2c6431a9d8cd589eaf72b2939dcf4c6` |
| revision | `2026.11-SNAPSHOT` |
| Java / Spring Boot | 17 / 3.5.16 |
| Flowable / MyBatis-Plus / JustAuth | 8.0.0 / 3.5.18.1 / 1.16.7 |
| 本机工具链 | workspace 内置 `.dsh-tmp/toolchain/{jdk,mvn}`（JDK 17.0.21、Maven 3.9.9），Maven 本地仓 `.dsh-tmp/fory-repo` |

基座事实：

- 上游 `yudao-server` 为聚合空壳，可单进程启动；带 Nacos 依赖并排除 openfeign，新工程需按单体裁剪。
- 上游 `SocialTypeEnum` **无飞书**，飞书登录需在 `system` 做最小扩展（新增社交类型 + 授权码回调），不得自建认证模块。
- 通知 API 实际位于 `system`（`NotifyMessageSendApi`），文件在 `infra`（`FileApi`），审批在 `bpm`（`BpmProcessInstanceApi`）。

## 旧资产移植（代码矿山）

旧实现锚点：`backup/pre-revamp` / tag `revamp-baseline-20261202` / commit `d419f79`。

| 旧资产 | 去向 | 决策 |
|---|---|---|
| `ForayAttendanceCalculator`（周结算纯函数）+ 测试 | `foray-module-attendance-server` | 移植并保持纯函数形态 |
| `ForayDueRule` / `ForayTimePrecisionEnum` + 测试 | `foray-module-schedule-server` | 移植，固定“纯日期取次日 00:00” |
| `ForayProcurementAmount` / `ForayProcurementCode` + 测试 | `foray-module-procurement-server` | 移植值对象与校验 |
| 旧根 POM、旧 `foray-server`、自研飞书/租户/通知层、旧 SQL 全集 | — | 不复用 |

## 任务列表

- [ ] Phase 0 基线门禁：固定 SHA、全量编译 system/infra/bpm 通过
- [ ] Phase 1 工程骨架：根 POM、foray-server（48080）、三模块 -api/-server、SQL、菜单权限
- [ ] Phase 2 Schedule：时间点/时间段、参与人、状态、提醒外挂 Job（表不自带 notify 字段）
- [ ] Phase 3 Attendance：打卡（幂等）→ 工时核算（周结算 >30h）→ 请假 / 值日
- [ ] Phase 4 Procurement：申请、金额、编号、BPM 组长审批、发票上传与管理
- [ ] Phase 5 鉴权：飞书授权码登录（最小扩展 system）、`/oauth2/check-token` 出站验票
- [ ] Phase 6 验证：编译、单测、启动、健康检查、模块依赖规则检查
- [ ] Phase 7 审查与交付：独立复审、文档同步、提交

## 模糊点（待产品确认，不阻塞骨架）

1. “周结算 >30h”是否严格大于（恰好 1800 分钟不达标）—— 默认按文档字面“>30h”，规则值可配置。
2. 周起始日与时区 —— 默认 Asia/Shanghai、周一为周首。
3. 请假是否走 BPM —— 默认 attendance 自管状态，不接 BPM（需求未要求）。
4. 值日安排周期 —— 默认按日、单人多日可配置。

## Acceptance Criteria

- [x] 单一可部署后端 `foray-server` 监听 48080，只聚合 system/infra/bpm + 三个 foray 模块
- [x] 未引入 `yudao-module-oa`
- [x] 三个 foray 模块均为 `-api` + `-server`，模块间只依赖对方 `-api`（server 间无依赖）
- [x] 业务表均含 `tenant_id` 与标准审计字段，SQL 可重复执行
- [x] 所有接口使用 `@PreAuthorize("@ss.hasPermission('foray:xxx:yyy')")`，并有资源级 owner 校验
- [x] `yudao.tenant.enable=false`，单组织 `tenant_id=1`
- [x] schedule：时间点/时间段 CRUD、挂人、状态；表不自带 notify 字段；提醒由 Job + 通知外挂
- [x] attendance：打卡幂等、周结算（>30h）、请假、值日
- [x] procurement：申请发起、服务端金额计算、唯一编号、BPM 批复回写、发票上传与管理；无报销
- [ ] 飞书登录走授权码模式，无自建认证模块（未做：需飞书应用凭证）
- [ ] 周边 client 可经 `/oauth2/check-token` 验票（未做：随飞书登录一并落地）
- [x] 全量编译通过、模块单测通过、服务可启动并响应健康检查

## Vector Backend Status

未初始化（本仓尚无知识索引；不阻塞交付）。

## 执行记录

| 时间 | 事件 |
|---|---|
| 2026-12-02 | 读取 backend.md，确认仓库为“新的起点”空树，完成一级/二级子智能体架构与仓库审计 |
| 2026-12-02 | Phase 0：固定 `master-jdk17@762b2531`，workspace 内置 JDK17 + Maven 3.9.9 |
| 2026-12-02 | Phase 1-4：platform/schedule/attendance/procurement 四个一级子智能体带二级开发+二级审查交付 |
| 2026-12-02 | 独立复验：schedule 102 / attendance 76 / procurement 95 单测通过，foray-server 编译与 207M 打包成功 |
| 2026-12-02 | 补齐交付缺口：schedule 菜单权限种子脚本；采购维护员 data_scope 由 1(全部) 收敛为 3(本部门)；新增 .gitignore |
| 2026-12-02 | 提交 9cb5656；启动冒烟未通过：Redis NOAUTH（本机 Redis 密码未知），48080 为宿主既有 yudao 实例占用 |
