package cn.foray.oa.server.service.preference;

import cn.foray.oa.server.controller.admin.preference.vo.ForayPreferenceRespVO;
import cn.foray.oa.server.controller.admin.preference.vo.ForayPreferenceSaveReqVO;

/**
 * 个性化偏好。
 *
 * <p>只有「本人读写本人」一种访问形态：偏好不属于数据权限范畴（它没有部门维度），
 * 也不需要管理员代改。所以接口签名里带 {@code userId} 而不是让调用方从请求里指人。
 */
public interface ForayPreferenceService {

    /** 默认主题。与 02-visual 的「常驻深色石墨蓝」一致。 */
    String DEFAULT_THEME = "dark";

    /** 默认信息密度。 */
    String DEFAULT_DENSITY = "comfortable";

    /** 默认动效档位。 */
    String DEFAULT_MOTION = "full";

    /**
     * 读取偏好；无记录时返回默认值（{@code stored=false}）。
     */
    ForayPreferenceRespVO getPreference(Long userId);

    /**
     * 部分更新：只写请求里非 null 的字段。
     *
     * @return 更新后的完整偏好
     */
    ForayPreferenceRespVO savePreference(Long userId, ForayPreferenceSaveReqVO reqVO);

}