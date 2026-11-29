package cn.foray.oa.server.dal.dataobject.task;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * Foray 事项协作组 DO（表 {@code foray_task_collab}）。
 */
@TableName("foray_task_collab")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayTaskCollabDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long taskId;

    private Long deptId;

}
