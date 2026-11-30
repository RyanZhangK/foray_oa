"""阶段 4 · 总览 / 工作台 / 数据质量 / 迁移报告四个聚合接口的静态契约。

这些测试<b>不启动 Spring</b>：本仓没有 Web 层测试基座（要一片 MySQL + Redis + 租户上下文），
所以聚合口径的验证方式是把「口径」写在源码里、再用测试把口径钉住——
一旦有人改了分母、改了空集合语义、改了 72 小时常量，这里就得跟着改，改动因此是显式的。

真实接口的回执在 docs/stage4-migration-and-overview.md 的「实测回执」一节，
由 tests/test_stage4_doc.py 逆查文档里有没有这些端点的返回样例。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SERVER = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server"

OVERVIEW_CONTROLLER = SERVER / "controller" / "admin" / "overview" / "ForayOverviewController.java"
WORKBENCH_CONTROLLER = SERVER / "controller" / "admin" / "overview" / "ForayWorkbenchController.java"
MIGRATION_CONTROLLER = SERVER / "controller" / "admin" / "migration" / "ForayMigrationController.java"
OVERVIEW_SERVICE = SERVER / "service" / "overview" / "ForayOverviewServiceImpl.java"
WORKBENCH_SERVICE = SERVER / "service" / "overview" / "ForayWorkbenchServiceImpl.java"
QUALITY_SERVICE = SERVER / "service" / "overview" / "ForayMigrationQualityServiceImpl.java"
REPORT_SERVICE = SERVER / "service" / "overview" / "ForayMigrationReportServiceImpl.java"
OVERVIEW_VO = SERVER / "controller" / "admin" / "overview" / "vo" / "ForayOverviewRespVO.java"
QUALITY_VO = SERVER / "controller" / "admin" / "migration" / "vo" / "ForayMigrationQualityRespVO.java"
REPORT_VO = SERVER / "controller" / "admin" / "migration" / "vo" / "ForayMigrationReportRespVO.java"


def _read(path: Path) -> str:
    assert path.is_file(), f"缺少文件：{path}"
    return path.read_text(encoding="utf-8")


def test_endpoints_declared_with_permission_codes():
    """四个接口都挂在 /foray 下，且各自带权限码与 @PreAuthorize。"""
    overview = _read(OVERVIEW_CONTROLLER)
    workbench = _read(WORKBENCH_CONTROLLER)
    migration = _read(MIGRATION_CONTROLLER)

    assert '@RequestMapping("/foray/overview")' in overview
    # 方法级映射必须带子路径：根级 @GetMapping 的路径会被 yudao 的前缀处理器漏掉
    # （实测踩过：/foray/overview 少了 /admin-api 前缀，直接 404）
    assert '@GetMapping("/summary")' in overview
    assert "@PreAuthorize(\"@ss.hasPermission('foray:task:query')\")" in overview

    assert '@RequestMapping("/foray/workbench")' in workbench
    assert '@GetMapping("/summary")' in workbench
    assert "@PreAuthorize(\"@ss.hasPermission('foray:task:query')\")" in workbench

    assert '@RequestMapping("/foray/migration")' in migration
    assert '@GetMapping("/quality")' in migration
    assert '@GetMapping("/report")' in migration
    # 迁移接口不能复用业务查询码：它会暴露金额差异与人员待确认清单。
    # 只看注解本身（注释里会拿它做反例说明，不算违规）
    assert "@PreAuthorize(\"@ss.hasPermission('foray:migration:query')\")" in migration
    assert "hasPermission('foray:task:query')" not in migration


def test_visible_dept_ids_null_means_no_filter():
    """数据范围：全组可见传 null（不加条件），组内可见传集合；空集合不能被当成「不过滤」。"""
    for path in (OVERVIEW_CONTROLLER, WORKBENCH_CONTROLLER):
        text = _read(path)
        assert "scope.isAllGroups()" in text, f"{path.name} 没有区分全量可见"
        assert "viewableDeptIds(scope)" in text

    overview = _read(OVERVIEW_SERVICE)
    # 空集合必须退化成「查不到」而不是「查全部」——这是阶段 2 踩过的「空集合变全量」事故
    assert "AND 1 = 0" in overview
    assert "visibleDeptIds == null" in overview


def test_overview_blocks_and_completion_rule():
    """总览四块齐全；完成只看 accept_result = 1（与 plan.md 2.2.1 一致）。"""
    vo = _read(OVERVIEW_VO)
    for block in ("ProjectBlock", "TaskBlock", "ProcurementBlock", "AttendanceBlock"):
        assert f"class {block}" in vo

    overview = _read(OVERVIEW_SERVICE)
    assert "accept_result = 1" in overview, "完成口径必须只看 accept_result = 1"
    # 临期阈值唯一真源在 core 的 ForayDueRule，总览只引用、不私藏同名的 magic 常量
    assert "ForayDueRule.DUE_SOON_HOURS" in overview
    # 达标判定必须是「严格大于」，恰好 30 小时不算达标
    assert "THRESHOLD_HOURS) > 0" in overview


def test_completion_rate_rounds_half_up_with_integer_math():
    """完成率用整数算式四舍五入，零分母返回 0（避免 0/0 抛异常或返回 NaN）。"""
    overview = _read(OVERVIEW_SERVICE)
    assert "static int rate(long numerator, long denominator)" in overview
    assert "(numerator * 200 + denominator) / (2 * denominator)" in overview
    assert "denominator <= 0" in overview


def test_workbench_todo_rules_and_due_boundary():
    """待办口径：只看我的、未完成、未取消；截止边界取 COALESCE，纯日期取次日 00:00（当天到期不算逾期）。"""
    service = _read(WORKBENCH_SERVICE)
    assert "mineClause(userId)" in service
    assert "foray_task_owner" in service
    assert "(t.accept_result IS NULL OR t.accept_result <> 1) AND t.exec_status <> 4" in service
    assert "COALESCE(t.due_time, CAST(t.due_date AS DATETIME), '2100-01-01 00:00:00')" in service
    # 纯日期取次日 00:00：截止日当天不算逾期，过了当天零点才逾期（与 ForayDueRule.dueBoundary 一致）
    assert "dateOnly()" in service
    assert "plusDays(1).atStartOfDay(ZONE)" in service


def test_quality_checks_cover_seven_rules_and_never_fail_whole_endpoint():
    """数据质量七条口径齐全；单条口径失败返回 -1 而不是让整个接口 500。"""
    service = _read(QUALITY_SERVICE)
    for key in (
        "missing_owner",
        "missing_due",
        "status_accept_conflict",
        "end_before_start",
        "invalid_link",
        "attachment_pending",
        "week_hours_out_of_range",
    ):
        assert f'"{key}"' in service, f"缺少数据质量口径 {key}"

    assert "WEEK_HOURS_CEILING = 168" in service
    assert "return -1" in service
    assert "log.warn" in service

    vo = _read(QUALITY_VO)
    assert "class Check" in vo and "class IssueGroup" in vo


def test_report_is_settled_only_when_no_failure_and_no_unresolved():
    """迁移报告的收口判据：失败 0 且未解决 0；空库也要返回结构完整的空报告。"""
    service = _read(REPORT_SERVICE)
    # 旧断言钉的是字面量 "failedTotal == 0 && unresolved == 0"，而那个写法本身就是 bug：
    # failedTotal 在 failedRows 赋值之前就读好了，settled 用的是旧值。
    # 现在改成断言行为契约（settled 由 failedRows 与 unresolved 共同决定），
    # 而不是钉一个可能再次写错的中间变量名。
    assert re.search(r"setSettled\(failedRows == 0 && unresolved == 0\)", service)
    assert "emptyReport()" in service
    assert "ISSUE_PREVIEW_LIMIT = 50" in service
    # 「已映射」必须跨批次数：重跑命中的是历史映射行，按本批次会读成 0（踩过）
    assert "legacyIdMapMapper.countAll()" in service
    assert "legacyIdMapMapper.selectListByBatch" not in service

    vo = _read(REPORT_VO)
    for field in ("batchNo", "settled", "unresolvedIssues", "mappedRows", "failedRows",
                  "tables", "issues", "sampledAt"):
        assert f"private" in vo and re.search(rf"private \S+ {field};", vo), \
            f"迁移报告 VO 缺字段 {field}"


def test_report_batch_rows_are_measured_even_when_dry_run():
    """前后行数不允许被 dryRun 短路成 0：空跑的结论全靠它。"""
    migrator = _read(SERVER / "service" / "migration" / "ForayLegacyMigrator.java")
    assert "dryRun ? 0" not in migrator
    assert "countRows(" in migrator

    ddl = _read(ROOT / "sql" / "foray-migration-schema.sql")
    assert "before_rows" in ddl and "after_rows" in ddl
    # 光有列还不够：记录批次行时必须真的把它们写进去（踩过：列加了、setter 没调，接口永远返回 null）
    assert "row.setBeforeRows(stats.beforeRows())" in migrator
    assert "row.setAfterRows(stats.afterRows())" in migrator


def test_migration_permission_is_granted_to_maintainer_only():
    """迁移运维只授给站长与维护员，组长和队员都不该看到金额差异清单。"""
    seed = _read(SERVER / "service" / "group" / "ForayGroupMappingServiceImpl.java")
    assert 'FORAY_MENU_ACTIONS.put("迁移运维"' in seed
    assert "MIGRATION_FEATURE.equals(featureName) && roleEnum != ForayRoleEnum.MAINTAINER" in seed

def test_controller_packages_match_their_directories():
    """controller 下的类，package 必须与目录一致。

    实测踩过：ForayOverviewController.java 放在 admin/overview/ 下，
    但 package 写成了 service.overview —— 编译能过、Spring 也能扫到，
    可是 yudao 的 /admin-api 前缀处理器按包名判断，只在 controller.admin.* 上加前缀，
    结果这个接口对外是 /foray/overview/summary 而不是 /admin-api/foray/overview/summary，
    前端一律 404。这类错编译期抓不到，只能靠静态检查。
    """
    controller_root = SERVER / "controller"
    mismatched = []
    for path in controller_root.rglob("*.java"):
        declared = re.search(r"^package\s+([\w.]+);", path.read_text(encoding="utf-8"), re.MULTILINE)
        assert declared, f"{path} 没有 package 声明"
        relative = path.relative_to(ROOT / "foray-server" / "src" / "main" / "java").parent
        expected = ".".join(relative.parts)
        if declared.group(1) != expected:
            mismatched.append(f"{path.name}: 声明 {declared.group(1)}，应为 {expected}")
    assert not mismatched, "以下控制器的 package 与目录不一致：" + "；".join(mismatched)
