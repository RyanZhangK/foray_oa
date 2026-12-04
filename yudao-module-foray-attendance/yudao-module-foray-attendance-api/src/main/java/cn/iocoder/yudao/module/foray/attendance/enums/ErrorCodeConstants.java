package cn.iocoder.yudao.module.foray.attendance.enums;

import cn.iocoder.yudao.framework.common.exception.ErrorCode;

/**
 * Foray 考勤模块错误码。
 *
 * <p>区间 {@code [1_030_000_000 ~ 1_030_001_000)}，与本模块 {@code ErrorCodeConstantsTest} 校验的
 * {@code SERVICE_ERROR_CODE_RANGE} 对应；编号连续便于与平台模块区分，避免和其它模块撞码。
 *
 * <pre>
 * 1_030_000_xxx  打卡
 * 1_030_001_xxx  请假 / 值日 / 规则 / 周结算
 * </pre>
 */
public interface ErrorCodeConstants {

    // ========== 打卡 1_030_000_xxx ==========

    ErrorCode PUNCH_NOT_EXISTS = new ErrorCode(1_030_000_000, "打卡记录不存在");
    ErrorCode PUNCH_CLIENT_REQUEST_REQUIRED = new ErrorCode(1_030_000_001, "打卡请求号不能为空，用于幂等重放");
    ErrorCode PUNCH_TIME_IN_FUTURE = new ErrorCode(1_030_000_002, "打卡时间不能晚于当前时间");
    ErrorCode PUNCH_TIME_TOO_LATE = new ErrorCode(1_030_000_003, "打卡时间超出可补录窗口");
    ErrorCode PUNCH_ALREADY_VOIDED = new ErrorCode(1_030_000_004, "该打卡记录已作废，不能再次更正");
    ErrorCode PUNCH_NOT_CORRECTABLE = new ErrorCode(1_030_000_005, "只有普通同步打卡记录可以被更正");
    ErrorCode PUNCH_CORRECTION_IN_PAST_WEEK = new ErrorCode(1_030_000_006, "不能更正已经结束的考勤周的打卡");
    ErrorCode PUNCH_NOT_OWNER = new ErrorCode(1_030_000_007, "只能更正本人的打卡记录");

    // ========== 请假 / 值日 / 规则 / 周结算 1_030_001_xxx ==========

    ErrorCode LEAVE_NOT_EXISTS = new ErrorCode(1_030_001_000, "请假记录不存在");
    ErrorCode LEAVE_DATE_OUT_OF_RANGE = new ErrorCode(1_030_001_001, "请假开始日期不能晚于结束日期");
    ErrorCode LEAVE_ALREADY_EXISTS = new ErrorCode(1_030_001_002, "该日期已有请假记录");
    ErrorCode LEAVE_NOT_OWNER = new ErrorCode(1_030_001_003, "只能删除本人的请假记录");

    ErrorCode DUTY_NOT_EXISTS = new ErrorCode(1_030_001_100, "值日记录不存在");
    ErrorCode DUTY_ALREADY_EXISTS = new ErrorCode(1_030_001_101, "该日期该用户已在值日名单中");
    ErrorCode DUTY_MODE_INVALID = new ErrorCode(1_030_001_102, "未知的值日模式");

    ErrorCode RULE_NOT_EXISTS = new ErrorCode(1_030_001_050, "考勤规则不存在");
    ErrorCode RULE_REQUIRED_MINUTES_INVALID = new ErrorCode(1_030_001_051, "周出勤要求必须大于 0 分钟");
    // 阈值分级（契约 §4）：沿用规则子段（050 起）顺延，051 已被占用，从 052 续号，避开 DUTY=100 / WEEK=200 子段
    ErrorCode ATTENDANCE_RULE_NOT_EXISTS = new ErrorCode(1_030_001_052, "考勤规则不存在");
    ErrorCode ATTENDANCE_RULE_DEFAULT_CANNOT_DELETE = new ErrorCode(1_030_001_053, "默认档位不允许删除");
    ErrorCode ATTENDANCE_RULE_TARGET_CONFLICT_IN_ALL = new ErrorCode(1_030_001_054,
            "适用范围为「全部」时不允许挂靠具体人员或部门");
    ErrorCode ATTENDANCE_RULE_GRADE_DUPLICATED = new ErrorCode(1_030_001_055, "档位键已存在");
    // 以下三条的编号要避开既有的 050~055 与 WEEK 的 200/201；056~058 目前空闲
    // 注意消息模板用 yudao 的 {} 占位符（ServiceExceptionUtil#doFormat），不是 MessageFormat 的 {0}
    ErrorCode ATTENDANCE_RULE_TARGET_INVALID = new ErrorCode(1_030_001_056,
            "挂靠目标类型不合法：{}，只允许 {}");
    ErrorCode ATTENDANCE_RULE_TARGET_NOT_EXISTS = new ErrorCode(1_030_001_057,
            "挂靠目标不存在：{} 类型，编号 {}");
    ErrorCode ATTENDANCE_RULE_PREVIEW_UNAVAILABLE = new ErrorCode(1_030_001_058,
            "效果预览暂不可用：读取人员列表失败（{}）");

    ErrorCode WEEK_START_INVALID = new ErrorCode(1_030_001_200, "考勤周起点不正确");
    ErrorCode WEEK_SUMMARY_NOT_EXISTS = new ErrorCode(1_030_001_201, "周结算记录不存在");

}
