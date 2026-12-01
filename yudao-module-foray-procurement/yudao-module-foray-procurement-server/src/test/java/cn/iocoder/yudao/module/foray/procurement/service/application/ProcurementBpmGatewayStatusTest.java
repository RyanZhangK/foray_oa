package cn.iocoder.yudao.module.foray.procurement.service.application;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.bpm.enums.task.BpmProcessInstanceStatusEnum;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementBusinessStatusEnum;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ProcurementBpmGateway#mapStatus(Integer)} 单元测试：BPM 流程状态 → 采购业务状态的唯一映射点。
 */
class ProcurementBpmGatewayStatusTest {

    @Test
    void map_running_to_approving() {
        assertEquals(ProcurementBusinessStatusEnum.APPROVING,
                ProcurementBpmGateway.mapStatus(BpmProcessInstanceStatusEnum.RUNNING.getStatus()));
    }

    @Test
    void map_terminal_states() {
        assertEquals(ProcurementBusinessStatusEnum.APPROVED,
                ProcurementBpmGateway.mapStatus(BpmProcessInstanceStatusEnum.APPROVE.getStatus()));
        assertEquals(ProcurementBusinessStatusEnum.REJECTED,
                ProcurementBpmGateway.mapStatus(BpmProcessInstanceStatusEnum.REJECT.getStatus()));
        assertEquals(ProcurementBusinessStatusEnum.CANCELLED,
                ProcurementBpmGateway.mapStatus(BpmProcessInstanceStatusEnum.CANCEL.getStatus()));
    }

    @Test
    void map_unknown_returns_null() {
        assertNull(ProcurementBpmGateway.mapStatus(null));
        assertNull(ProcurementBpmGateway.mapStatus(999));
        assertNull(ProcurementBpmGateway.mapStatus(BpmProcessInstanceStatusEnum.NOT_START.getStatus()));
    }

    @Test
    void placeholder_is_not_a_valid_instance_id() {
        // 哨兵值绝不能以数字开头，避免与 BPM 真实实例号（纯数字）混淆
        assertEquals("SUBMITTING", ProcurementBpmGateway.PROCESS_INSTANCE_PLACEHOLDER);
        assertThrows(NumberFormatException.class,
                () -> Long.parseLong(ProcurementBpmGateway.PROCESS_INSTANCE_PLACEHOLDER));
    }

    @Test
    void business_status_transitions() {
        assertEquals(ProcurementBusinessStatusEnum.DRAFT, ProcurementBusinessStatusEnum.valueOf(0));
        assertDoesNotThrow(() -> {
            if (!ProcurementBusinessStatusEnum.isEditable(ProcurementBusinessStatusEnum.DRAFT.getStatus())) {
                throw new IllegalStateException("草稿必须可编辑");
            }
            if (!ProcurementBusinessStatusEnum.isEditable(ProcurementBusinessStatusEnum.REJECTED.getStatus())) {
                throw new IllegalStateException("已驳回必须可再次编辑");
            }
            if (ProcurementBusinessStatusEnum.isEditable(ProcurementBusinessStatusEnum.APPROVED.getStatus())) {
                throw new IllegalStateException("已通过不允许编辑");
            }
            if (!ProcurementBusinessStatusEnum.isInProcess(ProcurementBusinessStatusEnum.SUBMITTED.getStatus())
                    || !ProcurementBusinessStatusEnum.isInProcess(ProcurementBusinessStatusEnum.APPROVING.getStatus())) {
                throw new IllegalStateException("已提交 / 审批中必须视为处理中");
            }
            if (ProcurementBusinessStatusEnum.isInProcess(ProcurementBusinessStatusEnum.APPROVED.getStatus())) {
                throw new IllegalStateException("已通过不再是处理中");
            }
        });
        // 状态码不重复
        assertEquals(8, ProcurementBusinessStatusEnum.ARRAYS.length);
        assertEquals(8, java.util.Arrays.stream(ProcurementBusinessStatusEnum.ARRAYS).distinct().count());
    }

    @Test
    void error_code_range_is_unique_for_procurement_module() {
        // 采购模块错误码段 1_020_000_xxx：与 common 包 @IntRange 约束一致
        ServiceException ex = cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                .exception(ErrorCodeConstants.APPLICATION_NOT_EXISTS);
        assertEquals(ErrorCodeConstants.APPLICATION_NOT_EXISTS.getCode(), ex.getCode());
        int[] codes = {ErrorCodeConstants.APPLICATION_NOT_EXISTS.getCode(),
                ErrorCodeConstants.APPLICATION_SUBMIT_STATUS_INVALID.getCode(),
                ErrorCodeConstants.APPLICATION_CALLBACK_STATUS_INVALID.getCode(),
                ErrorCodeConstants.INVOICE_NOT_BELONG_APPLICATION.getCode(),
                ErrorCodeConstants.APPLICATION_NOT_OWNER.getCode()};
        assertEquals(java.util.Arrays.stream(codes).distinct().count(), codes.length);
        for (int code : codes) {
            assertTrue(code > 1_020_000_000 && code < 1_020_000_100, "错误码越界：" + code);
        }
    }

    @Test
    void application_do_builder_keeps_amount_precision() {
        ProcurementApplicationDO application = ProcurementApplicationDO.builder()
                .id(1L).applicationNo("2027-BZJ-0001")
                .totalAmount(new java.math.BigDecimal("1234.56")).build();
        assertEquals(new java.math.BigDecimal("1234.56"), application.getTotalAmount());
        assertEquals("2027-BZJ-0001", application.getApplicationNo());
        // 新单据默认没有流程实例号
        assertEquals(null, application.getProcessInstanceId());
    }

}