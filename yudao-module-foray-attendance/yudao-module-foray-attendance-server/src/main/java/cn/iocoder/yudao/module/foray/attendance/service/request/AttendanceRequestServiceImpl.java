package cn.iocoder.yudao.module.foray.attendance.service.request;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.enums.task.BpmProcessInstanceStatusEnum;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.request.AttendanceRequestHistoryVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.request.AttendanceRequestPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.request.AttendanceRequestRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.request.AttendanceSubmitVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.AttendanceRequestDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceLeaveDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.AttendanceRequestMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceLeaveMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendancePunchMapper;
import cn.iocoder.yudao.module.foray.attendance.enums.AttendanceRequestBpmConstants;
import cn.iocoder.yudao.module.foray.attendance.enums.AttendanceRequestStatusEnum;
import cn.iocoder.yudao.module.foray.attendance.enums.AttendanceRequestTypeEnum;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendanceLeaveKindEnum;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendancePunchSourceEnum;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendancePunchStatusEnum;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendancePunchTypeEnum;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceChangeRecalcService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.PUNCH_NOT_EXISTS;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_CORRECTION_FIELD_REQUIRED;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_LEAVE_EXISTS_AT_APPROVAL;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_LEAVE_OVERLAP;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_LEAVE_TIME_INVALID;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_LEAVE_TIME_REQUIRED;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_LOGIN_REQUIRED;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_NOT_EXISTS;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_NOT_OWNER;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_NOT_WITHDRAWABLE;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_ORIGINAL_ALREADY_RESUBMITTED;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_ORIGINAL_INVALID;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_PUNCH_DUPLICATED;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_PUNCH_EXISTS_AT_APPROVAL;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_PUNCH_NOT_CORRECTABLE;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_PUNCH_NOT_OWNER;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_TYPE_INVALID;

/**
 * 假勤申请服务实现（OA-11a 契约 §4）。
 *
 * <p>关键不变量：
 * <ul>
 *   <li>身份只取登录态；本人申请分页/详情/撤回都校验 owner，猜 id 无效；</li>
 *   <li>审批人只由 {@link AttendanceRequestBpmGateway#resolveApprover(Long)} 服务端上溯解析，禁止自审、代批、转派、加签；</li>
 *   <li>提交不产生考勤效果；仅 BPM 终态回调 APPROVE 才落请假 / 补卡事实并触发受影响周重算；</li>
 *   <li>状态迁移一律条件更新（WHERE status='PENDING' AND process_instance_id=?），重复/并发/过期回调自然 0 行；</li>
 *   <li>同一 requestKey 幂等；驳回后修改重提用新键 + originalId 关联原单（原单必须本人且 REJECTED）。</li>
 * </ul>
 */
@Service
@Slf4j
public class AttendanceRequestServiceImpl implements AttendanceRequestService {

    /**
     * 请假申请最大跨度（天，与既有请假登记上限一致）。
     */
    private static final int MAX_LEAVE_SPAN_DAYS = 366;

    /**
     * 单组织部署的租户兜底值（与既有考勤表 tenant_id DEFAULT 0 一致）。
     */
    private static final long DEFAULT_TENANT_ID = 0L;

    @Resource
    private AttendanceRequestMapper requestMapper;
    @Resource
    private ForayAttendancePunchMapper punchMapper;
    @Resource
    private ForayAttendanceLeaveMapper leaveMapper;
    @Resource
    private AttendanceRequestBpmGateway bpmGateway;
    @Resource
    private ForayAttendanceChangeRecalcService changeRecalcService;

    // ==================== 提交 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long submit(AttendanceSubmitVO vo) {
        Long userId = requireLoginUserId();
        AttendanceRequestTypeEnum type = parseType(vo.getType());
        validateSubmitFields(vo, type);

        // 同一用户的「提交 / 撤回」先在数据库层排队，避免并发提交两个重叠请假的竞态窗口
        requestMapper.lockOwner(currentTenantId(), userId);

