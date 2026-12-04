## 这个 PR 做了什么

<!-- 一两句话说清目的。关联 Issue 用 Fixes #123 / Closes #123 -->

## 变更类型

- [ ] 新功能 feat
- [ ] 缺陷修复 fix
- [ ] 重构 / 性能优化 refactor / perf
- [ ] 文档 docs
- [ ] 构建 / CI / 部署 chore(ci|build|release)
- [ ] 破坏性变更（请在下方说明影响与迁移方式）

## 影响范围

<!-- 勾选涉及的模块，方便评审人分配 -->

- [ ] 日程 `yudao-module-foray-schedule`
- [ ] 考勤 `yudao-module-foray-attendance`
- [ ] 采购 `yudao-module-foray-procurement`
- [ ] 聚合单体 `foray-server`
- [ ] 前端 `foray-ui`
- [ ] 数据库脚本 `sql/mysql`
- [ ] 部署 / CI（`Dockerfile`、`docker-compose.yml`、`.github`）

## 自查清单

- [ ] 后端：`mvn -B -pl foray-server -am -Dtest='cn.iocoder.yudao.module.foray.**.*Test' -Dsurefire.failIfNoSpecifiedTests=false test` 通过
- [ ] 前端：`npm run typecheck && npm run lint && npm run build` 三项均通过（在 `foray-ui/` 下）
- [ ] 表结构有变更时：新增增量脚本 `sql/mysql/foray_<domain>_<变更>.sql`，带 `-- DOWN` 回滚段，并登记到 `sql/mysql/README.md`
- [ ] 没有引入真实凭据、内网地址、个人身份信息（含测试数据与日志/截图）
- [ ] 文档随代码一起更新（README / docs/）

## 截图或日志

<!-- 前端改动请贴改动前后截图；后端贴关键日志。提交前脱敏。 -->

## 备注 / 破坏性变更说明

<!-- 需要评审人特别关注的点、遗留 TODO、回滚方式 -->