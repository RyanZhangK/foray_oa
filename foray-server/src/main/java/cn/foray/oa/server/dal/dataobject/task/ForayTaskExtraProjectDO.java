package cn.foray.oa.server.dal.dataobject.task;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * Foray 事项多项目关联 DO（表 {@code foray_task_extra_project}）。
 *
 * <p>存**全部**关联项目（含主项目本身）。项目完成率的分母来自这张表，
 * 只按 {@code foray_task.project_id} 过滤会把「1/2 完成」算成「1/1」（审计 P2-7）。
 */
@TableName("foray_task_extra_project")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayTaskExtraProjectDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long taskId;

    private Long projectId;

}
