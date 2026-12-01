package cn.foray.oa.server.service.procurement;

import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementInvoiceListRespVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementInvoiceSaveReqVO;

/**
 * Foray 采购发票 Service。
 *
 * <p>发票是采购单的子资源，三条口径：
 * <ol>
 *   <li><b>权限跟随采购单</b>：能不能读 / 写一张发票，取决于它挂的那张采购单的申请组，
 *       与发票自己的列无关（见 {@link ForayProcurementAccessGuard}）；</li>
 *   <li><b>合计由服务端算</b>：列表接口一并返回 {@code totalAmount}，前端不要再自己加；</li>
 *   <li><b>不碰采购单总价</b>：{@code foray_procurement.total_price} 是「单价 × 数量」的申请快照，
 *       发票金额是实际报销口径，两者不自动对齐——差额本来就是人工要对账的东西。</li>
 * </ol>
 */
public interface ForayProcurementInvoiceService {

    /**
     * 取某采购单的发票列表与合计金额。
     *
     * @param procurementId 采购单编号
     * @param userId        登录用户编号
     * @return 发票列表（开票日期新的在前）、合计金额、张数
     */
    ForayProcurementInvoiceListRespVO getInvoiceList(Long procurementId, Long userId);

    /**
     * 新增一张发票。
     *
     * @param reqVO  发票参数
     * @param userId 登录用户编号
     * @return 新建发票编号
     */
    Long createInvoice(ForayProcurementInvoiceSaveReqVO reqVO, Long userId);

    /**
     * 删除一张发票（逻辑删除）。
     *
     * @param id     发票编号
     * @param userId 登录用户编号
     */
    void deleteInvoice(Long id, Long userId);

}