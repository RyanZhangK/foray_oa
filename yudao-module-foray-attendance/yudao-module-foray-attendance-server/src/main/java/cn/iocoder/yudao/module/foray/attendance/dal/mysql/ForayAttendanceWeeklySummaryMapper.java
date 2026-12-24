package cn.iocoder.yudao.module.foray.attendance.dal.mysql;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.mybatis.core.util.MyBatisUtils;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceWeeklySummaryDO;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * 周结算快照 Mapper。
 *
 * <p><b>只有 insert / select</b>，没有 update / delete：历史版本必须永久可查。
 * 想改结论只能追加新版本（{@code calculation_version + 1}）。
 */
@Mapper
public interface ForayAttendanceWeeklySummaryMapper extends BaseMapperX<ForayAttendanceWeeklySummaryDO> {

    /**
     * 取某用户某周的最新版本（版本号最大者）。
     */
    default ForayAttendanceWeeklySummaryDO selectLatestByUserIdAndWeekStart(Long userId, LocalDate weekStart) {
        return selectOne(new LambdaQueryWrapperX<ForayAttendanceWeeklySummaryDO>()
                .eq(ForayAttendanceWeeklySummaryDO::getUserId, userId)
                .eq(ForayAttendanceWeeklySummaryDO::getWeekStartDate, weekStart)
                .orderByDesc(ForayAttendanceWeeklySummaryDO::getCalculationVersion)
                .orderByDesc(ForayAttendanceWeeklySummaryDO::getId)
                .last("LIMIT 1"));
    }

    /**
     * 取某用户某周的<b>全部</b>历史版本（新的在前），用于追溯「为什么变了」。
     */
    default List<ForayAttendanceWeeklySummaryDO> selectListByUserIdAndWeekStart(Long userId, LocalDate weekStart) {
        return selectList(new LambdaQueryWrapperX<ForayAttendanceWeeklySummaryDO>()
                .eq(ForayAttendanceWeeklySummaryDO::getUserId, userId)
                .eq(ForayAttendanceWeeklySummaryDO::getWeekStartDate, weekStart)
                .orderByDesc(ForayAttendanceWeeklySummaryDO::getCalculationVersion)
                .orderByDesc(ForayAttendanceWeeklySummaryDO::getId));
    }

    /**
     * 取某用户某个周区间内的<b>全部</b>历史版本（不按版本过滤；服务层按周选最大版本）。
     *
     * <p>用于热力图/日详情等批量读取：一次查询覆盖整个周桶，避免按周循环查最新版本。
     */
    default List<ForayAttendanceWeeklySummaryDO> selectListByUserIdAndWeekStartBetween(Long userId,
                                                                                       LocalDate fromWeekStart,
                                                                                       LocalDate toWeekStart) {
        return selectList(new LambdaQueryWrapperX<ForayAttendanceWeeklySummaryDO>()
                .eq(ForayAttendanceWeeklySummaryDO::getUserId, userId)
                .between(ForayAttendanceWeeklySummaryDO::getWeekStartDate, fromWeekStart, toWeekStart));
    }

