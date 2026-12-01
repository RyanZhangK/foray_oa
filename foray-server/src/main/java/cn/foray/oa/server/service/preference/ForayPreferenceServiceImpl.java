package cn.foray.oa.server.service.preference;

import cn.foray.oa.server.controller.admin.preference.vo.ForayPreferenceRespVO;
import cn.foray.oa.server.controller.admin.preference.vo.ForayPreferenceSaveReqVO;
import cn.foray.oa.server.dal.dataobject.preference.ForayUserPreferenceDO;
import cn.foray.oa.server.dal.mysql.preference.ForayUserPreferenceMapper;
import cn.foray.oa.server.service.audit.ForayAuditRecorder;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static cn.foray.oa.server.service.preference.ForayPreferenceErrorCodes.PREFERENCE_DENSITY_INVALID;
import static cn.foray.oa.server.service.preference.ForayPreferenceErrorCodes.PREFERENCE_LAYOUT_INVALID;
import static cn.foray.oa.server.service.preference.ForayPreferenceErrorCodes.PREFERENCE_MOTION_INVALID;
import static cn.foray.oa.server.service.preference.ForayPreferenceErrorCodes.PREFERENCE_NOTICE_PREFS_INVALID;
import static cn.foray.oa.server.service.preference.ForayPreferenceErrorCodes.PREFERENCE_THEME_INVALID;

/**
 * 个性化偏好实现。
 *
 * <p>三个取值字段用<b>白名单校验</b>而不是自由文本：前端靠 theme 决定整套配色变量，
 * 一个拼错的 {@code "drak"} 会安静地落库，然后在某个用户身上表现为「主题没生效」，
 * 排查时要从数据库里才看得出根因。宁可在这里报错。
 */
@Slf4j
@Service
public class ForayPreferenceServiceImpl implements ForayPreferenceService {

    private static final Set<String> THEMES = Set.of("dark", "light");
    private static final Set<String> DENSITIES = Set.of("comfortable", "compact");
    private static final Set<String> MOTIONS = Set.of("full", "reduced");

    @Resource
    private ForayUserPreferenceMapper preferenceMapper;

    @Resource
    private ForayAuditRecorder auditRecorder;

    @Override
    public ForayPreferenceRespVO getPreference(Long userId) {
        ForayUserPreferenceDO record = preferenceMapper.selectByUserId(userId);
        return buildRespVO(record);
    }

    @Override
    public ForayPreferenceRespVO savePreference(Long userId, ForayPreferenceSaveReqVO reqVO) {
        String theme = normalizeEnum(reqVO.getTheme(), THEMES, PREFERENCE_THEME_INVALID);
        String density = normalizeEnum(reqVO.getDensity(), DENSITIES, PREFERENCE_DENSITY_INVALID);
        String motion = normalizeEnum(reqVO.getMotion(), MOTIONS, PREFERENCE_MOTION_INVALID);
        String layout = normalizeJson(reqVO.getWorkbenchLayout(), true, PREFERENCE_LAYOUT_INVALID);
        String noticePrefs = normalizeJson(reqVO.getNoticePrefs(), false, PREFERENCE_NOTICE_PREFS_INVALID);

        ForayUserPreferenceDO record = preferenceMapper.selectByUserId(userId);
        Map<String, Object> before = record == null ? null : snapshotOf(record);
        boolean insert = record == null;
        if (insert) {
            record = new ForayUserPreferenceDO();
            record.setUserId(userId);
            // 首次写入时未传的字段落默认值，而不是留 NULL：
            // 否则「部分更新」会让同一行里既有默认值又有空值，读出来还得再兜一次。
            record.setTheme(theme != null ? theme : DEFAULT_THEME);
            record.setDensity(density != null ? density : DEFAULT_DENSITY);
            record.setMotion(motion != null ? motion : DEFAULT_MOTION);
            record.setWorkbenchLayout(layout);
            record.setNoticePrefs(noticePrefs);
            preferenceMapper.insert(record);
        } else {
            // 只改传了的字段：null 表示这次不动它（见 SaveReqVO 注释）。
            if (theme != null) {
                record.setTheme(theme);
            }
            if (density != null) {
                record.setDensity(density);
            }
            if (motion != null) {
                record.setMotion(motion);
            }
            if (layout != null || isExplicitClear(reqVO.getWorkbenchLayout())) {
                record.setWorkbenchLayout(layout);
            }
            if (noticePrefs != null || isExplicitClear(reqVO.getNoticePrefs())) {
                record.setNoticePrefs(noticePrefs);
            }
            preferenceMapper.updateById(record);
        }

        // 审计：偏好更新是白名单里唯一的「用户自助」动作，恢复它等于帮用户撤销误操作。
        Map<String, Object> after = snapshotOf(record);
        auditRecorder.record("preference.update", "user_preference", userId,
                insert ? null : before, after);

        return buildRespVO(record);
    }

