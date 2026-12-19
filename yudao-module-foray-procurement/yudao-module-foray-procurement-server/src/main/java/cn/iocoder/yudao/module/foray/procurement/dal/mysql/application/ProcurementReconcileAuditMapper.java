package cn.iocoder.yudao.module.foray.procurement.dal.mysql.application;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementReconcileAuditDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * 采购对账修复审计 Mapper
 *
 * @author foray
 */
@Mapper
public interface ProcurementReconcileAuditMapper extends BaseMapperX<ProcurementReconcileAuditDO> {
}
