package cn.iocoder.yudao.module.foray.procurement.service.item;

import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementItemSaveVO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementItemDO;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementItemMapper;
import cn.iocoder.yudao.module.foray.procurement.util.ForayProcurementAmount;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants.*;

/**
 * 采购申请明细 Service 实现类
 *
 * @author foray
 */
@Service
public class ProcurementItemServiceImpl implements ProcurementItemService {

    @Resource
    private ProcurementItemMapper itemMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BigDecimal replaceItems(Long applicationId, List<ProcurementItemSaveVO> items) {
        if (CollectionUtils.isEmpty(items)) {
            throw exception(APPLICATION_ITEM_EMPTY, applicationId);
        }
        // 1. 先校验并计算，任何一条不合法就整体失败，避免半截数据落库
        List<ProcurementItemDO> itemDOs = new ArrayList<>(items.size());
        BigDecimal[] amounts = new BigDecimal[items.size()];
        for (int i = 0; i < items.size(); i++) {
            ProcurementItemSaveVO item = items.get(i);
            if (item == null) {
                throw exception(APPLICATION_ITEM_EMPTY, applicationId);
            }
            BigDecimal quantity = checkQuantity(item.getQuantity());
            BigDecimal amount = calculateAmount(item.getUnitPrice(), quantity);
            amounts[i] = amount;
            itemDOs.add(ProcurementItemDO.builder()
                    .applicationId(applicationId)
                    .materialName(item.getMaterialName())
                    .spec(item.getSpec())
                    .unit(item.getUnit())
                    .quantity(quantity)
                    .unitPrice(ForayProcurementAmount.priceScale(item.getUnitPrice()))
                    .amount(amount)
                    .remark(item.getRemark())
                    .sort(item.getSort() != null ? item.getSort() : i)
                    .build());
        }
        BigDecimal total = sumAmount(amounts);
        // 2. 整体替换：先删后插，避免「改了一半」
        itemMapper.deleteByApplicationId(applicationId);
        itemDOs.forEach(itemMapper::insert);
        return total;
    }

    @Override
    public List<ProcurementItemDO> getItemListByApplicationId(Long applicationId) {
        return itemMapper.selectListByApplicationId(applicationId);
    }

    @Override
    public BigDecimal calculateTotalAmount(Long applicationId) {
        List<ProcurementItemDO> items = itemMapper.selectListByApplicationId(applicationId);
        if (CollectionUtils.isEmpty(items)) {
            return ForayProcurementAmount.priceScale(BigDecimal.ZERO);
        }
        BigDecimal[] amounts = items.stream().map(ProcurementItemDO::getAmount).toArray(BigDecimal[]::new);
        return sumAmount(amounts);
    }

    @Override
    public void deleteByApplicationId(Long applicationId) {
        itemMapper.deleteByApplicationId(applicationId);
    }

    /**
     * 明细金额：只用服务端「单价 × 数量」，客户端传的 amount 根本不在 VO 里
     */
    static BigDecimal calculateAmount(BigDecimal unitPrice, BigDecimal quantity) {
        try {
            return ForayProcurementAmount.itemAmount(unitPrice, quantity);
        } catch (IllegalArgumentException ex) {
            throw exception(APPLICATION_ITEM_AMOUNT_OVERFLOW);
        }
    }

    static BigDecimal sumAmount(BigDecimal[] amounts) {
        try {
            return ForayProcurementAmount.sumTotal(amounts);
        } catch (IllegalArgumentException ex) {
            throw exception(APPLICATION_TOTAL_AMOUNT_OVERFLOW);
        }
    }

    static BigDecimal checkQuantity(BigDecimal quantity) {
        if (quantity == null || quantity.signum() <= 0) {
            throw exception(APPLICATION_ITEM_QUANTITY_INVALID);
        }
        try {
            return ForayProcurementAmount.checkQuantity(quantity, true);
        } catch (IllegalArgumentException ex) {
            throw exception(APPLICATION_ITEM_QUANTITY_OVERFLOW, quantity.toPlainString());
        }
    }

}