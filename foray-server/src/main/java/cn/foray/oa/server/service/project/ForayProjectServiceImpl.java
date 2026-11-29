package cn.foray.oa.server.service.project;

import cn.foray.oa.module.core.business.ForayProjectProgressCalculator;
import cn.foray.oa.module.core.business.ForayProjectStatusEnum;
import cn.foray.oa.server.controller.admin.core.vo.ForayProjectPageReqVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayProjectRespVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayProjectSaveReqVO;
import cn.foray.oa.server.dal.dataobject.project.ForayProjectCollabDO;
import cn.foray.oa.server.dal.dataobject.project.ForayProjectDO;
import cn.foray.oa.server.dal.dataobject.project.ForayProjectOwnerDO;
import cn.foray.oa.server.dal.dataobject.task.ForayTaskDO;
import cn.foray.oa.server.dal.dataobject.task.ForayTaskExtraProjectDO;
import cn.foray.oa.server.dal.mysql.project.ForayProjectCollabMapper;
import cn.foray.oa.server.dal.mysql.project.ForayProjectMapper;
import cn.foray.oa.server.dal.mysql.project.ForayProjectOwnerMapper;
import cn.foray.oa.server.dal.mysql.task.ForayTaskExtraProjectMapper;
import cn.foray.oa.server.dal.mysql.task.ForayTaskMapper;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.system.dal.dataobject.dept.DeptDO;
import cn.iocoder.yudao.module.system.service.dept.DeptService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.foray.oa.server.enums.ForayErrorCodeConstants.NO_DATA_PERMISSION;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROJECT_NAME_DUPLICATE;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROJECT_NOT_EXISTS;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROJECT_PLAN_DATE_INVALID;

/**
 * Foray 项目 Service 实现。
 *
 * <p>三个关键口径都在这个类里落地：
 * <ol>
 *   <li><b>进度</b>：调用 {@code ForayTaskMapper#selectAcceptStats}，
 *       分母是「主项目 ∪ 多项目关联」且排除验收取消的事项，绝不用 {@code project_id} 单值过滤；</li>
 *   <li><b>可见性</b>：组员看本组主责的项目 + 本组参与协作的项目；站长 / 维护员看全部；</li>
 *   <li><b>纯日期</b>：计划起止日期用 {@code LocalDate} 存入 {@code DATE} 列，不补时刻。</li>
 * </ol>
 */
@Service
@Slf4j
public class ForayProjectServiceImpl implements ForayProjectService {

