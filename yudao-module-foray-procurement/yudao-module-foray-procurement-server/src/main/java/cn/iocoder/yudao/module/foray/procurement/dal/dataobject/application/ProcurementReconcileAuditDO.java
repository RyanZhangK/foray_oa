package cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * 采购对账修复审计 DO（OA-06）。
 *
 * <p>只有真正执行了条件更新（repaired）才落一条；同一修复重复执行因条件更新失败不会产生新行，
 * 表上另有唯一键 (application_id, from_status, to_status, process_instance_id) 兜底并发。
 *
 * @author foray
 */
@TableName("foray_procurement_reconcile_audit")
@KeySequence("foray_procurement_reconcile_audit_seq")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProcurementReconcileAuditDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 采购申请编号 */
    private Long applicationId;

    /** 采购编号（冗余便于排查） */
    private String applicationNo;

    /** 本地修复前业务状态 */
    private Integer fromStatus;

    /** 修复后业务状态 */
    private Integer toStatus;

    /** 修复前本地流程实例编号（可能为占位值） */
    private String processInstanceId;

    /** BPM 流程实例编号 */
    private String bpmProcessInstanceId;

    /** BPM 流程实例状态 */
    private Integer bpmStatus;

    /** 结果编码 */
    private String result;

    /** 说明 */
    private String message;

}
