package cn.iocoder.yudao.module.foray.procurement.dal.dataobject.code;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * 采购编号流水号 DO
 *
 * 并发安全的取号设计：
 * 1. 唯一键 (season, cat_abbr) 保证「每个赛季 × 分类」只有一行；
 * 2. 用 {@code INSERT ... ON DUPLICATE KEY UPDATE current_seq = LAST_INSERT_ID(current_seq + 1)} 原子自增，
 *    MySQL 的 LAST_INSERT_ID(expr) 会把表达式值写回本次连接，读 {@link #seq} 即可拿到唯一的新号；
 * 3. 申请表的 application_no 唯一索引作为最后兜底，任何漏网的重号都会在落库时失败而不是静默覆盖。
 *
 * @author foray
 */
@TableName("foray_procurement_code_seq")
@KeySequence("foray_procurement_code_seq_id_seq")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProcurementCodeSeqDO extends BaseDO {

    /**
     * 编号
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 赛季，例如 2027
     */
    private String season;

    /**
     * 分类缩写，例如 BZJ
     */
    private String catAbbr;

    /**
     * 当前已发到的流水号
     */
    private Integer currentSeq;

    /**
     * 本次取到的新流水号，由自增语句返回，不落库
     */
    @TableField(exist = false)
    private Integer seq;

}