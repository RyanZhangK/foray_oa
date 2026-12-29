# Foray CI：事件、证据与原子回退

在一次运行里，用 GitHub Actions 原生 `needs` 并行执行独立任务，最后由两个**名字不变**的 GitHub Actions 检查裁决：`Maven 构建 + 单元测试（Java 17）`、`类型检查 + Lint + 构建（Node 20）`。不修改 master 严格保护、required 上下文、应用绑定或自托管 runner。旧入口的个别手动 QA（`Issue 5 QA 隔离验证`）仍可独立执行；选择它不会产生那两个门禁。`Foray CI` 复用原 `release-verify.yml` 路径和手动入口。

## 事件与预期任务

| 触发／改动 | DB 无关 Maven / Node | 完整交付路径 |
| --- | --- | --- |
| `pull_request` 目标 `master` / `develop` / `fix/issue-5-reliability` / `feat/issue-6-*`；`push` 到 `master` / `develop` | 按精确允许列表：仅文档不启动构建；前端静态叶子／现有交互测试启动完整 Node；三个现有独立 Java 测试文件启动 Java 17；两者同时启动两个 | 其他任意改动全量，包括应用代码、共享构建/依赖、SQL / 权限、CI / QA、未知、删除、改名、类型/权限变化、空差异或取不到可靠基线 |
| `push` 到 `verify/**` 或旧 `verify-*`、手动执行 `Foray CI` | 统一由完整路径覆盖，不再重复启动旧的两个工作流 | 必跑完整路径，不能受文件名或用户输入削减 |
| 普通开发分支 `push`、tag | 不重复跑；有 PR 则只由该 PR 事件负责 | 不触发；合入 master/develop 后其最终集成 SHA 另取证 |

计划检查所检出的 SHA；PR 检出平台合成合并提交，校验自身两个父提交和事件 head/base；普通 push 比对真实 `before` 与 `after`，不依赖事件截断后的 changed files。不确定影响全跑，无法确定运行身份则失败。合并队列没有在现有仓库协议中启用，若以后启用需显式增加 `merge_group` 并独立验收。只有被替换的同 PR 运行会取消；`push` / dispatch 不主动取消正在运行的重验证，但 Actions 的 concurrency group 每组仍仅保留一个待运行，避免在同一验证分支短间隔批量推送。

两个 required job 都显式依赖所有预期任务并始终尝试给出结论，独立复算事件/树/计划、比对 `needs` 键集合和各任务结果。预期任务只有 `success` 有效，非预期任务必须 `skipped`；异常取消、失败、缺失、跳过或不相符计划皆不得变绿。文档路径的成功表示经过明示 no-op 决策，不表示编译或测试已跑。取消整个运行仍可能无最终 job；此时没有有效成功结论，不能当成放行。

## 职责、覆盖、制品

