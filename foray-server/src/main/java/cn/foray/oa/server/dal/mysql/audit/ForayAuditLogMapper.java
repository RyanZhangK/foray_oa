package cn.foray.oa.server.dal.mysql.audit;

import cn.foray.oa.server.controller.admin.audit.vo.ForayAuditLogPageReqVO;
import cn.foray.oa.server.dal.dataobject.audit.ForayAuditLogDO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import org.apache.ibatis.annotations.Mapper;

/**
 * 操作审计 Mapper。
 */
@Mapper
public interface ForayAuditLogMapper extends BaseMapperX<ForayAuditLogDO> {

    /**
     * 条件分页。时间用 {@code ge/le} 而不是开区间：
     * 前端传的是「我看到的那一天的 0 点」，闭区间才不会把那一秒的记录漏掉。
     */
    default PageResult<ForayAuditLogDO> selectPage(ForayAuditLogPageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<ForayAuditLogDO>()
                .eqIfPresent(ForayAuditLogDO::getAction, reqVO.getAction())
                .eqIfPresent(ForayAuditLogDO::getTargetType, reqVO.getTargetType())
                .eqIfPresent(ForayAuditLogDO::getOperatorId, reqVO.getOperatorId())
                .geIfPresent(ForayAuditLogDO::getCreateTime, reqVO.getBeginTime())
                .leIfPresent(ForayAuditLogDO::getCreateTime, reqVO.getEndTime())
                .orderByDesc(ForayAuditLogDO::getId));
    }

}