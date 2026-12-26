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

@TableName("foray_procurement_receivable_return_item")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FundReceivableReturnItemDO extends BaseDO {

    /** id */
        @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户编号（单组织部署固定 1，显式用于查询边界） */
    private Long tenantId;

    /** return_id */
        private Long returnId;

    /** payment_id */
        private Long paymentId;

    /** application_id */
        private Long applicationId;

    /** purchase_id */
        private Long purchaseId;

    /** amount */
        private BigDecimal amount;

    /** confirmed_amount */
        private BigDecimal confirmedAmount;

    /** reversed_amount */
        private BigDecimal reversedAmount;

    /** voided_amount */
        private BigDecimal voidedAmount;
}
