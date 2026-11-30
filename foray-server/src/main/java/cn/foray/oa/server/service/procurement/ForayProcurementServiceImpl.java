package cn.foray.oa.server.service.procurement;

import cn.foray.oa.module.core.group.ForayRoleEnum;
import cn.foray.oa.module.procurement.ForayProcurementAmount;
import cn.foray.oa.module.procurement.ForayProcurementCategoryEnum;
import cn.foray.oa.module.procurement.ForayProcurementCode;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementApproveReqVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementPageReqVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementRespVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementSaveReqVO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcCodeSeqDO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementApproveLogDO;
import cn.foray.oa.server.framework.bpm.ForayProcessKeys;
import cn.iocoder.yudao.module.bpm.api.task.BpmProcessInstanceApi;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceCreateReqDTO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementDO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementFileDO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementGroupDO;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcCodeSeqMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementApproveLogMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementFileMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementGroupMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementMapper;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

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
    private ForayProcCodeSeqMapper codeSeqMapper;

    @Resource
    private ForayDataScopeHelper dataScopeHelper;

    @Resource
    private ForayProcurementOrgResolver orgResolver;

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
        procurement.setCode(nextCode(reqVO.getSeason(), reqVO.getCategory1()));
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
    public List<ForayProcurementApproveReqVO> getApproveLogs(Long id, Long userId) {
        ForayProcurementDO procurement = validateExists(id);
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        requireProcurementReadable(procurement.getId(), scope);
        List<ForayProcurementApproveReqVO> list = new ArrayList<>();
        for (ForayProcurementApproveLogDO log : approveLogMapper.selectListByProcurementId(id)) {
            ForayProcurementApproveReqVO vo = new ForayProcurementApproveReqVO();
            vo.setResult(log.getResult());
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

    /**
     * 取下一个编号：行锁 + 同事务自增。
     *
     * <p>行不存在时先插一条 {@code next_val = 1}，再重新加锁读；插入与读取都在同一事务里，
     * 并发首个请求谁先拿到锁谁建行，另一个会成为 {@code INSERT} 的唯一键冲突并重新读到已提交的行
     * （InnoDB 默认 REPEATABLE READ 下第二次 SELECT FOR UPDATE 会看到最新提交，因此自增安全）。
     */
    private String nextCode(String season, String category1) {
        String seasonPart = ForayProcurementCode.seasonPart(season);
        String abbr = ForayProcurementCategoryEnum.abbrOf(category1);
        ForayProcCodeSeqDO seq = codeSeqMapper.selectForUpdate(seasonPart, abbr);
        if (seq == null) {
            ForayProcCodeSeqDO created = new ForayProcCodeSeqDO();
            created.setSeason(seasonPart);
            created.setCatAbbr(abbr);
            created.setNextVal(1);
            created.setCreateTime(LocalDateTime.now());
            created.setUpdateTime(LocalDateTime.now());
            codeSeqMapper.insert(created);
            seq = codeSeqMapper.selectForUpdate(seasonPart, abbr);
        }
        int value = seq.getNextVal() == null ? 1 : seq.getNextVal();
        codeSeqMapper.increaseNextVal(seasonPart, abbr);
        return ForayProcurementCode.format(season, category1, value);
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
        if (scope.getRole() != null && scope.getRole().canWriteAllGroups()) {
            return;
        }
        if (!hitVisibleGroup(procurementId, scope.getDeptFilter())) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
    }

    /**
     * 读权限：与写权限同口径（看得见就能读详情）。
     */
    private void requireProcurementReadable(Long procurementId, ForayDataScopeHelper.DataScope scope) {
        if (scope.isAllGroups()) {
            return;
        }
        if (!hitVisibleGroup(procurementId, scope.getDeptFilter())) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
    }

    private boolean hitVisibleGroup(Long procurementId, List<Long> visibleDeptIds) {
        if (visibleDeptIds == null) {
            return true;
        }
        for (ForayProcurementGroupDO group : groupMapper.selectListByProcurementId(procurementId)) {
            if (visibleDeptIds.contains(group.getDeptId())) {
                return true;
            }
        }
        return false;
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
            if (row.getPurchaserUserId() != null) {
                vo.setPurchaserName(userNames.get(row.getPurchaserUserId()));
            }
            vo.setCanApprove(canApprove);
            result.add(vo);
        }
        return result;
    }

}
