package cn.foray.oa.module.core.group;

import cn.foray.oa.module.core.group.dto.ForayGroupMenuRespDTO;

import java.util.EnumSet;
import java.util.Set;

/**
 * 组别口径的默认实现：只做纯计算，不碰数据库。
 *
 * <p>为什么放在 core 模块而不是 foray-server：
 * 「组别 → 菜单」的判定是纯函数，任何环境都能跑；把它留在 core 里，测试不需要起 Spring、
 * 不需要连 MySQL。落库部分（部门 / 岗位 / 用户绑定）由 foray-server 的适配器
 * {@code ForayGroupMappingServiceImpl} 组合本类完成。
 */
public class DefaultForayGroupMappingService implements ForayGroupMappingService {

    @Override
    public SeedResult seed() {
        throw new UnsupportedOperationException(
                "播种需要在有 yudao 服务上下文的 foray-server 中执行，本类只实现口径计算");
    }

    @Override
    public ForayGroupEnum resolveGroupByDeptId(Long deptId) {
        return null;
    }

    @Override
    public ForayGroupEnum resolveGroupByPostId(Long postId) {
        return null;
    }

    @Override
    public Set<ForayGroupEnum> getUserGroups(Long userId) {
        return EnumSet.noneOf(ForayGroupEnum.class);
    }

    @Override
    public ForayGroupMenuRespDTO getGroupMenus(Long userId) {
        return getGroupMenus(EnumSet.noneOf(ForayGroupEnum.class), false);
    }

    /**
     * 纯函数实现：没有 yudao 上下文，无法反查部门编号，故恒返回 {@code null}。
     *
     * <p>真正反查由 foray-server 里的适配器（{@code ForayGroupMappingServiceImpl}）完成。
     */
    @Override
    public ForayRoleEnum resolveRole(Long userId) {
        return ForayRoleEnum.MEMBER;
    }

    /**
     * 纯函数实现：没有 yudao 上下文，无法反查部门编号，故恒返回 {@code null}。
     */
    @Override
    public Long resolveDeptId(ForayGroupEnum group) {
        return null;
    }

    @Override
    public ForayGroupMenuRespDTO getGroupMenus(Set<ForayGroupEnum> groups, boolean admin) {
        ForayRoleEnum role = admin ? ForayRoleEnum.ADMIN
                : (groups == null || groups.isEmpty() ? ForayRoleEnum.GUEST : ForayRoleEnum.MEMBER);
        return ForayMenuCatalog.toResp(null, role, groups);
    }

}