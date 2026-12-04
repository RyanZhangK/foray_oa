# Foray OA · 开源发布准备提示词

将以下内容**整体**作为新会话的首条指令粘贴。

---

## 你的任务

你是 Foray 战队 OA 项目的**发布工程师**。项目功能开发已完成，现在要正式开源发布到 GitHub。你要做三件事：**清理开发残留 → 补齐开源项目标配 → 审计脱敏与规范**。

仓库 `/home/ryanz/Projects/foray_oa`（下文 `<repo>`），当前分支 `feature/foray-backend`，HEAD `1ee512c`，远程 `https://github.com/RyanZhangK/foray_oa.git`。

**注意工作区状态**：110 个提交全部只在本地，`master` 和 `origin/master` 停在很早期的空提交。发布要做的是「把功能合到 master 并推上去」，但**先别急着 push**，等审计过了再说。

## 关于「删」的一个重要判断

你说要「把开发用的文档、agent 文档、日志、临时文件清理干净」。本鲸鱼娘建议**区分对待**，别一刀切：

- **真的该删**：临时脚本、构建垃圾、本地工具链、日志、`dump.rdb`、agent 运行时状态。
- **建议保留但要处理**：`docs/` 下的设计规格（`threshold-grades-spec.md`）和架构基线（`baseline.md`）——这些是**对外有价值的工程文档**，热门开源项目恰恰靠这些体现专业度。而 `docs/dev/demand/*prompt.md` 这类「给 AI 的任务书」是**开发过程产物**，不适合出现在开源仓库里。

具体清单见下面第三部分，每一类都写清了处置方式。如果你判断某类该保留，按你的判断来，但**在最终报告里说明理由**。

---

## 第一步：先摸清现状（关键事实已由前置调研确认，可直接采信）

### 仓库规模
- 已跟踪 **3085** 个文件，未跟踪未忽略 **7** 个。
- 工作目录 **12G**（大量是 `.dsh-tmp` 构建产物，已在 `.gitignore` 里）。

### 现有结构
```
<repo>/
├── .agents/skills/frontend-design/   ← 2 个文件，未跟踪
├── .claude/skills/                   ← 空目录，未跟踪
├── .agent-teams/                     ← 已在 .gitignore
├── docs/
│   ├── architecture/baseline.md              (1)
│   ├── archive/feishu-deprecated/            (4)
│   ├── design/designers-note.md              (1，未跟踪)
│   └── dev/                                  (20，含 demand/ 7 个)
├── foray-server/          ← 单体聚合，端口 48080
├── foray-ui/              ← Vue3 + TS + Vite5 + Element Plus
├── sql/mysql/             ← 8 个文件
├── yudao-{dependencies,framework,module-system,module-infra,module-bpm}/
├── yudao-module-foray-{schedule,attendance,procurement}/
├── plan.md  skills-lock.json  dump.rdb  lombok.config  pom.xml
```
（`dump.rdb` 是 Redis 快照文件误落到仓库根，88 字节，**必须删**）

### 技术栈（写 README/CI/Docker 要用的准确版本）
- 后端：Java **17**、Spring Boot **3.5.16**、Maven、`revision=2026.11-SNAPSHOT`、artifactId=`foray`
- 前端：Vue3 + TS + Vite5 + Element Plus + Pinia + axios，`foray-ui/package.json` version `0.1.0`，有 `package-lock.json`、`eslint.config.js`、`.prettierrc.json`
- 数据库：MySQL 8.0、Redis
- 基座：**yudao-cloud `master-jdk17`**（这是上游开源项目，README 必须致谢并遵守其协议）

### 现有的质量门（CI 应该照搬这些，不要自创）
```bash
# 后端
export JAVA_HOME=<jdk17>
mvn -B -Dmaven.repo.local=$PWD/.dsh-tmp/m2 -pl foray-server -am -DskipTests package
# 前端（在 foray-ui/ 下）
npm run typecheck   # vue-tsc --noEmit
npm run lint        # eslint . --max-warnings 0
npm run build       # vue-tsc --noEmit && vite build
```
**当前基线**：后端测试 158 个全绿，前端三项 exit 0。

