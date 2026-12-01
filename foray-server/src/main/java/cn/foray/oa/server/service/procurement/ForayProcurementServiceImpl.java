package cn.foray.oa.server.service.procurement;

import cn.foray.oa.module.core.group.ForayRoleEnum;
import cn.foray.oa.module.procurement.ForayProcurementAmount;
import cn.foray.oa.module.procurement.ForayProcurementCategoryEnum;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementApproveLogRespVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementApproveReqVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementInvoiceRespVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementPageReqVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementRespVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementSaveReqVO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementApproveLogDO;
import cn.foray.oa.server.framework.bpm.ForayProcessKeys;
import cn.iocoder.yudao.module.bpm.api.task.BpmProcessInstanceApi;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceCreateReqDTO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementDO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementFileDO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementGroupDO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementInvoiceDO;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementApproveLogMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementFileMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementGroupMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementInvoiceMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementMapper;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

import static cn.foray.oa.module.core.business.ForayDueRule.ZONE;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.NO_DATA_PERMISSION;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROCUREMENT_ALREADY_APPROVED;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROCUREMENT_AMOUNT_INVALID;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROCUREMENT_CATEGORY_INVALID;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROCUREMENT_CODE_DUPLICATE;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROCUREMENT_GROUP_REQUIRED;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROCUREMENT_LEADER_APPROVAL_FORBIDDEN;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROCUREMENT_NOT_EXISTS;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROCUREMENT_SEASON_INVALID;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROCUREMENT_APPROVE_RESULT_INVALID;

/**
 * Foray 采购单 Service 实现。
 *
 * <p>本类是采购口径的唯一落点，五件事必须在这里做对：
 * <ol>
 *   <li><b>取号</b>：{@code foray_proc_code_seq} 行锁自增，与业务插入同事务；撞唯一索引时
 *       抛 {@code PROCUREMENT_CODE_DUPLICATE} 而不是静默重试——静默重试会掩盖号段被外力改坏的事实；</li>
 *   <li><b>总价</b>：只用 {@link ForayProcurementAmount#total} 算，前端传的 totalPrice 一律不读；</li>
 *   <li><b>角色面</b>：{@code leader_approval} 只有审批角色能通过 {@link #approveProcurement} 改；
 *       通用保存端点不接受这个字段；</li>
 *   <li><b>组维度</b>：组员只能把采购单挂到自己所属的组；列表按可见组过滤；</li>
 *   <li><b>审计 P1-1</b>：附件引用与业务写入同一事务，删除采购单不删附件行（改逻辑删除），
 *       避免「业务已删、附件变孤儿」。</li>
 * </ol>
 */
@Slf4j
@Service
public class ForayProcurementServiceImpl implements ForayProcurementService {

    /**
     * 允许的赛季（与旧门户 PROC_SEASONS 一致）。
     */
    private static final Set<String> SEASONS = Set.of("2026赛季", "2027赛季", "2028赛季");

    @Resource
    private ForayProcurementMapper procurementMapper;

    @Resource
    private ForayProcurementGroupMapper groupMapper;

    /**
     * 采购附件关联表。
     *
     * <p>字段名不能叫 {@code fileMapper}：yudao infra 模块自己也有一个名叫 {@code fileMapper}
     * 的 bean（{@code cn.iocoder.yudao.module.infra.dal.mysql.file.FileMapper}），
     * {@code @Resource} 先按名称匹配，会撞上那个 JDK 动态代理并以
     * 「could not be injected because it is a JDK dynamic proxy」启动失败。
     * 改成 procurementFileMapper —— 名称唯一，同时 {@code @Resource} 仍按类型兜底。
     */
    @Resource
    private ForayProcurementFileMapper procurementFileMapper;

    @Resource
    private ForayProcurementApproveLogMapper approveLogMapper;

    @Resource
    private ForayProcurementInvoiceMapper invoiceMapper;

