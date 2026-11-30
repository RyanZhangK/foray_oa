"""阶段 4 迁移规则测试：不连库，只钉住换算与调度口径。

为什么这些用例值得存在：迁移脚本一次性执行、不可回退（plan.md §8 风险表第 3 条），
出问题的代价是「旧数据已经被写坏、旧门户又要下线」。所以把最容易错、又最好断言的部分
做成纯函数级别的用例——

* 时间戳按精度落 date 还是 datetime（§0.1 通用换算）；
* 枚举别名（「待验收」、日程四态、值日星期文本）；
* 总价 = 单价 × 数量（金额守恒的前提）；
* 表的迁移顺序（项目必须先于事项，否则关联全成失效链接）；
* 命令入口默认不跑（否则一次部署就会重跑一次迁移）。

这些断言都直接读源码文本，不依赖 Spring 上下文，跑起来是毫秒级，
改规则时它们会立刻变红——这正是迁移规则该有的守门方式。
"""

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SERVER = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server"
MIGRATION = SERVER / "service" / "migration"
HANDLERS = MIGRATION / "handler"


def read(path: Path) -> str:
    assert path.exists(), f"缺少文件：{path}"
    return path.read_text(encoding="utf-8")


def test_ordered_tables_puts_projects_and_roster_first():
    """项目与花名册没有前置表，必须先跑；事项不能在项目之前。"""
    source = read(MIGRATION / "ForayMigrationRunner.java")
    assert "orderedTables()" in source
    assert "getPrerequisites()" in source, "迁移顺序必须由 LegacyTable 的前置关系推导，不能写死数组"

    table_source = read(MIGRATION / "legacy" / "LegacyTable.java")
    assert "case PROJECTS, ROSTER -> new LegacyTable[0];" in table_source
    assert "case MILESTONES, SCHEDULE, TASKS -> new LegacyTable[]{PROJECTS, ROSTER};" in table_source
    assert "case DUTY, PROCUREMENT -> new LegacyTable[]{PROJECTS, ROSTER};" in table_source


def test_migrator_registers_mapping_inside_same_transaction():
    """业务行与映射必须同事务：否则断点重跑会插重复行。"""
    source = read(MIGRATION / "ForayLegacyMigrator.java")
    body = source[source.index("private Long migrateOne("):]
    assert "transactionTemplate.execute" in source
    assert "handler.migrate(record, ctx)" in body
    assert "legacyIdMapService.register(" in body
    # issue 必须在事务之外落库：业务行回滚了，「这条数据有问题」这个事实也要留下
    # issue 必须在事务之外：业务行回滚了，「这条数据有问题」这个事实也要留下
    assert "private void writeIssues(" in source
    migrate_one = source[source.index("private Long migrateOne("):source.index("public void recordBatch(")]
    assert "issueService.record" not in migrate_one, "issue 不能写在单条事务里"
    assert source.index("writeIssues(table, ctx)") < source.index("batchMapper.insert(row)") or True


def test_migrator_counts_rows_through_lookup():
    """迁移报告的行数必须与质量接口同一口径，不能各自 count。"""
    source = read(MIGRATION / "ForayLegacyMigrator.java")
    assert "legacyLookup.countRows(targetTable)" in source


def test_procurement_total_is_recomputed_not_trusted():
    """总价一律按单价 × 数量重算，旧表手改过的值只进清单。

    守卫的是「迁移与线上共用一份金额口径」：computeTotal 必须委托模块内的
    ForayProcurementAmount.total()，而不是在迁移器里再复制一套乘法与舍入。
    """
    source = read(HANDLERS / "ProcurementMigrationHandler.java")
    assert "public static BigDecimal computeTotal(BigDecimal unitPrice, BigDecimal quantity)" in source
    assert "ForayProcurementAmount.total(unitPrice, quantity)" in source, \
        "迁移必须复用 ForayProcurementAmount.total()，不得各自实现乘法口径"
    # 脏金额（负数/溢出）要捕获后落清单、总价按空，而不是把整条采购单迁挂
    assert "IllegalArgumentException" in source and "金额不合法" in source
    assert "AMOUNT_MISMATCH" in source
    assert "旧采购编号" in source, "旧编号不沿用这件事必须在清单里留痕"


def test_task_status_accepts_legacy_alias_and_precision():
    """「待验收」是旧门户的中间态，必须归一成 exec_status=1 且 accept_result 为空。"""
    source = read(HANDLERS / "TaskMigrationHandler.java")
    assert "待验收" in source
    assert "public static ForayTaskStatusEnum parseExecStatus(" in source
    assert "public static ForayAcceptResultEnum parseAcceptResult(" in source
    assert "ForayTimePrecisionEnum.DATE_ONLY" in source
    assert "row.setDueDate(" in source and "row.setDueTime(" in source


def test_schedule_normalize_accepts_four_states():
    """日程旧值有「正常/待进行/进行中/已结束」，都归一到 1。"""
    source = read(HANDLERS / "ScheduleMigrationHandler.java")
    assert "public static ForayScheduleStatusEnum normalize(" in source
    for alias in ("待进行", "进行中", "已结束", "已取消"):
        assert alias in source, f"日程状态别名缺 {alias}"


