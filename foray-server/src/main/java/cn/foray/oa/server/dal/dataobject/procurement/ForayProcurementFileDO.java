package cn.foray.oa.server.dal.dataobject.procurement;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 采购附件 DO（表 {@code foray_procurement_file}）。
 *
 * <p>{@code kind} 两值：1 图片补充、2 发票文件（发票额外允许 pdf）。
 * {@code fileId} 指向 {@code infra_file.id}；迁移时只有文件名、下载不到的占位行
 * {@code fileId} 为空、{@code legacyName} 有值，数据质量页据此提示「附件需重传」。
 */
@TableName("foray_procurement_file")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayProcurementFileDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 采购单编号。
     */
    private Long procurementId;

    /**
     * {@code infra_file.id}；占位行为空。
     */
    private Long fileId;

    /**
     * 类型：1 图片补充 / 2 发票文件。
     */
    private Integer kind;

    /**
     * 迁移占位的原始文件名。
     */
    private String legacyName;

}