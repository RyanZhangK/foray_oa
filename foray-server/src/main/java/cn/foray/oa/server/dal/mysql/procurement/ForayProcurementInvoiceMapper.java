package cn.foray.oa.server.dal.mysql.procurement;

import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementInvoiceDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * 采购发票 Mapper。
 *
 * <p>排序口径固定为「开票日期新的在前，同日按录入先后倒序」：
 * 发票列表是给对账看的，按开票日期排比按录入时间排更贴近纸质票据的装订顺序；
 * {@code issued_date} 为空的行走 MySQL 的 NULL 排序（DESC 时排在最后）。
 */
@Mapper
public interface ForayProcurementInvoiceMapper extends BaseMapperX<ForayProcurementInvoiceDO> {

    /**
     * 按采购单取发票列表。
     *
     * @param procurementId 采购单编号
     * @return 发票列表，新的在前
     */
    default List<ForayProcurementInvoiceDO> selectListByProcurementId(Long procurementId) {
        return selectList(new LambdaQueryWrapper<ForayProcurementInvoiceDO>()
                .eq(ForayProcurementInvoiceDO::getProcurementId, procurementId)
                .orderByDesc(ForayProcurementInvoiceDO::getIssuedDate)
                .orderByDesc(ForayProcurementInvoiceDO::getId));
    }

    /**
     * 批量按采购单编号取发票（详情 / 列表页一次查完，避免 N+1）。
     *
     * @param procurementIds 采购单编号集合
     * @return 发票列表，同一采购单内新的在前
     */
    default List<ForayProcurementInvoiceDO> selectListByProcurementIds(Collection<Long> procurementIds) {
        if (procurementIds == null || procurementIds.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapper<ForayProcurementInvoiceDO>()
                .in(ForayProcurementInvoiceDO::getProcurementId, procurementIds)
                .orderByDesc(ForayProcurementInvoiceDO::getIssuedDate)
                .orderByDesc(ForayProcurementInvoiceDO::getId));
    }

}