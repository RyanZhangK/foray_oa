# 开源发布审计报告

> **历史审计记录，不是当前部署说明或发布授权。** 保留 2026-12-04 首发及 2026-12-19 更新证据；提交、命令、分支与 CI 状态均限各自时点。R1 的历史凭据风险须待目标环境获单独授权、完成轮换并核验旧凭据失效；R8 的可辨识风险仍按原报告单列，不能因更新文档而宣布关闭。当前门禁见[安全基线检查表](security-baseline-checklist.md)与[发布验证指南](release-verification.md)。

- 仓库：`foray_oa`
- 审计对象：`feature/foray-backend` 分支合入 `master` 后的首个开源版本 `0.1.0`（发布提交 `2516ef3`，tag `v0.1.0`）
- 审计时间：2026-12-04
- 审计范围：清理开发残留、数据脱敏、开源项目标配、规范一致性
- **结论：已推送（`master` 与 `v0.1.0`），两个 CI 全绿。唯一遗留的高风险项是生产数据库口令已进 git 历史，已决定在生产部署时手动轮换**（见「风险清单」R1 与 §9）

发布执行于 2026-12-04 完成：合并、打 tag、推送与 CI 全绿的记录见 §9。未改写任何既有提交。

> **2026-12-19 更新**：Issue #5 发布保障后的现况见 §10；§1–§9 保留为 2026-12-04 `v0.1.0` 的历史审计快照。

---

## 1. 清理清单

### 1.1 已删除（`git rm`，共 89 个被跟踪文件）

| 路径 | 数量 | 理由 |
| --- | --- | --- |
| `docs/archive/feishu-deprecated/` | 4 | 已废弃的飞书方案，含内网 IP 与主机名 |
| `docs/dev/demand/` | 7 | 给 AI 的任务书（prompt），纯开发过程产物，含内网信息 |
| `docs/dev/` 下的审计 / 联调 / 审查类文档 | 13 | 内部审计记录、联调报告、内测评估、修复记录，含内网 IP、本机绝对路径与「完成度 26%」这类会误导读者的阶段性结论 |
| `plan.md` | 1 | 内部开发计划，含 Before Snapshot 等过程记录 |
| `yudao-module-foray-attendance/review.md`、`review-round2.md` | 2 | 二级代码审查报告，含本地临时路径与测试口径，非对外文档 |
| `foray-ui/docs/` | 64 | 阶段性交付说明（`frontend-delivery-t*.md`）、设计草稿与 9 组迭代截图，与 `docs/` 重复且含本机路径 |

`docs/dev/` 被删的 13 个文件：`audit-flow.md`、`audit-schema.md`、`audit-requirement-matrix.md`、
`integration-report.md`、`internal-trial-readiness.md`、`ui-api-contract-audit.md`、
`ui-coverage-audit.md`、`ui-runtime-audit.md`、`threshold-grades-final-review.md`、
`tenant-gap-threshold-grades.md`、`login-user-fix.md`、`github-release-prompt.md`、
`threshold-grades-p01-handoff-prompt.md`。

### 1.2 已删除（未跟踪的工作区文件）

| 路径 | 理由 |
| --- | --- |
| `dump.rdb`（88 B） | Redis 快照误落到仓库根，与本项目无关；已加入 `.gitignore` 防止复发 |
| `.claude/` | 本地 agent 目录，`skills/frontend-design` 是指向 `.agents/` 的软链 |
| `.agents/skills/frontend-design/`（2 个文件） | Anthropic 的 *frontend-design* skill。它是 AI 编码助手的提示词包，对人工 contributor 无价值，还带一个第三方 LICENSE 容易被误解成项目协议，故不进仓库 |
| `skills-lock.json` | agent 工具链生成的锁文件，同上 |
| `.dsh-tmp/`（11 GB）、`.dsh-tmp-x/`（3.3 MB） | 构建缓存与本地工具链，已在 `.gitignore` 中；删除后工作目录从 12 GB 降到约 545 MB |
| `.agent-teams/` | agent 协作运行时目录，已在 `.gitignore` 中 |

### 1.3 保留

