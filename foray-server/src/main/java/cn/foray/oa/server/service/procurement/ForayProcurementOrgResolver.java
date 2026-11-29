package cn.foray.oa.server.service.procurement;

import cn.foray.oa.module.core.group.ForayRoleEnum;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 采购侧的组织（部门）查询封装。
 *
 * <p>为什么单独包一层而不在 Service 里直接用 yudao 的 {@code DeptService}：
 * 本工程 {@code yudao.tenant.enable=true} 但 foray 侧账号的 {@code tenant_id} 存在历史脏值，
 * {@code deptService.getDept} 与 {@code deptMapper.selectById} 都带租户条件，
 * 对确实存在的组部门会返回 {@code null}（阶段 1 的组解析已经踩过这个坑）。
 * 采购列表要展示「申请组名称」，用 ORM 查会整段空白，所以这里统一走 JdbcTemplate 直读表，
 * 与 {@code ForayGroupMappingServiceImpl} 的组解析保持同一口径。
 *
 * <p>本类只读，不写任何组织数据。
 */
@Component
public class ForayProcurementOrgResolver {

    /**
     * 能审批采购的角色集合。
     *
     * <p>刻意写成「显式列举」而不是 {@code atLeast}：{@link ForayRoleEnum#canWriteAllGroups()}
     * 的注释里记着同一件事——等级比较会把不相邻的集合也包含进来。审批的授予面必须逐项写清。
     */
    private static final Set<ForayRoleEnum> APPROVER_ROLES =
            Set.of(ForayRoleEnum.ADMIN, ForayRoleEnum.LEADER, ForayRoleEnum.MAINTAINER);

    @Resource
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    /**
     * 批量取部门名称。
     *
     * @param deptIds 部门编号集合
     * @return 编号 → 名称；查不到的编号不出现在结果里
     */
    public Map<Long, String> getDeptNames(Collection<Long> deptIds) {
        Map<Long, String> names = new HashMap<>();
        if (deptIds == null || deptIds.isEmpty()) {
            return names;
        }
        StringBuilder sql = new StringBuilder("SELECT id, name FROM system_dept WHERE deleted = 0 AND id IN (");
        appendIds(sql, deptIds);
        sql.append(')');
        jdbcTemplate.query(sql.toString(), rs -> {
            names.put(rs.getLong("id"), rs.getString("name"));
        });
        return names;
    }

    /**
     * 批量取用户姓名。
     *
     * @param userIds 用户编号集合
     * @return 编号 → 昵称；查不到的编号不出现在结果里
     */
    public Map<Long, String> getUserNames(Collection<Long> userIds) {
        Map<Long, String> names = new HashMap<>();
        if (userIds == null || userIds.isEmpty()) {
            return names;
        }
        StringBuilder sql = new StringBuilder("SELECT id, nickname FROM system_users WHERE deleted = 0 AND id IN (");
        appendIds(sql, userIds);
        sql.append(')');
        jdbcTemplate.query(sql.toString(), rs -> {
            names.put(rs.getLong("id"), rs.getString("nickname"));
        });
        return names;
    }

    /**
     * 判断某角色能否审批采购。
     *
     * @param role 角色档位，可能为 {@code null}（未映射到任何 foray 角色）
     * @return 能审批返回 true
     */
    public boolean canApprove(ForayRoleEnum role) {
        return role != null && APPROVER_ROLES.contains(role);
    }

    /**
     * 取当前用户所属的全部部门编号（去掉 {@code null}）。
     *
     * <p>与 {@code ForayDataScopeHelper.resolve(userId).getDeptIds()} 的差别：
     * 这里接受一个已算好的集合，只负责去空与保序，供 Mapper 拼 SQL 用。
     *
     * @param deptIds 原始集合
     * @return 去空后的有序集合
     */
    public List<Long> distinctIds(Collection<Long> deptIds) {
        if (deptIds == null || deptIds.isEmpty()) {
            return List.of();
        }
        Set<Long> ordered = new LinkedHashSet<>();
        for (Long id : deptIds) {
            if (id != null) {
                ordered.add(id);
            }
        }
        return List.copyOf(ordered);
    }

    /**
     * 取部门集合的差集：左集合里不在右集合中的编号。
     *
     * <p>用于「组员只能把采购单挂到自己组」这一条校验。
     *
     * @param requested 申请的组
     * @param allowed   允许的组
     * @return 越界的组编号
     */
    public Set<Long> notAllowed(Collection<Long> requested, Collection<Long> allowed) {
        Set<Long> allowedSet = allowed == null ? Set.of() : new HashSet<>(allowed);
        Set<Long> bad = new LinkedHashSet<>();
        if (requested == null) {
            return bad;
        }
        for (Long id : requested) {
            if (id == null || !allowedSet.contains(id)) {
                bad.add(id);
            }
        }
        return bad;
    }

    /**
     * 把编号集合拼进 SQL。
     *
     * <p>值只来自库内主键（{@code system_dept.id}），不经过用户输入，因此这里不做参数化；
     * 仍用 {@link Long} 强转保证拼进去的一定是数字，避免任何字符串拼接的可能。
     */
    private static void appendIds(StringBuilder sql, Collection<Long> ids) {
        boolean first = true;
        for (Long id : ids) {
            if (id == null) {
                continue;
            }
            if (!first) {
                sql.append(',');
            }
            sql.append(id.longValue());
            first = false;
        }
        if (first) {
            // 全空集合：拼一个必然不成立的片段，让查询返回空而不是语法错误
            sql.append("-1");
        }
    }

}
