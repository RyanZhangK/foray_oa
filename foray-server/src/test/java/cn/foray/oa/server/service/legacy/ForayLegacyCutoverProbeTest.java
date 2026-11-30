package cn.foray.oa.server.service.legacy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import cn.foray.oa.server.controller.admin.legacy.vo.ForayLegacyReadonlyRespVO;
import cn.foray.oa.server.dal.dataobject.legacy.ForayLegacyCutoverDO;
import cn.foray.oa.server.dal.mysql.legacy.ForayLegacyCutoverMapper;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import java.lang.reflect.Field;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 探针的「默认放行」契约。
 *
 * <p>这是整个阶段 5 里唯一一条「错了就会让人干不了活」的逻辑：
 * 探针说 {@code readOnly = true}，旧门户就把写入入口置灰。如果它误判成 true，
 * 这个人在新系统还没演练完的时候，两个系统都不给他写——直接卡死。
 *
 * <p>反过来误判成 false 的代价只是「他还能用旧门户」，数据不会错，
 * 顶多晚一点切完。所以这里的每一条断言都在守同一个方向：<b>拿不准就放行</b>。
 *
 * <p>用 Mockito 的假 mapper 而不是起 Spring 上下文：这条逻辑的边界条件全在
 * 「台账返回什么 / 台账抛什么」上，用假对象比真库更能把这些边界穷举出来。
 */
class ForayLegacyCutoverProbeTest {

    private ForayLegacyCutoverServiceImpl service;
    private ForayLegacyCutoverMapper mapper;

    @BeforeEach
    void setUp() throws Exception {
        service = new ForayLegacyCutoverServiceImpl();
        mapper = mock(ForayLegacyCutoverMapper.class);
        inject("cutoverMapper", mapper);
        inject("adminUserService", mock(AdminUserService.class));
    }

    private void inject(String fieldName, Object value) throws Exception {
        Field field = ForayLegacyCutoverServiceImpl.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(service, value);
    }

    private void latestIs(ForayLegacyCutoverDO row) {
        when(mapper.selectLatestByUserId(any())).thenReturn(row);
    }

    private static ForayLegacyCutoverDO cutover(Boolean value, String batchNo) {
        ForayLegacyCutoverDO row = new ForayLegacyCutoverDO();
        row.setUserId(285L);
        row.setCutover(value);
        row.setBatchNo(batchNo);
        return row;
    }

    @Test
    @DisplayName("台账里没有这个人 → 放行")
    void neverCutMeansOpen() {
        latestIs(null);
        ForayLegacyReadonlyRespVO resp = service.probe(285L);
        assertFalse(resp.getReadOnly(), "从未切过的人必须放行");
        assertTrue(resp.getReason() != null && !resp.getReason().isBlank(),
                "必须给旧门户一句可直接展示的话，不让它自己拼");
    }

    @Test
    @DisplayName("最新一行是 false → 放行（被反悔回退过）")
    void rolledBackMeansOpen() {
        latestIs(cutover(false, "rel-1"));
        assertFalse(service.probe(285L).getReadOnly());
    }

    @Test
    @DisplayName("最新一行是 true → 只读，并带上批次号")
    void cutOverMeansReadonly() {
        latestIs(cutover(true, "rel-1"));
        ForayLegacyReadonlyRespVO resp = service.probe(285L);
        assertTrue(resp.getReadOnly());
        assertEquals("rel-1", resp.getBatchNo(), "批次号要跟着返回，事故排查时靠它定位是哪一批");
    }

    @Test
    @DisplayName("台账查询抛异常 → 放行（宁可漏切，不可误切）")
    void mapperFailureMeansOpen() {
        when(mapper.selectLatestByUserId(any())).thenThrow(new IllegalStateException("模拟数据库不可用"));
        ForayLegacyReadonlyRespVO resp = service.probe(285L);
        assertFalse(resp.getReadOnly(),
                "查台账失败时若返回只读，用户会在新系统没准备好时被两个系统同时挡住");
        assertTrue(resp.getReason().contains("按未切换处理"));
    }

    @Test
    @DisplayName("旧门户没传 userId → 放行，而不是一律拦下")
    void missingUserIdMeansOpen() {
        latestIs(cutover(true, "rel-1"));
        ForayLegacyReadonlyRespVO resp = service.probe(null);
        assertFalse(resp.getReadOnly(), "参数缺失是旧门户的调用问题，不该由用户承担");
        assertTrue(resp.getReason().contains("缺少用户编号"));
    }

    @Test
    @DisplayName("cutover 为 null 不当成 true")
    void nullCutoverIsNotReadonly() {
        latestIs(cutover(null, "rel-1"));
        assertFalse(service.probe(285L).getReadOnly(),
                "Boolean 的 null 若走自动拆箱或三元误判，就会凭空把人切成只读");
    }

    @Test
    @DisplayName("台账列表在用户已被删除时不炸")
    void listSurvivesDeletedUser() {
        ForayLegacyCutoverDO row = cutover(true, "rel-1");
        row.setId(1L);
        when(mapper.selectListRecent()).thenReturn(java.util.List.of(row));
        when(mapper.selectLatestByUserId(any())).thenReturn(row);
        AdminUserService userService = (AdminUserService) get("adminUserService");
        when(userService.getUser(285L)).thenThrow(new IllegalStateException("用户已删除"));
        var rows = service.list();
        assertEquals(1, rows.size(), "用户被删了不该让整个台账打不开");
        assertEquals(285L, rows.get(0).getUserId());
    }

    private Object get(String fieldName) {
        try {
            Field field = ForayLegacyCutoverServiceImpl.class.getDeclaredField(fieldName);
            field.setAccessible(true);
            return field.get(service);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}