- 普通 Java lane 复用旧 `-Dtest=cn.iocoder.yudao.module.foray.**.*Test` 和 JAR 打包。逐 Foray 源码类／方法核验实际报告，显式标识资金 MySQL 类未执行。full lane 保留旧 release 完整 Maven reactor，从空 `target` 开始，先启动全新 MySQL 8、TCP 健康、初始化独立库并验证真实专属账号查询，再执行所有 tests。既有资金 JUnit 门禁和逐类总门同时检查，禁止其他套件绿而 `FundMysqlConcurrencyTest` 零执行、残缺、全跳过或缺失；源码集合而非通过数是判据。历史平台组件共 21 项已知 external-client skip 仅在原类内允许，不适用于 Foray。再从同一源码工作区打包，不重复测试。
- Node 20 保留锁文件 `npm ci`、类型检查、零 warning Lint、`build:only`，增加真 Chrome / 中文字体 / PDF 工具交互断言；逐 TAP 测试名和状态核验，不接受 skip 或零执行。
- JAR、dist 及当前镜像 bundle 只走同仓库、同事件/引用、同 SHA/tree、同 run ID/attempt。每个 manifest 包含 producer 参数、工具版本、文件清单/字节数/SHA-256；图片 bundle 包括 tag、镜像 ID 与 revision，QA 和 release 加载后复核。archive 不得跨 PR/批次作为信任输入；运行一次失败后的恢复用 **整轮重跑**，只重跑失败 job 可能因 attempt 不同安全失败。JUnit 的原始 XML 可能含进程系统属性，不上传。只缓存 Maven/npm 下载依赖，不能拿缓存代替任何测试、输出、镜像或 SQL 校验；运行均只拥有 `contents: read`，不持久化 checkout 认证，不读仓库 secrets，不 deploy。保护分支不消费从 fork/其他普通分支传来的制品或 caches；Actions 的 ref 缓存隔离仍适用。
- 两个独立 Compose job 并行复用同一当前镜像：QA 保留 API/DB、权限冷热、CSV、六尺寸、真实打印及慢刷新，验收索引需匹配 checkout+run+attempt 且严格覆盖现有目录；release 保留备份恢复、迁移幂等、失败回滚、健康检查以及由固定 `bc0a7edbf59844dcb1781e8bf564694d18695193` 源码真实构建的上一版镜像，同版本换标无效。release 成功前逐一校验版本、两个镜像身份、恢复/迁移/回滚记录、两份应为空的恢复 diff 和完成标记。最终健康证据从同轮 Compose 项目枚举全部容器（含停止和未知服务），只采集 ID、项目/服务标签、运行状态和健康状态；`container-health.json` 绑定同一 SHA、run/attempt，必须恰含 `mysql`、`redis`、`server`、`ui` 各一个、四个不同完整 ID，全部 running/healthy。消费时再次校验清单，随后生成逐文件 SHA-256 索引；失败时只尽力收集诊断，不上传原始 inspect 或拿诊断放行。单独 clean lane 验证两个原 Dockerfile 无制品的干净构建和两套 Compose 模板。原业务脚本和 SQL 未弱化；QA 与 drill 分别在不同一次性 hosted VM、不同 project/volume、唯一生成口令和 loopback 地址，每 job 清自己的栈，不使用仓库/真实凭据。手动 QA 保留原独立构建与报告入口。

## QA 附件存储隔离（BR6）

- 主 CI 的 QA job 与旧 `Issue 5 QA` 入口共享 `stack.sh start/stop`。仅 GitHub-hosted 当前 run/attempt 的 `foray-qa-…` / `.env.qa` 启用附件固定；独立 `foray-verify-…` / `.env.verify` 演练不选择 DB 后端。两个入口的触发和原业务断言不变。
- QA 在固定种子校验前排除同轮名下的现有容器（含停止容器）、卷、网络和环境文件。通过固定 Compose 文件、宿主本地 Docker socket、回环绑定和独立私有 env 创建但不启动服务；只启动 MySQL，确认健康和容器内 TCP 已进入最终实例，再经已验证容器的 MySQL socket 事务切换至唯一 DB master。用合成回环 API origin 替换 DB config 的 domain；不接触原 S3 实际存储，不修改正式种子，不把 master 改回外部。确认通知表和 DB master 后才启动 Java/UI；发票进出场只读验证，不切换或等待客户端缓存。
- 本轮私有拥有证明只存于 `RUNNER_TEMP`，不上传；清理前再次匹配容器完整 ID、实际卷/网络与 Compose/env 归属。缺失或不匹配不执行销毁。创建不完整且未取得证明时由一次性 hosted VM 回收，不尝试扫除同名资源。
- Phase3 首次采购凭证检查保留真实 UI multipart、回显、登记和授权下载断言。总体证据还须同时证明同一响应中的正 ID、登记同 ID、HTTP 200 PDF，以及租户/申请/购买/凭证链唯一关联实际 DB config/文件内容；证据不全也失败。证明 CLI 只从 stdin 接收有界十进制关联键，不输出键、文件内容、配置、SQL 或驱动错误。诊断通过不代表已经定位历史上传失败的根因。
- 本地只跑合成测试；由 Captain 授权的同 SHA/run/attempt hosted 全量 QA 和独立 release 才能提供实际落库和覆盖证据。回退 BR6 用对应 BR6 实现提交的 `git revert`，不得针对仍在线的 QA 栈恢复外部 master。

## 本地复现与证据边界

