package cn.iocoder.yudao.module.foray.procurement.service.item;

import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementItemSaveVO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementItemDO;

import java.math.BigDecimal;
import java.util.List;

/**
 * 采购申请明细 Service 接口
 *
 * @author foray
 */
public interface ProcurementItemService {

    /**
     * 整体替换某张申请的全部明细（草稿/已驳回状态才允许，由调用方先校验），并返回服务端计算的合计金额。
     *
     * 金额口径：金额 = 单价 × 数量（HALF_UP 2 位），合计 = 各明细金额之和；<b>忽略客户端传入的任何金额字段</b>。
     *
     * @param applicationId 申请编号
     * @param items         明细保存参数
     * @return 服务端汇总的合计金额
     */
    BigDecimal replaceItems(Long applicationId, List<ProcurementItemSaveVO> items);

    List<ProcurementItemDO> getItemListByApplicationId(Long applicationId);

    /**
     * 汇总合计金额（只读，不落库）
     */
    BigDecimal calculateTotalAmount(Long applicationId);

    void deleteByApplicationId(Long applicationId);

}