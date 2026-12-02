package cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementBusinessStatusEnum;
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
 * 采购申请 DO
 *
 * 注意：{@link #businessStatus} 与 {@link #processInstanceId} 只能由服务端维护：
 * - businessStatus 由 Service 状态机 + BPM 回调监听器写入，Controller 不暴露可写字段；
 * - processInstanceId 提交审批时先「条件占位」再回填真实实例号，禁止外部传入。
 *
 * @author foray
 */
@TableName("foray_procurement_application")
@KeySequence("foray_procurement_application_seq") // 用于 Oracle、PostgreSQL、Kingbase、DB2、H2 数据库的主键自增。如果是 MySQL 数据库，则是靠原生 AUTO_INCREMENT 实现。
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProcurementApplicationDO extends BaseDO {

    /**
     * 编号
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 采购编号，唯一；规则来自 {@link cn.iocoder.yudao.module.foray.procurement.util.ForayProcurementCode}
     */
    private String applicationNo;

    /**
     * 赛季，例如 2027
     */
    private String season;

    /**
     * 一级分类，取值见 {@link cn.iocoder.yudao.module.foray.procurement.util.ForayProcurementCategoryEnum#getName()}
     */
    private String category1;

    /**
     * 申请事由 / 备注
     */
    private String remark;

    /**
     * 合计金额，服务端按明细汇总，小数 2 位
     */
    private BigDecimal totalAmount;

    /**
     * 业务状态
     *
     * 枚举 {@link ProcurementBusinessStatusEnum}
     */
    private Integer businessStatus;

    /**
     * 发起人（申请人）用户编号
     */
    private Long startUserId;

    /**
     * 申请人部门编号（快照，避免人员调岗后无法回溯审批链）
     */
    private Long deptId;

    /**
     * 部门负责人用户编号（快照）
     */
    private Long deptLeaderUserId;

    /**
     * 流程实例编号，唯一；审批结果回写时用它做归属校验
     */
    private String processInstanceId;

    /**
     * 审批终结原因（驳回 / 取消说明）
     */
    private String reason;

}