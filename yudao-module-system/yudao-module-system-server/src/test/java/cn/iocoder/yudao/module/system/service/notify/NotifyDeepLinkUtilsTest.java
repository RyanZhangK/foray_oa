package cn.iocoder.yudao.module.system.service.notify;

import cn.iocoder.yudao.module.system.dal.dataobject.notify.NotifyMessageDO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * OA-18 深链白名单：非法组合一律清空，读取历史脏数据不抛异常
 */
class NotifyDeepLinkUtilsTest {

    @Test
    void validCombinationsAreKept() {
        NotifyMessageDO notice = message("NOTICE", "NOTICE", "42");
        NotifyDeepLinkUtils.sanitize(notice);
        assertEquals("NOTICE", notice.getBusinessType());
        assertEquals("42", notice.getBusinessId());

        NotifyMessageDO request = message("REQUEST", "REQUEST", "7");
        NotifyDeepLinkUtils.sanitize(request);
        assertEquals("REQUEST", request.getBusinessType());
        assertEquals("7", request.getBusinessId());

        NotifyMessageDO process = message("PROCESS_INSTANCE", "PROCESS_INSTANCE", "proc-inst-1");
        NotifyDeepLinkUtils.sanitize(process);
        assertEquals("PROCESS_INSTANCE", process.getBusinessType());
        assertEquals("proc-inst-1", process.getBusinessId());

        // OA-28 资金归还通知：数字业务编号 + TODO 分类保留
        NotifyMessageDO finance = message("TODO", "FINANCE_REPAYMENT", "128");
        NotifyDeepLinkUtils.sanitize(finance);
        assertEquals("TODO", finance.getCategory());
        assertEquals("FINANCE_REPAYMENT", finance.getBusinessType());
        assertEquals("128", finance.getBusinessId());
    }

    @Test
    void invalidCombinationsAreClearedWithoutThrowing() {
        // 未知业务类型
        NotifyMessageDO unknownType = message("NOTICE", "ADMIN_USER", "1");
        NotifyDeepLinkUtils.sanitize(unknownType);
        assertNull(unknownType.getBusinessType());
        assertNull(unknownType.getBusinessId());

        // 数字类业务不接受非数字 / 前导 0
        NotifyMessageDO requestBad = message("REQUEST", "REQUEST", "not-a-number");
        NotifyDeepLinkUtils.sanitize(requestBad);
        assertNull(requestBad.getBusinessType());
        assertNull(requestBad.getBusinessId());
        NotifyMessageDO leadingZero = message("REQUEST", "REQUEST", "007");
        NotifyDeepLinkUtils.sanitize(leadingZero);
        assertNull(leadingZero.getBusinessId(), "前导 0 不是合法编号");
        NotifyMessageDO pathInjection = message("NOTICE", "NOTICE", "1/../2");
        NotifyDeepLinkUtils.sanitize(pathInjection);
        assertNull(pathInjection.getBusinessId());

        // 流程实例只接受固定字符集与长度
        NotifyMessageDO processBad = message("PROCESS_INSTANCE", "PROCESS_INSTANCE", "a b");
        NotifyDeepLinkUtils.sanitize(processBad);
        assertNull(processBad.getBusinessType());
        assertNull(processBad.getBusinessId());

        // 历史消息 category 缺失或未知不清库，只在读取时置空
        NotifyMessageDO legacy = message(null, null, null);
        NotifyDeepLinkUtils.sanitize(legacy);
        assertNull(legacy.getCategory());
        NotifyMessageDO badCategory = message("HACK", "NOTICE", "1");
        NotifyDeepLinkUtils.sanitize(badCategory);
        assertNull(badCategory.getCategory());
        assertEquals("NOTICE", badCategory.getBusinessType(), "分类与深链独立清洗");

        // 空对象安全
        NotifyDeepLinkUtils.sanitize(null);
    }

    @Test
    void writeSideSanitizeReturnsNullPairForInvalidInput() {
        assertArrayEquals(new String[]{"NOTICE", "5"}, NotifyDeepLinkUtils.sanitizeBusiness("NOTICE", "5"));
        assertArrayEquals(new String[]{"PROCESS_INSTANCE", "inst-1"},
                NotifyDeepLinkUtils.sanitizeBusiness("PROCESS_INSTANCE", "inst-1"));
        assertArrayEquals(new String[]{null, null}, NotifyDeepLinkUtils.sanitizeBusiness("PROCESS_INSTANCE", "1/2"));
        assertArrayEquals(new String[]{null, null}, NotifyDeepLinkUtils.sanitizeBusiness("REQUEST", "abc"));
        assertArrayEquals(new String[]{null, null}, NotifyDeepLinkUtils.sanitizeBusiness(null, "1"));
        assertArrayEquals(new String[]{null, null}, NotifyDeepLinkUtils.sanitizeBusiness("NOTICE", null));

        // 资金归还深链只接受正整数编号，非法/前导 0 一律清空
        assertArrayEquals(new String[]{"FINANCE_REPAYMENT", "128"},
                NotifyDeepLinkUtils.sanitizeBusiness("FINANCE_REPAYMENT", "128"));
        assertArrayEquals(new String[]{null, null}, NotifyDeepLinkUtils.sanitizeBusiness("FINANCE_REPAYMENT", "0128"));
        assertArrayEquals(new String[]{null, null}, NotifyDeepLinkUtils.sanitizeBusiness("FINANCE_REPAYMENT", "1/../2"));
    }

    private static NotifyMessageDO message(String category, String businessType, String businessId) {
        NotifyMessageDO message = new NotifyMessageDO();
        message.setCategory(category);
        message.setBusinessType(businessType);
        message.setBusinessId(businessId);
        return message;
    }

}