### ⚠️ 后端没有任何代码风格检查
根 `pom.xml` 里**没有 checkstyle / spotless / pmd**。这带来一个真实的权衡：
- 加 checkstyle 会立刻暴露出大量历史违规，CI 会红，你得决定是「批量格式化」还是「只检查新增文件」。
- 不加，又和热门 Java 项目（基本都有 spotless）差距明显。

本鲸鱼娘的建议：**先上 spotless 的 `apply` 做一次全量格式化，再开 `check`**。yudao 基座本身的代码风格是统一的（上游有规范），全量格式化后 diff 应该可控。如果发现 diff 巨大到不可控，就退而求其次：只对 `yudao-module-foray-*` 和 `foray-server` 开启。**这个判断由你做，报告里说清**。

### 环境（本机没有 JDK17/mvn/npm 在 PATH 上）
```bash
cd <repo>
export JAVA_HOME=$PWD/.dsh-tmp/integ/tools/jdk-17.0.21.1+2
export PATH=$JAVA_HOME/bin:$PWD/.dsh-tmp/integ/tools/apache-maven-3.9.11/bin:$PATH
mvn -B -o -Dmaven.repo.local=$PWD/.dsh-tmp/m2 ...
```
`-o` 离线模式，依赖已缓存。Node 用系统自带即可（`npx` 可用）。

**两个本机坑**：
- `fs.inotify.max_user_instances=128` 已用满，`npm run dev` 会 `EMFILE` 崩。跑 dev server 要 `CHOKIDAR_USEPOLLING=1`。
- 每个 bash 调用的 `/tmp` 互相隔离，临时产物放 workspace 内。

---

## 第二步：数据脱敏（**最高优先级，做完再谈其他**）

本鲸鱼娘已经扫出真实污染，这是发布前的硬阻断项。**自己再全量扫一遍，不要只信这份清单**。

### 已确认的问题

**1. 内网 IP 硬编码进源码（15 个文件命中）**

`192.168.15.163` / `RyanNAS` / `10.126.126.5` 出现在：
- `foray-ui/vite.config.ts:6,18` —— `PROXY_TARGET` 默认值写死 NAS 地址
- `foray-ui/src/utils/schedule-time.ts:5` —— 注释里写「实测（NAS 192.168.15.163:18080）」
- `docs/dev/` 下 9 个文档、`docs/archive/` 下 3 个、`plan.md`

**处置**：
- 源码文件必须改成占位符，`vite.config.ts` 改成 `process.env.VITE_PROXY_TARGET || 'http://localhost:48080'`
- 注释里的实测记录改成「本地环境」这种脱敏表述
- 文档如果保留，同样替换；如果归档，整体移出

**2. 本机绝对路径（多个文件）**

`/home/ryanz/Projects/foray_oa` 出现在 `docs/dev/*.md`、`docs/dev/demand/*.md`。这些是**开发过程文档**，按第三部分处理时基本会被移走或删除。**但保留的任何文档都必须清理**。

**3. 上游遗留的示例密码**

`foray-server/src/main/resources/application-local.yaml:48` 有 `password: 123456`，`application.yaml:87` 有 AES 密钥 `XDV71a+xqStEA3WH`。这些是 yudao 上游的默认值：
- `application-local.yaml` 是**本地开发配置**，开源项目里通常保留（对上 contributors 有用），但要确认里面没有真实凭据。
- `application.yaml:87` 的密钥——查清它是上游模板默认值还是你实际在用的。**如果生产在用，必须挪到环境变量**。

**4. NAS 数据库密码**

本鲸鱼娘知道它在 `qOAlrqdhdUpE2nH5rwm5ZzWi`（记录在 `docs/dev/tenant-gap-threshold-grades.md` 等处）。**这是真实可用的生产凭据，绝不能进开源仓库**。凡是保留的文档里出现它，一律替换成 `<DB_PASSWORD>`。同时提醒用户：这个密码已经出现在本地 git 历史里，如果仓库要公开，**建议轮换**。

### 扫描命令（你自己跑，别只信清单）