        // 幂等重放：同一 requestKey 永远只返回同一申请（无论该申请现在是什么状态）
        AttendanceRequestDO existing = requestMapper.selectByUserIdAndRequestKey(userId, vo.getRequestKey());
        if (existing != null) {
            log.info("[submit][用户({}) 请求号({}) 命中幂等，返回已有申请({})]",
                    userId, vo.getRequestKey(), existing.getId());
            return existing.getId();
        }

        validateOriginal(vo, userId, type);
        validateNoOverlapOrDuplicate(vo, userId, type);

        // 审批人只由服务端解析（直属负责人上溯、排除本人、停用跳过、防环）；无人可用直接拒绝
        Long approverId = bpmGateway.resolveApprover(userId);

        AttendanceRequestDO request = AttendanceRequestDO.builder()
                .userId(userId)
                .type(type.getType())
                .requestKey(vo.getRequestKey())
                .originalId(vo.getOriginalId())
                // 另一类型的字段不落库：避免历史详情里出现「请假带着补卡时间」这类脏数据
                .startTime(type == AttendanceRequestTypeEnum.LEAVE ? vo.getStartTime() : null)
                .endTime(type == AttendanceRequestTypeEnum.LEAVE ? vo.getEndTime() : null)
                .punchId(type == AttendanceRequestTypeEnum.CORRECTION ? vo.getPunchId() : null)
                .punchTime(type == AttendanceRequestTypeEnum.CORRECTION ? vo.getPunchTime() : null)
                .punchType(type == AttendanceRequestTypeEnum.CORRECTION ? vo.getPunchType() : null)
                .reason(vo.getReason())
                .status(AttendanceRequestStatusEnum.PENDING.getStatus())
                .approverId(approverId)
                .build();
        try {
            requestMapper.insert(request);
        } catch (DuplicateKeyException ex) {
            // 唯一键竞态回落：另一个并发请求赢家已落库，返回它的编号（同一 requestKey 即同一申请）
            AttendanceRequestDO winner = requestMapper.selectByUserIdAndRequestKey(userId, vo.getRequestKey());
            if (winner == null) {
                throw ex;
            }
            log.warn("[submit][用户({}) 请求号({}) 并发撞唯一键，回落至已有申请({})]",
                    userId, vo.getRequestKey(), winner.getId());
            return winner.getId();
        }

