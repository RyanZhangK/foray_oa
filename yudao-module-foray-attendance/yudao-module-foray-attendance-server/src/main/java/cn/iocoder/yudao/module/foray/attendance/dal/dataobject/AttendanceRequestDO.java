package cn.iocoder.yudao.module.foray.attendance.dal.dataobject;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 假勤申请 DO（OA-11a 契约 §4）。
 *
 * <p>一行 = 一次申请；类型 {@code LEAVE}/{@code CORRECTION}，状态 {@code PENDING/APPROVED/REJECTED/WITHDRAWN}。
 * 申请在审批通过前<b>不产生任何考勤效果</b>；驳回后只能「新键重提」并关联 {@code originalId}，
 * 因此同一申请永远只有一条终态记录，{@code (tenant_id, user_id, request_key)} 幂等唯一。
 */
@TableName("foray_attendance_request")
@Data
@EqualsAndHashCode(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AttendanceRequestDO extends TenantBaseDO {

    /**
     * 编号
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 申请人用户编号（只取登录态，不接受入参）
     */
    private Long userId;

    /**
     * 申请类型：LEAVE 请假 / CORRECTION 补卡
     */
    private String type;

    /**
     * 客户端幂等键（同一用户下唯一；重提必须换新键）
     */
    private String requestKey;

    /**
     * 原申请编号（仅「驳回后重提」时填写；被关联的原单必须属于本人且已驳回）
     */
    private Long originalId;

    /**
     * 请假开始时间（LEAVE 必填）
     */
    private LocalDateTime startTime;

    /**
     * 请假结束时间（LEAVE 必填）
     */
    private LocalDateTime endTime;

    /**
     * 补卡关联的原打卡编号（CORRECTION 可选；有值时审批通过后作废原行并追加更正行）
     */
    private Long punchId;

    /**
     * 补卡目标打卡时刻（CORRECTION 必填）
     */
    private LocalDateTime punchTime;

    /**
     * 补卡打卡类型：1 签到 / 2 签退（CORRECTION 必填）
     */
    private Integer punchType;

    /**
     * 申请原因
     */
    private String reason;

    /**
     * 服务端解析出的审批人（直属负责人上溯结果；仅用于展示与兜底，实时处理人取 BPM 运行任务）
     */
    private Long approverId;

    /**
     * BPM 流程实例编号（提交事务内回填）
     */
    private String processInstanceId;

    /**
     * 状态：PENDING / APPROVED / REJECTED / WITHDRAWN
     */
    private String status;

    /**
     * 终态决策人（BPM 通过/驳回时的操作人；撤回时为申请人本人）
     */
    private Long decisionUserId;

    /**
     * 终态决策说明（驳回原因 / 撤回原因）
     */
    private String decisionReason;

}
