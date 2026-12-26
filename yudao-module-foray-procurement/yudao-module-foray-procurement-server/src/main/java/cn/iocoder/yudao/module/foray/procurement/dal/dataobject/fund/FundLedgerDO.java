package cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

@TableName("foray_procurement_fund_ledger")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FundLedgerDO extends BaseDO {

    /** id */
        @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户编号（单组织部署固定 1，显式用于查询边界） */
    private Long tenantId;

    /** biz_type */
        private String bizType;

    /** application_id */
        private Long applicationId;

    /** purchase_id */
        private Long purchaseId;

    /** payment_id */
        private Long paymentId;

    /** repayment_id */
        private Long repaymentId;

    /** repayment_item_id */
        private Long repaymentItemId;

    /** refund_id */
        private Long refundId;

    /** refund_item_id */
        private Long refundItemId;

    /** receivable_return_id */
        private Long receivableReturnId;

    /** receivable_return_item_id */
        private Long receivableReturnItemId;

    /** original_entry_id */
        private Long originalEntryId;

    /** reversal_of_id */
        private Long reversalOfId;

    /** reversed_amount */
        private BigDecimal reversedAmount;

    /** operator_id */
        private Long operatorId;

    /** operator_name */
        private String operatorName;

    /** operate_time */
        private LocalDateTime operateTime;

    /** amount */
        private BigDecimal amount;

    /** reason */
        private String reason;

    /** voucher_ids */
        private String voucherIds;

    /** result */
        private String result;

    /** request_id */
        private String requestId;

    /** request_hash */
        private String requestHash;
}
