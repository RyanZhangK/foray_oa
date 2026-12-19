package cn.iocoder.yudao.module.foray.procurement.service.application;

import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.datapermission.core.util.DataPermissionUtils;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bpm.api.task.BpmProcessInstanceApi;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceCreateReqDTO;
import cn.iocoder.yudao.module.bpm.enums.task.BpmProcessInstanceStatusEnum;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementBusinessStatusEnum;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementProcessConstants;
import cn.iocoder.yudao.module.system.api.dept.DeptApi;
import cn.iocoder.yudao.module.system.api.dept.dto.DeptRespDTO;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants.APPLICATION_CANCEL_BPM_ERROR;
import static cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants.APPLICATION_NO_DEPT_LEADER;
import static cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants.APPLICATION_SUBMIT_BPM_ERROR;

/**
 * 采购申请的审批流程网关：把「本地状态机」与「BPM 流程实例」粘合起来。
 *
 * 设计目标（BPM 双状态源一致性）：本地 businessStatus 是唯一事实来源，BPM 只管流程；
 * 两者通过三件事保持一致：
 * <ol>
 *   <li><b>防重复提交</b>：发起前先用条件 UPDATE 把 process_instance_id 从 NULL 占位成哨兵值
 *       {@link #PROCESS_INSTANCE_PLACEHOLDER}，只有占位成功的那个请求才能调 BPM；</li>
 *   <li><b>提交事务内完成</b>：BPM 调用失败则整个事务回滚，占位值一起回滚，用户可重试；</li>
 *   <li><b>回写幂等</b>：BPM 回调只能改「实例号匹配且仍在审批中」的记录，重放自然 0 行更新。</li>
 * </ol>
 *
 * @author foray
 */
@Component
@Slf4j
public class ProcurementBpmGateway {

    /**
     * 流程实例号占位值：提交中的短暂状态，绝不会出现在 BPM 侧
     */
    public static final String PROCESS_INSTANCE_PLACEHOLDER = "SUBMITTING";

    @Resource
    private BpmProcessInstanceApi bpmProcessInstanceApi;
    @Resource
    private DeptApi deptApi;
    @Resource
    private AdminUserApi adminUserApi;
    @Resource
    private ProcurementApplicationDbAccess applicationDbAccess;

    /**
     * 按「申请人部门负责人 → 上级部门负责人」的顺序找到审批人。
     *
     * @return 审批人用户编号；全部部门都没有负责人时返回 null（由 BPM 的空处理策略兜底）
     */
    public Long resolveDeptLeader(Long deptId, Long startUserId) {
        if (deptId == null) {
            return null;
        }
        DeptRespDTO dept = getDept(deptId);
        Long candidate = null;
        if (dept != null && dept.getLeaderUserId() != null && !dept.getLeaderUserId().equals(startUserId)) {
            candidate = dept.getLeaderUserId();
        }
        if (candidate == null && dept != null && dept.getParentId() != null && !dept.getParentId().equals(0L)) {
            DeptRespDTO parent = getDept(dept.getParentId());
            if (parent != null && parent.getLeaderUserId() != null && !parent.getLeaderUserId().equals(startUserId)) {
                candidate = parent.getLeaderUserId();
            }
        }
        return candidate;
    }