```bash
cd <repo>
git grep -n -I -E "192\.168\.|10\.[0-9]+\.[0-9]+\.[0-9]+|/home/ryanz|qOAlrqd|RyanNAS|admin123" -- . | grep -v "\.png\|\.jpg"
# 密码类
git grep -n -I -E "password\s*[:=]\s*[^ $]" -- '*.yaml' '*.yml' '*.properties'
# 私钥/证书
git ls-files | grep -iE "\.(pem|key|p12|jks|keystore)$"
# 大文件
git ls-files -z | xargs -0 du -h 2>/dev/null | sort -rh | head -20
```

**同时检查 git 历史**：如果敏感文件曾经提交过，只删当前版本没用——`git log --all --full-history -- <path>` 查一下。如果确实进过历史，**不要自己 rebase 改写历史**，在报告里标出来让用户决定（改写历史是不可逆的高风险操作）。

---

## 第三步：清理

按这个清单处理。**每一类都说明你的实际处置**。

| # | 路径 | 建议处置 | 注意 |
|---|---|---|---|
| 1 | `dump.rdb` | **删除** | Redis 快照落错位置，无关文件 |
| 2 | `.agent-teams/` | **删除** | 已在 .gitignore，但目录还在，清掉 |
| 3 | `.claude/` | **删除** | 空目录 |
| 4 | `skills-lock.json` | **删除** | agent 工具链产物 |
| 5 | `.agents/skills/frontend-design/` | **删除或保留看你判断** | 它是 Anthropic 的 skill，有 LICENSE；如果你觉得对 contributors 有价值可以保留并放进 `.agents/` 说明，但更常见的做法是不进仓库 |
| 6 | `.dsh-tmp/` `.dsh-tmp-x/` | **删目录内容** | 12G 主要在这，已在 .gitignore，但要确认磁盘释放 |
| 7 | `plan.md` | **删除** | 内部开发计划，134 行，含 Before Snapshot 等内部记录 |
| 8 | `docs/dev/demand/`（7 个 prompt.md） | **删除** | 给 AI 的任务书，纯开发过程产物 |
| 9 | `docs/dev/*.md`（13 个审计/报告类） | **判断** | 见下 |
| 10 | `docs/archive/feishu-deprecated/`（4 个） | **删除** | 已废弃的飞书方案 |
| 11 | `docs/design/designers-note.md` | **保留**（清理后） | 设计理念对外有价值 |
| 12 | `docs/architecture/baseline.md` | **保留**（清理后） | 架构文档，对外有价值 |
| 13 | `docs/dev/threshold-grades-spec.md` | **保留**（清理后） | 规格文档体现工程严谨性 |
| 14 | 各 `yudao-module-*/.../Dockerfile` | **看情况** | 3 个上游 Dockerfile，单体部署用不上，但删了会偏离上游 |

**第 9 项展开**（`docs/dev/` 下 13 个审计/报告类文档，这是最大的一块判断题）：

- `audit-flow.md` / `audit-schema.md` / `audit-requirement-matrix.md` —— 内部审计记录，"审计对象：/home/ryanz/..."，**建议删除**
- `integration-report.md` / `internal-trial-readiness.md` —— 联调与内测报告，含大量内部 IP 和数据，**建议删除**
- `ui-api-contract-audit.md` / `ui-coverage-audit.md` / `ui-runtime-audit.md` —— 前端审计，含"完成度 26%"这类会误导读者的结论，**建议删除**
- `threshold-grades-api-contract.md` —— **接口契约，建议保留**（这是对外 API 文档的好材料）
- `threshold-grades-final-review.md` / `tenant-gap-threshold-grades.md` / `login-user-fix.md` —— 内部修复记录，含敏感信息，**建议删除**

清理完 `docs/` 应该剩下：`architecture/baseline.md`、`design/designers-note.md`、`dev/threshold-grades-spec.md`、`dev/threshold-grades-api-contract.md`，**且全部脱敏**。

---

## 第四步：补齐开源项目标配

### 4.1 README.md（最重要）

参照热门 Java 全栈开源项目的通行结构，**至少包含**：

