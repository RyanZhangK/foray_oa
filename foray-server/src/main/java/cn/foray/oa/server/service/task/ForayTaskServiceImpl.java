package cn.foray.oa.server.service.task;

import cn.foray.oa.module.core.business.ForayAcceptResultEnum;
import cn.foray.oa.module.core.business.ForayDueRule;
import cn.foray.oa.module.core.business.ForayPriorityEnum;
import cn.foray.oa.module.core.business.ForayProjectProgressCalculator;
import cn.foray.oa.module.core.business.ForayTaskStatusEnum;
import cn.foray.oa.module.core.business.ForayTimePrecisionEnum;
import cn.foray.oa.module.core.business.api.CoreBusinessApi;
import cn.foray.oa.module.core.business.dto.ForayProjectProgressRespDTO;
import cn.foray.oa.module.core.business.dto.ForayTaskDueRespDTO;
import cn.foray.oa.module.core.business.dto.ForayWorkbenchSummaryRespDTO;
import cn.foray.oa.server.controller.admin.core.vo.ForayTaskAcceptReqVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayTaskPageReqVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayTaskRespVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayTaskSaveReqVO;
import cn.foray.oa.server.dal.dataobject.project.ForayProjectDO;
import cn.foray.oa.server.dal.dataobject.task.ForayTaskAcceptLogDO;
import cn.foray.oa.server.framework.bpm.ForayProcessKeys;
import cn.iocoder.yudao.module.bpm.api.task.BpmProcessInstanceApi;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceCreateReqDTO;
import cn.foray.oa.server.dal.dataobject.task.ForayTaskCollabDO;
import cn.foray.oa.server.dal.dataobject.task.ForayTaskDO;
import cn.foray.oa.server.dal.dataobject.task.ForayTaskExtraProjectDO;
import cn.foray.oa.server.dal.dataobject.task.ForayTaskOwnerDO;
import cn.foray.oa.server.dal.mysql.project.ForayProjectCollabMapper;
import cn.foray.oa.server.dal.mysql.project.ForayProjectMapper;
import cn.foray.oa.server.dal.mysql.task.ForayTaskAcceptLogMapper;
import cn.foray.oa.server.dal.mysql.task.ForayTaskCollabMapper;
import cn.foray.oa.server.dal.mysql.task.ForayTaskExtraProjectMapper;
import cn.foray.oa.server.dal.mysql.task.ForayTaskMapper;
import cn.foray.oa.server.dal.mysql.task.ForayTaskOwnerMapper;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.system.dal.dataobject.dept.DeptDO;
import cn.iocoder.yudao.module.system.service.dept.DeptService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.foray.oa.server.enums.ForayErrorCodeConstants.NO_DATA_PERMISSION;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.TASK_ACCEPT_IN_PROGRESS;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.TASK_ACCEPT_RESULT_INVALID;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.TASK_ALREADY_ACCEPTED;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.TASK_BLOCKER_NOTE_REQUIRED;

import static cn.foray.oa.server.enums.ForayErrorCodeConstants.TASK_DUE_DATE_REQUIRED;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.TASK_DUE_PRECISION_INVALID;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROJECT_NOT_EXISTS;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.TASK_NOT_EXISTS;

/**
 * Foray 事项 Service 实现。
 *
 * <p>本类是「事项口径」的唯一落点，四件事必须在这里做对：
 * <ol>
 *   <li><b>执行状态与验收结果分离</b>：{@code exec_status} 记「干到哪」，{@code accept_result} 记「验收过没过」，
 *       {@code final_status} 是数据库生成列，代码里**只读不写**；</li>
 *   <li><b>截止精度</b>：纯日期只落 {@code due_date}，精确时刻只落 {@code due_time}，
 *       越界时抛 {@link cn.foray.oa.server.enums.ForayErrorCodeConstants#TASK_DUE_DATE_REQUIRED}；</li>
 *   <li><b>多项目关联</b>：{@code project_id} 只存第一个（展示用），全部关联写进
 *       {@code foray_task_extra_project}，这是项目完成率分母的来源；</li>
 *   <li><b>按组可见</b>：组员只能看/改本组主责或本组协作的事项，站长 / 维护员不受限。</li>
 * </ol>
 */
