package cn.iocoder.yudao.module.foray.procurement.service.fund;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.*;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.*;
import cn.iocoder.yudao.module.foray.procurement.enums.FundConstants;
import cn.iocoder.yudao.module.infra.api.file.FileApi;
import jakarta.annotation.Resource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants.*;

/**
 * 资金凭证上传/下载。文件本体落 infra，元数据落 foray_procurement_fund_voucher。
 */
@Service
public class FundAttachmentService {

    private static final Set<String> ALLOWED_TYPES = new HashSet<>(Arrays.asList(
            "application/pdf", "image/jpeg", "image/jpg", "image/png"));
    private static final Set<String> ALLOWED_BIZ = new HashSet<>(Arrays.asList(
            "PURCHASE", "PAYMENT", "REPAYMENT", "REFUND", "RECEIVABLE_RETURN", "REVERSAL", "RECONCILE"));
    private static final long MAX_READ_BYTES = 10L * 1024 * 1024;

    @Resource private FundSupport support;
    @Resource private FundVoucherMapper voucherMapper;
    @Resource private FundPaymentMapper paymentMapper;
    @Resource private FundPurchaseMapper purchaseMapper;
    @Resource private FundRepaymentMapper repaymentMapper;
    @Resource private FundRefundItemMapper refundItemMapper;
    @Resource private FundReceivableReturnMapper returnMapper;
    @Resource private FundLedgerMapper ledgerMapper;
    @Resource private FundReconciliationMapper reconciliationMapper;
    @Resource private FileApi fileApi;

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> upload(String idemKey, Long applicationId, String bizType, MultipartFile file) {
        support.requirePerm(FundConstants.PERM_ATTACHMENT_UPLOAD);
        if (file == null || file.isEmpty()) throw exception(FUND_VOUCHER_FILE_INVALID);
        if (idemKey == null || idemKey.isBlank()) throw exception(FUND_IDEMPOTENCY_KEY_REQUIRED);
        String bt = bizType == null ? "" : bizType.trim().toUpperCase();
        if (!ALLOWED_BIZ.contains(bt)) throw exception(FUND_VOUCHER_TYPE_NOT_ALLOWED);
        String contentType = file.getContentType();
        if (contentType == null || !ALLOWED_TYPES.contains(contentType.toLowerCase())) throw exception(FUND_VOUCHER_TYPE_NOT_ALLOWED);
        if (file.getSize() > FundSupport.MAX_VOUCHER_SIZE) throw exception(FUND_VOUCHER_TOO_LARGE);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("applicationId", applicationId);
        payload.put("bizType", bt);
        payload.put("fileName", file.getOriginalFilename());
        payload.put("fileSize", file.getSize());
        payload.put("contentType", contentType);
        return support.execute("ATTACHMENT_UPLOAD", idemKey, payload, "VOUCHER",
                id -> voucherVO(voucherMapper.selectByIdAndTenant(id, support.loginTenantId())), v -> FundSupport.lng(v.get("fileId")), () -> {
                    String url;
                    try {
                        url = fileApi.createFile(file.getBytes(), file.getOriginalFilename(), "foray/procurement/fund", contentType);
                    } catch (IOException | RuntimeException ex) {
                        throw exception(FUND_VOUCHER_FILE_INVALID);
                    }
                    if (url == null || url.isBlank()) throw exception(FUND_VOUCHER_FILE_INVALID);
                    FundVoucherDO v = new FundVoucherDO();
                    v.setApplicationId(applicationId);
                    v.setBizType(bt);
                    v.setFileName(file.getOriginalFilename());
                    v.setFileUrl(url);
                    v.setContentType(contentType);
                    v.setFileSize(file.getSize());
                    Long uid = support.loginUserId();
                    v.setUploaderUserId(uid);
                    v.setUploaderName(support.loginName());
                    v.setTenantId(support.loginTenantId());
                    voucherMapper.insert(v);
                    return voucherVO(v);
                });
    }

    private Map<String, Object> voucherVO(FundVoucherDO v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("fileId", v.getId());
        m.put("fileName", v.getFileName());
        m.put("size", v.getFileSize());
        m.put("contentType", v.getContentType());
        return m;
    }

    public Map<String, Object> download(Long id) {
        Long uid = support.loginUserId();
        support.requirePerm(FundConstants.PERM_ATTACHMENT_DOWNLOAD);
        if (id == null) throw exception(FUND_PARAM_INVALID);
        FundVoucherDO v = voucherMapper.selectByIdAndTenant(id, support.loginTenantId());
        if (v == null) throw exception(FUND_VOUCHER_NOT_EXISTS);
        checkReadable(v, uid);
        CommonResult<byte[]> res = fileApi.getRegisteredFileContent(v.getFileUrl(), MAX_READ_BYTES);
        if (res == null || res.isError() || res.getData() == null) throw exception(FUND_VOUCHER_FILE_INVALID);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("fileName", v.getFileName());
        m.put("contentType", v.getContentType());
        m.put("content", res.getData());
        return m;
    }

    @SuppressWarnings("unchecked")
    private void checkReadable(FundVoucherDO v, Long uid) {
        if (Objects.equals(v.getUploaderUserId(), uid) || support.allFinance(uid)) return;
        String bt = v.getBizType();
        Long bizId = v.getBizId();
        if (bizId != null) {
            if ("PURCHASE".equals(bt) || "PAYMENT".equals(bt)) {
                FundPurchaseDO p = purchaseMapper.selectByIdAndTenant(bizId, support.loginTenantId());
                if (p != null && (Objects.equals(p.getPurchaserUserId(), uid) || Objects.equals(strToLong(p.getCreator()), uid))) return;
                if (p != null) {
                    List<FundPaymentDO> pays = paymentMapper.selectList(new LambdaQueryWrapper<FundPaymentDO>().eq(FundPaymentDO::getTenantId, support.loginTenantId()));
                    for (FundPaymentDO pay : pays) if (Objects.equals(pay.getPurchaseId(), p.getId()) && Objects.equals(pay.getPayerUserId(), uid)) return;
                }
            } else if ("REPAYMENT".equals(bt)) {
                FundRepaymentDO h = repaymentMapper.selectByIdAndTenant(bizId, support.loginTenantId());
                if (h != null && (Objects.equals(h.getPayerUserId(), uid) || Objects.equals(h.getHandlerUserId(), uid))) return;
            } else if ("REFUND".equals(bt)) {
                for (FundRefundItemDO it : refundItemMapper.selectList(new LambdaQueryWrapper<FundRefundItemDO>().eq(FundRefundItemDO::getTenantId, support.loginTenantId()))) {
                    if (Objects.equals(it.getRefundId(), bizId) && Objects.equals(it.getPayerUserId(), uid)) return;
                }
            } else if ("RECEIVABLE_RETURN".equals(bt)) {
                FundReceivableReturnDO h = returnMapper.selectByIdAndTenant(bizId, support.loginTenantId());
                if (h != null && Objects.equals(h.getPayerUserId(), uid)) return;
            } else if ("REVERSAL".equals(bt)) {
                FundLedgerDO e = ledgerMapper.selectByIdAndTenant(bizId, support.loginTenantId());
                if (e != null && Objects.equals(e.getOperatorId(), uid)) return;
            }
        }
        // 未挂接或未匹配到归属：仅上传者/财务可见
        throw new AccessDeniedException("无权下载该凭证");
    }

    private static Long strToLong(String s) {
        if (s == null || s.isBlank()) return null;
        try { return Long.valueOf(s.trim()); } catch (Exception e) { return null; }
    }
}
