package cn.foray.oa.server.dal.mysql.notice;

import cn.foray.oa.server.dal.dataobject.notice.ForayNoticeReceiverDO;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * 通知投递记录 Mapper。
 */
@Mapper
public interface ForayNoticeReceiverMapper extends BaseMapperX<ForayNoticeReceiverDO> {

    /**
     * 我的通知分页（按投递倒序）。已撤销的通知不进列表，见
     * {@link ForayNoticeMapper#NOT_REVOKED_SUB_QUERY}。
     */
    default PageResult<ForayNoticeReceiverDO> selectPageByUser(Long userId, PageParam pageParam) {
        return selectPage(pageParam, new LambdaQueryWrapperX<ForayNoticeReceiverDO>()
                .eq(ForayNoticeReceiverDO::getUserId, userId)
                .inSql(ForayNoticeReceiverDO::getNoticeId, ForayNoticeMapper.NOT_REVOKED_SUB_QUERY)
                .orderByDesc(ForayNoticeReceiverDO::getId));
    }

    /**
     * 未读数：未读 ∧ 通知未撤销。
     */
    default Long selectUnreadCount(Long userId) {
        return selectCount(new LambdaQueryWrapperX<ForayNoticeReceiverDO>()
                .eq(ForayNoticeReceiverDO::getUserId, userId)
                .isNull(ForayNoticeReceiverDO::getReadTime)
                .inSql(ForayNoticeReceiverDO::getNoticeId, ForayNoticeMapper.NOT_REVOKED_SUB_QUERY));
    }

    /**
     * 取某条通知投递给我的一行（标记已读前校验归属）。
     */
    default ForayNoticeReceiverDO selectByNoticeAndUser(Long noticeId, Long userId) {
        return selectOne(new LambdaQueryWrapperX<ForayNoticeReceiverDO>()
                .eq(ForayNoticeReceiverDO::getNoticeId, noticeId)
                .eq(ForayNoticeReceiverDO::getUserId, userId)
                .last("LIMIT 1"));
    }

    /**
     * 批量取投递记录（发布记录页做送达统计）。
     */
    default List<ForayNoticeReceiverDO> selectListByNoticeIds(Collection<Long> noticeIds) {
        if (noticeIds == null || noticeIds.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapperX<ForayNoticeReceiverDO>()
                .in(ForayNoticeReceiverDO::getNoticeId, noticeIds));
    }

    /**
     * 取某条通知的全部收件人编号（发布前查重、重发时判断是否需要补投）。
     */
    default List<Long> selectUserIdsByNoticeId(Long noticeId) {
        return selectList(new LambdaQueryWrapperX<ForayNoticeReceiverDO>()
                .eq(ForayNoticeReceiverDO::getNoticeId, noticeId))
                .stream().map(ForayNoticeReceiverDO::getUserId).toList();
    }

}