package cn.iocoder.yudao.module.foray.procurement.dal.mysql.application;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.vo.ProcurementInvoicePageReqVO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementInvoiceDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * 采购发票 Mapper
 *
 * @author foray
 */
@Mapper
public interface ProcurementInvoiceMapper extends BaseMapperX<ProcurementInvoiceDO> {

    default List<ProcurementInvoiceDO> selectListByApplicationId(Long applicationId) {
        return selectList(ProcurementInvoiceDO::getApplicationId, applicationId);
    }

    default int deleteByApplicationId(Long applicationId) {
        return delete(ProcurementInvoiceDO::getApplicationId, applicationId);
    }

    /**
     * 分页查询发票
     *
     * @param reqVO          查询条件
     * @param applicationIds 非空时只查询这些采购申请下的发票；空集合直接返回空页（fail-closed）
     */
    default PageResult<ProcurementInvoiceDO> selectScopedPage(ProcurementInvoicePageReqVO reqVO,
                                                              Collection<Long> applicationIds) {
        if (applicationIds != null && applicationIds.isEmpty()) {
            return PageResult.empty();
        }
        return selectPage(reqVO, new LambdaQueryWrapperX<ProcurementInvoiceDO>()
                .eqIfPresent(ProcurementInvoiceDO::getApplicationId, reqVO.getApplicationId())
                .inIfPresent(ProcurementInvoiceDO::getApplicationId, applicationIds)
                .eqIfPresent(ProcurementInvoiceDO::getInvoiceType, reqVO.getInvoiceType())
                .likeIfPresent(ProcurementInvoiceDO::getInvoiceNo, reqVO.getInvoiceNo())
                .orderByDesc(ProcurementInvoiceDO::getId));
    }

}