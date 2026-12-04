# 考勤阈值分级 · P0/P1 收尾移交提示词

将以下内容**整体**作为新会话的首条指令粘贴。

---

## 你的任务

你是 Foray 战队 OA 项目的**收尾工程师**。「考勤阈值分级」功能已完成主体实现并部署验证，但**独立终审判定不通过**，留下 1 条 P0 + 3 条 P1。你的任务是把这 4 条修干净、补上回归用例、重新部署并复验。

**不要重做已经通过的部分。** 主体实现是按规格做对的（`>=` 口径、请假折算、档位四级取值、部门子树匹配、指纹修复），终审已逐条验证通过，不要动它们——改错方向比不改更糟。

仓库根目录 `/home/ryanz/Projects/foray_oa`（下文 `<repo>`），分支 `feature/foray-backend`，工作区当前**干净**，停在 commit `08e9ba5`。

## 第一步：先读这些文件（开工必做）

1. `<repo>/docs/dev/threshold-grades-final-review.md` —— **终审报告，你要修的就是它列的问题**。P0/P1 条目每条都给了文件:行号、现象、为什么是问题。
2. `<repo>/docs/dev/threshold-grades-spec.md` —— 权威设计规格。P1-2 涉及的「口径版本标识」在 §2。
3. `<repo>/docs/dev/threshold-grades-api-contract.md` —— 接口契约。P0-1 的字段要求见 §3。
4. `<repo>/docs/dev/tenant-gap-threshold-grades.md` —— 多租户隐患，**本次不修**，但你要知道为什么文档里说「查询不过滤租户」。

## 第二步：环境（这些都是现成的，别重复搭）

**本机没有 JDK 17、没有 mvn 在 PATH 上。** 用仓库内自带工具链：

```bash
cd <repo>
export JAVA_HOME=$PWD/.dsh-tmp/integ/tools/jdk-17.0.21.1+2
export PATH=$JAVA_HOME/bin:$PWD/.dsh-tmp/integ/tools/apache-maven-3.9.11/bin:$PATH
mvn -B -o -Dmaven.repo.local=$PWD/.dsh-tmp/m2 -pl yudao-module-foray-attendance/yudao-module-foray-attendance-server -am test
mvn -B -o -q -Dmaven.repo.local=$PWD/.dsh-tmp/m2 -pl foray-server -am -DskipTests package
```

`-o` 是离线模式，依赖已在 `.dsh-tmp/m2`。**当前测试基线 158 个全绿**，你改完应当 ≥158 且全绿。

**NAS 是唯一的验证环境**（本机 MySQL root 密码未知，不要在本机测）：

```bash
ssh RyanZ@RyanNAS          # 免密，ssh-agent 里的 id_ed25519
ssh RyanZ@RyanNAS "export MYSQL_PWD='qOAlrqdhdUpE2nH5rwm5ZzWi'; docker exec -e MYSQL_PWD=\$MYSQL_PWD foray-mysql mysql -uroot --default-character-set=utf8mb4 foray_oa -e '<SQL>'"
```

三条硬教训，每条都是本鲸鱼娘撞过的墙：
- **必须加 `--default-character-set=utf8mb4`**，否则中文显示成 `??`
- **绝对不要用 `mysql < 脚本文件`** —— 它会把整份脚本的 DOWN 段一起执行，表结构直接被撤。测迁移幂等要先 `head -N` 把 UP 段切出来再跑。
- 改动数据前先备份到 `/vol1/1000/foray-oa/backup-jars/`。

部署：

```bash
scp foray-server/target/foray-server.jar RyanZ@RyanNAS:/vol1/1000/foray-oa/app/foray-server-v2.jar
ssh RyanZ@RyanNAS "cd /vol1/1000/foray-oa && docker restart foray-server"
```

登录拿 token（账号 `admin/admin123`，**不是**前端页面上预填的 `foray`）：

