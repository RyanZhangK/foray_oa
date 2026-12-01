package cn.iocoder.yudao.module.foray.attendance.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 考勤规则 Mapper。
 *
 * <p>取规则要能跨租户退到 {@code tenant_id = 0} 的全局默认行，而框架的多租户拦截器会自动
 * 在 SQL 上拼 {@code tenant_id = 当前租户}，导致默认行永远查不到。所以这里单独写一条
 * 显式 SQL（{@link #selectDefaultGlobalRule}），并在 Service 层用
 * {@code TenantUtils.executeIgnore(...)} 包住调用——语义明确，不依赖拦截器的隐含行为。
 */
@Mapper
public interface ForayAttendanceRuleMapper extends BaseMapperX<ForayAttendanceRuleDO> {

    /**
     * 取本租户启用中的规则（多租户由框架自动过滤 tenant_id）。
     */
    default ForayAttendanceRuleDO selectEnabledRule() {
        return selectOne(new LambdaQueryWrapperX<ForayAttendanceRuleDO>()
                .eq(ForayAttendanceRuleDO::getStatus, 0)
                .orderByAsc(ForayAttendanceRuleDO::getId)
                .last("LIMIT 1"));
    }

    /**
     * 取全局默认规则（{@code tenant_id = 0}）。
     *
     * <p>手写 SQL 且显式带上 {@code tenant_id = 0}，调用处必须在外层忽略多租户，
     * 否则拦截器会再拼一次当前租户条件，把结果过滤成空。
     */
    @Select("SELECT * FROM foray_attendance_rule "
            + "WHERE tenant_id = 0 AND deleted = 0 AND status = 0 "
            + "ORDER BY id ASC LIMIT 1")
    ForayAttendanceRuleDO selectDefaultGlobalRule();

    /**
     * 按主键取规则，跨租户（Job 结算时按租户切换上下文后使用）。
     */
    default ForayAttendanceRuleDO selectByIdIgnoreTenant(@Param("id") Long id) {
        return selectById(id);
    }

}
