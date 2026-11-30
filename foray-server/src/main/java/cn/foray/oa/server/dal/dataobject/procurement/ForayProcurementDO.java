package cn.foray.oa.server.dal.dataobject.procurement;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Foray 采购单 DO（表 {@code foray_procurement}）。
 *
 * <p>字段与 {@code docs/stage0-field-mapping.md} 2.8 节逐项对应。四处刻意设计：
 * <ol>
 *   <li>{@code code} 由服务端在事务内取号生成（见 {@code ForayProcCodeSeqService}），
 *       有唯一索引兜底；旧实现「读整表取最大号 + 1」的并发撞号在这里被消灭；</li>
 *   <li>{@code totalPrice} 是<b>快照列</b>，由 {@code unitPrice * quantity} 服务端计算，
 *       标 {@code insertStrategy/updateStrategy = ALWAYS}：允许真的写成 {@code null}
 *       （单价没填时总价就该是空，而不是沿用上一轮的值）；</li>
 *   <li>{@code purchaseDate} 是纯 {@link LocalDate}，不补零到 00:00——采购日期没有时刻语义；</li>
 *   <li>{@code leaderApproval} 是<b>唯一受限列</b>（只有能审批的角色可改），
 *       但在 DO 层它是普通列，管控落在 Service 与 BPM 审批上。</li>
 * </ol>
 */
@TableName("foray_procurement")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayProcurementDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 采购物资名称。
     */
    private String name;

    /**
     * 购物链接。
     *
     * <p>列名是 {@code purchase_link} 而不是 {@code link}：{@code LINK} 在 MySQL 里是保留字，
     * 裸用要处处加反引号，迁移与手写 SQL 时最容易踩。
     */
    @TableField("purchase_link")
    private String purchaseLink;

    /**
     * 用途说明。
     */
    private String purpose;

    /**
     * 组长批复；只有能审批的角色可改。
     */
    private Boolean leaderApproval;

    /**
     * 已采购。
     */
    private Boolean purchased;

    /**
     * 发票已开。
     */
    private Boolean invoiceDone;

    /**
     * 赛季，形如「2027赛季」。
     */
    private String season;

    /**
     * 一级分类。
     */
    private String category1;

    /**
     * 二级分类。
     */
    private String category2;

    /**
     * 采购编号，形如 {@code 2027-BZJ-0001}。
     */
    private String code;

    /**
     * 采购日期（纯日期）。
     */
    private LocalDate purchaseDate;

    /**
     * 单价。
     */
    private BigDecimal unitPrice;

    /**
     * 数量，缺省 1。
     */
    private BigDecimal quantity;

    /**
     * 总价快照 = 单价 * 数量。
     *
     * <p>用 ALWAYS 而非 NOT_NULL：单价被清空时，总价必须能真的写成 null。
     * 默认的 NOT_NULL 策略会把 null 当成「不更新」，于是上一轮的总价残留下来，
     * 这正是阶段 2 在事项 {@code due_date} 上踩过的同一个坑。
     */
    @TableField(insertStrategy = FieldStrategy.ALWAYS, updateStrategy = FieldStrategy.ALWAYS)
    private BigDecimal totalPrice;

    /**
     * 采购人用户编号。
     */
    private Long purchaserUserId;

    /**
     * 来源：旧飞书记录编号；NULL 表示新系统内新建。
     *
     * <p>与 foray_legacy_id_map 的分工：那张表回答「这条旧记录迁成了谁」，这一列回答
     * 「这一行是不是迁来的」。旧门户只读窗口做差异回查时两者都要用。
     *
     * <p>这一列由迁移器写入，且只在插入时写、更新时不动——见各 MigrationHandler 的注释。
     */
    private String legacyId;

}