package cn.iocoder.yudao.module.foray.attendance.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleTargetDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * 考勤规则适用对象 Mapper。
 *
 * <p>只有「按用户取」「按部门集合取」两种读法——取值链路在 Service 里，Mapper 不承载业务判断。
 * 写操作（挂目标 / 换目标）走 {@link BaseMapperX} 的通用方法；删除走下面显式声明的
 * {@link #deleteByRuleIdSet} / {@link #deleteByIdSet}（物理删除，理由见下）。
 *
 * <h3>本表<b>物理删除</b>，没有逻辑删除（bug 回归点，别按直觉改回去）</h3>
 * <p>{@link ForayAttendanceRuleTargetDO} 刻意不继承 {@code BaseDO}，所以 MP 的 {@code deleteById}
 * 就是 {@code DELETE FROM}、查询也不会拼 {@code deleted = 0}。原因是「唯一键 + 逻辑删除」在这张表上
 * 数学上不成立：{@code deleted} 只有 0/1 两个值，唯一键带它就导致同一个目标第二次删除撞键
 * （{@code Duplicate entry '1-3-USER-100-\x01'}），唯一键不带它又导致软删行占位、删了加不回来。
 * 本表是纯关联关系，没有审计价值，物理删除是唯一自洽的选择。
 *
 * <p>所以这里<b>不要</b>再给 {@link ForayAttendanceRuleTargetDO} 加回 {@code @TableLogic}、
 * 也不要手写 {@code deleted = ?} 条件：表里的 {@code deleted} 列只是留给滚动发布期间的旧 jar 与回滚，
 * 应用侧读写一律不管它。
 *
 * <h3>租户语义（sql 侧核对过 NAS 真实库，别按直觉改）</h3>
 * <ul>
 *   <li>本表 {@code tenant_id bigint NOT NULL DEFAULT 1}，而 {@code foray_attendance_rule} 里
 *       id=1 的全局档是 {@code tenant_id = 0}。两张表的 tenant 基数不同，
 *       <b>绝不能用固定值 1 或 0 去过滤</b>。本 DO 不继承 {@code TenantBaseDO}（见其类注释），
 *       框架的多租户拦截器对本表不生效，本 Mapper 也不写任何租户字面量；
 *       跨租户场景（读全局档）在调用处显式 {@code TenantUtils.executeIgnore}，让「忽略租户」
 *       这件事在代码里可见。</li>
 * </ul>
 *
 * <p>本表当前<b>0 行</b>（种子刻意不写死用户 id）：空表时两个方法都返回空列表，
 * 取值链路照常降级到 {@code ALL} 档 → 全局档 → 常量兜底，不会抛异常。
 */
@Mapper
public interface ForayAttendanceRuleTargetMapper extends BaseMapperX<ForayAttendanceRuleTargetDO> {

    /**
     * 取「适用于该用户」的全部规则编号（不限启停，由调用方与规则表联判）。
     */
    default List<Long> selectRuleIdsByUser(Long userId) {
        return selectList(new LambdaQueryWrapperX<ForayAttendanceRuleTargetDO>()
                .eq(ForayAttendanceRuleTargetDO::getTargetType, ForayAttendanceRuleTargetDO.TARGET_TYPE_USER)
                .eq(ForayAttendanceRuleTargetDO::getTargetId, userId))
                .stream()
                .map(ForayAttendanceRuleTargetDO::getRuleId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
    }

    /**
     * 取「适用于这些部门中任意一个」的全部规则编号。
     *
     * <p>入参由调用方拼成「用户所在部门 + 全部祖先部门」的集合——祖先链在这里展开成集合，
     * 而不是在 SQL 里做递归，是为了让 {@code DEPT} 命中判据只有一条等值 {@code IN}，不带隐含语义。
     *
     * @param deptIds 部门编号集合；空集合时直接返回空表（不发 {@code IN ()} 这种非法 SQL）
     */
    default List<Long> selectRuleIdsByDepts(Collection<Long> deptIds) {
        if (deptIds == null || deptIds.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapperX<ForayAttendanceRuleTargetDO>()
                .eq(ForayAttendanceRuleTargetDO::getTargetType, ForayAttendanceRuleTargetDO.TARGET_TYPE_DEPT)
                .in(ForayAttendanceRuleTargetDO::getTargetId, deptIds))
                .stream()
                .map(ForayAttendanceRuleTargetDO::getRuleId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
    }

    /**
     * 取「这些规则」的全部挂靠行，供 {@code GET /list} 一次性补齐所有规则的 targets。
     *
     * <p>列表页要展示「这条档位挂了谁」，逐条规则查一次就是 N+1：档位数上百时，
     * 列表接口会变成「一条规则一次 SQL」。这里按规则编号集合一次 {@code IN} 取回，
     * 由调用方按 {@code ruleId} 分组——分组是内存操作，代价与规则数无关的 SQL 次数才是重点。
     *
     * @param ruleIds 规则编号集合；空集合直接返回空列表（不发 {@code IN ()} 这种非法 SQL）
     * @return 挂靠行，按 {@code ruleId}、{@code id} 升序，保证前端按提交顺序展示
     */
    default List<ForayAttendanceRuleTargetDO> selectListByRuleIds(Collection<Long> ruleIds) {
        if (ruleIds == null || ruleIds.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapperX<ForayAttendanceRuleTargetDO>()
                .in(ForayAttendanceRuleTargetDO::getRuleId, ruleIds)
                .orderByAsc(ForayAttendanceRuleTargetDO::getRuleId)
                .orderByAsc(ForayAttendanceRuleTargetDO::getId));
    }

    /**
     * 物理删除某条规则下的全部挂靠行（规则被删时跟着走）。
     *
     * <p>用 {@code DELETE ... WHERE rule_id = ?} 而不是「查出来再逐行 {@code deleteById}」：
     * 规则可能挂了几百人，一条 SQL 与 N 条 SQL 的差别不只是往返次数，还有事务里持锁的时间。
     *
     * @param ruleId 规则编号
     * @return 实际删除的行数
     */
    default int deleteByRuleId(Long ruleId) {
        if (ruleId == null) {
            return 0;
        }
        return delete(new LambdaQueryWrapperX<ForayAttendanceRuleTargetDO>()
                .eq(ForayAttendanceRuleTargetDO::getRuleId, ruleId));
    }

    /**
     * 物理删除某条规则下的部分挂靠行（保存时差集里的「被移除项」）。
     *
     * <p>一次 {@code IN} 删完本轮所有被移除的行，而不是在循环里逐行 {@code deleteById}：
     * 换一批人时「删掉 20 个、加上 20 个」不该变成 40 次往返。
     *
     * @param ruleId 规则编号
     * @param ids    要删除的挂靠行主键；空集合时直接返回 0（不发 {@code IN ()} 这种非法 SQL）
     * @return 实际删除的行数
     */
    default int deleteByIdSet(Long ruleId, Collection<Long> ids) {
        if (ruleId == null || ids == null || ids.isEmpty()) {
            return 0;
        }
        return delete(new LambdaQueryWrapperX<ForayAttendanceRuleTargetDO>()
                .eq(ForayAttendanceRuleTargetDO::getRuleId, ruleId)
                .in(ForayAttendanceRuleTargetDO::getId, ids));
    }

    /**
     * 取「某条规则」的全部挂靠行，供保存时做差集比较（只增删变化的部分，不整表重建）。
     */
    default List<ForayAttendanceRuleTargetDO> selectListByRuleId(Long ruleId) {
        if (ruleId == null) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapperX<ForayAttendanceRuleTargetDO>()
                .eq(ForayAttendanceRuleTargetDO::getRuleId, ruleId)
                .orderByAsc(ForayAttendanceRuleTargetDO::getId));
    }

}