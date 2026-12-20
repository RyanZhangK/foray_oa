package cn.iocoder.yudao.module.bpm.service.task;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.module.bpm.enums.task.BpmProcessInstanceStatusEnum;
import cn.iocoder.yudao.module.system.api.notify.ForayNotifyEventApi;
import cn.iocoder.yudao.module.system.api.notify.dto.ForayNotifyEventCreateReqDTO;
import cn.iocoder.yudao.module.system.api.tenant.ForayTenantResolver;
import cn.iocoder.yudao.module.system.enums.notify.NotifyMessageBusinessTypeEnum;
import cn.iocoder.yudao.module.system.enums.notify.NotifyMessageCategoryEnum;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;

import java.util.Objects;

/**
 * OA-18：把 foray 自有流程（foray_ 前缀）的任务与结果写入站内信事件箱
 *
 * <p>提醒只负责「送到」：待办是否已办、流程当前状态仍由 BPM 实时接口判断，已读不等于办结或公告确认。
 * 事件键带 taskId/实例 id，唯一键保证同一收件人在同一事件上只收到一条。
 */
public final class ForayBpmNotifySupport {

    /** 仅接管 foray 自有流程，避免改变通用 BPM 的其他流程行为 */
    public static final String FORAY_PROCESS_KEY_PREFIX = "foray_";

    private static final String TASK_EVENT_PREFIX = "bpm-task:";
    private static final String PROCESS_EVENT_PREFIX = "bpm-process:";

    private ForayBpmNotifySupport() {
    }

    public static boolean isForayProcess(String processDefinitionKey) {
        return processDefinitionKey != null && processDefinitionKey.startsWith(FORAY_PROCESS_KEY_PREFIX);
    }

    /**
     * 待办提醒：任务生成或处理人变化（转办/加签/交接）时，给当前处理人登记 TODO
     *
     * @param tenantId 任务/流程实例所属租户（Flowable 的 {@code tenantId}），会显式传给事件箱；
     *                 只有为空时才回退登录用户/上下文/单组织默认租户
     */
    public static void publishTaskTodo(ForayNotifyEventApi api, String processDefinitionKey, String processInstanceId,
                                       String taskId, String taskName, String processName, String assignee,
                                       String tenantId) {
        if (api == null || !isForayProcess(processDefinitionKey) || StrUtil.isEmpty(processInstanceId)
                || StrUtil.isEmpty(taskId)) {
            return;
        }
        Long assigneeUserId = parseUserId(assignee);
        if (assigneeUserId == null) {
            return;
        }
        String content = "待办：" + StrUtil.blankToDefault(taskName, "审批任务");
        if (StrUtil.isNotBlank(processName)) {
            content += "（" + processName + "）";
        }
        ForayNotifyEventCreateReqDTO reqDTO = new ForayNotifyEventCreateReqDTO();
        reqDTO.setEventKey(TASK_EVENT_PREFIX + taskId + ":assigned");
        reqDTO.setUserId(assigneeUserId);
        reqDTO.setCategory(NotifyMessageCategoryEnum.TODO.getCategory());
        reqDTO.setBusinessType(NotifyMessageBusinessTypeEnum.PROCESS_INSTANCE.getType());
        reqDTO.setBusinessId(processInstanceId);
        reqDTO.setContent(content);
        api.publishNotifyEvent(reqDTO, ForayTenantResolver.resolve(tenantId));
    }

    /**
     * 流程结果提醒：以审批通过 / 驳回结束时，给发起人登记 REMINDER（审批中不打扰）
     */
    public static void publishProcessResult(ForayNotifyEventApi api, ProcessInstance instance, Integer status,
                                            String reason) {
        if (api == null || instance == null || !isForayProcess(instance.getProcessDefinitionKey())) {
            return;
        }
        Long startUserId = parseUserId(instance.getStartUserId());
        if (startUserId == null) {
            return;
        }
        boolean approve = Objects.equals(status, BpmProcessInstanceStatusEnum.APPROVE.getStatus());
        boolean reject = Objects.equals(status, BpmProcessInstanceStatusEnum.REJECT.getStatus());
        if (!approve && !reject) {
            return;
        }
        String content = (approve ? "流程已通过：" : "流程已驳回：") + StrUtil.blankToDefault(instance.getName(), "流程");
        if (reject && StrUtil.isNotBlank(reason)) {
            content += "（" + StrUtil.maxLength(reason, 200) + "）";
        }
        ForayNotifyEventCreateReqDTO reqDTO = new ForayNotifyEventCreateReqDTO();
        reqDTO.setEventKey(PROCESS_EVENT_PREFIX + instance.getId() + (approve ? ":approved" : ":rejected"));
        reqDTO.setUserId(startUserId);
        reqDTO.setCategory(NotifyMessageCategoryEnum.REMINDER.getCategory());
        reqDTO.setBusinessType(NotifyMessageBusinessTypeEnum.PROCESS_INSTANCE.getType());
        reqDTO.setBusinessId(instance.getId());
        reqDTO.setContent(content);
        api.publishNotifyEvent(reqDTO, ForayTenantResolver.resolve(instance.getTenantId()));
    }

    /**
     * 从流程定义 id（key:version:deploymentId）解析流程 key
     */
    public static String processKeyOfDefinition(String processDefinitionId) {
        if (StrUtil.isEmpty(processDefinitionId)) {
            return null;
        }
        int index = processDefinitionId.indexOf(':');
        return index > 0 ? processDefinitionId.substring(0, index) : processDefinitionId;
    }

    private static Long parseUserId(String value) {
        if (StrUtil.isBlank(value)) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

}