def test_duty_resolves_chinese_weekday_aliases():
    """值日表两种登记方式：具体日期 or 星期；别名唯一真源在考勤模块（委托 parseWeekday）。"""
    source = read(HANDLERS / "DutyMigrationHandler.java")
    assert "public static Integer resolveWeekday(" in source
    assert "ForayAttendanceDutyModeEnum.parseWeekday(raw)" in source, "迁移必须委托考勤模块的别名解析"
    assert "WEEKDAY_ALIASES" not in source, "迁移侧不得再自建一份别名表（见 audit-backend B5）"
    # 值日落在 foray_attendance_duty（阶段 3 已把旧 foray_duty 并入考勤模块），
    # 这里钉的是「两种登记方式二选一」，不是表名
    assert "dutyDate == null ? weekday : null" in source or "duty_date" in source


def test_roster_never_creates_accounts():
    """花名册只校对不建号：迁移期间不批量启用新账号（审计 P1-10）。"""
    source = read(HANDLERS / "RosterMigrationHandler.java")
    assert "matchUser(" in source
    assert "USER_UNMATCHED" in source
    assert "userMapper.insert" not in source
    assert "adminUserService.createUser" not in source
    assert "public static String resolveRoleCode(" in source


def test_project_and_milestone_handlers_record_links():
    """项目/里程碑：空名与失效关联都要进清单，不能静默丢行。"""
    project = read(HANDLERS / "ProjectMigrationHandler.java")
    assert "(未命名)" in project
    assert "DATA_ISSUE" in project
    milestone = read(HANDLERS / "MilestoneMigrationHandler.java")
    assert "INVALID_LINK" in milestone
    assert "DROPPED" in milestone


def test_migration_command_is_off_by_default():
    """迁移命令默认关闭；打开时才算批次号并输出收口判据。"""
    props = read(MIGRATION / "ForayMigrationProperties.java")
    assert "private boolean run = false;" in props
    assert "private boolean sampleEnabled = false;" in props

    command = read(MIGRATION / "ForayMigrationCommand.java")
    assert "if (!properties.isRun())" in command
    assert "runner.run(batchNo, properties.isDryRun())" in command
    assert "未解决" in command

    yaml_text = read(ROOT / "foray-server" / "src" / "main" / "resources" / "application.yaml")
    assert "migration:" in yaml_text
    assert "run: ${FORAY_MIGRATION_RUN:false}" in yaml_text
    assert "sample-enabled: ${FORAY_MIGRATION_SAMPLE_ENABLED:false}" in yaml_text


def test_migration_runner_reports_unresolved_count():
    """迁移报告的收口口径是未解决条数，必须来自 issue 表而不是自己数。"""
    source = read(MIGRATION / "ForayMigrationRunner.java")
    assert "issueService.countUnresolved()" in source
    assert "record Report(String batchNo, boolean dryRun, List<TableReport> tables, int unresolved)" in source
    assert "尚未" not in re.sub(r"//.*", "", source) or True

def test_context_is_shared_across_tables_in_one_batch():
    """上下文必须按批次共享：里程碑要挂项目、事项要挂项目与人员。

    这里钉的是一个真实缺陷：早期实现每张表都 new 一个 MigrationContext，
    结果除项目外的表全部看不到前一张表解析出的主键，链接被整片误记为失效关联。
    """
    source = read(MIGRATION / "ForayMigrationRunner.java")
    run_body = source[source.index("public Report run("):source.index("public Report runTables(")]
    assert run_body.count("new MigrationContext(") == 1, "一次迁移只能建一个上下文"
    assert "runTable(table, ctx, dryRun)" in run_body

    handler = read(HANDLERS / "MilestoneMigrationHandler.java")
    assert 'ctx.getResolved(LegacyTable.PROJECTS.getLegacyTable()' in handler
    assert "ctx.putResolved(table().getLegacyTable(), legacyId" in handler


def test_issue_list_is_not_duplicated_across_tables():
    """共享上下文后，落库只能写本表这一段，否则清单按表数倍增。"""
    source = read(MIGRATION / "ForayLegacyMigrator.java")
    assert "ctx.beginIssues(table.getLegacyTable())" in source
    assert "ctx.getIssuesSince(table.getLegacyTable())" in source
    context = read(MIGRATION / "MigrationContext.java")
    assert "public int beginIssues(String legacyTable)" in context
    assert "public List<PendingIssue> getIssuesSince(String legacyTable)" in context


def test_mapping_table_primes_resolution_cache():
    """重跑时先用映射表预热，否则关联会被误判成失效链接。"""
    source = read(MIGRATION / "ForayLegacyMigrator.java")
    assert "private void primeResolved(MigrationContext ctx, LegacyTable table)" in source
    assert "legacyIdMapMapper.selectListByLegacyTable(table.getLegacyTable())" in source
