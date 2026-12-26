package cn.iocoder.yudao.module.system.api.org;

import cn.iocoder.yudao.module.system.api.org.OrgMemberApi;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberBriefDTO;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberEventDTO;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberStatusRespDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static cn.iocoder.yudao.module.system.api.tenant.ForayTenantResolver.resolve;

/**
 * 组织成员只读查询 API 实现（OA-30/31）。
 *
 * <p>直接读取 system_users / system_dept / foray_member_audit，不写库、不校验操作者；
 * 所有查询强制带租户条件。</p>
 */
@Service
@RequiredArgsConstructor
public class OrgMemberApiImpl implements OrgMemberApi {

    private static final String MEMBER_SELECT =
            "SELECT u.id AS userId, u.nickname AS nickname, u.dept_id AS deptId, d.name AS deptName, "
                    + "u.status AS userStatus "
                    + "FROM system_users u "
                    + "LEFT JOIN system_dept d ON d.id = u.dept_id AND d.tenant_id = u.tenant_id AND d.deleted = 0 "
                    + "WHERE u.tenant_id = ? AND u.deleted = 0";
    private static final String MEMBER_ORDER =
            " ORDER BY (CASE WHEN u.dept_id IS NULL THEN 1 ELSE 0 END), u.dept_id ASC, u.id ASC";
    private static final String USER_STATUS_SQL =
            "SELECT status AS userStatus, dept_id AS deptId FROM system_users "
                    + "WHERE tenant_id = ? AND id = ? AND deleted = 0";
    private static final String MEMBER_EVENT_SQL =
            "SELECT action AS action, create_time AS happenedAt FROM foray_member_audit "
                    + "WHERE tenant_id = ? AND user_id = ? AND action IN ('JOIN', 'LEAVE') "
                    + "ORDER BY create_time ASC, id ASC";

    private final JdbcTemplate db;

    @Override
    public OrgMemberStatusRespDTO getMemberStatus(Long userId) {
        Long tenantId = resolve();
        OrgMemberStatusRespDTO result = new OrgMemberStatusRespDTO();
        if (userId == null) {
            result.setEvents(new ArrayList<>());
            return result;
        }
        List<OrgMemberStatusRespDTO> users = db.query(USER_STATUS_SQL, (rs, rowNum) -> {
            OrgMemberStatusRespDTO dto = new OrgMemberStatusRespDTO();
            dto.setUserStatus(rs.getObject("userStatus", Integer.class));
            long deptId = rs.getLong("deptId");
            dto.setDeptId(rs.wasNull() ? null : deptId);
            return dto;
        }, tenantId, userId);
        if (!users.isEmpty()) {
            result.setUserStatus(users.get(0).getUserStatus());
            result.setDeptId(users.get(0).getDeptId());
        }
        List<OrgMemberEventDTO> events = db.query(MEMBER_EVENT_SQL, (rs, rowNum) -> {
            OrgMemberEventDTO event = new OrgMemberEventDTO();
            event.setAction(rs.getString("action"));
            Timestamp time = rs.getTimestamp("create_time");
            event.setHappenedAt(time == null ? null : time.toLocalDateTime());
            return event;
        }, tenantId, userId);
        result.setEvents(events);
        return result;
    }

    @Override
    public List<OrgMemberBriefDTO> listMembers(boolean all, Collection<Long> deptIds, Long selfUserId) {
        Long tenantId = resolve();
        if (all) {
            return queryMembers(tenantId, "", new ArrayList<>());
        }
        if (deptIds != null && !deptIds.isEmpty()) {
            StringBuilder sql = new StringBuilder(" AND u.dept_id IN (");
            List<Object> args = new ArrayList<>();
            args.add(tenantId);
            int index = 0;
            for (Long deptId : deptIds) {
                if (deptId == null) {
                    continue;
                }
                if (index > 0) {
                    sql.append(", ");
                }
                sql.append("?");
                args.add(deptId);
                index++;
            }
            if (index == 0) {
                return new ArrayList<>();
            }
            sql.append(")");
            return queryMembers(tenantId, sql.toString(), args.subList(1, args.size()));
        }
        if (selfUserId == null) {
            return new ArrayList<>();
        }
        return queryMembers(tenantId, " AND u.id = ?", List.of(selfUserId));
    }

    @Override
    public OrgMemberBriefDTO getMemberBrief(Long userId) {
        if (userId == null) {
            return null;
        }
        List<OrgMemberBriefDTO> members = queryMembers(resolve(), " AND u.id = ?", List.of(userId));
        return members.isEmpty() ? null : members.get(0);
    }

    private List<OrgMemberBriefDTO> queryMembers(Long tenantId, String condition, List<Object> conditionArgs) {
        List<Object> args = new ArrayList<>();
        args.add(tenantId);
        args.addAll(conditionArgs);
        return db.query(MEMBER_SELECT + condition + MEMBER_ORDER, (rs, rowNum) -> {
            OrgMemberBriefDTO member = new OrgMemberBriefDTO();
            member.setUserId(rs.getLong("userId"));
            member.setNickname(rs.getString("nickname"));
            long deptId = rs.getLong("deptId");
            member.setDeptId(rs.wasNull() ? null : deptId);
            member.setDeptName(rs.getString("deptName"));
            member.setUserStatus(rs.getObject("userStatus", Integer.class));
            return member;
        }, args.toArray());
    }

}
