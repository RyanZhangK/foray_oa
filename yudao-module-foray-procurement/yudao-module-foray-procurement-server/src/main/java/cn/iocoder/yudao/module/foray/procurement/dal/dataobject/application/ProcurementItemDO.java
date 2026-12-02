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

/**
 * 采购申请明细 DO
 *
 * 金额口径：{@link #amount} = {@link #unitPrice} × {@link #quantity}，由服务端用
 * {@link cn.iocoder.yudao.module.foray.procurement.util.ForayProcurementAmount} 计算，客户端传入的 amount 一律忽略。
 *
 * @author foray
 */
@TableName("foray_procurement_item")
@KeySequence("foray_procurement_item_seq")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProcurementItemDO extends BaseDO {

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
     * 物资名称
     */
    private String materialName;

    /**
     * 规格型号
     */
    private String spec;

    /**
     * 单位
     */
    private String unit;

    /**
     * 数量，decimal(18,4)
     */
    private BigDecimal quantity;

    /**
     * 单价，decimal(18,2)
     */
    private BigDecimal unitPrice;

    /**
     * 金额，服务端计算：单价 × 数量，decimal(18,2)
     */
    private BigDecimal amount;

    /**
     * 备注
     */
    private String remark;

    /**
     * 排序
     */
    private Integer sort;

}