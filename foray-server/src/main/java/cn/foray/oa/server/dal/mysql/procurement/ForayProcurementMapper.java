package cn.foray.oa.server.dal.mysql.procurement;

import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementPageReqVO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementDO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * Foray 采购单 Mapper。
 *
 * <p>分页的组过滤口径与事项 / 项目完全一致：主责组（{@code foray_procurement_group.dept_id}）
 * 命中即可见；组员还能看到本组参与的申请。过滤条件整体包在 {@code and(...)} 里，
 * 空部门集合时用 {@code 1 = 0} 兜底，**绝不能退化成查全部**。
 */
@Mapper
public interface ForayProcurementMapper extends BaseMapperX<ForayProcurementDO> {

    /**
     * 「最近一次审批结论是退回」的子查询片段。
     *
     * <p>为什么要靠日志推导：{@code leader_approval} 是 {@code BIT(1) NOT NULL}，只有 0/1 两态，
     * 「已退回」和「未批复」在库里都是 0，只能由审批日志补出来。取的是 {@code MAX(id)}
     * ——与 {@code ForayProcurementApproveLogMapper} 的「operate_time 降序、id 降序」
     * 排序口径在「同一条采购单、同日多条日志」时可能分歧；这里用 id 是因为 id 单调递增，
     * 不依赖 operate_time 的精度（监听器写的是数据库毫秒时间，手工补录的历史行可能只有秒级）。
     *
     * <p>相关子查询里的表名写全 {@code foray_procurement.id}：wrapper 生成的语句不带别名。
     */
    String LATEST_LOG_REJECTED_TEMPLATE = "EXISTS (SELECT 1 FROM foray_procurement_approve_log l "
            + "WHERE l.procurement_id = %s.id AND l.deleted = 0 "
            + "AND l.id = (SELECT MAX(l2.id) FROM foray_procurement_approve_log l2 "
            + "WHERE l2.procurement_id = %s.id AND l2.deleted = 0) "
            + "AND l.result = 2)";

    /** wrapper 生成的语句不带别名，所以这里传全表名 {@code foray_procurement}。 */
    String LATEST_LOG_REJECTED = latestLogRejected("foray_procurement");

    /**
     * 「最近一条审批日志是退回」的谓词，可指定表别名。
     *
     * <p>为什么要带别名：原生 SQL 一旦写成 {@code FROM foray_procurement p}，
     * MySQL 就不再认 {@code foray_procurement.id}（实测 ERROR 1054），
     * 而总览的聚合 SQL 全都是带别名的。
     */
    static String latestLogRejected(String tableAlias) {
        return String.format(LATEST_LOG_REJECTED_TEMPLATE, tableAlias, tableAlias);
    }

