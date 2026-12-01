package cn.foray.oa.server.dal.mysql.notice;

import cn.foray.oa.server.dal.dataobject.notice.ForayNoticeDO;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * 通知 Mapper。
 */
@Mapper
public interface ForayNoticeMapper extends BaseMapperX<ForayNoticeDO> {

    /**
     * 未撤销通知的 id 子查询，供投递记录分页时排除已撤销通知。
     *
     * <p>用子查询而不是「取回来再过滤」：后者会让分页的 total 与实际可见条数不一致，
     * 前端翻到最后一页会看到空页。子查询里显式写 {@code deleted = 0}——
     * 逻辑删除是 MyBatis-Plus 对实体查询自动加的，裸 SQL 子查询不会。
     */
    String NOT_REVOKED_SUB_QUERY = "SELECT id FROM foray_notice WHERE revoked = 0 AND deleted = 0";

    /**
     * 发布记录分页，按发布倒序（最新在上）。
     */
    default PageResult<ForayNoticeDO> selectPage(PageParam pageParam) {
        return selectPage(pageParam, new LambdaQueryWrapperX<ForayNoticeDO>().orderByDesc(ForayNoticeDO::getId));
    }

    /**
     * 批量取通知（「我的通知」用它把投递记录补成完整内容）。
     */
    default List<ForayNoticeDO> selectListByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapper<ForayNoticeDO>().in(ForayNoticeDO::getId, ids));
    }

}