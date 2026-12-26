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

@TableName("foray_procurement_reconciliation")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FundReconciliationDO extends BaseDO {

    /** id */
        @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户编号（单组织部署固定 1，显式用于查询边界） */
    private Long tenantId;

    /** type */
        private String type;

    /** application_id */
        private Long applicationId;

    /** payment_id */
        private Long paymentId;

    /** repayment_id */
        private Long repaymentId;

    /** refund_id */
        private Long refundId;

    /** refund_item_id */
        private Long refundItemId;

    /** amount */
        private BigDecimal amount;

    /** status */
        private String status;

    /** reason */
        private String reason;

    /** created_by */
        private Long createdBy;

    /** created_by_name */
        private String createdByName;

    /** resolution */
        private String resolution;

    /** resolution_reason */
        private String resolutionReason;

    /** resolved_by */
        private Long resolvedBy;

    /** resolved_by_name */
        private String resolvedByName;

    /** resolve_time */
        private LocalDateTime resolveTime;
}
