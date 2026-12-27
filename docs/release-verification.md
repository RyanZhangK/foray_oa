# 发布验证与恢复演练（OA-19）

- 适用：Issue #5 发布门禁；契约见 [`issue-5-reliability-contract.md`](issue-5-reliability-contract.md) §6.8。
- 发布实跑在**另行授权的隔离环境**进行（独立 Compose project、容器名前缀、镜像、卷和端口，仅合成数据，不取生产 secrets、不部署）。`compose config -q`、脚本语法和本地单测不替代真实容器、旧版本迁移或业务证据。
- Issue #5 历史最终验证（2026-12-20，SHA `acb62893f4a92456b907a318df93c33d758d0958`）：**同版隔离验收已证（限已授权范围），
  整体 #5 发布门禁未通过**；最终证据、指标与限制见 §0；不是其他提交的结果。OA-01/02 的轮换/HTTPS 实际核验仍待证；Captain 已裁决其为
  本次代码交付的已知未完成项，仅准 PR 评审和后续开发，不合并不部署（见 §0.4）。
- 历史记录（2026-12-19，run `50482521112`，head `3e6fc32`）：OA-19 隔离验证通过（详见 §4.2）。workflow 的
  `BUILD_TIME` 原使用不存在的 `github.run_started_at` 上下文导致清单 `build_time` 为空、镜像 `created` 标签为空，
  已改为运行期 UTC 时间；该历史 run 不作为最终同版证据。OA-01/02 的轮换/HTTPS 实际核验仍需另行授权，见
  [安全基线检查表](security-baseline-checklist.md)。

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

