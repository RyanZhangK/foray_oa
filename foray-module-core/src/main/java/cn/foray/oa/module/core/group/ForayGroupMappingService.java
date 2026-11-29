package cn.foray.oa.module.core.group;

import cn.foray.oa.module.core.group.dto.ForayGroupMenuRespDTO;

import java.util.List;
import java.util.Set;

/**
 * 组别口径服务：把「战队五组」落到 yudao 的部门 / 岗位上，并回答「这个人能看到哪些菜单」。
 *
 * <p>边界说明（模块化单体硬约束，见 docs/stage1-skeleton.md）：
 * 本接口在 {@code foray-module-core} 里，只能依赖 yudao 的 api 包（{@code DeptApi} / {@code PostApi} /
 * {@code AdminUserApi} 之类），不得引用 yudao 的 service / dal 实现，也不得依赖
 * {@code foray-module-attendance} / {@code foray-module-procurement} / {@code foray-server}。
 * 真正落库的动作（建部门、建岗位、绑用户）由 foray-server 里的适配器实现本接口，
 * 因为那里才允许摸 yudao 的 service。
 */
public interface ForayGroupMappingService {

    /**
     * 幂等播种：确保「Foray 战队」父部门 + 五个组部门 + 五个组岗位存在。
     *
     * <p>幂等口径：按名称查已有部门 / 岗位，存在就复用，不存在才创建；
     * 重复调用不会产生重复行，也不会改动已存在部门的父级与排序（运营手工调整过的层级要保住）。
     *
     * @return 播种结果，便于日志与运维核对
     */
    SeedResult seed();

    /**
     * 按部门编号反查组别。一个部门只可能对应一个组，未命中返回 {@code null}。
     */
    ForayGroupEnum resolveGroupByDeptId(Long deptId);

    /**
     * 按岗位编号反查组别（岗位是组的主口径，部门是副口径）。
     *
     * @param postId yudao 岗位编号
     * @return 命中的组别，未命中返回 {@code null}
     */
    ForayGroupEnum resolveGroupByPostId(Long postId);

    /**
     * 查询某个用户的组别。
     *
     * <p>优先级：岗位（{@code system_user_post}）&gt; 部门（{@code system_user.deptId} 及其祖先部门）。
     * 这么定的原因：一个人可能挂在「研发部门」这种组织部门下，但实际属于「算法」组，
     * 岗位是显式声明，部门只是兜底。
     *
     * @param userId yudao 用户编号
     * @return 用户所属组别集合（按 {@link ForayGroupEnum} 声明顺序排序，可能为空）
     */
    Set<ForayGroupEnum> getUserGroups(Long userId);

    /**
     * 计算某个用户的按组菜单可见性。
     *
     * @param userId yudao 用户编号
     * @return 每个组的可见性明细 + 五种角色（admin / leader / maintainer / member / guest）
     */
    ForayGroupMenuRespDTO getGroupMenus(Long userId);

    /**
     * 纯函数版本：不查库，只按给定组别集合算菜单可见性，方便测试与前端契约对齐。
     */
    ForayGroupMenuRespDTO getGroupMenus(Set<ForayGroupEnum> groups, boolean admin);

    /**
     * 解析用户在 foray 口径下的角色档位：取他持有的、优先级最高的 foray 角色。
     *
     * <p>没有 foray 角色时降级为 {@link ForayRoleEnum#MEMBER}（能看本组业务），
     * 避免「刚建号就什么都看不见」。
     *
     * @param userId yudao 用户编号
     * @return 角色档位，入参为空时返回 {@link ForayRoleEnum#GUEST}
     */
    ForayRoleEnum resolveRole(Long userId);

    /**
     * 按组别反查对应的部门编号（seed 之后可用）。
     *
     * <p>数据权限要做「可见部门集合 → 查询条件」，需要把组别枚举换成真实的
     * {@code system_dept.id}。这里给的是**组部门本身**的编号，不含父部门
     * 「Foray 战队」——父部门不代表任何业务组的数据。
     *
     * @param group 组别
     * @return 部门编号，未播种或查询失败时返回 {@code null}
     */
    Long resolveDeptId(ForayGroupEnum group);

    /**
     * 播种结果。
     *
     * @param rootDeptId    「Foray 战队」父部门编号
     * @param deptIds       组别 → 部门编号
     * @param postIds       组别 → 岗位编号
     * @param createdDepts  本次新建的部门名称（复用的不列）
     * @param createdPosts  本次新建的岗位编码（复用的不列）
     * @param createdRoles  本次新建的角色编码（复用的不列）
     */
    record SeedResult(Long rootDeptId,
                      List<Long> deptIds,
                      List<Long> postIds,
                      List<String> createdDepts,
                      List<String> createdPosts,
                      List<String> createdRoles) {
    }

}