package cn.foray.oa.server.dal.dataobject.project;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * Foray 项目负责人 DO（表 {@code foray_project_owner}）。
 */
@TableName("foray_project_owner")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayProjectOwnerDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long projectId;

    /**
     * 负责人用户编号，对应 {@code system_users.id}。
     */
    private Long userId;

}
