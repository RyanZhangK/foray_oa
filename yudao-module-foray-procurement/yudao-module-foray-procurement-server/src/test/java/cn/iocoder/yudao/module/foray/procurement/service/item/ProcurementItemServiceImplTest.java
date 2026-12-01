package cn.iocoder.yudao.module.foray.procurement.service.item;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementItemSaveVO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementItemDO;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementItemMapper;
import cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants;
import cn.iocoder.yudao.module.foray.procurement.util.ForayProcurementAmount;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ProcurementItemServiceImpl} 单元测试：明细金额一律由服务端按「单价 × 数量」计算。
 */
@ExtendWith(MockitoExtension.class)
class ProcurementItemServiceImplTest {

    private static final Long APPLICATION_ID = 1000L;

    @Mock
    private ProcurementItemMapper itemMapper;

    @InjectMocks
    private ProcurementItemServiceImpl itemService;

    @Test
    void replace_items_computes_amount_and_total_server_side() {
        List<ProcurementItemSaveVO> items = List.of(
                item("联轴器", "3", "12.50"),
                item("轴承", "2", "100.123")); // 单价 3 位小数 → 四舍五入到 2 位

        BigDecimal total = itemService.replaceItems(APPLICATION_ID, items);

        // 3 × 12.50 = 37.50；2 × 100.123 = 200.246 → HALF_UP 200.25；合计 237.75（同一套舍入规则）
        ArgumentCaptor<ProcurementItemDO> captor = ArgumentCaptor.forClass(ProcurementItemDO.class);
        verify(itemMapper, org.mockito.Mockito.times(2)).insert(captor.capture());
        List<ProcurementItemDO> inserted = captor.getAllValues();
        assertEquals(0, new BigDecimal("37.50").compareTo(inserted.get(0).getAmount()));
        assertEquals(0, new BigDecimal("12.50").compareTo(inserted.get(0).getUnitPrice()));
        assertEquals(0, new BigDecimal("3").compareTo(inserted.get(0).getQuantity()));
        assertEquals(0, new BigDecimal("100.12").compareTo(inserted.get(1).getUnitPrice()));
        assertEquals(0, new BigDecimal("200.25").compareTo(inserted.get(1).getAmount()));
        assertEquals(0, new BigDecimal("237.75").compareTo(total));
        // 先删后插，整体替换
        verify(itemMapper).deleteByApplicationId(APPLICATION_ID);
    }

    @Test
    void replace_items_rejects_null_quantity() {
        // 数量缺失不做隐式默认：宁可报错，也不替用户猜一个数量
        ProcurementItemSaveVO item = item("垫片", null, "5.00");

        ServiceException ex = assertThrows(ServiceException.class,
                () -> itemService.replaceItems(APPLICATION_ID, List.of(item)));

        assertEquals(ErrorCodeConstants.APPLICATION_ITEM_QUANTITY_INVALID.getCode(), ex.getCode());
        verify(itemMapper, never()).insert(org.mockito.ArgumentMatchers.any(ProcurementItemDO.class));
    }

    @Test
    void replace_items_rejects_non_positive_quantity_before_any_write() {
        List<ProcurementItemSaveVO> items = List.of(
                item("联轴器", "1", "10.00"),
                item("轴承", "0", "10.00"));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> itemService.replaceItems(APPLICATION_ID, items));

        assertEquals(ErrorCodeConstants.APPLICATION_ITEM_QUANTITY_INVALID.getCode(), ex.getCode());
        // 校验在前、写库在后：脏数据一条都不落库
        verify(itemMapper, never()).deleteByApplicationId(anyLong());
        verify(itemMapper, never()).insert(org.mockito.ArgumentMatchers.any(ProcurementItemDO.class));
    }

    @Test
    void check_quantity_rejects_scale_over_four() {
        ServiceException ex = assertThrows(ServiceException.class,
                () -> ProcurementItemServiceImpl.checkQuantity(new BigDecimal("1.00001")));

        assertEquals(ErrorCodeConstants.APPLICATION_ITEM_QUANTITY_OVERFLOW.getCode(), ex.getCode());
    }

    @Test
    void replace_items_rejects_amount_overflow() {
        // 单价上限 9999999999999999.99 × 数量 2 → 溢出 decimal(18,2)
        List<ProcurementItemSaveVO> items = List.of(item("超贵件", "2", "9999999999999999.99"));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> itemService.replaceItems(APPLICATION_ID, items));

        assertEquals(ErrorCodeConstants.APPLICATION_ITEM_AMOUNT_OVERFLOW.getCode(), ex.getCode());
        verify(itemMapper, never()).deleteByApplicationId(anyLong());
    }

    @Test
    void calculate_total_amount_returns_zero_for_empty_items() {
        when(itemMapper.selectListByApplicationId(APPLICATION_ID)).thenReturn(List.of());

        BigDecimal total = itemService.calculateTotalAmount(APPLICATION_ID);

        assertEquals(0, new BigDecimal("0.00").compareTo(total));
        assertEquals(2, total.scale());
    }

    @Test
    void sum_amount_is_two_decimal_half_up() {
        // 明细金额已是 2 位：这里验证求和结果保留 2 位小数，且 null 明细被忽略
        BigDecimal total = ProcurementItemServiceImpl.sumAmount(new BigDecimal[]{
                new BigDecimal("0.01"), new BigDecimal("0.02"), null});
        assertEquals(0, new BigDecimal("0.03").compareTo(total));
        assertEquals(2, total.scale());
        // 任何一次舍入都必须是 HALF_UP，不能出现银行家舍入导致的 1 分钱差异
        assertEquals(0, new BigDecimal("0.03").compareTo(ForayProcurementAmount.sumTotal(
                new BigDecimal("0.005"), new BigDecimal("0.025"))));
    }

    private static ProcurementItemSaveVO item(String name, String quantity, String unitPrice) {
        ProcurementItemSaveVO item = new ProcurementItemSaveVO();
        item.setMaterialName(name);
        item.setUnit("个");
        item.setQuantity(quantity == null ? null : new BigDecimal(quantity));
        item.setUnitPrice(new BigDecimal(unitPrice));
        return item;
    }

}