package cn.foray.oa.server.dal.dataobject.attendance;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * Foray 打卡会话 DO（表 {@code foray_attendance_punch}，旧 {@code foray_attendance_session}）。
 *
 * <p>只存事实（签到、签退两个时刻），<b>不存时长</b>。时长由
 * {@code ForayAttendanceCalculator} 现算并按日期分界切分——把结论落进这张表，
 * 就会出现「改了签退时刻、汇总没跟着变」的错账，而那正是旧门户被替换的原因之一。
 *
 * <p>{@code checkOutAt} 为 {@code null} 表示未闭合（签了到没签退）。严格口径下
 * 这段不计时长，当天记为异常日，且不提供「手工补时长」的口子。
 */
@TableName("foray_attendance_punch")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayAttendancePunchDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 用户编号，对应 {@code system_users.id}。
     */
    private Long userId;

    /**
     * 签到时刻（Asia/Shanghai 墙上时间）。
     */
    private LocalDateTime checkInAt;

    /**
     * 签退时刻；{@code null} 表示尚未签退。
     */
    private LocalDateTime checkOutAt;

    /**
     * 备注：补签说明、异常原因等。
     */
    private String remark;

}