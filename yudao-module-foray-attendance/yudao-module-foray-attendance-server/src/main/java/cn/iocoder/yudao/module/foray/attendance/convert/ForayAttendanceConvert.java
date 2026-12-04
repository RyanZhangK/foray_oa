package cn.iocoder.yudao.module.foray.attendance.convert;

import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo.ForayAttendanceDutyRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.leave.vo.ForayAttendanceLeaveRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo.ForayAttendancePunchRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleTargetRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceSettlementLogRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekRespVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceDutyDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceLeaveDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleTargetDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceSettlementLogDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceWeeklySummaryDO;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendanceRuleAppliesToEnum;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * 考勤 DO → VO 转换。
 *
 * <p>字段名一一对应，用 {@link BeanUtils#toBeanList} 就行，不做 MapStruct——
 * 这一层没有字段变换逻辑，多一层生成代码只会增加编译期负担而没有收益。
 */
public class ForayAttendanceConvert {

    /**
     * 档位键的种子值：{@code foray_attendance_rule.grade} 的列默认值。
     */
    public static final String DEFAULT_GRADE = "default";

    public static ForayAttendancePunchRespVO convert(ForayAttendancePunchDO bean) {
        return BeanUtils.toBean(bean, ForayAttendancePunchRespVO.class);
    }

    public static List<ForayAttendancePunchRespVO> convertPunchList(List<ForayAttendancePunchDO> list) {
        return BeanUtils.toBean(list, ForayAttendancePunchRespVO.class);
    }

    public static ForayAttendanceLeaveRespVO convert(ForayAttendanceLeaveDO bean) {
        return BeanUtils.toBean(bean, ForayAttendanceLeaveRespVO.class);
    }

    public static List<ForayAttendanceLeaveRespVO> convertLeaveList(List<ForayAttendanceLeaveDO> list) {
        return BeanUtils.toBean(list, ForayAttendanceLeaveRespVO.class);
    }

    public static ForayAttendanceDutyRespVO convert(ForayAttendanceDutyDO bean) {
        return BeanUtils.toBean(bean, ForayAttendanceDutyRespVO.class);
    }

    public static List<ForayAttendanceDutyRespVO> convertDutyList(List<ForayAttendanceDutyDO> list) {
        return BeanUtils.toBean(list, ForayAttendanceDutyRespVO.class);
    }

    /**
     * 规则 DO → VO，并按契约补齐三个「回显专用」字段：
     * <ul>
     *   <li>{@code requiredHours} = 分钟 / 60，保留 4 位小数（只回显，不参与任何判定）；</li>
     *   <li>{@code targets} 恒非 null——{@code appliesTo='ALL'} 时是空数组而不是 null，
     *       前端 {@code v-for} 不需要额外判空；</li>
     *   <li>{@code grade} / {@code appliesTo} 为 null 时回落 {@code default} / {@code ALL}：
     *       这两列在库里都有 NOT NULL DEFAULT，读到 null 只能是数据异常或测试构造的对象，
     *       回落值与本模块种子行的取值一致，前端不会因此分叉。</li>
     * </ul>
     *
     * @param bean 规则（可为 null，此时返回 null）
     */
    public static ForayAttendanceRuleRespVO convert(ForayAttendanceRuleDO bean) {
        return convert(bean, null);
    }

    /**
     * 规则 DO → VO，并挂上已补齐 {@code targetName} 的挂靠列表。{@code targets} 为 null 时给空数组。
     */
    public static ForayAttendanceRuleRespVO convert(ForayAttendanceRuleDO bean,
                                                    List<ForayAttendanceRuleTargetRespVO> targets) {
        if (bean == null) {
            return null;
        }
        ForayAttendanceRuleRespVO respVO = BeanUtils.toBean(bean, ForayAttendanceRuleRespVO.class);
        respVO.setGrade(bean.getGrade() == null ? DEFAULT_GRADE : bean.getGrade());
        respVO.setAppliesTo(bean.getAppliesTo() == null
                ? ForayAttendanceRuleAppliesToEnum.ALL.getAppliesTo() : bean.getAppliesTo());
        respVO.setRequiredHours(hoursOfMinutes(bean.getRequiredMinutesPerWeek()));
        respVO.setTargets(targets == null ? new ArrayList<>() : targets);
        return respVO;
    }

    /**
     * 挂靠 DO → VO，只映射 {@code targetType} / {@code targetId}；{@code targetName} 由调用方补齐后再塞进去。
     */
    public static List<ForayAttendanceRuleTargetRespVO> convertTargetList(List<ForayAttendanceRuleTargetDO> list) {
        List<ForayAttendanceRuleTargetRespVO> result = new ArrayList<>();
        if (list == null) {
            return result;
        }
        for (ForayAttendanceRuleTargetDO bean : list) {
            if (bean == null) {
                continue;
            }
            result.add(new ForayAttendanceRuleTargetRespVO(bean.getTargetType(), bean.getTargetId(), null));
        }
        return result;
    }

    /**
     * {@code 分钟 → 小时}，保留 4 位小数；null 原样返回 null（不把「没值」显示成 0 小时）。
     */
    public static BigDecimal hoursOfMinutes(Integer minutes) {
        if (minutes == null) {
            return null;
        }
        return BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60), 4, RoundingMode.HALF_UP);
    }

    public static ForayAttendanceSettlementLogRespVO convert(ForayAttendanceSettlementLogDO bean) {
        return BeanUtils.toBean(bean, ForayAttendanceSettlementLogRespVO.class);
    }

    public static List<ForayAttendanceSettlementLogRespVO> convertLogList(List<ForayAttendanceSettlementLogDO> list) {
        return BeanUtils.toBean(list, ForayAttendanceSettlementLogRespVO.class);
    }

    public static ForayAttendanceWeekRespVO convert(ForayAttendanceWeeklySummaryDO bean) {
        if (bean == null) {
            return null;
        }
        ForayAttendanceWeekRespVO respVO = BeanUtils.toBean(bean, ForayAttendanceWeekRespVO.class);
        // baseRequiredMinutes 容错：加列之前的 13 行历史快照该列为 NULL，
        // 读侧按契约要求回落到折算后的 requiredMinutesPerWeek——界面不能因为老数据显示「档位原值：空」。
        if (respVO.getBaseRequiredMinutes() == null) {
            respVO.setBaseRequiredMinutes(respVO.getRequiredMinutesPerWeek());
        }
        return respVO;
    }

}
