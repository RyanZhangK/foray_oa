package cn.foray.oa.server.service.milestone;

import cn.foray.oa.module.core.business.ForayMilestoneVisibilityEnum;
import cn.foray.oa.module.core.business.ForayTimePrecisionEnum;
import cn.foray.oa.server.controller.admin.core.vo.ForayMilestonePageReqVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayMilestoneRespVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayMilestoneSaveReqVO;
import cn.foray.oa.server.dal.dataobject.milestone.ForayMilestoneDO;
import cn.foray.oa.server.dal.dataobject.project.ForayProjectDO;
import cn.foray.oa.server.dal.mysql.milestone.ForayMilestoneMapper;
import cn.foray.oa.server.dal.mysql.project.ForayProjectMapper;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.foray.oa.server.enums.ForayErrorCodeConstants.MILESTONE_NOT_EXISTS;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.MILESTONE_TARGET_REQUIRED;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.NO_DATA_PERMISSION;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROJECT_NOT_EXISTS;

/**
 * Foray 里程碑 Service 实现。
 *
 * <p>里程碑的数据权限挂在**所属项目**上：能看到项目就能看到它的里程碑，
 * 而不是再单独按组过滤——否则会出现「项目在列表里，里程碑却空白」的怪异界面。
 * 组员视角额外只显示 {@code visibility = 1（展示）} 的里程碑（隐藏 / 已取消不露给普通成员）。
 */
@Service
public class ForayMilestoneServiceImpl implements ForayMilestoneService {

