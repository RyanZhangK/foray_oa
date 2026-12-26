package cn.iocoder.yudao.module.system.enums.notify;

import cn.hutool.core.util.StrUtil;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 站内信业务深链类型白名单（OA-18）
 *
 * <p>只允许跳转到白名单业务页面，且进入业务页面时业务接口会再次校验当前用户权限；
 * 站内信里的 businessId 只是线索，不是访问凭证。
 */
@Getter
@AllArgsConstructor
public enum NotifyMessageBusinessTypeEnum {

    /** 公告详情 */
    NOTICE("NOTICE"),
    /** 假勤申请详情 */
    REQUEST("REQUEST"),
    /** 流程实例详情（审批中心） */
    PROCESS_INSTANCE("PROCESS_INSTANCE"),
    /** 采购资金归还详情 */
    FINANCE_REPAYMENT("FINANCE_REPAYMENT");

    private final String type;

    public static NotifyMessageBusinessTypeEnum of(String type) {
        if (StrUtil.isBlank(type)) {
            return null;
        }
        for (NotifyMessageBusinessTypeEnum value : values()) {
            if (value.type.equals(type)) {
                return value;
            }
        }
        return null;
    }

}