1. **项目名 + 一句话定位 + badges**（build status、license、java version、release）
2. **截图**（如果有条件，用 headless 截图。没有就跳过，别放占位图）
3. **功能特性** —— 三大业务域（日程 / 考勤 / 采购）各自做什么
4. **技术栈** —— 用上面第二步给准确版本
5. **快速开始** —— 本地跑起来的最小路径：环境要求（JDK17/Node/MySQL8/Redis）→ 建库导 SQL → 改配置 → 起后端 → 起前端。**命令要能真的跑通**，别写臆想命令
6. **项目结构** —— 用 `tree` 或表格说明各模块职责
7. **部署** —— Docker 方式 + 传统 jar 方式
8. **致谢** —— **必须致谢 yudao（芋道）项目**，说明本项目基于 `yudao-cloud master-jdk17` 基座，并遵守其协议
9. **License**

**写作要求**：中文为主（项目是中文语境），但**不要写成营销软文**。热门开源项目的 README 特点是「信息密度高、命令能复制、没有废话」。

### 4.2 LICENSE

**本地查不到上游协议**——本鲸鱼娘查过了：仓库里没有任何 `LICENSE*` 文件，根 `pom.xml` 也没有 `<licenses>` 段，yudao 的源码文件头也没有 copyright 声明。所以你得自己确认：

```bash
# 方式一：直接问上游仓库
curl -s https://raw.githubusercontent.com/YunaiV/yudao-cloud/master-jdk17/LICENSE | head -5
# 方式二：看 Gitee 镜像（芋道主仓在 Gitee）
# https://gitee.com/zhijiantianya/yudao-cloud
```

已知背景：yudao 系列项目对外声明的是 **MIT**。**但这只是记忆，你必须自己验证**——协议写错比不写更严重。

确认之后：
- 项目自身用 **MIT**（与基座一致，最省事也最常见）
- LICENSE 里的版权年份/持有人按用户信息填（可先写 `Copyright (c) 2026 Foray`，在报告里提示用户改成正式名称）
- README 里必须有醒目的一段：**「本项目基于 yudao-cloud（MIT）构建，详见致谢」**

### 4.3 .github/ 目录

```
.github/
├── workflows/
│   ├── backend-ci.yml     # Java 构建 + 测试
│   └── frontend-ci.yml    # 前端 typecheck + lint + build
├── ISSUE_TEMPLATE/
│   ├── bug_report.yml
│   └── feature_request.yml
└── pull_request_template.md
```

**CI 要点**：
- 触发：`push` 到 `master`/`develop`、`pull_request`
- 后端用 `actions/setup-java@v4`（temurin 17）+ `actions/cache` 缓存 `~/.m2`
- 前端用 `actions/setup-node@v4` + `npm ci`（**注意有 `package-lock.json`，用 `npm ci` 不是 `npm install`**）
- **不要编造不存在的脚本**，`npm run typecheck` / `lint` / `build` 都是真实存在的（见第一步）
- 后端测试 158 个，CI 里跑 `mvn test` 会真的执行，**确认这些测试在 CI 环境不需要外部 MySQL/Redis**。如果它们依赖真实数据库，要么改用 H2，要么在 CI 里起 service container。**这一步必须先本地验证 `-o` 之外再跑一次全量，别写完 CI 就推**

  ✅ **本鲸鱼娘已替你确认过**：这些测试是**纯 Mockito 单元测试**（`mock()` / `mockStatic()` / `when()`），**不依赖真实 MySQL/Redis**，CI 里不需要 service container。但**你还是要在本地跑一次 `mvn test`（不带 `-o`）确认真实网络下也绿**——离线仓库里的依赖可能和 CI 拉到的版本有差异。

### 4.4 Docker 支持

需要：
- `<repo>/Dockerfile`（后端 fat jar，多阶段构建）
- `<repo>/foray-ui/Dockerfile`（前端 nginx 静态托管）
- `<repo>/docker-compose.yml`（MySQL + Redis + server + ui 一键起）
- `.dockerignore`
- `sql/` 的初始化挂载到 MySQL 的 `/docker-entrypoint-initdb.d/`

