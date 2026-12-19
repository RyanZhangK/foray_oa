# 发布验证与恢复演练（OA-19）

- 适用：Issue #5 发布门禁；契约见 [`issue-5-reliability-contract.md`](issue-5-reliability-contract.md) §6.8。
- 环境：**GitHub Actions ubuntu runner + 临时 Docker Compose 项目**（独立 project name / 卷 / 端口，合成数据，
  只读权限，无生产配置/secrets，不部署）。本地只做静态校验与工具链验证；本机没有 Docker daemon 权限时，
  不得用本地结果替代容器实测。
- 状态：**OA-19 隔离验证通过（run `50482521112`，head `3e6fc32`）**。干净构建、后端镜像、前端镜像、版本清单、
  Compose 隔离栈（4 容器 `healthy`）、备份恢复、迁移幂等/回滚与失败回滚均通过，演练日志 `DRILL_OK`。
  历史失败与修复保留在 §4.2；workflow 的 `BUILD_TIME` 原使用不存在的 `github.run_started_at` 上下文导致清单
  `build_time` 为空、镜像 `created` 标签为空，已改为运行期 UTC 时间并待重推取得带时间戳的最终证据。
  OA-01/02 的轮换/HTTPS 实际核验仍需另行授权，见 `security-baseline-checklist.md`。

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

**OA-19 发布验证结论：通过（run `50482521112`）**。隔离干净构建、4 容器健康检查、备份恢复、迁移幂等/回滚、
失败回滚与版本清单均有当次 artifact 为证；本文件不把静态配置、脚本存在或历史成功记录当作运行证据。
**整体 #5 发布门禁仍以契约 §7 为准**：OA-01/02 的凭据轮换与 HTTPS 实际核验需另行授权，t5 独立验证及后续评审尚未完成，
因此本文件不宣称整个发布门禁已通过。