    @Resource
    private ForayMilestoneMapper milestoneMapper;
    @Resource
    private ForayProjectMapper projectMapper;
    @Resource
    private ForayDataScopeHelper dataScopeHelper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createMilestone(ForayMilestoneSaveReqVO reqVO, Long userId) {
        dataScopeHelper.requireWritable(userId);
        validateTarget(reqVO);
        requireProjectWritable(reqVO.getProjectId(), userId);

        ForayMilestoneDO milestone = new ForayMilestoneDO();
        applyFields(milestone, reqVO);
        milestone.setVisibility(reqVO.getVisibility() == null
                ? ForayMilestoneVisibilityEnum.VISIBLE.getValue() : reqVO.getVisibility());
        milestoneMapper.insert(milestone);
        return milestone.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateMilestone(ForayMilestoneSaveReqVO reqVO, Long userId) {
        ForayMilestoneDO existing = validateMilestoneExists(reqVO.getId());
        dataScopeHelper.requireWritable(userId);
        requireProjectWritable(existing.getProjectId(), userId);
        requireProjectWritable(reqVO.getProjectId(), userId);
        validateTarget(reqVO);

        ForayMilestoneDO update = new ForayMilestoneDO();
        update.setId(reqVO.getId());
        applyFields(update, reqVO);
        if (reqVO.getVisibility() != null) {
            update.setVisibility(reqVO.getVisibility());
        }
        milestoneMapper.updateById(update);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteMilestone(Long id, Long userId) {
        ForayMilestoneDO existing = validateMilestoneExists(id);
        dataScopeHelper.requireWritable(userId);
        requireProjectWritable(existing.getProjectId(), userId);
        milestoneMapper.deleteById(id);
    }

    @Override
    public ForayMilestoneRespVO getMilestone(Long id, Long userId) {
        ForayMilestoneDO milestone = validateMilestoneExists(id);
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        if (!scope.isAllGroups() && !canSeeProject(scope, milestone.getProjectId())) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
        return buildRespList(List.of(milestone)).get(0);
    }

    @Override
    public PageResult<ForayMilestoneRespVO> getMilestonePage(ForayMilestonePageReqVO reqVO, Long userId) {
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        if (!scope.isAllGroups()) {
            // 组员只看「展示」态；隐藏与已取消留给站长 / 维护员
            reqVO.setVisibilities(List.of(ForayMilestoneVisibilityEnum.VISIBLE.getValue()));
        }
        PageResult<ForayMilestoneDO> page = milestoneMapper.selectPage(reqVO);
        // 项目级过滤在内存里补：里程碑量级小（每项目几条），不值得为它加一段 JOIN SQL
        List<ForayMilestoneDO> visible = new ArrayList<>();
        for (ForayMilestoneDO milestone : page.getList()) {
            if (scope.isAllGroups() || canSeeProject(scope, milestone.getProjectId())) {
                visible.add(milestone);
            }
        }
        return new PageResult<>(buildRespList(visible), (long) visible.size());
    }

    // ==================== 内部方法 ====================

    private void applyFields(ForayMilestoneDO milestone, ForayMilestoneSaveReqVO reqVO) {
        milestone.setName(reqVO.getName());
        milestone.setKind(reqVO.getKind());
        milestone.setProjectId(reqVO.getProjectId());
        milestone.setDescription(reqVO.getDescription());
        ForayTimePrecisionEnum precision = ForayTimePrecisionEnum.of(reqVO.getTimePrecision());
        milestone.setTimePrecision(precision.getValue());
        if (precision == ForayTimePrecisionEnum.DATE_ONLY) {
            milestone.setTargetDate(reqVO.getTargetDate());
            milestone.setTargetTime(null);
        } else {
            milestone.setTargetTime(reqVO.getTargetTime());
            milestone.setTargetDate(reqVO.getTargetDate());
        }
    }

    /**
     * 目标时间必填校验：两种精度任填其一即可，但都不能空。
     */
    private void validateTarget(ForayMilestoneSaveReqVO reqVO) {
        if (reqVO.getTargetTime() == null && reqVO.getTargetDate() == null) {
            throw new ServiceException(MILESTONE_TARGET_REQUIRED);
        }
    }

    /**
     * 项目级写权限：无项目时放行（战队级里程碑不归属具体项目）。
     */
    private void requireProjectWritable(Long projectId, Long userId) {
        if (projectId == null) {
            dataScopeHelper.requireWritable(userId);
            return;
        }
        ForayProjectDO project = projectMapper.selectById(projectId);
        if (project == null) {
            throw new ServiceException(PROJECT_NOT_EXISTS);
        }
        dataScopeHelper.requireDeptWritable(userId, project.getOwnerDeptId());
    }

    private boolean canSeeProject(ForayDataScopeHelper.DataScope scope, Long projectId) {
        if (projectId == null) {
            return true;
        }
        ForayProjectDO project = projectMapper.selectById(projectId);
        if (project == null) {
            return false;
        }
        return scope.getDeptIds().contains(project.getOwnerDeptId());
    }

    private List<ForayMilestoneRespVO> buildRespList(List<ForayMilestoneDO> milestones) {
        if (milestones == null || milestones.isEmpty()) {
            return List.of();
        }
        Set<Long> projectIds = new LinkedHashSet<>();
        for (ForayMilestoneDO milestone : milestones) {
            if (milestone.getProjectId() != null) {
                projectIds.add(milestone.getProjectId());
            }
        }
        Map<Long, String> projectNames = loadProjectNames(projectIds);
        List<ForayMilestoneRespVO> result = new ArrayList<>(milestones.size());
        for (ForayMilestoneDO milestone : milestones) {
            ForayMilestoneRespVO vo = BeanUtils.toBean(milestone, ForayMilestoneRespVO.class);
            vo.setProjectName(projectNames.get(milestone.getProjectId()));
            result.add(vo);
        }
        return result;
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

    private ForayMilestoneDO validateMilestoneExists(Long id) {
        if (id == null) {
            throw new ServiceException(MILESTONE_NOT_EXISTS);
        }
        ForayMilestoneDO milestone = milestoneMapper.selectById(id);
        if (milestone == null) {
            throw new ServiceException(MILESTONE_NOT_EXISTS);
        }
        return milestone;
    }

}