    /**
     * 按可见范围分页。
     *
     * <p>{@code reqVO.getVisibleDeptIds() == null} 表示全量可见（站长 / 维护员），不加组条件；
     * 否则只返回主责组落在可见集合里的采购单。
     *
     * <p>三个新过滤的口径：
     * <ul>
     *   <li>{@code purchaserUserId}：等值，前端传的是「申请人」下拉的值；</li>
     *   <li>{@code leaderApproval}：0 未批复 / 1 已通过 / 2 已退回，三态口径见 {@link #LATEST_LOG_REJECTED}；</li>
     *   <li>{@code approvePending}：{@code true} 等价于 {@code leaderApproval = 0}。</li>
     * </ul>
     * 同时传 {@code leaderApproval} 与 {@code approvePending} 时以 {@code leaderApproval} 为准：
     * 显式给的三态比「待批」这个布尔更具体，两者并联会把 {@code leaderApproval = 1} 的条件挤成空集。
     *
     * @param reqVO 分页条件，可见部门由服务层填充
     * @return 分页结果
     */
    default PageResult<ForayProcurementDO> selectPage(ForayProcurementPageReqVO reqVO) {
        LambdaQueryWrapper<ForayProcurementDO> wrapper = new LambdaQueryWrapper<>();
        wrapper.like(reqVO.getName() != null && !reqVO.getName().isEmpty(),
                        ForayProcurementDO::getName, reqVO.getName())
                .eq(reqVO.getSeason() != null && !reqVO.getSeason().isEmpty(),
                        ForayProcurementDO::getSeason, reqVO.getSeason())
                .eq(reqVO.getCategory1() != null && !reqVO.getCategory1().isEmpty(),
                        ForayProcurementDO::getCategory1, reqVO.getCategory1())
                .eq(reqVO.getPurchased() != null, ForayProcurementDO::getPurchased, reqVO.getPurchased())
                .eq(reqVO.getInvoiceDone() != null, ForayProcurementDO::getInvoiceDone, reqVO.getInvoiceDone())
                .eq(reqVO.getPurchaserUserId() != null,
                        ForayProcurementDO::getPurchaserUserId, reqVO.getPurchaserUserId());
        applyLeaderApprovalFilter(wrapper, reqVO);
        List<Long> visibleDeptIds = reqVO.getVisibleDeptIds();
        if (visibleDeptIds != null) {
            // 组员视角：本组主责（foray_procurement_group 命中）∪ 本组参与的申请。
            // 整段包在 and(...) 里，与外层的 keyword / season 等筛选是并联关系，
            // 否则会退化成「命中任一筛选即可见」。空集合用 1 = 0 兜底，不能查全部。
            wrapper.and(inner -> {
                if (visibleDeptIds.isEmpty()) {
                    inner.apply("1 = 0");
                    return;
                }
                inner.inSql(ForayProcurementDO::getId,
                        "SELECT procurement_id FROM foray_procurement_group WHERE deleted = 0 AND dept_id IN ("
                                + joinIds(visibleDeptIds) + ")");
            });
        }
        wrapper.orderByDesc(ForayProcurementDO::getId);
        return selectPage(reqVO, wrapper);
    }

    /**
     * 追加组长审批三态过滤。
     *
     * @param wrapper 查询条件
     * @param reqVO   分页条件
     */
    private static void applyLeaderApprovalFilter(LambdaQueryWrapper<ForayProcurementDO> wrapper,
                                                  ForayProcurementPageReqVO reqVO) {
        Integer state = reqVO.getLeaderApproval();
        if (state == null && Boolean.TRUE.equals(reqVO.getApprovePending())) {
            state = ForayProcurementPageReqVO.LEADER_APPROVAL_PENDING;
        }
        if (state == null) {
            return;
        }
        if (state == ForayProcurementPageReqVO.LEADER_APPROVAL_APPROVED) {
            wrapper.eq(ForayProcurementDO::getLeaderApproval, Boolean.TRUE);
            return;
        }
        // 未批 / 退回：审批位都是 0，区别只在最近一条日志的结论
        wrapper.eq(ForayProcurementDO::getLeaderApproval, Boolean.FALSE);
        if (state == ForayProcurementPageReqVO.LEADER_APPROVAL_REJECTED) {
            wrapper.apply(LATEST_LOG_REJECTED);
        } else {
            wrapper.apply("NOT " + LATEST_LOG_REJECTED);
        }
    }

    /**
     * 按编号精确查（编号有唯一索引）。
     */
    default ForayProcurementDO selectByCode(String code) {
        return selectOne(ForayProcurementDO::getCode, code);
    }

    /**
     * 按编号集合批量查。
     */
    default List<ForayProcurementDO> selectListByIds(Collection<Long> ids) {
        return selectBatchIds(ids);
    }

    /**
     * 把编号集合拼成 SQL 的 {@code IN (1,2,3)} 片段。
     *
     * <p>只接受 {@link Long}：这些值来自 {@code system_dept.id} 与库内主键，
     * 不经过任何用户输入，因此没有注入面；用 {@code inSql} 而不是 {@code in(...)}
     * 是为了让子查询只走一次 {@code foray_procurement_group} 的索引扫描，
     * 而不是先查一遍 id 列表再 IN 回来。
     */
    private static String joinIds(Collection<Long> ids) {
        StringBuilder sb = new StringBuilder();
        for (Long id : ids) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id.longValue());
        }
        return sb.toString();
    }

}