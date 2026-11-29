package cn.foray.oa.server.dal.dataobject.procurement;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 采购申请组别 DO（表 {@code foray_procurement_group}）。
 *
 * <p>旧门户的 {@code groups} 是多选，一次申请可以同时挂到多个组；
 * 拆成子表后「同一采购单同一组只能有一条」由唯一索引 {@code (procurement_id, dept_id, deleted)} 保证。
 */
@TableName("foray_procurement_group")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayProcurementGroupDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 采购单编号。
     */
    private Long procurementId;

    /**
     * 申请组部门编号（{@code system_dept.id}）。
     */
    private Long deptId;

}