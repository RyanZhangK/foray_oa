# 贡献指南

感谢愿意一起改进 Foray OA。本文只讲**本项目怎么贡献**；上游框架的用法请参考
[yudao](https://github.com/YunaiV/yudao-cloud) 的文档。

## 1. 本地环境

| 组件 | 版本要求 |
| --- | --- |
| JDK | 17（Temurin 已验证） |
| Maven | 3.9+ |
| Node.js | 20+（CI 用 20，本机 20/22/26 均可） |
| MySQL | 8.0 |
| Redis | 6+ / 7 |

完整启动步骤见 [README「快速开始」](README.md#快速开始)。数据库结构变更请先读
[`sql/mysql/README.md`](sql/mysql/README.md) 里的字段、索引与迁移约定。

## 2. 分支模型

| 分支 | 用途 |
| --- | --- |
| `master` | 稳定分支，只接受经 PR 合入的改动 |
| `feature/*`、`fix/*`、`docs/*`、`chore/*` | 开发分支，从 `master` 切出 |

流程：从最新 `master` 切分支 → 提交 → 推送到自己的 fork → 对 `master` 发起 PR。

## 3. 提交信息

采用 [Conventional Commits](https://www.conventionalcommits.org/)，**描述用中文**：

```
<type>(<scope>): <简述>

<可选正文：为什么这么改、有什么取舍>
```

- `type`：`feat` / `fix` / `refactor` / `perf` / `docs` / `test` / `ci` / `build` / `chore`
- `scope` 用模块域：`schedule` / `attendance` / `procurement` / `server` / `ui` / `sql` / `release`
- 示例：`fix(attendance): 周结算跨月时补勤未计入`
- 正文里不要塞真实姓名、内网地址、口令。

## 4. PR 要求

1. 用 [PR 模板](.github/pull_request_template.md)，勾选自查清单；
2. 一个 PR 只做一件事，附带可验证的说明（改了什么、怎么验证的）；
3. **所有质量门必须绿**，本地先跑：

   ```bash
   # 后端：本项目自有域用例
   mvn -B -pl foray-server -am \
     -Dtest='cn.iocoder.yudao.module.foray.**.*Test' \
     -Dsurefire.failIfNoSpecifiedTests=false test

   # 前端
   cd foray-ui && npm run typecheck && npm run lint && npm run build
   ```

4. 涉及表结构变更的 PR 必须带增量脚本（含 `-- DOWN` 段），不允许改历史建表脚本「顺手加列」；
5. 涉及界面变更的 PR 请附截图。

## 5. 代码边界

- **三个自建域之间零依赖**：`yudao-module-foray-{schedule,attendance,procurement}` 的 `-server`
  不允许互相 import，跨域只依赖对方的 `-api`；
- `foray-server` 是唯一的可执行聚合模块，其他模块不得挂 `spring-boot-maven-plugin`；
- 改动上游模块（`yudao-framework` / `yudao-module-system|infra|bpm`）要慎之又慎：
  这些是 yudao 基座代码，改动会让后续同步上游变难，PR 里必须说明必要性。

更详细的架构约束见 [`docs/architecture/baseline.md`](docs/architecture/baseline.md)。

## 6. 安全与隐私

- 不要提交任何真实凭据、令牌、内网 IP、内网域名、个人手机号/身份证/家庭住址；
- 本地配置放 `*.local` 或不入库的 `.env`（参考 [`.env.example`](.env.example)）；
- 提交的截图、日志、SQL 种子数据都要脱敏（示例数据用虚构姓名）；
- 发现安全漏洞请**不要**公开提 Issue，直接私下联系维护者。

## 7. 行为准则

参与本项目即表示同意遵守 [行为准则](CODE_OF_CONDUCT.md)。