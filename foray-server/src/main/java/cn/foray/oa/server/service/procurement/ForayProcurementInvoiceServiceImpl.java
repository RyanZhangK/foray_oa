package cn.foray.oa.server.service.procurement;

import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementInvoiceListRespVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementInvoiceRespVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementInvoiceSaveReqVO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementDO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementInvoiceDO;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementInvoiceMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementMapper;
import cn.foray.oa.server.enums.ForayErrorCodeConstants;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import static cn.foray.oa.module.core.business.ForayDueRule.ZONE;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROCUREMENT_AMOUNT_INVALID;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.PROCUREMENT_NOT_EXISTS;

/**
 * Foray 采购发票 Service 实现。
 *
 * <p>权限判定的落点：发票自己没有组，读 / 写权限一律<b>继承采购单</b>，
 * 走 {@link ForayProcurementAccessGuard}；写之前再多一道
 * {@link ForayDataScopeHelper#requireWritable} 拦掉访客角色（只读账号不该因为所属部门碰巧
 * 覆盖到该组就能写）。
 */
@Service
public class ForayProcurementInvoiceServiceImpl implements ForayProcurementInvoiceService {

    @Resource
    private ForayProcurementInvoiceMapper invoiceMapper;

    @Resource
    private ForayProcurementMapper procurementMapper;

    @Resource
    private ForayDataScopeHelper dataScopeHelper;

    @Resource
    private ForayProcurementAccessGuard accessGuard;

    @Override
    public ForayProcurementInvoiceListRespVO getInvoiceList(Long procurementId, Long userId) {
        ForayProcurementDO procurement = validateProcurementExists(procurementId);
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        accessGuard.requireReadable(procurement.getId(), scope);

        List<ForayProcurementInvoiceRespVO> list = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (ForayProcurementInvoiceDO invoice : invoiceMapper.selectListByProcurementId(procurementId)) {
            list.add(toRespVO(invoice));
            if (invoice.getAmount() != null) {
                total = total.add(invoice.getAmount());
            }
        }
        ForayProcurementInvoiceListRespVO respVO = new ForayProcurementInvoiceListRespVO();
        respVO.setList(list);
        // 统一两位小数：空列表返回 0.00 而不是 0 或 null，前端「合计」格永远有值可显示
        respVO.setTotalAmount(total.setScale(2, RoundingMode.HALF_UP));
        respVO.setCount(list.size());
        return respVO;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createInvoice(ForayProcurementInvoiceSaveReqVO reqVO, Long userId) {
        ForayProcurementDO procurement = validateProcurementExists(reqVO.getProcurementId());
        // 第一道：角色层（访客只读）；第二道：组层（必须能写这张采购单所属组）
        dataScopeHelper.requireWritable(userId);
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        accessGuard.requireWritable(procurement.getId(), scope);

        // 金额校验在这里再做一次：@DecimalMin 只护 Controller 入口，
        // Service 被别的服务（如批量导入）直接调用时不该漏掉
        if (reqVO.getAmount() == null || reqVO.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new ServiceException(PROCUREMENT_AMOUNT_INVALID);
        }

        ForayProcurementInvoiceDO invoice = new ForayProcurementInvoiceDO();
        invoice.setProcurementId(procurement.getId());
        invoice.setInvoiceNo(blankToNull(reqVO.getInvoiceNo()));
        invoice.setAmount(reqVO.getAmount().setScale(2, RoundingMode.HALF_UP));
        invoice.setIssuedDate(reqVO.getIssuedDate());
        invoice.setFileId(reqVO.getFileId());
        invoice.setRemark(blankToNull(reqVO.getRemark()));
        invoiceMapper.insert(invoice);
        return invoice.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteInvoice(Long id, Long userId) {
        ForayProcurementInvoiceDO invoice = id == null ? null : invoiceMapper.selectById(id);
        if (invoice == null) {
            throw new ServiceException(ForayErrorCodeConstants.PROCUREMENT_INVOICE_NOT_EXISTS);
        }
        ForayProcurementDO procurement = validateProcurementExists(invoice.getProcurementId());
        dataScopeHelper.requireWritable(userId);
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        accessGuard.requireWritable(procurement.getId(), scope);
        // 逻辑删除由 MyBatis-Plus 注入 deleted = 1；infra_file 里的扫描件不动（同采购单附件口径）
        invoiceMapper.deleteById(id);
    }

    // ==================== 内部 ====================

    private ForayProcurementDO validateProcurementExists(Long procurementId) {
        ForayProcurementDO procurement = procurementId == null ? null : procurementMapper.selectById(procurementId);
        if (procurement == null) {
            throw new ServiceException(PROCUREMENT_NOT_EXISTS);
        }
        return procurement;
    }

    /**
     * DO → RespVO：开票日期保持 LocalDate（框架出参是 [年,月,日]），录入时间转毫秒时间戳。
     */
    private static ForayProcurementInvoiceRespVO toRespVO(ForayProcurementInvoiceDO invoice) {
        ForayProcurementInvoiceRespVO vo = BeanUtils.toBean(invoice, ForayProcurementInvoiceRespVO.class);
        vo.setCreateTime(invoice.getCreateTime() == null ? null
                : invoice.getCreateTime().atZone(ZONE).toInstant().toEpochMilli());
        return vo;
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

}