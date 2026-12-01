package cn.foray.oa.server.service.attendance;

import cn.iocoder.yudao.framework.common.exception.ErrorCode;

/**
 * 考勤报表（热力图 / 排行榜）专用错误码。
 *
 * <p>为什么不写进 {@code enums/ForayErrorCodeConstants}：那个文件是<b>共享契约文件</b>，
 * 多个域并行开发时任何追加都会变成冲突点；本类只服务 {@code ForayAttendanceReportService}，
 * 放在实现旁边，谁改谁负责。段位沿用考勤段的 {@code 1_100_006_0xx}（已用到 011，本类从 012 起），
 * 这样前端按 {@code 1100006} 前缀做「考勤类错误」的统一提示不会漏掉这几条。
 */
public interface ForayAttendanceReportErrorCodes {

    /** 统计区间非法：from 晚于 to。 */
    ErrorCode ATTENDANCE_REPORT_RANGE_INVALID =
            new ErrorCode(1_100_006_012, "统计区间不合法：开始日期不能晚于结束日期");

    /** 统计区间过长。366 天是「一年」的上界，再长就该走导出而不是热力图。 */
    ErrorCode ATTENDANCE_REPORT_RANGE_TOO_LONG =
            new ErrorCode(1_100_006_013, "统计区间最多 366 天，请分段查询");

    /** 查他人的考勤需要团队视角权限码。 */
    ErrorCode ATTENDANCE_REPORT_TEAM_PERMISSION_REQUIRED =
            new ErrorCode(1_100_006_014, "查看他人考勤需要「考勤-团队视图」权限（foray:attendance:team）");

}