    /**
     * 空串表示「清空该字段」，与「不传（null）」区分开。
     */
    private boolean isExplicitClear(String raw) {
        return raw != null && raw.isBlank();
    }

    /**
     * 枚举白名单校验：null 原样返回（= 不修改），非法值抛业务错误码。
     *
     * <p>包内可见，供 {@code ForayPreferenceValidatorTest} 直接验证：白名单被绕过时的表现
     * 是「前端主题静默失效」，没有异常、没有日志，只能靠这类断言守住。
     */
    String normalizeEnum(String raw, Set<String> allowed, cn.iocoder.yudao.framework.common.exception.ErrorCode errorCode) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            // 枚举字段不接受「清空」：清空后就没有主题可用了，前端会退化成未定义样式。
            return null;
        }
        if (!allowed.contains(value)) {
            throw new ServiceException(errorCode);
        }
        return value;
    }

    /**
     * JSON 文本字段：null 原样返回；空串归一成 null（写库即清空）；非空必须能解析。
     *
     * <p>服务端不解析结构（布局是前端的），只保证「是合法 JSON」——
     * 存进去一个坏 JSON，前端每次启动 parse 失败，而错误现场在上线之后。
     */
    String normalizeJson(String raw, boolean requireObject,
                                 cn.iocoder.yudao.framework.common.exception.ErrorCode errorCode) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        try {
            if (requireObject) {
                Map<String, Object> parsed = JsonUtils.parseMap(value);
                if (parsed == null) {
                    throw new ServiceException(errorCode);
                }
            } else {
                JsonUtils.parseObject(value, Object.class);
            }
        } catch (ServiceException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ServiceException(errorCode);
        }
        return value;
    }

    private ForayPreferenceRespVO buildRespVO(ForayUserPreferenceDO record) {
        ForayPreferenceRespVO respVO = new ForayPreferenceRespVO();
        if (record == null) {
            respVO.setTheme(DEFAULT_THEME);
            respVO.setDensity(DEFAULT_DENSITY);
            respVO.setMotion(DEFAULT_MOTION);
            respVO.setWorkbenchLayout(null);
            respVO.setNoticePrefs(null);
            respVO.setStored(false);
            return respVO;
        }
        respVO.setTheme(record.getTheme() == null ? DEFAULT_THEME : record.getTheme());
        respVO.setDensity(record.getDensity() == null ? DEFAULT_DENSITY : record.getDensity());
        respVO.setMotion(record.getMotion() == null ? DEFAULT_MOTION : record.getMotion());
        respVO.setWorkbenchLayout(record.getWorkbenchLayout());
        respVO.setNoticePrefs(record.getNoticePrefs());
        respVO.setStored(true);
        return respVO;
    }

    /**
     * 审计快照：键名与审计恢复白名单（{@code ForayAuditServiceImpl}）一致，
     * 否则「恢复」会因为没有匹配字段而拒绝执行。
     */
    private Map<String, Object> snapshotOf(ForayUserPreferenceDO record) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("theme", record.getTheme());
        snapshot.put("density", record.getDensity());
        snapshot.put("motion", record.getMotion());
        // JSON 文本在快照里按字符串存：恢复时原样写回，不重新序列化。
        snapshot.put("workbenchLayout", record.getWorkbenchLayout());
        snapshot.put("noticePrefs", record.getNoticePrefs());
        return snapshot;
    }

}