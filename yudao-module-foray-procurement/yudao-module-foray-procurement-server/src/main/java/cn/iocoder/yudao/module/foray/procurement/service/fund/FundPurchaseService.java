package cn.iocoder.yudao.module.foray.procurement.service.fund;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementInvoiceDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.*;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementApplicationMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementItemMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundRepaymentItemMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundRepaymentMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementItemDO;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementInvoiceMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.*;
import cn.iocoder.yudao.module.foray.procurement.enums.FundConstants;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import jakarta.annotation.Resource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants.*;

/**
 * 实际采购登记 / 查询 / 批次取消 / 实际采购人指定。
 */
@Service
public class FundPurchaseService {

    @Resource private FundSupport support;
    @Resource private ProcurementApplicationMapper applicationMapper;
    @Resource private ProcurementInvoiceMapper invoiceMapper;
    @Resource private ProcurementItemMapper itemMapper;
    @Resource private FundPurchaseMapper purchaseMapper;
    @Resource private FundPaymentMapper paymentMapper;
    @Resource private FundQueryMapper queryMapper;
    @Resource private FundPurchaserDesignationMapper designationMapper;
    @Resource private FundRepaymentItemMapper repaymentItemMapper;
    @Resource private FundRepaymentMapper repaymentMapper;

    // ==================== 实际采购登记 ====================

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> register(String idemKey, Map<String, Object> body) {
        return support.execute("PURCHASE_REGISTER", idemKey, body, "PURCHASE",
                id -> purchaseVO(purchaseMapper.selectByIdAndTenant(id, support.loginTenantId())),
                r -> FundSupport.lng(r.get("id")),
                () -> doRegister(body));
    }

    private Map<String, Object> doRegister(Map<String, Object> body) {
        Long uid = support.loginUserId();
        support.requirePerm(FundConstants.PERM_PAYMENT_REGISTER);
        Long applicationId = FundSupport.lng(body.get("applicationId"));
        if (applicationId == null) throw exception(FUND_PARAM_INVALID);
        ProcurementApplicationDO app = applicationMapper.selectByIdForUpdate(applicationId);
        if (app == null) throw exception(FUND_APPLICATION_NOT_EXISTS);
        int status = app.getBusinessStatus() == null ? -1 : app.getBusinessStatus();
        if (status == 5 || status == 7) throw exception(FUND_PURCHASE_APPLICATION_CLOSED);
        if (status != 3 && status != 6) throw exception(FUND_APPLICATION_NOT_APPROVED);

        // 身份：锁申请后判定
        Long purchaserId = FundSupport.lng(body.get("purchaserUserId"));
        if (purchaserId == null) purchaserId = uid;
        String purchaseDateStr = FundSupport.str(body.get("purchaseDate"));
        LocalDate purchaseDate = parseDate(purchaseDateStr);
        if (purchaseDate == null || purchaseDate.isAfter(LocalDate.now())) throw exception(FUND_PARAM_INVALID);

        boolean applicant = Objects.equals(app.getStartUserId(), uid);
        boolean finance = support.realFinance(uid);
        FundPurchaserDesignationDO current = currentDesignation(applicationId);
        boolean designated = current != null && Objects.equals(current.getPurchaserUserId(), uid);
        if (!applicant && !finance && !designated) {
            throw new AccessDeniedException("无实际采购登记身份");
        }
        if (!Objects.equals(purchaserId, uid) && !(applicant || finance)) {
            throw new AccessDeniedException("只有申请人或财务可代填实际采购人");
        }
        AdminUserRespDTO purchaser = support.user(purchaserId);
        if (purchaser == null) throw exception(FUND_PAYER_NOT_EXISTS);
        if (!support.enabled(purchaser)) throw exception(FUND_PURCHASER_DISABLED);

        String payMethod = FundSupport.str(body.get("payMethod"));
        if (payMethod == null || !(payMethod.equals(FundConstants.SOURCE_PERSONAL)
                || payMethod.equals(FundConstants.SOURCE_PUBLIC) || payMethod.equals(FundConstants.PAY_MIXED))) {
            throw exception(FUND_PARAM_INVALID);
        }
        List<Map<String, Object>> pays = FundSupport.maps(body.get("payments"));
        if (pays.isEmpty()) throw exception(FUND_PAYMENT_AMOUNT_INVALID);
        BigDecimal paySum = BigDecimal.ZERO;
        boolean hasPersonal = false, hasPublic = false;
        List<PaymentDraft> drafts = new ArrayList<>();
        for (Map<String, Object> p : pays) {
            String source = FundSupport.str(p.get("sourceType"));
            if (!FundConstants.SOURCE_PERSONAL.equals(source) && !FundConstants.SOURCE_PUBLIC.equals(source)) {
                throw exception(FUND_SOURCE_TYPE_INVALID);
            }
            BigDecimal amount = FundSupport.dec(p.get("amount"));
            if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0 || amount.scale() > 2) {
                throw exception(FUND_PAYMENT_AMOUNT_INVALID);
            }
            amount = FundSupport.scale(amount);
            paySum = paySum.add(amount);
            Long payerId = FundSupport.lng(p.get("payerUserId"));
            if (FundConstants.SOURCE_PUBLIC.equals(source)) {
                if (payerId != null) throw exception(FUND_PUBLIC_PAYER_FORBIDDEN);
                hasPublic = true;
            } else {
                if (payerId == null) throw exception(FUND_PERSONAL_PAYER_REQUIRED);
                AdminUserRespDTO payer = support.user(payerId);
                if (payer == null) throw exception(FUND_PAYER_NOT_EXISTS);
                if (!support.enabled(payer)) throw exception(FUND_PAYER_DISABLED);
                hasPersonal = true;
                drafts.add(new PaymentDraft(source, payer, amount, p));
                continue;
            }
            drafts.add(new PaymentDraft(source, null, amount, p));
        }
        if (FundConstants.SOURCE_PERSONAL.equals(payMethod) && hasPublic) throw exception(FUND_PAYMENT_METHOD_MISMATCH);
        if (FundConstants.SOURCE_PUBLIC.equals(payMethod) && hasPersonal) throw exception(FUND_PAYMENT_METHOD_MISMATCH);
        if (FundConstants.PAY_MIXED.equals(payMethod) && !(hasPersonal && hasPublic)) {
            throw exception(FUND_PAYMENT_METHOD_MISMATCH);
        }
        BigDecimal actualAmount = FundSupport.dec(body.get("actualAmount"));
        if (actualAmount == null) actualAmount = paySum;
        if (FundSupport.scale(actualAmount).compareTo(paySum) != 0) {
            throw exception(FUND_PAYMENT_SUM_MISMATCH);
        }

