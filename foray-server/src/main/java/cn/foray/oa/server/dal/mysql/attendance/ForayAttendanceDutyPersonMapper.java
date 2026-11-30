package cn.foray.oa.server.dal.mysql.attendance;

import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendanceDutyPersonDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * 值日人员 Mapper（子表 {@code foray_attendance_duty_person}）。
 *
 * <p>单独成接口而不是嵌在值日登记 Mapper 里：MyBatis 的 {@code @Mapper} 扫描只认顶层接口，
 * 嵌进去的 {@code @Mapper interface} 在 {@code MapperScan} 下拿不到代理，
 * 调用时才在运行期报「找不到 SqlSession」。这条坑在阶段 2 已经踩过一次。
 */
@Mapper
public interface ForayAttendanceDutyPersonMapper extends BaseMapperX<ForayAttendanceDutyPersonDO> {

    /**
     * 按登记编号取值日人员。
     */
    default List<ForayAttendanceDutyPersonDO> selectListByDutyId(Long dutyId) {
        return selectList(new LambdaQueryWrapper<ForayAttendanceDutyPersonDO>()
                .eq(ForayAttendanceDutyPersonDO::getDutyId, dutyId)
                .orderByAsc(ForayAttendanceDutyPersonDO::getSort)
                .orderByAsc(ForayAttendanceDutyPersonDO::getId));
    }

    /**
     * 批量按登记编号取值日人员（列表页一次查完，避免 N+1）。
     */
    default List<ForayAttendanceDutyPersonDO> selectListByDutyIds(Collection<Long> dutyIds) {
        if (dutyIds == null || dutyIds.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapper<ForayAttendanceDutyPersonDO>()
                .in(ForayAttendanceDutyPersonDO::getDutyId, dutyIds)
                .orderByAsc(ForayAttendanceDutyPersonDO::getDutyId)
                .orderByAsc(ForayAttendanceDutyPersonDO::getSort)
                .orderByAsc(ForayAttendanceDutyPersonDO::getId));
    }

    /**
     * 删除某登记的全部值日人员（修改人员时整体重建）。
     */
    default int deleteByDutyId(Long dutyId) {
        return delete(new LambdaQueryWrapper<ForayAttendanceDutyPersonDO>()
                .eq(ForayAttendanceDutyPersonDO::getDutyId, dutyId));
    }

}