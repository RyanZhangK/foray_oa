package cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

@TableName("foray_procurement_fund_voucher")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FundVoucherDO extends BaseDO {

    /** id */
        @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户编号（单组织部署固定 1，显式用于查询边界） */
    private Long tenantId;

    /** application_id */
        private Long applicationId;

    /** biz_type */
        private String bizType;

    /** biz_id */
        private Long bizId;

    /** file_name */
        private String fileName;

    /** file_url */
        private String fileUrl;

    /** content_type */
        private String contentType;

    /** file_size */
        private Long fileSize;

    /** uploader_user_id */
        private Long uploaderUserId;

    /** uploader_name */
        private String uploaderName;

    /** remark */
        private String remark;
}
