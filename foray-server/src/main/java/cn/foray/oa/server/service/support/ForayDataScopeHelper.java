package cn.foray.oa.server.service.support;

import cn.foray.oa.module.core.group.ForayGroupEnum;
import cn.foray.oa.module.core.group.ForayGroupMappingService;
import cn.foray.oa.module.core.group.ForayRoleEnum;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;

import static cn.foray.oa.server.enums.ForayErrorCodeConstants.NO_DATA_PERMISSION;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.WRITE_FORBIDDEN;

/**
 * 按组数据权限的判定入口。
 *
 * <p>本类回答两个问题，业务服务只调这两个方法，不各自拼条件：
 * <ol>
 *   <li><b>能看见什么</b>：返回可见的部门编号集合；{@code allGroups = true} 表示看全部；</li>
 *   <li><b>能改什么</b>：写操作前 {@link #requireWritable}，只读角色直接抛业务异常。</li>
 * </ol>
 *
 * <p>为什么强调「可见部门集合」而不是「当前用户所在组」：一个机械组队员看项目时，
 * 除了本组主责的项目，还要看到本组参与协作的项目；只按「我的组 == 主责组」过滤会漏。
 * 协作部分由各服务用自己的关联表补充，本类只负责给出「我属于哪些组」与「我是否全量可见」。
 */
@Component
public class ForayDataScopeHelper {

    @Resource
    private ForayGroupMappingService groupMappingService;

    /**
     * 计算当前登录人的数据可见范围。
     *
     * @param userId 登录用户编号
     * @return 可见范围
     */
    public DataScope resolve(Long userId) {
        ForayRoleEnum role = groupMappingService.resolveRole(userId);
        Set<ForayGroupEnum> groups = new HashSet<>(groupMappingService.getUserGroups(userId));
        // 可见范围用 canViewAllGroups()（站长 + 维护员都能看全部组，后者跨部门只读）；
        // 跨组「写」用 canWriteAllGroups()（仅站长），别在这里用错——否则维护员会被授跨组写权。
        boolean allGroups = role != null && role.canViewAllGroups();
        Set<Long> deptIds = new HashSet<>();
        for (ForayGroupEnum group : groups) {
            Long deptId = groupMappingService.resolveDeptId(group);
            if (deptId != null) {
                deptIds.add(deptId);
            }
        }
        DataScope scope = new DataScope();
        scope.setUserId(userId);
        scope.setRole(role);
        scope.setGroups(groups);
        scope.setAllGroups(allGroups);
        scope.setDeptIds(deptIds);
        return scope;
    }

    /**
     * 写操作的权限校验：访客只读。
     *
     * <p>这里刻意宽松——组员能改本组数据这件事在 {@link #requireDeptWritable} 里按部门再判一次，
     * 本方法只管「角色有没有写权限」这一层。
     */
    public void requireWritable(Long userId) {
        ForayRoleEnum role = groupMappingService.resolveRole(userId);
        if (role == ForayRoleEnum.GUEST) {
            throw new ServiceException(WRITE_FORBIDDEN);
        }
    }

    /**
     * 写操作的部门校验：必须是有权写入该部门的角色。
     *
     * <p>站长可写全部组；维护员、组长与队员只能写自己所属组的部门（维护员跨部门只读，见 plan §6.2）。
     */
    public void requireDeptWritable(Long userId, Long deptId) {
        ForayRoleEnum role = groupMappingService.resolveRole(userId);
        if (role == ForayRoleEnum.GUEST) {
            throw new ServiceException(WRITE_FORBIDDEN);
        }
        if (role != null && role.canWriteAllGroups()) {
            return;
        }
        if (deptId == null) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
        if (!resolve(userId).getDeptIds().contains(deptId)) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
    }

    /**
     * 审批类动作的部门校验：只要求「能看见该组」，不要求「能写该组」。
     *
     * <p>为什么单独开一个方法：审批动作和写动作的授权面不是同一个集合。
     * 写（建/改/删事项）要求「能写这个组」，由 {@link #requireDeptWritable} 判；
     * 审批写的是 accept_result 这条受限列，判据是「有审批权 + 能看见这个组」，
     * 两者混用会让某一方悄悄变宽或变窄。分开之后，业务口径与 plan.md 对齐：
     * <b>组长只验收本组事项</b>（实测拍板 2026-11-29），跨组协作靠组长之间线下协调，
     * 不是靠放宽数据权限。真正的「谁在流程里签」由 BPMN 的
     * {@code candidateParam="${forayRoleId:foray_leader}"} 把关，两层各管一段。
     */
    public void requireDeptApproval(Long userId, Long deptId) {
        ForayRoleEnum role = groupMappingService.resolveRole(userId);
        if (role == null || !role.canApproveProcurement()) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
        DataScope scope = resolve(userId);
        if (scope.isAllGroups()) {
            return;
        }
        if (deptId == null || !scope.getDeptIds().contains(deptId)) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
    }

    /**
     * 判断某个部门是否在「按组查看」的范围内：全组可见直接放行，否则要求该部门在可见集合里。
     *
     * <p>这只回答「能不能看」，不回答「能不能改」——考勤的周视图、值日表的读取
     * 都是跨组只读场景（组长看本组、维护员看全部），所以不复用 {@link #requireDeptWritable}。
     *
     * @param scope  已解析的可见范围（避免一次请求里重复解析）
     * @param deptId 目标部门编号
     * @return 可见返回 {@code true}
     */
    public boolean canViewDept(DataScope scope, Long deptId) {
        if (scope == null) {
            return false;
        }
        if (scope.isAllGroups()) {
            return true;
        }
        return deptId != null && scope.getDeptIds().contains(deptId);
    }

    /**
     * 按可见范围筛出可查看的部门编号；全组可见时返回全部组部门（不含父部门）。
     *
     * <p>调用方拿到集合后直接作为查询条件，不要再各自判断 {@code allGroups}，
     * 否则「站长看全部」这条会散落在每个服务里，改一次口径要改 N 处。
     */
    public Set<Long> viewableDeptIds(DataScope scope) {
        if (scope == null) {
            return Set.of();
        }
        if (!scope.isAllGroups()) {
            return scope.getDeptIds();
        }
        Set<Long> deptIds = new HashSet<>();
        for (ForayGroupEnum group : ForayGroupEnum.list()) {
            Long deptId = groupMappingService.resolveDeptId(group);
            if (deptId != null) {
                deptIds.add(deptId);
            }
        }
        return deptIds;
    }

    /**
     * 数据可见范围。
     */
    @Data
    public static class DataScope {

        /**
         * 登录用户编号。
         */
        private Long userId;

        /**
         * 角色档位。
         */
        private ForayRoleEnum role;

        /**
         * 所属组。
         */
        private Set<ForayGroupEnum> groups;

        /**
         * 是否可见全部组（站长 / 维护员为 true）。
         */
        private boolean allGroups;

        /**
         * 可见的部门编号集合（所属组对应的 {@code system_dept.id}）。
         */
        private Set<Long> deptIds;

        /**
         * 组员视角下的部门过滤条件：全量可见时返回 {@code null}（表示不加条件），
         * 否则返回所属部门集合；集合为空时返回一个不可能的哨兵值，
         * 让查询必然查不到数据而不是退化成「查全部」。
         */
        public java.util.List<Long> getDeptFilter() {
            if (allGroups) {
                return null;
            }
            if (deptIds == null || deptIds.isEmpty()) {
                return java.util.List.of(-1L);
            }
            return new java.util.ArrayList<>(deptIds);
        }

    }

}