package cn.foray.oa.server.dal.dataobject.procurement;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 采购发票 DO（表 {@code foray_procurement_invoice}）。
 *
 * <p>为什么与 {@code foray_procurement_file} 分开：附件表记的是「文件」，
 * 这张表记的是「发票」这张单据本身——票号、金额、开票日期是报销对账口径，
 * 与扫描件在不在不是同一件事（可以先录金额、后补扫描件），所以 {@code fileId} 允许为空。
 *
 * <p>{@code amount} 是明细金额，不参与采购单的 {@code totalPrice} 口径：
 * 采购单总价由 {@code unitPrice * quantity} 服务端算好落快照，
 * 发票合计只在发票列表里单独返回，两者不做自动核对（对不上的差额本来就是人工要看的）。
 */
@TableName("foray_procurement_invoice")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayProcurementInvoiceDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 采购单编号，对应 {@code foray_procurement.id}。
     */
    private Long procurementId;

    /**
     * 发票号码。
     */
    private String invoiceNo;

    /**
     * 发票金额。
     */
    private BigDecimal amount;

    /**
     * 开票日期（纯日期，不补零到 00:00）。
     */
    private LocalDate issuedDate;

    /**
     * 发票扫描件，对应 {@code infra_file.id}；未上传时为空。
     */
    private Long fileId;

    /**
     * 备注。
     */
    private String remark;

}