    /**
     * 幂等判据：<b>最新版本</b>的「指纹 + 档位」是否与本次结算完全一致；一致就复用，不一致就追加版本。
     *
     * <h3>为什么只比最新版本，而不是「历史上是否出现过这个指纹」（audit-flow.md P0-1）</h3>
     * <p>旧实现是「本 user + 本周 + 阈值 + 指纹」在<b>全部历史版本</b>里找，只要找到就复用那一行。
     * 阈值开始按人漂移（档位 + 请假折算）之后，这个判据会把人锁死在错误的版本上：
     * <ul>
     *   <li>5 月某周按「标准档」结出阈值 1800、指纹 F 的版本 v1；</li>
     *   <li>6 月该用户调进研发部，但研发档恰好也是 1800 分钟——阈值没变，指纹 F 没变；</li>
     *   <li>重算时旧逻辑在历史里找到 v1 命中，于是<b>原样复用 v1</b>：
     *       {@code rule_id} 还是旧规则的、{@code base_required_minutes_per_week} 还是旧档的原值，
     *       界面上「本周按哪条规则算的」永远停在调岗之前。阈值相同并不代表同一档位。</li>
     * </ul>
     * <p>正确语义只有一条：「本次结论与<b>我现在的结论</b>是否一致」。所以判据先定位该 user+week 的
     * {@code calculation_version} 最大值那一行，再比它一个人。比过去多出的
     * {@code rule_id} 与 {@code base_required_minutes_per_week}，正是为了让「档位变了但分钟数没变」
     * 这种情况也能产生新版本——{@code matchedBy / grade} 这类只影响可解释性的字段不进指纹，
     * 否则一条规则的改名会让全公司下周凭空多出一版。
     *
     * @param userId                    用户编号
     * @param weekStart                 考勤周周一
     * @param ruleId                    本次命中的规则编号（兜底为 {@code 0}）
     * @param baseRequiredMinutesPerWeek 档位给出的原始阈值（<b>未</b>按请假折算）
     * @param requiredMinutesPerWeek    本周实际适用的阈值（<b>已</b>按请假折算）
     * @param punchFingerprint          打卡 + 请假指纹
     * @return 与本次结论完全一致的<b>最新</b>版本；没有则 {@code null}
     */
    default ForayAttendanceWeeklySummaryDO selectByFingerprint(Long userId, LocalDate weekStart,
                                                             Long ruleId,
                                                             Integer baseRequiredMinutesPerWeek,
                                                             Integer requiredMinutesPerWeek,
                                                             String punchFingerprint) {
        // 先取最新版本：判据是「本次结论 vs 我现在的结论」，不是「历史上是否出现过」
        ForayAttendanceWeeklySummaryDO latest = selectLatestByUserIdAndWeekStart(userId, weekStart);
        if (latest == null) {
            return null;
        }
        if (!Objects.equals(latest.getRuleId(), ruleId)
                || !Objects.equals(latest.getBaseRequiredMinutesPerWeek(), baseRequiredMinutesPerWeek)
                || !Objects.equals(latest.getRequiredMinutesPerWeek(), requiredMinutesPerWeek)
                || !Objects.equals(latest.getPunchFingerprint(), punchFingerprint)) {
            return null;
        }
        return latest;
    }

