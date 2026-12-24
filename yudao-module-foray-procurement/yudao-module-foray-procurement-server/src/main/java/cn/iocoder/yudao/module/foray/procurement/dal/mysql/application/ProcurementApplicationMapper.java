package cn.iocoder.yudao.module.foray.procurement.dal.mysql.application;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationPageReqVO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementBusinessStatusEnum;
import cn.iocoder.yudao.module.foray.procurement.util.ProcurementDataScope;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;


/**
 * 采购申请 Mapper
 *
 * 所有状态流转都用「条件 UPDATE」实现：只有当前状态/实例号满足预期时才更新成功，
 * 重复的回调（重放）会得到 0 行更新，从而天然幂等。
 *
 * @author foray
 */
@Mapper
public interface ProcurementApplicationMapper extends BaseMapperX<ProcurementApplicationDO> {
    /**
     * 行锁读取申请（资金登记/指定/还款锁序首位）。
     */
    @Select("SELECT * FROM foray_procurement_application WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    ProcurementApplicationDO selectByIdForUpdate(@Param("id") Long id);


    default ProcurementApplicationDO selectByApplicationNo(String applicationNo) {
        return selectOne(ProcurementApplicationDO::getApplicationNo, applicationNo);
    }

    default ProcurementApplicationDO selectByProcessInstanceId(String processInstanceId) {
        return selectOne(ProcurementApplicationDO::getProcessInstanceId, processInstanceId);
    }

    /**
     * 分页查询（OA-04 / OA-07）：where 条件与统计共用 {@link #buildQueryWrapper}，保证 total 与列表一致。
     */
    default PageResult<ProcurementApplicationDO> selectPage(ProcurementApplicationPageReqVO reqVO,
                                                             ProcurementDataScope scope) {
        QueryWrapper<ProcurementApplicationDO> query = buildQueryWrapper(reqVO, scope);
        query.lambda().orderByDesc(ProcurementApplicationDO::getId);
        return selectPage(reqVO, query);
    }

    /**
     * 单条聚合 SQL 统计（OA-05/12）：与列表同 where，一次查询返回全部计数与已审批金额。
     */
    default Map<String, Object> selectStatistics(ProcurementApplicationPageReqVO reqVO, ProcurementDataScope scope) {
        QueryWrapper<ProcurementApplicationDO> query = buildQueryWrapper(reqVO, scope);
        query.select("COUNT(*) AS totalCount",
                "SUM(CASE WHEN business_status = 0 THEN 1 ELSE 0 END) AS status0",
                "SUM(CASE WHEN business_status = 1 THEN 1 ELSE 0 END) AS status1",
                "SUM(CASE WHEN business_status = 2 THEN 1 ELSE 0 END) AS status2",
                "SUM(CASE WHEN business_status = 3 THEN 1 ELSE 0 END) AS status3",
                "SUM(CASE WHEN business_status = 4 THEN 1 ELSE 0 END) AS status4",
                "SUM(CASE WHEN business_status = 5 THEN 1 ELSE 0 END) AS status5",
                "SUM(CASE WHEN business_status = 6 THEN 1 ELSE 0 END) AS status6",
                "SUM(CASE WHEN business_status = 7 THEN 1 ELSE 0 END) AS status7",
                "SUM(CASE WHEN business_status IN (3, 6, 7) THEN total_amount ELSE 0 END) AS approvedAmount");
        List<Map<String, Object>> rows = selectMaps(query);
        return rows == null || rows.isEmpty() ? Map.of() : rows.get(0);
    }

    /**
     * 分页 / 列表 / 统计共用的 where 构建：过滤参数 + 数据范围收窄。
     *
     * <p>{@code scope} 为 SELF 时强制 startUserId=登录用户（忽略前端传值）；
     * DEPT 时在「本部门或本人」范围内再叠加 startUserId 过滤；ALL 时才允许按 startUserId 任意收窄。
     */
    static QueryWrapper<ProcurementApplicationDO> buildQueryWrapper(ProcurementApplicationPageReqVO reqVO,
                                                                    ProcurementDataScope scope) {
        QueryWrapper<ProcurementApplicationDO> query = new QueryWrapper<>();
        LambdaQueryWrapper<ProcurementApplicationDO> wrapper = query.lambda();
        wrapper.eq(reqVO.getApplicationNo() != null && !reqVO.getApplicationNo().isBlank(),
                        ProcurementApplicationDO::getApplicationNo, reqVO.getApplicationNo())
                .eq(reqVO.getSeason() != null && !reqVO.getSeason().isBlank(),
                        ProcurementApplicationDO::getSeason, reqVO.getSeason())
                .eq(reqVO.getCategory1() != null && !reqVO.getCategory1().isBlank(),
                        ProcurementApplicationDO::getCategory1, reqVO.getCategory1());
        if (reqVO.getBusinessStatuses() != null && !reqVO.getBusinessStatuses().isEmpty()) {
            wrapper.in(ProcurementApplicationDO::getBusinessStatus, reqVO.getBusinessStatuses());
        } else {
            wrapper.eq(reqVO.getBusinessStatus() != null,
                    ProcurementApplicationDO::getBusinessStatus, reqVO.getBusinessStatus());
        }
        LocalDateTime[] createTime = reqVO.getCreateTime();
        if (createTime != null && createTime.length == 2 && createTime[0] != null && createTime[1] != null) {
            wrapper.between(ProcurementApplicationDO::getCreateTime, createTime[0], createTime[1]);
        }
        if (scope != null && scope.isSelfOnly()) {
            // 非授权者/仅本人：忽略前端 startUserId，强制按登录用户收窄
            wrapper.eq(ProcurementApplicationDO::getStartUserId, scope.getLoginUserId());
        } else {
            wrapper.eq(reqVO.getStartUserId() != null,
                    ProcurementApplicationDO::getStartUserId, reqVO.getStartUserId());
            if (scope != null && !scope.isAll()) {
                wrapper.and(w -> w.eq(ProcurementApplicationDO::getStartUserId, scope.getLoginUserId())
                        .or().in(ProcurementApplicationDO::getDeptId, scope.getDeptIds()));
            }
        }
        return query;
    }

    /**
     * 当前数据范围内可见的申请 id 列表（发票按范围分页且未指定申请时使用）。
     */
    default List<Long> selectIdsByScope(ProcurementDataScope scope) {
        if (scope == null || scope.isAll()) {
            return selectList().stream().map(ProcurementApplicationDO::getId).collect(Collectors.toList());
        }
        QueryWrapper<ProcurementApplicationDO> query = new QueryWrapper<>();
        LambdaQueryWrapper<ProcurementApplicationDO> wrapper = query.lambda();
        if (scope.isSelfOnly()) {
            wrapper.eq(ProcurementApplicationDO::getStartUserId, scope.getLoginUserId());
        } else {
            wrapper.and(w -> w.eq(ProcurementApplicationDO::getStartUserId, scope.getLoginUserId())
                    .or().in(ProcurementApplicationDO::getDeptId, scope.getDeptIds()));
        }
        query.select("id");
        return selectList(query).stream().map(ProcurementApplicationDO::getId).collect(Collectors.toList());
    }

    /**
     * 对账候选记录：在途(1/2) 或 草稿/驳回/取消但带有流程实例号（疑似孤儿/旧实例）。
     */
    static LambdaQueryWrapper<ProcurementApplicationDO> buildReconcileCandidateQuery() {
        return new LambdaQueryWrapper<ProcurementApplicationDO>()
                .and(w -> w.in(ProcurementApplicationDO::getBusinessStatus,
                                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(),
                                ProcurementBusinessStatusEnum.APPROVING.getStatus())
                        .or(x -> x.in(ProcurementApplicationDO::getBusinessStatus,
                                        ProcurementBusinessStatusEnum.DRAFT.getStatus(),
                                        ProcurementBusinessStatusEnum.REJECTED.getStatus(),
                                        ProcurementBusinessStatusEnum.CANCELLED.getStatus())
                                .isNotNull(ProcurementApplicationDO::getProcessInstanceId)));
    }

    default long selectReconcileCandidateCount() {
        return selectCount(buildReconcileCandidateQuery());
    }

    /**
     * 有界扫描对账候选记录（按 id 升序；修复后离开候选集合，下一次可继续扫描）。
     */
    default List<ProcurementApplicationDO> selectReconcileCandidates(int limit) {
        LambdaQueryWrapper<ProcurementApplicationDO> query = buildReconcileCandidateQuery();
        query.orderByAsc(ProcurementApplicationDO::getId).last("LIMIT " + limit);
        return selectList(query);
    }

    /**
     * 占用流程实例编号（提交审批前的防重复提交闸门）
     *
     * 只有「当前没有流程实例号」时才允许占位；占位值先写哨兵，避免并发提交各自发起一个 BPM 流程。
     *
     * @return 影响行数，1 表示占位成功，0 表示已经有人先占了
     */
    default int updateProcessInstanceIdIfAbsent(Long id, String processInstanceId) {
        return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .set(ProcurementApplicationDO::getProcessInstanceId, processInstanceId)
                .set(ProcurementApplicationDO::getBusinessStatus,
                        ProcurementBusinessStatusEnum.SUBMITTED.getStatus())
                .eq(ProcurementApplicationDO::getId, id)
                .isNull(ProcurementApplicationDO::getProcessInstanceId));
    }