- 从[仓库 Actions 总览](https://github.com/RyanZhangK/foray_oa/actions)或目标 PR 的 **Checks** 查目标 SHA 的结果。常规必需检查按上下文认领：**Maven 构建 + 单元测试（Java 17）**、**类型检查 + Lint + 构建（Node 20）**；不要用旧工作流徽章、已跳过的任务或其它 SHA 的绿灯作证。
- [发布验证工作流](../.github/workflows/release-verify.yml) 是发布演练定义；[业务 QA 入口](../docker/verify/qa/run.sh)组织隔离 API/DB 与真实浏览器，阶段配置、触发条件、必跑矩阵、产物名和保留期以目标提交的实际 workflow 为准。无授权不触发远端，也不把工作流存在视为实跑通过。
- 证据按**同一 SHA 与运行尝试**对账：记录 run/attempt、各阶段结论、测试数和 skip、工具链与产物校验值、旧/新镜像 ID 与 OCI revision、容器健康、迁移及恢复结果。镜像只带测试/发布身份，不带运行期 secrets；备份、真实数据、`.env*`、口令不进 artifacts，日志与截图须脱敏。

## 2. 干净构建验证

在仓库根、独立工作树用 JDK 17、Maven 3.9.11、Node 20，记录 `java -version`、`mvn -v`、`node -v` 和 `git rev-parse HEAD`。本地基础检查见[快速开始的质量门](../README.md#4-质量门)；后端自有域 Maven 通过不等于全量上游或真实 MySQL 分支通过，浏览器 mock 不代替隔离业务 QA。涉及 DB 时单独核对真实 MySQL 并发用例实际执行数与结果，不能把零执行当通过。

```bash
bash -n docker/fetch-platform-schema.sh
for f in docker/mysql/init/foray_*.sql; do
  cmp "sql/mysql/${f##*/}" "$f" || exit 1
done
docker compose --env-file .env.example config -q
docker compose --env-file .env.nas.example -f docker-compose.yml -f docker-compose.nas.yml config -q
```

上述两种 Compose 配置通过仅校验模板。实跑需确认基础/NAS 的正确组合及实例身份、构建镜像并记录源码 SHA/产物摘要、等待 mysql/redis/server/ui 都 healthy，并从合成身份执行 API/DB、BPM 与真实浏览器验证。没有 Docker daemon 权限时记录待证，不提权、不对现有栈执行测试。

## 3. 备份恢复、迁移与失败回滚演练

隔离入口：[发布演练脚本](../docker/verify/release-drill.sh)、[合成夹具](../docker/verify/sql/drill-data.sql)。现行脚本按显式迁移清单拆出合并的 UP/DOWN 或使用分离文件，连到指定的隔离库并剥离硬编码 `USE`。要求 previous/new 两个**不同镜像**，revision 分别匹配 `BASELINE_SHA` 与 `CURRENT_SHA`；上一版本由基线提交构建，不能拿本次镜像另打标签。第 0 节是旧时点运行记录，其中的同一镜像重新打标不证明当前真实跨版本回退通过。

### 锁定隔离 Compose 目标

只在自有或获授权的本地隔离环境或专属 runner 运行，不套用到真实 NAS、生产或未知目标。以下从仓库根、在同一个 Bash 中设置；先在受控环境准备两份独立的权限 600 环境文件（仅合成值）。基础模板用 `.env.example` 作参考；NAS 预演用 `.env.nas.example`，`FORAY_DEPLOY_ROOT` 指向独立的可丢弃目录。勿覆盖任何既有环境文件。以下项目名是示例，必须换成未被其它栈使用的独立名称；同机区分容器名前缀和宿主端口，基础 Compose 日志 `./logs` 也不能被误认作各项目独占。

```bash
# 把示例绝对路径和项目名换成已登记且相互独立的值。
source_project=foray-verify-source-example
restore_project=foray-verify-restore-example
source_env=/path/to/synthetic-source.env
restore_env=/path/to/synthetic-restore.env
source_compose=(docker compose -p "$source_project" --env-file "$source_env" -f docker-compose.yml)
restore_compose=(docker compose -p "$restore_project" --env-file "$restore_env" -f docker-compose.yml)
# 如预演 NAS，在需要该覆盖层的对应数组末尾加入 -f docker-compose.nas.yml：
# source_compose+=(-f docker-compose.nas.yml)
# restore_compose+=(-f docker-compose.nas.yml)
# 如采用独立镜像/挂载覆盖文件，将对应的 -f <已核对的文件路径> 放到该数组最后。

test "$source_project" != "$restore_project" &&
  test -r "$source_env" && test -r "$restore_env" &&
  ! test "$source_env" -ef "$restore_env" &&
  "${source_compose[@]}" config -q && "${restore_compose[@]}" config -q
```

新库独立试跑只需设置并核对源数组；涉及备份恢复必须核对两组且上例检查通过，不然停止。不要在已经用来运行命令的会话里改数组、环境文件或 Docker context 后继续。`config -q` 只校验语法；在私有终端对**合成值**进行只读预检，比较以下白名单字段，不显示展开的环境变量：

```bash
compose_identity() {
  "$@" config --format json | python3 -c '
import json, sys
m = json.load(sys.stdin)
print("project:", m.get("name"))
for name, s in sorted(m["services"].items()):
    print(name, s.get("container_name"), s.get("image"), s.get("ports", []), s.get("volumes", []))
print("volumes:", {k: v.get("name") for k, v in m.get("volumes", {}).items()})
'
}
compose_identity "${source_compose[@]}"
compose_identity "${restore_compose[@]}"
```

只有在各自的项目、容器名、宿主地址/端口、解析后卷名、MySQL/Redis/日志等绑定源目录、镜像以及连接的本地 Docker context/daemon **都核对无误且与其它栈不冲突**时，才可继续。区分新库空目录与已有卷，确认绑定路径实际不指向同一目录（含软链接）。静态预演不能发现宿主端口、资源已占用等运行时冲突；若 Docker 可用，继续前在同一已核对的 daemon 检查实际容器、卷与端口归属；未知即停。清除会盖过专用 env 的冲突 shell 变量；不打印 env、完整 Compose 模型或存有密钥的配置。

**镜像标签不是项目隔离的一部分。** 基础及 NAS 模板使用固定 `foray-oa-server:local`、`foray-oa-ui:local`，`-p` 不会改变标签；只能在不与其它栈或工作共享的专属 daemon/runner 上沿用原标签。若 daemon 共享，另行准备给 `server`、`ui` 指定不同且专用镜像标签的 Compose 覆盖文件，并用同一个数组的最终 `config` 核对；同一 daemon 上两个需要不同镜像版本的演练目标也必须用不同标签，不用重打原标签来切换。若基础模板的 `./logs` 源目录会共享，同样需另行覆盖/换独立工作树；NAS 的 `FORAY_DEPLOY_ROOT` 必须独立。不能确认者仅做静态预检，不执行 `up`、构建、写库或其它运行态操作。

### 已有库升级前置

1. 停相关写入和消费者，确认目标项目、库名、源/目标提交与镜像、已应用迁移、BPM 在途任务、密文键兼容、表结构和关键授权；不得在已有卷重放整个 initdb。保留旧镜像 ID/digest、发布所用配置、引入/删除的角色与权限快照；配置和密钥保管在独立受控位置。
2. 用批准的备份方式保存库与旧版本恢复材料。以下示例沿用已核对的 `source_compose`（备份源）；先停写，在同一 Bash 中运行。已有卷/目标环境必须按另行批准的方案和已核对的身份操作。不要把备份写进仓库、镜像或 CI artifacts。

```bash
(
  set -euo pipefail
  umask 077
  backup_dir=$(mktemp -d)
  "${source_compose[@]}" exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump --default-character-set=utf8mb4 -uroot --single-transaction --routines --triggers --set-gtid-purged=OFF foray_oa' \
    | gzip > "$backup_dir/foray_oa.sql.gz"
  gzip -t "$backup_dir/foray_oa.sql.gz"
  sha256sum "$backup_dir/foray_oa.sql.gz"
  printf '隔离备份：%s/foray_oa.sql.gz\n' "$backup_dir"
)
```

3. 将备份还原到与原实例隔离的 MySQL 8.0 实例：另用独立项目与卷，其中准备不含业务表的库 `foray_oa`，先核对 dump 无意外 `USE`，再次核对 `restore_compose` 是上述恢复实例（不是备份源，即使库名相同）。下例只读备份、写入该隔离恢复库，不能指向已有数据的库。恢复后比较表/列/索引、关键行数和指纹/校验和、中文与金额、权限及 BPM 历史/待办。备份可读或 SHA 一致不能单独证明恢复成功。

```bash
(
  set -euo pipefail
  test "$source_project" != "$restore_project"
  test -r "$source_env" && test -r "$restore_env" || exit 1
  if test "$source_env" -ef "$restore_env"; then exit 1; fi
  "${restore_compose[@]}" config -q
  : "${approved_backup:?先核对并指定备份文件}"
  gzip -t "$approved_backup"
  gzip -dc "$approved_backup" |
    "${restore_compose[@]}" exec -T mysql \
      sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --default-character-set=utf8mb4 -uroot foray_oa'
)
```

业务库 dump 不包含 MySQL 系统库中的账号及权限；在恢复实例按单独保管的授权快照核验应用账号，并用受控的原密钥验证密文兼容。
4. 按[迁移清单与切分步骤](../sql/mysql/README.md#6-增量迁移)在恢复副本核验已审批的 UP、权限正反例与业务。容器内导入时选核对过的 `restore_compose`（参见[容器内执行 UP](../docker/mysql/init/README.md#容器内执行已审核的-up)）；不要把备份源用作预演目标。考勤 3043 仅定义权限、不授权；遇到占用/已删/异处同码立即停。采购 25710 不向角色授权，收口维护员写权限；采购资金种子会改变授权且无 DOWN。生产变更需另行授权；通过隔离演练不等于可以直接套用命令。
5. 升级健康以容器健康/API/UI 之外的业务数据为准：记录迁移版本和退出码、保留日志、复查权限没有扩大，核对 BPM 旧任务和新申请能否按预期处理。若失败先停写/停服务、保全已变数据和日志、区分镜像失败与 DDL/DML 部分成功；MySQL DDL 可能隐式提交，不能用事务或 `DOWN` 的存在假定一键回滚。

### 回退判据

- 只在确认迁移已应用的范围、DOWN 的副作用与反向依赖顺序后，执行预演通过的 DOWN；否则先在独立实例恢复已验证的备份。阈值 DOWN 会删除结构和种子；采购对账 DOWN 会删审计表且只重建旧种子授权；资金没有配套 DOWN。保全升级窗口内新写入的数据与流程历史，不直接覆盖原卷。
- 恢复兼容的数据库与配置后，再启动已核对 revision/digest 的真实旧镜像；验证健康、合成登录/只读业务、流程历史及演练的新写数据，再回到新版本并复核。现行演练须检查 UP 幂等、逆序 DOWN、再 UP、预期失败注入和恢复、旧/新镜像身份与业务可用性。`DRILL_OK` 和同次产物是实跑证据，不能由本地静态检查推定。
- 最后只清理明确属于本次且可丢弃的临时项目、容器及卷。禁止对旧库或无法确认归属的卷做清理；真实轮换、目标环境 HTTPS 和生产发布另按[检查表](security-baseline-checklist.md)核验。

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
