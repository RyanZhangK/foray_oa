# 发布验证与恢复演练（OA-19）

- 适用：Issue #5 发布门禁；契约见 [`issue-5-reliability-contract.md`](issue-5-reliability-contract.md) §6.8。
- 环境：**GitHub Actions ubuntu runner + 临时 Docker Compose 项目**（独立 project name / 卷 / 端口，合成数据，
  只读权限，无生产配置/secrets，不部署）。本地只做静态校验与工具链验证；本机没有 Docker daemon 权限时，
  不得用本地结果替代容器实测。
- 最终验证（2026-12-20，SHA `acb62893f4a92456b907a318df93c33d758d0958`）：**同版隔离验收已证（限已授权范围），
  整体 #5 发布门禁未通过**；最终证据、指标与限制见 §0。OA-01/02 的轮换/HTTPS 实际核验仍待证；Captain 已裁决其为
  本次代码交付的已知未完成项，仅准 PR 评审和后续开发，不合并不部署（见 §0.4）。
- 历史记录（2026-12-19，run `50482521112`，head `3e6fc32`）：OA-19 隔离验证通过（详见 §4.2）。workflow 的
  `BUILD_TIME` 原使用不存在的 `github.run_started_at` 上下文导致清单 `build_time` 为空、镜像 `created` 标签为空，
  已改为运行期 UTC 时间；该历史 run 不作为最终同版证据。OA-01/02 的轮换/HTTPS 实际核验仍需另行授权，见
  `security-baseline-checklist.md`。

## 0. 最终同版验证记录（2026-12-20，SHA `acb62893`）

适用提交：`acb62893f4a92456b907a318df93c33d758d0958`（最终验收 SHA）。本节为最终同版证据，置顶于历史记录之前；
§4.2 的旧 run 记录作为历史保留，不替代本节。依据本地只读脱敏材料 t30 独立复验报告（2026-12-20 04:22 +08）与
t54 独审报告（2026-12-20 04:07），未联系任何环境、未另行运行本地服务。

### 0.1 同版隔离运行与产物

