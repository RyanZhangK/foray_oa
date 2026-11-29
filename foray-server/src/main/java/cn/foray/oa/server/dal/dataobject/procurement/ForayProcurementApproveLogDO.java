package cn.foray.oa.server.dal.dataobject.procurement;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 采购审批日志 DO（表 {@code foray_procurement_approve_log}）。
 *
 * <p>与事项的 {@code foray_task_accept_log} 同构：审批结论进日志、业务列只存当前态。
 * {@code processInstanceId} 记录这次审批走的是哪个 Flowable 流程实例；
 * 手工改列（没有流程）时为空。
 */
@TableName("foray_procurement_approve_log")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayProcurementApproveLogDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 采购单编号。
     */
    private Long procurementId;

    /**
     * 审批结论：1 通过 / 2 退回 / 3 撤回。
     */
    private Integer result;

    /**
     * 审批意见。
     */
    private String comment;

    /**
     * 操作人用户编号。
     */
    private Long operatorId;

    /**
     * 操作时间（毫秒精度）。
     */
    private LocalDateTime operateTime;

    /**
     * Flowable 流程实例编号。
     */
    private String processInstanceId;

}