package cn.foray.oa.server.dal.mysql.preference;

import cn.foray.oa.server.dal.dataobject.preference.ForayUserPreferenceDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户偏好 Mapper。
 */
@Mapper
public interface ForayUserPreferenceMapper extends BaseMapperX<ForayUserPreferenceDO> {

    /**
     * 取某人的偏好行。唯一键保证最多一行，{@code limit 1} 只是兜底。
     */
    default ForayUserPreferenceDO selectByUserId(Long userId) {
        return selectOne(new LambdaQueryWrapper<ForayUserPreferenceDO>()
                .eq(ForayUserPreferenceDO::getUserId, userId)
                .last("LIMIT 1"));
    }

}