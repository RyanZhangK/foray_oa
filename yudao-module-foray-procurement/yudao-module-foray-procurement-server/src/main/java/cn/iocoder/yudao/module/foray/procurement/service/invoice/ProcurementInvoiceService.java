package cn.iocoder.yudao.module.foray.procurement.service.invoice;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.vo.ProcurementInvoicePageReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.vo.ProcurementInvoiceSaveVO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementInvoiceDO;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 采购发票 Service 接口
 *
 * @author foray
 */
public interface ProcurementInvoiceService {

    /**
     * 上传发票文件并创建发票记录。
     *
     * 文件本体交给 infra FileApi 落盘，本模块只保存返回的 url 与元数据；
     * 上传前校验申请存在、处于可编辑状态、且当前用户是申请人。
     *
     * @param loginUserId 当前登录用户
     * @param saveVO      发票元数据
     * @param file        发票文件
     * @return 发票编号
     */
    Long createInvoice(Long loginUserId, ProcurementInvoiceSaveVO saveVO, MultipartFile file);

    /**
     * 修改发票元数据（不接收文件、不接收 fileUrl；仅申请人本人可改，且采购申请仍可编辑）
     */
    void updateInvoice(Long loginUserId, ProcurementInvoiceSaveVO updateReqVO);

    /**
     * 删除发票（同步删除数据库记录；infra 文件按策略保留，不对外暴露直链）
     */
    void deleteInvoice(Long loginUserId, Long id);

    /**
     * 读取发票文件内容（下载）。必须校验业务归属，禁止公开直链。
     *
     * @param loginUserId 当前登录用户
     * @param id          发票编号
     * @param admin       是否拥有审批/管理权限（foray:procurement:invoice:query）
     */
    byte[] getInvoiceContent(Long loginUserId, Long id, boolean admin);

    /**
     * 读取发票文件内容（按申请编号 + 发票编号双键定位，额外一层归属校验）
     */
    byte[] getInvoiceContentByApplication(Long loginUserId, Long applicationId, Long id, boolean admin);

    ProcurementInvoiceDO getInvoice(Long id);

    List<ProcurementInvoiceDO> getInvoiceListByApplicationId(Long applicationId);

    /**
     * 分页查询发票
     *
     * @param reqVO       查询条件
     * @param loginUserId 当前登录用户
     * @param admin       是否拥有查看全部权限（foray:procurement:query）；
     *                    否则必须带 applicationId，且只能查询本人发起的采购申请下的发票
     */
    PageResult<ProcurementInvoiceDO> getInvoicePage(ProcurementInvoicePageReqVO reqVO, Long loginUserId,
                                                    boolean admin);

}