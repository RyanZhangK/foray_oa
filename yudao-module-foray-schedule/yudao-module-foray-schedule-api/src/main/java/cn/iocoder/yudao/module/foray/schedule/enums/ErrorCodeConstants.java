package cn.iocoder.yudao.module.foray.schedule.enums;

import cn.iocoder.yudao.framework.common.exception.ErrorCode;

/**
 * foray-schedule 模块错误码（{@code 1_014_xxx_xxx}，foray 段位 014，与基座各模块段位不冲突）。
 *
 * <p>写在此处而非 server：错误码是 API 契约的一部分，调用方（attendance / procurement）也要按码判断。
 *
 * @author foray
 */
public interface ErrorCodeConstants {

    // ========== 日程 1_014_001_xxx ==========
    ErrorCode SCHEDULE_NOT_EXISTS = new ErrorCode(1_014_001_000, "日程不存在");
    ErrorCode SCHEDULE_TYPE_INVALID = new ErrorCode(1_014_001_001, "日程类型不正确，只能是时间点或时间段");
    ErrorCode SCHEDULE_POINT_MUST_BE_INSTANT = new ErrorCode(1_014_001_002, "时间点日程的开始与结束必须是同一时刻");
    ErrorCode SCHEDULE_PERIOD_END_REQUIRED = new ErrorCode(1_014_001_003, "时间段日程必须填写结束时间");
    ErrorCode SCHEDULE_PERIOD_END_AFTER_START = new ErrorCode(1_014_001_004, "时间段日程的结束时间必须晚于开始时间");
    ErrorCode SCHEDULE_TIME_REQUIRED = new ErrorCode(1_014_001_005, "开始时间与截止时间至少填写一个");
    ErrorCode SCHEDULE_TIME_RANGE_INVALID = new ErrorCode(1_014_001_006, "时间范围不正确，开始时间不能晚于结束时间");
    ErrorCode SCHEDULE_PRECISION_INVALID = new ErrorCode(1_014_001_007, "时间精度只能是纯日期或精确时刻");
    ErrorCode SCHEDULE_REMINDER_ADVANCE_INVALID = new ErrorCode(1_014_001_008, "提醒提前分钟数必须在 0 到 43200（30 天）之间");
    ErrorCode SCHEDULE_NAME_TOO_LONG = new ErrorCode(1_014_001_009, "日程标题长度不能超过 200");
    ErrorCode SCHEDULE_PRIORITY_TOO_LONG = new ErrorCode(1_014_001_010, "优先级长度不能超过 16");

    // ========== 参与人 1_014_002_xxx ==========
    ErrorCode SCHEDULE_OWNER_REQUIRED = new ErrorCode(1_014_002_000, "日程负责人不能为空");
    ErrorCode SCHEDULE_PARTICIPANT_ROLE_INVALID = new ErrorCode(1_014_002_001, "参与人角色不正确，只能是负责人 / 参与人 / 关注者");
    ErrorCode SCHEDULE_OWNER_CONFLICT = new ErrorCode(1_014_002_002, "日程只能有一个负责人，请先修改负责人再操作");
    ErrorCode SCHEDULE_PARTICIPANT_ROLE_NOT_CHANGEABLE = new ErrorCode(1_014_002_003, "负责人角色不可直接修改，请通过更新日程负责人字段变更");
    ErrorCode SCHEDULE_PARTICIPANT_IS_OWNER = new ErrorCode(1_014_002_004, "负责人的参与记录不能直接删除，请先转移负责人");
    ErrorCode SCHEDULE_USER_NOT_EXISTS = new ErrorCode(1_014_002_005, "用户不存在");
    ErrorCode SCHEDULE_OWNER_MUST_BE_READABLE = new ErrorCode(1_014_002_006, "负责人必须是日程参与人之一（角色为负责人或参与人）");

    // ========== 提醒 1_014_003_xxx ==========
    ErrorCode SCHEDULE_REMINDER_NOT_EXISTS = new ErrorCode(1_014_003_000, "提醒不存在");
    ErrorCode SCHEDULE_REMINDER_SEQUENCE_CONFLICT = new ErrorCode(1_014_003_001, "同一日程的提醒提前分钟数不能重复");

    // ========== 权限 1_014_009_xxx ==========
    ErrorCode SCHEDULE_NO_READ_PERMISSION = new ErrorCode(1_014_009_000, "无权查看该日程，仅负责人、参与人与管理员可查看");
    ErrorCode SCHEDULE_NO_WRITE_PERMISSION = new ErrorCode(1_014_009_001, "无权修改该日程，仅负责人与管理员可修改");
    ErrorCode SCHEDULE_NOT_LOGIN = new ErrorCode(1_014_009_002, "未登录，无法访问日程");

}