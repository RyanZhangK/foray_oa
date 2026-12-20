package cn.iocoder.yudao.module.system.service.org;

import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.common.enums.UserTypeEnum;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.biz.system.permission.dto.DeptDataPermissionRespDTO;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.system.api.tenant.ForayTenantResolver;
import cn.iocoder.yudao.module.system.api.org.OrgMemberHandoverApi;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberHandoverReqDTO;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberHandoverRespDTO;
import cn.iocoder.yudao.module.system.controller.admin.member.vo.*;
import cn.iocoder.yudao.module.system.controller.admin.user.vo.user.UserSaveReqVO;
import cn.iocoder.yudao.module.system.dal.dataobject.dept.DeptDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.service.dept.DeptService;
import cn.iocoder.yudao.module.system.service.oauth2.OAuth2TokenService;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants.BAD_REQUEST;
import static cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants.FORBIDDEN;
import static cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants.NOT_FOUND;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception0;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

/**
 * 组织成员 Service 实现（OA-15）。
 *
 * <p>成员变更使用行锁事务 + 条件更新保证重放幂等；每次真正发生的变更都写 foray_member_audit，
 * 重复动作不重复入账、不重复写审计。</p>
 */
@Service
@RequiredArgsConstructor
public class OrgMemberServiceImpl implements OrgMemberService {

    private static final String ACTIVE_USER_SQL =
            "SELECT COUNT(*) FROM system_users WHERE tenant_id=? AND id=? AND status=0 AND deleted=0";
    private static final String LOCK_USER_SQL =
            "SELECT id, dept_id AS deptId, status FROM system_users WHERE tenant_id=? AND id=? AND deleted=0 FOR UPDATE";

    private final JdbcTemplate db;
    private final AdminUserService adminUserService;
    private final DeptService deptService;
    private final PermissionService permissionService;
    private final OAuth2TokenService oauth2TokenService;
    private final ObjectProvider<OrgMemberHandoverApi> handoverApiProvider;

    private long tenant() {
        return ForayTenantResolver.resolve();
    }

    private Long operator() {
        Long userId = getLoginUserId();
        if (userId == null || count(ACTIVE_USER_SQL, tenant(), userId) != 1) {
            throw exception(FORBIDDEN);
        }
        return userId;
    }

    private long count(String sql, Object... args) {
        Long value = db.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }

    private DeptDO requireDept(Long deptId) {
        DeptDO dept = deptService.getDept(deptId);
        if (dept == null || !CommonStatusEnum.isEnable(dept.getStatus())) {
            throw exception0(BAD_REQUEST.getCode(), "目标部门不存在或已停用");
        }
        return dept;
    }

    private void audit(long tenantId, Long userId, String action, Long operatorId, String reason,
                       String beforeValue, String afterValue, String taskId, String processInstanceId) {
        db.update("""
                        INSERT INTO foray_member_audit (tenant_id,user_id,action,operator_id,reason,before_value,
                        after_value,task_id,process_instance_id,create_time) VALUES (?,?,?,?,?,?,?,?,?,NOW())
                        """,
                tenantId, userId, action, operatorId, reason, beforeValue, afterValue, taskId, processInstanceId);
    }

    private static String deptJson(Long deptId, Integer status) {
        return "{\"deptId\":" + (deptId == null ? "null" : deptId) + ",\"status\":" + status + "}";
    }