        // 额度：ΣA_eff(含本次) - ΣRf_eff ≤ 批准金额
        BigDecimal paid = FundSupport.nz(queryMapper.sumPaymentEffectiveByApplication(applicationId, support.loginTenantId()));
        BigDecimal refunded = FundSupport.nz(queryMapper.sumRefundEffectiveByApplication(applicationId, support.loginTenantId()));
        BigDecimal approved = FundSupport.nz(app.getTotalAmount());
        if (paid.add(paySum).subtract(refunded).compareTo(approved) > 0) {
            throw exception(FUND_PURCHASE_EXCEEDS_APPROVED);
        }

        // 发票归属
        List<Long> invoiceIds = FundSupport.longs(body.get("invoiceIds"));
        if (!invoiceIds.isEmpty()) {
            Set<Long> owned = invoiceMapper.selectListByApplicationId(applicationId).stream()
                    .map(ProcurementInvoiceDO::getId).collect(Collectors.toSet());
            for (Long iid : invoiceIds) {
                if (!owned.contains(iid)) throw exception(FUND_INVOICE_NOT_BELONG_APPLICATION);
            }
        }

        LocalDateTime now = LocalDateTime.now();
        FundPurchaseDO purchase = FundPurchaseDO.builder()
                .tenantId(support.loginTenantId())
                .purchaseNo("TMP-" + UUID.randomUUID().toString().replace("-", "").substring(0, 24))
                .applicationId(applicationId)
                .approvedAmount(FundSupport.scale(approved))
                .actualAmount(FundSupport.scale(actualAmount))
                .purchaserUserId(purchaserId)
                .purchaserName(support.displayName(purchaser))
                .purchaseDate(purchaseDate)
                .payMethod(payMethod)
                .status(FundConstants.PURCHASE_ACTIVE)
                .invoiceIds(invoiceIds.isEmpty() ? null : invoiceIds.stream().map(String::valueOf).collect(Collectors.joining(",")))
                .remark(FundSupport.str(body.get("remark")))
                .build();
        purchaseMapper.insert(purchase);
        purchase.setPurchaseNo("PO" + purchaseDate.format(DateTimeFormatter.BASIC_ISO_DATE) + String.format("%06d", purchase.getId()));
        purchaseMapper.updateById(purchase);