    /**
     * 发起 BPM 流程。
     *
     * 必须在调用方的事务内执行：任何异常向外抛，让本地占位一并回滚。
     *
     * @param application 采购申请（已持久化，processInstanceId 已被占位）
     * @param leaderUserId 审批人（部门负责人），可空
     * @return BPM 返回的流程实例编号
     */
    @Transactional(rollbackFor = Exception.class)
    public String startProcess(ProcurementApplicationDO application, Long leaderUserId) {
        // 审批人必须明确：不能依赖 BPM 的「空处理策略」，否则无负责人的部门会把申请晾在审批中。
        // 审批人由服务端基于已持久化的申请解析/校验，绝不信任客户端传入的任何审批人字段；
        // 解析结果写入流程变量 deptLeaderUserId，BPMN 的 EXPRESSION(60) 候选策略只消费该变量。
        Long startUserId = application.getStartUserId();
        Long effectiveLeader = leaderUserId;
        if (effectiveLeader != null && effectiveLeader.equals(startUserId)) {
            // 自审防护：已持久化的负责人可能因部门负责人变更而等于发起人本人，此时走部门→上级回退
            effectiveLeader = resolveDeptLeader(application.getDeptId(), startUserId);
        }
        if (effectiveLeader == null) {
            effectiveLeader = resolveDeptLeader(application.getDeptId(), startUserId);
        }
        if (effectiveLeader == null || effectiveLeader.equals(startUserId)) {
            log.error("[startProcess][申请({}) 找不到非本人部门负责人，拒绝发起]", application.getApplicationNo());
            throw exception(APPLICATION_NO_DEPT_LEADER, application.getApplicationNo());
        }
        // 负责人必须是存在且启用的用户；停用/删除用户后旧的负责人候选不能继续把流程指派成无人可审
        if (!isValidLeader(effectiveLeader)) {
            log.error("[startProcess][申请({}) 负责人({}) 不存在或已停用，拒绝发起]",
                    application.getApplicationNo(), effectiveLeader);
            throw exception(APPLICATION_NO_DEPT_LEADER, application.getApplicationNo());
        }
        // 必须是可变 Map：BpmProcessInstanceServiceImpl#createProcessInstance0 会往里
        // put START_USER_ID / 流程实例状态等系统变量，并调用 filterProcessInstanceFormVariable 做 remove；
        // 曾经用 ImmutableMap，导致发起审批时抛 UnsupportedOperationException（表现为「提交审批 500」）。
        Map<String, Object> variables = new HashMap<>(8);
        variables.put(ProcurementProcessConstants.VARIABLE_APPLICATION_NO, application.getApplicationNo());
        variables.put(ProcurementProcessConstants.VARIABLE_START_USER_ID, application.getStartUserId());
        variables.put(ProcurementProcessConstants.VARIABLE_TOTAL_AMOUNT, formatAmount(application.getTotalAmount()));
        variables.put(ProcurementProcessConstants.VARIABLE_DEPT_LEADER_USER_ID, effectiveLeader);
        BpmProcessInstanceCreateReqDTO reqDTO = new BpmProcessInstanceCreateReqDTO()
                .setProcessDefinitionKey(ProcurementProcessConstants.PROCESS_KEY)
                .setBusinessKey(application.getApplicationNo())
                .setVariables(variables);
        Long userId = application.getStartUserId();
        if (userId == null) {
            userId = SecurityFrameworkUtils.getLoginUserId();
        }
        CommonResult<String> result;
        try {
            result = bpmProcessInstanceApi.createProcessInstance(userId, reqDTO);
        } catch (Exception ex) {
            log.error("[startProcess][申请({}) 发起 BPM 失败]", application.getApplicationNo(), ex);
            throw exception(APPLICATION_SUBMIT_BPM_ERROR, application.getApplicationNo(), ex.getMessage());
        }
        if (result == null || result.isError() || result.getData() == null) {
            String msg = result == null ? "BPM 无响应" : result.getMsg();
            log.error("[startProcess][申请({}) 发起 BPM 失败：{}]", application.getApplicationNo(), msg);
            throw exception(APPLICATION_SUBMIT_BPM_ERROR, application.getApplicationNo(), msg);
        }
        return result.getData();
    }

    /**
     * 取消 BPM 流程（申请人撤销）。BPM 侧异常向上抛，本地状态不落库。
     */
    public void cancelProcess(ProcurementApplicationDO application, String reason) {
        String processInstanceId = application.getProcessInstanceId();
        if (processInstanceId == null || PROCESS_INSTANCE_PLACEHOLDER.equals(processInstanceId)) {
            return;
        }
        Long userId = application.getStartUserId() != null ? application.getStartUserId()
                : SecurityFrameworkUtils.getLoginUserId();
        try {
            CommonResult<Boolean> result = bpmProcessInstanceApi.cancelProcessInstanceByStartUser(userId,
                    processInstanceId, reason);
            if (result == null || result.isError()) {
                String msg = result == null ? "BPM 无响应" : result.getMsg();
                log.error("[cancelProcess][申请({}) 取消失败：{}]", application.getApplicationNo(), msg);
                throw exception(APPLICATION_CANCEL_BPM_ERROR, application.getApplicationNo(), msg);
            }
        } catch (ServiceException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("[cancelProcess][申请({}) 取消失败]", application.getApplicationNo(), ex);
            throw exception(APPLICATION_CANCEL_BPM_ERROR, application.getApplicationNo(), ex.getMessage());
        }
    }

