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
        boolean allGroups = role != null && role.canWriteAllGroups();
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
     * <p>站长 / 维护员可写全部组；组长与队员只能写自己所属组的数据。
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