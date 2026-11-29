package cn.foray.oa.server.dal.dataobject.project;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * Foray 项目协作组 DO（表 {@code foray_project_collab}）。
 *
 * <p>旧门户 {@code collab_groups} 多选拆成子表，{@code (project_id, dept_id, deleted)} 唯一。
 */
@TableName("foray_project_collab")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayProjectCollabDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long projectId;

    /**
     * 协作组部门编号。
     */
    private Long deptId;

}