    /**
     * BPM 流程状态 → 采购业务状态
     *
     * @return 目标业务状态；无法识别的流程状态返回 null（忽略该事件）
     */
    public static ProcurementBusinessStatusEnum mapStatus(Integer bpmStatus) {
        if (bpmStatus == null) {
            return null;
        }
        if (BpmProcessInstanceStatusEnum.RUNNING.getStatus().equals(bpmStatus)) {
            return ProcurementBusinessStatusEnum.APPROVING;
        }
        if (BpmProcessInstanceStatusEnum.APPROVE.getStatus().equals(bpmStatus)) {
            return ProcurementBusinessStatusEnum.APPROVED;
        }
        if (BpmProcessInstanceStatusEnum.REJECT.getStatus().equals(bpmStatus)) {
            return ProcurementBusinessStatusEnum.REJECTED;
        }
        if (BpmProcessInstanceStatusEnum.CANCEL.getStatus().equals(bpmStatus)) {
            return ProcurementBusinessStatusEnum.CANCELLED;
        }
        return null;
    }

    /**
     * 汇总金额以字符串进流程变量，避免 BigDecimal 在流程变量里被序列化成对象而无法在表达式里比较。
     */
    private static String formatAmount(BigDecimal amount) {
        return amount == null ? "0.00" : amount.toPlainString();
    }

    /**
     * 审批人解析专用部门查询。
     *
     * <p>申请人、部门编号均取自已持久化的采购申请记录（服务端可信字段），解析结果只用于写入流程变量，
     * 不向调用方返回部门数据；因此不应受当前登录用户的数据范围（data_scope）影响。若携带调用者行级权限，
     * SELF（仅本人，如无角色用户或 data_scope=5）在部门表上既非部门可见也非本人数据，条件退化为
     * WHERE null = null 而查不到任何部门，导致审批人解析失败。
     *
     * <p>这里只对本次内部部门查询使用 {@link DataPermissionUtils#executeIgnore} 关闭数据权限：
     * <ul>
     *   <li>租户上下文仍由 {@link TenantUtils#execute} 固定为当前租户，部门查询按租户过滤；</li>
     *   <li>登录身份（login-user 请求头）不变，沿用原有授权与 Feign RPC 调用身份；</li>
     *   <li>单体的本地 Feign 链路上 {@code DataPermissionRequestInterceptor} 会透传
     *       {@code data-permission-enable=false}，对端 {@code DataPermissionRpcWebFilter} 仅对
     *       {@code /rpc-api/**} 生效，故 {@code DeptApiImpl} 无需也不得全局放开。</li>
     * </ul>
     */
    private boolean isValidLeader(Long userId) {
        try {
            CommonResult<AdminUserRespDTO> result = DataPermissionUtils.executeIgnore(() ->
                    TenantUtils.execute(TenantContextHolder.getTenantId(), () -> adminUserApi.getUser(userId)));
            if (result == null || result.isError() || result.getData() == null) {
                return false;
            }
            // 只有明确启用（status=0）的负责人才有效；状态为空/未知同样视为无效（fail closed）
            return CommonStatusEnum.isEnable(result.getData().getStatus());
        } catch (Exception ex) {
            log.warn("[isValidLeader][用户({}) 查询失败，拒绝发起]", userId, ex);
            return false;
        }
    }

    private DeptRespDTO getDept(Long deptId) {
        try {
            CommonResult<DeptRespDTO> result = DataPermissionUtils.executeIgnore(() ->
                    TenantUtils.execute(TenantContextHolder.getTenantId(), () -> deptApi.getDept(deptId)));
            return result != null && !result.isError() ? result.getData() : null;
        } catch (Exception ex) {
            log.warn("[getDept][部门({}) 查询失败，审批人回退为空]", deptId, ex);
            return null;
        }
    }

}