| 项 | QA | 发布演练 |
| --- | --- | --- |
| run | [50532655809](https://github.com/RyanZhangK/foray_oa/actions/runs/50532655809) | [50532655684](https://github.com/RyanZhangK/foray_oa/actions/runs/50532655684) |
| head_sha | `acb62893f4a92456b907a318df93c33d758d0958` | 同左 |
| 结果 | success（21 steps，0 失败；2026-12-19 19:56:12Z–20:10:43Z） | success（26 steps，0 失败；2026-12-19 19:56:12Z–20:10:55Z） |
| artifact | `issue5-qa-50532655809-1` | `release-verify-50532655684-1` |

t30 独立重新下载两个 artifact，与 t24 留存副本做 `diff -rq` 为空；重新下载树 sha256：QA
`51512c9ff6e1476445c27f651faa763bc5262aa21d7f31d560f9e9720212a439`，release
`c857898f58ce9a28f6887e91e8858e21358d88bc888517203d7dc0818f4419a0`。

### 0.2 指标

- **API/DB：402 项断言、0 失败**（`api/results_*.json`）：read 90、lifecycle 82、reconcile 48、invoice 60、
  attendance 34、scheduler 17、recovery 12、migration 54、prepare_browser 5。关键实测：
  - 五身份范围：9001=60（SELF）、9002=100（部门）、9003=138（全部）、9004=138（财务/全部）、9005=100（维护/部门）；
    9007=38、9008=38；9001 无 BPM query 权限故待办 403。
  - 上级审批回退（9009→9008，t54 F1 的实测路径）：真实 `ACT_RU_TASK` assignee=9008、state=created，BPM 变量
    `deptLeaderUserId=9008`；9008 可审批并完成（本地 3/APPROVE），9002 不可见且待办集合不变；9009 统计
    total=1/inFlight=0/approved=1/amount=54.68；清理回 138/276。
  - 对账有界扫描：`cand=268`、`checked=200`、`remaining=68`、`pre=48`（含 pre-browser 30001 与 aid9a/aid9b）、
    `syn_in_scan=152`、`syn_out_scan=68`；调用前 3 个命中项 REPAIRED、审计新增 3 条、扫描外行逐字节不变；
    dryRun 无写、无审计。
  - 迁移 `MIGRATION_OK`：空库 init 基线→UP×2→DOWN×2→UP，中文金额、审计唯一键、权限种子保持；
    恢复 `RECOVERY_OK`：117 表、备份 1,927,238 字节、表结构/行数/CHECKSUM 一致，pre-browser 30001 的真实待办恢复后保留。
- **真实浏览器：277/277 通过、0 失败**（6 场景 A–F、18 张脱敏截图）：AUTH 6/6、OVERVIEW 46/46，
  PROCUREMENT/RACE/ROLES/FAULTS 全部通过；五身份 60/100/138/138/100 与 API 一致。故障/乱序由拦截模拟，
  浏览器脚本只读未改库，qa9002 真实待办由 prepare_browser 预置 30001。A–F 不等于所有业务接口的 UI 覆盖，
  与 API 402 项互补。
- **发布演练**：`version-manifest.txt`、`toolchain.txt` 的 commit 均为 `acb62893…`，server image OCI revision 同 SHA；
  后端 162 个 foray 测试 0 失败、打包成功；mysql/redis/server/ui 4/4 `running healthy`；`sql-cmp.log` 六个
  `foray_*.sql` 副本全部 SAME，权限种子含 `25710/foray:procurement:reconcile` 且维护员未持有
  submit/cancel/purchase/close；`release-drill-console.log`/`recovery-drill.log` 输出 `DRILL_OK`，含预期失败注入
  `ERROR 1146` 与最终恢复通过；`schema.diff`/`data.diff` 均为 0 字节（schema sha `c12b4e96…`、data sha
  `f7f9962f…`），`metadata-check.log` 有 caliber/update_time 回填、业务指纹不变。备份恢复、迁移幂等/回滚、
  失败回滚与健康检查均通过。
- **t54 独审（acb6289 + 56abfbb，代码层）**：放行（无阻塞缺陷）。F1 审批指派链路闭合：BPMN `deptLeaderApprove`
  无 `flowable:assignee`，`candidateStrategy=60`（EXPRESSION）+ `candidateParam=${deptLeaderUserId}`，变量仅由
  服务端持久化申请组装，自审在网关前置拒绝；F3 缺链路明确失败、不崩溃；未新增权限码/未改 SQL 种子，D3 不扩大。
  t54 时点尚无 acb6289 的实测证据，其“发布门禁未通过”的结论待最终 QA/release run（§0.1）补证；本地单测/mock
  不作为契约 §7 证据。

### 0.3 契约 §7 逐项结论

| §7 项 | 最终同版证据 | 结论 |
| --- | --- | --- |
| 1 138 混合 OA-04 分页/总数/排序/多状态 | QA read 90 + 浏览器 PROCUREMENT | 已证 |
| 2 OA-05/12 聚合/范围/权限/待审批仅采购 | QA read/invoice/lifecycle + 浏览器统计 | 已证 |
| 3 OA-06 BPM 真实全路径与对账 | lifecycle 82 + reconcile 48（真实 Flowable/MySQL） | 已证 |
| 4 OA-07 五身份真实鉴权矩阵 | read/lifecycle + 浏览器 ROLES + BPM 候选校验 | 已证 |
| 5 OA-14 迁移幂等/DOWN、不增版本、场景、互斥、提醒精度 | attendance 34 + scheduler 17 + migration 54 + 发布演练迁移 | 已证 |
| 6 OA-19 干净构建、镜像/容器健康、备份恢复与失败回滚 | release 26/26、版本清单、4/4 healthy、`DRILL_OK`、schema/data 一致 | 已证（见 §0.5 限制） |
| 7 OA-01/02 轮换、HTTPS 实际核验 | 未授权执行 | **待证，未标通过** |
| 8 OA-03 1000 条/跨日/取消/时间窗真实数据与服务 | QA read 90 + 浏览器 OVERVIEW（三窗口、提醒不截断） | 已证 |

### 0.4 未放行边界与 Captain 裁决

- **整体 #5 发布门禁：未通过**。OA-01/02 的凭据轮换、HTTPS 等环境核验未授权执行，未标通过；本文件不把已证项
  替代该项，也不将本记录当作发布放行。
- **Captain 裁决（记录）**：OA-01/02 外部轮换、HTTPS 等接受为本次代码交付的**已知未完成项**；仅准 PR 评审和
  后续开发，**不合并不部署**，生产发布门禁不通过；不代表环境验证或豁免。目标环境发布前必须另行授权并补做
  OA-01/02 核验及契约 §7 的发布前条件。
- 本记录仅证明隔离合成环境与上述已授权范围；未连接生产、未部署、不替代目标环境验证。

### 0.5 已知限制（不夸大）

1. **OA-01/02 待证**：`docs/security-baseline-checklist.md` 中 A1/A2/A4/A5、B1/B2/B3、C1–C5 为待核；A3/B4/B5 仅有
   仓库配置/当前树扫描证据。凭据轮换与 HTTPS 需目标/授权环境执行，未执行前不得标通过，按契约 §7 整条门禁未闭合。
2. **旧库升级**：本次为全新空库，BPM 由首次导入的 strategy=60 提供；旧库（v1=38、v2=37 等）启动升级路径仅由
   单元测试/mock 覆盖（`ForayBpmnAutoDeployerTest` / `ForayProcurementBpmnExpressionTest`），无真实旧库升级实测。
   旧库自动升级仅命中「本程序描述 + 经理 1 + 已知 v1/v2 指纹」的模型；被手工改过/改名的旧模型保留旧定义（日志 warn），
   部署前需核对 description/源指纹。
3. **历史运行实例/任务**：既有运行中的旧实例不迁移、不自动恢复，保持原定义、原 assignee（旧版可能为空），升级不自动
   改派；目标环境若有在途旧流程/任务，需取消、重提或人工转办，t52 结果与 BPMN 注释已记录。
4. **回退镜像**：发布演练的「旧镜像回退」是同一构建重新打标（`foray-oa-server:verify-baseline`），不是真实上一发布
   版本镜像；真实跨版本回退必须以实际发布的旧 tag 为准，且升级前必须先备份。
5. **t5 本地结果不计门禁**：t5 的 90/58/41/60/33 仅作本地诊断；t5 旧报告及其中已纠正的 OA-01/02 标注不用于放行，
   本记录只采用最终同版 Actions 的 402 项 + 浏览器 277 项 + 同版发布演练证据。
6. **环境范围**：合成账号/数据；无生产 secrets、只读权限、未部署；真实第三方登录未验证；上游 `yudao-codegen`
   既有 3 个红用例不在本次范围。
7. **D3 权限与产品残余**：五身份矩阵仅测试夹具按契约 D3 执行，复用现有权限码、不扩大生产授权；部门范围含本部门、
   不含子部门；9008（二部负责人/上级回退审批人）可收到并审批任务，但采购详情/统计仍按 D3 不可见（`1020000028`），
   F2 按 Captain 裁决保留为已知产品残余，不建议为此扩大生产数据范围；全队身份不因角色自动看他人日程，维护不含审批。
8. **其他**：A–F 浏览器场景不等于所有业务接口的 UI 覆盖（API 402 项互补）；故障/乱序为拦截模拟；网关校验负责人
   启用后、Flowable 建任务前负责人被停用的低概率竞态未处理（非本次引入）。

## 1. 自动验证入口

文件：[`.github/workflows/release-verify.yml`](../.github/workflows/release-verify.yml)

- 触发：`push` 到 `verify/**` 或 `verify-*` 分支，或 `workflow_dispatch`；不跑 master/PR 常规 CI，不部署。
- 权限：`contents: read`；不引用 secrets、不连接生产、不使用生产环境变量。
- 并发：全局 `release-verify` 组串行；`cancel-in-progress: false`（固定隔离端口与镜像 tag，避免并发 run 抢端口/互相覆盖镜像）。
- 隔离：临时 Compose project `foray-verify-<run_id>-<attempt>`、容器前缀 `foray-verify-<run_id>-<attempt>-`、
  独立端口 `18080/48080/3307`、随机生成的合成口令，`.env.verify` 权限 600 且不上传。
- 步骤顺序：
  1. `git clean -ffdx` 干净工作区；记录工具链（JDK 17、Maven 3.9.11、Node 20、Docker 版本与 commit）；
  2. 后端 Foray 自有域测试（`cn.iocoder.yudao.module.foray.**.*Test`）→ `package`；
  3. 前端 `npm ci` → `typecheck` → `lint` → `build`；
  4. 后端镜像：先执行验收命令 `docker build -t foray-oa:verify .`，再带 `BUILD_REVISION/BUILD_TIME`
     构建 `foray-oa-server:local`（复用缓存）；前端镜像 `docker build -t foray-oa-ui:verify ./foray-ui`；
  5. 生成版本清单 `artifacts/version-manifest.txt`（见 §2）；
  6. `docker compose config -q` 校验基础模板与 NAS 覆盖层；
  7. `docker/fetch-platform-schema.sh` 下载并校验平台表 SQL；
  8. 生成 `.env.verify` 并校验隔离 compose 配置；`docker compose -p ... up -d --no-build --wait --wait-timeout 600`；
  9. 运行 `docker/verify/release-drill.sh`（备份恢复/迁移/失败回滚，见 §3）；
  10. 无论成功失败：采集 `docker compose ps`、容器 `health`、最近日志，上传 `artifacts/`，
      清理临时 Compose 项目（`down -v --remove-orphans`）并删除 `.env.verify`。

### 1.1 证据（每次 run 的 artifact）

- `artifact`：`release-verify-<run_id>-<attempt>`，保留 30 天；包含下列文件（都在 `artifacts/`）：
  - `toolchain.txt`、`backend-test.log`、`backend-package.log`、`frontend-*.log`；
  - `docker-build-server.log`、`docker-build-server-versioned.log`、`docker-build-ui.log`；
  - `version-manifest.txt`；
  - `compose-config.log`、`fetch-platform-schema.log`、`isolated-compose-config.log`；
  - `compose-up.log`、`compose-ps.txt`、`container-health.txt`、`compose-logs.txt`；
  - `recovery-drill.log`、`release-drill-console.log`（脚本输出）。
- **不包含** `.env.verify` 或任何口令；全库备份仅存于演练运行期的临时目录（`mktemp -d`，退出即清理），
  不上传 artifacts，日志只记录备份大小与 SHA256 以及恢复库结构/数据比对结果。
- 镜像/构建日志如出现口令则视为泄露，需立即报告 Captain 重新生成。

### 1.2 版本清单内容

`version-manifest.txt` 生成于构建完成、Compose 启动之前，包含：

- commit SHA、`GITHUB_REF`、分支、构建时间（UTC）；
- JDK/Maven/Node 版本（`toolchain.txt` 同步记录）；
- 后端 jar 名称、大小、SHA256；前端 dist 打包 `foray-ui-dist.tgz` 的 SHA256 与文件数；
- 后端/前端镜像 ID、OCI labels（`revision`/`created`）与 `docker images --digests` 输出
  （本地构建无 registry digest 时该列为空；有 registry digest 时按实际记录）；
- 环境模板与 compose 文件的 SHA256（`.env.example`、`.env.nas.example`、`docker-compose.yml`、`docker-compose.nas.yml`）；
- 已应用/待应用迁移文件清单：`sql/mysql/*.sql` 中含 `-- DOWN` 段的文件（当前为
  `foray_attendance_rule_grades.sql`）及各自 SHA256。

隔离 run 的清单是**发布时随发布记录/PR 保存的证据**，不提交密钥；本地静态清单不替代。

## 2. 干净构建验证

- 后端（工作流内）：
  ```bash
  mvn -B -ntp -pl foray-server -am \
    -Dtest="cn.iocoder.yudao.module.foray.**.*Test" \
    -Dsurefire.failIfNoSpecifiedTests=false clean test
  mvn -B -ntp -pl foray-server -am -DskipTests package
  ```
  只跑 Foray 自有域测试，不跑全量 `mvn test`：上游 `yudao-codegen` 的 3 个红用例是既有基线，不能掩盖。
- 前端（工作流内）：
  ```bash
  cd foray-ui
  npm ci
  npm run typecheck
  npm run lint
  npm run build
  ```
- 镜像验收命令：`docker build -t foray-oa:verify .`；Compose 栈使用独立 project、卷、端口与临时口令，
  见 §1。`docker compose config -q` 在本地与工作流均执行（基础模板 + NAS 覆盖层）。
- 通过判据：上述步骤 exit 0；两个镜像构建成功；`docker compose up --wait` 返回 0 且
  `docker inspect` 中 mysql/redis/server/ui 的 `Health.Status=healthy`；artifact 中留有当次日志。
- 本地当前仅能证明：`docker compose --env-file .env.example config -q` exit 0；
  `docker compose --env-file .env.nas.example -f docker-compose.yml -f docker-compose.nas.yml config -q` exit 0；
  workflow YAML 语法解析通过；脚本 `bash -n` 通过；六个 `docker/mysql/init/foray_*.sql` 与 `sql/mysql/` 副本 `cmp` 一致。
  本机 Docker daemon 访问被拒（当前用户不在 `docker` 组），因此**构建/启动/健康检查仍为待证**。

## 3. 备份恢复、迁移与失败回滚演练

脚本：[`docker/verify/release-drill.sh`](../docker/verify/release-drill.sh)；夹具：
[`docker/verify/sql/drill-data.sql`](../docker/verify/sql/drill-data.sql)（仅合成数据）。

1. **准备**：隔离 Compose 项目启动；确认 server `/actuator/health` 为 `UP`；等待 mysql/redis/server/ui healthy；
   记录容器与 project 标识；用只读 SQL 核对平台表/种子账号存在以及 BPM 自动部署记录
   （`bpm_process_definition_info`，不登录、不使用任何账号口令）；停止 server 以便直接操作数据库（脚本内）。
2. **合成数据**：写入日程（id 900001，中文）、采购申请（id 900001，金额 12345.67，三条明细合计一致）、
   考勤周版本（同一用户/周 v1 与 v2，不同指纹）——不读取真实业务数据。
3. **备份**：`mysqldump --routines --triggers --single-transaction` 全库备份到运行期临时目录；
   日志记录备份大小/SHA256；恢复后比对表/列/索引/外键与全表行数、`CHECKSUM TABLE`（备份文件不上传）。
4. **迁移 UP → DOWN → UP**：
   - 动态发现 `sql/mysql/*.sql` 中含 `-- DOWN` 的迁移（当前 `foray_attendance_rule_grades.sql`）；
   - 连续执行 UP 两次，验证幂等（结构/版本数据不变）；
   - 执行 DOWN，验证列/表回退且旧数据行数、金额、中文、周版本指纹不变、旧版本行未被 UPDATE/DELETE；
   - 再执行 UP，验证恢复且 v1 行数不变；
   - 每步输出写入 `artifacts/recovery-drill.log`。
5. **恢复校验**：把全库备份恢复到全新隔离库 `foray_oa_restore`，比对表/列/索引/外键与全表行数、
   `CHECKSUM TABLE`，核对关键金额合计与中文数据、业务指纹列（排除 volatile 列）与备份前一致。
6. **失败回滚**：
   - 向临时库 `foray_oa_fail` 执行「全部迁移 UP + 注入不存在的表查询」的失败脚本，确认迁移失败并被捕获；
   - 对 `foray_oa_fail` 执行 DOWN 回滚，确认回到失败前结构；
   - 保留旧镜像 tag `foray-oa-server:verify-baseline`（与本次验证镜像同构建的符号回退），对主库 DOWN 后以
     旧镜像启动 server，确认健康检查 `UP` 且原有合成数据仍可读；
   - 再 UP 并恢复原镜像，确认再次健康。
   - 该回滚演练只验证「同构建镜像的符号回退 + DOWN 数据回滚」；真实生产旧镜像必须以实际发布的旧 tag 为准，
     且升级前必须先备份。
7. **清理**：脚本删除临时校验库；工作流 finally 执行 `down -v --remove-orphans` 并删除 `.env.verify`。
8. **结果记录**：脚本退出码、每步输出、失败注入的预期错误、恢复校验结果；任何一步不可执行必须写明原因与补做条件。

> 重要：`foray_attendance_rule_grades.sql` 的 DOWN 段会删除/恢复表结构，只能用于隔离演练或经批准的发布变更；
> 不得直接对 NAS/生产库执行。真实环境操作另行授权。

## 4. 本地证据与限制（2026-12-19）

> 本节为 2026-12-19 的历史记录；最终同版证据与未放行边界见 §0。

| 项 | 状态 | 证据 |
| --- | --- | --- |
| `docker compose --env-file .env.example config -q` | 通过 | 本地 exit 0 |
| `docker compose --env-file .env.nas.example -f docker-compose.yml -f docker-compose.nas.yml config -q` | 通过 | 本地 exit 0 |
| workflow YAML | 通过 | PyYAML `safe_load` 解析成功（`docker-compose.nas.yml` 的 `!reset`/`!override` 为 Compose 扩展标签，PyYAML 报构造器错误属正常） |
| shell 脚本语法 | 通过 | `bash -n docker/fetch-platform-schema.sh docker/verify/release-drill.sh` |
| init 副本一致性 | 通过 | 六个 `foray_*.sql` 与 `sql/mysql/` `cmp` 无差异（2026-12-19） |
| 脱敏 | 通过（仓库当前树） | `.env.nas.example` 无真实地址/主机名/路径；README 用 `<NAS_HOST>`/`<server-host>`/`/path/to/foray-oa` 占位；见 `security-baseline-checklist.md` B4/B5 |
| Docker 镜像构建 | **通过（Actions 隔离）** | run `50482521112`（`3e6fc32`）step「后端镜像干净构建（验收命令）」、版本标签构建与前端镜像构建均成功；本机 Docker daemon 权限仍被拒 |
| Compose 栈启动/健康检查 | **通过（Actions 隔离）** | run `50482521112` 临时 Compose 项目 4 容器均 `healthy`，见 `container-health.txt`/`compose-ps.txt` |
| 备份恢复/迁移/失败回滚 | **通过（Actions 隔离）** | run `50482521112` 的 `recovery-drill.log`：全库备份/恢复核对、UP 幂等、DOWN/再 UP、失败注入后 DOWN、旧镜像回退、最终恢复均通过，`DRILL_OK` |
| GitHub Actions 实跑 | **通过（run 50482521112）** | job 12m44s success；artifact `release-verify-50482521112-1`；`BUILD_TIME` 修正待下一次 verify 重跑 |
| OA-01/02 环境核验（轮换/HTTPS） | **待核** | 见 `security-baseline-checklist.md`；需另行授权在目标环境执行 |

### 4.1 脱敏扫描（2026-12-19，当前工作树）

命令（仅扫描本次范围内文件，排除生成的 `00-yudao-schema.sql` 与历史审计文档）：

```bash
FILES="README.md docker-compose.yml docker-compose.nas.yml .env.example .env.nas.example .github/workflows/release-verify.yml docker/verify/release-drill.sh docker/fetch-platform-schema.sh docker/mysql/init/README.md docs/release-verification.md docs/security-baseline-checklist.md"
grep -nE '(password|passwd|secret|token|api[_-]?key)[[:space:]]*[:=]' $FILES | grep -vE 'change-me|占位|<.*>|\$\{?|MYSQL_PWD|FORAY_DB_PASSWORD|MYSQL_ROOT_PASSWORD|FORAY_REDIS_PASSWORD|FORAY_JWT_SECRET'
grep -rn 'admin123' $FILES
grep -nE '([0-9]{1,3}\.){3}[0-9]{1,3}|/home/|/Users/|/volume[0-9]?/' $FILES | grep -vE '0\.0\.0\.0|127\.0\.0\.1|GITHUB'
```

结果：口令/密钥类赋值仅剩 `change-me-*` 占位与运行时变量引用；`admin123` 无命中（演练脚本改为只读 SQL 校验，
不再登录演示账号）；地址类仅剩回环/占位示例（`<server-host>`、`<NAS_HOST>`）；无真实主机名、内网地址或部署路径。
`.dockerignore` 排除 `.env*`，镜像构建上下文不含模板与环境文件；git 历史仍按 `release-audit.md` R1 决策保留，不在此扫描范围。
全库备份不进入 artifacts（仅临时目录 + 日志摘要），避免演示库种子/口令哈希随 artifact 扩散。

### 4.2 Actions 实跑记录（2026-12-19）

- run `50467423686`，head `88c93bf5c1b7a5bc35929fdc7099ba577482a54d`（`verify/issue-5`），job `干净构建 + Compose 隔离栈 + 恢复/迁移/回滚演练`。
- 结果：`failure`。step 8 后端测试、step 9 前端构建成功；step 10「后端镜像干净构建（验收命令）」失败：
  `ApiAccessLogFilter.java:[120,17] void cannot be dereferenced` 等编译错误，根因是容器内缺少根 `lombok.config`
  （`lombok.accessors.chain=true` 未生效）。
- 修复：`Dockerfile` 在 POM 缓存层 `COPY pom.xml ./` 后增加 `COPY lombok.config ./`，未改业务代码；
  根目录无 `.mvn` 等其它需额外 COPY 的构建配置。
- run `50480830333`（head `a187032`，`verify/issue-5`）：后端镜像干净构建、版本标签构建、前端镜像、compose 校验/启动全部成功，
  4 个容器 `healthy`；隔离构建与健康检查取得证据。演练失败在 `release-drill.sh` 的 BPM 自动部署校验：
  MySQL 初始化在 `01-yudao-bpm-schema.sql:103` 报 `ERROR 1118 (42000) Row size too large`（`bpm_process_definition_info`
  的 `varchar(5000/10000)` 在 utf8mb4 下整行超过 65535 字节），导致 `bpm_process_definition_info` 及后续 `foray_*.sql`
  未建表；server 日志 `Table 'foray_oa.bpm_process_definition_info' doesn't exist`、`foray_schedule_reminder` 不存在。
- 修复：`docker/mysql/init/01-yudao-bpm-schema.sql` 将 `form_fields`、`simple_model` 改为 `text`（语义不变，大字段行外存储），
  并在 `docker/mysql/init/README.md` 记录原因。
- run `50482521112`（head `3e6fc32`，`verify/issue-5`）：**success**，job 12m44s。后端测试/打包、前端 ci/typecheck/lint/build、
  后端镜像干净构建与版本标签构建、前端镜像、compose 校验、平台表 SHA256 校验、隔离栈启动、恢复/迁移/失败回滚演练全部通过；
  `recovery-drill.log` 输出 `DRILL_OK`，4 容器 `healthy`，`version-manifest.txt` 记录 commit/jar/前端包/镜像摘要；
  artifact `release-verify-50482521112-1`。该 run 的 `build_time` 为空（workflow 引用了不存在的 `github.run_started_at`），
  已在 workflow 改为运行期 UTC 并列入待重跑项。

**OA-19 发布验证结论（历史，run `50482521112`）：通过**。隔离干净构建、4 容器健康检查、备份恢复、迁移幂等/回滚、
失败回滚与版本清单均有当次 artifact 为证；本文件不把静态配置、脚本存在或历史成功记录当作运行证据。
**整体 #5 发布门禁仍以契约 §7 为准**：OA-01/02 的凭据轮换与 HTTPS 实际核验需另行授权；最终同版结论与未放行边界见 §0，
本文件不宣称整个发布门禁已通过。
