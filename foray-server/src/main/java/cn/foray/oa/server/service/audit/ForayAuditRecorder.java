package cn.foray.oa.server.service.audit;

import cn.foray.oa.server.dal.dataobject.audit.ForayAuditLogDO;
import cn.foray.oa.server.dal.mysql.audit.ForayAuditLogMapper;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.common.util.servlet.ServletUtils;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 审计埋点器。
 *
 * <p>给各业务域调用的唯一入口。三条硬约定：
 * <ol>
 *   <li><b>绝不抛异常</b>：审计写失败不能让业务回滚。业务是「用户要办的事」，
 *       审计是「事后要查的账」；为了记账把办事的人卡死是本末倒置。
 *       失败只打 WARN，日志里带 action/targetId，出问题能反查。</li>
 *   <li><b>快照用 Map/POJO 传进来</b>，由这里统一序列化，业务代码不拼 JSON 字符串。</li>
 *   <li><b>操作者与 IP 自动取</b>：从安全上下文和当前请求里读，业务不用关心。
 *       无登录上下文（Job、系统补算）时用 {@link #recordSystem} 显式传操作者。</li>
 * </ol>
 *
 * <p>接入方式（各域自行调用，本类不改别人的文件）：
 * <pre>{@code
 * // 采购批复（service/procurement）
 * auditRecorder.record("procurement.leader_approval", "procurement", id,
 *         Map.of("leaderApproval", oldFlag), Map.of("leaderApproval", newFlag));
 *
 * // 角色授权（service 内改动角色-菜单关系处）
 * auditRecorder.record("role.grant", "role", roleId,
 *         Map.of("menuIds", beforeIds), Map.of("menuIds", afterIds));
 *
 * // 通知发布（已在 ForayNoticeServiceImpl 接好）
 * auditRecorder.record("notice.publish", "notice", noticeId, null, Map.of("title", title, "receiverCount", n));
 *
 * // 偏好更新（已在 ForayPreferenceServiceImpl 接好）
 * auditRecorder.record("preference.update", "user_preference", userId, before, after);
 * }</pre>
 */
@Slf4j
@Component
public class ForayAuditRecorder {

    /** 系统身份：Job / 定时任务写入时的 operatorId 占位。 */
    public static final long SYSTEM_OPERATOR_ID = 0L;

    @Resource
    private ForayAuditLogMapper auditLogMapper;

    @Resource
    private AdminUserService adminUserService;

    /**
     * 记录一条审计，操作者取自当前登录上下文。
     *
     * @param action     动作标识，如 {@code notice.publish}
     * @param targetType 目标类型，如 {@code notice}
     * @param targetId   目标主键，可为空
     * @param before     变更前快照，可为空（新建）
     * @param after      变更后快照，可为空（删除）
     */
    public void record(String action, String targetType, Long targetId, Object before, Object after) {
        Long operatorId = SecurityFrameworkUtils.getLoginUserId();
        doRecord(action, targetType, targetId, before, after,
                operatorId == null ? SYSTEM_OPERATOR_ID : operatorId, resolveIp());
    }

    /**
     * 记录一条审计，并显式指定操作者（Job、跨域代理场景）。
     */
    public void recordAs(String action, String targetType, Long targetId,
                         Object before, Object after, Long operatorId) {
        doRecord(action, targetType, targetId, before, after,
                operatorId == null ? SYSTEM_OPERATOR_ID : operatorId,
                SecurityFrameworkUtils.getLoginUserId() == null ? null : resolveIp());
    }

    /**
     * 系统动作审计（无登录上下文）。
     */
    public void recordSystem(String action, String targetType, Long targetId, Object before, Object after) {
        doRecord(action, targetType, targetId, before, after, SYSTEM_OPERATOR_ID, null);
    }

    /**
     * 真正落库。所有异常在这里被吞掉——见类注释第 1 条。
     */
    void doRecord(String action, String targetType, Long targetId, Object before, Object after,
                  Long operatorId, String ip) {
        try {
            if (action == null || action.isBlank()) {
                return;
            }
            ForayAuditLogDO logDO = new ForayAuditLogDO();
            logDO.setAction(action);
            logDO.setTargetType(targetType);
            logDO.setTargetId(targetId);
            logDO.setBeforeJson(toJson(before));
            logDO.setAfterJson(toJson(after));
            logDO.setOperatorId(operatorId);
            logDO.setOperatorName(resolveOperatorName(operatorId));
            logDO.setIp(ip);
            auditLogMapper.insert(logDO);
        } catch (Exception ex) {
            // 审计失败不影响业务：这里刻意只 WARN，不 rethrow。
            log.warn("[doRecord][action({}) targetType({}) targetId({}) 写审计失败，业务已忽略]",
                    action, targetType, targetId, ex);
        }
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String text) {
            return text;
        }
        return JsonUtils.toJsonString(value);
    }

    /**
     * 取操作者名称快照。查询失败按空处理——名字是给人看的，查不到不该挡住写入。
     */
    private String resolveOperatorName(Long operatorId) {
        if (operatorId == null) {
            return null;
        }
        if (operatorId == SYSTEM_OPERATOR_ID) {
            return "system";
        }
        try {
            AdminUserDO user = adminUserService.getUser(operatorId);
            return user == null ? null : user.getNickname();
        } catch (Exception ex) {
            log.warn("[resolveOperatorName][userId({}) 查询失败]", operatorId, ex);
            return null;
        }
    }

    /**
     * 取请求来源 IP。没有请求上下文（Job、异步线程）时返回 null，
     * {@code ServletUtils} 在没有上下文时会抛，所以必须包起来。
     */
    private String resolveIp() {
        try {
            return ServletUtils.getClientIP();
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * 便于调用方构造「只改了一个字段」的快照：省略 null 值。
     *
     * <p>不用 {@code Map.of} 是因为它会拒绝 null，而快照里「原来是空」是最常见的情况。
     */
    public static Map<String, Object> snapshot(Object... keyValues) {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }

}