    /**
     * 已驳回单据重新提交时的条件占位（OA-06）：
     * 只有当前仍是 REJECTED 且实例号等于旧值（旧值可为 NULL）时才允许占用新的占位值。
     *
     * @param id                   申请编号
     * @param oldProcessInstanceId 驳回时保留的旧实例号，可为 null
     * @param placeholder          占位值
     * @return 影响行数，1 表示占位成功，0 表示状态/实例号已变化（并发提交或已处理）
     */
    default int updateProcessInstanceIdFromRejected(Long id, String oldProcessInstanceId, String placeholder) {
        LambdaUpdateWrapper<ProcurementApplicationDO> wrapper = new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .set(ProcurementApplicationDO::getProcessInstanceId, placeholder)
                .set(ProcurementApplicationDO::getBusinessStatus,
                        ProcurementBusinessStatusEnum.SUBMITTED.getStatus())
                .eq(ProcurementApplicationDO::getId, id)
                .eq(ProcurementApplicationDO::getBusinessStatus,
                        ProcurementBusinessStatusEnum.REJECTED.getStatus());
        if (oldProcessInstanceId == null) {
            wrapper.isNull(ProcurementApplicationDO::getProcessInstanceId);
        } else {
            wrapper.eq(ProcurementApplicationDO::getProcessInstanceId, oldProcessInstanceId);
        }
        return update(null, wrapper);
    }

