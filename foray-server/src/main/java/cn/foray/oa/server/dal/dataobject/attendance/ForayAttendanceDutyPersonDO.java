package cn.foray.oa.server.dal.dataobject.attendance;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * Foray 值日人员 DO（表 {@code foray_attendance_duty_person}，旧 {@code foray_duty_person} 子表）。
 *
 * <p>值日登记可以有多个值日人员，旧的实现把人员塞在同一个单元格里，
 * 新库拆成子表后，「某人这周值日几次」可以一条 SQL 查出来。
 */
@TableName("foray_attendance_duty_person")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayAttendanceDutyPersonDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 值日登记编号，对应 {@code foray_attendance_duty.id}。
     */
    private Long dutyId;

    /**
     * 用户编号，对应 {@code system_users.id}。
     */
    private Long userId;

    /**
     * 同组内展示顺序。
     */
    private Integer sort;

}