    @Resource
    private ForayProcurementCodeGenerator codeGenerator;

    @Resource
    private ForayDataScopeHelper dataScopeHelper;

    @Resource
    private ForayProcurementOrgResolver orgResolver;

    /**
     * 采购域数据权限闸门（与发票服务共用，避免两份判定分叉）。
     */
    @Resource
    private ForayProcurementAccessGuard accessGuard;

    /**
     * 审批日志的操作人姓名来源。
     *
     * <p>这里用 {@link AdminUserService} 而不是 {@code ForayProcurementOrgResolver#getUserNames}：
     * 后者走裸 SQL，是给迁移期脏数据兜底的；审批日志的操作人是系统内账号，走框架 API 更稳。
     * 查不到（账号被删 / 停用后清理）给 {@code null}，绝不因此让时间线整条失败。
     */
    @Resource
    private AdminUserService adminUserService;

    @Resource
    private BpmProcessInstanceApi processInstanceApi;

    // ==================== 写 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createProcurement(ForayProcurementSaveReqVO reqVO, Long userId) {
        dataScopeHelper.requireWritable(userId);
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        List<Long> deptIds = normalizeGroups(reqVO.getGroupDeptIds(), scope);
        validateCategoryAndSeason(reqVO.getCategory1(), reqVO.getSeason());

