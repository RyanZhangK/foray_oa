package cn.iocoder.yudao.module.system.service.notify;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.system.api.tenant.ForayTenantResolver;
import cn.iocoder.yudao.module.system.controller.admin.notify.vo.message.NotifyMessageMyPageReqVO;
import cn.iocoder.yudao.module.system.controller.admin.notify.vo.message.NotifyMessagePageReqVO;
import cn.iocoder.yudao.module.system.dal.dataobject.notify.NotifyMessageDO;
import cn.iocoder.yudao.module.system.dal.dataobject.notify.NotifyTemplateDO;
import cn.iocoder.yudao.module.system.dal.mysql.notify.NotifyMessageMapper;
import cn.iocoder.yudao.module.system.enums.notify.NotifyMessageCategoryEnum;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import jakarta.annotation.Resource;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants.BAD_REQUEST;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception0;

/**
 * 站内信 Service 实现类
 *
 * @author xrcoder
 */
@Service
@Validated
public class NotifyMessageServiceImpl implements NotifyMessageService {

    @Resource
    private NotifyMessageMapper notifyMessageMapper;

    @Override
    public Long createNotifyMessage(Long userId, Integer userType,
                                    NotifyTemplateDO template, String templateContent, Map<String, Object> templateParams) {
        return createNotifyMessage(userId, userType, template, templateContent, templateParams, null, null, null);
    }

    @Override
    public Long createNotifyMessage(Long userId, Integer userType,
                                    NotifyTemplateDO template, String templateContent, Map<String, Object> templateParams,
                                    String category, String businessType, String businessId) {
        NotifyMessageDO message = new NotifyMessageDO().setUserId(userId).setUserType(userType)
                .setTemplateId(template.getId()).setTemplateCode(template.getCode())
                .setTemplateType(template.getType()).setTemplateNickname(template.getNickname())
                .setTemplateContent(templateContent).setTemplateParams(templateParams).setReadStatus(false)
                .setCategory(category == null ? NotifyMessageCategoryEnum.REMINDER.getCategory() : category)
                .setBusinessType(businessType).setBusinessId(businessId);
        // 写入前也做白名单清洗，脏数据不会进入新消息
        NotifyDeepLinkUtils.sanitize(message);
        notifyMessageMapper.insert(message);
        // 单组织模式关闭租户拦截器时，平台 insert 不带 tenant_id（落库默认 0），统一归一到当前解析租户
        notifyMessageMapper.normalizeTenantId(message.getId(), ForayTenantResolver.resolve());
        return message.getId();
    }

    @Override
    public PageResult<NotifyMessageDO> getNotifyMessagePage(NotifyMessagePageReqVO pageReqVO) {
        PageResult<NotifyMessageDO> page = notifyMessageMapper.selectPage(pageReqVO);
        page.getList().forEach(NotifyDeepLinkUtils::sanitize);
        return page;
    }

    @Override
    public PageResult<NotifyMessageDO> getMyMyNotifyMessagePage(NotifyMessageMyPageReqVO pageReqVO, Long userId, Integer userType) {
        validateCategory(pageReqVO.getCategory());
        PageResult<NotifyMessageDO> page = notifyMessageMapper.selectPage(pageReqVO, userId, userType,
                ForayTenantResolver.resolve());
        // 读取时二次清洗：历史脏数据/人工改库也不会产生白名单外的深链
        page.getList().forEach(NotifyDeepLinkUtils::sanitize);
        return page;
    }

    @Override
    public NotifyMessageDO getNotifyMessage(Long id) {
        NotifyMessageDO message = notifyMessageMapper.selectById(id);
        NotifyDeepLinkUtils.sanitize(message);
        return message;
    }

    private void validateCategory(String category) {
        if (category != null && !category.isEmpty() && !NotifyMessageCategoryEnum.isValid(category)) {
            throw exception0(BAD_REQUEST.getCode(), "消息分类不合法：{}", category);
        }
    }

    @Override
    public List<NotifyMessageDO> getUnreadNotifyMessageList(Long userId, Integer userType, Integer size) {
        List<NotifyMessageDO> list = notifyMessageMapper.selectUnreadListByUserIdAndUserType(userId, userType, size,
                ForayTenantResolver.resolve());
        list.forEach(NotifyDeepLinkUtils::sanitize);
        return list;
    }

    @Override
    public Long getUnreadNotifyMessageCount(Long userId, Integer userType) {
        return notifyMessageMapper.selectUnreadCountByUserIdAndUserType(userId, userType, ForayTenantResolver.resolve());
    }

    @Override
    public int updateNotifyMessageRead(Collection<Long> ids, Long userId, Integer userType) {
        return notifyMessageMapper.updateListRead(ids, userId, userType, ForayTenantResolver.resolve());
    }

    @Override
    public int updateAllNotifyMessageRead(Long userId, Integer userType) {
        return notifyMessageMapper.updateListRead(userId, userType, ForayTenantResolver.resolve());
    }

}