| 路径 | 理由 |
| --- | --- |
| `docs/architecture/baseline.md` | 版本矩阵、模块结构与依赖硬约束，对外贡献者需要 |
| `docs/design/designers-note.md` | 界面设计的取舍与理由，对外有价值 |
| `docs/dev/threshold-grades-spec.md` | 考勤阈值分级的设计规格，体现工程严谨性 |
| `docs/dev/threshold-grades-api-contract.md` | 阈值分级接口契约，可作对外 API 文档 |
| `sql/mysql/`（8 个文件） | 建表脚本、菜单/模板种子与增量迁移，部署必需 |
| `yudao-module-{bpm,system,infra}/*/Dockerfile`（3 个） | 上游 yudao 自带，删掉会让本仓库偏离上游、增加日后同步成本；与单体部署不冲突 |
| `foray-ui/public/fonts/` | 思源宋体子集，前端产物本地分发，不依赖外部 CDN |
| `yudao-framework/.../ip2region.xdb`（4 MB） | 上游 IP 归属地**数据文件**（非数据库），是仓库里唯一超过 1 MB 的文件，属正常资产 |

关于清理后 `docs/` 的形态：只剩 4 份（架构、设计、规格、契约），与发布意图一致；
所有被删文档在 git 历史中仍然可查（见 R1）。

---

## 2. 脱敏清单

### 2.1 已修改（进仓库的源码）

| 文件 | 改前 | 改后 |
| --- | --- | --- |
| `foray-ui/vite.config.ts:18` | `const PROXY_TARGET = process.env.VITE_PROXY_TARGET \|\| 'http://<内网段>:18080'` | `const PROXY_TARGET = process.env.VITE_PROXY_TARGET \|\| 'http://localhost:48080'` |
| `foray-ui/vite.config.ts:6-7` | 注释「…默认指向 NAS <内网段>:18080」 | 注释改为「默认 `http://localhost:48080`，即本机 foray-server；要连其它环境就写 `.env.development.local`：`VITE_PROXY_TARGET=http://<host>:<port>`」 |
| `foray-ui/src/utils/schedule-time.ts:5` | `实测（NAS <内网段>:18080）：` | `实测（本地联调环境，2026-12）：` |

这是本次唯一触碰业务代码的改动，且只动了默认值与注释，不改变任何逻辑。
`foray-ui/.env.development`（入库）只含 `VITE_API_BASE_URL=/admin-api`，无敏感信息。
新增的 `.gitignore` 规则让 `*.local` / `.env*` 不会再把本地环境写回仓库。

### 2.2 已删除文件中的敏感内容

内网 IP（`<内网段>`）、NAS 主机名（`<NAS 主机名>`）、另一段内网地址（`<另一段内网地址>`）、
本机绝对路径（`/<用户主目录>/Projects/<仓库名>`）、生产数据库口令、管理后台默认账号，
全部集中在**已删除**的开发过程文档里，随文件删除一并移出工作区。

### 2.3 保留但已核实无害的项

| 位置 | 内容 | 判定 |
| --- | --- | --- |
| `yudao-module-system/.../UserRespVO.java:64` 等 3 处 | 上游示例/测试地址（此处不再复述具体值） | 上游 yudao 的示例/测试值，与本站内网段无关，保留 |
| 上游 HTTP 请求样例（`*.http`）与加解密测试 | 上游演示默认管理员口令 | yudao 开源演示数据的默认管理员口令，不是本项目凭据；与本项目实际使用的管理账号无关 |
| `foray-server/.../application-local.yaml:48` | `password: 123456` | 上游本地开发默认值，注释已标明「本地开发」；README 已提醒本机口令不同要覆盖 |
| `yudao-module-*/.../application-{dev,local}.yaml` | `password: 123456` / `admin` / `guest` | 同上，均为上游模板默认值 |
| `foray-server/.../application.yaml:87` | 上游模板的 AES 加解密密钥（此处不复述具体值） | 与上游 `yudao-module-*/application.yaml` **逐字相同**，是上游模板默认值，本项目未用于生产；随基座保留 |
| `foray-server/.../application-nas.yaml` | 全部为 `${FORAY_*}` 环境变量占位 | 本身无凭据，作为 Docker/生产的配置模板 |

README 里为演示「连其它环境」写的地址是 RFC 5737 文档保留网段 `192.0.2.10`，不是真实地址。

### 2.4 git 历史中的残留（未处理，需用户决策）

当前工作树与暂存区已干净，但**以下内容进过历史**，仅删当前版本无法消除：

