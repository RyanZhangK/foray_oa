package cn.iocoder.yudao.module.foray.attendance.service.request;

import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.datapermission.core.util.DataPermissionUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bpm.api.task.BpmProcessInstanceApi;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceCreateReqDTO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.AttendanceRequestDO;
import cn.iocoder.yudao.module.system.api.dept.DeptApi;
import cn.iocoder.yudao.module.system.api.dept.dto.DeptRespDTO;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.attendance.enums.AttendanceRequestBpmConstants.CANCEL_REASON_WITHDRAW;
import static cn.iocoder.yudao.module.foray.attendance.enums.AttendanceRequestBpmConstants.PROCESS_KEY;
import static cn.iocoder.yudao.module.foray.attendance.enums.AttendanceRequestBpmConstants.VARIABLE_DEPT_LEADER_USER_ID;
import static cn.iocoder.yudao.module.foray.attendance.enums.AttendanceRequestBpmConstants.VARIABLE_REQUEST_ID;
import static cn.iocoder.yudao.module.foray.attendance.enums.AttendanceRequestBpmConstants.VARIABLE_START_USER_ID;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_CANCEL_BPM_ERROR;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_NO_LEADER;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_SUBMIT_BPM_ERROR;

/**
 * 假勤申请的审批流程网关：把「假勤申请状态机」与「BPM 流程实例」粘合起来。
 *
 * <p>与采购模块一致的双状态源约定：本地申请状态是事实来源，BPM 只管流程；
 * <ul>
 *   <li>审批人一律由服务端从申请人所在部门逐级上溯解析，<b>绝不接受入参指定审批人</b>；</li>
 *   <li>自审、负责人缺位、负责人停用都继续向父部门上溯；用 visited 集合防环，无人可用则明确拒绝并说明原因；</li>
 *   <li>流程变量 {@code deptLeaderUserId} 是 BPMN candidateStrategy=60 的唯一来源；businessKey=申请编号；</li>
 *   <li>BPM 调用失败向外抛 ServiceException，让调用方事务整体回滚（本地申请不残留审批中的孤儿）。</li>
 * </ul>
 */
@Component
@Slf4j
public class AttendanceRequestBpmGateway {

    /**
     * 部门树的根部门编号（parentId=0 表示没有上级）。
     */
    private static final long ROOT_DEPT_ID = 0L;

    /**
     * 部门上溯的最大层数：极端脏数据（如成环）也不会无限循环。
     */
    private static final int MAX_DEPT_UPSTREAM = 64;

    @Resource
    private BpmProcessInstanceApi bpmProcessInstanceApi;
    @Resource
    private DeptApi deptApi;
    @Resource
    private AdminUserApi adminUserApi;

    /**
     * 解析直属负责人单人审批人：本部门负责人 → 父部门负责人 → … 上溯。
     *
     * <p>跳过「本人」「账号停用/不存在」的负责人；部门链成环或到根仍无可用负责人时，
     * 抛 {@link cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants#REQUEST_NO_LEADER} 并带上原因，
     * 不允许把申请晾在审批中，也不允许依赖 BPM 的空处理策略。
     *
     * @param startUserId 申请人（登录态）
     * @return 审批人用户编号（非本人、已启用）
     */
    public Long resolveApprover(Long startUserId) {
        if (startUserId == null) {
            throw exception(REQUEST_NO_LEADER, "未识别到申请人");
        }
        AdminUserRespDTO user = getUser(startUserId);
        if (user == null || user.getDeptId() == null) {
            throw exception(REQUEST_NO_LEADER, "申请人不存在或未归属部门");
        }
        DeptRespDTO dept = getDept(user.getDeptId());
        if (dept == null) {
            throw exception(REQUEST_NO_LEADER, "申请人所在部门不存在");
        }
        Set<Long> visited = new HashSet<>();
        int steps = 0;
        while (dept != null && steps++ < MAX_DEPT_UPSTREAM) {
            if (!visited.add(dept.getId())) {
                log.warn("[resolveApprover][申请人({}) 部门链在部门({}) 成环，停止上溯]", startUserId, dept.getId());
                break;
            }
            Long leader = dept.getLeaderUserId();
            if (leader != null && !Objects.equals(leader, startUserId) && isValidLeader(leader)) {
                return leader;
            }
            Long parentId = dept.getParentId();
            if (parentId == null || parentId.equals(ROOT_DEPT_ID) || parentId.equals(dept.getId())
                    || visited.contains(parentId)) {
                break;
            }
            dept = getDept(parentId);
        }
        log.warn("[resolveApprover][申请人({}) 自部门({}) 上溯后未找到非本人且启用的负责人]", startUserId, user.getDeptId());
        throw exception(REQUEST_NO_LEADER, "所在部门及上级部门均没有非本人且在用的负责人");
    }