    /**
     * 对账修复：本地仍是占位实例号时，回填 BPM 真实实例号并同步业务状态（OA-06）。
     */
    default int updatePlaceholderToInstance(Long id, String placeholder, String processInstanceId,
                                            Integer businessStatus) {
        return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .set(ProcurementApplicationDO::getProcessInstanceId, processInstanceId)
                .set(ProcurementApplicationDO::getBusinessStatus, businessStatus)
                .eq(ProcurementApplicationDO::getId, id)
                .eq(ProcurementApplicationDO::getProcessInstanceId, placeholder)
                .in(ProcurementApplicationDO::getBusinessStatus,
                        ProcurementBusinessStatusEnum.SUBMITTED.getStatus(),
                        ProcurementBusinessStatusEnum.APPROVING.getStatus()));
    }

    /**
     * 回填真实流程实例编号（占位成功后调用）
     */
    default int updateProcessInstanceId(Long id, String placeholder, String processInstanceId) {
        return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .set(ProcurementApplicationDO::getProcessInstanceId, processInstanceId)
                .eq(ProcurementApplicationDO::getId, id)
                .eq(ProcurementApplicationDO::getProcessInstanceId, placeholder));
    }

    /**
     * 清空流程实例编号（撤销占位中的单据后允许用户再次发起）
     *
     * 注意：MyBatis-Plus 的 {@code set(column, null)} 默认会被忽略（更新策略 NOT_NULL），这里用 {@code setSql} 显式置 NULL。
     */
    default int updateProcessInstanceIdToNull(Long id, String processInstanceId,
                                              Integer businessStatus) {
        return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .setSql("process_instance_id = NULL")
                .set(ProcurementApplicationDO::getBusinessStatus, businessStatus)
                .eq(ProcurementApplicationDO::getId, id)
                .eq(ProcurementApplicationDO::getProcessInstanceId, processInstanceId));
    }

    /**
     * 审批结果回写（幂等）：仅当实例号匹配且业务状态仍在审批中时才生效
     *
     * @param id                申请编号
     * @param processInstanceId BPM 事件里的流程实例编号
     * @param businessStatus    目标业务状态
     * @param reason            终结原因，可空
     * @return 影响行数，0 表示已被处理过（重放）或实例号不匹配
     */
    default int updateBusinessStatusByProcessInstance(Long id, String processInstanceId,
                                                     Integer businessStatus, String reason) {
        return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .set(ProcurementApplicationDO::getBusinessStatus, businessStatus)
                .set(reason != null, ProcurementApplicationDO::getReason, reason)
                .eq(ProcurementApplicationDO::getId, id)
                .eq(ProcurementApplicationDO::getProcessInstanceId, processInstanceId)
                .in(ProcurementApplicationDO::getBusinessStatus,
                        ProcurementBusinessStatusEnum.SUBMITTED.getStatus(),
                        ProcurementBusinessStatusEnum.APPROVING.getStatus()));
    }

    /**
     * SUBMITTED → APPROVING（收到 RUNNING 事件时把申请推进为审批中）
     *
     * <p><b>必须同时匹配流程实例号</b>：撤销后重新提交会换一个新的实例号，
     * 若只按 {@code id + business_status} 更新，旧实例迟到的 RUNNING 事件会把新单据推成 APPROVING。
     * 与 {@link #updateBusinessStatusByProcessInstance} 的条件保持同一口径。
     *
     * @param id                申请编号
     * @param processInstanceId BPM 事件里的流程实例编号
     * @param expectedStatus    期望的当前状态
     * @param businessStatus    目标状态
     * @return 影响行数，0 表示状态不符或实例号不匹配
     */
    default int updateBusinessStatusIfCurrent(Long id, String processInstanceId,
                                              Integer expectedStatus, Integer businessStatus) {
        return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .set(ProcurementApplicationDO::getBusinessStatus, businessStatus)
                .eq(ProcurementApplicationDO::getId, id)
                .eq(ProcurementApplicationDO::getProcessInstanceId, processInstanceId)
                .eq(ProcurementApplicationDO::getBusinessStatus, expectedStatus));
    }

    /**
     * 主动取消：仅当实例号匹配且仍在审批中时，改为 CANCELLED 并保留实例号以便回溯
     */
    default int updateCancelled(Long id, String processInstanceId, String reason) {
        return updateBusinessStatusByProcessInstance(id, processInstanceId,
                ProcurementBusinessStatusEnum.CANCELLED.getStatus(), reason);
    }

    /**
     * 完成采购（APPROVED → PURCHASED）
     */
    default int updatePurchased(Long id) {
        return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .set(ProcurementApplicationDO::getBusinessStatus,
                        ProcurementBusinessStatusEnum.PURCHASED.getStatus())
                .eq(ProcurementApplicationDO::getId, id)
                .eq(ProcurementApplicationDO::getBusinessStatus,
                        ProcurementBusinessStatusEnum.APPROVED.getStatus()));
    }

    /**
     * 关闭（APPROVED / PURCHASED → CLOSED）
     */
    default int updateClosed(Long id) {
        return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .set(ProcurementApplicationDO::getBusinessStatus,
                        ProcurementBusinessStatusEnum.CLOSED.getStatus())
                .eq(ProcurementApplicationDO::getId, id)
                .in(ProcurementApplicationDO::getBusinessStatus,
                        ProcurementBusinessStatusEnum.APPROVED.getStatus(),
                        ProcurementBusinessStatusEnum.PURCHASED.getStatus()));
    }

}