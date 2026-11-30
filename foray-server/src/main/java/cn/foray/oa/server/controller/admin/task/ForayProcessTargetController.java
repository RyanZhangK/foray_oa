package cn.foray.oa.server.controller.admin.task;

import cn.foray.oa.server.controller.admin.task.vo.ForayProcessTargetRespVO;
import cn.foray.oa.server.framework.bpm.ForayProcessKeys;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 流程实例 → 业务对象定位。
 *
 * <p>为什么需要这个接口：yudao 的待办 VO（{@code BpmTaskRespVO}）只带流程实例 id，
 * **不带 businessKey**，所以前端拿到一条待办之后没法知道它对应哪一条事项或采购单，
 * 也就没法「点进去直接打开那一条」——只能看到标题里的名称。
 *
 * <p>为什么不改 yudao 的 VO：官方模块是只读参考，本工程不改它的源码。
 * 这里只做一件很窄的事：按流程实例 id 取出 businessKey，再按流程定义的 key
 * 告诉前端这个 businessKey 指的是「事项」还是「采购单」。
 *
 * <p>权限：{@code bpm:task:query}——能看待办的人才需要这个解析，
 * 具体那一条业务数据能不能看，仍由业务接口自己的数据权限决定（这里不复制一份判断）。
 */
@Tag(name = "管理后台 - Foray 流程业务定位")
@RestController
@RequestMapping("/foray/process")
@Validated
public class ForayProcessTargetController {

    @Resource
    private RuntimeService runtimeService;

    @Resource
    private HistoryService historyService;

    @GetMapping("/target")
    @Operation(summary = "按流程实例编号查业务对象", description = "运行中与已结束的实例都支持")
    @Parameter(name = "processInstanceId", description = "流程实例编号", required = true)
    @PreAuthorize("@ss.hasPermission('bpm:task:query')")
    public CommonResult<ForayProcessTargetRespVO> getTarget(
            @RequestParam("processInstanceId") String processInstanceId) {
        // 先在运行中实例里找，找不到再查历史 —— 已办完的实例只存在于 ACT_HI_PROCINST
        String processDefinitionKey;
        String businessKey;
        ProcessInstance running = runtimeService.createProcessInstanceQuery()
                .processInstanceId(processInstanceId).singleResult();
        if (running != null) {
            processDefinitionKey = running.getProcessDefinitionKey();
            businessKey = running.getBusinessKey();
        } else {
            HistoricProcessInstance historic = historyService.createHistoricProcessInstanceQuery()
                    .processInstanceId(processInstanceId).singleResult();
            if (historic == null) {
                throw exception(ForayProcessTargetErrorCodes.PROCESS_INSTANCE_NOT_FOUND);
            }
            processDefinitionKey = historic.getProcessDefinitionKey();
            businessKey = historic.getBusinessKey();
        }

        ForayProcessTargetRespVO respVO = new ForayProcessTargetRespVO();
        respVO.setProcessInstanceId(processInstanceId);
        respVO.setProcessDefinitionKey(processDefinitionKey);
        respVO.setBusinessKey(businessKey);
        respVO.setBizType(resolveBizType(processDefinitionKey));
        respVO.setBusinessId(parseId(businessKey));
        return success(respVO);
    }

    /**
     * 流程定义 key → 业务类型。
     *
     * <p>用常量比较而不是把 key 直接透给前端拼路径：新增流程时前端不必跟着改，
     * 不认识的流程返回 {@code unknown}，前端据此回落到「去列表页」。
     */
    private static String resolveBizType(String processDefinitionKey) {
        if (ForayProcessKeys.TASK_ACCEPT.equals(processDefinitionKey)) {
            return ForayProcessTargetRespVO.BIZ_TYPE_TASK;
        }
        if (ForayProcessKeys.PROCUREMENT_APPROVE.equals(processDefinitionKey)) {
            return ForayProcessTargetRespVO.BIZ_TYPE_PROCUREMENT;
        }
        return ForayProcessTargetRespVO.BIZ_TYPE_UNKNOWN;
    }

    /**
     * businessKey 是字符串（见 {@code ForayTaskServiceImpl#acceptTask} 里 {@code String.valueOf(id)}）。
     *
     * <p>解析失败返回 {@code null} 而不是抛错：历史数据的 businessKey 形态不一定规整，
     * 为一个跳转链接把整条待办打挂不值得。
     */
    private static Long parseId(String businessKey) {
        if (businessKey == null || businessKey.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(businessKey.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

}