    @Resource
    private ForayProjectMapper projectMapper;
    @Resource
    private ForayProjectCollabMapper projectCollabMapper;
    @Resource
    private ForayProjectOwnerMapper projectOwnerMapper;
    @Resource
    private ForayTaskMapper taskMapper;
    @Resource
    private ForayTaskExtraProjectMapper taskExtraProjectMapper;
    @Resource
    private DeptService deptService;
    @Resource
    private ForayDataScopeHelper dataScopeHelper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createProject(ForayProjectSaveReqVO reqVO, Long userId) {
        validatePlanDates(reqVO);
        dataScopeHelper.requireDeptWritable(userId, reqVO.getOwnerDeptId());
        assertNameUnique(null, reqVO.getName());

        ForayProjectDO project = new ForayProjectDO();
        project.setName(reqVO.getName());
        project.setDescription(reqVO.getDescription());
        project.setOwnerDeptId(reqVO.getOwnerDeptId());
        project.setPlanStart(reqVO.getPlanStart());
        project.setPlanEnd(reqVO.getPlanEnd());
        project.setStatus(reqVO.getStatus() == null
                ? ForayProjectStatusEnum.DEFAULT.getValue() : reqVO.getStatus());
        projectMapper.insert(project);

        replaceCollab(project.getId(), reqVO.getCollabDeptIds());
        replaceOwner(project.getId(), reqVO.getOwnerUserIds());
        return project.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateProject(ForayProjectSaveReqVO reqVO, Long userId) {
        ForayProjectDO existing = validateProjectExists(reqVO.getId());
        validatePlanDates(reqVO);
        dataScopeHelper.requireDeptWritable(userId, existing.getOwnerDeptId());
        dataScopeHelper.requireDeptWritable(userId, reqVO.getOwnerDeptId());
        assertNameUnique(reqVO.getId(), reqVO.getName());

        ForayProjectDO update = new ForayProjectDO();
        update.setId(reqVO.getId());
        update.setName(reqVO.getName());
        update.setDescription(reqVO.getDescription());
        update.setOwnerDeptId(reqVO.getOwnerDeptId());
        update.setPlanStart(reqVO.getPlanStart());
        update.setPlanEnd(reqVO.getPlanEnd());
        if (reqVO.getStatus() != null) {
            update.setStatus(reqVO.getStatus());
        }
        projectMapper.updateById(update);

        replaceCollab(reqVO.getId(), reqVO.getCollabDeptIds());
        replaceOwner(reqVO.getId(), reqVO.getOwnerUserIds());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteProject(Long id, Long userId) {
        ForayProjectDO existing = validateProjectExists(id);
        dataScopeHelper.requireDeptWritable(userId, existing.getOwnerDeptId());
        projectMapper.deleteById(id);
        // 关联表物理清理：唯一键含 deleted，逻辑删后再建同名关联会撞键
        projectCollabMapper.deleteByProjectId(id);
        projectOwnerMapper.deleteByProjectId(id);
    }

    @Override
    public ForayProjectRespVO getProject(Long id, Long userId) {
        ForayProjectDO project = validateProjectExists(id);
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        if (!canSee(scope, project)) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
        List<ForayProjectRespVO> list = buildRespList(List.of(project));
        return list.get(0);
    }

    @Override
    public PageResult<ForayProjectRespVO> getProjectPage(ForayProjectPageReqVO reqVO, Long userId) {
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        if (scope.isAllGroups()) {
            // 全量可见：不加部门条件，但仍尊重前端显式传的 ownerDeptId 过滤
            reqVO.setOwnerDeptIds(null);
        } else {
            List<Long> visibleDepts = scope.getDeptFilter();
            reqVO.setOwnerDeptIds(visibleDepts);
            // 协作可见：本项目被我的组参与协作，即使主责不是我的组也要能看到。
            // 用「协作项目编号集合」补一次 OR 查询，避免把 SQL 写成 in(子查询) 难以走索引的形态。
            List<ForayProjectCollabDO> collabs = projectCollabMapper.selectList(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ForayProjectCollabDO>()
                            .in(ForayProjectCollabDO::getDeptId, visibleDepts));
            reqVO.setCollabProjectIds(collabs.stream().map(ForayProjectCollabDO::getProjectId).distinct().toList());
        }
        PageResult<ForayProjectDO> page = projectMapper.selectPageForScope(reqVO);
        return new PageResult<>(buildRespList(page.getList()), page.getTotal());
    }

    // ==================== 内部方法 ====================

    /**
     * 判断一条项目是否对当前范围可见。
     */
    private boolean canSee(ForayDataScopeHelper.DataScope scope, ForayProjectDO project) {
        if (scope.isAllGroups()) {
            return true;
        }
        if (scope.getDeptIds().contains(project.getOwnerDeptId())) {
            return true;
        }
        // 协作可见
        return projectCollabMapper.selectListByProjectId(project.getId()).stream()
                .anyMatch(collab -> scope.getDeptIds().contains(collab.getDeptId()));
    }

    /**
     * 批量装配 Response：补部门名、协作组、负责人、进度。
     */
    private List<ForayProjectRespVO> buildRespList(List<ForayProjectDO> projects) {
        if (projects == null || projects.isEmpty()) {
            return List.of();
        }
        Set<Long> projectIds = new LinkedHashSet<>();
        Set<Long> deptIds = new LinkedHashSet<>();
        for (ForayProjectDO project : projects) {
            projectIds.add(project.getId());
            if (project.getOwnerDeptId() != null) {
                deptIds.add(project.getOwnerDeptId());
            }
        }
        Map<Long, String> deptNameMap = loadDeptNames(deptIds);

        Map<Long, List<Long>> collabMap = new HashMap<>();
        for (ForayProjectCollabDO collab : projectCollabMapper.selectListByProjectIds(projectIds)) {
            collabMap.computeIfAbsent(collab.getProjectId(), key -> new ArrayList<>()).add(collab.getDeptId());
        }
        Map<Long, List<Long>> ownerMap = new HashMap<>();
        for (ForayProjectOwnerDO owner : projectOwnerMapper.selectListByProjectIds(projectIds)) {
            ownerMap.computeIfAbsent(owner.getProjectId(), key -> new ArrayList<>()).add(owner.getUserId());
        }

        List<ForayProjectRespVO> result = new ArrayList<>(projects.size());
        for (ForayProjectDO project : projects) {
            ForayProjectRespVO vo = BeanUtils.toBean(project, ForayProjectRespVO.class);
            vo.setOwnerDeptName(deptNameMap.get(project.getOwnerDeptId()));
            vo.setCollabDeptIds(collabMap.getOrDefault(project.getId(), List.of()));
            vo.setOwnerUserIds(ownerMap.getOrDefault(project.getId(), List.of()));
            fillProgress(vo);
            result.add(vo);
        }
        return result;
    }

    /**
     * 填进度。分母口径见方法内注释，与 {@code ForayProjectProgressCalculator} 保持一致：
     * 有效事项 = 主项目 ∪ 多项目关联，且验收取消的出分母；百分比用整数 half-up。
     */
    private void fillProgress(ForayProjectRespVO vo) {
        Map<String, Object> stats = taskMapper.selectAcceptStats(vo.getId());
        int total = toInt(stats, "total");
        int done = toInt(stats, "done");
        if (total <= 0) {
            vo.setDone(0);
            vo.setTotal(0);
            vo.setPercent(null);
            vo.setProgressDisplay(ForayProjectProgressCalculator.Progress.EMPTY.display());
            return;
        }
        int percent = (done * 200 + total) / (2 * total);
        vo.setDone(done);
        vo.setTotal(total);
        vo.setPercent(percent);
        vo.setProgressDisplay(percent + "%");
    }

    private static int toInt(Map<String, Object> row, String key) {
        if (row == null) {
            return 0;
        }
        Object value = row.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        // MyBatis 在某些驱动下会把 COUNT 返回成 null（无行时），统一按 0 处理
        return value == null ? 0 : Integer.parseInt(value.toString());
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

    private void replaceCollab(Long projectId, List<Long> deptIds) {
        if (deptIds == null) {
            return;
        }
        projectCollabMapper.deleteByProjectId(projectId);
        for (Long deptId : new LinkedHashSet<>(deptIds.stream().filter(Objects::nonNull).toList())) {
            ForayProjectCollabDO collab = new ForayProjectCollabDO();
            collab.setProjectId(projectId);
            collab.setDeptId(deptId);
            projectCollabMapper.insert(collab);
        }
    }

    private void replaceOwner(Long projectId, List<Long> userIds) {
        if (userIds == null) {
            return;
        }
        projectOwnerMapper.deleteByProjectId(projectId);
        for (Long userId : new LinkedHashSet<>(userIds.stream().filter(Objects::nonNull).toList())) {
            ForayProjectOwnerDO owner = new ForayProjectOwnerDO();
            owner.setProjectId(projectId);
            owner.setUserId(userId);
            projectOwnerMapper.insert(owner);
        }
    }

    private ForayProjectDO validateProjectExists(Long id) {
        if (id == null) {
            throw new ServiceException(PROJECT_NOT_EXISTS);
        }
        ForayProjectDO project = projectMapper.selectById(id);
        if (project == null) {
            throw new ServiceException(PROJECT_NOT_EXISTS);
        }
        return project;
    }

    private void validatePlanDates(ForayProjectSaveReqVO reqVO) {
        if (reqVO.getPlanStart() != null && reqVO.getPlanEnd() != null
                && reqVO.getPlanEnd().isBefore(reqVO.getPlanStart())) {
            throw new ServiceException(PROJECT_PLAN_DATE_INVALID);
        }
    }

    private void assertNameUnique(Long id, String name) {
        ForayProjectDO existing = projectMapper.selectOne(ForayProjectDO::getName, name);
        if (existing != null && !existing.getId().equals(id)) {
            throw new ServiceException(PROJECT_NAME_DUPLICATE);
        }
    }

}