# Foray OA · 后端需求文档

## 1. 定位

- 目标：重建「Foray 战队 OA」，服务几十人规模战队。
- 形态：`foray-server` 单体（启动端口 **48080**）。
- 基座：基于 yudao-cloud `master-jdk17` 分支（JDK 17/21）。

## 2. 复用（零代码）

| 模块 | 承担 |
|---|---|
| `system` | 账号 / 部门 / 角色 / 菜单 / OAuth2 进出 / 飞书 SSO / 审计 |
| `infra` | 文件 / XXL-Job / 字典 / 通知 |
| `bpm` | Flowable 审批流 |

> 不引 `yudao-module-oa`：其打卡 / 日程 / 采购口径与本队业务不对齐。

## 3. 自建模块（3 个）

| 模块 | 职责 | 边界 |
|---|---|---|
| `schedule` | 维护时间点（节点）与时间段（任务、项目），挂人、挂状态 | 纯时间语义；提醒外挂 infra 的 XXL-Job + 通知，表不自带 notify 字段 |
| `attendance` | 考勤打卡 → 工时核算 → 出勤要求 | 周结算 >30h、请假、值日；不碰日历 / 采购 |
| `procurement` | 采购申请发起 / 审批 + 发票上传与管理 | 接 BPM 组长批复；含金额、编号；**报销不做** |

## 4. 鉴权（复用 system，零新模块）

> **2026-12-02 需求变更**：不使用飞书。账号管理完全在 OA 内部完成。
> 原「飞书登录 / 通讯录同步 / 离职事件联动」全部移出范围，相关设计文档见
> `docs/archive/feishu-deprecated/`。

- **进**：OA 自持账号体系。管理员建号（手工或 Excel 导入）→ 账号密码登录，
  复用 system 模块的 `/system/auth/login`。
- **账号状态**：除 yudao 自带的「正常 / 禁用」外，需增加「退休」态——
  退休账号仍可登录、仅可读取与本人相关的数据，且可恢复。
- **出**：周边应用（NAS / 文档 / MCP）经 `system_oauth2_client` 注册 client，
  走 `/admin-api/system/oauth2/check-token` 验票。

## 5. 共性约定

- 模块结构：各 `-api` + `-server`，模块间只依赖对方的 `-api`。
- 鉴权：`@PreAuthorize("@ss.hasPermission('foray:xxx:yyy')")`。
- 建表：含租户 + 审计字段。
- 多租户：单组织，建议 `yudao.tenant.enable: false`。