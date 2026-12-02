package cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 采购发票 DO
 *
 * 文件本体保存在 infra 文件服务，这里只存 URL 与元数据；
 * 下载必须经过本模块接口做业务归属校验，禁止把 fileUrl 当公开直链对外提供。
 *
 * @author foray
 */
@TableName("foray_procurement_invoice")
@KeySequence("foray_procurement_invoice_seq")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProcurementInvoiceDO extends BaseDO {

    /**
     * 编号
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 采购申请编号
     */
    private Long applicationId;

    /**
     * 发票类型，枚举 {@link cn.iocoder.yudao.module.foray.procurement.enums.ProcurementInvoiceTypeEnum}
     */
    private Integer invoiceType;

    /**
     * 发票号码
     */
    private String invoiceNo;

    /**
     * 开票日期
     */
    private LocalDate invoiceDate;

    /**
     * 发票金额（用户填写，仅做台账展示，不参与申请总额计算）
     */
    private BigDecimal amount;

    /**
     * 文件名
     */
    private String fileName;

    /**
     * 文件地址（infra 文件服务的 url，不是公开链接）
     */
    private String fileUrl;

    /**
     * 文件大小（字节）
     */
    private Long fileSize;

    /**
     * 文件类型（MIME）
     */
    private String contentType;

    /**
     * 备注
     */
    private String remark;

}