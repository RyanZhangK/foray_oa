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

@TableName("foray_procurement_purchase")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FundPurchaseDO extends BaseDO {

    /** id */
        @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户编号（单组织部署固定 1，显式用于查询边界） */
    private Long tenantId;

    /** purchase_no */
        private String purchaseNo;

    /** application_id */
        private Long applicationId;

    /** approved_amount */
        private BigDecimal approvedAmount;

    /** actual_amount */
        private BigDecimal actualAmount;

    /** purchaser_user_id */
        private Long purchaserUserId;

    /** purchaser_name */
        private String purchaserName;

    /** purchase_date */
        private LocalDate purchaseDate;

    /** pay_method */
        private String payMethod;

    /** status */
        private String status;

    /** cancel_reason */
        private String cancelReason;

    /** cancel_time */
        private LocalDateTime cancelTime;

    /** cancelled_by */
        private Long cancelledBy;

    /** cancelled_by_name */
        private String cancelledByName;

    /** invoice_ids */
        private String invoiceIds;

    /** remark */
        private String remark;

    /** request_id */
        private String requestId;

    /** request_hash */
        private String requestHash;
}
