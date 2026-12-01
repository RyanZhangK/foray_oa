package cn.foray.oa.server.controller.admin.preference;

import cn.foray.oa.server.controller.admin.preference.vo.ForayPreferenceRespVO;
import cn.foray.oa.server.controller.admin.preference.vo.ForayPreferenceSaveReqVO;
import cn.foray.oa.server.service.preference.ForayPreferenceService;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 个性化偏好。
 *
 * <p>只有「本人」一种形态：路径里不出现 userId，服务端只认登录态。
 * 这类接口一旦允许带 userId，就成了一个「谁都能改别人主题」的洞，而它换不来任何业务价值。
 */
@Tag(name = "管理后台 - Foray 个性化偏好")
@RestController
@RequestMapping("/foray/preference")
@Validated
public class ForayPreferenceController {

    @Resource
    private ForayPreferenceService preferenceService;

    @GetMapping
    @Operation(summary = "获取本人个性化偏好", description = "无落库记录时返回默认值（theme=dark、density=comfortable、motion=full、layout 为空）")
    @PreAuthorize("@ss.hasPermission('foray:preference:query')")
    public CommonResult<ForayPreferenceRespVO> getPreference() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        return success(preferenceService.getPreference(userId));
    }

    @PutMapping
    @Operation(summary = "更新本人个性化偏好（部分更新）",
            description = "字段为 null 表示不修改；workbenchLayout / noticePrefs 传空串表示清空")
    @PreAuthorize("@ss.hasPermission('foray:preference:update')")
    public CommonResult<ForayPreferenceRespVO> savePreference(@Valid @RequestBody ForayPreferenceSaveReqVO reqVO) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        return success(preferenceService.savePreference(userId, reqVO));
    }

}