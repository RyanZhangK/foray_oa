package cn.foray.oa.server.service.audit;

import cn.foray.oa.server.controller.admin.audit.vo.ForayAuditLogPageReqVO;
import cn.foray.oa.server.controller.admin.audit.vo.ForayAuditLogRespVO;
import cn.foray.oa.server.controller.admin.audit.vo.ForayAuditRestoreRespVO;
import cn.foray.oa.server.dal.dataobject.audit.ForayAuditLogDO;
import cn.foray.oa.server.dal.mysql.audit.ForayAuditLogMapper;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.foray.oa.server.service.audit.ForayAuditErrorCodes.AUDIT_LOG_NOT_EXISTS;
import static cn.foray.oa.server.service.audit.ForayAuditErrorCodes.AUDIT_RESTORE_NOTHING_TO_RESTORE;
import static cn.foray.oa.server.service.audit.ForayAuditErrorCodes.AUDIT_RESTORE_NOT_SUPPORTED;
import static cn.foray.oa.server.service.audit.ForayAuditErrorCodes.AUDIT_RESTORE_SNAPSHOT_INVALID;
import static cn.foray.oa.server.service.audit.ForayAuditErrorCodes.AUDIT_RESTORE_TARGET_NOT_FOUND;

/**
 * 审计查询与恢复实现。
 *
 * <p>恢复为什么用 {@link JdbcTemplate} 而不是各域自己的 Mapper：
 * 恢复要写的是<b>别的域的表</b>（采购单、任务、偏好），借它们的 Mapper 就得反向往服务层
 * 反向依赖，而那些 Mapper 的写方法夹带校验、状态机、事件，恢复场景一律不该触发。
 * 这里只做「按列名写回一个值」，白名单保证落点固定且字段封闭。
 *
 * <p>白名单是<b>代码里的常量</b>，不是数据库配置：能被恢复的字段集合是一个安全边界，
 * 它必须随代码评审走，不能靠线上改一行数据就被打开。
 */
@Slf4j
@Service
public class ForayAuditServiceImpl implements ForayAuditService {

    /**
     * 可恢复动作 → 落点。
     *
     * @param table     目标表
     * @param keyColumn 目标主键列
     * @param fields    快照 JSON 的键 → 表列名（只允许写这些列）
     */
    private record RestoreSpec(String table, String keyColumn, Map<String, String> fields) {
    }

    private static final Map<String, RestoreSpec> RESTORE_WHITELIST = Map.of(
            "procurement.leader_approval", new RestoreSpec("foray_procurement", "id",
                    ordered("leaderApproval", "leader_approval")),
            "task.exec_status", new RestoreSpec("foray_task", "id",
                    ordered("execStatus", "exec_status")),
            "preference.update", new RestoreSpec("foray_user_preference", "user_id",
                    ordered("theme", "theme", "density", "density", "motion", "motion",
                            "workbenchLayout", "workbench_layout", "noticePrefs", "notice_prefs"))
    );

    @Resource
    private ForayAuditLogMapper auditLogMapper;

    @Resource
    private JdbcTemplate jdbcTemplate;

    @Resource
    private ForayAuditRecorder auditRecorder;

    @Override
    public PageResult<ForayAuditLogRespVO> getAuditLogPage(ForayAuditLogPageReqVO reqVO) {
        PageResult<ForayAuditLogDO> page = auditLogMapper.selectPage(reqVO);
        List<ForayAuditLogRespVO> list = new ArrayList<>(page.getList().size());
        for (ForayAuditLogDO logDO : page.getList()) {
            list.add(buildRespVO(logDO));
        }
        return new PageResult<>(list, page.getTotal());
    }

    @Override
    public boolean isRestorable(String action) {
        return action != null && RESTORE_WHITELIST.containsKey(action);
    }

    @Override
    public ForayAuditRestoreRespVO restore(Long id) {
        ForayAuditLogDO source = id == null ? null : auditLogMapper.selectById(id);
        if (source == null) {
            throw new ServiceException(AUDIT_LOG_NOT_EXISTS);
        }
        RestoreSpec spec = RESTORE_WHITELIST.get(source.getAction());
        if (spec == null) {
            // 明确告诉调用方「这条不支持」，而不是假装成功。
            throw new ServiceException(AUDIT_RESTORE_NOT_SUPPORTED);
        }
        Long targetId = source.getTargetId();
        if (targetId == null) {
            throw new ServiceException(AUDIT_RESTORE_TARGET_NOT_FOUND);
        }
        Map<String, Object> before = parseSnapshot(source.getBeforeJson());

        // 1. 只写「快照里有、白名单里有」的字段：多一个字段都不更新，避免把整行刷回旧值。
        Map<String, Object> restored = new LinkedHashMap<>();
        for (Map.Entry<String, String> field : spec.fields().entrySet()) {
            if (before.containsKey(field.getKey())) {
                restored.put(field.getKey(), before.get(field.getKey()));
            }
        }
        if (restored.isEmpty()) {
            throw new ServiceException(AUDIT_RESTORE_NOTHING_TO_RESTORE);
        }

        // 2. 先读当前值，作为这次恢复的 before 快照。
        List<String> columns = new ArrayList<>(new LinkedHashSet<>(spec.fields().values()));
        String selectSql = "SELECT " + String.join(", ", columns)
                + " FROM " + spec.table() + " WHERE " + spec.keyColumn() + " = ? AND deleted = 0 LIMIT 1";
        List<Map<String, Object>> currentRows = jdbcTemplate.queryForList(selectSql, targetId);
        if (currentRows.isEmpty()) {
            throw new ServiceException(AUDIT_RESTORE_TARGET_NOT_FOUND);
        }
        Map<String, Object> currentSnapshot = toSnapshot(currentRows.get(0), spec);

        // 3. 写回。
        List<Object> args = new ArrayList<>();
        StringBuilder setClause = new StringBuilder();
        List<String> restoredKeys = new ArrayList<>(restored.keySet());
        for (String jsonKey : restoredKeys) {
            if (setClause.length() > 0) {
                setClause.append(", ");
            }
            setClause.append(spec.fields().get(jsonKey)).append(" = ?");
            args.add(normalize(restored.get(jsonKey)));
        }
        args.add(targetId);
        String updateSql = "UPDATE " + spec.table() + " SET " + setClause
                + " WHERE " + spec.keyColumn() + " = ? AND deleted = 0";
        int affected = jdbcTemplate.update(updateSql, args.toArray());
        if (affected == 0) {
            // 主记录在选择与更新之间被删掉了：不谎报成功。
            throw new ServiceException(AUDIT_RESTORE_TARGET_NOT_FOUND);
        }

        // 4. 恢复动作本身也进审计（新记录，不改原日志）。
        String restoreAction = source.getAction() + ".restore";
        auditRecorder.record(restoreAction, source.getTargetType(), targetId,
                currentSnapshot, restored);

        ForayAuditRestoreRespVO respVO = new ForayAuditRestoreRespVO();
        respVO.setSourceLogId(source.getId());
        respVO.setAction(source.getAction());
        respVO.setTargetId(targetId);
        respVO.setRestoredFields(String.join(",", restoredKeys));
        respVO.setRestoreLogId(latestRestoreLogId(targetId, restoreAction));
        return respVO;
    }

