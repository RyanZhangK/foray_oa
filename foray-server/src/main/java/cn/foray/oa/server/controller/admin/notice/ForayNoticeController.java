package cn.foray.oa.server.controller.admin.notice;

import cn.foray.oa.server.controller.admin.notice.vo.ForayNoticePublishLogRespVO;
import cn.foray.oa.server.controller.admin.notice.vo.ForayNoticePublishReqVO;
import cn.foray.oa.server.controller.admin.notice.vo.ForayNoticePublishRespVO;
import cn.foray.oa.server.controller.admin.notice.vo.ForayNoticeRespVO;
import cn.foray.oa.server.service.notice.ForayNoticeService;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 通知（站内信）。
 *
 * <p>两组权限：阅读类（my-page / read / unread-count）只要求登录——自己的通知不需要额外权限，
 * 授权码只用来控制「能不能发」与「能不能看全队发布记录」。
 */
@Tag(name = "管理后台 - Foray 通知")
@RestController
@RequestMapping("/foray/notice")
@Validated
public class ForayNoticeController {

    @Resource
    private ForayNoticeService noticeService;

    @PostMapping("/publish")
    @Operation(summary = "发布通知", description = "按范围（全队 / 按组）解析收件人；站内信写入即送达")
    @PreAuthorize("@ss.hasPermission('foray:admin:notice')")
    public CommonResult<ForayNoticePublishRespVO> publish(@Valid @RequestBody ForayNoticePublishReqVO reqVO) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        return success(noticeService.publish(userId, reqVO));
    }

    @GetMapping("/my-page")
    @Operation(summary = "我的通知分页", description = "按投递时间倒序；已撤销的通知不出现在这里")
    public CommonResult<PageResult<ForayNoticeRespVO>> getMyPage(@Valid PageParam pageParam) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        return success(noticeService.getMyPage(userId, pageParam));
    }

    @PutMapping("/read")
    @Operation(summary = "标记通知已读", description = "幂等：重复调用不改变首次已读时间")
    @Parameter(name = "id", description = "通知编号", required = true, example = "1")
    public CommonResult<Boolean> markRead(@RequestParam("id") Long id) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        noticeService.markRead(userId, id);
        return success(true);
    }

    @GetMapping("/unread-count")
    @Operation(summary = "我的未读通知数", description = "data 直接是数字")
    public CommonResult<Long> getUnreadCount() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        return success(noticeService.getUnreadCount(userId));
    }

    @GetMapping("/publish-logs")
    @Operation(summary = "通知发布记录分页", description = "含收件人数、送达/已读统计与失败原因聚合")
    @PreAuthorize("@ss.hasPermission('foray:admin:notice')")
    public CommonResult<PageResult<ForayNoticePublishLogRespVO>> getPublishLogs(@Valid PageParam pageParam) {
        return success(noticeService.getPublishLogs(pageParam));
    }

}