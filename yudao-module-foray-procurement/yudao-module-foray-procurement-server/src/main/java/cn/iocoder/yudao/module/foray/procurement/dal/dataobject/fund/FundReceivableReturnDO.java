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

@TableName("foray_procurement_receivable_return")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FundReceivableReturnDO extends BaseDO {

    /** id */
        @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户编号（单组织部署固定 1，显式用于查询边界） */
    private Long tenantId;

    /** return_no */
        private String returnNo;

    /** payer_user_id */
        private Long payerUserId;

    /** payer_name */
        private String payerName;

    /** return_date */
        private LocalDate returnDate;

    /** total_amount */
        private BigDecimal totalAmount;

    /** status */
        private String status;

    /** voucher_file_ids */
        private String voucherFileIds;

    /** remark */
        private String remark;

    /** request_id */
        private String requestId;

    /** request_hash */
        private String requestHash;
}
