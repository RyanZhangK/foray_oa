package cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import java.time.LocalDateTime;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

@TableName("foray_procurement_purchaser_designation")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FundPurchaserDesignationDO extends BaseDO {

    /** id */
        @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户编号（单组织部署固定 1，显式用于查询边界） */
    private Long tenantId;

    /** application_id */
        private Long applicationId;

    /** purchaser_user_id */
        private Long purchaserUserId;

    /** purchaser_name */
        private String purchaserName;

    /** status */
        private String status;

    /** active_slot */
        private Integer activeSlot;

    /** set_by_user_id */
        private Long setByUserId;

    /** set_by_user_name */
        private String setByUserName;

    /** set_time */
        private LocalDateTime setTime;

    /** set_reason */
        private String setReason;

    /** ended_by_user_id */
        private Long endedByUserId;

    /** ended_by_user_name */
        private String endedByUserName;

    /** ended_time */
        private LocalDateTime endedTime;

    /** end_reason */
        private String endReason;
}