        List<FundPaymentDO> savedPayments = new ArrayList<>();
        for (PaymentDraft d : drafts) {
            Map<String, Object> p = d.raw;
            LocalDateTime paidAt = parseDateTime(FundSupport.str(p.get("paidAt")));
            if (paidAt == null) paidAt = purchaseDate.atStartOfDay();
            if (paidAt.toLocalDate().isAfter(LocalDate.now())) throw exception(FUND_PARAM_INVALID);
            FundPaymentDO payment = FundPaymentDO.builder()
                    .tenantId(support.loginTenantId())
                    .purchaseId(purchase.getId())
                    .applicationId(applicationId)
                    .sourceType(d.source)
                    .payerUserId(d.payer == null ? null : d.payer.getId())
                    .payerName(d.payer == null ? null : support.displayName(d.payer))
                    .payerDeptId(d.payer == null ? null : d.payer.getDeptId())
                    .payerDeptName(d.payer == null ? null : support.deptName(d.payer.getDeptId()))
                    .amount(FundSupport.scale(d.amount))
                    .reversedAmount(BigDecimal.ZERO)
                    .paidAt(paidAt)
                    .orderNo(FundSupport.str(p.get("orderNo")))
                    .remark(FundSupport.str(p.get("remark")))
                    .build();
            paymentMapper.insert(payment);
            savedPayments.add(payment);
            support.appendLedger(FundLedgerDO.builder().bizType(FundConstants.BIZ_PAYMENT_REGISTERED)
                    .applicationId(applicationId).purchaseId(purchase.getId()).paymentId(payment.getId())
                    .amount(payment.getAmount()).reason("实际采购登记"));
        }
        support.linkVouchers(FundSupport.longs(body.get("voucherFileIds")),
                FundConstants.VOUCHER_PURCHASE, purchase.getId(), applicationId);

