package cn.foray.oa.server.dal.dataobject.task;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * Foray 事项负责人 DO（表 {@code foray_task_owner}）。
 *
 * <p>允许为空：没有负责人的事项不阻塞建单，而是进数据质量页「缺负责人」。
 */
@TableName("foray_task_owner")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayTaskOwnerDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long taskId;

    private Long userId;

}
