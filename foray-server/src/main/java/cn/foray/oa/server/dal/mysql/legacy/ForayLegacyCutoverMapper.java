package cn.foray.oa.server.dal.mysql.legacy;

import cn.foray.oa.server.dal.dataobject.legacy.ForayLegacyCutoverDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * 旧门户切流台账 Mapper。
 *
 * <p>这张表只追加，所以「当前状态」不是查某个字段，而是取每个人最新的一行。
 * 这里刻意不提供 update：任何修改都该追加一行，就地改会让历史断掉，
 * 反悔时就无从知道「上一次」是什么。
 */
@Mapper
public interface ForayLegacyCutoverMapper extends BaseMapperX<ForayLegacyCutoverDO> {

    /**
     * 取某个用户的全部台账行，最新的在前。
     *
     * <p>不按 id 去重，交给调用方决定要不要「只看最新一行」——
     * 列表页想看到这个人被来回切过几次，而探针只关心最新一次。
     */
    default List<ForayLegacyCutoverDO> selectListByUserId(Long userId) {
        return selectList(new LambdaQueryWrapper<ForayLegacyCutoverDO>()
                .eq(ForayLegacyCutoverDO::getUserId, userId)
                .orderByDesc(ForayLegacyCutoverDO::getId));
    }

    /**
     * 取某个用户最新的一行；从未切过返回 null。
     */
    default ForayLegacyCutoverDO selectLatestByUserId(Long userId) {
        List<ForayLegacyCutoverDO> rows = selectListByUserId(userId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * 取某个批次里「当前处于已切状态」的用户编号，最新的在前。
     *
     * <p>供反悔演练用：从最后切的一个人开始往回退。
     */
    default List<ForayLegacyCutoverDO> selectListByBatchNo(String batchNo) {
        return selectList(new LambdaQueryWrapper<ForayLegacyCutoverDO>()
                .eq(ForayLegacyCutoverDO::getBatchNo, batchNo)
                .orderByDesc(ForayLegacyCutoverDO::getId));
    }

    /**
     * 取全体台账行，最新的在前（运维总览用）。
     */
    default List<ForayLegacyCutoverDO> selectListRecent() {
        return selectList(new LambdaQueryWrapper<ForayLegacyCutoverDO>()
                .orderByDesc(ForayLegacyCutoverDO::getId));
    }

    /**
     * 批量取「最新一行」的成本太高，这里按用户逐个判断后聚合。
     *
     * <p>只用于「给一批用户各自算出当前状态」这种小集合场景（试行名单是几十人量级），
     * 不做全表扫描。
     */
    default List<ForayLegacyCutoverDO> selectLatestByUserIds(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapper<ForayLegacyCutoverDO>()
                .in(ForayLegacyCutoverDO::getUserId, userIds)
                .orderByDesc(ForayLegacyCutoverDO::getId));
    }
}