从候选隔离树根执行（下列前半段不调用 Docker daemon）：

```sh
python3 docker/verify/ci/selftest.py
python3 docker/verify/qa/phase3/selftest.py
bash docker/verify/ci/sql-check.sh
bash -n docker/verify/qa/run.sh
bash -n docker/verify/release-drill.sh
bash -n docker/verify/ci/stack.sh
actionlint
docker compose --env-file .env.example config -q
docker compose --env-file .env.nas.example -f docker-compose.yml -f docker-compose.nas.yml config -q
```

JDK 17 / Maven 3.9.11、Node 20、Chrome/Chromium、中文字体、`pdftotext`；使用自己隔离的依赖缓存、HOME 和短 TMP 路径；以下从干净隔离树开始，不接历史环境：

```sh
set -eo pipefail
unset FORAY_FUND_IT_DB FORAY_FUND_IT_CNF
mvn -B -pl foray-server -am -Dtest=cn.iocoder.yudao.module.foray.**.*Test -Dsurefire.failIfNoSpecifiedTests=false test
python3 docker/verify/ci/evidence.py junit ordinary
npm --prefix foray-ui ci
npm --prefix foray-ui run typecheck
npm --prefix foray-ui run lint
npm --prefix foray-ui run build:only
tap=$(mktemp)
npm --prefix foray-ui test | tee "$tap"
python3 docker/verify/ci/evidence.py tap "$tap"
```

Synthetic selftest 只用临时仓库、手工故障 fixture 和 fake Docker；不修改正式分支、环境、Compose 或 socket。真实镜像、MySQL 容器、Compose 初始化健康、完整 QA、release 必须看授权 hosted run；便携 MySQL 的真实 JDBC 测试或本地 `compose config` 都不能替代它。不要为复现伪造 `RUNNER_ENVIRONMENT` 去触碰 Docker 宿主。

## 授权分支取证与回退

1. Captain 冻结候选 SHA+树，将精确候选正常推送至**新的** `verify/phase35-<test>` 分支（不对这个 verify ref 再开 PR）。该分支的 `push` 使用其自己的工作流及代码，无须默认分支先拥有新版，也不依赖 `workflow_dispatch --ref` 是否已注册。检查 workflow `release-verify.yml`、`event=push`、head/ref/SHA、对应 run/attempt，两个门禁都应由 GitHub Actions 出现且精确同名；核对 `plan=full`、`database/frontend/source_build/images/qa/release` success、`backend` 为预期 skipped，并下载索引和 release 脱敏证据。只有远端完整成功后才宣称完成此验证。
2. 若开正常 PR 到 master，查看 PR 所用合成 SHA、两个父提交、树与 verify 对比；检查上下文 app ID `15368`，strict 保持原样。树不同，verify push 不能替代 PR 落点上的证据，亦不能用仅有 verify 推送证明严格保护实际识别 PR 上下文。候选每次变更重新配对。不要向 master / develop / verify 推入为了造假而注入的故障；用本地 fixture 验证失败路径。
3. 新老运行按事件、功能代际、缓存冷热、同树匹配后比较。记录 create/start、首个预期且通过的反馈及其职责、结束时间、需运行 job 的耗时和总和、P50/P95、失败率分母、包构建/镜像/起栈次数、传输体积与时长。原精确冻结样本并未提供均衡的冷、热可配对数据；不从静态去重推算速度。全量当前生产型包只打一次，QA/drill 只封装一次并离线传输；独立无缓存 Docker 源码构建和上一版本构建仍刻意保留。若同树样本显示镜像传输成本抵消节省或发生语义差异，标记未达标后回退，不以删覆盖换速度。
4. 本包只需在同基线的干净分支对 B 的变更做一个原子 revert；不重设 master，不删除历史 ref，不改保护。必须在同一次 revert 中恢复旧 `backend-ci.yml`、`frontend-ci.yml`、原两个旧入口和原 Dockerfile，否则同名检查可能冲突或消失。恢复后先确认 verify 旧 QA/release 与正常 PR 的两个原 required 都重新出现。仅 Captain 可经单独授权写远端或开 PR，不自动合并。