```bash
T=$(curl -s -X POST 'http://192.168.15.163:18080/admin-api/system/auth/login' \
  -H 'Content-Type: application/json' -H 'tenant-id: 1' \
  -d '{"username":"admin","password":"admin123"}' \
  | python3 -c "import sys,json; print(json.load(sys.stdin)['data']['accessToken'])")
```

## 第三步：修这 4 条

### P0-1 周视图 `matchedBy` 恒为 null

**现象**：`GET /foray/attendance/week/my?weekStart=2026-12-01` 返回 `{"settled":true,"grade":"default","matchedBy":null,"ruleId":1}`。契约 §3 要求返回 `ALL` / `USER:12` / `DEPT:103`。

**根因**：`ForayAttendanceWeekServiceImpl.getMyWeek`（`:344-357`）先 settle 再 `buildWeekView`，所以永远走**已结算分支**（`buildWeekView` 在 `:526`，快照回填段在 `:539-549`）。该分支反查规则只回填了 `grade`（`:547-549`），没回填 `matchedBy`。而 `matchedBy` 只在预览分支（`ForayAttendanceConvertSupport.java:82`）里被设置过。**全仓库没有任何周视图的 `matchedBy` 回归用例**，所以 158 个测试没能拦住。

**关键设计决策（这是本鲸鱼娘做到一半的判断，你按这个走）**：
`matchedBy` **不能现查规则推断**，必须落进快照表。理由：「为什么这个人命中这条档位」是结算当时的结论，会随挂靠关系调整而失效——今天把某人从 DEPTS 档挪到 USERS 档，上周的快照仍应回答「那周是因为挂在部门 103 下才用这档」。现查只能拿到「这条规则现在适用于谁」，答不了这个问题，还会随改配置而篡改历史，违反 spec §2「结论不可追溯篡改」。

**所以要做的事**：
1. `foray_attendance_weekly_summary` 加列 `matched_by varchar(32) DEFAULT NULL`，位置 `AFTER rule_id`，注释说明 `NULL` = 加列前的历史行。
2. 在 `sql/mysql/foray_attendance_rule_grades.sql` 里加迁移段（放在现有「3. base_required_minutes_per_week」之后，编号 3.3）。用 `information_schema.COLUMNS` 判断 + `PREPARE/EXECUTE`，MySQL 8.0 不支持 `ADD COLUMN IF NOT EXISTS`。DOWN 段同样要幂等。
3. `ForayAttendanceWeeklySummaryDO` 加 `matchedBy` 字段。
4. 结算写入路径（`settleUserWeek` → `insertVersion`）要把 `resolveForUser` 得到的 `matchedBy` 存进去。`insertVersion` 签名要加参数。

   ⚠️ **`matchedBy` 不要加进指纹判据**（`ForayAttendanceWeeklySummaryMapper.selectByFingerprint` 的比对）。该类文件的既有注释已经写明理由：`matchedBy / grade` 只影响可解释性，进了指纹会让「改一次挂靠」给全公司凭空产出一版新快照。指纹继续只比 `ruleId` / `baseRequiredMinutesPerWeek` / `requiredMinutesPerWeek` / `punchFingerprint` 四项，**保持现状不要动**。

   也就是说：`matchedBy` 是「跟着结算一起写下来的附属信息」，不是「触发重算的原因」。如果某次结算因为指纹命中而被复用，那 `matchedBy` 也沿用旧版本的——这是正确的，因为结论没变。
5. 已结算分支改为 `respVO.setMatchedBy(summary.getMatchedBy())`。
6. 补回归用例：结算后调 `getMyWeek`，断言 `matchedBy` 非 null 且等于预期值。

### P1-1 `replaceTargets` 并发导致 500

**现象**：对同一条规则（如 id=2）同时发 3 个相同的 PUT，结果 1 成功 2 报 `code:500 系统异常`。