    /**
     * 发起 BPM 流程（必须在调用方事务内执行；失败向外抛，让本地申请一起回滚）。
     *
     * @param request  已持久化的假勤申请（id 即 businessKey）
     * @param approverId 服务端解析出的审批人（写入 deptLeaderUserId 变量）
     * @return BPM 返回的流程实例编号
     */
    public String startProcess(AttendanceRequestDO request, Long approverId) {
        if (approverId == null || Objects.equals(approverId, request.getUserId())) {
            throw exception(REQUEST_NO_LEADER, "审批人无效或为申请人本人");
        }
        // 必须是可变 Map：BPM 创建流程时会往里 put 系统变量并 remove 表单变量
        Map<String, Object> variables = new HashMap<>(8);
        variables.put(VARIABLE_REQUEST_ID, request.getId());
        variables.put(VARIABLE_START_USER_ID, request.getUserId());
        variables.put(VARIABLE_DEPT_LEADER_USER_ID, approverId);
        BpmProcessInstanceCreateReqDTO reqDTO = new BpmProcessInstanceCreateReqDTO()
                .setProcessDefinitionKey(PROCESS_KEY)
                .setBusinessKey(String.valueOf(request.getId()))
                .setVariables(variables);
        CommonResult<String> result;
        try {
            result = bpmProcessInstanceApi.createProcessInstance(request.getUserId(), reqDTO);
        } catch (Exception ex) {
            log.error("[startProcess][申请({}) 发起 BPM 失败]", request.getId(), ex);
            throw exception(REQUEST_SUBMIT_BPM_ERROR, ex.getMessage());
        }
        if (result == null || result.isError() || result.getData() == null) {
            String msg = result == null ? "BPM 无响应" : result.getMsg();
            log.error("[startProcess][申请({}) 发起 BPM 失败：{}]", request.getId(), msg);
            throw exception(REQUEST_SUBMIT_BPM_ERROR, msg);
        }
        return result.getData();
    }

    /**
     * 取消 BPM 流程（申请人撤回）。BPM 侧异常向外抛，本地状态不落库。
     */
    public void cancelProcess(AttendanceRequestDO request, String reason) {
        String processInstanceId = request.getProcessInstanceId();
        if (processInstanceId == null || processInstanceId.isEmpty()) {
            return;
        }
        try {
            CommonResult<Boolean> result = bpmProcessInstanceApi.cancelProcessInstanceByStartUser(
                    request.getUserId(), processInstanceId,
                    reason == null || reason.isEmpty() ? CANCEL_REASON_WITHDRAW : reason);
            if (result == null || result.isError()) {
                String msg = result == null ? "BPM 无响应" : result.getMsg();
                log.error("[cancelProcess][申请({}) 取消失败：{}]", request.getId(), msg);
                throw exception(REQUEST_CANCEL_BPM_ERROR, msg);
            }
        } catch (ServiceException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("[cancelProcess][申请({}) 取消失败]", request.getId(), ex);
            throw exception(REQUEST_CANCEL_BPM_ERROR, ex.getMessage());
        }
    }

    /**
     * 取当前运行任务的处理人（管理员 handover 改派后立即可见的新 assignee）。
     *
     * <p>fail-soft：BPM 查询失败/无结果返回空列表，由调用方回退到申请记录上的 approverId。
     */
    public List<Long> getCurrentAssigneeUserIds(String processInstanceId) {
        if (processInstanceId == null || processInstanceId.isEmpty()) {
            return List.of();
        }
        try {
            CommonResult<List<Long>> result = bpmProcessInstanceApi.getCurrentAssigneeUserIds(processInstanceId);
            if (result == null || result.isError() || result.getData() == null) {
                return List.of();
            }
            return result.getData();
        } catch (Exception ex) {
            log.warn("[getCurrentAssigneeUserIds][流程({}) 查询当前处理人失败，回退 approverId]", processInstanceId, ex);
            return List.of();
        }
    }

    /**
     * 审批人必须是存在且启用（status=0）的用户；停用/删除用户后旧候选不能继续把流程指派成无人可审。
     */
    private boolean isValidLeader(Long userId) {
        AdminUserRespDTO user = getUser(userId);
        return user != null && CommonStatusEnum.isEnable(user.getStatus());
    }

    /**
     * 审批人解析专用查询：部门与用户都是系统级数据，不能受当前登录用户行级数据权限（data_scope）影响；
     * 用 {@link DataPermissionUtils#executeIgnore} 关闭数据权限，租户上下文仍保持当前租户。
     */
    private AdminUserRespDTO getUser(Long userId) {
        try {
            CommonResult<AdminUserRespDTO> result = DataPermissionUtils.executeIgnore(() ->
                    TenantUtils.execute(TenantContextHolder.getTenantId(), () -> adminUserApi.getUser(userId)));
            return result != null && !result.isError() ? result.getData() : null;
        } catch (Exception ex) {
            log.warn("[getUser][用户({}) 查询失败，视为不可用]", userId, ex);
            return null;
        }
    }

    private DeptRespDTO getDept(Long deptId) {
        try {
            CommonResult<DeptRespDTO> result = DataPermissionUtils.executeIgnore(() ->
                    TenantUtils.execute(TenantContextHolder.getTenantId(), () -> deptApi.getDept(deptId)));
            return result != null && !result.isError() ? result.getData() : null;
        } catch (Exception ex) {
            log.warn("[getDept][部门({}) 查询失败，视为不可用]", deptId, ex);
            return null;
        }
    }

}