    /**
     * 查回刚写的那条 restore 日志 id。
     *
     * <p>为了回给前端一个「这次恢复的凭据」，重新查一次：失败不影响恢复结果，
     * 所以允许返回 null（前端不展示编号而已）。
     */
    private Long latestRestoreLogId(Long targetId, String restoreAction) {
        try {
            ForayAuditLogPageReqVO reqVO = new ForayAuditLogPageReqVO();
            reqVO.setAction(restoreAction);
            reqVO.setPageNo(1);
            reqVO.setPageSize(1);
            PageResult<ForayAuditLogDO> page = auditLogMapper.selectPage(reqVO);
            return page.getList().isEmpty() ? null : page.getList().get(0).getId();
        } catch (Exception ex) {
            log.warn("[latestRestoreLogId][targetId({}) 查询恢复日志失败]", targetId, ex);
            return null;
        }
    }

    private ForayAuditLogRespVO buildRespVO(ForayAuditLogDO logDO) {
        ForayAuditLogRespVO vo = new ForayAuditLogRespVO();
        vo.setId(logDO.getId());
        vo.setAction(logDO.getAction());
        vo.setTargetType(logDO.getTargetType());
        vo.setTargetId(logDO.getTargetId());
        vo.setBeforeJson(logDO.getBeforeJson());
        vo.setAfterJson(logDO.getAfterJson());
        vo.setOperatorId(logDO.getOperatorId());
        vo.setOperatorName(logDO.getOperatorName());
        vo.setIp(logDO.getIp());
        vo.setCreateTime(logDO.getCreateTime());
        vo.setRestorable(isRestorable(logDO.getAction()));
        return vo;
    }

    private Map<String, Object> parseSnapshot(String json) {
        if (json == null || json.isBlank()) {
            throw new ServiceException(AUDIT_RESTORE_SNAPSHOT_INVALID);
        }
        try {
            Map<String, Object> map = JsonUtils.parseMap(json);
            if (map == null) {
                throw new ServiceException(AUDIT_RESTORE_SNAPSHOT_INVALID);
            }
            return map;
        } catch (ServiceException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ServiceException(AUDIT_RESTORE_SNAPSHOT_INVALID);
        }
    }

    /** 把库里的当前行按「快照键名」倒推出来，作为恢复动作的 before。 */
    private Map<String, Object> toSnapshot(Map<String, Object> row, RestoreSpec spec) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        for (Map.Entry<String, String> field : spec.fields().entrySet()) {
            Object value = row.get(field.getValue());
            if (value == null) {
                // MySQL 驱动把小写列名返回成大写/小写都有可能，兜一次大小写不敏感查找。
                value = lookupIgnoreCase(row, field.getValue());
            }
            if (value != null) {
                snapshot.put(field.getKey(), normalize(value));
            }
        }
        return snapshot;
    }

    private Object lookupIgnoreCase(Map<String, Object> row, String column) {
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(column)) {
                return entry.getValue();
            }
        }
        return null;
    }

    /**
     * 归一化：MySQL 的 {@code BIT(1)} 在不同驱动下会以 {@code byte[]} 或 {@code Boolean} 返回，
     * 统一成布尔值，否则写回去时类型对不上、快照里还会出现一串数字。
     */
    private Object normalize(Object value) {
        if (value instanceof byte[] bytes) {
            if (bytes.length == 1) {
                return bytes[0] != 0;
            }
            return new String(bytes);
        }
        return value;
    }

    /** 构造有序 Map（{@code Map.of} 不保证顺序，而这里要按声明顺序生成 UPDATE 列）。 */
    private static Map<String, String> ordered(String... keyValues) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(keyValues[i], keyValues[i + 1]);
        }
        return Collections.unmodifiableMap(map);
    }

    /** 供测试与文档引用：当前白名单动作集合。 */
    public static Set<String> restorableActions() {
        return Collections.unmodifiableSet(RESTORE_WHITELIST.keySet());
    }

}