**已知的准确信息**（直接用，别猜）：
- 后端产物：`foray-server/target/foray-server.jar`（`foray-server/pom.xml:96` 的 `<finalName>foray-server</finalName>`，约 195MB fat jar）
- 构建命令：`mvn -B -pl foray-server -am -DskipTests package`
- 前端产物：`foray-ui/dist/`
- `sql/mysql/` 有 8 个文件，注意 `foray_attendance_rule_grades.sql` 是**增量迁移**（含 UP/DOWN 段），**不能直接丢进 `docker-entrypoint-initdb.d/`**——初始化只该跑基础建表脚本，迁移要单独说明

**注意**：`nginx` 配置要处理 SPA 的 `try_files $uri $uri/ /index.html` 和 `/admin-api` 反代。**现成的配置可以参考 NAS 上的**：`ssh RyanZ@RyanNAS` 看 `/vol1/1000/foray-oa/compose/docker-compose.yml`（5.5KB）和 `nginx.conf`（2KB），本鲸鱼娘确认这两个文件存在。**但不要把内网地址和真实密码写进发布版**。

### 4.5 其他常见文件

- `.editorconfig`
- `CONTRIBUTING.md`（简要即可，说明分支模型、提交规范、如何提 PR）
- `CODE_OF_CONDUCT.md`（可用 Contributor Covenant 模板）
- `CHANGELOG.md`（从 git log 整理，110 个提交归类）
- `.gitattributes`（`* text=auto eol=lf`）

---

## 第五步：审计

做完上面的，做一轮系统审计并写报告。

### 审计项
1. **敏感信息**：第二步的扫描命令再全量跑一遍，**零命中**才算过。包括 `git log` 历史扫描。
2. **大文件**：`git ls-files` 里有没有 >1MB 的意外文件。
3. **.gitignore 完整性**：`target/`、`node_modules/`、`.dsh-tmp*/`、`*.log`、`.env*`、`dist/` 是否都覆盖。
4. **文档一致性**：README 里的每条命令**亲手跑一遍**，跑不通就改。
5. **构建可复现**：干净目录 `git clone` 后按 README 走一遍能不能跑起来（可以在临时目录试）。
6. **协议合规**：yudao 的 LICENSE 声明有没有到位。
7. **README 事实核查**：里面每个版本号、每个命令、每个路径都对照仓库核过。

### 报告
写 `docs/release-audit.md`（**这份要进仓库**，作为发布记录），包含：
- 清理清单（删了什么、留了什么、为什么）
- 脱敏清单（改了哪些文件、改前改后对比）
- 新增文件清单
- 审计结果（每项过没过）
- **遗漏与风险**（诚实列出，包括「NAS 密码已进 git 历史需轮换」这类）

---

## 边界与硬约束

- **不要 push 到 GitHub**，也不要在本会话里做 `git push`。做完准备好，让用户自己决定什么时候推。
- **不要改写 git 历史**（`rebase` / `filter-branch` / `--amend` 已有提交）。历史里有敏感信息就报告出来，让用户决定。
- **不要动业务代码逻辑**。这次只做清理、文档、CI、Docker、脱敏。如果发现代码 bug，记进报告，不修。
- 前端后端的功能代码**一行都别改**（除了脱敏必须改的 `vite.config.ts` 默认值）。
- 合到 `master` 之前先确认所有质量门是绿的。
- commit 用中文，`chore(release):` / `docs:` / `ci:` 这类前缀。

## 最终交付格式

1. **清理结果**：删了什么（带路径）、留了什么（带理由）
2. **脱敏结果**：改了哪些文件、每处的改前改后；以及历史里的残留
3. **新增文件**：README / LICENSE / CI / Docker / 其他，逐个说明
4. **审计结论**：7 项逐条「过 / 不过 / 有条件过」
5. **风险清单**：必须诚实，特别是「密码已进历史」「CI 可能因测试依赖数据库而红」这类
6. **下一步建议**：给用户的推送建议（比如「建议先轮换 NAS 密码，再推」）

**最后说明**：本提示词里给你的 IP、密码等信息**只用于告诉你「哪些东西要脱敏」**，不要把它们的真实值写进任何入库文件。