| 内容 | 首次进入历史的提交 | 涉及路径（历史版本） |
| --- | --- | --- |
| 生产数据库口令 | `1ee512c`（2026-12-04） | `docs/dev/demand/github-release-prompt.md`、`docs/dev/demand/threshold-grades-p01-handoff-prompt.md`，并在 `f317257`、`b1d50c1`、`fbc7673` 延续 |
| 内网 IP `<内网段>` | `effba59`（2026-12-03） | `docs/dev/**`、`docs/archive/**`、`plan.md`、`foray-ui/vite.config.ts`；经 `git log -S` 共命中 10 个提交（`effba59`、`1a95106`、`7236825`、`d1e09ad`、`e27fedb`、`640a725`、`23a5826`、`08e9ba5`、`1ee512c`、`f317257`） |
| NAS 主机名、管理后台默认账号 | `cea0e61`（2026-12-02）附近 | 同上文档 |

**本次未改写历史**（按约定 rebase / filter-repo / `--amend` 均为用户决策范围）。

---

## 3. 新增文件清单

### 3.1 项目文档

| 文件 | 说明 |
| --- | --- |
| `README.md` | 定位、功能特性（三业务域）、技术栈版本表、快速开始（建库 → 后端 → 前端 → 质量门）、项目结构、部署、文档索引、致谢、License |
| `LICENSE` | MIT，`Copyright (c) 2026 Foray` |
| `CHANGELOG.md` | 按 Keep a Changelog 整理 `0.1.0`，另列「已知问题」 |
| `CONTRIBUTING.md` | 环境、分支模型、提交规范、PR 要求、代码边界、安全与隐私、行为准则 |
| `CODE_OF_CONDUCT.md` | 改编自 Contributor Covenant 2.1 中文版 |
| `docs/release-audit.md` | 本文件 |

### 3.2 CI / GitHub 模板

| 文件 | 说明 |
| --- | --- |
| `.github/workflows/backend-ci.yml` | `setup-java@v4`（temurin 17）+ 依赖缓存；跑本项目自有域单测，再打 fat jar 并上传；`concurrency` 取消旧任务 |
| `.github/workflows/frontend-ci.yml` | `setup-node@v4`（Node 20）+ `npm ci`；`typecheck` → `lint` → `build`；上传 dist |
| `.github/ISSUE_TEMPLATE/bug_report.yml` | 复现步骤、期望/实际、日志、环境 |
| `.github/ISSUE_TEMPLATE/feature_request.yml` | 场景、方案、替代方案、影响面 |
| `.github/pull_request_template.md` | 变更类型、影响范围、自查清单（含质量门与脱敏项） |

