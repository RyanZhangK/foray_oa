package cn.iocoder.yudao.module.system.api.notify;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.system.api.notify.dto.NotifySendSingleToUserReqDTO;
import cn.iocoder.yudao.module.system.service.notify.NotifySendService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RestController;

import jakarta.annotation.Resource;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController // 提供 RESTful API 接口，给 Feign 调用
@Validated
public class NotifyMessageSendApiImpl implements NotifyMessageSendApi {

    @Resource
    private NotifySendService notifySendService;

    @Override
    public CommonResult<Long> sendSingleMessageToAdmin(NotifySendSingleToUserReqDTO reqDTO) {
        return success(notifySendService.sendSingleNotify(reqDTO.getUserId(), cn.iocoder.yudao.framework.common.enums.UserTypeEnum.ADMIN.getValue(),
                reqDTO.getTemplateCode(), reqDTO.getTemplateParams(), reqDTO.getCategory(),
                reqDTO.getBusinessType(), reqDTO.getBusinessId()));
    }

    @Override
    public CommonResult<Long> sendSingleMessageToMember(NotifySendSingleToUserReqDTO reqDTO) {
        return success(notifySendService.sendSingleNotify(reqDTO.getUserId(), cn.iocoder.yudao.framework.common.enums.UserTypeEnum.MEMBER.getValue(),
                reqDTO.getTemplateCode(), reqDTO.getTemplateParams(), reqDTO.getCategory(),
                reqDTO.getBusinessType(), reqDTO.getBusinessId()));
    }

}
