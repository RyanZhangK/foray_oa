package cn.foray.oa.server.service.procurement;

import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementApproveLogRespVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementApproveReqVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementPageReqVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementRespVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementSaveReqVO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;

import java.util.List;

/**
 * Foray 采购单 Service。
 *
 * <p>四条口径必须由本接口的实现类保证（与 {@code 阶段 0 字段对照} 2.8 节对齐）：
 * <ol>
 *   <li><b>编号唯一</b>：{@code code} 只在创建时生成一次，走
 *       {@code foray_proc_code_seq} 的行锁取号，事务内自增；改单不换号；</li>
 *   <li><b>总价快照</b>：{@code totalPrice = unitPrice * quantity}，由服务端算，前端传的一律忽略；</li>
 *   <li><b>组长批复受限</b>：{@code leaderApproval} 只有能审批的角色可在
 *       {@link #approveProcurement} 里改，通用保存不接受这个字段；</li>
 *   <li><b>组维度读写</b>：列表按可见组过滤，写入前校验申请组可写。</li>
 * </ol>
 */
public interface ForayProcurementService {

    /**
     * 创建采购单。
     *
     * @param reqVO  保存参数
     * @param userId 登录用户编号
     * @return 新建编号
     */
    Long createProcurement(ForayProcurementSaveReqVO reqVO, Long userId);

    /**
     * 修改采购单；不接受 {@code code} 与 {@code leaderApproval}。
     *
     * @param reqVO  保存参数（必须带 id）
     * @param userId 登录用户编号
     */
    void updateProcurement(ForayProcurementSaveReqVO reqVO, Long userId);

    /**
     * 删除采购单（逻辑删除，仅站长 / 维护员 / 组长）。
     *
     * @param id     采购单编号
     * @param userId 登录用户编号
     */
    void deleteProcurement(Long id, Long userId);

    /**
     * 取单条详情。
     *
     * @param id     采购单编号
     * @param userId 登录用户编号
     * @return 详情
     */
    ForayProcurementRespVO getProcurement(Long id, Long userId);

    /**
     * 分页查询（按可见组过滤）。
     *
     * @param reqVO  分页条件
     * @param userId 登录用户编号
     * @return 分页结果
     */
    PageResult<ForayProcurementRespVO> getProcurementPage(ForayProcurementPageReqVO reqVO, Long userId);

    /**
     * 组长批复：唯一能改 {@code leader_approval} 的入口。
     *
     * @param id     采购单编号
     * @param reqVO  批复参数
     * @param userId 登录用户编号
     */
    void approveProcurement(Long id, ForayProcurementApproveReqVO reqVO, Long userId);

    /**
     * 取某采购单的审批日志（新的在前）。
     *
     * <p>返回的是时间线：结论、意见、操作人（编号 + 姓名）、操作时刻、流程实例编号。
     * 操作人姓名查不到时给 {@code null}，不抛错——历史日志不能因为账号被删就整条时间线打不开。
     *
     * @param id     采购单编号
     * @param userId 登录用户编号
     * @return 审批时间线
     */
    List<ForayProcurementApproveLogRespVO> getApproveLogs(Long id, Long userId);

}