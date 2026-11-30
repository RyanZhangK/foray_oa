package cn.foray.oa.server.dal.dataobject.attendance;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * Foray 请假 DO（表 {@code foray_attendance_leave}，按天）。
 *
 * <p>按天而不是按区间落库：判断「整周请假」只需要数这七天有没有填满，
 * 不必在区间上做减法，也不必处理「跨周请假怎么拆」这类边界。
 * 跨周请假在录入时就拆成行，这与 {@code docs/stage0-field-mapping.md} 2.5.3
 * 节「跨周请假按周拆分」的要求一致。
 */
@TableName("foray_attendance_leave")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayAttendanceLeaveDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 用户编号，对应 {@code system_users.id}。
     */
    private Long userId;

    /**
     * 请假日期（纯日期）。
     */
    private LocalDate leaveDate;

    /**
     * 请假类型：1 事假 / 2 病假 / 3 公出 / 4 其他。
     */
    private Integer kind;

    /**
     * 请假原因。
     */
    private String reason;

}