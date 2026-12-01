package cn.foray.oa.server.service.preference;

import static cn.foray.oa.server.service.preference.ForayPreferenceErrorCodes.PREFERENCE_LAYOUT_INVALID;
import static cn.foray.oa.server.service.preference.ForayPreferenceErrorCodes.PREFERENCE_THEME_INVALID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import cn.iocoder.yudao.framework.common.exception.ErrorCode;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 偏好取值的校验与「部分更新」语义测试。
 *
 * <p>两条语义单独钉死，因为它们的错误表现都是「安静地不对」：
 * <ul>
 *   <li>白名单之外的取值必须报错，而不是落库——拼错的 {@code "drak"} 落库后表现为
 *       「这个人的主题不生效」，排查要从数据库里看才发现；</li>
 *   <li>{@code null} 是「这次不修改」，空串是「清空」——两者混同的后果是
 *       只改主题的一次请求顺手把工作台布局也清掉了。</li>
 * </ul>
 */
class ForayPreferenceValidatorTest {

    private final ForayPreferenceServiceImpl service = new ForayPreferenceServiceImpl();

    private static final Set<String> THEMES = Set.of("dark", "light");

    @Test
    @DisplayName("枚举白名单：合法值原样返回（含两端空白）")
    void normalizeEnum_acceptsAllowed() {
        assertEquals("dark", service.normalizeEnum("dark", THEMES, PREFERENCE_THEME_INVALID));
        assertEquals("light", service.normalizeEnum("  light  ", THEMES, PREFERENCE_THEME_INVALID));
    }

    @Test
    @DisplayName("枚举白名单：null 表示不修改，空串也不修改（不是清空）")
    void normalizeEnum_nullAndBlank() {
        assertNull(service.normalizeEnum(null, THEMES, PREFERENCE_THEME_INVALID));
        assertNull(service.normalizeEnum("   ", THEMES, PREFERENCE_THEME_INVALID));
    }

    @Test
    @DisplayName("枚举白名单：非法值抛业务错误码")
    void normalizeEnum_rejectsUnknown() {
        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.normalizeEnum("drak", THEMES, PREFERENCE_THEME_INVALID));
        assertEquals(PREFERENCE_THEME_INVALID.getCode(), ex.getCode());
        // 大小写敏感：前端只认小写字面量。
        assertThrows(ServiceException.class,
                () -> service.normalizeEnum("Dark", THEMES, PREFERENCE_THEME_INVALID));
    }

    @Test
    @DisplayName("JSON 字段：null 不修改、空串清空、合法 JSON 原样保留")
    void normalizeJson_nullBlankValid() {
        assertNull(service.normalizeJson(null, true, PREFERENCE_LAYOUT_INVALID));
        assertNull(service.normalizeJson("  ", true, PREFERENCE_LAYOUT_INVALID));
        assertEquals("{\"cards\":[\"my-week\"]}",
                service.normalizeJson(" {\"cards\":[\"my-week\"]} ", true, PREFERENCE_LAYOUT_INVALID));
    }

    @Test
    @DisplayName("JSON 字段：布局必须是对象，坏 JSON 与裸数组都拒绝")
    void normalizeJson_rejectsBadShape() {
        assertThrows(ServiceException.class,
                () -> service.normalizeJson("{not json}", true, PREFERENCE_LAYOUT_INVALID));
        // 布局按对象校验：数组虽然也是合法 JSON，但不是前端约定的结构。
        assertThrows(ServiceException.class,
                () -> service.normalizeJson("[1,2]", true, PREFERENCE_LAYOUT_INVALID));
    }

    @Test
    @DisplayName("JSON 字段：通知偏好允许任意合法 JSON（对象/数组均可）")
    void normalizeJson_noticePrefsAcceptsAny() {
        assertEquals("[1,2]", service.normalizeJson("[1,2]", false, PREFERENCE_LAYOUT_INVALID));
        assertEquals("{\"notice\":true}",
                service.normalizeJson("{\"notice\":true}", false, PREFERENCE_LAYOUT_INVALID));
        assertThrows(ServiceException.class,
                () -> service.normalizeJson("{oops", false, PREFERENCE_LAYOUT_INVALID));
    }

    @Test
    @DisplayName("默认值常量与 02-visual 的深色基线一致")
    void defaults_matchVisualBaseline() {
        assertEquals("dark", ForayPreferenceService.DEFAULT_THEME);
        assertEquals("full", ForayPreferenceService.DEFAULT_MOTION);
        assertEquals("comfortable", ForayPreferenceService.DEFAULT_DENSITY);
    }

    @Test
    @DisplayName("错误码文案可读（前端直接展示 msg）")
    void errorCodes_haveMessages() {
        ErrorCode code = ForayPreferenceErrorCodes.PREFERENCE_MOTION_INVALID;
        assertEquals(1_100_012_003, code.getCode());
        assertEquals(true, code.getMsg() != null && !code.getMsg().isBlank());
    }

}