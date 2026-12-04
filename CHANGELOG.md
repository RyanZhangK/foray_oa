# 变更日志

本文件记录各版本的显著变更。格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，
版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

历史提交按功能域归类整理；逐条细节用 `git log` 查看。

## [未发布]

### 新增

- README、LICENSE（MIT）、贡献指南、行为准则、变更日志
- GitHub Actions：后端 Maven 构建 + 单元测试、前端类型检查 / Lint / 构建
- Issue 表单（Bug 报告、功能请求）与 PR 模板
- Docker 支持：后端多阶段 `Dockerfile`、前端 nginx `Dockerfile` 与 `nginx.conf`、
  `docker-compose.yml`（MySQL + Redis + server + ui）、`.dockerignore`、`.env.example`
- `.editorconfig`、`.gitattributes`

### 安全

- 移除前端默认代理目标里写死的内网地址，改为 `VITE_PROXY_TARGET` 环境变量，默认本机 `http://localhost:48080`
- 清理源码注释与文档中的内网 IP、本机绝对路径等信息

### 移除

- 开发过程文档（审计报告、联调报告、迭代审查、AI 任务书）与本地计划文件
- 误入库的 Redis 快照、agent 工具链锁文件与前端的阶段性交付截图

---

## [0.1.0] — 2026-12

首个对外开源的版本。基于 [yudao-cloud](https://github.com/YunaiV/yudao-cloud)
（`master-jdk17`）的单体基座，重建全部后端并新增 Foray 战队的三块业务域。

### 日程（schedule）

- 日程的增删改查与列表 / 详情，支持时间区间、状态、项目等维度筛选
- 「我的日程」视图与日程列表视图两套页面
- 日程提醒：站内信模板 + 进程内定时调度器，按分钟精度扫描待提醒日程
- 日程列表越权修复（仅能看到自己有权访问的日程）

### 考勤（attendance）

- 签到 / 签退打卡，按天分段记录，支持中途离开后返回
- 周工时统计：按周门槛计算已记录时长与完成度，周日 23:59 周结算
- 周结算快照：按周留档，结算后该周数字不再变动，快照支持多版本
- 请假与值日：请假当天不计异常与缺勤，值日按周轮值
- 考勤阈值分级：按档位（新兵 / 管理者 / 长期请假等）配置周门槛，
  支持挂靠目标、优先级、效果预览与请假折算

### 采购（procurement）

- 采购申请与发票的录入、查询
- 审批流程接入 bpm 模块，打通「提交 → 审批 → 通过 / 驳回」全链路
- 按角色收敛数据范围（维护员仅见本部门数据）

### 前端

- Vue 3 + TypeScript + Vite 5 + Element Plus 的暗色界面
- 概览页（本周工时、待办、采购在途、今日值日、最近提醒、战队动态）
- 卡片布局可拖拽与键盘调整，顺序按浏览器保存在本机
- OAuth2 登录与登录态续期，冷启动补拉用户信息

### 平台与运维

- 单体聚合：`foray-server` 输出单个可执行 jar，端口 48080
- 单组织模式：关闭多租户与注册中心，`tenant_id` 固定为 1
- 阻断外部请求伪造 `login-user` 请求头
- 进程内调度器：无 XXL-Job 中心时也能触发日程提醒与考勤周结算

### 修复（开发期）

- 部署到真实环境后暴露的运行时缺陷：周结算恒空、租户分裂、并发提交撞唯一键、
  采购审批链路中断等
- 打卡按周过滤、本周默认值、周视图返回结构
- 日程时间区间参数同时接受空格分隔与 ISO 格式

---

## 已知问题

- 上游 `yudao-module-infra` 的 `CodegenEngineMasterSubPackageTest` 在本项目所用的
  `yudao-cloud master-jdk17` 快照上存在 3 个失败用例（断言仍为改包前的旧路径形态）。
  本仓库未改动该模块，后端 CI 因此只运行本项目自有域的用例。
- 后端尚未接入代码风格检查（checkstyle / spotless），待统一格式化后再启用。
- 通知渠道目前只有站内信，邮件与即时通讯未接入。
- 前端暂无组件级自动化测试，质量依赖类型检查 + Lint + 构建三道门。
- Docker 镜像与 `docker compose up` 尚未在真实环境验证过（详见 `docs/release-audit.md` R3）。
- 首次发布前，历史提交里含有一份早期内网部署口令，该口令将在生产部署时轮换。