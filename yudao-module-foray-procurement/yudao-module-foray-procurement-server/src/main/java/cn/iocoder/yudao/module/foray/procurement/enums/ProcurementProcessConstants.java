package cn.iocoder.yudao.module.foray.procurement.enums;

/**
 * 采购模块与 BPM 对接的常量。
 *
 * @author foray
 */
public interface ProcurementProcessConstants {

    /**
     * BPM 流程定义 Key：resources/bpm/foray_procurement.bpmn20.xml 里 &lt;process id&gt; 必须与之完全一致，
     * 否则 BpmProcessDefinitionService 会报 PROCESS_DEFINITION_KEY_NOT_MATCH。
     */
    String PROCESS_KEY = "foray_procurement";

    /**
     * 流程变量：申请编号（业务编号，同时作为 businessKey）
     */
    String VARIABLE_APPLICATION_NO = "applicationNo";
    /**
     * 流程变量：合计金额（字符串，避免 BigDecimal 在流程变量里被序列化成对象）
     */
    String VARIABLE_TOTAL_AMOUNT = "totalAmount";
    /**
     * 流程变量：申请人编号
     */
    String VARIABLE_START_USER_ID = "startUserId";
    /**
     * 流程变量：部门负责人用户编号（审批人；找不到时为 null，由 BPM 的空处理策略兜底）
     */
    String VARIABLE_DEPT_LEADER_USER_ID = "deptLeaderUserId";

}