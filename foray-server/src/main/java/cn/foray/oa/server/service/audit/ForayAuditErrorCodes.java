package cn.foray.oa.server.service.audit;

import cn.iocoder.yudao.framework.common.exception.ErrorCode;

/**
 * 操作审计错误码（段位 {@code 1_100_010_xxx}）。
 */
public interface ForayAuditErrorCodes {

    /** 日志不存在。 */
    ErrorCode AUDIT_LOG_NOT_EXISTS = new ErrorCode(1_100_010_001, "审计日志不存在");

    /** 白名单之外的动作一律拒绝恢复。 */
    ErrorCode AUDIT_RESTORE_NOT_SUPPORTED = new ErrorCode(1_100_010_002, "该动作不支持恢复");

    /** 目标记录已不存在（被删除或主键失效）。 */
    ErrorCode AUDIT_RESTORE_TARGET_NOT_FOUND = new ErrorCode(1_100_010_003, "目标记录已不存在，无法恢复");

    /** 快照缺失或不是合法 JSON 对象。 */
    ErrorCode AUDIT_RESTORE_SNAPSHOT_INVALID = new ErrorCode(1_100_010_004, "变更前快照不可用，无法恢复");

    /** 快照里没有任何可写回的字段。 */
    ErrorCode AUDIT_RESTORE_NOTHING_TO_RESTORE = new ErrorCode(1_100_010_005, "快照中没有可恢复的字段");

}