        if (status == 3) {
            int updated = applicationMapper.updatePurchased(applicationId);
            if (updated == 0) throw exception(FUND_PURCHASE_APPLICATION_CLOSED);
        }
        Map<String, Object> vo = purchaseVO(purchase);
        vo.put("application", appSummary(applicationId, approved));
        vo.put("payments", savedPayments.stream().map(pr -> paymentRow(pr, purchase, app, null)).collect(Collectors.toList()));
        return vo;
    }

    private static class PaymentDraft {
        final String source; final AdminUserRespDTO payer; final BigDecimal amount; final Map<String, Object> raw;
        PaymentDraft(String source, AdminUserRespDTO payer, BigDecimal amount, Map<String, Object> raw) {
            this.source = source; this.payer = payer; this.amount = amount; this.raw = raw;
        }
    }

    // ==================== 查询 ====================

    public Map<String, Object> get(Long id) {
        FundPurchaseDO p = purchaseMapper.selectByIdAndTenant(id, support.loginTenantId());
        if (p == null) throw exception(FUND_PURCHASE_NOT_EXISTS);
        checkRead(p);
        return purchaseVO(p);
    }

    public PageResult<Map<String, Object>> page(Long applicationId, Long purchaserUserId, String status,
                                                Integer pageNo, Integer pageSize) {
        Long uid = support.loginUserId();
        boolean all = support.allFinance(uid);
        boolean can = support.hasPerm(uid, FundConstants.PERM_PAYMENT_REGISTER) || all;
        if (!can) throw new AccessDeniedException("无权限");
        List<FundPurchaseDO> list = purchaseMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundPurchaseDO>().eq(FundPurchaseDO::getTenantId, support.loginTenantId())
                        .eq(applicationId != null, FundPurchaseDO::getApplicationId, applicationId)
                        .eq(purchaserUserId != null, FundPurchaseDO::getPurchaserUserId, purchaserUserId)
                        .eq(status != null && !status.isBlank(), FundPurchaseDO::getStatus, status)
                        .orderByDesc(FundPurchaseDO::getPurchaseDate).orderByDesc(FundPurchaseDO::getId));
        if (!all) {
            list = list.stream().filter(p -> Objects.equals(p.getPurchaserUserId(), uid)
                    || Objects.equals(parseCreator(p.getCreator()), uid)).collect(Collectors.toList());
        }
        return paged(list.stream().map(this::purchaseVO).collect(Collectors.toList()), pageNo, pageSize);
    }

    private Long parseCreator(String creator) {
        try { return creator == null ? null : Long.valueOf(creator); } catch (Exception e) { return null; }
    }

    private void checkRead(FundPurchaseDO p) {
        Long uid = support.loginUserId();
        if (support.allFinance(uid)) return;
        if (!support.hasPerm(uid, FundConstants.PERM_PAYMENT_REGISTER)) {
            throw new AccessDeniedException("无权限");
        }
        if (!Objects.equals(p.getPurchaserUserId(), uid) && !Objects.equals(parseCreator(p.getCreator()), uid)) {
            throw new AccessDeniedException("无权查看该采购批次");
        }
    }

    // ==================== 批次取消 ====================

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> cancel(String idemKey, Map<String, Object> body) {
        return support.execute("PURCHASE_CANCEL", idemKey, body, "PURCHASE",
                id -> purchaseVO(purchaseMapper.selectByIdAndTenant(id, support.loginTenantId())),
                r -> FundSupport.lng(r.get("id")),
                () -> {
                    support.requirePerm(FundConstants.PERM_PURCHASE_CANCEL);
                    Long pid = FundSupport.lng(body.get("purchaseId"));
                    String reason = FundSupport.str(body.get("reason"));
                    if (pid == null || reason == null || reason.isBlank()) throw exception(FUND_PARAM_INVALID);
                    FundPurchaseDO p = purchaseMapper.selectByIdAndTenant(pid, support.loginTenantId());
                    if (p == null) throw exception(FUND_PURCHASE_NOT_EXISTS);
                    applicationMapper.selectByIdForUpdate(p.getApplicationId());
                    // 锁申请后锁定重读批次行（READ_COMMITTED 下拿到最新已提交状态），保证取消仅成功一次
                    p = purchaseMapper.selectByIdForUpdate(pid, support.loginTenantId());
                    if (p == null) throw exception(FUND_PURCHASE_NOT_EXISTS);
                    if (!FundConstants.PURCHASE_ACTIVE.equals(p.getStatus())) throw exception(FUND_PURCHASE_STATUS_CONFLICT);
                    p.setStatus(FundConstants.PURCHASE_CANCELLED);
                    p.setCancelReason(reason);
                    p.setCancelTime(LocalDateTime.now());
                    p.setCancelledBy(support.loginUserId());
                    p.setCancelledByName(support.loginName());
                    purchaseMapper.updateById(p);
                    support.appendLedger(FundLedgerDO.builder().bizType(FundConstants.BIZ_PURCHASE_CANCELLED)
                            .applicationId(p.getApplicationId()).purchaseId(p.getId()).amount(BigDecimal.ZERO)
                            .reason(reason));
                    return purchaseVO(p);
                });
    }

    // ==================== 采购人指定 ====================

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> designate(String idemKey, Map<String, Object> body) {
        return support.execute("PURCHASER_DESIGNATE", idemKey, body, "DESIGNATION",
                id -> designationVO(designationMapper.selectByIdAndTenant(id, support.loginTenantId())),
                r -> FundSupport.lng(r.get("id")),
                () -> doDesignate(body));
    }

    private Map<String, Object> doDesignate(Map<String, Object> body) {
        Long uid = support.loginUserId();
        Long applicationId = FundSupport.lng(body.get("applicationId"));
        if (applicationId == null) throw exception(FUND_PARAM_INVALID);
        ProcurementApplicationDO app = applicationMapper.selectByIdForUpdate(applicationId);
        if (app == null) throw exception(FUND_APPLICATION_NOT_EXISTS);
        requireDesignateIdentity(app, uid);
        int status = app.getBusinessStatus() == null ? -1 : app.getBusinessStatus();
        if (status == 5 || status == 7) throw exception(FUND_PURCHASE_APPLICATION_CLOSED);
        if (status != 3 && status != 6) throw exception(FUND_APPLICATION_NOT_APPROVED);
        Long purchaserId = FundSupport.lng(body.get("purchaserUserId"));
        if (purchaserId == null) throw exception(FUND_PARAM_INVALID);
        AdminUserRespDTO purchaser = support.user(purchaserId);
        if (purchaser == null) throw exception(FUND_DESIGNATION_PURCHASER_NOT_FOUND);
        if (!support.enabled(purchaser)) throw exception(FUND_PURCHASER_DISABLED);
        if (!support.hasPerm(purchaserId, FundConstants.PERM_PAYMENT_REGISTER)) {
            throw exception(FUND_DESIGNATION_PURCHASER_NO_REGISTER);
        }
        String reason = FundSupport.str(body.get("reason"));
        if (reason != null && reason.length() > 500) throw exception(FUND_PARAM_INVALID);
        FundPurchaserDesignationDO active = activeDesignation(applicationId);
        if (active != null && Objects.equals(active.getPurchaserUserId(), purchaserId)) {
            return designationVO(active);
        }
        LocalDateTime now = LocalDateTime.now();
        Long operatorId = uid;
        String operatorName = support.loginName();
        if (active != null) {
            active.setStatus(FundConstants.DESIGNATION_REPLACED);
            active.setActiveSlot(null);
            active.setEndedByUserId(operatorId);
            active.setEndedByUserName(operatorName);
            active.setEndedTime(now);
            active.setEndReason(reason);
            designationMapper.updateById(active);
        }
        FundPurchaserDesignationDO d = FundPurchaserDesignationDO.builder()
                .tenantId(support.loginTenantId())
                .applicationId(applicationId).purchaserUserId(purchaserId)
                .purchaserName(support.displayName(purchaser))
                .status(FundConstants.DESIGNATION_ACTIVE).activeSlot(1)
                .setByUserId(operatorId).setByUserName(operatorName).setTime(now).setReason(reason)
                .build();
        designationMapper.insert(d);
        return designationVO(d);
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> revoke(String idemKey, Map<String, Object> body) {
        return support.execute("PURCHASER_DESIGNATION_REVOKE", idemKey, body, "DESIGNATION",
                id -> designationVO(designationMapper.selectByIdAndTenant(id, support.loginTenantId())),
                r -> FundSupport.lng(r.get("id")),
                () -> {
                    Long uid = support.loginUserId();
                    Long applicationId = FundSupport.lng(body.get("applicationId"));
                    String reason = FundSupport.str(body.get("reason"));
                    if (applicationId == null) throw exception(FUND_PARAM_INVALID);
                    ProcurementApplicationDO app = applicationMapper.selectByIdForUpdate(applicationId);
                    if (app == null) throw exception(FUND_APPLICATION_NOT_EXISTS);
                    requireDesignateIdentity(app, uid);
                    if (reason == null || reason.isBlank()) throw exception(FUND_DESIGNATION_REASON_REQUIRED);
                    int status = app.getBusinessStatus() == null ? -1 : app.getBusinessStatus();
                    if (status == 5 || status == 7) throw exception(FUND_PURCHASE_APPLICATION_CLOSED);
                    if (status != 3 && status != 6) throw exception(FUND_APPLICATION_NOT_APPROVED);
                    FundPurchaserDesignationDO active = activeDesignation(applicationId);
                    if (active == null) throw exception(FUND_DESIGNATION_NOT_EXISTS);
                    LocalDateTime now = LocalDateTime.now();
                    active.setStatus(FundConstants.DESIGNATION_REVOKED);
                    active.setActiveSlot(null);
                    active.setEndedByUserId(uid);
                    active.setEndedByUserName(support.loginName());
                    active.setEndedTime(now);
                    active.setEndReason(reason);
                    designationMapper.updateById(active);
                    return designationVO(active);
                });
    }

    public Map<String, Object> designationList(Long applicationId) {
        Long uid = support.loginUserId();
        ProcurementApplicationDO app = applicationMapper.selectById(applicationId);
        if (app == null) throw exception(FUND_APPLICATION_NOT_EXISTS);
        boolean applicant = Objects.equals(app.getStartUserId(), uid);
        boolean finance = support.realFinance(uid) && support.hasPerm(uid, FundConstants.PERM_PURCHASER_DESIGNATE);
        boolean all = support.allFinance(uid);
        if (!applicant && !finance && !all) throw new AccessDeniedException("无权查看采购人指定");
        FundPurchaserDesignationDO active = activeDesignation(applicationId);
        List<FundPurchaserDesignationDO> history = designationMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundPurchaserDesignationDO>().eq(FundPurchaserDesignationDO::getTenantId, support.loginTenantId())
                        .eq(FundPurchaserDesignationDO::getApplicationId, applicationId)
                        .orderByDesc(FundPurchaserDesignationDO::getId));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("current", active == null ? null : designationVO(active));
        out.put("history", history.stream().map(this::designationVO).collect(Collectors.toList()));
        return out;
    }

    private void requireDesignateIdentity(ProcurementApplicationDO app, Long uid) {
        if (Objects.equals(app.getStartUserId(), uid)) return;
        if (support.realFinance(uid) && support.hasPerm(uid, FundConstants.PERM_PURCHASER_DESIGNATE)) return;
        throw new AccessDeniedException("无采购人指定权限");
    }

    public FundPurchaserDesignationDO activeDesignation(Long applicationId) {
        return designationMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundPurchaserDesignationDO>().eq(FundPurchaserDesignationDO::getTenantId, support.loginTenantId())
                        .eq(FundPurchaserDesignationDO::getApplicationId, applicationId)
                        .eq(FundPurchaserDesignationDO::getStatus, FundConstants.DESIGNATION_ACTIVE)
                        .last("LIMIT 1"));
    }

    public FundPurchaserDesignationDO currentDesignation(Long applicationId) {
        return activeDesignation(applicationId);
    }

    public Map<String, Object> designationVO(FundPurchaserDesignationDO d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", d.getId());
        m.put("applicationId", d.getApplicationId());
        m.put("purchaserUserId", d.getPurchaserUserId());
        m.put("purchaserName", d.getPurchaserName());
        m.put("status", d.getStatus());
        m.put("setByUserId", d.getSetByUserId());
        m.put("setByUserName", d.getSetByUserName());
        m.put("setTime", time(d.getSetTime()));
        m.put("setReason", d.getSetReason());
        m.put("endedByUserId", d.getEndedByUserId());
        m.put("endedByUserName", d.getEndedByUserName());
        m.put("endedTime", time(d.getEndedTime()));
        m.put("endReason", d.getEndReason());
        return m;
    }

    // ==================== VO ====================

    public Map<String, Object> purchaseVO(FundPurchaseDO p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("purchaseId", p.getId());
        m.put("id", p.getId());
        m.put("purchaseNo", p.getPurchaseNo());
        m.put("applicationId", p.getApplicationId());
        ProcurementApplicationDO app = applicationMapper.selectById(p.getApplicationId());
        m.put("applicationNo", app == null ? null : app.getApplicationNo());
        m.put("approvedAmount", FundSupport.money(p.getApprovedAmount()));
        m.put("actualAmount", FundSupport.money(p.getActualAmount()));
        m.put("purchaserUserId", p.getPurchaserUserId());
        m.put("purchaserName", p.getPurchaserName());
        m.put("purchaseDate", p.getPurchaseDate() == null ? null : p.getPurchaseDate().toString());
        m.put("payMethod", p.getPayMethod());
        m.put("status", p.getStatus());
        m.put("cancelReason", p.getCancelReason());
        m.put("cancelTime", time(p.getCancelTime()));
        m.put("cancelledBy", p.getCancelledBy());
        m.put("cancelledByName", p.getCancelledByName());
        m.put("remark", p.getRemark());
        m.put("invoiceIds", FundSupport.longs(parseCsv(p.getInvoiceIds())));
        m.put("voucherFileIds", support.voucherIdsOf(FundConstants.VOUCHER_PURCHASE, p.getId()));
        m.put("createTime", time(p.getCreateTime()));
        m.put("effectiveAmount", FundSupport.money(queryMapper.sumPaymentEffectiveByPurchase(p.getId(), support.loginTenantId())));
        List<Map<String, Object>> payments = paymentMapper.selectList(
                        new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundPaymentDO>().eq(FundPaymentDO::getTenantId, support.loginTenantId())
                                .eq(FundPaymentDO::getPurchaseId, p.getId()).orderByAsc(FundPaymentDO::getId))
                .stream().map(pr -> paymentRow(pr, p, app, null)).collect(Collectors.toList());
        m.put("payments", payments);
        return m;
    }

    private List<Object> parseCsv(String csv) {
        List<Object> out = new ArrayList<>();
        if (csv == null || csv.isBlank()) return out;
        for (String s : csv.split(",")) out.add(s.trim());
        return out;
    }

    public Map<String, Object> paymentRow(FundPaymentDO pay, FundPurchaseDO purchase,
                                          ProcurementApplicationDO app, FundRepaymentItemDO unused) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("paymentId", pay.getId());
        m.put("id", pay.getId());
        m.put("purchaseId", pay.getPurchaseId());
        m.put("applicationId", pay.getApplicationId());
        m.put("applicationNo", app == null ? null : app.getApplicationNo());
        m.put("materialSummary", materialSummary(pay.getApplicationId()));
        m.put("purchaseNo", purchase == null ? null : purchase.getPurchaseNo());
        m.put("paymentTime", time(pay.getPaidAt()));
        m.put("originalAmount", FundSupport.money(pay.getAmount()));
        BigDecimal eff = FundSupport.nz(pay.getAmount()).subtract(FundSupport.nz(pay.getReversedAmount()));
        m.put("effectiveAmount", FundSupport.money(eff));
        BigDecimal rf = FundSupport.nz(queryMapper.sumRefundEffectiveByPayment(pay.getId(), support.loginTenantId()));
        BigDecimal confirmed = FundSupport.nz(queryMapper.sumConfirmedByPayment(pay.getId(), support.loginTenantId()));
        BigDecimal inFlight = FundSupport.nz(queryMapper.sumInFlightReturnByPayment(pay.getId(), support.loginTenantId()));
        BigDecimal returned = FundSupport.nz(queryMapper.sumReturnConfirmedByPayment(pay.getId(), support.loginTenantId()));
        BigDecimal net = eff.subtract(rf);
        BigDecimal U = FundSupport.maxZero(net.subtract(confirmed));
        BigDecimal R0 = FundSupport.maxZero(confirmed.subtract(net));
        BigDecimal R = FundSupport.maxZero(R0.subtract(returned));
        BigDecimal open = FundSupport.nz(queryMapper.sumOpenByPayment(pay.getId(), support.loginTenantId()));
        BigDecimal F = open;
        BigDecimal D = FundSupport.maxZero(F.subtract(U));
        BigDecimal pending = F.min(U);
        m.put("refundAmount", FundSupport.money(rf));
        m.put("refundedAmount", FundSupport.money(rf));
        m.put("netAmount", FundSupport.money(net));
        m.put("confirmedReturnedAmount", FundSupport.money(confirmed));
        m.put("pendingConfirmAmount", FundSupport.money(pending));
        m.put("conflictAmount", FundSupport.money(D));
        m.put("outstandingAmount", FundSupport.money(U));
        m.put("receivableAmount", FundConstants.SOURCE_PERSONAL.equals(pay.getSourceType()) ? FundSupport.money(R) : "0.00");
        BigDecimal disputed = disputedByPayment(pay.getId());
        m.put("disputedAmount", FundSupport.money(disputed));
        m.put("status", primaryStatus(eff, rf, confirmed, returned, U, D, R, open, disputed));
        m.put("payerUserId", pay.getPayerUserId());
        m.put("payerName", pay.getPayerName());
        m.put("payerDeptId", pay.getPayerDeptId());
        m.put("payerDeptName", pay.getPayerDeptName());
        m.put("sourceType", pay.getSourceType());
        m.put("orderNo", pay.getOrderNo());
        m.put("remark", pay.getRemark());
        m.put("agingDays", pay.getPaidAt() == null ? 0 : java.time.temporal.ChronoUnit.DAYS.between(pay.getPaidAt().toLocalDate(), LocalDate.now()));
        return m;
    }

    public String primaryStatus(BigDecimal eff, BigDecimal rf, BigDecimal confirmed, BigDecimal returned,
                                BigDecimal U, BigDecimal D, BigDecimal R, BigDecimal open) {
        return primaryStatus(eff, rf, confirmed, returned, U, D, R, open, BigDecimal.ZERO);
    }

    public String primaryStatus(BigDecimal eff, BigDecimal rf, BigDecimal confirmed, BigDecimal returned,
                                BigDecimal U, BigDecimal D, BigDecimal R, BigDecimal open, BigDecimal disputed) {
        if (FundSupport.nz(eff).compareTo(BigDecimal.ZERO) == 0) return "reversed";
        if (FundSupport.nz(R).compareTo(BigDecimal.ZERO) > 0) return "receivable";
        if (FundSupport.nz(disputed).compareTo(BigDecimal.ZERO) > 0) return "objected";
        if (FundSupport.nz(open).compareTo(BigDecimal.ZERO) > 0) return "pending_confirm";
        if (FundSupport.nz(confirmed).compareTo(BigDecimal.ZERO) > 0 && FundSupport.nz(U).compareTo(BigDecimal.ZERO) > 0) return "partial";
        if (FundSupport.nz(U).compareTo(BigDecimal.ZERO) > 0) return "pending_return";
        return "settled";
    }

    /**
     * 支付上处于“异议活跃”归还单的待确认份额（A1 §4.1/§4.3，与 itemVO 同一 FIFO 口径）：
     * D=max(0,F−U) 按 (repayment_id ASC, item.id ASC) 分摊 conflict_i；pending_i=open_i−conflict_i；
     * 仅 header 当前状态=OBJECTED 的 item 计入 disputed。
     */
    public BigDecimal disputedByPayment(Long paymentId) {
        try {
            FundPaymentDO pay = paymentMapper.selectByIdAndTenant(paymentId, support.loginTenantId());
            if (pay == null) return BigDecimal.ZERO;
            List<FundRepaymentItemDO> items = repaymentItemMapper.selectList(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundRepaymentItemDO>().eq(FundRepaymentItemDO::getTenantId, support.loginTenantId())
                            .eq(FundRepaymentItemDO::getPaymentId, paymentId));
            if (items == null || items.isEmpty()) return BigDecimal.ZERO;
            BigDecimal eff = FundSupport.maxZero(FundSupport.nz(pay.getAmount())
                    .subtract(FundSupport.nz(pay.getReversedAmount())));
            BigDecimal rf = FundSupport.maxZero(FundSupport.nz(queryMapper.sumRefundEffectiveByPayment(paymentId, support.loginTenantId())));
            BigDecimal net = FundSupport.maxZero(eff.subtract(rf));
            BigDecimal confirmed = FundSupport.maxZero(FundSupport.nz(queryMapper.sumConfirmedByPayment(paymentId, support.loginTenantId())));
            BigDecimal U = FundSupport.maxZero(net.subtract(confirmed));
            BigDecimal open = FundSupport.maxZero(FundSupport.nz(queryMapper.sumOpenByPayment(paymentId, support.loginTenantId())));
            BigDecimal D = FundSupport.maxZero(open.subtract(U));
            if (D.compareTo(BigDecimal.ZERO) <= 0) return BigDecimal.ZERO;
            Map<Long, BigDecimal> conflicts = FundConflicts.conflictsByItem(items, D);
            Map<Long, Boolean> objectedByHeader = new HashMap<>();
            BigDecimal disputed = BigDecimal.ZERO;
            for (FundRepaymentItemDO it : items) {
                BigDecimal itemOpen = FundConflicts.openOf(it);
                if (itemOpen.compareTo(BigDecimal.ZERO) <= 0) continue;
                boolean objected = objectedByHeader.computeIfAbsent(it.getRepaymentId(), rid -> {
                    FundRepaymentDO h = rid == null ? null : repaymentMapper.selectByIdAndTenant(rid, support.loginTenantId());
                    return h != null && FundConstants.OBJECTED.equals(h.getStatus());
                });
                if (!objected) continue;
                BigDecimal conflict = conflicts.getOrDefault(it.getId(), BigDecimal.ZERO).min(itemOpen);
                disputed = disputed.add(FundSupport.maxZero(itemOpen.subtract(conflict)));
            }
            return disputed;
        } catch (Exception e) { return BigDecimal.ZERO; }
    }

    public String materialSummary(Long applicationId) {
        if (applicationId == null) return "-";
        try {
            List<ProcurementItemDO> items = itemMapper.selectList(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ProcurementItemDO>()
                            .eq(ProcurementItemDO::getApplicationId, applicationId)
                            .orderByAsc(ProcurementItemDO::getSort).orderByAsc(ProcurementItemDO::getId));
            if (items == null || items.isEmpty()) return "-";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < items.size() && i < 3; i++) {
                if (i > 0) sb.append('、');
                sb.append(items.get(i).getMaterialName());
            }
            if (items.size() > 3) sb.append("等");
            return sb.toString();
        } catch (Exception e) { return "-"; }
    }

    private Map<String, Object> appSummary(Long applicationId, BigDecimal approved) {
        BigDecimal paid = FundSupport.nz(queryMapper.sumPaymentEffectiveByApplication(applicationId, support.loginTenantId()));
        BigDecimal refunded = FundSupport.nz(queryMapper.sumRefundEffectiveByApplication(applicationId, support.loginTenantId()));
        BigDecimal q = paid.subtract(refunded);
        long cnt = purchaseMapper.selectCount(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundPurchaseDO>().eq(FundPurchaseDO::getTenantId, support.loginTenantId())
                .eq(FundPurchaseDO::getApplicationId, applicationId)
                .eq(FundPurchaseDO::getStatus, FundConstants.PURCHASE_ACTIVE));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("approvedAmount", FundSupport.money(approved));
        m.put("actualPaidAmount", FundSupport.money(paid));
        m.put("remainingApprovableAmount", FundSupport.money(FundSupport.maxZero(approved.subtract(q))));
        m.put("purchaseCount", cnt);
        return m;
    }

    static LocalDate parseDate(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s);
        } catch (Exception e) { return null; }
    }

    static LocalDateTime parseDateTime(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            String v = s.replace(' ', 'T');
            if (v.length() == 10) v += "T00:00:00";
            return LocalDateTime.parse(v);
        } catch (Exception e) { return null; }
    }

    static String time(LocalDateTime t) {
        if (t == null) return null;
        return t.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
    }

    public <T> PageResult<T> paged(List<T> all, Integer pageNo, Integer pageSize) {
        int no = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int size = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, 200);
        int from = Math.min((no - 1) * size, all.size());
        int to = Math.min(from + size, all.size());
        return new PageResult<>(all.subList(from, to), (long) all.size());
    }
}