@Service
public class ForayTaskServiceImpl implements ForayTaskService {

    @Resource
    private ForayTaskMapper taskMapper;

    /**
     * 只用它查「有没有在跑的验收流程」。判据直接问引擎，不在业务表上加一列流程状态。
     */
    @Resource
    private org.flowable.engine.RuntimeService runtimeService;
    @Resource
    private ForayTaskCollabMapper taskCollabMapper;
    @Resource
    private ForayTaskOwnerMapper taskOwnerMapper;
    @Resource
    private ForayTaskExtraProjectMapper taskExtraProjectMapper;
    @Resource
    private ForayTaskAcceptLogMapper taskAcceptLogMapper;
    @Resource
    private ForayProjectMapper projectMapper;
    @Resource
    private ForayProjectCollabMapper projectCollabMapper;
    @Resource
    private DeptService deptService;
    @Resource
    private BpmProcessInstanceApi processInstanceApi;

    @Resource
    private ForayDataScopeHelper dataScopeHelper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createTask(ForayTaskSaveReqVO reqVO, Long userId) {
        dataScopeHelper.requireDeptWritable(userId, reqVO.getOwnerDeptId());
        requireProjectsWritable(reqVO.getProjectIds(), userId);
        validateDue(reqVO);
        validateExecStatus(reqVO);

        ForayTaskDO task = new ForayTaskDO();
        applyBasicFields(task, reqVO);
        List<Long> projectIds = normalizeIds(reqVO.getProjectIds());
        task.setProjectId(projectIds.isEmpty() ? null : projectIds.get(0));
        task.setAcceptResult(null);
        taskMapper.insert(task);

        replaceProjects(task.getId(), projectIds);
        replaceCollab(task.getId(), reqVO.getCollabDeptIds());
        replaceOwner(task.getId(), reqVO.getOwnerUserIds());
        return task.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateTask(ForayTaskSaveReqVO reqVO, Long userId) {
        ForayTaskDO existing = validateTaskExists(reqVO.getId());
        dataScopeHelper.requireDeptWritable(userId, existing.getOwnerDeptId());
        dataScopeHelper.requireDeptWritable(userId, reqVO.getOwnerDeptId());
        requireProjectsWritable(reqVO.getProjectIds(), userId);
        validateDue(reqVO);
        validateExecStatus(reqVO);

        ForayTaskDO update = new ForayTaskDO();
        update.setId(reqVO.getId());
        applyBasicFields(update, reqVO);
        if (reqVO.getProjectIds() != null) {
            List<Long> projectIds = normalizeIds(reqVO.getProjectIds());
            update.setProjectId(projectIds.isEmpty() ? null : projectIds.get(0));
        }
        // exec_status 改成「已完成」时，若此前没有 done_time 就补上；反之退回执行中要清掉，
        // 否则会出现「未完成却有完成时间」的口径矛盾（数据质量页会抓这条）。
        // 这两处「清空」必须走显式 update wrapper：`updateById` 只更新非 null 字段，
        // 把 done_time 置成 null 的那一次会被 MyBatis-Plus 直接跳过（实测：退回执行中后 done_time 仍在）。
        boolean clearDoneTime = false;
        if (Integer.valueOf(ForayTaskStatusEnum.DONE.getValue()).equals(update.getExecStatus())
                && existing.getDoneTime() == null) {
            update.setDoneTime(LocalDateTime.now());
        } else if (update.getExecStatus() != null
                && !Integer.valueOf(ForayTaskStatusEnum.DONE.getValue()).equals(update.getExecStatus())) {
            clearDoneTime = true;
        }
        taskMapper.updateById(update);
        if (clearDoneTime) {
            taskMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ForayTaskDO>()
                    .eq(ForayTaskDO::getId, reqVO.getId())
                    .set(ForayTaskDO::getDoneTime, null));
        }
        clearNullableFields(reqVO);

        if (reqVO.getProjectIds() != null) {
            replaceProjects(reqVO.getId(), normalizeIds(reqVO.getProjectIds()));
        }
        replaceCollab(reqVO.getId(), reqVO.getCollabDeptIds());
        replaceOwner(reqVO.getId(), reqVO.getOwnerUserIds());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteTask(Long id, Long userId) {
        ForayTaskDO existing = validateTaskExists(id);
        dataScopeHelper.requireDeptWritable(userId, existing.getOwnerDeptId());
        taskMapper.deleteById(id);
        taskExtraProjectMapper.deleteByTaskId(id);
        taskCollabMapper.deleteByTaskId(id);
        taskOwnerMapper.deleteByTaskId(id);
    }

    @Override
    public ForayTaskRespVO getTask(Long id, Long userId) {
        ForayTaskDO task = validateTaskExists(id);
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        if (!canSee(scope, task)) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
        return buildRespList(List.of(task)).get(0);
    }

    @Override
    public PageResult<ForayTaskRespVO> getTaskPage(ForayTaskPageReqVO reqVO, Long userId) {
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        if (scope.isAllGroups()) {
            reqVO.setOwnerDeptIds(null);
            reqVO.setCollabTaskIds(null);
        } else {
            List<Long> visibleDepts = scope.getDeptFilter();
            reqVO.setOwnerDeptIds(visibleDepts);
            // 与项目页同一口径：本组参与协作的事项即使主责不是我的组也要能看到。
            // 用「协作事项编号集合」补一次 OR 查询，避免把 SQL 写成 in(子查询) 难以走索引的形态。
            List<ForayTaskCollabDO> collabs = taskCollabMapper.selectList(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ForayTaskCollabDO>()
                            .in(ForayTaskCollabDO::getDeptId, visibleDepts));
            reqVO.setCollabTaskIds(collabs.stream().map(ForayTaskCollabDO::getTaskId).distinct().toList());
        }
        if (Boolean.TRUE.equals(reqVO.getOverdueOnly())) {
            return pageOverdueOnly(reqVO);
        }
        PageResult<ForayTaskDO> page = taskMapper.selectPage(reqVO);
        return new PageResult<>(buildRespList(page.getList()), page.getTotal());
    }

    /**
     * 「只看临期与逾期」的服务端筛选：先全量取可见范围，再用 {@link ForayDueRule} 过滤，
     * 分页基于过滤后的总数，而不是只筛当前页。
     *
     * <p>为什么不在 SQL 里复刻边界口径：逾期/临期要按「纯日期取次日 00:00、精确时刻取本身」
     * 这种跨 {due_date, due_time, due_precision} 三列的规则算，写进 SQL 等于在
     * {@link ForayDueRule} 之外再维护一份极易漂移的拷贝。战队规模百级，全量取回来过滤，
     * 内存代价和正确性的收益完全不对等。
     */
    private PageResult<ForayTaskRespVO> pageOverdueOnly(ForayTaskPageReqVO reqVO) {
        ForayTaskPageReqVO full = BeanUtils.toBean(reqVO, ForayTaskPageReqVO.class);
        full.setOverdueOnly(null);
        full.setPageNo(1);
        full.setPageSize(10_000);
        List<ForayTaskRespVO> hit = buildRespList(taskMapper.selectPage(full).getList()).stream()
                .filter(vo -> Boolean.TRUE.equals(vo.getOverdue()) || Boolean.TRUE.equals(vo.getDueSoon()))
                .toList();
        int pageNo = Math.max(reqVO.getPageNo(), 1);
        int pageSize = Math.max(reqVO.getPageSize(), 1);
        int from = (pageNo - 1) * pageSize;
        if (from >= hit.size()) {
            return new PageResult<>(List.of(), (long) hit.size());
        }
        int to = Math.min(from + pageSize, hit.size());
        return new PageResult<>(new ArrayList<>(hit.subList(from, to)), (long) hit.size());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void acceptTask(Long id, ForayTaskAcceptReqVO reqVO, Long userId) {
        ForayTaskDO task = validateTaskExists(id);
        // 验收是审批动作，不是写数据动作：按「可读范围 + 有审批权」判，
        // 不能复用 requireDeptWritable —— 那会把组长能验收的范围压成「本组」，
        // 见 ForayDataScopeHelper#requireDeptApproval 的说明。
        dataScopeHelper.requireDeptApproval(userId, task.getOwnerDeptId());
        Integer result = reqVO.getResult();
        ForayAcceptResultEnum acceptResult = ForayAcceptResultEnum.of(result);
        if (acceptResult == null) {
            throw new ServiceException(TASK_ACCEPT_RESULT_INVALID);
        }
        if (ForayAcceptResultEnum.PASSED.equals(ForayAcceptResultEnum.of(task.getAcceptResult()))) {
            throw new ServiceException(TASK_ALREADY_ACCEPTED);
        }
        // 已有在跑的验收流程就不再发起：连点两次会给组长造出两条一模一样的待办，
        // 批完第一条之后第二条没有任何业务动作可做（实测踩到过）。
        // 判据直接问 Flowable，而不是在 foray_task 上加一列「流程中」——
        // 多一列就多一个可能与流程状态不一致的事实来源。
        if (hasRunningAcceptProcess(id)) {
            throw new ServiceException(TASK_ACCEPT_IN_PROGRESS);
        }

        // 走 Flowable：发起一条验收流程，流程变量里带本次的结论与意见。
        // 业务列（accept_result / exec_status / done_time）不在这里改 ——
        // 统一由 ForayBpmProcessStatusListener 在流程结束时回写，
        // 否则「流程还在跑、数据库已显示完成」就出现两套口径。
        Map<String, Object> variables = new LinkedHashMap<>();
        // 只用于渲染流程实例标题，让组长的待办显示「事项验收：底盘加固」而不是只有流程名
        variables.put(ForayProcessKeys.VAR_TASK_NAME, task.getName());
        // 不在这里写网关变量 forayPassed：发起时还不知道组长会点通过还是退回，
        // 写死会让网关永远只走一条分支（实测把退回当成通过）。
        // 真正的结论由 ForayBpmTaskActionListener 在待办办结时写入。
        if (reqVO.getComment() != null) {
            variables.put(ForayProcessKeys.VAR_COMMENT, reqVO.getComment());
        }
        BpmProcessInstanceCreateReqDTO createReqDTO = new BpmProcessInstanceCreateReqDTO();
        createReqDTO.setProcessDefinitionKey(ForayProcessKeys.TASK_ACCEPT);
        // businessKey 用事项编号：监听器靠它找回要回写的那一行
        createReqDTO.setBusinessKey(String.valueOf(id));
        createReqDTO.setVariables(variables);
        // Feign 是自调用（spring.cloud.openfeign.client.config.*.url 指回本进程），
        // 这里用 CommonResult 接返回值，失败时把错误码原样抛出，不要把 200 当成功。
        processInstanceApi.createProcessInstance(userId, createReqDTO).checkError();
    }

    /**
     * 该事项是否已有运行中的验收流程。
     *
     * <p>businessKey 存的是事项编号（见本类 {@code acceptTask}），
     * 所以按 businessKey + 流程定义 key 查运行中实例即可。
     */
    private boolean hasRunningAcceptProcess(Long taskId) {
        return runtimeService.createProcessInstanceQuery()
                .processInstanceBusinessKey(String.valueOf(taskId))
                .processDefinitionKey(ForayProcessKeys.TASK_ACCEPT)
                .count() > 0;
    }

    @Override
    public List<Long> getTaskProjectIds(Long taskId) {
        Set<Long> ids = new LinkedHashSet<>();
        ForayTaskDO task = taskMapper.selectById(taskId);
        if (task != null && task.getProjectId() != null) {
            ids.add(task.getProjectId());
        }
        for (ForayTaskExtraProjectDO extra : taskExtraProjectMapper.selectListByTaskId(taskId)) {
            if (extra.getProjectId() != null) {
                ids.add(extra.getProjectId());
            }
        }
        return new ArrayList<>(ids);
    }

    // ==================== CoreBusinessApi 支撑 ====================

    @Override
    public ForayProjectProgressRespDTO getProjectProgress(Long projectId) {
        Map<String, Object> stats = taskMapper.selectAcceptStats(projectId);
        ForayProjectProgressCalculator.Progress progress = ForayProjectProgressCalculator.fromCounts(
                ForayProjectProgressCalculator.intOf(stats, "done"),
                ForayProjectProgressCalculator.intOf(stats, "total"));
        ForayProjectProgressRespDTO dto = new ForayProjectProgressRespDTO();
        dto.setProjectId(projectId);
        dto.setDone(progress.done());
        dto.setTotal(progress.total());
        dto.setPercent(progress.percent());
        dto.setDisplay(progress.display());
        return dto;
    }

    @Override
    public ForayTaskDueRespDTO getTaskDue(Long taskId) {
        ForayTaskDO task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new ServiceException(TASK_NOT_EXISTS);
        }
        Long boundary = ForayDueRule.dueBoundary(task.getDueDate(), task.getDueTime(),
                ForayTimePrecisionEnum.of(task.getDuePrecision()));
        long now = System.currentTimeMillis();
        ForayTaskDueRespDTO dto = new ForayTaskDueRespDTO();
        dto.setTaskId(taskId);
        dto.setDueBoundary(boundary);
        // boundary 是毫秒时间戳；转成北京时间下的 LocalDateTime，前端才能与 due_date / due_time 同口径展示
        dto.setDueTime(boundary == null ? null : LocalDateTime.ofInstant(
                java.time.Instant.ofEpochMilli(boundary), ForayDueRule.ZONE));
        dto.setOpen(ForayTaskStatusEnum.isOpen(task.getFinalStatus()));
        dto.setOverdue(ForayDueRule.isOverdue(task.getFinalStatus(), boundary, now));
        dto.setDueSoon(ForayDueRule.isDueSoon(task.getFinalStatus(), boundary, now));
        return dto;
    }

    @Override
    public ForayWorkbenchSummaryRespDTO getWorkbenchSummary(Long userId) {
        ForayWorkbenchSummaryRespDTO dto = new ForayWorkbenchSummaryRespDTO();
        dto.setUserId(userId);
        dto.setSampledAt(LocalDateTime.now(ForayDueRule.ZONE));
        // 工作台只看「我负责的、仍在执行中」的事项
        List<ForayTaskOwnerDO> owners = taskOwnerMapper.selectListByUserId(userId);
        List<Long> taskIds = owners.stream().map(ForayTaskOwnerDO::getTaskId).distinct().toList();
        if (taskIds.isEmpty()) {
            dto.setOpenCount(0);
            dto.setOverdueCount(0);
            dto.setDueSoonCount(0);
            dto.setMissingDueCount(0);
            dto.setNextDueBoundary(null);
            return dto;
        }
        List<ForayTaskDO> tasks = taskMapper.selectListByIds(taskIds);
        long now = System.currentTimeMillis();
        int open = 0;
        int overdue = 0;
        int dueSoon = 0;
        int missingDue = 0;
        Long nextBoundary = null;
        for (ForayTaskDO task : tasks) {
            if (!ForayTaskStatusEnum.isOpen(task.getFinalStatus())) {
                continue;
            }
            open++;
            Long boundary = ForayDueRule.dueBoundary(task.getDueDate(), task.getDueTime(),
                    ForayTimePrecisionEnum.of(task.getDuePrecision()));
            if (boundary == null) {
                missingDue++;
                continue;
            }
            if (ForayDueRule.isOverdue(task.getFinalStatus(), boundary, now)) {
                overdue++;
            } else if (ForayDueRule.isDueSoon(task.getFinalStatus(), boundary, now)) {
                dueSoon++;
            }
            if (nextBoundary == null || boundary < nextBoundary) {
                nextBoundary = boundary;
            }
        }
        dto.setOpenCount(open);
        dto.setOverdueCount(overdue);
        dto.setDueSoonCount(dueSoon);
        dto.setMissingDueCount(missingDue);
        dto.setNextDueBoundary(nextBoundary);
        return dto;
    }

    // ==================== 内部方法 ====================

    private void applyBasicFields(ForayTaskDO task, ForayTaskSaveReqVO reqVO) {
        task.setName(reqVO.getName());
        task.setOwnerDeptId(reqVO.getOwnerDeptId());
        task.setPriority(reqVO.getPriority() == null
                ? ForayPriorityEnum.DEFAULT.getValue() : reqVO.getPriority());
        task.setExecStatus(reqVO.getExecStatus() == null
                ? ForayTaskStatusEnum.DEFAULT.getValue() : reqVO.getExecStatus());
        task.setStartTime(reqVO.getStartTime());
        ForayTimePrecisionEnum precision = ForayTimePrecisionEnum.of(reqVO.getDuePrecision());
        task.setDuePrecision(precision.getValue());
        if (precision == ForayTimePrecisionEnum.DATE_ONLY) {
            task.setDueDate(reqVO.getDueDate());
            task.setDueTime(null);
        } else {
            task.setDueTime(reqVO.getDueTime());
            // 精确时刻精度下允许「有时刻、无日期」，此时 due_date 会被 updateById 跳过而残留上一轮的日期；
            // 两列的清空统一由 clearNullableFields 用 update wrapper 兜底。
            task.setDueDate(reqVO.getDueDate());
        }
        task.setDescription(reqVO.getDescription());
        task.setBlockerNote(reqVO.getBlockerNote());
    }

    /**
     * 写事项时的项目归属校验：事项会进项目的完成率分母，
     * 组员不能把事项挂到自己看不见的项目上（否则能间接刷别组的进度）。
     */
    private void requireProjectsWritable(List<Long> projectIds, Long userId) {
        if (projectIds == null || projectIds.isEmpty()) {
            return;
        }
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        if (scope.isAllGroups()) {
            return;
        }
        for (Long projectId : projectIds) {
            if (projectId == null) {
                continue;
            }
            ForayProjectDO project = projectMapper.selectById(projectId);
            if (project == null) {
                throw new ServiceException(PROJECT_NOT_EXISTS);
            }
            if (scope.getDeptIds().contains(project.getOwnerDeptId())) {
                continue;
            }
            boolean collab = projectCollabMapper.selectListByProjectId(projectId).stream()
                    .anyMatch(item -> scope.getDeptIds().contains(item.getDeptId()));
            if (!collab) {
                throw new ServiceException(NO_DATA_PERMISSION);
            }
        }
    }

    /**
     * 可清空的字段单独走显式 update：{@code updateById} 跳过 null 值，
     * 「清空受阻原因 / 清空截止时刻」这类操作必须用 update wrapper 才生效。
     */
    private void clearNullableFields(ForayTaskSaveReqVO reqVO) {
        com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ForayTaskDO> wrapper =
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ForayTaskDO>()
                        .eq(ForayTaskDO::getId, reqVO.getId());
        boolean dirty = false;
        if (reqVO.getBlockerNote() == null) {
            // 只在「不再受阻」时清空：受阻必须写原因，否则退回未受阻却还留着旧原因
            if (reqVO.getExecStatus() == null
                    || !Integer.valueOf(ForayTaskStatusEnum.BLOCKED.getValue()).equals(reqVO.getExecStatus())) {
                wrapper.set(ForayTaskDO::getBlockerNote, null);
                dirty = true;
            }
        }
        ForayTimePrecisionEnum precision = ForayTimePrecisionEnum.of(reqVO.getDuePrecision());
        if ((precision == ForayTimePrecisionEnum.EXACT_TIME && reqVO.getDueTime() == null)
                || precision == ForayTimePrecisionEnum.DATE_ONLY) {
            // 精确时刻清空走这里；更重要的是「精确 → 纯日期」切换：DATE_ONLY 分支虽在
            // applyBasicFields 里调了 setDueTime(null)，但 updateById 跳过 null，旧 due_time 会残留，
            // 必须用 update wrapper 显式清空，才能守住「纯日期只落 due_date」的不变式。
            wrapper.set(ForayTaskDO::getDueTime, null);
            dirty = true;
        }
        if (reqVO.getDueDate() == null) {
            // 精确时刻精度允许只给时刻，此时 due_date 必须真的被清掉，否则会残留上一轮的日期
            wrapper.set(ForayTaskDO::getDueDate, null);
            dirty = true;
        }
        if (dirty) {
            taskMapper.update(null, wrapper);
        }
    }

    /**
     * 截止精度校验：纯日期必须有日期，精确时刻必须有时刻或日期。
     *
     * <p>这里**不把纯日期补成 00:00**：补了之后「12-01 截止」在 12-01 当天就逾期，
     * 与旧门户 {@code due_boundary} 的口径相反。归一到次日 00:00 的活由 {@code ForayDueRule} 在判定时做。
     */
    private void validateDue(ForayTaskSaveReqVO reqVO) {
        Integer precision = reqVO.getDuePrecision();
        if (precision != null && (precision < 1 || precision > 2)) {
            throw new ServiceException(TASK_DUE_PRECISION_INVALID);
        }
        ForayTimePrecisionEnum value = ForayTimePrecisionEnum.of(precision);
        if (value == ForayTimePrecisionEnum.DATE_ONLY && reqVO.getDueDate() == null) {
            throw new ServiceException(TASK_DUE_DATE_REQUIRED);
        }
    }

    private void validateExecStatus(ForayTaskSaveReqVO reqVO) {
        if (Integer.valueOf(ForayTaskStatusEnum.BLOCKED.getValue()).equals(reqVO.getExecStatus())
                && (reqVO.getBlockerNote() == null || reqVO.getBlockerNote().isBlank())) {
            throw new ServiceException(TASK_BLOCKER_NOTE_REQUIRED);
        }
    }

    private boolean canSee(ForayDataScopeHelper.DataScope scope, ForayTaskDO task) {
        if (scope.isAllGroups()) {
            return true;
        }
        if (scope.getDeptIds().contains(task.getOwnerDeptId())) {
            return true;
        }
        return taskCollabMapper.selectListByTaskId(task.getId()).stream()
                .anyMatch(collab -> scope.getDeptIds().contains(collab.getDeptId()));
    }

    private List<ForayTaskRespVO> buildRespList(List<ForayTaskDO> tasks) {
        if (tasks == null || tasks.isEmpty()) {
            return List.of();
        }
        Set<Long> taskIds = new LinkedHashSet<>();
        Set<Long> deptIds = new LinkedHashSet<>();
        Set<Long> projectIds = new LinkedHashSet<>();
        for (ForayTaskDO task : tasks) {
            taskIds.add(task.getId());
            if (task.getOwnerDeptId() != null) {
                deptIds.add(task.getOwnerDeptId());
            }
            if (task.getProjectId() != null) {
                projectIds.add(task.getProjectId());
            }
        }
        Map<Long, String> deptNameMap = loadDeptNames(deptIds);
        Map<Long, String> projectNameMap = loadProjectNames(projectIds);

        Map<Long, List<Long>> extraProjectMap = new HashMap<>();
        for (ForayTaskExtraProjectDO extra : taskExtraProjectMapper.selectListByTaskIds(taskIds)) {
            extraProjectMap.computeIfAbsent(extra.getTaskId(), key -> new ArrayList<>()).add(extra.getProjectId());
        }
        Map<Long, List<Long>> collabMap = new HashMap<>();
        for (ForayTaskCollabDO collab : taskCollabMapper.selectListByTaskIds(taskIds)) {
            collabMap.computeIfAbsent(collab.getTaskId(), key -> new ArrayList<>()).add(collab.getDeptId());
        }
        Map<Long, List<Long>> ownerMap = new HashMap<>();
        for (ForayTaskOwnerDO owner : taskOwnerMapper.selectListByTaskIds(taskIds)) {
            ownerMap.computeIfAbsent(owner.getTaskId(), key -> new ArrayList<>()).add(owner.getUserId());
        }

        long now = System.currentTimeMillis();
        List<ForayTaskRespVO> result = new ArrayList<>(tasks.size());
        for (ForayTaskDO task : tasks) {
            ForayTaskRespVO vo = BeanUtils.toBean(task, ForayTaskRespVO.class);
            vo.setOwnerDeptName(deptNameMap.get(task.getOwnerDeptId()));
            vo.setProjectName(projectNameMap.get(task.getProjectId()));
            Set<Long> allProjects = new LinkedHashSet<>();
            if (task.getProjectId() != null) {
                allProjects.add(task.getProjectId());
            }
            allProjects.addAll(extraProjectMap.getOrDefault(task.getId(), List.of()));
            vo.setProjectIds(new ArrayList<>(allProjects));
            vo.setCollabDeptIds(collabMap.getOrDefault(task.getId(), List.of()));
            vo.setOwnerUserIds(ownerMap.getOrDefault(task.getId(), List.of()));
            Long boundary = ForayDueRule.dueBoundary(task.getDueDate(), task.getDueTime(),
                    ForayTimePrecisionEnum.of(task.getDuePrecision()));
            vo.setOverdue(ForayDueRule.isOverdue(task.getFinalStatus(), boundary, now));
            vo.setDueSoon(ForayDueRule.isDueSoon(task.getFinalStatus(), boundary, now));
            result.add(vo);
        }
        return result;
    }

    private Map<Long, String> loadDeptNames(Collection<Long> deptIds) {
        Map<Long, String> map = new HashMap<>();
        if (deptIds == null || deptIds.isEmpty()) {
            return map;
        }
        for (DeptDO dept : deptService.getDeptList(deptIds)) {
            map.put(dept.getId(), dept.getName());
        }
        return map;
    }

    private Map<Long, String> loadProjectNames(Collection<Long> projectIds) {
        Map<Long, String> map = new HashMap<>();
        if (projectIds == null || projectIds.isEmpty()) {
            return map;
        }
        for (ForayProjectDO project : projectMapper.selectByIds(projectIds)) {
            map.put(project.getId(), project.getName());
        }
        return map;
    }

    /**
     * 重写多项目关联：先把主项目（第一个）也写进关联表，保证「关联表 = 全部关联」
     * 这条不变式成立，{@code selectAcceptStats} 的 UNION 才有意义。
     */
    private void replaceProjects(Long taskId, List<Long> projectIds) {
        taskExtraProjectMapper.deleteByTaskId(taskId);
        for (Long projectId : projectIds) {
            ForayTaskExtraProjectDO extra = new ForayTaskExtraProjectDO();
            extra.setTaskId(taskId);
            extra.setProjectId(projectId);
            taskExtraProjectMapper.insert(extra);
        }
    }

    private void replaceCollab(Long taskId, List<Long> deptIds) {
        if (deptIds == null) {
            return;
        }
        taskCollabMapper.deleteByTaskId(taskId);
        for (Long deptId : normalizeIds(deptIds)) {
            ForayTaskCollabDO collab = new ForayTaskCollabDO();
            collab.setTaskId(taskId);
            collab.setDeptId(deptId);
            taskCollabMapper.insert(collab);
        }
    }

    private void replaceOwner(Long taskId, List<Long> userIds) {
        if (userIds == null) {
            return;
        }
        taskOwnerMapper.deleteByTaskId(taskId);
        for (Long userId : normalizeIds(userIds)) {
            ForayTaskOwnerDO owner = new ForayTaskOwnerDO();
            owner.setTaskId(taskId);
            owner.setUserId(userId);
            taskOwnerMapper.insert(owner);
        }
    }

    private static List<Long> normalizeIds(List<Long> ids) {
        if (ids == null) {
            return List.of();
        }
        return new ArrayList<>(new LinkedHashSet<>(ids.stream().filter(Objects::nonNull).toList()));
    }

    private ForayTaskDO validateTaskExists(Long id) {
        if (id == null) {
            throw new ServiceException(TASK_NOT_EXISTS);
        }
        ForayTaskDO task = taskMapper.selectById(id);
        if (task == null) {
            throw new ServiceException(TASK_NOT_EXISTS);
        }
        return task;
    }

}