**根因**：`ForayAttendanceRuleServiceImpl.replaceTargets`（`:819-872`）是「先 `selectListByRuleId` 查现有 → 算差异 → 删旧的、插新的」，中间没有任何锁或守卫。两个并发请求在各自事务里都读到「目标不存在」，于是都走 INSERT，后提交的撞唯一键 `uk_rule_target`。

`updateRule` 上有 `@Transactional`，但默认 RR 隔离级别解决不了这个竞态——事务只保证原子性，不保证串行化。

**注意**：现有代码注释里说「差分增删是为了避免并发撞唯一键」，那只是解决了「内容没变的重复保存」，**没解决「两个请求同时判断不存在、同时插入」**。别被那条注释带偏。

**修法方向**（本鲸鱼娘已替你查过环境，选哪个由你定，但要写清理由）：

- **方案 A：数据库悲观锁**。`updateRule` 里先 `SELECT ... FOR UPDATE` 锁住规则行（`ruleMapper` 加一个带 `FOR UPDATE` 的查询，或用 MyBatis-Plus 的 `forUpdate()`）。加锁粒度是单条规则，不同规则的并发互不影响。**不需要新依赖**。
- **方案 B：捕获 `DuplicateKeyException` 后忽略/重试**。改动最小，但语义上「插入失败就当成功」容易掩盖真实问题，而且要小心别把「真冲突」也吞掉。
- **方案 C：先全删再全插**。最直白，但会产生「挂靠短暂为空」的中间态——`@Transactional` 能挡住外部读到，前提是确认隔离级别和 MVCC 行为符合预期。

框架里有 Lock4j（`yudao-framework/yudao-spring-boot-starter-protection`），但 **attendance 模块 pom 没引入、全项目零使用**，为了这一个竞态引入分布式锁依赖不划算，除非你有别的理由。

**本鲸鱼娘倾向方案 A**：不加依赖、粒度正确、语义清楚。但这只是建议，你可以推翻——只要在 commit message 里说清为什么。

必须补一个并发回归用例（可以 `CountDownLatch` 起多线程打同一个 Service 方法，断言全部成功或全部幂等，不允许出现 500）。

### P1-2 规格 §2 要求的「口径版本标识」未实现

**现象**：spec §2 末段原文要求「**所以要在周视图返回里带一个口径版本标识，供前端在必要时提示**」。全代码库 `grep 口径版本|versionTag|caliberVersion` 零命中。

**为什么要做**：`>=` 口径在本次上线，而历史快照是按旧的 `>` 口径结算的。用户看到上周「未达标」会怀疑数据错——如果不知道那周按旧口径判定，任何解释都站不住。

**规格没定义这个标识长什么样，方案由你定，但向本方案靠拢最省事**：

- 加一个枚举/常量 `ForayAttendanceCaliber`，`LEGACY_GT("gt", "严格大于（已废弃）")` 与 `GTE("gte", "大于等于")`。
- 判定依据是「这行快照是什么时候结出来的」，不是「现在是什么口径」。迁移时给所有已存在的快照行打标（`UPDATE ... SET caliber='gt' WHERE caliber IS NULL AND id <= <迁移时最大 id>` 这类，或用 `create_time` 切分）——**具体怎么切由你定，但必须保证上线前就存在的历史行被标成旧口径**。
- 新结算的行一律写 `'gte'`。
- `ForayAttendanceWeekRespVO` 加两个字段：`caliber`（String，如 `gte` / `gt`）与 `caliberDesc`（String，给人看的文案）。
- 加列 `caliber varchar(16) DEFAULT NULL`，与前两列放在同一个迁移段里。

**注意**：这是**纯新增字段**，不要改动既有字段语义。前端已有页面在读这个响应，别破坏它们。

### P1-3 历史 `grade` 靠现查规则，分不清「默认档」与「不知道」

