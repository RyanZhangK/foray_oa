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

只在自有或获授权的本地隔离环境或专属 runner 运行，不套用到真实 NAS、生产或未知目标。以下从仓库根、在同一个 Bash 中设置。源项目使用独立、权限 600 的未跟踪合成环境文件：基础模板用 `.env.example` 作参考；NAS 预演用 `.env.nas.example`，`FORAY_DEPLOY_ROOT` 指向本次独占的可丢弃目录。勿覆盖既有环境文件。项目名为示例，须换成经登记的独立名称；同机还要区分容器名前缀、宿主端口以及挂载源。恢复项目不用基础模板或 NAS 模板，见[空库预置](#预置空的恢复实例)。不要打开 shell 跟踪或输出完整模型/inspect；这些输出可能含口令。

```bash
drill_context=$(docker context show)  # 必须成功；核对它指向获授权的专用本地 daemon
source_project=foray-verify-source-example
source_env=/path/to/synthetic-source.env
source_compose=(docker --context "$drill_context" compose -p "$source_project" --env-file "$source_env" -f docker-compose.yml)
# 仅预演 NAS 时追加；回环或其它隔离覆盖还要在其后追加。
# source_compose+=(-f docker-compose.nas.yml)
```

新库独立试跑只需设置并核对源数组。在同一已确认的本地 Docker context/daemon 中执行；如更换 context、数组或配置，必须从头核对。`config -q` 只校验语法；在私有终端对**合成值**进行只读预检，只显示以下字段，不打印被展开的环境变量：

```bash
compose_identity() (
  set -euo pipefail
  "$@" config --format json | python3 -c '
import json, sys
m = json.load(sys.stdin)
print("project:", m.get("name"))
for name, s in sorted(m["services"].items()):
    print(name, s.get("container_name"), s.get("image"), s.get("ports", []), s.get("volumes", []))
print("volumes:", {k: v.get("name") for k, v in m.get("volumes", {}).items()})
'
)
compose_identity "${source_compose[@]}"
```

**地址隔离也要在启动前验证。** 基础模板的 UI 端口读 `FORAY_HTTP_BIND`（默认 `0.0.0.0`）；NAS 覆盖层用 `!override` 发布 `宿主端口:80`，**不读取该 bind 变量**。即使为 NAS 设置 `FORAY_HTTP_BIND=127.0.0.1`，也不能据此认定 UI 仅回环可达。基础模板可在本轮源 env 设置该变量后直接运行下面的校验；NAS 回环预演须把下面覆盖保存为仅本轮使用的未跟踪文件，不修改仓库的 Compose 文件。把 `18081` 换成本轮独占端口：

```yaml
services:
  ui:
    ports: !override
      - "127.0.0.1:18081:80"
```

NAS 组合将回环覆盖**最后**追加到实际将执行的数组（在基础、NAS 和其他预演覆盖之后）。无论基础或 NAS，实际渲染必须只有一条 UI 发布记录，目标端口 80、协议 TCP、宿主地址 `127.0.0.1`、宿主端口与已登记端口一致。再核对 `compose_identity` 列出的所有服务和宿主端口，基础模板的 MySQL/后端也不得绑定到未授权网段，NAS 模板的 MySQL/后端应无宿主映射。

```bash
# 仅 NAS 回环预演：去掉下一行注释，填入覆盖文件实际路径。
# source_compose+=(-f /path/to/this-drill-loopback.yml)
(
  set -euo pipefail
  "${source_compose[@]}" config --format json | python3 -c '
import json, sys
m = json.load(sys.stdin)
p = m["services"]["ui"].get("ports", [])
if len(p) != 1 or (p[0].get("host_ip"), str(p[0].get("published")),
                   p[0].get("target"), p[0].get("protocol")) != ("127.0.0.1", sys.argv[1], 80, "tcp"):
    sys.exit("拒绝启动：UI 未独占预期的回环端口")
for name, service in m["services"].items():
    if service.get("network_mode") == "host" or any(p.get("host_ip") != "127.0.0.1" for p in service.get("ports", [])):
        sys.exit("拒绝启动：存在宿主网络或非回环端口映射 (" + name + ")")
' 18081
)
```

回环预演须在上例成功且运行环境确实不会经反代、容器网络或宿主转发向未授权方开放时才继续。若改用专属隔离网段，须另行核对实际发布地址和宿主/网络入站策略，证明无未授权入站；否则只允许静态配置预检，不执行 `up` 或 `build`。启动后再用实际端口映射和网络策略复核，不以设置变量或通过 `config -q` 代替隔离证据。

在同一 daemon 实查容器、端口、卷及 MySQL/Redis/日志绑定路径（含软链接），确认独占且不指向旧数据；清除会盖过专用 env 的冲突 shell 变量。静态配置不能证明资源未被占用，未知即停。

`-p` 不隔离固定的 `foray-oa-server:local`、`foray-oa-ui:local` 标签。共享 daemon 或同一 daemon 上并存不同版本时，用专用覆盖分别指定两个服务的独占标签，不重打共享标签；`./logs` 若共享，另行覆盖或换工作树，NAS 使用独占 `FORAY_DEPLOY_ROOT`。以最终渲染为准，不能证明隔离则只做静态预检。

### 预置空的恢复实例

**不叠基础或 NAS 模板**，它们会导入业务表。保存以下独立模型为未跟踪的 `/path/to/restore-only.yml`，源/目标均使用 MySQL 8.0 并记录实际版本及镜像 ID。目标仅创建 `foray_oa` 空库，无网络、端口、业务挂载或消费者。独立的 `restore_env`（权限 600）只设合成的 `MYSQL_ROOT_PASSWORD`。空库使用**源库实际的 schema 默认值**，不是服务器 `@@collation_server`、客户端编码或 Compose 默认推断；OA-10 的 `oa_notice_file.name` 等新列会继承库默认值。

```yaml
services:
  mysql:
    image: mysql:8.0
    network_mode: none
    command:
      - --character-set-server=${restore_charset:?缺少源库默认字符集}
      - --collation-server=${restore_collation:?缺少源库默认排序规则}
    environment:
      MYSQL_DATABASE: foray_oa
      MYSQL_ROOT_PASSWORD: ${MYSQL_ROOT_PASSWORD:?set a synthetic restore password}
    volumes:
      - restore-db:/var/lib/mysql
volumes:
  restore-db:
```

替换专用路径和项目名，在同一专用 Bash 会话定义函数并预置；失败停止，不改用已有卷。即使在 `if` 或 `||` 中调用，任一预检失败也必须在启动前返回非零，不能只依赖 `set -e`。连接源库前先完成上节隔离和归属核对。

```bash
restore_project=foray-verify-restore-example
restore_file=/path/to/restore-only.yml
restore_env=/path/to/synthetic-restore.env
runtime_docker=(docker --context "${drill_context:?先核对隔离 daemon}")
restore_compose=("${runtime_docker[@]}" compose -p "$restore_project" --env-file "$restore_env" -f "$restore_file")
restore_volume="${restore_project}_restore-db"

resolve_mysql_id() (
  set -euo pipefail
  local expected=$1 project id identity
  shift
  test "$#" -ge 4 && test "$1" = docker && test "$2" = --context &&
    test "$3" = "$drill_context" && test "$4" = compose || exit 1
  project=$("$@" config --format json | python3 -c 'import json,sys; print(json.load(sys.stdin)["name"])') || exit 1
  test -n "$expected" && test "$project" = "$expected" || exit 1
  id=$("$@" ps -a --no-trunc -q mysql) || exit 1
  [[ $id =~ ^[a-f0-9]{64}$ ]] || { echo '拒绝：MySQL 容器 ID 缺失或不唯一' >&2; exit 1; }
  identity=$("${runtime_docker[@]}" inspect --type container --format '{{.Id}} {{.State.Status}} {{index .Config.Labels "com.docker.compose.project"}} {{index .Config.Labels "com.docker.compose.service"}}' "$id") || exit 1
  test "$identity" = "$id running $expected mysql" || exit 1
  printf '%s\n' "$id"
)

mysql_at() {
  local id=$1; shift
  "${runtime_docker[@]}" exec -i "$id" sh -c \
    'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --no-defaults --protocol=socket --default-character-set=utf8mb4 -uroot "$@"' sh "$@"
}

schema_defaults() {
  local actual
  actual=$(mysql_at "$1" -NB -e "SELECT DEFAULT_CHARACTER_SET_NAME, DEFAULT_COLLATION_NAME
    FROM information_schema.SCHEMATA WHERE BINARY SCHEMA_NAME='foray_oa';") || return 1
  [[ $actual =~ ^[a-z0-9_]+$'\t'[a-z0-9_]+$ ]] || { echo '拒绝：库默认字符集或排序规则未知' >&2; return 1; }
  printf '%s\n' "$actual"
}

# 只输出错误；不显示完整模型。
check_restore_model() (
  set -euo pipefail
  test -r "$source_env" && test -r "$restore_env" && test -r "$restore_file" || exit 1
  if test "$source_env" -ef "$restore_env"; then exit 1; fi
  local -a expected=(docker --context "${drill_context:?}" compose -p "$restore_project" --env-file "$restore_env" -f "$restore_file")
  local i
  test "${#expected[@]}" -eq "${#restore_compose[@]}" || exit 1
  for i in "${!expected[@]}"; do
    test "${restore_compose[i]}" = "${expected[i]}" || { echo '拒绝：恢复命令实际参数不符' >&2; exit 1; }
  done
  "${restore_compose[@]}" config --format json | python3 -c '
import json, sys
m = json.load(sys.stdin)
services, volumes = m.get("services", {}), m.get("volumes", {})
s = services.get("mysql", {})
v = volumes.get("restore-db", {})
if (m.get("name") != sys.argv[1] or set(services) != {"mysql"}
    or set(volumes) != {"restore-db"} or v.get("name") != sys.argv[2]
    or v.get("external") or v.get("driver_opts") or v.get("driver", "local") != "local"
    or s.get("image") != "mysql:8.0" or s.get("build") or s.get("ports") or s.get("network_mode") != "none"
    or s.get("entrypoint") or s.get("volumes_from")
    or s.get("command") != ["--character-set-server=" + sys.argv[3], "--collation-server=" + sys.argv[4]]
    or s.get("environment", {}).get("MYSQL_DATABASE") != "foray_oa"
    or not s.get("environment", {}).get("MYSQL_ROOT_PASSWORD")
    or [(a.get("type"), a.get("source"), a.get("target"), a.get("read_only", False))
        for a in s.get("volumes", [])] != [("volume", "restore-db", "/var/lib/mysql", False)]):
    sys.exit("拒绝：实际恢复模型不是专用的空 MySQL 模型")
' "$restore_project" "$restore_volume" "${restore_charset:?}" "${restore_collation:?}"
)

prepare_restore() (
  set -euo pipefail
  test "$source_project" != "$restore_project" || exit 1
  check_restore_model || exit 1
  existing=$("${runtime_docker[@]}" ps -aq --filter "label=com.docker.compose.project=$restore_project") || exit 1
  test -z "$existing" || exit 1
  volumes=$("${runtime_docker[@]}" volume ls --format '{{.Name}}') || exit 1
  while IFS= read -r name; do
    test "$name" != "$restore_volume" || exit 1
  done <<< "$volumes"
  "${restore_compose[@]}" up -d mysql
)

prepare_from_source() {
  local id defaults
  id=$(resolve_mysql_id "$source_project" "${source_compose[@]}") || return 1
  defaults=$(schema_defaults "$id") || return 1
  IFS=$'\t' read -r restore_charset restore_collation <<< "$defaults" || return 1
  export restore_charset restore_collation || return 1
  prepare_restore || return 1
}

prepare_from_source || exit 1  # 失败就停；不重新使用已存在的项目/卷
```

仅在 MySQL 启动完成后继续。不导入业务 initdb，不自动删卷；在一个独占窗口内停相关写入与消费者，不并发更换文件、容器、卷或库。核对源/目标提交、已应用迁移、表结构、关键授权、密钥兼容及 BPM 在途任务；保留旧镜像 ID/digest，配置和密钥另行受控保管。

### 备份、恢复与校验

以下函数用实际 Compose 命令与挂载、项目标签核对源和目标，确认互斥后才返回完整容器 ID。检测/导入始终用固定 ID，不用可能改绑的容器名。备份写入仓库外的私有临时目录；**把打印的 `manifest.tsv` 摘要另存到可信记录**，不要从待恢复包重新计算后当作批准值。

```bash
inspect_restore_pair() (
  set -euo pipefail
  test "$source_project" != "$restore_project" || exit 1
  check_restore_model || exit 1
  local sid rid src dst vol data_source source_volume sv rendered_source
  sid=$(resolve_mysql_id "$source_project" "${source_compose[@]}") || exit 1
  rid=$(resolve_mysql_id "$restore_project" "${restore_compose[@]}") || exit 1
  test "$sid" != "$rid" || { echo '拒绝：两端指向同一容器' >&2; exit 1; }
  local -a dc=(docker --context "$drill_context")
  src=$("${dc[@]}" inspect --type container --format '{{json .}}' "$sid") || exit 1
  dst=$("${dc[@]}" inspect --type container --format '{{json .}}' "$rid") || exit 1
  vol=$("${dc[@]}" volume inspect --format '{{json .}}' "$restore_volume") || exit 1
  # 完整 inspect 可能含环境变量，只在子进程内解析，不打印、不打开 set -x。
  data_source=$(printf '%s\n' "$src" | python3 -c '
import json, sys
m = [a for a in json.load(sys.stdin)["Mounts"] if a["Destination"] == "/var/lib/mysql"]
if len(m) != 1:
    sys.exit("拒绝：源数据目录归属不明")
if m[0].get("Type") == "volume" and m[0].get("Name"):
    print("volume:" + m[0]["Name"])
elif m[0].get("Type") == "bind":
    print("bind")
else:
    sys.exit("拒绝：源数据挂载类型或名称不明")
') || exit 1
  sv=null
  if [[ $data_source = volume:* ]]; then
    source_volume=${data_source#volume:}
    sv=$("${dc[@]}" volume inspect --format '{{json .}}' "$source_volume") || exit 1
  fi
  rendered_source=$("${source_compose[@]}" config --format json | python3 -c '
import json, sys
m = json.load(sys.stdin)
a = [v for v in m["services"]["mysql"]["volumes"] if v["target"] == "/var/lib/mysql"]
if len(a) != 1:
    sys.exit("拒绝：源模型数据目录归属不明")
a = a[0]
name = m["volumes"][a["source"]]["name"] if a["type"] == "volume" else a["source"]
print(json.dumps([a["type"], name]))
') || exit 1
  printf '%s\n' "$src" "$dst" "$sv" "$vol" "$rendered_source" | python3 -c '
import json, os, sys
src, dst, sv, vol, rendered = (json.loads(line) for line in sys.stdin)
sp, rp, sid, rid, vn = sys.argv[1:]
def require(ok, what):
    if not ok:
        sys.exit("拒绝：" + what)
def data(c, project, cid):
    labels = c["Config"]["Labels"] or {}
    require(c["Id"] == cid and c["State"]["Running"] and not c["State"].get("Paused")
            and labels.get("com.docker.compose.project") == project
            and labels.get("com.docker.compose.service") == "mysql", "容器 ID、状态或 Compose 归属不符")
    mounts = [m for m in c["Mounts"] if m["Destination"] == "/var/lib/mysql"]
    require(len(mounts) == 1, "数据目录归属不明")
    return mounts[0]
a, b = data(src, sp, sid), data(dst, rp, rid)
labels = vol.get("Labels") or {}
require(len(dst["Mounts"]) == 1 and not dst["HostConfig"].get("PortBindings")
        and dst["HostConfig"].get("NetworkMode") == "none"
        and b.get("Type") == "volume" and b.get("Name") == vn and b.get("RW")
        and vol.get("Name") == vn and vol.get("Driver") == "local" and not vol.get("Options")
        and labels.get("com.docker.compose.project") == rp
        and labels.get("com.docker.compose.volume") == "restore-db"
        and bool(b.get("Source")) and b["Source"] == vol.get("Mountpoint"), "恢复卷归属不符或有额外挂载")
if a.get("Type") == "volume":
    labels = sv.get("Labels") or {}
    require(sv["Name"] == a.get("Name") and sv.get("Driver") == "local" and not sv.get("Options")
            and labels.get("com.docker.compose.project") == sp
            and labels.get("com.docker.compose.volume") == "mysql-data"
            and a.get("Source") == sv.get("Mountpoint"), "源命名卷归属不符")
addresses = (a.get("Source", ""), b["Source"])
require(a.get("Type") in {"volume", "bind"} and all(os.path.isabs(p) for p in addresses), "源数据挂载身份不明")
x, y = (os.path.realpath(p) for p in addresses)
require((a["Type"] == "volume" and rendered == ["volume", a.get("Name")])
        or (a["Type"] == "bind" and rendered[0] == "bind" and os.path.isabs(rendered[1])
            and os.path.realpath(rendered[1]) == x), "源容器数据挂载与实际源模型不符")
require(a.get("Name") != vn and os.path.commonpath([x, y]) not in {x, y}, "源与恢复数据挂载重叠")
' "$source_project" "$restore_project" "$sid" "$rid" "$restore_volume" || exit 1
  printf '%s %s\n' "$sid" "$rid"
)
```

先运行备份。清单把格式版本、库名、源容器 ID、实测 schema 默认值与压缩 dump 的 SHA256 绑定；只复制完整的两文件包，不拼接其它备份。源默认值读不到或在备份期间改变就停。

```bash
(
  set -euo pipefail
  umask 077
  pair=$(inspect_restore_pair) || exit 1
  read -r source_mysql _ <<< "$pair" || exit 1
  defaults=$(schema_defaults "$source_mysql") || exit 1
  backup_dir=$(mktemp -d) || exit 1
  dump="$backup_dir/foray_oa.sql.gz"
  "${runtime_docker[@]}" exec "$source_mysql" sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump --no-defaults --protocol=socket --default-character-set=utf8mb4 -uroot --single-transaction --routines --triggers --set-gtid-purged=OFF foray_oa' | gzip > "$dump" || exit 1
  test "$(schema_defaults "$source_mysql")" = "$defaults" || exit 1
  gzip -t -- "$dump" || exit 1
  digest=$(sha256sum -- "$dump") || exit 1
  printf 'foray-recovery-v1\tforay_oa\t%s\t%s\t%s\n' "$source_mysql" "$defaults" "${digest%% *}" > "$backup_dir/manifest.tsv" || exit 1
  sha256sum -- "$backup_dir/manifest.tsv"  # 另存到可信记录，恢复时作 approved_manifest_sha256
)
```

恢复前需审阅 dump（单库、不越出 `foray_oa`，无库级 DDL 或外部操作），按可信记录设置 `approved_bundle`（私有只读包目录）及 `approved_manifest_sha256`。从读取到导入不要替换文件。找不到记录、文件/来源错绑、源或目标默认值未知/不同、目标不是空库，一律拒绝导入；不自动 `ALTER DATABASE`。此示例只用于**源与恢复实例均可核验的隔离演练**，不是源已失联后的灾难恢复指令。

```bash
restore_inputs() {
  local id=$1 current=$2 manifest digest recorded charset collation tag db origin extra
  manifest="${approved_bundle:?}/manifest.tsv"
  digest=$(sha256sum -- "$manifest") || return 1
  [[ ${approved_manifest_sha256:?} =~ ^[a-f0-9]{64}$ && ${digest%% *} = "$approved_manifest_sha256" ]] || return 1
  IFS=$'\t' read -r tag db origin charset collation recorded extra < "$manifest" || return 1
  [[ $tag = foray-recovery-v1 && $db = foray_oa && $origin = "$id" && -z $extra && $recorded =~ ^[a-f0-9]{64}$ ]] || return 1
  # 严格比对一行，拒绝空字段、额外行或非预期格式。
  printf '%s\t%s\t%s\t%s\t%s\t%s\n' "$tag" "$db" "$origin" "$charset" "$collation" "$recorded" | cmp -s - "$manifest" || return 1
  [[ $current = "$charset"$'\t'"$collation" ]] || return 1
  digest=$(sha256sum -- "$approved_bundle/foray_oa.sql.gz") || return 1
  [[ ${digest%% *} = "$recorded" ]] && gzip -t -- "$approved_bundle/foray_oa.sql.gz"
}

gated_restore() (
  set -euo pipefail
  local pair source_mysql restore_mysql defaults inventory
  pair=$(inspect_restore_pair) || exit 1
  read -r source_mysql restore_mysql <<< "$pair" || exit 1
  defaults=$(schema_defaults "$source_mysql") || exit 1
  restore_inputs "$source_mysql" "$defaults" || { echo '拒绝：备份来源、元数据或摘要不符' >&2; exit 1; }
  test "$(schema_defaults "$restore_mysql")" = "$defaults" || { echo '拒绝：恢复库默认值不符' >&2; exit 1; }
  inventory=$(mysql_at "$restore_mysql" -NB foray_oa -e "SELECT CONCAT_WS(':',
    (SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE BINARY SCHEMA_NAME='foray_oa'),
    (SELECT COUNT(*) FROM information_schema.TABLES WHERE BINARY TABLE_SCHEMA='foray_oa'),
    (SELECT COUNT(*) FROM information_schema.ROUTINES WHERE BINARY ROUTINE_SCHEMA='foray_oa'),
    (SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE BINARY TRIGGER_SCHEMA='foray_oa'),
    (SELECT COUNT(*) FROM information_schema.EVENTS WHERE BINARY EVENT_SCHEMA='foray_oa'));") || exit 1
  test "$inventory" = 1:0:0:0:0 || { echo '拒绝：恢复库非空或身份不明' >&2; exit 1; }
  gzip -dc -- "$approved_bundle/foray_oa.sql.gz" | mysql_at "$restore_mysql" --binary-mode foray_oa || exit 1
  test "$(schema_defaults "$restore_mysql")" = "$defaults" || { echo '失败：恢复后库默认值改变' >&2; exit 1; }
)

gated_restore || exit 1  # 必须成功；失败保留证据，不继续 UP
```

恢复后还要比较表/列/索引、关键行数和指纹、中文、金额及 BPM 历史。业务 dump 不含系统账号及权限；按另行保管的授权快照及受控原密钥核验账号、权限和密文。

1. 仅在已验收恢复副本按[迁移清单](../sql/mysql/README.md#6-增量迁移)执行审核后的单段 UP。考勤 3043 仅定义、不授权；遇冲突就停。采购 25710 不向角色授权、收口维护员写权限；资金会变更授权且无 DOWN。
2. 复核库默认值、新列的实际字符集/排序规则和排序/比较语义（OA-10 检查 `information_schema.COLUMNS` 的 `oa_notice_file.name`）。在另行获授权的隔离完整栈验证 API/UI、权限及 BPM 历史和新流程；这里的恢复实例无网络，不替代业务验证。
3. 失败先停写、保全数据和日志。MySQL DDL 可能隐式提交，不能假定事务或 DOWN 会还原一切。

```bash
(
  set -euo pipefail
  test -s "${approved_up_file:?指定已审核且不含 DOWN 的 UP 文件}" || exit 1
  pair=$(inspect_restore_pair) || exit 1
  read -r source_mysql restore_mysql <<< "$pair" || exit 1
  defaults=$(schema_defaults "$source_mysql") || exit 1
  restore_inputs "$source_mysql" "$defaults" || exit 1
  test "$(schema_defaults "$restore_mysql")" = "$defaults" || exit 1
  mysql_at "$restore_mysql" --binary-mode foray_oa < "$approved_up_file" || exit 1
  test "$(schema_defaults "$restore_mysql")" = "$defaults"
)
```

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