后端 CI 只跑 `cn.iocoder.yudao.module.foray.**.*Test` 而不是全量 `mvn test`，原因见
[R2 与「上游继承问题」](#7-上游继承问题3-个红用例)。

### 3.3 Docker 支持

| 文件 | 说明 |
| --- | --- |
| `Dockerfile` | 多阶段：`maven:3.9-eclipse-temurin-17` 构建 `foray-server.jar` → `eclipse-temurin:17-jre` 运行；`exec` 形态 ENTRYPOINT 接收 SIGTERM；日志挂 `/logs` |
| `foray-ui/Dockerfile` | `node:20-alpine` 构建 → `nginx:1.27-alpine` 托管 `dist` |
| `foray-ui/nginx.conf` | SPA `try_files`、`/admin-api` 反代到 `server:48080`、`index.html` 不缓存、hash 资源长缓存、gzip |
| `docker-compose.yml` | MySQL 8.0 + Redis 7 + server + ui；健康检查 + 依赖顺序；init 目录只挂基础建表脚本 |
| `docker/mysql/init/` | 6 个基础建表/种子脚本的**逐字副本** + `README.md`（说明平台表需先导入、增量迁移不进 initdb） |
| `.dockerignore` | 排除 `target/`、`node_modules/`、`.git`、`.dsh-tmp*`、`docs`、截图等 |
| `.env.example` | 口令类变量一律示例值，`.env` 不入库 |

### 3.4 工程规范

| 文件 | 说明 |
| --- | --- |
| `.editorconfig` | UTF-8、LF、4 空格（前端 2 空格） |
| `.gitattributes` | `* text=auto eol=lf`、二进制与字体标记、脚本 LF、`package-lock.json` 不计入语言统计 |
| `.gitignore`（修改） | 补 `node_modules/`、`dist/`、`.eslintcache`、`.env`/`.env.*`（例外 `.env.example`）、`**/*.local.yaml`、`dump.rdb`/`*.rdb` |

### 3.5 图片

| 文件 | 说明 |
| --- | --- |
| `docs/images/overview.png` | 概览页截图，1440×1200 |
| `docs/images/attendance.png` | 考勤页截图，1440×1000 |

来自仓库原有截图（`foray-ui/docs/screenshots-final/`），读取 PNG 元数据确认无 tEXt/iTXt
等隐藏信息；画面内的姓名与金额是界面自带的演示数据。

---

## 4. 审计结果

| # | 审计项 | 结论 | 依据 |
| --- | --- | --- | --- |
| 1 | 敏感信息（当前树） | **过** | `git grep` 扫内网 IP / 本机路径 / 主机名 / 口令串：仅剩上游 yudao 的示例地址与模板默认口令，见 2.3 |
| 1b | 敏感信息（git 历史） | **不过（需用户决策）** | 生产数据库口令、内网 IP、主机名进过历史，见 2.4、R1 |
| 2 | 大文件 | **过** | `git ls-files` 最大 4 MB 的 `ip2region.xdb`（上游数据文件），其余 ≤ 220 KB；`foray-server.jar`（约 200 MB）在 `.gitignore` 的 `target/` 内 |
| 3 | `.gitignore` 完整性 | **过** | `target/`、`node_modules/`、`dist/`、`.dsh-tmp*/`、`*.log`、`logs/`、`.env*`、`dump.rdb` 均已覆盖；`git status` 干净 |
| 4 | 文档一致性 | **有条件过** | 新增/修改的 md 相对链接全部可达（脚本校验 0 断链）；README 中**未在本机重新执行**的命令见 §5 |
| 5 | 构建可复现 | **有条件过** | 见 §5：前端三项质量门在改动前实测 exit 0，改动仅涉及 3 行注释与默认值；后端因本地工具链被一并清理（§5.3）未能重新跑 |
| 6 | 协议合规 | **过** | 上游 `yudao-cloud` 与 `ruoyi-vue-pro` 的 LICENSE 均已实取核验为 MIT（`Copyright (c) 2021 yudao-cloud` / `ruoyi-vue-pro`）；本仓库 MIT + README「致谢」节明示基于 `master-jdk17` 基座并遵守其协议 |
| 7 | README 事实核查 | **过** | 版本号取自 `pom.xml` / `package.json`；`npm run typecheck\|lint\|build` 为真实脚本；`finalName` 与产物路径核对 `foray-server/pom.xml:96`；端口、profile、环境变量逐条对照 `application*.yaml` |

---

## 5. 验证记录

### 5.1 已执行的验证

| 项目 | 方法 | 结果 |
| --- | --- | --- |
| 敏感串扫描 | `git grep -n -I -E '<内网段前缀>\|<第二段内网前缀>\|<本机绝对路径前缀>\|<NAS 主机名>\|<口令前缀>'` | 仅剩上游示例值，见 2.3 |
| 口令扫描 | `git grep -n -I -E 'password[[:space:]]*[:=]…'` 扫 `*.yaml/*.yml/*.properties` | 全部为上游模板默认值 |
| 密钥文件 | `git ls-files \| grep -iE '\.(pem\|key\|p12\|jks\|keystore\|pfx)$'` | 无命中 |
| 大文件 | `git ls-files -z \| xargs -0 du -k \| sort -rn \| head` | 见第 4 节第 2 项 |
| YAML 语法 | PyYAML `safe_load` 解析 5 个新增 YAML | 全部 OK |
| 相对链接 | 脚本遍历新增 md 的 `](...)` 并检查目标存在 | 0 断链 |
| 前端质量门 | `npm run typecheck` / `lint` / `build` | 三者 exit 0（改动前实测） |
| 后端自有域单测 | `mvn -pl foray-server -am -Dtest='cn.iocoder.yudao.module.foray.**.*Test' -Dsurefire.failIfNoSpecifiedTests=false test` | BUILD SUCCESS，schedule 163 / attendance 96 / foray-server 108，0 失败 |
| 上游代码未改 | 与 `yudao-cloud master-jdk17`（`762b253`）逐字节 diff `CodegenEngine.java`、`CodegenEngineMasterSubPackageTest.java` | 完全一致 |
| 初始化脚本一致性 | `cmp` `sql/mysql/*.sql` 与 `docker/mysql/init/*.sql` | 6 个文件逐字相同 |
| CI 测试选择器 | 用 `bash -c` 验证 `-Dtest="…**.*Test"` 的 shell 展开 | 与 Maven 实际收到的一致（换用双引号避免 sh 保留单引号） |
| 后端构建（联网） | 重新准备 Temurin 17.0.21.1 + Maven 3.9.16 后跑 §5.1 的单测命令 | BUILD SUCCESS，surefire 汇总 schedule 116 / attendance 163 / procurement 96 / foray-server 14，共 389 个用例、0 失败 |
| 后端打包 | `mvn -B -pl foray-server -am -DskipTests package` | BUILD SUCCESS，产出 `foray-server.jar` 204 MB（204,789,561 B），`Start-Class` 为 `cn.iocoder.yudao.server.ForayServerApplication` |
| 干净克隆复现 | `git clone --depth 1 --branch <发布分支> file://<repo>` 到临时目录，按 README 与 CI 走一遍 | 克隆体 38 MB / 3024 文件；无 `.env`、`target/`、`node_modules` 漏入；敏感串仅剩本报告的指代 |
| 前端 CI 全流程（克隆体） | `npm ci` → `typecheck` → `lint` → `build` | 依次 exit 0，产物含 `index.html`、`assets/`、`fonts/` |
| 后端 CI 全流程（克隆体） | `mvn -B -pl foray-server -am -DskipTests package` | exit 0，产出 196 MB jar |
| GitHub Actions 实跑 | push 后 `Backend CI` / `Frontend CI` | 两个 workflow 均 **success**（后端单测 108 + 163 + 96 全过，打包成功；前端四步全过） |
| `docker compose config` | 以 `.env.example` 复制出的 `.env` 校验插值 | 通过；compose 需要的 2 个必需变量、`nas` profile 需要的 12 个 `FORAY_*` 变量均有提供，零缺失 |

### 5.2 Docker 相关验证的局限

`docker compose config` 已通过（见 §5.1）。但 `docker build` / `docker compose up` **未执行**：
本机虽有 Docker 29.10.1，当前用户不在 `docker` 组，访问 `/var/run/docker.sock` 被拒
（`permission denied while trying to connect to the docker API`），也没有免密 sudo。
因此镜像构建与容器启动仍是未验证项。

已做的静态对齐：

- 后端产物路径与 `finalName` 对齐 `foray-server/pom.xml`，且 §5.1 已实际打出同名 jar；
- 生产 profile `nas` 的 12 个 `FORAY_*` 环境变量与 compose 的 `environment` 段逐一比对，零缺失；
- 前端 `dist/` 结构（`index.html` + `assets/` + `fonts/`）与 nginx 配置的 `root`、`try_files`、
  `location /assets/` 规则一致；
- MySQL 只挂载基础建表脚本；含 `-- DOWN` 段的增量迁移**未**挂进 initdb，理由写在
  `docker/mysql/init/README.md`。

首次 `docker compose up` 仍需在有 docker 组权限的机器上实测一次（见 R3）。

### 5.3 后端构建已重新验证

审计初期为定位上游失败用例，删除过本地 `.dsh-tmp/`，连带删掉了离线 JDK 17 与 Maven
工具链。发布前重新准备了 Temurin 17.0.21.1（从清华 Adoptium 镜像取，GitHub 直连在国内网络下
单线程约 85 KB/s，中断需断点续传）与 Maven 3.9.16，并完成：

- 单测全绿（389 个用例，见 §5.1）；
- fat jar 打包成功；
- 干净克隆后前后端 CI 流程在本地复现成功；
- 推送到 GitHub 后两个 workflow 实跑成功。

### 5.4 未在本机执行 README 中的部分命令

| 命令 | 未执行原因 |
| --- | --- |
| `mysql -uroot -p -e "CREATE DATABASE …"` 及后续导入 | 本机没有 MySQL 实例；语句为标准 DDL，字符集与 `sql/mysql/README.md` 的约定一致 |
| 平台表导入（`ruoyi-vue-pro.sql`） | 本仓库不含该文件，命令中的文件名是 yudao 上游的通行文件名，而非本仓库路径 |
| `java -jar … --spring.profiles.active=local` | 需要已建好的库与 Redis 实例；jar 本身已构建并校验 `Start-Class`，但未实际起服务 |
| `npm run dev` | 本机会因 `fs.inotify` 实例耗尽报 `EMFILE`（已写进 README 的 `CHOKIDAR_USEPOLLING=1` 提示）；`npm ci` / `typecheck` / `lint` / `build` 均已实测通过 |
| `docker compose up -d --build` | 当前用户无 docker 组权限，见 5.2 |

---

## 6. 风险清单

### R1（高）生产数据库口令已进 git 历史 —— 处置：部署时手动轮换

口令出现在 `docs/dev/demand/github-release-prompt.md` 等文档中，自 `1ee512c` 起进入历史。
任何拿到仓库历史的人都能 `git show` 出它。

**处置决定（用户，2026-12-04）**：不改写历史，在**生产部署时手动轮换**该口令。

附带条件与现状：

- 仓库当前是 **private**，这次推送把 110 个提交与含口令的历史一并推到了 GitHub；
  一旦仓库转为 public，该口令即视为完全公开；
- 轮换完成前，**不要把仓库设为 public**；
- 轮换范围要覆盖所有用过该口令的 MySQL 实例，不只是当前这台；
- 历史里的内网 IP 与主机名同理（同样不重写历史）。

### R2（中）后端 CI 不跑全量测试

依赖 `master-jdk17` 的上游 codegen 测试有 3 个红用例（见 §7），CI 因此限定在
`cn.iocoder.yudao.module.foray.**.*Test`。代价是**上游模块回归不会被 CI 捕获**——这与上游
一致（上游自己也是红的），但下游若改动 `yudao-framework` 需自己额外验证。

### R3（中）Docker 文件未经实际构建验证

见 5.2。`docker compose config` 已通过，变量零缺失；但 `docker build` / `docker compose up`
因当前用户不在 `docker` 组而未能执行。风险点集中在两处：Maven 多阶段构建首次拉依赖耗时
较长（缓存层已按 POM 切分），以及基础镜像里是否自带 `settings.xml`（默认应该没有，
若 CI 依赖私有仓库需另加）。

### R4（低）阈值分级增量迁移需要手动执行

`sql/mysql/foray_attendance_rule_grades.sql` 含 UP/DOWN 两段，不能整文件执行，也没进
`docker-entrypoint-initdb.d`。新部署要按 `docker/mysql/init/README.md` 的 `sed` 写法手工切段执行，
容易被漏。

### R5（低）`.env` 缺失时 compose 直接报错退出

`docker-compose.yml` 用 `${MYSQL_ROOT_PASSWORD:?…}` 强制要求该变量，这是刻意的（防止用空口令
起库），但用户必须先从 `.env.example` 复制。README 已写明。

### R6（低）截图中的演示姓名

`docs/images/*.png` 里的姓名（陈屿、孟舟、林淼等）与金额是前端自带演示数据，
与真实成员无关；如有顾虑可替换为空白态截图。

### R7（低）upstream 同步成本

本仓库把 `yudao-framework` / `yudao-module-{system,infra,bpm}` 的代码直接放进仓库（未用
submodule），与上游 `master-jdk17` 同步需手工比对。`CONTRIBUTING.md` 已写明改上游模块要有理由。

### R8（低）本报告里仍有可辨识的指代

本报告用 `<内网段>`、`<NAS 主机名>`、上游演示默认口令这类**指代**而非具体地址与口令，
但内网段前缀与 NAS 主机名仍可被圈内人对应上。仓库若长期保持 public，可再模糊一层。

---

## 7. 上游继承问题（3 个红用例）

`yudao-module-infra/.../CodegenEngineMasterSubPackageTest` 在 `yudao-cloud master-jdk17`
（`762b253`）上就有 3 个失败用例，**与本项目无关**：

- 本地 `CodegenEngine.java` 与 `CodegenEngineMasterSubPackageTest.java` 与上游**逐字节相同**；
- 断言期望 `yudao-module-infra/src/main/java/...`（改包前的旧路径形态），而
  `CodegenEngine.java:653-661` 实际生成
  `yudao-module-infra/yudao-module-infra-server/src/main/java/...`（带 `-server` 段）；
- 即上游自身在改包后未同步更新该测试。

处理方式：不改上游代码（改了就偏离基座），CI 只跑本项目自有域用例，并在 `backend-ci.yml`
的注释与 `CHANGELOG.md`「已知问题」里写明。

---

## 8. 边界与未做的事

- 未改写 git 历史（R1 已由用户决定：不改写，部署时手动轮换口令）。
- 未改动业务代码逻辑；唯一触碰前端代码的是 `vite.config.ts` 的代理默认值与注释、
  `schedule-time.ts` 的注释。
- 未接入后端代码风格检查（checkstyle / spotless）。现状：根 `pom.xml` 没有任何格式化插件，
  全量格式化会把上游 yudao 的代码一起改动，与「同步上游」冲突；建议后续单独开 PR，
  只对本项目自有模块（`yudao-module-foray-*`、`foray-server`）启用 spotless。
- 未执行 `docker build` / `docker compose up`（R3）。
- 未实际启动后端服务（需要已建库的 MySQL 与 Redis）。
- 审计中发现但不修的问题：无新增代码缺陷；仅记录 §7 的上游测试滞后。

---

## 9. 实际发布执行记录（2026-12-04）

| 步骤 | 命令/操作 | 结果 |
| --- | --- | --- |
| 后端单测（联网重跑） | `mvn -B -pl foray-server -am -Dtest="cn.iocoder.yudao.module.foray.**.*Test" -Dsurefire.failIfNoSpecifiedTests=false test` | BUILD SUCCESS，389 个用例 0 失败 |
| 后端打包 | `mvn -B -pl foray-server -am -DskipTests package` | BUILD SUCCESS，`foray-server.jar` 204 MB |
| 干净克隆复现 | `git clone --depth 1 --branch feature/foray-backend file://<repo>` 到临时目录后跑前后端质量门 | 前端 4 步、后端打包全部 exit 0 |
| 合并到 master | `git checkout master && git merge --ff-only feature/foray-backend` | 快进成功，`master` = `2516ef3` |
| 打 tag | `git tag -a v0.1.0 -m "Foray OA 0.1.0：首个开源版本"` | 已创建 |
| 推送 | `git push origin master`、`git push origin v0.1.0` | `9ec9241..2516ef3 master -> master`，tag `v0.1.0` 已推送 |
| GitHub Actions | 推送触发 `Backend CI` / `Frontend CI` | 两个 workflow 均 **success** |

推送后的远程状态：`refs/heads/master` = `2516ef3`，`refs/tags/v0.1.0` → `28b1906`
（指向 `2516ef3`）。仓库 `RyanZhangK/foray_oa` 当前为 **private**，默认分支 `master`，
GitHub 已识别 MIT 许可证。

### 9.1 仍待人工完成

1. **生产部署时轮换数据库口令**（R1），完成前不要把仓库设为 public；
2. 仓库 Settings 里补 About 简介与 topics；按需开启 Secret Scanning / Discussions；
3. 有 docker 组权限的机器上实测一次 `cp .env.example .env && docker compose up -d --build`（R3）；
4. 基于 `v0.1.0` 打一个 GitHub Release，说明直接用 `CHANGELOG.md` 的 `[0.1.0]` 段。

---

## 10. 2026-12-19 Issue #5 发布保障更新（不删除上文历史记录）

本节记录 2026-12-19 的现况；§1–§9 是 2026-12-04 `v0.1.0` 的审计快照，保留不删（仅将可直接识别的地址/口令指代进一步脱敏为占位）。
状态口径：`待证` 表示尚无当次运行证据，不得以静态配置或历史成功记录替代。

### 10.1 原风险项的现况

| 风险 | 2026-12-04 记录 | 2026-12-19 现况（带证据/条件） |
| --- | --- | --- |
| R1 生产数据库口令进过 git 历史 | 部署时手动轮换 | **未关闭**。未改写历史；轮换与旧凭据失效验证属目标环境操作，需另行授权。检查表见 [`security-baseline-checklist.md`](security-baseline-checklist.md) B1/B2；完成前不得将仓库设为 public |
| R2 后端 CI 不跑全量测试 | 上游 codegen 3 个红用例；只跑 foray 测试 | **维持**。`release-verify.yml` 仍只跑 `cn.iocoder.yudao.module.foray.**.*Test`，不掩盖上游既有失败；这是覆盖范围限制，不是回归通过 |
| R3 Docker 文件未经实际构建验证 | `docker build` / `compose up` 未执行，用户无 docker 组权限 | **未关闭（待证）**。2026-12-19 本机仍无 Docker daemon 权限；新增 `.github/workflows/release-verify.yml`（隔离 Actions：干净构建、双镜像、临时 Compose 项目、健康检查、备份恢复/迁移/回滚），并补齐 server/ui healthcheck、平台表与最小 BPM 表初始化。本地仅 `docker compose config -q`（基础 + NAS）通过；**当次 Actions run 尚待 Captain 控制推送验证分支触发**，证据见 [`release-verification.md`](release-verification.md) §4 |
| R4 阈值分级增量迁移需手动执行 | 未进 initdb，需手工切 UP 段 | **说明补齐，执行待隔离演练**。`docker/mysql/init/README.md` 与 README 已写明 initdb 只放基础副本、增量只执行 UP；`docker/verify/release-drill.sh` 覆盖 UP×2 → DOWN → UP、备份恢复、失败注入与旧镜像回退，但脚本尚未在 Docker/MySQL 环境执行，**待证** |
| R5 `.env` 缺失时 compose 报错 | 必需变量强制 | **模板补全并复验**。`.env.example` 列出部署拓扑/端口/口令/调度全部变量，`.env.nas.example` 使用占位；`docker compose config -q` 基础与 NAS 均 exit 0。NAS 覆盖层的 `FORAY_DEPLOY_ROOT` 改为必填（无真实路径默认值） |
| R8 报告中仍有可辨识指代 | 文中使用内网段前缀/主机名 | **进一步脱敏**。`README.md` 改用 `<NAS_HOST>` / `/path/to/foray-oa`；`.env.nas.example` 与 `docker-compose.nas.yml` 去掉真实主机名、内网地址、真实部署路径；本审计中可直接识别的地址/默认口令/密钥值改为占位（历史提交本身不在本次范围，仍见 R1） |

### 10.2 2026-12-19 新增/更新的交付（均在 Issue #5 t4 范围内）

- 容器与编排：`docker-compose.yml`（健康检查、`ui` 依赖 `server` healthy、端口/前缀参数化、mock 固定关闭、调度开关）、`docker-compose.nas.yml`（部署根目录占位/必填、日志轮转、端口覆盖）、`Dockerfile`（运行阶段 curl/tzdata 与版本 labels）。
- 初始化：`docker/fetch-platform-schema.sh`（固定 commit + SHA256 校验上游平台表 SQL）；`docker/mysql/init/01-yudao-bpm-schema.sql`（8 张 BPM 最小兼容表，补上游 SQL 不含 `bpm_*` 的缺口）；`docker/mysql/init/README.md`（00/01/foray 顺序、六个副本 `cmp` 同步、增量不进 initdb）。
- 环境模板：`.env.example`、`.env.nas.example` 全变量与脱敏占位；真实值仅存未跟踪的 `.env` / `.env.nas`。
- 验证：`.github/workflows/release-verify.yml`（Actions 隔离环境，只读权限、无生产 secrets、仅合成数据、不部署）；`docker/verify/release-drill.sh` + `docker/verify/sql/drill-data.sql`；版本清单生成。
- 文档：`README.md`（启动依赖、SQL 初始化顺序、Docker 一键流程、健康检查语义、环境变量全集、NAS 拓扑与升级/回滚、CI 覆盖与已知限制）；`docs/release-verification.md`；`docs/security-baseline-checklist.md`。

### 10.3 当前发布门禁

- **未通过**。OA-19 的容器构建、栈启动、健康检查、备份恢复/迁移/失败回滚仍是`待证`，需当次 Actions 隔离 run 的 artifact；
  OA-01/02 的账号初始化、凭据轮换、HTTPS 核验仍是`待核`，需另行授权在目标环境执行并记录脱敏证据。
- 补证条件：Captain 控制推送验证分支（或手动触发 `release-verify`），保留当次 `toolchain.txt`、`version-manifest.txt`、
  `compose-up.log`、`container-health.txt`、`recovery-drill.log` 与 `compose-logs.txt`；OA-01/02 按检查表逐项补证。
