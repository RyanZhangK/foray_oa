package cn.iocoder.yudao.module.foray.attendance.enums;

/**
 * 假勤申请与 BPM 对接的常量（与 API2 对齐的最终口径，2026-12-20）。
 */
public interface AttendanceRequestBpmConstants {

    /**
     * BPM 流程定义 Key：{@code resources/bpm/foray_attendance_request.bpmn20.xml} 的 {@code <process id>} 必须一致。
     */
    String PROCESS_KEY = "foray_attendance_request";

    /**
     * 唯一用户任务 Key（单人直属负责人审批，不做会签/加签）。
     */
    String TASK_DEPT_LEADER_APPROVE = "deptLeaderApprove";

    /**
     * 流程变量：申请编号（业务主键；同时作为 businessKey）
     */
    String VARIABLE_REQUEST_ID = "requestId";

    /**
     * 流程变量：发起人用户编号
     */
    String VARIABLE_START_USER_ID = "startUserId";

    /**
     * 流程变量：服务端解析出的审批人（直属负责人上溯结果），BPMN candidateStrategy=60 只消费该变量。
     */
    String VARIABLE_DEPT_LEADER_USER_ID = "deptLeaderUserId";

    /**
     * 申请人撤回时传给 BPM 的取消原因（BPM 要求非空）。
     */
    String CANCEL_REASON_WITHDRAW = "申请人撤回";

}