        ForayProcurementDO procurement = new ForayProcurementDO();
        applyEditableFields(procurement, reqVO);
        // 申请人默认是提交人：旧门户里这一栏就是「谁填的单」，
        // 留空会让列表整列显示 "—"，也没人能从审批人视角判断该找谁问细节。
        if (procurement.getPurchaserUserId() == null) {
            procurement.setPurchaserUserId(userId);
        }
        procurement.setCode(codeGenerator.nextCode(reqVO.getSeason(), reqVO.getCategory1()));
        procurement.setLeaderApproval(Boolean.FALSE);
        if (procurementMapper.selectByCode(procurement.getCode()) != null) {
            throw new ServiceException(PROCUREMENT_CODE_DUPLICATE);
        }
        procurementMapper.insert(procurement);
        replaceGroups(procurement.getId(), deptIds);
        return procurement.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateProcurement(ForayProcurementSaveReqVO reqVO, Long userId) {
        if (reqVO.getId() == null) {
            throw new ServiceException(PROCUREMENT_NOT_EXISTS);
        }
        ForayProcurementDO existing = validateExists(reqVO.getId());
        dataScopeHelper.requireWritable(userId);
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        requireProcurementWritable(existing.getId(), scope);
        List<Long> deptIds = normalizeGroups(reqVO.getGroupDeptIds(), scope);
        validateCategoryAndSeason(reqVO.getCategory1(), reqVO.getSeason());

        ForayProcurementDO update = new ForayProcurementDO();
        update.setId(existing.getId());
        applyEditableFields(update, reqVO);
        // 编号不随改单变化：换成新编号会让历史对账断链；赛季/分类改了也不换号
        update.setCode(null);
        // 组长批复只能走审批端点，通用保存绝不落这个字段
        update.setLeaderApproval(null);
        procurementMapper.updateById(update);
        replaceGroups(existing.getId(), deptIds);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteProcurement(Long id, Long userId) {
        ForayProcurementDO existing = validateExists(id);
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        // 删除只给站长 / 组长：维护员虽可见全部组但跨部门只读（plan §6.2），队员误删采购单会直接丢对账凭证
        ForayRoleEnum role = scope.getRole();
        if (orgResolver.canApprove(role) == false) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
        requireProcurementWritable(existing.getId(), scope);
        // 逻辑删除由 MyBatis-Plus 注入 deleted = 1；附件行一并逻辑删除，
        // 但 infra_file 里的物理文件不动——附件可能被别的单据共享，且审计要留痕
        procurementFileMapper.deleteByProcurementId(id);
        groupMapper.deleteByProcurementId(id);
        procurementMapper.deleteById(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void approveProcurement(Long id, ForayProcurementApproveReqVO reqVO, Long userId) {
        ForayProcurementDO existing = validateExists(id);
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        if (!orgResolver.canApprove(scope.getRole())) {
            throw new ServiceException(PROCUREMENT_LEADER_APPROVAL_FORBIDDEN);
        }
        requireProcurementWritable(existing.getId(), scope);
        Integer result = reqVO.getResult();
        if (result == null || (result != 1 && result != 2)) {
            throw new ServiceException(PROCUREMENT_APPROVE_RESULT_INVALID);
        }
        if (result == 1 && Boolean.TRUE.equals(existing.getLeaderApproval())) {
            throw new ServiceException(PROCUREMENT_ALREADY_APPROVED);
        }
        // 走 Flowable：发起一条批复流程。
        // leader_approval 与审批流水都不在这里写 —— 统一由
        // ForayProcurementApproveStatusListener 在流程结束时回写，
        // 保证「审批列」与「流程终态」只有一个事实来源。
        Map<String, Object> variables = new LinkedHashMap<>();
        // 只用于渲染流程实例标题，让批复待办显示「采购批复：42 步进电机」
        variables.put(ForayProcessKeys.VAR_PROCUREMENT_NAME, existing.getName());
        // 同上：forayPassed 由 ForayBpmTaskActionListener 在待办办结时写入
        if (reqVO.getComment() != null) {
            variables.put(ForayProcessKeys.VAR_COMMENT, reqVO.getComment());
        }
        BpmProcessInstanceCreateReqDTO createReqDTO = new BpmProcessInstanceCreateReqDTO();
        createReqDTO.setProcessDefinitionKey(ForayProcessKeys.PROCUREMENT_APPROVE);
        // businessKey 用采购单主键：监听器靠它找回要回写的那一行（编号是 2026-DJ-0001 这种字符串，不用于定位）
        createReqDTO.setBusinessKey(String.valueOf(id));
        createReqDTO.setVariables(variables);
        processInstanceApi.createProcessInstance(userId, createReqDTO).checkError();
    }

    // ==================== 读 ====================

    @Override
    public ForayProcurementRespVO getProcurement(Long id, Long userId) {
        ForayProcurementDO procurement = validateExists(id);
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        requireProcurementReadable(procurement.getId(), scope);
        List<ForayProcurementRespVO> list = buildRespList(List.of(procurement), scope);
        return list.get(0);
    }

    @Override
    public PageResult<ForayProcurementRespVO> getProcurementPage(ForayProcurementPageReqVO reqVO, Long userId) {
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        if (scope.isAllGroups()) {
            reqVO.setVisibleDeptIds(null);
        } else {
            reqVO.setVisibleDeptIds(scope.getDeptFilter());
        }
        PageResult<ForayProcurementDO> page = procurementMapper.selectPage(reqVO);
        return new PageResult<>(buildRespList(page.getList(), scope), page.getTotal());
    }

    @Override
    public List<ForayProcurementApproveLogRespVO> getApproveLogs(Long id, Long userId) {
        ForayProcurementDO procurement = validateExists(id);
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        requireProcurementReadable(procurement.getId(), scope);
        List<ForayProcurementApproveLogDO> logs = approveLogMapper.selectListByProcurementId(id);
        Set<Long> operatorIds = new LinkedHashSet<>();
        for (ForayProcurementApproveLogDO log : logs) {
            if (log.getOperatorId() != null) {
                operatorIds.add(log.getOperatorId());
            }
        }
        Map<Long, String> operatorNames = loadOperatorNames(operatorIds);
        List<ForayProcurementApproveLogRespVO> list = new ArrayList<>(logs.size());
        for (ForayProcurementApproveLogDO log : logs) {
            ForayProcurementApproveLogRespVO vo = new ForayProcurementApproveLogRespVO();
            vo.setId(log.getId());
            vo.setProcurementId(log.getProcurementId());
            vo.setOperatorId(log.getOperatorId());
            // 姓名是展示增强：操作人账号被删或跨租户时查不到，这里保持 null，
            // 前端降级显示"审批人 #285"，不让整条时间线因为一个人查不到就报错
            vo.setOperatorName(log.getOperatorId() == null ? null : operatorNames.get(log.getOperatorId()));
            vo.setOperateTime(toMillis(log.getOperateTime()));
            vo.setResult(log.getResult());
            vo.setResultText(ForayProcurementApproveLogRespVO.resultText(log.getResult()));
            vo.setComment(log.getComment());
            vo.setProcessInstanceId(log.getProcessInstanceId());
            list.add(vo);
        }
        return list;
    }

    // ==================== 内部 ====================

    private ForayProcurementDO validateExists(Long id) {
        ForayProcurementDO procurement = id == null ? null : procurementMapper.selectById(id);
        if (procurement == null) {
            throw new ServiceException(PROCUREMENT_NOT_EXISTS);
        }
        return procurement;
    }

    private void validateCategoryAndSeason(String category1, String season) {
        if (season == null || !SEASONS.contains(season)) {
            throw new ServiceException(PROCUREMENT_SEASON_INVALID);
        }
        if (ForayProcurementCategoryEnum.of(category1) == null) {
            throw new ServiceException(PROCUREMENT_CATEGORY_INVALID);
        }
    }

    /**
     * 把保存参数里可编辑的列搬到 DO，并算好总价快照。
     *
     * <p>{@code code} / {@code leaderApproval} / {@code id} 不在这里设置，由调用方决定。
     */
    private void applyEditableFields(ForayProcurementDO target, ForayProcurementSaveReqVO reqVO) {
        target.setName(reqVO.getName());
        target.setPurchaseLink(reqVO.getPurchaseLink());
        target.setPurpose(reqVO.getPurpose());
        target.setPurchased(reqVO.getPurchased() != null && reqVO.getPurchased());
        target.setInvoiceDone(reqVO.getInvoiceDone() != null && reqVO.getInvoiceDone());
        target.setSeason(reqVO.getSeason());
        target.setCategory1(reqVO.getCategory1());
        target.setCategory2(reqVO.getCategory2());
        target.setPurchaseDate(reqVO.getPurchaseDate());
        target.setUnitPrice(reqVO.getUnitPrice());
        // 数量缺省 1：与建表 DEFAULT 1.00 同口径，避免「没填数量」被算成 0 导致总价归零
        target.setQuantity(reqVO.getQuantity() == null ? java.math.BigDecimal.ONE : reqVO.getQuantity());
        target.setPurchaserUserId(reqVO.getPurchaserUserId());
        try {
            target.setTotalPrice(ForayProcurementAmount.total(target.getUnitPrice(), target.getQuantity()));
        } catch (IllegalArgumentException ex) {
            throw new ServiceException(PROCUREMENT_AMOUNT_INVALID);
        }
    }

    /**
     * 规范化申请组：去重、去空、至少一个、必须都是本角色可写的组。
     */
    private List<Long> normalizeGroups(List<Long> requested, ForayDataScopeHelper.DataScope scope) {
        List<Long> deptIds = orgResolver.distinctIds(requested);
        if (deptIds.isEmpty()) {
            throw new ServiceException(PROCUREMENT_GROUP_REQUIRED);
        }
        if (scope.isAllGroups()) {
            return deptIds;
        }
        Set<Long> bad = orgResolver.notAllowed(deptIds, scope.getDeptIds());
        if (!bad.isEmpty()) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
        return deptIds;
    }

    private void replaceGroups(Long procurementId, List<Long> deptIds) {
        groupMapper.deleteByProcurementId(procurementId);
        for (Long deptId : deptIds) {
            ForayProcurementGroupDO group = new ForayProcurementGroupDO();
            group.setProcurementId(procurementId);
            group.setDeptId(deptId);
            groupMapper.insert(group);
        }
    }

    /**
     * 写权限：只有站长能跨组写（维护员虽可见全部组，但跨部门只读，见 plan §6.2）；其余角色
     * 采购单至少有一个申请组落在可见集合里才放行。
     */
    private void requireProcurementWritable(Long procurementId, ForayDataScopeHelper.DataScope scope) {
        accessGuard.requireWritable(procurementId, scope);
    }

    /**
     * 读权限：与写权限同口径（看得见就能读详情）。
     */
    private void requireProcurementReadable(Long procurementId, ForayDataScopeHelper.DataScope scope) {
        accessGuard.requireReadable(procurementId, scope);
    }

    private boolean hitVisibleGroup(Long procurementId, List<Long> visibleDeptIds) {
        return accessGuard.hitVisibleGroup(procurementId, visibleDeptIds);
    }

    /**
     * 时间字段出参口径：LocalDateTime 一律转毫秒时间戳（Asia/Shanghai），
     * 不做「有时给字符串、有时给时间戳」的双口径。
     */
    private static Long toMillis(LocalDateTime time) {
        return time == null ? null : time.atZone(ZONE).toInstant().toEpochMilli();
    }

    /**
     * 批量取操作人姓名。
     *
     * <p>两层兜底：
     * <ol>
     *   <li>关闭租户过滤再查：历史日志里的操作人可能属于别的 tenant_id，
     *       带租户条件会静默查空，时间线上就只剩一串编号；</li>
     *   <li>整段 try/catch：取姓名是展示增强，查询本身报错（表缺列、账号数据异常）
     *       只记 warn，不让审批时间线打不开。</li>
     * </ol>
     *
     * @param userIds 用户编号集合
     * @return 用户编号 → 姓名；查不到的人不出现在 map 里
     */
    private Map<Long, String> loadOperatorNames(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, AdminUserDO> users;
        try {
            users = withTenantIgnore(() -> adminUserService.getUserMap(userIds));
        } catch (RuntimeException ex) {
            log.warn("[loadOperatorNames] 审批日志操作人姓名查询失败，姓名降级为空：{}", userIds, ex);
            return Map.of();
        }
        if (users == null || users.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> result = new HashMap<>(users.size());
        users.forEach((id, user) -> {
            if (user == null) {
                return;
            }
            // 昵称是花名册里的中文名；老账号可能只有 username，兜底用账号名
            String name = user.getNickname() != null && !user.getNickname().isBlank()
                    ? user.getNickname() : user.getUsername();
            if (name != null && !name.isBlank()) {
                result.put(id, name);
            }
        });
        return result;
    }

    private <T> T withTenantIgnore(Supplier<T> action) {
        Boolean previous = TenantContextHolder.isIgnore();
        try {
            TenantContextHolder.setIgnore(true);
            return action.get();
        } finally {
            TenantContextHolder.setIgnore(Boolean.TRUE.equals(previous));
        }
    }

    /**
     * 批量装配 Response VO：组别、附件、采购人与组名一次查完，避免 N+1。
     */
    private List<ForayProcurementRespVO> buildRespList(List<ForayProcurementDO> rows,
                                                       ForayDataScopeHelper.DataScope scope) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<Long> procIds = new LinkedHashSet<>();
        Set<Long> userIds = new LinkedHashSet<>();
        for (ForayProcurementDO row : rows) {
            procIds.add(row.getId());
            if (row.getPurchaserUserId() != null) {
                userIds.add(row.getPurchaserUserId());
            }
        }
        List<ForayProcurementGroupDO> groups = groupMapper.selectListByProcurementIds(procIds);
        List<ForayProcurementFileDO> files = procurementFileMapper.selectListByProcurementIds(procIds);
        List<ForayProcurementInvoiceDO> invoiceRows = invoiceMapper.selectListByProcurementIds(procIds);
        // 三态展示：审批位 + 最近一条日志结论（与列表筛选同一份推导规则）
        Map<Long, Integer> latestApproveResults = latestApproveResults(procIds);
        Set<Long> deptIds = new LinkedHashSet<>();
        for (ForayProcurementGroupDO group : groups) {
            deptIds.add(group.getDeptId());
        }
        Map<Long, String> deptNames = orgResolver.getDeptNames(deptIds);
        Map<Long, String> userNames = orgResolver.getUserNames(userIds);
        boolean canApprove = orgResolver.canApprove(scope.getRole());

        List<ForayProcurementRespVO> result = new ArrayList<>(rows.size());
        for (ForayProcurementDO row : rows) {
            ForayProcurementRespVO vo = BeanUtils.toBean(row, ForayProcurementRespVO.class);
            List<Long> rowDepts = new ArrayList<>();
            List<String> rowDeptNames = new ArrayList<>();
            for (ForayProcurementGroupDO group : groups) {
                if (Objects.equals(group.getProcurementId(), row.getId())) {
                    rowDepts.add(group.getDeptId());
                    String name = deptNames.get(group.getDeptId());
                    if (name != null) {
                        rowDeptNames.add(name);
                    }
                }
            }
            vo.setGroupDeptIds(rowDepts);
            vo.setGroupNames(rowDeptNames);
            List<Long> attachments = new ArrayList<>();
            List<Long> invoices = new ArrayList<>();
            for (ForayProcurementFileDO file : files) {
                if (!Objects.equals(file.getProcurementId(), row.getId()) || file.getFileId() == null) {
                    continue;
                }
                if (Objects.equals(file.getKind(), 2)) {
                    invoices.add(file.getFileId());
                } else {
                    attachments.add(file.getFileId());
                }
            }
            vo.setAttachmentFileIds(attachments);
            vo.setInvoiceFileIds(invoices);
            List<ForayProcurementInvoiceRespVO> invoiceVOs = new ArrayList<>();
            for (ForayProcurementInvoiceDO invoice : invoiceRows) {
                if (Objects.equals(invoice.getProcurementId(), row.getId())) {
                    invoiceVOs.add(toInvoiceRespVO(invoice));
                }
            }
            vo.setInvoices(invoiceVOs);
            int approvalStatus = ForayProcurementLeaderApprovalState.stateOf(
                    row.getLeaderApproval(), latestApproveResults.get(row.getId()));
            vo.setLeaderApprovalStatus(approvalStatus);
            vo.setApprovePending(approvalStatus == ForayProcurementPageReqVO.LEADER_APPROVAL_PENDING);
            if (row.getPurchaserUserId() != null) {
                vo.setPurchaserName(userNames.get(row.getPurchaserUserId()));
            }
            vo.setCanApprove(canApprove);
            result.add(vo);
        }
        return result;
    }

    /**
     * 每个采购单「最近一条审批日志」的结论。
     *
     * <p>取的是按 {@code operate_time desc, id desc} 排好序的第一条——
     * 与审批时间线接口的排序一致，避免「时间线第一行是通过、列表角标却显示退回」。
     *
     * @param procIds 采购单编号集合
     * @return 采购单编号 → 最近一条日志的结论
     */
    private Map<Long, Integer> latestApproveResults(Collection<Long> procIds) {
        Map<Long, Integer> result = new HashMap<>();
        for (ForayProcurementApproveLogDO log : approveLogMapper.selectListByProcurementIds(procIds)) {
            // 已排序（新的在前），先到的那条就是最近的；putIfAbsent 保证不会被旧日志覆盖
            result.putIfAbsent(log.getProcurementId(), log.getResult());
        }
        return result;
    }

    /**
     * 发票 DO → RespVO：{@code issuedDate} 保持 LocalDate（框架出参是 [年,月,日]），
     * {@code createTime} 转毫秒时间戳。
     */
    private static ForayProcurementInvoiceRespVO toInvoiceRespVO(ForayProcurementInvoiceDO invoice) {
        ForayProcurementInvoiceRespVO vo = BeanUtils.toBean(invoice, ForayProcurementInvoiceRespVO.class);
        vo.setCreateTime(toMillis(invoice.getCreateTime()));
        return vo;
    }

}