        // 必须在同一事务内发起 BPM：失败抛 ServiceException 让本地申请一起回滚，不留审批中的孤儿
        String processInstanceId = bpmGateway.startProcess(request, approverId);
        requestMapper.updateProcessInstanceId(request.getId(), processInstanceId);
        request.setProcessInstanceId(processInstanceId);
        log.info("[submit][用户({}) 提交{}申请({})：审批人({})，流程({})]",
                userId, type.getName(), request.getId(), approverId, processInstanceId);
        return request.getId();
    }

    private AttendanceRequestTypeEnum parseType(String type) {
        try {
            return AttendanceRequestTypeEnum.fromType(type);
        } catch (IllegalArgumentException ex) {
            throw exception(REQUEST_TYPE_INVALID, type);
        }
    }

    private void validateSubmitFields(AttendanceSubmitVO vo, AttendanceRequestTypeEnum type) {
        if (type == AttendanceRequestTypeEnum.LEAVE) {
            if (vo.getStartTime() == null || vo.getEndTime() == null) {
                throw exception(REQUEST_LEAVE_TIME_REQUIRED);
            }
            if (!vo.getStartTime().isBefore(vo.getEndTime())
                    || ChronoUnit.DAYS.between(vo.getStartTime(), vo.getEndTime()) > MAX_LEAVE_SPAN_DAYS) {
                throw exception(REQUEST_LEAVE_TIME_INVALID, MAX_LEAVE_SPAN_DAYS);
            }
        } else if (vo.getPunchTime() == null || vo.getPunchType() == null) {
            throw exception(REQUEST_CORRECTION_FIELD_REQUIRED);
        }
    }

    private void validateOriginal(AttendanceSubmitVO vo, Long userId, AttendanceRequestTypeEnum type) {
        if (vo.getOriginalId() == null) {
            return;
        }
        AttendanceRequestDO original = requestMapper.selectById(vo.getOriginalId());
        if (original == null || !Objects.equals(original.getUserId(), userId)
                || !AttendanceRequestStatusEnum.REJECTED.getStatus().equals(original.getStatus())
                || !type.getType().equals(original.getType())) {
            throw exception(REQUEST_ORIGINAL_INVALID);
        }
        if (requestMapper.selectByOriginalId(vo.getOriginalId()) != null) {
            throw exception(REQUEST_ORIGINAL_ALREADY_RESUBMITTED);
        }
    }

    private void validateNoOverlapOrDuplicate(AttendanceSubmitVO vo, Long userId, AttendanceRequestTypeEnum type) {
        if (type == AttendanceRequestTypeEnum.LEAVE) {
            validateLeaveNoOverlap(userId, vo.getStartTime(), vo.getEndTime());
        } else {
            validateCorrectionNoDuplicate(userId, vo.getPunchId(), vo.getPunchTime(), vo.getPunchType());
        }
    }

    private void validateLeaveNoOverlap(Long userId, LocalDateTime startTime, LocalDateTime endTime) {
        // 已登记的请假（一天一行）：日期区间相交即重叠
        List<ForayAttendanceLeaveDO> leaves = leaveMapper.selectListByUserIdAndDateRange(
                userId, startTime.toLocalDate(), endTime.toLocalDate());
        if (leaves != null && !leaves.isEmpty()) {
            List<String> dates = new ArrayList<>(leaves.size());
            for (ForayAttendanceLeaveDO leave : leaves) {
                if (leave.getLeaveDate() != null) {
                    dates.add(leave.getLeaveDate().toString());
                }
            }
            throw exception(REQUEST_LEAVE_OVERLAP, String.join(",", dates));
        }
        // 审批中的请假申请：起止时间区间相交即重叠（阻止两个重叠申请同时在途）
        List<AttendanceRequestDO> pending = requestMapper.selectListByUserIdAndTypeAndStatus(
                userId, AttendanceRequestTypeEnum.LEAVE.getType(), AttendanceRequestStatusEnum.PENDING.getStatus());
        if (pending != null) {
            for (AttendanceRequestDO other : pending) {
                if (other.getStartTime() != null && other.getEndTime() != null
                        && startTime.isBefore(other.getEndTime()) && endTime.isAfter(other.getStartTime())) {
                    throw exception(REQUEST_LEAVE_OVERLAP, "审批中申请 #" + other.getId());
                }
            }
        }
    }

    private void validateCorrectionNoDuplicate(Long userId, Long punchId, LocalDateTime punchTime, Integer punchType) {
        if (punchId != null) {
            ForayAttendancePunchDO punch = punchMapper.selectById(punchId);
            if (punch == null) {
                throw exception(PUNCH_NOT_EXISTS);
            }
            if (!Objects.equals(punch.getUserId(), userId)) {
                throw exception(REQUEST_PUNCH_NOT_OWNER);
            }
            if (!ForayAttendancePunchStatusEnum.NORMAL.getStatus().equals(punch.getStatus())
                    || punch.getCorrectedFromId() != null) {
                throw exception(REQUEST_PUNCH_NOT_CORRECTABLE);
            }
        }
        // 同一时刻同类型已有生效打卡：再补一笔就会多出入账，直接拒绝（与审批生效时的检查一致）
        ForayAttendancePunchDO sameNormal = punchMapper.selectNormalByUserIdAndPunchTimeAndPunchType(
                userId, punchTime, punchType);
        if (sameNormal != null) {
            throw exception(REQUEST_PUNCH_DUPLICATED, punchTime + " " + punchTypeName(punchType));
        }
        // 审批中的补卡申请：目标时刻/类型相同，或关联同一原打卡，都视为重复在途
        List<AttendanceRequestDO> pending = requestMapper.selectListByUserIdAndTypeAndStatus(
                userId, AttendanceRequestTypeEnum.CORRECTION.getType(), AttendanceRequestStatusEnum.PENDING.getStatus());
        if (pending != null) {
            for (AttendanceRequestDO other : pending) {
                boolean sameTarget = punchTime.equals(other.getPunchTime())
                        && Objects.equals(punchType, other.getPunchType());
                boolean sameOriginal = punchId != null && punchId.equals(other.getPunchId());
                if (sameTarget || sameOriginal) {
                    throw exception(REQUEST_PUNCH_DUPLICATED, "审批中申请 #" + other.getId());
                }
            }
        }
    }

    // ==================== 本人查询 ====================

    @Override
    public PageResult<AttendanceRequestRespVO> getMyPage(AttendanceRequestPageReqVO reqVO) {
        Long userId = requireLoginUserId();
        PageResult<AttendanceRequestDO> page = requestMapper.selectPageByUserId(userId, reqVO);
        List<AttendanceRequestRespVO> list = new ArrayList<>();
        if (page.getList() != null) {
            for (AttendanceRequestDO request : page.getList()) {
                list.add(buildRespVO(request));
            }
        }
        return new PageResult<>(list, page.getTotal());
    }

    @Override
    public AttendanceRequestRespVO get(Long id) {
        Long userId = requireLoginUserId();
        AttendanceRequestDO request = validateRequestExists(id);
        // 猜 id 只能得到「不属于本人」，不泄露他人申请的状态/时间/原因；
        // 跨租户行（tenant_id 非 0 默认桶且与当前解析租户不一致）同样按不属于本人拒绝。
        // 注意：foray_attendance_request 的 tenant_id 默认 0（单组织表默认桶），0 视为未标记的
        // 默认可视桶，避免误伤本人旧数据；真正的租户隔离由非 0 值比较兜底。
        Long storedTenantId = request.getTenantId();
        boolean crossTenant = storedTenantId != null && storedTenantId != 0L
                && !Objects.equals(storedTenantId, currentTenantId());
        if (crossTenant || !Objects.equals(request.getUserId(), userId)) {
            throw exception(REQUEST_NOT_OWNER);
        }
        return buildRespVO(request);
    }

    private AttendanceRequestRespVO buildRespVO(AttendanceRequestDO request) {
        AttendanceRequestRespVO vo = new AttendanceRequestRespVO();
        vo.setId(request.getId());
        vo.setUserId(request.getUserId());
        vo.setType(request.getType());
        vo.setStatus(request.getStatus());
        vo.setOriginalId(request.getOriginalId());
        vo.setStartTime(request.getStartTime());
        vo.setEndTime(request.getEndTime());
        vo.setPunchId(request.getPunchId());
        vo.setPunchTime(request.getPunchTime());
        vo.setPunchType(request.getPunchType());
        vo.setReason(request.getReason());
        vo.setApproverId(request.getApproverId());
        vo.setProcessInstanceId(request.getProcessInstanceId());
        vo.setDecisionReason(request.getDecisionReason());
        vo.setCreateTime(request.getCreateTime());
        vo.setCurrentHandlerId(resolveCurrentHandlerId(request));
        vo.setHistory(buildHistory(request));
        return vo;
    }

    /**
     * 当前处理人：审批中优先取 BPM 运行任务的实时 assignee（管理员 handover 改派后立即可见），
     * BPM 不可得时 fail-soft 回退到申请记录上的 approverId；终态没有处理人。
     */
    private Long resolveCurrentHandlerId(AttendanceRequestDO request) {
        if (!AttendanceRequestStatusEnum.isPending(request.getStatus())) {
            return null;
        }
        List<Long> assignees = bpmGateway.getCurrentAssigneeUserIds(request.getProcessInstanceId());
        if (assignees != null && !assignees.isEmpty()) {
            return assignees.get(0);
        }
        return request.getApproverId();
    }

    /**
     * 申请历史：由申请自身的提交/终态字段构造（不维护独立历史表）——
     * 提交步骤记 PENDING（操作人=申请人，时间=创建时间），终态步骤记最终状态（时间=更新时间）。
     */
    private List<AttendanceRequestHistoryVO> buildHistory(AttendanceRequestDO request) {
        List<AttendanceRequestHistoryVO> history = new ArrayList<>(2);
        history.add(new AttendanceRequestHistoryVO(AttendanceRequestStatusEnum.PENDING.getStatus(),
                request.getUserId(), request.getCreateTime(), null));
        if (!AttendanceRequestStatusEnum.isPending(request.getStatus())) {
            Long decisionUserId = request.getDecisionUserId() != null
                    ? request.getDecisionUserId() : request.getApproverId();
            history.add(new AttendanceRequestHistoryVO(request.getStatus(), decisionUserId,
                    request.getUpdateTime(), request.getDecisionReason()));
        }
        return history;
    }

    // ==================== 撤回 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void withdraw(Long id) {
        Long userId = requireLoginUserId();
        AttendanceRequestDO request = validateRequestExists(id);
        if (!Objects.equals(request.getUserId(), userId)) {
            throw exception(REQUEST_NOT_OWNER);
        }
        if (!AttendanceRequestStatusEnum.isPending(request.getStatus())) {
            throw exception(REQUEST_NOT_WITHDRAWABLE);
        }
        // 与提交共用用户级互斥锁；拿锁后重读，避免与并发提交/重提错位
        requestMapper.lockOwner(currentTenantId(), userId);
        request = validateRequestExists(id);
        if (!Objects.equals(request.getUserId(), userId)) {
            throw exception(REQUEST_NOT_OWNER);
        }
        if (!AttendanceRequestStatusEnum.isPending(request.getStatus())) {
            throw exception(REQUEST_NOT_WITHDRAWABLE);
        }
        // 先取消 BPM（失败抛异常，本地状态不落库）；BPM 取消完成事件同步到达时会由回调把申请迁到 WITHDRAWN
        bpmGateway.cancelProcess(request, AttendanceRequestBpmConstants.CANCEL_REASON_WITHDRAW);
        int updated = requestMapper.updateStatusIfPending(request.getId(), request.getProcessInstanceId(),
                AttendanceRequestStatusEnum.WITHDRAWN.getStatus(), userId,
                AttendanceRequestBpmConstants.CANCEL_REASON_WITHDRAW);
        if (updated == 0) {
            // 回调已抢先迁移（同一事务内可见）：确认确实是本人撤回的结果即可
            AttendanceRequestDO fresh = requestMapper.selectById(id);
            if (fresh != null && AttendanceRequestStatusEnum.WITHDRAWN.getStatus().equals(fresh.getStatus())) {
                return;
            }
            throw exception(REQUEST_NOT_WITHDRAWABLE);
        }
        log.info("[withdraw][用户({}) 撤回申请({})，流程({})]",
                userId, request.getId(), request.getProcessInstanceId());
    }

    // ==================== BPM 回调 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handleProcessStatus(String processInstanceId, String businessKey, Integer processStatus, String reason) {
        if (processInstanceId == null || !BpmProcessInstanceStatusEnum.isProcessEndStatus(processStatus)) {
            return; // 只处理终态（通过 / 驳回 / 取消）：RUNNING 等中间态不改变申请状态
        }
        AttendanceRequestDO request = requestMapper.selectByProcessInstanceId(processInstanceId);
        if (request == null) {
            log.warn("[handleProcessStatus][流程({}) 未找到对应假勤申请，忽略]", processInstanceId);
            return;
        }
        if (businessKey != null && !businessKey.isEmpty()
                && !businessKey.equals(String.valueOf(request.getId()))) {
            log.warn("[handleProcessStatus][流程({}) 业务键({}) 与申请({}) 不一致，忽略]",
                    processInstanceId, businessKey, request.getId());
            return;
        }
        if (BpmProcessInstanceStatusEnum.APPROVE.getStatus().equals(processStatus)) {
            handleApprove(request);
        } else if (BpmProcessInstanceStatusEnum.REJECT.getStatus().equals(processStatus)) {
            handleReject(request, reason);
        } else {
            handleCancel(request, reason);
        }
    }

    private void handleApprove(AttendanceRequestDO request) {
        // 条件迁移：只有仍为 PENDING 且流程实例号匹配才生效；0 行 = 重复/过期回调，直接忽略（幂等）
        int updated = requestMapper.updateStatusIfPending(request.getId(), request.getProcessInstanceId(),
                AttendanceRequestStatusEnum.APPROVED.getStatus(), request.getApproverId(), null);
        if (updated == 0) {
            log.info("[handleApprove][申请({}) 已非审批中或流程实例不匹配，忽略重复/过期回调]", request.getId());
            return;
        }
        // 审批通过才生效：写入请假行 / 更正打卡行，并登记受影响周重算（afterCommit）
        applyApprovedEffect(request);
        log.info("[handleApprove][申请({}) 审批通过并已生效（类型={}）]", request.getId(), request.getType());
    }

    private void handleReject(AttendanceRequestDO request, String reason) {
        int updated = requestMapper.updateStatusIfPending(request.getId(), request.getProcessInstanceId(),
                AttendanceRequestStatusEnum.REJECTED.getStatus(), request.getApproverId(), reason);
        if (updated == 0) {
            log.info("[handleReject][申请({}) 已非审批中或流程实例不匹配，忽略重复/过期回调]", request.getId());
            return;
        }
        // 驳回不产生任何考勤效果；只能由申请人用新键重提并关联原单
        log.info("[handleReject][申请({}) 已驳回：{}]", request.getId(), reason);
    }

    private void handleCancel(AttendanceRequestDO request, String reason) {
        String cancelReason = reason != null && !reason.isEmpty()
                ? reason : AttendanceRequestBpmConstants.CANCEL_REASON_WITHDRAW;
        // 撤回只允许申请人本人发起，本地状态先到 WITHDRAWN 时这里自然 0 行
        int updated = requestMapper.updateStatusIfPending(request.getId(), request.getProcessInstanceId(),
                AttendanceRequestStatusEnum.WITHDRAWN.getStatus(), request.getUserId(), cancelReason);
        if (updated == 0) {
            log.info("[handleCancel][申请({}) 已非审批中，忽略取消事件]", request.getId());
            return;
        }
        log.info("[handleCancel][申请({}) 流程取消 → 已撤回：{}]", request.getId(), cancelReason);
    }

    // ==================== 审批通过后的业务生效 ====================

    private void applyApprovedEffect(AttendanceRequestDO request) {
        if (AttendanceRequestTypeEnum.LEAVE.getType().equals(request.getType())) {
            applyLeaveApproved(request);
        } else if (AttendanceRequestTypeEnum.CORRECTION.getType().equals(request.getType())) {
            applyCorrectionApproved(request);
        }
    }

    /**
     * 请假生效：起止日期（含首尾）展开为一天一行写入 {@code foray_attendance_leave}。
     *
     * <p>审批通过时复核日期占用：审批期间别人（或另一条已通过的申请）可能已占用了同一天，
     * 此时抛异常让 BPM 审批与本地状态一起回滚，申请保持 PENDING，不会出现重复请假入账。
     */
    private void applyLeaveApproved(AttendanceRequestDO request) {
        LocalDate startDate = request.getStartTime().toLocalDate();
        LocalDate endDate = request.getEndTime().toLocalDate();
        List<LocalDate> dates = new ArrayList<>();
        List<String> occupied = new ArrayList<>();
        for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
            dates.add(date);
            if (leaveMapper.selectByUserIdAndLeaveDate(request.getUserId(), date) != null) {
                occupied.add(date.toString());
            }
        }
        if (!occupied.isEmpty()) {
            throw exception(REQUEST_LEAVE_EXISTS_AT_APPROVAL, String.join(",", occupied));
        }
        for (LocalDate date : dates) {
            ForayAttendanceLeaveDO leave = ForayAttendanceLeaveDO.builder()
                    .userId(request.getUserId())
                    .leaveDate(date)
                    // 申请类型只有请假大类，不细分事假/病假：落「其他」并保留申请原因，展示与结算都不受影响
                    .leaveKind(ForayAttendanceLeaveKindEnum.OTHER.getKind())
                    .reason(request.getReason())
                    .build();
            try {
                leaveMapper.insert(leave);
            } catch (DuplicateKeyException ex) {
                // 并发审批竞态兜底：唯一键 (tenant_id,user_id,leave_date) 命中，同样回滚审批
                throw exception(REQUEST_LEAVE_EXISTS_AT_APPROVAL, date.toString());
            }
        }
        recalcUserWeeks(request.getUserId(), dates);
    }

    /**
     * 补卡生效：写入一条补卡打卡行（source=CORRECTION）。
     *
     * <p>关联了原打卡时：原行只改 status=VOIDED（不删不改时间，历史可追溯），新行 {@code correctedFromId} 指向原行、
     * {@code correctionNote} 记录申请原因——变更前后与原因都留痕，与既有管理员更正同一审计口径。
     */
    private void applyCorrectionApproved(AttendanceRequestDO request) {
        LocalDateTime punchTime = request.getPunchTime();
        Integer punchType = request.getPunchType();
        ForayAttendancePunchDO sameNormal = punchMapper.selectNormalByUserIdAndPunchTimeAndPunchType(
                request.getUserId(), punchTime, punchType);
        if (sameNormal != null) {
            throw exception(REQUEST_PUNCH_EXISTS_AT_APPROVAL, punchTime + " " + punchTypeName(punchType));
        }
        ForayAttendancePunchDO original = null;
        if (request.getPunchId() != null) {
            original = punchMapper.selectById(request.getPunchId());
            // 审批期间原打卡可能已被作废/已被另一条更正占用：不能重复更正，审批回滚
            if (original == null || !Objects.equals(original.getUserId(), request.getUserId())
                    || !ForayAttendancePunchStatusEnum.NORMAL.getStatus().equals(original.getStatus())
                    || original.getCorrectedFromId() != null) {
                throw exception(REQUEST_PUNCH_NOT_CORRECTABLE);
            }
        }
        ForayAttendancePunchDO replacement = ForayAttendancePunchDO.builder()
                .userId(request.getUserId())
                .punchTime(punchTime)
                .punchType(punchType)
                .source(ForayAttendancePunchSourceEnum.CORRECTION.getSource())
                .deviceId(original != null ? original.getDeviceId() : null)
                .clientRequestId("request-" + request.getId())
                .correctedFromId(original != null ? original.getId() : null)
                .correctionNote(request.getReason())
                .status(ForayAttendancePunchStatusEnum.NORMAL.getStatus())
                .build();
        try {
            punchMapper.insert(replacement);
        } catch (DuplicateKeyException ex) {
            throw exception(REQUEST_PUNCH_EXISTS_AT_APPROVAL, punchTime + " " + punchTypeName(punchType));
        }
        List<LocalDate> affectedDates = new ArrayList<>(2);
        affectedDates.add(punchTime.toLocalDate());
        if (original != null) {
            ForayAttendancePunchDO voidUpdate = new ForayAttendancePunchDO();
            voidUpdate.setId(original.getId());
            voidUpdate.setStatus(ForayAttendancePunchStatusEnum.VOIDED.getStatus());
            punchMapper.updateById(voidUpdate);
            affectedDates.add(original.getPunchTime().toLocalDate());
        }
        recalcUserWeeks(request.getUserId(), affectedDates);
    }

    private void recalcUserWeeks(Long userId, List<LocalDate> sourceDates) {
        if (changeRecalcService != null) {
            changeRecalcService.recalcForUserWeeks(userId, sourceDates);
        }
    }

    private String punchTypeName(Integer punchType) {
        try {
            return ForayAttendancePunchTypeEnum.valueOf(punchType).getName();
        } catch (IllegalArgumentException ex) {
            return String.valueOf(punchType);
        }
    }

    // ==================== 公共校验 ====================

    private Long requireLoginUserId() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        if (userId == null) {
            throw exception(REQUEST_LOGIN_REQUIRED);
        }
        return userId;
    }

    private AttendanceRequestDO validateRequestExists(Long id) {
        AttendanceRequestDO request = id == null ? null : requestMapper.selectById(id);
        if (request == null) {
            throw exception(REQUEST_NOT_EXISTS);
        }
        return request;
    }

    private Long currentTenantId() {
        Long tenantId = TenantContextHolder.getTenantId();
        return tenantId == null ? DEFAULT_TENANT_ID : tenantId;
    }

}
