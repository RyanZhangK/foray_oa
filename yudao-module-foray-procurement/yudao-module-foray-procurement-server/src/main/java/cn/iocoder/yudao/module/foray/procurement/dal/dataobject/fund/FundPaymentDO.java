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

@TableName("foray_procurement_payment")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FundPaymentDO extends BaseDO {

    /** id */
        @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户编号（单组织部署固定 1，显式用于查询边界） */
    private Long tenantId;

    /** purchase_id */
        private Long purchaseId;

    /** application_id */
        private Long applicationId;

    /** source_type */
        private String sourceType;

    /** payer_user_id */
        private Long payerUserId;

    /** payer_name */
        private String payerName;

    /** payer_dept_id */
        private Long payerDeptId;

    /** payer_dept_name */
        private String payerDeptName;

    /** amount */
        private BigDecimal amount;

    /** reversed_amount */
        private BigDecimal reversedAmount;

    /** paid_at */
        private LocalDateTime paidAt;

    /** order_no */
        private String orderNo;

    /** remark */
        private String remark;
}