    /**
     * 本人周结算分页。
     */
    default PageResult<ForayAttendanceWeeklySummaryDO> selectPage(Long userId, ForayAttendanceWeekPageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<ForayAttendanceWeeklySummaryDO>()
                .eq(ForayAttendanceWeeklySummaryDO::getUserId, userId)
                .betweenIfPresent(ForayAttendanceWeeklySummaryDO::getWeekStartDate, reqVO.getWeekStartDate())
                .eqIfPresent(ForayAttendanceWeeklySummaryDO::getMetRequired, reqVO.getMetRequired())
                .orderByDesc(ForayAttendanceWeeklySummaryDO::getWeekStartDate)
                .orderByDesc(ForayAttendanceWeeklySummaryDO::getCalculationVersion));
    }

    /**
     * 管理端周结算分页：只返回每人每周的<b>最新版本</b>。
     *
     * <p>「最新版本」条件必须写在 SQL 里（M3）：若在 Service 里把行捞回来再过滤，
     * 一页 10 行可能被过滤成 3 行，而 {@code total} 仍是 10——分页数字与内容自相矛盾，
     * 并且每行还要再查一次最新版本（N+1）。子查询走
     * {@code uk_user_week_version} 唯一索引，代价可以忽略。
     */
    default PageResult<ForayAttendanceWeeklySummaryDO> selectPage(ForayAttendanceWeekPageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<ForayAttendanceWeeklySummaryDO>()
                .eqIfPresent(ForayAttendanceWeeklySummaryDO::getUserId, reqVO.getUserId())
                .betweenIfPresent(ForayAttendanceWeeklySummaryDO::getWeekStartDate, reqVO.getWeekStartDate())
                .eqIfPresent(ForayAttendanceWeeklySummaryDO::getMetRequired, reqVO.getMetRequired())
                .orderByDesc(ForayAttendanceWeeklySummaryDO::getWeekStartDate)
                .orderByAsc(ForayAttendanceWeeklySummaryDO::getUserId)
                .orderByDesc(ForayAttendanceWeeklySummaryDO::getCalculationVersion));
    }

    /**
     * 本查询覆盖上面 default {@code selectPage(reqVO)} 的同名绑定（MyBatis 优先用注解 SQL）。
     *
     * <p><b>第一个参数必须是 IPage</b>：MyBatis-Plus 的 {@code PaginationInnerInterceptor}
     * 只拦截首个参数为 {@code IPage} 的方法。少了它，注解 SQL 会照常执行但<b>不做分页</b>，
     * 且 MyBatis 不会把结果映射回返回类型（{@code PageResult} 不是 MyBatis 认识的结果容器），
     * 于是方法返回 {@code null}，调用方在 {@code page.getList()} 处抛 NPE。
     *
     * <p><b>weekStartDate 只传一天（M5）</b>：旧 SQL 写成 {@code BETWEEN [0] AND [1]}，
     * 数组只有 1 个元素时上界求值为 {@code null}，{@code BETWEEN} 恒为假（MySQL 里甚至先报错），
     * 前端「按某一周筛选」只传周一就会把接口打成 500。这里改成
     * 「{@code >= [0]}，只有传了第二天才追加 {@code <= [1]}」：
     * 单值语义 = 「该周（那天所在考勤周）及之后」，与分页 {@code betweenIfPresent} 传单值时的口径一致。
     * {@code <} 必须写成 {@code &lt;}，否则 XML 的 {@code <script>} 解析直接失败。
     *
     * @param page  由 {@link MyBatisUtils#buildPage} 构造的分页对象
     * @param reqVO 分页条件
     * @return 仅最新版本的分页结果
     */
    @Select("<script>"
            + "SELECT s.* FROM foray_attendance_weekly_summary s "
            + "WHERE s.deleted = 0 "
            + "AND s.calculation_version = (SELECT MAX(s2.calculation_version) FROM foray_attendance_weekly_summary s2 "
            + "   WHERE s2.deleted = 0 AND s2.user_id = s.user_id AND s2.week_start_date = s.week_start_date "
            + "   AND s2.tenant_id = s.tenant_id) "
            + "<if test='reqVO.userId != null'>AND s.user_id = #{reqVO.userId} </if>"
            + "<if test='reqVO.weekStartDate != null and reqVO.weekStartDate.length > 0'>"
            + "AND s.week_start_date &gt;= #{reqVO.weekStartDate[0]} "
            + "<if test='reqVO.weekStartDate.length > 1'>"
            + "AND s.week_start_date &lt;= #{reqVO.weekStartDate[1]} "
            + "</if>"
            + "</if>"
            + "<if test='reqVO.metRequired != null'>AND s.met_required = #{reqVO.metRequired} </if>"
            + "ORDER BY s.week_start_date DESC, s.user_id ASC, s.calculation_version DESC"
            + "</script>")
    IPage<ForayAttendanceWeeklySummaryDO> selectLatestVersionPage(IPage<ForayAttendanceWeeklySummaryDO> page,
                                                                 @Param("reqVO") ForayAttendanceWeekPageReqVO reqVO);

    /**
     * 统计某周已结算的人数（Job 运行摘要用）。
     */
    default Long selectCountByWeekStart(LocalDate weekStart) {
        return selectCount(new LambdaQueryWrapperX<ForayAttendanceWeeklySummaryDO>()
                .eq(ForayAttendanceWeeklySummaryDO::getWeekStartDate, weekStart));
    }


    /**
     * 查询区间内「已有结算版本」的用户周去重集合（供规则变更后做有界变更重算）。
     *
     * <p>只取 user_id + week_start_date，按从新到旧、用户升序稳定输出。
     */
    @Select("SELECT DISTINCT user_id, week_start_date FROM foray_attendance_weekly_summary "
            + "WHERE week_start_date >= #{from} AND week_start_date <= #{to} "
            + "ORDER BY week_start_date DESC, user_id ASC")
    List<ForayAttendanceWeeklySummaryDO> selectSettledUserWeeks(@Param("from") LocalDate from,
                                                                 @Param("to") LocalDate to);

}