    @Override
    public PageResult<OrgMemberRespVO> getMemberPage(OrgMemberPageReqVO pageVO) {
        Long loginUserId = operator();
        Long tenantId = tenant();
        DeptDataPermissionRespDTO dataPermission = permissionService.getDeptDataPermission(loginUserId);

        StringBuilder where = new StringBuilder(" WHERE u.tenant_id=? AND u.deleted=0 AND u.status=0");
        List<Object> args = new ArrayList<>();
        args.add(tenantId);
        // 数据范围：全部 > 指定部门/部门 + 仅本人；无角色时只能看自己
        if (!Boolean.TRUE.equals(dataPermission.getAll())) {
            List<Long> deptIds = dataPermission.getDeptIds() == null ? List.of() : new ArrayList<>(dataPermission.getDeptIds());
            boolean self = Boolean.TRUE.equals(dataPermission.getSelf());
            if (deptIds.isEmpty() && !self) {
                return PageResult.empty(0L);
            }
            where.append(" AND (");
            boolean appended = false;
            if (!deptIds.isEmpty()) {
                where.append("u.dept_id IN (");
                for (int i = 0; i < deptIds.size(); i++) {
                    where.append(i == 0 ? "?" : ",?");
                    args.add(deptIds.get(i));
                }
                where.append(")");
                appended = true;
            }
            if (self) {
                where.append(appended ? " OR " : "").append("u.id=?");
                args.add(loginUserId);
            }
            where.append(")");
        }
        if (pageVO.getDeptId() != null) {
            where.append(" AND u.dept_id=?");
            args.add(pageVO.getDeptId());
        }
        if (StringUtils.hasText(pageVO.getKeyword())) {
            String like = "%" + pageVO.getKeyword().trim() + "%";
            where.append(" AND (u.nickname LIKE ? OR u.mobile LIKE ? OR u.email LIKE ? OR u.username LIKE ?)");
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
        }

        Long total = db.queryForObject("SELECT COUNT(*) FROM system_users u" + where, Long.class, args.toArray());
        if (total == null || total == 0) {
            return PageResult.empty(total == null ? 0L : total);
        }
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(pageVO.getPageSize());
        pageArgs.add(Math.multiplyExact(pageVO.getPageNo() - 1, pageVO.getPageSize()));
        List<OrgMemberRespVO> list = db.query("""
                        SELECT u.id AS id, u.id AS userId, u.nickname AS nickname, u.dept_id AS deptId,
                               d.name AS deptName, u.mobile AS mobile, u.email AS email
                        FROM system_users u
                        LEFT JOIN system_dept d ON d.id=u.dept_id AND d.tenant_id=u.tenant_id AND d.deleted=0
                        """ + where + " ORDER BY u.id ASC LIMIT ? OFFSET ?",
                new BeanPropertyRowMapper<>(OrgMemberRespVO.class), pageArgs.toArray());
        return new PageResult<>(list, total);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long join(OrgMemberJoinReqVO reqVO) {
        Long operatorId = operator();
        Long tenantId = tenant();
        requireDept(reqVO.getDeptId());

        if (reqVO.getUserId() == null) {
            // 不授予任何角色：只创建账号并绑定部门
            if (!StringUtils.hasText(reqVO.getUsername()) || !StringUtils.hasText(reqVO.getPassword())
                    || !StringUtils.hasText(reqVO.getNickname())) {
                throw exception0(BAD_REQUEST.getCode(), "创建新成员需要账号、初始密码和昵称");
            }
            UserSaveReqVO createReq = new UserSaveReqVO();
            createReq.setUsername(reqVO.getUsername().trim());
            createReq.setPassword(reqVO.getPassword());
            createReq.setNickname(reqVO.getNickname().trim());
            createReq.setDeptId(reqVO.getDeptId());
            Long userId = adminUserService.createUser(createReq);
            // 单组织模式关闭租户拦截器时，平台 system_users 的 insert 不带 tenant_id（落库为默认 0）；
            // 统一归一到当前解析租户，后续按租户查询、授权与审计才可见。
            db.update("UPDATE system_users SET tenant_id=? WHERE id=? AND tenant_id=0", tenantId, userId);
            audit(tenantId, userId, "JOIN", operatorId, reqVO.getReason(), null,
                    deptJson(reqVO.getDeptId(), CommonStatusEnum.ENABLE.getStatus()), null, null);
            return userId;
        }

        Map<String, Object> user = lockUser(tenantId, reqVO.getUserId());
        if (user == null) {
            throw exception(NOT_FOUND);
        }
        Long oldDeptId = toLong(user.get("deptId"));
        Integer oldStatus = toInteger(user.get("status"));
        boolean enabled = CommonStatusEnum.isEnable(oldStatus);
        if (enabled && reqVO.getDeptId().equals(oldDeptId)) {
            return reqVO.getUserId(); // 幂等：已在目标部门
        }
        if (enabled && oldDeptId != null) {
            throw exception0(BAD_REQUEST.getCode(), "成员已在其它部门，请使用转组");
        }
        db.update("UPDATE system_users SET dept_id=?, status=?, updater=?, update_time=NOW() WHERE tenant_id=? AND id=? AND deleted=0",
                reqVO.getDeptId(), CommonStatusEnum.ENABLE.getStatus(), operatorId, tenantId, reqVO.getUserId());
        audit(tenantId, reqVO.getUserId(), "JOIN", operatorId, reqVO.getReason(),
                deptJson(oldDeptId, oldStatus), deptJson(reqVO.getDeptId(), CommonStatusEnum.ENABLE.getStatus()), null, null);
        return reqVO.getUserId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean transfer(OrgMemberTransferReqVO reqVO) {
        Long operatorId = operator();
        Long tenantId = tenant();
        requireDept(reqVO.getDeptId());
        Map<String, Object> user = lockUser(tenantId, reqVO.getUserId());
        if (user == null) {
            throw exception(NOT_FOUND);
        }
        Long oldDeptId = toLong(user.get("deptId"));
        Integer oldStatus = toInteger(user.get("status"));
        if (!CommonStatusEnum.isEnable(oldStatus)) {
            throw exception0(BAD_REQUEST.getCode(), "成员已离队，请先入队");
        }
        if (reqVO.getDeptId().equals(oldDeptId)) {
            return false; // 幂等：已在目标部门
        }
        db.update("UPDATE system_users SET dept_id=?, updater=?, update_time=NOW() WHERE tenant_id=? AND id=? AND deleted=0",
                reqVO.getDeptId(), operatorId, tenantId, reqVO.getUserId());
        audit(tenantId, reqVO.getUserId(), "TRANSFER", operatorId, reqVO.getReason(),
                deptJson(oldDeptId, oldStatus), deptJson(reqVO.getDeptId(), oldStatus), null, null);
        // 转组即时生效：撤销该成员现有访问令牌，强制重新登录并加载新部门/数据范围
        oauth2TokenService.removeAccessToken(reqVO.getUserId(), UserTypeEnum.ADMIN.getValue());
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean leave(OrgMemberLeaveReqVO reqVO) {
        Long operatorId = operator();
        Long tenantId = tenant();
        Map<String, Object> user = lockUser(tenantId, reqVO.getUserId());
        if (user == null) {
            throw exception(NOT_FOUND);
        }
        Long oldDeptId = toLong(user.get("deptId"));
        Integer oldStatus = toInteger(user.get("status"));
        if (!CommonStatusEnum.isEnable(oldStatus)) {
            return false; // 幂等：已离队，不重复入账
        }
        // 复用用户状态服务：内置管理员不可停用；停用同时撤销旧会话 Token
        adminUserService.updateUserStatus(reqVO.getUserId(), CommonStatusEnum.DISABLE.getStatus());
        audit(tenantId, reqVO.getUserId(), "LEAVE", operatorId, reqVO.getReason(),
                deptJson(oldDeptId, oldStatus), deptJson(oldDeptId, CommonStatusEnum.DISABLE.getStatus()), null, null);
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean handover(OrgMemberHandoverReqVO reqVO) {
        Long operatorId = operator();
        Long tenantId = tenant();
        if (count(ACTIVE_USER_SQL, tenantId, reqVO.getAssigneeUserId()) != 1) {
            throw exception0(BAD_REQUEST.getCode(), "接收人不存在、已离队或不在当前租户");
        }
        OrgMemberHandoverApi handoverApi = handoverApiProvider.getIfAvailable();
        if (handoverApi == null) {
            throw exception0(BAD_REQUEST.getCode(), "在途任务交接服务不可用");
        }
        OrgMemberHandoverReqDTO dto = new OrgMemberHandoverReqDTO();
        dto.setOperatorUserId(operatorId);
        dto.setTaskId(reqVO.getTaskId().trim());
        dto.setAssigneeUserId(reqVO.getAssigneeUserId());
        dto.setReason(reqVO.getReason());
        OrgMemberHandoverRespDTO result = handoverApi.handoverTask(dto);
        if (result == null || !Boolean.TRUE.equals(result.getChanged())) {
            return false; // 幂等：已是目标处理人
        }
        Long oldAssignee = result.getOldAssigneeUserId() != null ? result.getOldAssigneeUserId() : reqVO.getAssigneeUserId();
        audit(tenantId, oldAssignee, "HANDOVER", operatorId, reqVO.getReason(),
                "{\"assigneeUserId\":" + result.getOldAssigneeUserId() + "}",
                "{\"assigneeUserId\":" + reqVO.getAssigneeUserId() + "}",
                reqVO.getTaskId().trim(), result.getProcessInstanceId());
        return true;
    }

    @Override
    public PageResult<OrgMemberAuditRespVO> getAuditPage(Long userId, String action, Integer pageNo, Integer pageSize) {
        Long tenantId = tenant();
        operator();
        StringBuilder where = new StringBuilder(" WHERE tenant_id=?");
        List<Object> args = new ArrayList<>();
        args.add(tenantId);
        if (userId != null) {
            where.append(" AND user_id=?");
            args.add(userId);
        }
        if (StringUtils.hasText(action)) {
            where.append(" AND action=?");
            args.add(action.trim().toUpperCase());
        }
        Long total = db.queryForObject("SELECT COUNT(*) FROM foray_member_audit" + where, Long.class, args.toArray());
        if (total == null || total == 0) {
            return PageResult.empty(total == null ? 0L : total);
        }
        int size = pageSize == null ? 10 : pageSize;
        int no = pageNo == null ? 1 : pageNo;
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add(Math.multiplyExact(no - 1, size));
        List<OrgMemberAuditRespVO> list = db.query("SELECT id,user_id AS userId,action,operator_id AS operatorId,reason,"
                        + "before_value AS beforeValue,after_value AS afterValue,task_id AS taskId,"
                        + "process_instance_id AS processInstanceId,create_time AS createTime FROM foray_member_audit"
                        + where + " ORDER BY id DESC LIMIT ? OFFSET ?",
                new BeanPropertyRowMapper<>(OrgMemberAuditRespVO.class), pageArgs.toArray());
        return new PageResult<>(list, total);
    }

    private Map<String, Object> lockUser(long tenantId, Long userId) {
        List<Map<String, Object>> rows = db.queryForList(LOCK_USER_SQL, tenantId, userId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static Long toLong(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }

    private static Integer toInteger(Object value) {
        return value == null ? null : ((Number) value).intValue();
    }

}