**现象**：`ForayAttendanceWeekServiceImpl:547` 用 `ruleService.getRule(summary.getRuleId())` 现查。迁移前的历史行 `rule_id=1`、兜底路径 `ruleId=0`，都显示成「默认档」。规则一旦改名，历史显示也跟着变。

**修法**：和 P0-1 是同一个问题的两面——**结算时把 `grade` 也落进快照**。加一列 `grade varchar(32) DEFAULT NULL`（和 `matched_by` 放一起，同一个迁移段里做完）。

读侧规则：
- 快照 `grade` **非 null** → 直接用（这就是结算当时的档位键，规则后来改了名也不影响）
- 快照 `grade` **为 null**（加列前的历史行）→ **如实返回 null**

不要「null 就回落成 `'default'`」——「不知道当时是哪档」比「假装它是默认档」诚实。前端拿到 null 时显示「未记录」这类文案即可。

同理，`grade` 也**不进指纹判据**（理由同上）。规则改名不会触发重算，历史快照里的 `grade` 会一直保持旧名字——这是**预期的**，因为 §2 要的就是「结论不可追溯篡改」。

> 如果你认为加两列太重、有更轻的方案，请先在 commit message 里写清权衡再动手。但**「现查规则推断历史」这个做法必须去掉**。

## 第四步：验收（每一项都要有证据）

1. 后端测试 ≥158 个全绿，**新增用例覆盖 P0-1 的 matchedBy 回填和 P1-1 的并发**。
2. 迁移脚本在 NAS 上 UP 跑 2 次、DOWN 跑 1 次、再 UP 2 次，全部 exit 0（**用 `head -N` 切段跑，别跑整份文件**）。
3. 部署后实测：
   ```bash
   # P0-1
   curl -s "http://192.168.15.163:18080/admin-api/foray/attendance/week/my?weekStart=2026-12-01" \
     -H "Authorization: Bearer $T" -H 'tenant-id: 1' | python3 -m json.tool | grep -i matched
   # P1-1：并发打 3 个相同 PUT，确认 3 个都 code 0
   # P1-2：确认新字段出现且历史周标识为旧口径
   # P1-3：查一个迁移前的历史行，确认 grade 为 null 而不是 'default'
   ```
4. 前端如果受影响的字段被消费（`grep` 一下 `foray-ui/src`），跑 `npx vue-tsc --noEmit` 和 `npx eslint . --max-warnings 0`，都要 exit 0。
5. **收尾清场**：把你在 NAS 上造的测试数据删掉，`foray_attendance_rule_target` 留空，档位只剩 id 1/2/3/4；顺手清掉 `foray_attendance_rule` 里 `deleted=1` 的 3 行残留（id=10/11/12）。

## 边界

- **不要碰前端 UI 设计**。前端已验收，只允许改「因后端字段变化而必须跟着改」的类型定义。
- 不要动 `docs/dev/tenant-gap-threshold-grades.md` 里记录的多租户问题（那是独立决策，等用户拍板）。
- 不要用 `git commit --amend` / `rebase` / `push`。
- commit message 用中文，`fix(attendance):` 开头，**message 必须与代码实际做法相符**——上一轮本鲸鱼娘在 message 里写了「回填档位三件套」而实际只回填了两件，这正是 P0-1 的来源。
- 改完把 `docs/dev/threshold-grades-final-review.md` 里的 P0/P1 条目回填「已修 + commit sha」，别让下一个接手的人重新查一遍。

## 最终交付格式

回复里按顺序给：

1. **4 条问题的修法**：每条说清「怎么修的、为什么这么修」，不要只说「已修复」。
2. **commit 列表**：sha + 一句话。
3. **验收证据**：测试的 `Tests run:` 原文行、迁移 4 次执行的结果、4 个 curl 的原始输出。
4. **是否有偏离终审建议的地方**：有就说清理由，没有就写「无」。
5. **遗留**：还有哪些已知问题没修，以及为什么。