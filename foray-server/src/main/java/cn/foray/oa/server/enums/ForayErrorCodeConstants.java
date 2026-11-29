package cn.foray.oa.server.enums;

import cn.iocoder.yudao.framework.common.exception.ErrorCode;

/**
 * Foray 核心业务的错误码。
 *
 * <p>错误码区段约定：yudao 官方按模块分段（system 1-001-000-000、infra 1-002-000-000 …），
 * Foray 自建业务统一占用 {@code 1_100_000_000} 起的新段，避免与官方段冲突。
 * 段内再按子域分：
 * <ul>
 *   <li>1_100_001_000 ~ 1_100_001_999：项目</li>
 *   <li>1_100_002_000 ~ 1_100_002_999：事项</li>
 *   <li>1_100_003_000 ~ 1_100_003_999：里程碑</li>
 *   <li>1_100_004_000 ~ 1_100_004_999：日程</li>
 *   <li>1_100_009_0xx：通用（数据权限、参数）</li>
 * </ul>
 *
 * <p>为什么不用 {@code GlobalErrorCodeConstants.NOT_FOUND}：那会让前端无法区分
 * 「项目不存在」与「事项不存在」，也就无法做针对性提示。
 */
public interface ForayErrorCodeConstants {

    // ========== 通用 1_100_009_0xx ==========
    ErrorCode NO_DATA_PERMISSION = new ErrorCode(1_100_009_001, "无权访问该组的数据");
    ErrorCode WRITE_FORBIDDEN = new ErrorCode(1_100_009_002, "当前角色对该数据只有只读权限");

    // ========== 项目 1_100_001_0xx ==========
    ErrorCode PROJECT_NOT_EXISTS = new ErrorCode(1_100_001_001, "项目不存在");
    ErrorCode PROJECT_NAME_DUPLICATE = new ErrorCode(1_100_001_002, "项目名称已存在");
    ErrorCode PROJECT_PLAN_DATE_INVALID = new ErrorCode(1_100_001_003, "计划结束日期不能早于计划开始日期");

    // ========== 事项 1_100_002_0xx ==========
    ErrorCode TASK_NOT_EXISTS = new ErrorCode(1_100_002_001, "事项不存在");
    ErrorCode TASK_DUE_PRECISION_INVALID = new ErrorCode(1_100_002_002, "截止时间精度取值非法");
    ErrorCode TASK_DUE_DATE_REQUIRED = new ErrorCode(1_100_002_003, "纯日期精度必须填写截止日期");
    ErrorCode TASK_DONE_TIME_BEFORE_SUBMIT = new ErrorCode(1_100_002_004, "完成时间不能早于提交验收时间");
    ErrorCode TASK_ALREADY_ACCEPTED = new ErrorCode(1_100_002_005, "该事项已验收通过，不能重复验收");
    ErrorCode TASK_ACCEPT_RESULT_INVALID = new ErrorCode(1_100_002_006, "验收结论只能是 1通过 / 2退回 / 3取消");
    ErrorCode TASK_BLOCKER_NOTE_REQUIRED = new ErrorCode(1_100_002_007, "置为「受阻」时必须填写阻塞说明");

    // ========== 里程碑 1_100_003_0xx ==========
    ErrorCode MILESTONE_NOT_EXISTS = new ErrorCode(1_100_003_001, "里程碑不存在");
    ErrorCode MILESTONE_TARGET_REQUIRED = new ErrorCode(1_100_003_002, "里程碑必须填写目标时间");

    // ========== 日程 1_100_004_0xx ==========
    ErrorCode SCHEDULE_NOT_EXISTS = new ErrorCode(1_100_004_001, "日程不存在");
    ErrorCode SCHEDULE_TIME_INVALID = new ErrorCode(1_100_004_002, "日程结束时间不能早于开始时间");

}