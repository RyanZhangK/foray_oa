package cn.iocoder.yudao.module.system.service.notify;

import cn.iocoder.yudao.module.system.dal.dataobject.notify.NotifyMessageDO;
import cn.iocoder.yudao.module.system.enums.notify.NotifyMessageBusinessTypeEnum;
import cn.iocoder.yudao.module.system.enums.notify.NotifyMessageCategoryEnum;

import java.util.regex.Pattern;

/**
 * OA-18 站内信分类 / 深链白名单清洗
 *
 * <p>只允许白名单业务类型与固定编号格式，避免历史脏数据或人工改库把任意路径带给前端；
 * 深链只是跳转线索，进入业务页面后仍由业务接口校验权限。
 */
public final class NotifyDeepLinkUtils {

    private static final Pattern NUMERIC_ID = Pattern.compile("^[1-9]\\d{0,18}$");
    private static final Pattern FLOWABLE_ID = Pattern.compile("^[\\w-]{1,64}$");

    private NotifyDeepLinkUtils() {
    }

    /**
     * 清洗深链；非法组合时置空，不抛异常（读取历史数据永不失败）
     */
    public static void sanitize(NotifyMessageDO message) {
        if (message == null) {
            return;
        }
        sanitizeCategory(message);
        sanitizeBusiness(message);
    }

    public static void sanitizeCategory(NotifyMessageDO message) {
        if (NotifyMessageCategoryEnum.of(message.getCategory()) == null) {
            message.setCategory(null);
        }
    }

    public static void sanitizeBusiness(NotifyMessageDO message) {
        NotifyMessageBusinessTypeEnum type = NotifyMessageBusinessTypeEnum.of(message.getBusinessType());
        String id = message.getBusinessId();
        boolean valid = type != null && id != null
                && (type == NotifyMessageBusinessTypeEnum.PROCESS_INSTANCE
                ? FLOWABLE_ID.matcher(id).matches() : NUMERIC_ID.matcher(id).matches());
        if (!valid) {
            message.setBusinessType(null);
            message.setBusinessId(null);
        }
    }

    /**
     * 校验并清洗写入事件的深链；返回 {businessType, businessId}，非法时均为 null
     */
    public static String[] sanitizeBusiness(String businessType, String businessId) {
        NotifyMessageBusinessTypeEnum type = NotifyMessageBusinessTypeEnum.of(businessType);
        boolean valid = type != null && businessId != null
                && (type == NotifyMessageBusinessTypeEnum.PROCESS_INSTANCE
                ? FLOWABLE_ID.matcher(businessId).matches() : NUMERIC_ID.matcher(businessId).matches());
        return valid ? new String[]{type.getType(), businessId} : new String[]{null, null};
    }

}
