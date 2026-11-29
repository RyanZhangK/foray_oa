package cn.foray.oa.server.dal.dataobject.schedule;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * Foray 日程参与人 DO（表 {@code foray_schedule_participant}）。
 */
@TableName("foray_schedule_participant")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayScheduleParticipantDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long scheduleId;

    private Long userId;

}
