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

    // ========== 假勤申请（OA-11a）1_030_002_xxx ==========

    ErrorCode REQUEST_NOT_EXISTS = new ErrorCode(1_030_002_000, "假勤申请不存在");
    ErrorCode REQUEST_LOGIN_REQUIRED = new ErrorCode(1_030_002_001, "未登录，无法操作假勤申请");
    ErrorCode REQUEST_NOT_OWNER = new ErrorCode(1_030_002_002, "只能操作本人的假勤申请");
    ErrorCode REQUEST_TYPE_INVALID = new ErrorCode(1_030_002_003, "申请类型不合法：{}");
    ErrorCode REQUEST_LEAVE_TIME_REQUIRED = new ErrorCode(1_030_002_004, "请假申请必须填写开始与结束时间");
    ErrorCode REQUEST_LEAVE_TIME_INVALID = new ErrorCode(1_030_002_005,
            "请假开始时间必须早于结束时间，且跨度不能超过 {} 天");
    ErrorCode REQUEST_CORRECTION_FIELD_REQUIRED = new ErrorCode(1_030_002_006,
            "补卡申请必须填写目标打卡时间与打卡类型");
    ErrorCode REQUEST_ORIGINAL_INVALID = new ErrorCode(1_030_002_007,
            "只能关联本人已驳回的申请重新提交");
    ErrorCode REQUEST_ORIGINAL_ALREADY_RESUBMITTED = new ErrorCode(1_030_002_008,
            "原申请已被重新提交，不能重复关联");
    ErrorCode REQUEST_NOT_WITHDRAWABLE = new ErrorCode(1_030_002_009, "只有审批中的申请可以撤回");
    ErrorCode REQUEST_NO_LEADER = new ErrorCode(1_030_002_010, "未找到可用的直属负责人：{}");
    ErrorCode REQUEST_SUBMIT_BPM_ERROR = new ErrorCode(1_030_002_011, "提交审批失败：{}");
    ErrorCode REQUEST_CANCEL_BPM_ERROR = new ErrorCode(1_030_002_012, "撤回审批失败：{}");
    ErrorCode REQUEST_LEAVE_OVERLAP = new ErrorCode(1_030_002_013, "与已有请假或审批中的请假申请重叠：{}");
    ErrorCode REQUEST_PUNCH_DUPLICATED = new ErrorCode(1_030_002_014,
            "该时间已存在同类型的有效打卡或审批中的补卡申请：{}");
    ErrorCode REQUEST_PUNCH_NOT_OWNER = new ErrorCode(1_030_002_015, "关联的打卡记录不属于本人");
    ErrorCode REQUEST_PUNCH_NOT_CORRECTABLE = new ErrorCode(1_030_002_016,
            "关联的打卡记录不可用：已作废或本身是更正记录");
    ErrorCode REQUEST_LEAVE_EXISTS_AT_APPROVAL = new ErrorCode(1_030_002_017,
            "审批通过时发现请假日期已有记录（{}），申请未生效");
    ErrorCode REQUEST_PUNCH_EXISTS_AT_APPROVAL = new ErrorCode(1_030_002_018,
            "审批通过时发现该时间已有同类型有效打卡（{}），申请未生效");

}
