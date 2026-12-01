package cn.iocoder.yudao.module.foray.attendance.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceDayRowDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * 周结算逐日明细 Mapper。同样只增不改：明细跟随版本，旧版本明细永久保留。
 */
@Mapper
public interface ForayAttendanceDayRowMapper extends BaseMapperX<ForayAttendanceDayRowDO> {

    /**
     * 取某版本下的全部逐日明细（周一 → 周日）。
     */
    default List<ForayAttendanceDayRowDO> selectListBySummaryId(Long summaryId) {
        return selectList(new LambdaQueryWrapperX<ForayAttendanceDayRowDO>()
                .eq(ForayAttendanceDayRowDO::getSummaryId, summaryId)
                .orderByAsc(ForayAttendanceDayRowDO::getWorkDate));
    }

    /**
     * 取某用户某段时间的逐日明细，用于「哪天异常」的跨周视图。
     */
    default List<ForayAttendanceDayRowDO> selectListByUserIdAndDateRange(Long userId,
                                                                        java.time.LocalDate fromInclusive,
                                                                        java.time.LocalDate toInclusive) {
        return selectList(new LambdaQueryWrapperX<ForayAttendanceDayRowDO>()
                .eq(ForayAttendanceDayRowDO::getUserId, userId)
                .between(ForayAttendanceDayRowDO::getWorkDate, fromInclusive, toInclusive)
                .orderByAsc(ForayAttendanceDayRowDO::getWorkDate)
                .orderByAsc(ForayAttendanceDayRowDO::getId));
    }

}
