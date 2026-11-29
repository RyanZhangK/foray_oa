"""阶段 2 数据权限与可清空字段的回归测试。

本文件锁的是代码审核阶段实测出来的六类缺陷，每一类都对应一次「口径写反 / 条件漏写」：

1. **协作可见**：组员能看到本组参与协作的项目 / 事项，不能只按主责组过滤；
2. **空集合语义**：一个组都不属于时，分页必须返回空页，不能退化成「查全部」；
3. **清空字段**：``updateById`` 跳过 null，所以「清空完成时间 / 阻塞原因 / 截止时刻」
   必须走显式 update wrapper，否则旧值永远留着；
4. **写权限下沉**：日程的改 / 删、事项挂项目、日程挂组，都不能靠 Controller 的权限码兜住；
5. **seed 入口**：``/foray/group/seed`` 会写 system_* 表，必须带权限码；
6. **派生状态**：日程状态只有两值落库，其余靠时间现算。

这些断言都读源码而不是跑 Spring 上下文：本仓库的单测不连库，
用源码断言可以精确到「这个分支还在不在」，也不会因为测试环境缺 MySQL 而跳过。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SERVER = ROOT / "foray-server/src/main/java/cn/foray/oa/server"

PROJECT_SERVICE = SERVER / "service/project/ForayProjectServiceImpl.java"
TASK_SERVICE = SERVER / "service/task/ForayTaskServiceImpl.java"
SCHEDULE_SERVICE = SERVER / "service/schedule/ForayScheduleServiceImpl.java"
MILESTONE_SERVICE = SERVER / "service/milestone/ForayMilestoneServiceImpl.java"
TASK_MAPPER = SERVER / "dal/mysql/task/ForayTaskMapper.java"
PROJECT_MAPPER = SERVER / "dal/mysql/project/ForayProjectMapper.java"
SCHEDULE_MAPPER = SERVER / "dal/mysql/schedule/ForayScheduleMapper.java"
GROUP_CONTROLLER = SERVER / "controller/admin/group/ForayGroupController.java"
DATA_SCOPE_HELPER = SERVER / "service/support/ForayDataScopeHelper.java"


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def _method_body(source: str, signature: str) -> str:
    """取出某个方法的方法体（按花括号配对），找不到返回空串。"""
    start = source.find(signature)
    if start < 0:
        return ""
    brace = source.find("{", start)
    if brace < 0:
        return ""
    depth = 0
    for index in range(brace, len(source)):
        char = source[index]
        if char == "{":
            depth += 1
        elif char == "}":
            depth -= 1
            if depth == 0:
                return source[brace : index + 1]
    return ""


def test_task_page_exposes_collab_scope() -> None:
    """事项分页必须同时按「主责组」和「本组参与协作」两个条件过滤。"""
    body = _method_body(_read(TASK_MAPPER), "default PageResult<ForayTaskDO> selectPage(")
    assert body, "ForayTaskMapper#selectPage 不见了"
    assert "getOwnerDeptIds" in body, "选择条件里丢了 ownerDeptIds"
    assert "getCollabTaskIds" in body, "选择条件里丢了 collabTaskIds：协作事项会看不见"
    assert "inner.or()" in body.replace("inner.or().in", "inner.or():in"), "OR 分支被删了"
    # 两个条件必须包在同一个 and(...) 里，否则会与前端筛选并联成「组内可见 or 任意命中」
    assert "wrapper.and(" in body, "组过滤必须包在 and(...) 里"


def test_task_page_empty_group_returns_nothing() -> None:
    """一个组都不属于时必须显式查空，不能退化成查全部。"""
    body = _method_body(_read(TASK_MAPPER), "default PageResult<ForayTaskDO> selectPage(")
    assert "1 = 0" in body, "空部门集合缺少「查空」兜底，会退化成查全部"


def test_task_page_populates_collab_ids() -> None:
    """Service 必须把本组参与协作的事项编号填进请求对象。"""
    body = _method_body(_read(TASK_SERVICE), "public PageResult<ForayTaskRespVO> getTaskPage(")
    assert body, "ForayTaskServiceImpl#getTaskPage 不见了"
    assert "setCollabTaskIds" in body, "getTaskPage 没有填 collabTaskIds"
    assert "getDeptFilter" in body, "getTaskPage 没有用 DataScope 的部门过滤"


def test_project_page_uses_same_collab_rule() -> None:
    """项目页与事项页必须是同一口径。"""
    body = _method_body(_read(PROJECT_MAPPER), "default PageResult<ForayProjectDO> selectPageForScope(")
    assert body, "ForayProjectMapper#selectPageForScope 不见了"
    assert "getOwnerDeptIds" in body and "getCollabProjectIds" in body
    assert "wrapper.and(" in body, "项目页组过滤也必须包在 and(...) 里"


def test_nullable_fields_use_explicit_update() -> None:
    """可清空字段必须走显式 update wrapper，``updateById`` 跳 null 会留下旧值。"""
    source = _read(TASK_SERVICE)
    assert "LambdaUpdateWrapper" in source, "没有任何显式 update：清空字段会失效"
    body = _method_body(source, "private void clearNullableFields(")
    assert body, "clearNullableFields 不见了"
    assert "set(ForayTaskDO::getBlockerNote, null)" in body, "解除阻塞后旧阻塞原因不会被清掉"
    assert "set(ForayTaskDO::getDueTime, null)" in body, "改回纯日期精度后旧截止时刻不会被清掉"
    update_body = _method_body(source, "public void updateTask(")
    assert "clearNullableFields(reqVO)" in update_body, "updateTask 没调 clearNullableFields"
    assert "set(ForayTaskDO::getDoneTime, null)" in update_body, "退回执行中时完成时间不会被清掉"


def test_schedule_write_is_scoped_by_group() -> None:
    """日程的增改不能只靠 @PreAuthorize：组员只能碰本组相关日程。"""
    source = _read(SCHEDULE_SERVICE)
    create_body = _method_body(source, "public Long createSchedule(")
    update_body = _method_body(source, "public void updateSchedule(")
    assert "requireGroupsWritable" in create_body, "建日程时不校验组归属，组员能往别组建日程"
    assert "requireScheduleWritable" in update_body, "改日程时不校验可见性，组员能改别组日程"
    assert "requireGroupsWritable" in update_body, "改日程时不校验组归属，能把日程挪去别组"


def test_schedule_page_returns_empty_for_groupless_user() -> None:
    """无组用户的日程分页必须直接空页，不能先查全量再内存过滤。"""
    body = _method_body(_read(SCHEDULE_SERVICE), "public PageResult<ForayScheduleRespVO> getSchedulePage(")
    assert body, "getSchedulePage 不见了"
    assert "PageResult.empty()" in body, "无组时没走空页兜底，total 会暴露别组数据条数"
    assert "getDeptFilter" in body


def test_task_write_validates_project_scope() -> None:
    """事项挂项目时要判项目可见性，否则能间接刷别组的完成率。"""
    source = _read(TASK_SERVICE)
    assert "requireProjectsWritable" in _method_body(source, "public Long createTask(")
    assert "requireProjectsWritable" in _method_body(source, "public void updateTask(")
    guard = _method_body(source, "private void requireProjectsWritable(")
    assert guard, "requireProjectsWritable 不见了"
    assert "PROJECT_NOT_EXISTS" in guard
    assert "NO_DATA_PERMISSION" in guard


def test_seed_endpoint_requires_permission() -> None:
    """seed 会写 system_dept / system_post / system_role / system_menu，必须带权限码。"""
    source = _read(GROUP_CONTROLLER)
    marker = '@PostMapping("/group/seed")'
    start = source.find(marker)
    assert start >= 0, "seed 端点不见了"
    segment = source[start : start + 600]
    assert "@PreAuthorize(" in segment, "seed 端点没有权限码：任何登录用户都能重建组织架构"


def test_data_scope_helper_never_returns_null_dept_set() -> None:
    """哨兵值为空集合时也必须返回「查不到」，而不是 null（null 语义是「不加条件」）。"""
    body = _method_body(_read(DATA_SCOPE_HELPER), "public java.util.List<Long> getDeptFilter(")
    assert body, "DataScope#getDeptFilter 不见了"
    assert "List.of(-1L)" in body, "空部门集合缺少哨兵值"


def test_milestone_read_is_scoped() -> None:
    """里程碑读也要按项目可见性过滤。"""
    source = _read(MILESTONE_SERVICE)
    assert "canSeeProject" in _method_body(source, "public ForayMilestoneRespVO getMilestone(")
    assert "canSeeProject" in _method_body(
        source, "public PageResult<ForayMilestoneRespVO> getMilestonePage("
    )


def test_schedule_status_is_derived_not_stored() -> None:
    """日程状态只有两值落库，「待进行 / 进行中 / 已结束」必须现算。"""
    source = _read(SCHEDULE_SERVICE)
    assert "ForayScheduleStatusEnum.derive" in source, "日程状态文本没有走 derive"
    ddl = _read(ROOT / "sql/foray-schema.sql")
    block = ddl[ddl.find("CREATE TABLE IF NOT EXISTS foray_schedule ") :][:1200]
    assert re.search(r"status\s+TINYINT\s+NOT NULL\s+DEFAULT\s+1", block), "日程 status 默认值不是 1"
    for alias in ("待进行", "进行中", "已结束"):
        assert alias not in block, f"派生状态 {alias} 被写进了建表脚本"