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
 * 写操作（挂目标 / 换目标）走通用 {@code BaseMapperX}。
 *
 * <h3>租户语义（sql 侧核对过 NAS 真实库，别按直觉改）</h3>
 * <ul>
 *   <li>本表 {@code tenant_id bigint NOT NULL DEFAULT 1}，而 {@code foray_attendance_rule} 里
 *       id=1 的全局档是 {@code tenant_id = 0}。两张表的 tenant 基数不同，
 *       <b>绝不能用固定值 1 或 0 去过滤</b>：查询由框架的多租户拦截器按当前登录租户自动拼
 *       {@code tenant_id = ?}，本 Mapper 不写任何字面量。跨租户场景（读全局档）必须在调用处
 *       显式 {@code TenantUtils.executeIgnore}，让「忽略租户」这件事在代码里可见而不是隐藏在 SQL 里。</li>
 *   <li>{@code deleted} 是 {@code bit(1) NOT NULL DEFAULT b'0'}。逻辑删除由 MP 按
 *       {@code Boolean deleted} 自动拼条件（框架统一生成），<b>不要手写</b> {@code deleted = 1}
 *       之类的数值比较——bit(1) 与 tinyint 的隐式转换让这种写法在不同库里行为不一致。</li>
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